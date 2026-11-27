package com.example.model

import androidx.annotation.Keep
import com.example.R
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentId
import com.google.firebase.firestore.IgnoreExtraProperties
import com.google.firebase.firestore.ServerTimestamp

enum class BufferPerformanceMode(val label: String, val description: String, val framesMultiplier: Int) {
    LOW_LATENCY("Low Latency", "Minimum buffer for responsive live monitoring", 2),
    ECO_LOW_CPU("Eco Low-CPU", "Larger ring buffer for older/slower devices", 6);

    companion object {
        fun fromName(raw: String?): BufferPerformanceMode =
            entries.firstOrNull { it.name == raw } ?: LOW_LATENCY
    }
}

enum class CaptureRoutingMode(val label: String, val subtitle: String) {
    DUAL_STEM_INTERNAL("Dual-Stem Studio", "Plays beat & captures mic into isolated sample-aligned stems"),
    EXTERNAL_PLAYBACK_CAPTURE("App Audio + Mic", "Captures other music apps via MediaProjection + voice (Android 10+)"),
    MIC_ONLY("Raw Booth Mic", "Acoustic vocal & room speaker capture without internal beat bus");

    companion object {
        fun fromName(raw: String?): CaptureRoutingMode =
            entries.firstOrNull { it.name == raw } ?: DUAL_STEM_INTERNAL
    }
}

enum class SessionStatus(val label: String) {
    RAW("Raw Cut"),
    MIXED("Mixed"),
    MASTERED("Mastered");

    companion object {
        fun fromName(raw: String?): SessionStatus =
            entries.firstOrNull { it.name == raw } ?: RAW
    }
}

enum class ReleaseStatus(val label: String) {
    DRAFT("Draft"),
    READY("Ready"),
    DISPATCHED("Submitted");

    companion object {
        fun fromName(raw: String?): ReleaseStatus =
            entries.firstOrNull { it.name == raw } ?: DRAFT
    }
}

enum class ExportFormat(val label: String, val extension: String, val mimeType: String) {
    WAV_24("24-bit Studio WAV", "wav", "audio/wav"),
    WAV_16("16-bit CD WAV", "wav", "audio/wav"),
    M4A_256("AAC 256kbps M4A", "m4a", "audio/mp4"),
    VOCAL_STEM_WAV("Cleaned Vocal Stem WAV", "wav", "audio/wav");

    companion object {
        fun fromName(raw: String?): ExportFormat =
            entries.firstOrNull { it.name == raw } ?: WAV_24
    }
}

