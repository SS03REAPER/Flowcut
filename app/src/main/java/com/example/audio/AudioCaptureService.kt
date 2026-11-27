package com.example.audio

import android.annotation.SuppressLint
import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.NoiseSuppressor
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.IBinder
import android.os.Process
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.example.MainActivity
import com.example.R
import com.example.model.AudioMeterState
import com.example.model.BufferPerformanceMode
import com.example.model.CaptureRoutingMode
import com.example.model.DefaultStudioBeats
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.sqrt

data class CaptureCompletedEvent(
    val sessionId: String,
    val beatName: String,
    val beatBpm: Long,
    val routingMode: String,
    val durationMs: Long,
    val sampleRate: Int
)

object AudioEngineBus {
    private val _meterState = MutableStateFlow(AudioMeterState())
    val meterState: StateFlow<AudioMeterState> = _meterState.asStateFlow()

    private val _completedEvents = MutableSharedFlow<CaptureCompletedEvent>(extraBufferCapacity = 4)
    val completedEvents: SharedFlow<CaptureCompletedEvent> = _completedEvents.asSharedFlow()

    private val _errors = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val errors: SharedFlow<String> = _errors.asSharedFlow()

    internal fun updateMeter(state: AudioMeterState) {
        _meterState.value = state
    }

    internal fun emitCompleted(event: CaptureCompletedEvent) {
        _completedEvents.tryEmit(event)
    }

    internal fun emitError(message: String) {
        _errors.tryEmit(message)
    }
}

class AudioCaptureService : Service() {

    private val isRunning = AtomicBoolean(false)
    private val isPaused = AtomicBoolean(false)
    private val isAuditioning = AtomicBoolean(false)

