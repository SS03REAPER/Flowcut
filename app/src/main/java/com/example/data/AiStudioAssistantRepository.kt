package com.example.data

import android.util.Log
import com.example.model.AiMasteringSuggestion
import com.example.model.FreestyleSession
import com.example.model.VocalTelemetry
import com.google.firebase.Firebase
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.Schema
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withTimeout
import org.json.JSONObject

private const val TAG = "AiStudioAssistant"

class AiStudioAssistantRepository {

    private val masteringSchema = Schema.obj(
        properties = mapOf(
            "recommendedNoiseGateDb" to Schema.double(description = "Noise gate threshold in dBFS between -75.0 and -25.0"),
            "recommendedHighPassHz" to Schema.integer(description = "High-pass filter cutoff in Hz between 40 and 180"),
            "recommendedEqLowDb" to Schema.double(description = "Low shelf EQ gain at 100Hz in dB between -8.0 and 8.0"),
            "recommendedEqMidDb" to Schema.double(description = "Mid presence EQ gain at 2.5kHz in dB between -6.0 and 8.0"),
            "recommendedEqHighDb" to Schema.double(description = "High air shelf EQ gain at 8kHz in dB between -6.0 and 8.0"),
            "recommendedCompThresholdDb" to Schema.double(description = "Vocal compressor threshold in dBFS between -32.0 and -6.0"),
            "recommendedCompRatio" to Schema.double(description = "Vocal compressor ratio between 1.5 and 8.0"),
            "recommendedTargetLufs" to Schema.double(description = "Master target loudness in LUFS between -16.0 and -9.0"),
            "cleanupSummary" to Schema.string(description = "Concise 1-2 sentence technical summary of noise cleanup and dynamic range preservation"),
            "mixCritique" to Schema.string(description = "2-3 sentence actionable mixing and vocal delivery note for this freestyle cut"),
            "suggestedTrackTitle" to Schema.string(description = "Punchy release-ready track title"),
            "suggestedGenre" to Schema.string(description = "Primary streaming genre label"),
            "suggestedMoodTags" to Schema.string(description = "Comma-separated mood and style tags"),
            "suggestedBioPitch" to Schema.string(description = "Short playlist & social release pitch")
        )
    )

    private val model by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-3.8-flash",
            generationConfig = generationConfig {
                responseMimeType = "application/json"
                responseSchema = masteringSchema
            }
        )
    }

    suspend fun analyzeAndRecommendMaster(
        session: FreestyleSession,
        telemetry: VocalTelemetry?,
        audioPreviewBytes: ByteArray?
    ): Result<AiMasteringSuggestion> {
        return try {
            val durationSec = (telemetry?.durationMs ?: session.durationMs) / 1000.0
            val noiseFloor = telemetry?.noiseFloorDb ?: session.noiseFloorDb
            val peakDb = telemetry?.peakDb ?: session.peakDb
            val rmsDb = telemetry?.rmsDb ?: -20.0
            val crest = telemetry?.crestFactorDb ?: (peakDb - rmsDb).coerceAtLeast(3.0)
            val lufs = telemetry?.estimatedLufs ?: -18.0
            val clipped = telemetry?.clippedSamples ?: 0

            val promptText = """
                You are an expert hip-hop/rap mixing & mastering engineer inside FlowCut mobile DAW.
                Analyze this recorded freestyle vocal session and output optimal DSP cleanup, EQ, compression, and -14 LUFS mastering parameters that preserve dynamic range while eliminating room/speaker noise.
                
                Session Metadata:
                - Title: ${session.title}
                - Beat: ${session.beatName} (${session.beatBpm} BPM)
                - Routing Mode: ${session.routingMode}
                - Duration: ${"%.1f".format(durationSec)} seconds
                - Sample Rate: ${session.sampleRate} Hz
                
                Measured Acoustic Telemetry:
                - Vocal Noise Floor: ${"%.1f".format(noiseFloor)} dBFS
                - Vocal Peak Level: ${"%.1f".format(peakDb)} dBFS
                - Vocal Average RMS: ${"%.1f".format(rmsDb)} dBFS
                - Dynamic Crest Factor: ${"%.1f".format(crest)} dB
                - Current Integrated Loudness Estimate: ${"%.1f".format(lufs)} LUFS
                - Clipped Samples Detected: $clipped
                
                Keep noiseGateDb above the noise floor (+4 to +7 dB margin) without cutting soft syllables.
                Use highPassHz (70-130 Hz) to remove speaker/handling rumble.
                Provide crisp vocal clarity in eqMidDb/eqHighDb and musical compression without squashing dynamics.
            """.trimIndent()

            val response = withTimeout(60_000L) {
                if (audioPreviewBytes != null && audioPreviewBytes.size in 1024..8_000_000) {
                    model.generateContent(
                        content {
                            inlineData(audioPreviewBytes, "audio/wav")
                            text(promptText)
                        }
                    )
                } else {
                    model.generateContent(promptText)
                }
            }

            val jsonText = response.text
                ?: return Result.failure(IllegalStateException("AI Mastering assistant returned an empty response."))

            val json = JSONObject(jsonText)
            val suggestion = AiMasteringSuggestion(
                recommendedNoiseGateDb = json.optDouble("recommendedNoiseGateDb", -46.0).coerceIn(-80.0, -10.0),
                recommendedHighPassHz = json.optLong("recommendedHighPassHz", 95L).coerceIn(20L, 300L),
                recommendedEqLowDb = json.optDouble("recommendedEqLowDb", -1.5).coerceIn(-12.0, 12.0),
                recommendedEqMidDb = json.optDouble("recommendedEqMidDb", 2.5).coerceIn(-12.0, 12.0),
                recommendedEqHighDb = json.optDouble("recommendedEqHighDb", 3.0).coerceIn(-12.0, 12.0),
                recommendedCompThresholdDb = json.optDouble("recommendedCompThresholdDb", -18.0).coerceIn(-40.0, 0.0),
                recommendedCompRatio = json.optDouble("recommendedCompRatio", 3.5).coerceIn(1.0, 12.0),
                recommendedTargetLufs = json.optDouble("recommendedTargetLufs", -14.0).coerceIn(-24.0, -6.0),
                cleanupSummary = json.optString("cleanupSummary", "Cleaned room floor and balanced vocal presence."),
                mixCritique = json.optString("mixCritique", "Vocal sits cleanly above the beat pocket with preserved transients."),
                suggestedTrackTitle = json.optString("suggestedTrackTitle", session.title),
                suggestedGenre = json.optString("suggestedGenre", "Hip-Hop / Rap"),
                suggestedMoodTags = json.optString("suggestedMoodTags", "freestyle, raw, studio-cut"),
                suggestedBioPitch = json.optString("suggestedBioPitch", "One-take mobile studio freestyle mastered to -14 LUFS.")
            )
            Result.success(suggestion)
        } catch (e: TimeoutCancellationException) {
            Log.e(TAG, "AI Mastering analysis timed out", e)
            Result.failure(Exception("AI Mastering timed out after 60 seconds. Check connection or adjust DSP sliders manually."))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Firebase AI Logic mastering failed", e)
            Result.failure(Exception(e.localizedMessage ?: "AI Mastering assistant failed."))
        }
    }
}
