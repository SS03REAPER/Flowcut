package com.example.viewmodel

import android.content.Intent
import android.net.Uri
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.R
import com.example.audio.CaptureCompletedEvent
import com.example.audio.ExportResult
import com.example.audio.PlaybackState
import com.example.audio.StudioAudioManager
import com.example.data.AiStudioAssistantRepository
import com.example.data.SessionRepository
import com.example.data.StudioPreferences
import com.example.data.StudioPreferencesStore
import com.example.model.AiMasteringSuggestion
import com.example.model.AudioMeterState
import com.example.model.BufferPerformanceMode
import com.example.model.BuiltInBeat
import com.example.model.CaptureRoutingMode
import com.example.model.DefaultStudioBeats
import com.example.model.DistributionRelease
import com.example.model.ExportFormat
import com.example.model.FreestyleSession
import com.example.model.RecoveredRecording
import com.example.model.ReleaseStatus
import com.example.model.SessionStatus
import com.example.model.StudioProfile
import com.example.model.VocalTelemetry
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

sealed interface UiState<out T> {
    data object Loading : UiState<Nothing>
    data class Success<T>(val data: T) : UiState<T>
    data class Error(val message: String) : UiState<Nothing>
}

sealed interface AiTaskState {
    data object Idle : AiTaskState
    data object Analyzing : AiTaskState
    data class Ready(val suggestion: AiMasteringSuggestion) : AiTaskState
    data class Error(val message: String) : AiTaskState
}

sealed interface ExportTaskState {
    data object Idle : ExportTaskState
    data class Rendering(val format: ExportFormat) : ExportTaskState
    data class Done(val result: ExportResult) : ExportTaskState
    data class Error(val message: String) : ExportTaskState
}

