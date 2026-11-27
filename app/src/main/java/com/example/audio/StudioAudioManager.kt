package com.example.audio

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import com.example.model.BufferPerformanceMode
import com.example.model.BuiltInBeat
import com.example.model.CaptureRoutingMode
import com.example.model.ExportFormat
import com.example.model.FreestyleSession
import com.example.model.RecoveredRecording
import com.example.model.VocalTelemetry
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.File

/**
 * Facade bridging StudioViewModel with Android audio services, beat decoder,
 * real-time A/B mixing playback engine, and constant-memory exporter.
 */
class StudioAudioManager(context: Context) {
    private val appContext = context.applicationContext
    private val playbackEngine = AudioPlaybackEngine()

    val meterState = AudioEngineBus.meterState
    val captureCompletedEvents: SharedFlow<CaptureCompletedEvent> = AudioEngineBus.completedEvents
    val captureErrors: SharedFlow<String> = AudioEngineBus.errors
    val playbackState: StateFlow<PlaybackState> = playbackEngine.playbackState

    fun startRecording(
        sessionId: String,
        beat: BuiltInBeat,
        routingMode: CaptureRoutingMode,
        bufferMode: BufferPerformanceMode,
        hardwareNs: Boolean,
        hardwareAec: Boolean,
        projectionCode: Int = 0,
        projectionData: Intent? = null
    ) {
        playbackEngine.stopPlayback()
        val intent = Intent(appContext, AudioCaptureService::class.java).apply {
            action = AudioCaptureService.ACTION_START_RECORDING
            putExtra(AudioCaptureService.EXTRA_SESSION_ID, sessionId)
            putExtra(AudioCaptureService.EXTRA_BEAT_ID, beat.id)
            putExtra(AudioCaptureService.EXTRA_BEAT_NAME, beat.title)
            putExtra(AudioCaptureService.EXTRA_BEAT_BPM, beat.bpm)
            putExtra(AudioCaptureService.EXTRA_IMPORTED_BEAT_PATH, beat.importedPcmPath)
            putExtra(AudioCaptureService.EXTRA_ROUTING_MODE, routingMode.name)
            putExtra(AudioCaptureService.EXTRA_BUFFER_MODE, bufferMode.name)
            putExtra(AudioCaptureService.EXTRA_HARDWARE_NS, hardwareNs)
            putExtra(AudioCaptureService.EXTRA_HARDWARE_AEC, hardwareAec)
            if (projectionData != null) {
                putExtra(AudioCaptureService.EXTRA_PROJECTION_CODE, projectionCode)
                putExtra(AudioCaptureService.EXTRA_PROJECTION_DATA, projectionData)
            }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            appContext.startForegroundService(intent)
        } else {
            appContext.startService(intent)
        }
    }

    fun togglePauseRecording() {
        val intent = Intent(appContext, AudioCaptureService::class.java).apply {
            action = AudioCaptureService.ACTION_PAUSE_RESUME
        }
        appContext.startService(intent)
    }

    fun stopRecording() {
        val intent = Intent(appContext, AudioCaptureService::class.java).apply {
            action = AudioCaptureService.ACTION_STOP_RECORDING
        }
        appContext.startService(intent)
    }

    fun startBeatAudition(beat: BuiltInBeat) {
        val intent = Intent(appContext, AudioCaptureService::class.java).apply {
            action = AudioCaptureService.ACTION_START_BEAT_AUDITION
            putExtra(AudioCaptureService.EXTRA_BEAT_ID, beat.id)
            putExtra(AudioCaptureService.EXTRA_BEAT_BPM, beat.bpm)
            putExtra(AudioCaptureService.EXTRA_IMPORTED_BEAT_PATH, beat.importedPcmPath)
        }
        appContext.startService(intent)
    }

    fun stopBeatAudition() {
        val intent = Intent(appContext, AudioCaptureService::class.java).apply {
            action = AudioCaptureService.ACTION_STOP_BEAT_AUDITION
        }
        appContext.startService(intent)
    }

    suspend fun importBeatUri(uri: Uri): Result<Pair<File, Int>> {
        val outFile = File(SessionAudioStore.importedBeatsRoot(appContext), "imported_beat_${System.currentTimeMillis()}.pcm")
        return BeatDecoder.decodeUriToPcm(appContext, uri, outFile)
    }

    suspend fun scanRecoveredRecordings(): List<RecoveredRecording> =
        SessionAudioStore.scanRecoveredRecordings(appContext)

    fun dismissRecoveredRecording(sessionId: String, deleteFiles: Boolean) {
        SessionAudioStore.clearCheckpoint(appContext, sessionId)
        if (deleteFiles) {
            SessionAudioStore.deleteSessionAudio(appContext, sessionId)
        }
    }

    suspend fun analyzeSession(sessionId: String, sampleRate: Int): VocalTelemetry =
        SessionAudioStore.analyzeVocalTelemetry(appContext, sessionId, sampleRate)

    suspend fun buildAiPreviewSnippet(sessionId: String, sampleRate: Int): ByteArray? =
        SessionAudioStore.buildAiPreviewWavSnippet(appContext, sessionId, sampleRate)

    fun hasLocalAudio(sessionId: String): Boolean {
        val f = SessionAudioStore.vocalPcmFile(appContext, sessionId)
        return f.exists() && f.length() > 1024L
    }

    fun playSession(session: FreestyleSession, bypassDsp: Boolean, estimatedLufs: Double) {
        stopBeatAudition()
        playbackEngine.startPlayback(appContext, session, bypassDsp, estimatedLufs)
    }

    fun updateLiveMix(session: FreestyleSession, bypassDsp: Boolean, estimatedLufs: Double) {
        playbackEngine.updateMixParameters(session, bypassDsp, estimatedLufs)
    }

    fun seekPlayback(positionMs: Long, sampleRate: Int) {
        playbackEngine.seekTo(positionMs, sampleRate)
    }

    fun stopPlayback() {
        playbackEngine.stopPlayback()
    }

    suspend fun exportMaster(
        session: FreestyleSession,
        format: ExportFormat,
        estimatedLufs: Double
    ): Result<ExportResult> = AudioExporter.exportSession(appContext, session, format, estimatedLufs)

    fun deleteLocalAudio(sessionId: String) {
        SessionAudioStore.deleteSessionAudio(appContext, sessionId)
    }

    fun release() {
        playbackEngine.stopPlayback()
        stopBeatAudition()
    }
}