@Keep
@IgnoreExtraProperties
data class StudioProfile(
    @DocumentId val id: String = "",
    val userId: String = "",
    val artistAlias: String = "Artist",
    val preferredBufferMode: String = BufferPerformanceMode.LOW_LATENCY.name,
    val defaultTargetLufs: Double = -14.0,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class FreestyleSession(
    @DocumentId val id: String = "",
    val userId: String = "",
    val title: String = "Untitled Freestyle",
    val beatName: String = "Obsidian Trap 140",
    val beatBpm: Long = 140L,
    val routingMode: String = CaptureRoutingMode.DUAL_STEM_INTERNAL.name,
    val durationMs: Long = 0L,
    val sampleRate: Long = 44100L,
    val noiseFloorDb: Double = -55.0,
    val peakDb: Double = -3.0,
    val vocalGainDb: Double = 1.5,
    val beatGainDb: Double = -2.5,
    val latencyOffsetMs: Long = 0L,
    val noiseGateDb: Double = -48.0,
    val highPassHz: Long = 85L,
    val eqLowDb: Double = -1.0,
    val eqMidDb: Double = 2.0,
    val eqHighDb: Double = 2.5,
    val compThresholdDb: Double = -18.0,
    val compRatio: Double = 3.2,
    val targetLufs: Double = -14.0,
    val autoNormalizeEnabled: Boolean = true,
    val aiCleanedApplied: Boolean = false,
    val aiSummary: String? = null,
    val status: String = SessionStatus.RAW.name,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class DistributionRelease(
    @DocumentId val id: String = "",
    val userId: String = "",
    val sessionId: String = "",
    val trackTitle: String = "",
    val artistName: String = "",
    val genre: String = "Hip-Hop / Rap",
    val moodTags: String? = null,
    val bioPitch: String? = null,
    val targetPlatform: String = "SoundCloud",
    val masteredFormat: String = "WAV_24",
    val lufsVerified: Boolean = true,
    val status: String = ReleaseStatus.DRAFT.name,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

data class BuiltInBeat(
    val id: String,
    val title: String,
    val bpm: Int,
    val genre: String,
    val keySignature: String,
    val patternId: Int,
    val coverResId: Int,
    val isImported: Boolean = false,
    val importedPcmPath: String? = null
)

val DefaultStudioBeats = listOf(
    BuiltInBeat(
        id = "beat_obsidian_trap",
        title = "Obsidian Trap 140",
        bpm = 140,
        genre = "Dark Trap",
        keySignature = "F Minor",
        patternId = 0,
        coverResId = R.drawable.img_beat_cover_1
    ),
    BuiltInBeat(
        id = "beat_midnight_lofi",
        title = "Midnight Tape 88",
        bpm = 88,
        genre = "Lo-Fi Soul",
        keySignature = "D Minor",
        patternId = 1,
        coverResId = R.drawable.img_beat_cover_2
    ),
    BuiltInBeat(
        id = "beat_neon_drill",
        title = "Neon Drill 144",
        bpm = 144,
        genre = "UK / NY Drill",
        keySignature = "C# Minor",
        patternId = 2,
        coverResId = R.drawable.img_beat_cover_1
    ),
    BuiltInBeat(
        id = "beat_boom_bap",
        title = "Concrete 92",
        bpm = 92,
        genre = "Boom Bap",
        keySignature = "G Minor",
        patternId = 3,
        coverResId = R.drawable.img_beat_cover_2
    )
)

data class AudioMeterState(
    val isRecording: Boolean = false,
    val isPaused: Boolean = false,
    val isAuditioningBeat: Boolean = false,
    val elapsedMs: Long = 0L,
    val vocalRmsDb: Float = -60f,
    val vocalPeakDb: Float = -60f,
    val beatRmsDb: Float = -60f,
    val isClipping: Boolean = false,
    val bufferUnderruns: Int = 0,
    val recentWaveform: List<Float> = List(40) { 0.04f },
    val activeSessionId: String? = null
)

data class RecoveredRecording(
    val sessionId: String,
    val vocalPcmPath: String,
    val beatPcmPath: String?,
    val durationMs: Long,
    val beatName: String,
    val beatBpm: Long,
    val routingMode: String,
    val sampleRate: Int
)

data class VocalTelemetry(
    val durationMs: Long,
    val noiseFloorDb: Double,
    val peakDb: Double,
    val rmsDb: Double,
    val crestFactorDb: Double,
    val estimatedLufs: Double,
    val clippedSamples: Int,
    val waveformBars: List<Float>
)

data class AiMasteringSuggestion(
    val recommendedNoiseGateDb: Double,
    val recommendedHighPassHz: Long,
    val recommendedEqLowDb: Double,
    val recommendedEqMidDb: Double,
    val recommendedEqHighDb: Double,
    val recommendedCompThresholdDb: Double,
    val recommendedCompRatio: Double,
    val recommendedTargetLufs: Double,
    val cleanupSummary: String,
    val mixCritique: String,
    val suggestedTrackTitle: String,
    val suggestedGenre: String,
    val suggestedMoodTags: String,
    val suggestedBioPitch: String
)

data class DistributionLiaison(
    val id: String,
    val name: String,
    val category: String,
    val costLabel: String,
    val description: String,
    val uploadUrl: String,
    val audioSpecNote: String
)

val StreamingAndDistributionLiaisons = listOf(
    DistributionLiaison(
        id = "soundcloud",
        name = "SoundCloud",
        category = "Direct Streaming",
        costLabel = "Free Tier",
        description = "Instant public freestyle drops, waveform comments, and embeddable player links.",
        uploadUrl = "https://soundcloud.com/upload",
        audioSpecNote = "Best with 24-bit WAV or 256kbps M4A"
    ),
    DistributionLiaison(
        id = "audiomack",
        name = "Audiomack",
        category = "Hip-Hop & Rap Streaming",
        costLabel = "Free Unlimited",
        description = "Zero-cost unlimited uploads with creator monetization & trending freestyle charts.",
        uploadUrl = "https://audiomack.com/upload",
        audioSpecNote = "44.1kHz WAV / M4A at -14 LUFS"
    ),
    DistributionLiaison(
        id = "routenote",
        name = "RouteNote",
        category = "Mainstream DSP Distribution",
        costLabel = "Free Distribution (85% Royalties)",
        description = "Distribute to Spotify, Apple Music, TikTok, and YouTube Music with zero upfront fee.",
        uploadUrl = "https://routenote.com/",
        audioSpecNote = "Requires 16/24-bit 44.1kHz Stereo WAV"
    ),
    DistributionLiaison(
        id = "amuse",
        name = "Amuse",
        category = "Mobile-First Distributor",
        costLabel = "Free Start Plan",
        description = "Mobile-friendly distribution into major streaming platforms with split & analytics.",
        uploadUrl = "https://www.amuse.io/",
        audioSpecNote = "16-bit or 24-bit 44.1kHz WAV"
    ),
    DistributionLiaison(
        id = "bandcamp",
        name = "Bandcamp",
        category = "Direct-to-Fan Store",
        costLabel = "Free Artist Page",
        description = "Publish lossless masters, beat tapes, and direct supporter downloads.",
        uploadUrl = "https://bandcamp.com/artists",
        audioSpecNote = "Lossless 24-bit WAV recommended"
    )
)