    private var captureThread: Thread? = null
    private var auditionThread: Thread? = null
    private var mediaProjection: MediaProjection? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ensureNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START_RECORDING -> {
                stopAuditionInternal()
                if (!isRunning.get()) {
                    val sessionId = intent.getStringExtra(EXTRA_SESSION_ID)
                        ?: "sess_${System.currentTimeMillis()}"
                    val beatId = intent.getStringExtra(EXTRA_BEAT_ID) ?: "beat_obsidian_trap"
                    val beatName = intent.getStringExtra(EXTRA_BEAT_NAME) ?: "Obsidian Trap 140"
                    val beatBpm = intent.getIntExtra(EXTRA_BEAT_BPM, 140)
                    val importedBeatPath = intent.getStringExtra(EXTRA_IMPORTED_BEAT_PATH)
                    val routingMode = CaptureRoutingMode.fromName(intent.getStringExtra(EXTRA_ROUTING_MODE))
                    val bufferMode = BufferPerformanceMode.fromName(intent.getStringExtra(EXTRA_BUFFER_MODE))
                    val hardwareNs = intent.getBooleanExtra(EXTRA_HARDWARE_NS, true)
                    val hardwareAec = intent.getBooleanExtra(EXTRA_HARDWARE_AEC, true)
                    val projResultCode = intent.getIntExtra(EXTRA_PROJECTION_CODE, Activity.RESULT_CANCELED)
                    val projData: Intent? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        intent.getParcelableExtra(EXTRA_PROJECTION_DATA, Intent::class.java)
                    } else {
                        @Suppress("DEPRECATION")
                        intent.getParcelableExtra(EXTRA_PROJECTION_DATA)
                    }

                    startForegroundCompat(useMediaProjection = routingMode == CaptureRoutingMode.EXTERNAL_PLAYBACK_CAPTURE && projData != null)

                    if (routingMode == CaptureRoutingMode.EXTERNAL_PLAYBACK_CAPTURE && projData != null && projResultCode == Activity.RESULT_OK) {
                        val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
                        mediaProjection = mpm.getMediaProjection(projResultCode, projData)
                    }

                    startRecordingLoop(
                        sessionId = sessionId,
                        beatId = beatId,
                        beatName = beatName,
                        beatBpm = beatBpm,
                        importedBeatPath = importedBeatPath,
                        routingMode = routingMode,
                        bufferMode = bufferMode,
                        hardwareNs = hardwareNs,
                        hardwareAec = hardwareAec
                    )
                }
            }

            ACTION_PAUSE_RESUME -> {
                if (isRunning.get()) {
                    val next = !isPaused.get()
                    isPaused.set(next)
                    AudioEngineBus.updateMeter(AudioEngineBus.meterState.value.copy(isPaused = next))
                }
            }

            ACTION_STOP_RECORDING -> {
                stopRecordingInternal()
            }

            ACTION_START_BEAT_AUDITION -> {
                if (!isRunning.get()) {
                    val beatId = intent.getStringExtra(EXTRA_BEAT_ID) ?: "beat_obsidian_trap"
                    val beatBpm = intent.getIntExtra(EXTRA_BEAT_BPM, 140)
                    val importedBeatPath = intent.getStringExtra(EXTRA_IMPORTED_BEAT_PATH)
                    startAuditionLoop(beatId, beatBpm, importedBeatPath)
                }
            }

            ACTION_STOP_BEAT_AUDITION -> {
                stopAuditionInternal()
            }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        stopAuditionInternal()
        stopRecordingInternal()
        super.onDestroy()
    }

    private fun startForegroundCompat(useMediaProjection: Boolean) {
        val notification = buildRecordingNotification()
        val fgType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            if (useMediaProjection) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE or ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
            } else {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            }
        } else {
            0
        }
        ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, fgType)
    }

    @SuppressLint("MissingPermission")
    private fun startRecordingLoop(
        sessionId: String,
        beatId: String,
        beatName: String,
        beatBpm: Int,
        importedBeatPath: String?,
        routingMode: CaptureRoutingMode,
        bufferMode: BufferPerformanceMode,
        hardwareNs: Boolean,
        hardwareAec: Boolean
    ) {
        isRunning.set(true)
        isPaused.set(false)

        val t = Thread {
            Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO)
            val sampleRate = 44100
            val minRecBuf = AudioRecord.getMinBufferSize(
                sampleRate,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            ).coerceAtLeast(2048)

            val blockSamples = if (bufferMode == BufferPerformanceMode.LOW_LATENCY) 1024 else 2048
            val recBufferBytes = (minRecBuf * bufferMode.framesMultiplier).coerceAtLeast(blockSamples * 4)

            var micRecord: AudioRecord? = null
            var loopbackRecord: AudioRecord? = null
            var beatTrack: AudioTrack? = null
            var aec: AcousticEchoCanceler? = null
            var ns: NoiseSuppressor? = null
            var vocalOut: BufferedOutputStream? = null
            var beatOut: BufferedOutputStream? = null
            var importedStream: BufferedInputStream? = null

            var totalSamplesRecorded = 0L

            try {
                val audioSource = if (hardwareAec && routingMode != CaptureRoutingMode.MIC_ONLY) {
                    MediaRecorder.AudioSource.VOICE_COMMUNICATION
                } else {
                    MediaRecorder.AudioSource.VOICE_RECOGNITION
                }

                micRecord = AudioRecord(
                    audioSource,
                    sampleRate,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    recBufferBytes
                )

                if (micRecord.state != AudioRecord.STATE_INITIALIZED) {
                    AudioEngineBus.emitError("Microphone hardware failed to initialize at 44.1kHz.")
                    return@Thread
                }

                if (hardwareAec && AcousticEchoCanceler.isAvailable()) {
                    aec = AcousticEchoCanceler.create(micRecord.audioSessionId)?.apply { enabled = true }
                }
                if (hardwareNs && NoiseSuppressor.isAvailable()) {
                    ns = NoiseSuppressor.create(micRecord.audioSessionId)?.apply { enabled = true }
                }

                // Optional internal playback capture (API 29+ with MediaProjection)
                val proj = mediaProjection
                if (routingMode == CaptureRoutingMode.EXTERNAL_PLAYBACK_CAPTURE &&
                    Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
                    proj != null
                ) {
                    try {
                        val captureConfig = AudioPlaybackCaptureConfiguration.Builder(proj)
                            .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                            .addMatchingUsage(AudioAttributes.USAGE_GAME)
                            .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
                            .build()
                        val format = AudioFormat.Builder()
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(sampleRate)
                            .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                            .build()
                        loopbackRecord = AudioRecord.Builder()
                            .setAudioFormat(format)
                            .setBufferSizeInBytes(recBufferBytes)
                            .setAudioPlaybackCaptureConfig(captureConfig)
                            .build()
                        if (loopbackRecord.state != AudioRecord.STATE_INITIALIZED) {
                            loopbackRecord.release()
                            loopbackRecord = null
                        }
                    } catch (e: Exception) {
                        Log.w(TAG, "AudioPlaybackCapture unavailable: ${e.message}")
                        loopbackRecord = null
                    }
                }

                // Beat playback AudioTrack for Dual-Stem Internal Studio mode
                val playBeat = routingMode == CaptureRoutingMode.DUAL_STEM_INTERNAL
                if (playBeat) {
                    val minPlayBuf = AudioTrack.getMinBufferSize(
                        sampleRate,
                        AudioFormat.CHANNEL_OUT_MONO,
                        AudioFormat.ENCODING_PCM_16BIT
                    ).coerceAtLeast(2048)
                    val trackBuilder = AudioTrack.Builder()
                        .setAudioAttributes(
                            AudioAttributes.Builder()
                                .setUsage(AudioAttributes.USAGE_MEDIA)
                                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                                .build()
                        )
                        .setAudioFormat(
                            AudioFormat.Builder()
                                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                                .setSampleRate(sampleRate)
                                .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                                .build()
                        )
                        .setBufferSizeInBytes((minPlayBuf * bufferMode.framesMultiplier).coerceAtLeast(blockSamples * 4))
                        .setTransferMode(AudioTrack.MODE_STREAM)
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && bufferMode == BufferPerformanceMode.LOW_LATENCY) {
                        trackBuilder.setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
                    }
                    beatTrack = trackBuilder.build()
                }

                val beatInfo = DefaultStudioBeats.firstOrNull { it.id == beatId }
                val synth = BuiltInBeatSynthesizer(
                    sampleRate = sampleRate,
                    bpm = beatBpm,
                    patternId = beatInfo?.patternId ?: 0
                )
                val importedFile = importedBeatPath?.let { File(it) }?.takeIf { it.exists() && it.length() > 1024L }
                if (playBeat && importedFile != null) {
                    importedStream = BufferedInputStream(FileInputStream(importedFile), 32768)
                }

                val vocalFile = SessionAudioStore.vocalPcmFile(this, sessionId)
                val beatStemFile = SessionAudioStore.beatPcmFile(this, sessionId)
                vocalOut = BufferedOutputStream(FileOutputStream(vocalFile), 32768)
                beatOut = BufferedOutputStream(FileOutputStream(beatStemFile), 32768)

                SessionAudioStore.writeCheckpoint(
                    context = this,
                    sessionId = sessionId,
                    beatName = beatName,
                    beatBpm = beatBpm.toLong(),
                    routingMode = routingMode.name,
                    sampleRate = sampleRate,
                    durationMs = 0L,
                    active = true
                )

                val micBuf = ShortArray(blockSamples)
                val beatBuf = ShortArray(blockSamples)
                val micBytes = ByteArray(blockSamples * 2)
                val beatBytes = ByteArray(blockSamples * 2)
                val waveformRing = ArrayDeque<Float>(40).apply { repeat(40) { addLast(0.04f) } }

                micRecord.startRecording()
                loopbackRecord?.startRecording()
                beatTrack?.play()

                var checkpointAccumulator = 0L
                var underruns = 0

                while (isRunning.get()) {
                    val readCount = micRecord.read(micBuf, 0, blockSamples)
                    if (readCount <= 0) {
                        if (readCount < 0) underruns++
                        continue
                    }

                    if (isPaused.get()) {
                        Thread.sleep(20)
                        continue
                    }

                    // Render or capture beat stem synchronously
                    when {
                        playBeat && importedStream != null -> {
                            val neededBytes = readCount * 2
                            var filled = 0
                            while (filled < neededBytes) {
                                val r = importedStream!!.read(beatBytes, filled, neededBytes - filled)
                                if (r <= 0) {
                                    // Loop imported beat seamlessly
                                    importedStream!!.close()
                                    importedStream = BufferedInputStream(FileInputStream(importedFile!!), 32768)
                                    val r2 = importedStream!!.read(beatBytes, filled, neededBytes - filled)
                                    if (r2 <= 0) break
                                    filled += r2
                                } else {
                                    filled += r
                                }
                            }
                            bytesToShortsLe(beatBytes, beatBuf, readCount)
                            beatTrack?.write(beatBuf, 0, readCount, AudioTrack.WRITE_NON_BLOCKING)
                        }
                        playBeat -> {
                            synth.renderBlock(beatBuf, readCount)
                            shortsToBytesLe(beatBuf, beatBytes, readCount)
                            beatTrack?.write(beatBuf, 0, readCount, AudioTrack.WRITE_NON_BLOCKING)
                        }
                        loopbackRecord != null -> {
                            val lbRead = loopbackRecord.read(beatBuf, 0, readCount)
                            if (lbRead < readCount) {
                                for (k in lbRead.coerceAtLeast(0) until readCount) beatBuf[k] = 0
                            }
                            shortsToBytesLe(beatBuf, beatBytes, readCount)
                        }
                        else -> {
                            for (k in 0 until readCount) beatBuf[k] = 0
                            beatBytes.fill(0, 0, readCount * 2)
                        }
                    }

                    // Stream raw vocal and beat stem directly to disk
                    shortsToBytesLe(micBuf, micBytes, readCount)
                    vocalOut.write(micBytes, 0, readCount * 2)
                    beatOut.write(beatBytes, 0, readCount * 2)

                    totalSamplesRecorded += readCount
                    checkpointAccumulator += readCount

                    // Compute real-time meters in-place (zero allocation)
                    var vSumSq = 0.0
                    var vMax = 0
                    var bSumSq = 0.0
                    for (i in 0 until readCount) {
                        val vs = micBuf[i].toInt()
                        val avs = abs(vs)
                        if (avs > vMax) vMax = avs
                        val vn = vs / 32768.0
                        vSumSq += vn * vn

                        val bn = beatBuf[i] / 32768.0
                        bSumSq += bn * bn
                    }
                    val vRms = sqrt((vSumSq / readCount).coerceAtLeast(1e-10))
                    val vRmsDb = (20.0 * log10(vRms)).toFloat().coerceIn(-60f, 0f)
                    val vPeakDb = (20.0 * log10((vMax / 32768.0).coerceAtLeast(1e-6))).toFloat().coerceIn(-60f, 0f)
                    val bRms = sqrt((bSumSq / readCount).coerceAtLeast(1e-10))
                    val bRmsDb = (20.0 * log10(bRms)).toFloat().coerceIn(-60f, 0f)

                    if (waveformRing.size >= 40) waveformRing.removeFirst()
                    waveformRing.addLast(((vRms * 3.8).toFloat()).coerceIn(0.04f, 1.0f))

                    val elapsedMs = (totalSamplesRecorded * 1000L) / sampleRate
                    AudioEngineBus.updateMeter(
                        AudioMeterState(
                            isRecording = true,
                            isPaused = false,
                            isAuditioningBeat = false,
                            elapsedMs = elapsedMs,
                            vocalRmsDb = vRmsDb,
                            vocalPeakDb = vPeakDb,
                            beatRmsDb = bRmsDb,
                            isClipping = vMax >= 32600,
                            bufferUnderruns = underruns,
                            recentWaveform = waveformRing.toList(),
                            activeSessionId = sessionId
                        )
                    )

                    // Flush crash-recovery checkpoint every ~1 second
                    if (checkpointAccumulator >= sampleRate) {
                        checkpointAccumulator = 0L
                        vocalOut.flush()
                        beatOut.flush()
                        SessionAudioStore.writeCheckpoint(
                            context = this,
                            sessionId = sessionId,
                            beatName = beatName,
                            beatBpm = beatBpm.toLong(),
                            routingMode = routingMode.name,
                            sampleRate = sampleRate,
                            durationMs = elapsedMs,
                            active = true
                        )
                    }
                }

                vocalOut.flush()
                beatOut.flush()
                val finalDurationMs = (totalSamplesRecorded * 1000L) / sampleRate
                SessionAudioStore.clearCheckpoint(this, sessionId)
                if (finalDurationMs >= 400L) {
                    AudioEngineBus.emitCompleted(
                        CaptureCompletedEvent(
                            sessionId = sessionId,
                            beatName = beatName,
                            beatBpm = beatBpm.toLong(),
                            routingMode = routingMode.name,
                            durationMs = finalDurationMs,
                            sampleRate = sampleRate
                        )
                    )
                }
            } catch (e: SecurityException) {
                Log.e(TAG, "Microphone permission denied", e)
                AudioEngineBus.emitError("Microphone permission is required to record.")
            } catch (e: Exception) {
                Log.e(TAG, "Audio capture error", e)
                AudioEngineBus.emitError(e.localizedMessage ?: "Audio engine capture interrupted.")
            } finally {
                try { micRecord?.stop() } catch (_: Exception) {}
                try { micRecord?.release() } catch (_: Exception) {}
                try { loopbackRecord?.stop() } catch (_: Exception) {}
                try { loopbackRecord?.release() } catch (_: Exception) {}
                try { beatTrack?.stop() } catch (_: Exception) {}
                try { beatTrack?.release() } catch (_: Exception) {}
                try { aec?.release() } catch (_: Exception) {}
                try { ns?.release() } catch (_: Exception) {}
                try { vocalOut?.close() } catch (_: Exception) {}
                try { beatOut?.close() } catch (_: Exception) {}
                try { importedStream?.close() } catch (_: Exception) {}
                try { mediaProjection?.stop() } catch (_: Exception) {}
                mediaProjection = null
                isRunning.set(false)
                isPaused.set(false)
                AudioEngineBus.updateMeter(AudioMeterState())
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }
        captureThread = t
        t.start()
    }

    private fun startAuditionLoop(beatId: String, beatBpm: Int, importedBeatPath: String?) {
        stopAuditionInternal()
        isAuditioning.set(true)
        AudioEngineBus.updateMeter(AudioEngineBus.meterState.value.copy(isAuditioningBeat = true))

        val t = Thread {
            Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO)
            val sampleRate = 44100
            val blockSamples = 1024
            var track: AudioTrack? = null
            var importedStream: BufferedInputStream? = null
            try {
                val minBuf = AudioTrack.getMinBufferSize(
                    sampleRate,
                    AudioFormat.CHANNEL_OUT_MONO,
                    AudioFormat.ENCODING_PCM_16BIT
                ).coerceAtLeast(2048)
                track = AudioTrack.Builder()
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                            .build()
                    )
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(sampleRate)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                            .build()
                    )
                    .setBufferSizeInBytes(minBuf * 2)
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .build()

                val beatInfo = DefaultStudioBeats.firstOrNull { it.id == beatId }
                val synth = BuiltInBeatSynthesizer(sampleRate, beatBpm, beatInfo?.patternId ?: 0)
                val importedFile = importedBeatPath?.let { File(it) }?.takeIf { it.exists() && it.length() > 1024L }
                if (importedFile != null) {
                    importedStream = BufferedInputStream(FileInputStream(importedFile), 32768)
                }

                val beatBuf = ShortArray(blockSamples)
                val beatBytes = ByteArray(blockSamples * 2)
                track.play()

                while (isAuditioning.get()) {
                    if (importedStream != null) {
                        val needed = blockSamples * 2
                        var filled = 0
                        while (filled < needed) {
                            val r = importedStream!!.read(beatBytes, filled, needed - filled)
                            if (r <= 0) {
                                importedStream!!.close()
                                importedStream = BufferedInputStream(FileInputStream(importedFile!!), 32768)
                                val r2 = importedStream!!.read(beatBytes, filled, needed - filled)
                                if (r2 <= 0) break
                                filled += r2
                            } else {
                                filled += r
                            }
                        }
                        bytesToShortsLe(beatBytes, beatBuf, blockSamples)
                    } else {
                        synth.renderBlock(beatBuf, blockSamples)
                    }

                    track.write(beatBuf, 0, blockSamples)

                    var sumSq = 0.0
                    for (i in 0 until blockSamples) {
                        val bn = beatBuf[i] / 32768.0
                        sumSq += bn * bn
                    }
                    val bRmsDb = (20.0 * log10(sqrt((sumSq / blockSamples).coerceAtLeast(1e-10)))).toFloat().coerceIn(-60f, 0f)
                    AudioEngineBus.updateMeter(
                        AudioEngineBus.meterState.value.copy(
                            isAuditioningBeat = true,
                            beatRmsDb = bRmsDb
                        )
                    )
                }
            } catch (e: Exception) {
                Log.w(TAG, "Beat audition stopped: ${e.message}")
            } finally {
                try { track?.stop() } catch (_: Exception) {}
                try { track?.release() } catch (_: Exception) {}
                try { importedStream?.close() } catch (_: Exception) {}
                isAuditioning.set(false)
                AudioEngineBus.updateMeter(
                    AudioEngineBus.meterState.value.copy(isAuditioningBeat = false, beatRmsDb = -60f)
                )
            }
        }
        auditionThread = t
        t.start()
    }

    private fun stopAuditionInternal() {
        isAuditioning.set(false)
        try { auditionThread?.join(300) } catch (_: Exception) {}
        auditionThread = null
    }

    private fun stopRecordingInternal() {
        isRunning.set(false)
        isPaused.set(false)
    }

    private fun shortsToBytesLe(src: ShortArray, dst: ByteArray, count: Int) {
        for (i in 0 until count) {
            val s = src[i].toInt()
            dst[i * 2] = (s and 0xFF).toByte()
            dst[i * 2 + 1] = ((s ushr 8) and 0xFF).toByte()
        }
    }

    private fun bytesToShortsLe(src: ByteArray, dst: ShortArray, count: Int) {
        for (i in 0 until count) {
            val lo = src[i * 2].toInt() and 0xFF
            val hi = src[i * 2 + 1].toInt()
            dst[i] = ((hi shl 8) or lo).toShort()
        }
    }

    private fun ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(NotificationManager::class.java)
            val channel = NotificationChannel(
                CHANNEL_ID,
                "FlowCut Studio Capture",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Active low-latency freestyle recording notification"
            }
            nm.createNotificationChannel(channel)
        }
    }

    private fun buildRecordingNotification(): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val stopIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, AudioCaptureService::class.java).apply { action = ACTION_STOP_RECORDING },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("FlowCut Studio Recording Live")
            .setContentText("Crash-safe dual-stem PCM capture running")
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setOngoing(true)
            .setContentIntent(openIntent)
            .addAction(0, "Stop & Save", stopIntent)
            .build()
    }

    companion object {
        private const val TAG = "AudioCaptureService"
        private const val CHANNEL_ID = "flowcut_capture_channel"
        private const val NOTIFICATION_ID = 4102

        const val ACTION_START_RECORDING = "com.example.audio.START_RECORDING"
        const val ACTION_PAUSE_RESUME = "com.example.audio.PAUSE_RESUME"
        const val ACTION_STOP_RECORDING = "com.example.audio.STOP_RECORDING"
        const val ACTION_START_BEAT_AUDITION = "com.example.audio.START_AUDITION"
        const val ACTION_STOP_BEAT_AUDITION = "com.example.audio.STOP_AUDITION"

        const val EXTRA_SESSION_ID = "extra_session_id"
        const val EXTRA_BEAT_ID = "extra_beat_id"
        const val EXTRA_BEAT_NAME = "extra_beat_name"
        const val EXTRA_BEAT_BPM = "extra_beat_bpm"
        const val EXTRA_IMPORTED_BEAT_PATH = "extra_imported_beat_path"
        const val EXTRA_ROUTING_MODE = "extra_routing_mode"
        const val EXTRA_BUFFER_MODE = "extra_buffer_mode"
        const val EXTRA_HARDWARE_NS = "extra_hardware_ns"
        const val EXTRA_HARDWARE_AEC = "extra_hardware_aec"
        const val EXTRA_PROJECTION_CODE = "extra_projection_code"
        const val EXTRA_PROJECTION_DATA = "extra_projection_data"
    }
}
