package com.example.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Process
import com.example.model.FreestyleSession
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.io.RandomAccessFile
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.sqrt

data class PlaybackState(
    val isPlaying: Boolean = false,
    val sessionId: String? = null,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val bypassDsp: Boolean = false,
    val outputRmsDb: Float = -60f,
    val outputPeakDb: Float = -60f
)

/**
 * Real-time dual-stem mixing & mastering preview engine.
 * Supports instant A/B DSP bypass, sample-accurate vocal latency alignment,
 * seeking, and LUFS auto-normalization without mutating raw source files.
 */
class AudioPlaybackEngine {

    private val _playbackState = MutableStateFlow(PlaybackState())
    val playbackState: StateFlow<PlaybackState> = _playbackState.asStateFlow()

    private val isPlaying = AtomicBoolean(false)
    private val seekSampleRequest = AtomicLong(-1L)
    private val dspParamsRef = AtomicReference(DspChainParams())
    private val latencyOffsetMsRef = AtomicLong(0L)
    private val normGainRef = AtomicReference(1.0)

    private var playbackThread: Thread? = null

    fun updateMixParameters(session: FreestyleSession, bypassDsp: Boolean, estimatedLufs: Double = -20.0) {
        dspParamsRef.set(DspChainParams.fromSession(session, bypassDsp))
        latencyOffsetMsRef.set(session.latencyOffsetMs)
        val normGain = if (session.autoNormalizeEnabled && !bypassDsp) {
            AudioDspProcessor.computeNormalizationGain(estimatedLufs, session.targetLufs)
        } else 1.0
        normGainRef.set(normGain)
        _playbackState.value = _playbackState.value.copy(bypassDsp = bypassDsp)
    }