class StudioViewModel(
    private val sessionRepository: SessionRepository,
    private val aiRepository: AiStudioAssistantRepository,
    private val preferencesStore: StudioPreferencesStore,
    private val audioManager: StudioAudioManager,
    private val currentUserId: String,
    defaultDisplayName: String
) : ViewModel() {

    val preferences: StateFlow<StudioPreferences> = preferencesStore.preferencesFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), StudioPreferences())

    val meterState: StateFlow<AudioMeterState> = audioManager.meterState
    val playbackState: StateFlow<PlaybackState> = audioManager.playbackState

    val profileState: StateFlow<StudioProfile?> = sessionRepository.observeProfile(currentUserId)
        .catch { error ->
            val firestoreError = generateSequence(error) { it.cause }
                .filterIsInstance<FirebaseFirestoreException>()
                .firstOrNull()
            if (firestoreError == null && error is CancellationException) throw error
            Log.w(TAG, "Profile stream error", firestoreError ?: error)
            emit(null)
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), null)

    val sessionsState: StateFlow<UiState<List<FreestyleSession>>> =
        sessionRepository.observeSessions(currentUserId)
            .map<List<FreestyleSession>, UiState<List<FreestyleSession>>> { UiState.Success(it) }
            .catch { error ->
                val firestoreError = generateSequence(error) { it.cause }
                    .filterIsInstance<FirebaseFirestoreException>()
                    .firstOrNull()
                if (firestoreError == null && error is CancellationException) throw error
                val root = firestoreError ?: error
                Log.w(TAG, "Sessions stream error", root)
                emit(UiState.Error(root.message ?: "Failed to sync studio sessions"))
            }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), UiState.Loading)

    val releasesState: StateFlow<UiState<List<DistributionRelease>>> =
        sessionRepository.observeReleases(currentUserId)
            .map<List<DistributionRelease>, UiState<List<DistributionRelease>>> { UiState.Success(it) }
            .catch { error ->
                val firestoreError = generateSequence(error) { it.cause }
                    .filterIsInstance<FirebaseFirestoreException>()
                    .firstOrNull()
                if (firestoreError == null && error is CancellationException) throw error
                val root = firestoreError ?: error
                Log.w(TAG, "Releases stream error", root)
                emit(UiState.Error(root.message ?: "Failed to sync releases"))
            }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), UiState.Loading)

    private val _recoveredRecordings = MutableStateFlow<List<RecoveredRecording>>(emptyList())
    val recoveredRecordings: StateFlow<List<RecoveredRecording>> = _recoveredRecordings.asStateFlow()

    private val _selectedSessionId = MutableStateFlow<String?>(null)
    val selectedSessionId: StateFlow<String?> = _selectedSessionId.asStateFlow()

    private val _editableSession = MutableStateFlow<FreestyleSession?>(null)
    val editableSession: StateFlow<FreestyleSession?> = _editableSession.asStateFlow()

    private val _selectedTelemetry = MutableStateFlow<VocalTelemetry?>(null)
    val selectedTelemetry: StateFlow<VocalTelemetry?> = _selectedTelemetry.asStateFlow()

    private val _aiTaskState = MutableStateFlow<AiTaskState>(AiTaskState.Idle)
    val aiTaskState: StateFlow<AiTaskState> = _aiTaskState.asStateFlow()

    private val _exportTaskState = MutableStateFlow<ExportTaskState>(ExportTaskState.Idle)
    val exportTaskState: StateFlow<ExportTaskState> = _exportTaskState.asStateFlow()

    private val _bypassDsp = MutableStateFlow(false)
    val bypassDsp: StateFlow<Boolean> = _bypassDsp.asStateFlow()

    private val _isImportingBeat = MutableStateFlow(false)
    val isImportingBeat: StateFlow<Boolean> = _isImportingBeat.asStateFlow()

    private val _uiMessages = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val uiMessages: SharedFlow<String> = _uiMessages.asSharedFlow()

    private val _openMixTabTrigger = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val openMixTabTrigger: SharedFlow<String> = _openMixTabTrigger.asSharedFlow()

    init {
        viewModelScope.launch {
            sessionRepository.ensureProfile(defaultDisplayName)
            _recoveredRecordings.value = audioManager.scanRecoveredRecordings()
        }
        viewModelScope.launch {
            audioManager.captureCompletedEvents.collect { event ->
                finalizeCapturedTake(event)
            }
        }
        viewModelScope.launch {
            audioManager.captureErrors.collect { err ->
                _uiMessages.tryEmit(err)
            }
        }
    }

    fun activeBeat(prefs: StudioPreferences): BuiltInBeat {
        if (prefs.selectedBeatId == "beat_imported" && !prefs.importedBeatPath.isNullOrBlank()) {
            return BuiltInBeat(
                id = "beat_imported",
                title = prefs.importedBeatName ?: "Imported Beat",
                bpm = prefs.importedBeatBpm,
                genre = "Custom Audio",
                keySignature = "User Stem",
                patternId = 0,
                coverResId = R.drawable.img_beat_cover_1,
                isImported = true,
                importedPcmPath = prefs.importedBeatPath
            )
        }
        return DefaultStudioBeats.firstOrNull { it.id == prefs.selectedBeatId } ?: DefaultStudioBeats.first()
    }

    fun selectBeat(beatId: String) {
        viewModelScope.launch {
            audioManager.stopBeatAudition()
            preferencesStore.setSelectedBeat(beatId)
        }
    }

    fun toggleBeatAudition() {
        val current = meterState.value
        if (current.isRecording) return
        if (current.isAuditioningBeat) {
            audioManager.stopBeatAudition()
        } else {
            audioManager.startBeatAudition(activeBeat(preferences.value))
        }
    }

    fun importLocalBeat(uri: Uri, displayName: String) {
        viewModelScope.launch {
            _isImportingBeat.value = true
            val result = audioManager.importBeatUri(uri)
            _isImportingBeat.value = false
            result.onSuccess { (pcmFile, _) ->
                val cleanName = displayName.substringBeforeLast('.').ifBlank { "Imported Beat" }.take(80)
                preferencesStore.setImportedBeat(pcmFile.absolutePath, cleanName, 120)
                _uiMessages.tryEmit("Imported \"$cleanName\" ready for zero-latency studio capture.")
            }.onFailure { e ->
                _uiMessages.tryEmit(e.localizedMessage ?: "Could not decode selected audio file.")
            }
        }
    }

    fun startRecording(projectionCode: Int = 0, projectionData: Intent? = null) {
        val prefs = preferences.value
        val beat = activeBeat(prefs)
        val sessionId = "cut_${System.currentTimeMillis()}"
        audioManager.startRecording(
            sessionId = sessionId,
            beat = beat,
            routingMode = prefs.routingMode,
            bufferMode = prefs.bufferMode,
            hardwareNs = prefs.hardwareNsEnabled,
            hardwareAec = prefs.hardwareAecEnabled,
            projectionCode = projectionCode,
            projectionData = projectionData
        )
    }

    fun togglePauseRecording() {
        audioManager.togglePauseRecording()
    }

    fun stopRecording() {
        audioManager.stopRecording()
    }

    private suspend fun finalizeCapturedTake(event: CaptureCompletedEvent) {
        val telemetry = audioManager.analyzeSession(event.sessionId, event.sampleRate)
        val prefs = preferences.value
        val nextCount = ((sessionsState.value as? UiState.Success)?.data?.size ?: 0) + 1
        val newSession = FreestyleSession(
            id = event.sessionId,
            userId = currentUserId,
            title = "Freestyle Cut #$nextCount",
            beatName = event.beatName,
            beatBpm = event.beatBpm,
            routingMode = event.routingMode,
            durationMs = telemetry.durationMs.coerceAtLeast(event.durationMs),
            sampleRate = event.sampleRate.toLong(),
            noiseFloorDb = telemetry.noiseFloorDb,
            peakDb = telemetry.peakDb,
            targetLufs = prefs.defaultTargetLufs,
            autoNormalizeEnabled = true,
            status = SessionStatus.RAW.name
        )
        val res = sessionRepository.createSession(event.sessionId, newSession)
        if (res.isSuccess) {
            selectSession(newSession)
            _uiMessages.tryEmit("Saved \"${newSession.title}\" (${telemetry.durationMs / 1000}s) to studio & cloud.")
            _openMixTabTrigger.tryEmit(event.sessionId)
        } else {
            _uiMessages.tryEmit("Saved locally, cloud sync pending: ${res.exceptionOrNull()?.localizedMessage}")
        }
    }

    fun recoverInterruptedRecording(rec: RecoveredRecording) {
        viewModelScope.launch {
            audioManager.dismissRecoveredRecording(rec.sessionId, deleteFiles = false)
            _recoveredRecordings.value = _recoveredRecordings.value.filterNot { it.sessionId == rec.sessionId }
            finalizeCapturedTake(
                CaptureCompletedEvent(
                    sessionId = rec.sessionId,
                    beatName = rec.beatName,
                    beatBpm = rec.beatBpm,
                    routingMode = rec.routingMode,
                    durationMs = rec.durationMs,
                    sampleRate = rec.sampleRate
                )
            )
        }
    }

    fun discardRecoveredRecording(rec: RecoveredRecording) {
        audioManager.dismissRecoveredRecording(rec.sessionId, deleteFiles = true)
        _recoveredRecordings.value = _recoveredRecordings.value.filterNot { it.sessionId == rec.sessionId }
    }

    fun selectSession(session: FreestyleSession) {
        _selectedSessionId.value = session.id
        _editableSession.value = session
        _aiTaskState.value = AiTaskState.Idle
        _exportTaskState.value = ExportTaskState.Idle
        viewModelScope.launch {
            if (audioManager.hasLocalAudio(session.id)) {
                _selectedTelemetry.value = audioManager.analyzeSession(
                    session.id,
                    session.sampleRate.toInt().coerceAtLeast(16000)
                )
            } else {
                _selectedTelemetry.value = null
            }
        }
    }

    fun hasLocalAudioForSession(sessionId: String): Boolean = audioManager.hasLocalAudio(sessionId)

    fun updateEditableSession(transform: (FreestyleSession) -> FreestyleSession) {
        val current = _editableSession.value ?: return
        val updated = transform(current)
        _editableSession.value = updated
        if (playbackState.value.isPlaying && playbackState.value.sessionId == updated.id) {
            audioManager.updateLiveMix(
                session = updated,
                bypassDsp = _bypassDsp.value,
                estimatedLufs = _selectedTelemetry.value?.estimatedLufs ?: -20.0
            )
        }
    }

    fun toggleBypassDsp() {
        val next = !_bypassDsp.value
        _bypassDsp.value = next
        val session = _editableSession.value ?: return
        if (playbackState.value.isPlaying && playbackState.value.sessionId == session.id) {
            audioManager.updateLiveMix(
                session = session,
                bypassDsp = next,
                estimatedLufs = _selectedTelemetry.value?.estimatedLufs ?: -20.0
            )
        }
    }

    fun togglePlayback(session: FreestyleSession) {
        val current = playbackState.value
        if (current.isPlaying && current.sessionId == session.id) {
            audioManager.stopPlayback()
        } else {
            if (!audioManager.hasLocalAudio(session.id)) {
                _uiMessages.tryEmit("Raw PCM stem for this session is stored on the original recording device.")
                return
            }
            audioManager.playSession(
                session = session,
                bypassDsp = _bypassDsp.value,
                estimatedLufs = _selectedTelemetry.value?.estimatedLufs ?: -20.0
            )
        }
    }

    fun seekPlayback(positionMs: Long) {
        val sr = _editableSession.value?.sampleRate?.toInt() ?: 44100
        audioManager.seekPlayback(positionMs, sr)
    }

    fun saveMixSettings() {
        val session = _editableSession.value ?: return
        viewModelScope.launch {
            val res = sessionRepository.updateMixSettings(session)
            if (res.isSuccess) {
                _uiMessages.tryEmit("Mix & Mastering chain synced to cloud.")
            } else {
                _uiMessages.tryEmit(res.exceptionOrNull()?.localizedMessage ?: "Failed to save mix settings.")
            }
        }
    }

    fun runAiCleanupAndMastering() {
        val session = _editableSession.value ?: return
        viewModelScope.launch {
            _aiTaskState.value = AiTaskState.Analyzing
            val telemetry = _selectedTelemetry.value ?: if (audioManager.hasLocalAudio(session.id)) {
                audioManager.analyzeSession(session.id, session.sampleRate.toInt().coerceAtLeast(16000))
            } else null
            val snippet = if (audioManager.hasLocalAudio(session.id)) {
                audioManager.buildAiPreviewSnippet(session.id, session.sampleRate.toInt().coerceAtLeast(16000))
            } else null

            val result = aiRepository.analyzeAndRecommendMaster(session, telemetry, snippet)
            result.onSuccess { suggestion ->
                _aiTaskState.value = AiTaskState.Ready(suggestion)
                // Apply immediately to live mix & persist to Firestore
                val updated = session.copy(
                    noiseGateDb = suggestion.recommendedNoiseGateDb,
                    highPassHz = suggestion.recommendedHighPassHz,
                    eqLowDb = suggestion.recommendedEqLowDb,
                    eqMidDb = suggestion.recommendedEqMidDb,
                    eqHighDb = suggestion.recommendedEqHighDb,
                    compThresholdDb = suggestion.recommendedCompThresholdDb,
                    compRatio = suggestion.recommendedCompRatio,
                    targetLufs = suggestion.recommendedTargetLufs,
                    autoNormalizeEnabled = true,
                    aiCleanedApplied = true,
                    aiSummary = "${suggestion.cleanupSummary}\n${suggestion.mixCritique}",
                    status = SessionStatus.MASTERED.name
                )
                _editableSession.value = updated
                if (playbackState.value.isPlaying && playbackState.value.sessionId == updated.id) {
                    audioManager.updateLiveMix(updated, _bypassDsp.value, telemetry?.estimatedLufs ?: -20.0)
                }
                sessionRepository.applyAiCleanupPreset(session.id, suggestion)
                _uiMessages.tryEmit("AI Mastering applied & synced!")
            }.onFailure { err ->
                _aiTaskState.value = AiTaskState.Error(err.localizedMessage ?: "AI analysis failed.")
            }
        }
    }

    fun exportMaster(format: ExportFormat) {
        val session = _editableSession.value ?: return
        viewModelScope.launch {
            _exportTaskState.value = ExportTaskState.Rendering(format)
            val estLufs = _selectedTelemetry.value?.estimatedLufs ?: -20.0
            val result = audioManager.exportMaster(session, format, estLufs)
            result.onSuccess { exportResult ->
                _exportTaskState.value = ExportTaskState.Done(exportResult)
                _uiMessages.tryEmit("Exported ${format.label} (${exportResult.sizeBytes / 1024} KB)")
            }.onFailure { err ->
                _exportTaskState.value = ExportTaskState.Error(err.localizedMessage ?: "Export failed.")
            }
        }
    }

    fun deleteSession(session: FreestyleSession) {
        viewModelScope.launch {
            if (playbackState.value.sessionId == session.id) {
                audioManager.stopPlayback()
            }
            audioManager.deleteLocalAudio(session.id)
            val res = sessionRepository.deleteSession(session.id)
            if (_selectedSessionId.value == session.id) {
                _selectedSessionId.value = null
                _editableSession.value = null
                _selectedTelemetry.value = null
            }
            if (res.isFailure) {
                _uiMessages.tryEmit(res.exceptionOrNull()?.localizedMessage ?: "Failed to delete session.")
            }
        }
    }

    fun saveDistributionRelease(
        session: FreestyleSession,
        trackTitle: String,
        artistName: String,
        genre: String,
        moodTags: String,
        bioPitch: String,
        targetPlatform: String,
        masteredFormat: ExportFormat
    ) {
        viewModelScope.launch {
            val releaseId = "rel_${System.currentTimeMillis()}"
            val release = DistributionRelease(
                id = releaseId,
                userId = currentUserId,
                sessionId = session.id,
                trackTitle = trackTitle,
                artistName = artistName,
                genre = genre,
                moodTags = moodTags.ifBlank { null },
                bioPitch = bioPitch.ifBlank { null },
                targetPlatform = targetPlatform,
                masteredFormat = when (masteredFormat) {
                    ExportFormat.WAV_16 -> "WAV_16"
                    ExportFormat.M4A_256 -> "M4A_256"
                    else -> "WAV_24"
                },
                lufsVerified = session.autoNormalizeEnabled,
                status = ReleaseStatus.READY.name
            )
            val res = sessionRepository.createRelease(releaseId, release)
            if (res.isSuccess) {
                _uiMessages.tryEmit("Release \"$trackTitle\" prepared for $targetPlatform!")
            } else {
                _uiMessages.tryEmit(res.exceptionOrNull()?.localizedMessage ?: "Failed to save release draft.")
            }
        }
    }

    fun markReleaseDispatched(releaseId: String) {
        viewModelScope.launch {
            sessionRepository.markReleaseDispatched(releaseId)
        }
    }

    fun setRoutingMode(mode: CaptureRoutingMode) {
        viewModelScope.launch { preferencesStore.setRoutingMode(mode) }
    }

    fun setBufferMode(mode: BufferPerformanceMode) {
        viewModelScope.launch {
            preferencesStore.setBufferMode(mode)
            val alias = profileState.value?.artistAlias ?: "Studio Artist"
            val lufs = profileState.value?.defaultTargetLufs ?: -14.0
            sessionRepository.updateProfile(alias, mode, lufs)
        }
    }

    fun setHardwareProcessing(nsEnabled: Boolean, aecEnabled: Boolean) {
        viewModelScope.launch { preferencesStore.setHardwareProcessing(nsEnabled, aecEnabled) }
    }

    fun updateArtistProfile(alias: String, bufferMode: BufferPerformanceMode, defaultLufs: Double) {
        viewModelScope.launch {
            preferencesStore.setBufferMode(bufferMode)
            preferencesStore.setDefaultTargetLufs(defaultLufs)
            val res = sessionRepository.updateProfile(alias, bufferMode, defaultLufs)
            if (res.isSuccess) {
                _uiMessages.tryEmit("Studio profile & audio engine saved.")
            } else {
                _uiMessages.tryEmit(res.exceptionOrNull()?.localizedMessage ?: "Profile update failed.")
            }
        }
    }

    override fun onCleared() {
        audioManager.release()
        super.onCleared()
    }

    private companion object {
        const val TAG = "StudioViewModel"
    }
}