    fun startPlayback(
        context: Context,
        session: FreestyleSession,
        bypassDsp: Boolean,
        estimatedLufs: Double = -20.0
    ) {
        stopPlayback()
        updateMixParameters(session, bypassDsp, estimatedLufs)

        val vocalFile = SessionAudioStore.vocalPcmFile(context, session.id)
        if (!vocalFile.exists() || vocalFile.length() < 4) return
        val beatFile = SessionAudioStore.beatPcmFile(context, session.id).takeIf { it.exists() && it.length() > 4 }

        val sampleRate = session.sampleRate.toInt().coerceAtLeast(16000)
        val totalSamples = vocalFile.length() / 2L
        val durationMs = (totalSamples * 1000L) / sampleRate

        isPlaying.set(true)
        _playbackState.value = PlaybackState(
            isPlaying = true,
            sessionId = session.id,
            positionMs = 0L,
            durationMs = durationMs,
            bypassDsp = bypassDsp
        )

        val thread = Thread {
            Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO)
            var audioTrack: AudioTrack? = null
            var vocalRaf: RandomAccessFile? = null
            var beatRaf: RandomAccessFile? = null
            val dsp = AudioDspProcessor(dspParamsRef.get())

            try {
                val minBuf = AudioTrack.getMinBufferSize(
                    sampleRate,
                    AudioFormat.CHANNEL_OUT_MONO,
                    AudioFormat.ENCODING_PCM_16BIT
                ).coerceAtLeast(2048)

                audioTrack = AudioTrack.Builder()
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

                vocalRaf = RandomAccessFile(vocalFile, "r")
                beatRaf = beatFile?.let { RandomAccessFile(it, "r") }

                val blockSamples = 1024
                val vocalBytes = ByteArray(blockSamples * 2)
                val beatBytes = ByteArray(blockSamples * 2)
                val vocalShorts = ShortArray(blockSamples)
                val beatShorts = ShortArray(blockSamples)
                val mixShorts = ShortArray(blockSamples)

                audioTrack.play()
                var currentSample = 0L

                while (isPlaying.get() && currentSample < totalSamples) {
                    val seekTarget = seekSampleRequest.getAndSet(-1L)
                    if (seekTarget >= 0L) {
                        currentSample = seekTarget.coerceIn(0L, totalSamples - 1)
                        dsp.resetState()
                    }

                    val currentParams = dspParamsRef.get()
                    dsp.updateParams(currentParams)

                    val offsetSamples = (latencyOffsetMsRef.get() * sampleRate) / 1000L
                    val vocalReadSample = (currentSample - offsetSamples).coerceAtLeast(0L)
                    val remaining = (totalSamples - currentSample).toInt().coerceAtMost(blockSamples)
                    if (remaining <= 0) break

                    // Read vocal aligned by latencyOffsetMs
                    vocalRaf.seek((vocalReadSample * 2L).coerceIn(0L, (vocalFile.length() - 2L).coerceAtLeast(0L)))
                    val vBytesRead = vocalRaf.read(vocalBytes, 0, remaining * 2).coerceAtLeast(0)
                    val vCount = vBytesRead / 2
                    for (i in 0 until vCount) {
                        val lo = vocalBytes[i * 2].toInt() and 0xFF
                        val hi = vocalBytes[i * 2 + 1].toInt()
                        vocalShorts[i] = ((hi shl 8) or lo).toShort()
                    }
                    for (i in vCount until remaining) vocalShorts[i] = 0

                    // Read beat stem
                    if (beatRaf != null) {
                        val bPos = currentSample * 2L
                        if (bPos < beatFile!!.length()) {
                            beatRaf.seek(bPos)
                            val bBytesRead = beatRaf.read(beatBytes, 0, remaining * 2).coerceAtLeast(0)
                            val bCount = bBytesRead / 2
                            for (i in 0 until bCount) {
                                val lo = beatBytes[i * 2].toInt() and 0xFF
                                val hi = beatBytes[i * 2 + 1].toInt()
                                beatShorts[i] = ((hi shl 8) or lo).toShort()
                            }
                            for (i in bCount until remaining) beatShorts[i] = 0
                        } else {
                            for (i in 0 until remaining) beatShorts[i] = 0
                        }
                    } else {
                        for (i in 0 until remaining) beatShorts[i] = 0
                    }

                    dsp.processMixBuffer(
                        vocalIn = vocalShorts,
                        beatIn = if (beatFile != null) beatShorts else null,
                        outMixed = mixShorts,
                        count = remaining,
                        normalizeGainLinear = normGainRef.get()
                    )

                    audioTrack.write(mixShorts, 0, remaining)
                    currentSample += remaining

                    var sumSq = 0.0
                    var maxAbs = 0
                    for (i in 0 until remaining) {
                        val s = mixShorts[i].toInt()
                        val a = abs(s)
                        if (a > maxAbs) maxAbs = a
                        val n = s / 32768.0
                        sumSq += n * n
                    }
                    val rmsDb = (20.0 * log10(sqrt((sumSq / remaining).coerceAtLeast(1e-10)))).toFloat().coerceIn(-60f, 0f)
                    val peakDb = (20.0 * log10((maxAbs / 32768.0).coerceAtLeast(1e-6))).toFloat().coerceIn(-60f, 0f)

                    _playbackState.value = _playbackState.value.copy(
                        isPlaying = true,
                        positionMs = (currentSample * 1000L) / sampleRate,
                        durationMs = durationMs,
                        bypassDsp = currentParams.bypassDsp,
                        outputRmsDb = rmsDb,
                        outputPeakDb = peakDb
                    )
                }
            } catch (_: Exception) {
            } finally {
                isPlaying.set(false)
                try { audioTrack?.stop() } catch (_: Exception) {}
                try { audioTrack?.release() } catch (_: Exception) {}
                try { vocalRaf?.close() } catch (_: Exception) {}
                try { beatRaf?.close() } catch (_: Exception) {}
                _playbackState.value = _playbackState.value.copy(
                    isPlaying = false,
                    outputRmsDb = -60f,
                    outputPeakDb = -60f
                )
            }
        }
        playbackThread = thread
        thread.start()
    }

    fun seekTo(positionMs: Long, sampleRate: Int = 44100) {
        val sample = (positionMs.coerceAtLeast(0L) * sampleRate) / 1000L
        seekSampleRequest.set(sample)
    }

    fun stopPlayback() {
        isPlaying.set(false)
        try { playbackThread?.join(350) } catch (_: Exception) {}
        playbackThread = null
        _playbackState.value = _playbackState.value.copy(isPlaying = false)
    }
}
