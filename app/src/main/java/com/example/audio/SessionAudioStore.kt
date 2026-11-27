package com.example.audio

import android.content.Context
import com.example.model.RecoveredRecording
import com.example.model.VocalTelemetry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.sqrt

object SessionAudioStore {

    fun sessionsRoot(context: Context): File =
        File(context.filesDir, "sessions").apply { mkdirs() }

    fun exportsRoot(context: Context): File =
        File(context.filesDir, "exports").apply { mkdirs() }

    fun importedBeatsRoot(context: Context): File =
        File(context.filesDir, "imported_beats").apply { mkdirs() }

    fun sessionDir(context: Context, sessionId: String): File =
        File(sessionsRoot(context), sessionId).apply { mkdirs() }

    fun vocalPcmFile(context: Context, sessionId: String): File =
        File(sessionDir(context, sessionId), "vocal_raw.pcm")

    fun beatPcmFile(context: Context, sessionId: String): File =
        File(sessionDir(context, sessionId), "beat_stem.pcm")

    fun checkpointFile(context: Context, sessionId: String): File =
        File(sessionDir(context, sessionId), "recovery_checkpoint.json")

    fun writeCheckpoint(
        context: Context,
        sessionId: String,
        beatName: String,
        beatBpm: Long,
        routingMode: String,
        sampleRate: Int,
        durationMs: Long,
        active: Boolean
    ) {
        try {
            val file = checkpointFile(context, sessionId)
            val json = JSONObject().apply {
                put("sessionId", sessionId)
                put("beatName", beatName)
                put("beatBpm", beatBpm)
                put("routingMode", routingMode)
                put("sampleRate", sampleRate)
                put("durationMs", durationMs)
                put("active", active)
                put("updatedAtMs", System.currentTimeMillis())
            }
            file.writeText(json.toString())
        } catch (_: Exception) {
        }
    }

    fun clearCheckpoint(context: Context, sessionId: String) {
        try {
            checkpointFile(context, sessionId).delete()
        } catch (_: Exception) {
        }
    }

    suspend fun scanRecoveredRecordings(context: Context): List<RecoveredRecording> =
        withContext(Dispatchers.IO) {
            val root = sessionsRoot(context)
            val dirs = root.listFiles() ?: return@withContext emptyList()
            val recovered = mutableListOf<RecoveredRecording>()
            for (dir in dirs) {
                if (!dir.isDirectory) continue
                val cp = File(dir, "recovery_checkpoint.json")
                val vocal = File(dir, "vocal_raw.pcm")
                if (cp.exists() && vocal.exists() && vocal.length() > 4096L) {
                    try {
                        val json = JSONObject(cp.readText())
                        if (json.optBoolean("active", false)) {
                            val sr = json.optInt("sampleRate", 44100).coerceAtLeast(16000)
                            val computedMs = (vocal.length() / 2L) * 1000L / sr
                            val beat = File(dir, "beat_stem.pcm")
                            recovered.add(
                                RecoveredRecording(
                                    sessionId = json.optString("sessionId", dir.name),
                                    vocalPcmPath = vocal.absolutePath,
                                    beatPcmPath = if (beat.exists() && beat.length() > 0L) beat.absolutePath else null,
                                    durationMs = computedMs.coerceAtLeast(json.optLong("durationMs", 0L)),
                                    beatName = json.optString("beatName", "Recovered Beat"),
                                    beatBpm = json.optLong("beatBpm", 120L),
                                    routingMode = json.optString("routingMode", "DUAL_STEM_INTERNAL"),
                                    sampleRate = sr
                                )
                            )
                        }
                    } catch (_: Exception) {
                    }
                }
            }
            recovered
        }

    suspend fun analyzeVocalTelemetry(
        context: Context,
        sessionId: String,
        sampleRate: Int = 44100
    ): VocalTelemetry = withContext(Dispatchers.IO) {
        val vocalFile = vocalPcmFile(context, sessionId)
        if (!vocalFile.exists() || vocalFile.length() < 2) {
            return@withContext VocalTelemetry(
                durationMs = 0L,
                noiseFloorDb = -60.0,
                peakDb = -60.0,
                rmsDb = -60.0,
                crestFactorDb = 0.0,
                estimatedLufs = -60.0,
                clippedSamples = 0,
                waveformBars = List(48) { 0.05f }
            )
        }

        val totalBytes = vocalFile.length()
        val totalSamples = totalBytes / 2L
        val durationMs = (totalSamples * 1000L) / sampleRate.coerceAtLeast(16000)
        val frameSamples = (sampleRate * 0.05).toInt().coerceAtLeast(512)
        val frameRmsList = ArrayList<Double>()
        val allPeaks = ArrayList<Float>()

        var maxAbs = 0
        var sumSquares = 0.0
        var clipped = 0
        var frameSumSq = 0.0
        var frameCount = 0

        val byteBuf = ByteArray(16384)
        BufferedInputStream(FileInputStream(vocalFile), 32768).use { bis ->
            while (true) {
                val read = bis.read(byteBuf)
                if (read <= 0) break
                val pairs = read / 2
                for (i in 0 until pairs) {
                    val lo = byteBuf[i * 2].toInt() and 0xFF
                    val hi = byteBuf[i * 2 + 1].toInt()
                    val sample = ((hi shl 8) or lo).toShort().toInt()
                    val absS = abs(sample)
                    if (absS > maxAbs) maxAbs = absS
                    if (absS >= 32700) clipped++
                    val norm = sample / 32768.0
                    sumSquares += norm * norm
                    frameSumSq += norm * norm
                    frameCount++
                    if (frameCount >= frameSamples) {
                        val fRms = sqrt(frameSumSq / frameCount)
                        frameRmsList.add(fRms)
                        allPeaks.add(fRms.toFloat())
                        frameSumSq = 0.0
                        frameCount = 0
                    }
                }
            }
        }

        val globalRms = sqrt((sumSquares / totalSamples.coerceAtLeast(1L)).coerceAtLeast(1e-12))
        val rmsDb = (20.0 * log10(globalRms)).coerceIn(-90.0, 0.0)
        val peakDb = (20.0 * log10((maxAbs / 32768.0).coerceAtLeast(1e-6))).coerceIn(-90.0, 0.0)
        val sortedFrames = frameRmsList.sorted()
        val floorSample = if (sortedFrames.isNotEmpty()) {
            val idx = (sortedFrames.size * 0.15).toInt().coerceIn(0, sortedFrames.lastIndex)
            sortedFrames[idx].coerceAtLeast(1e-5)
        } else 1e-4
        val noiseFloorDb = (20.0 * log10(floorSample)).coerceIn(-90.0, -10.0)
        val crest = (peakDb - rmsDb).coerceAtLeast(0.0)
        val estimatedLufs = (rmsDb - 0.8).coerceIn(-70.0, 0.0)

        // Downsample to 48 bars for crisp Studio Waveform UI
        val targetBars = 48
        val bars = if (allPeaks.isEmpty()) {
            List(targetBars) { 0.05f }
        } else {
            val step = (allPeaks.size.toFloat() / targetBars).coerceAtLeast(1f)
            List(targetBars) { barIdx ->
                val start = (barIdx * step).toInt().coerceIn(0, allPeaks.lastIndex)
                val end = (((barIdx + 1) * step).toInt()).coerceIn(start + 1, allPeaks.size)
                var maxBar = 0.05f
                for (j in start until end) {
                    val v = (allPeaks[j] * 3.2f).coerceIn(0.05f, 1.0f)
                    if (v > maxBar) maxBar = v
                }
                maxBar
            }
        }

        VocalTelemetry(
            durationMs = durationMs,
            noiseFloorDb = noiseFloorDb,
            peakDb = peakDb,
            rmsDb = rmsDb,
            crestFactorDb = crest,
            estimatedLufs = estimatedLufs,
            clippedSamples = clipped,
            waveformBars = bars
        )
    }

    /**
     * Generates a compact 16kHz 16-bit WAV snippet (max ~15 seconds, < 500KB)
     * so Firebase AI Logic can optionally inspect the real freestyle vocal audio.
     */
    suspend fun buildAiPreviewWavSnippet(
        context: Context,
        sessionId: String,
        sourceSampleRate: Int = 44100
    ): ByteArray? = withContext(Dispatchers.IO) {
        val vocalFile = vocalPcmFile(context, sessionId)
        if (!vocalFile.exists() || vocalFile.length() < 4096L) return@withContext null

        val maxSourceSamples = sourceSampleRate * 15 // up to 15s
        val stride = (sourceSampleRate / 16000).coerceAtLeast(1)
        val targetRate = sourceSampleRate / stride
        val pcmOut = ByteArrayOutputStream()
        val buf = ByteArray(16384)
        var sampleCounter = 0

        FileInputStream(vocalFile).use { fis ->
            while (sampleCounter < maxSourceSamples) {
                val read = fis.read(buf)
                if (read <= 0) break
                val pairs = read / 2
                for (i in 0 until pairs) {
                    if (sampleCounter >= maxSourceSamples) break
                    if (sampleCounter % stride == 0) {
                        pcmOut.write(buf[i * 2].toInt())
                        pcmOut.write(buf[i * 2 + 1].toInt())
                    }
                    sampleCounter++
                }
            }
        }

        val pcmBytes = pcmOut.toByteArray()
        if (pcmBytes.size < 1024) return@withContext null
        val header = buildWavHeader(
            pcmDataSize = pcmBytes.size.toLong(),
            sampleRate = targetRate,
            channels = 1,
            bitsPerSample = 16
        )
        header + pcmBytes
    }

    fun deleteSessionAudio(context: Context, sessionId: String) {
        try {
            File(sessionsRoot(context), sessionId).deleteRecursively()
        } catch (_: Exception) {
        }
    }

    fun buildWavHeader(
        pcmDataSize: Long,
        sampleRate: Int,
        channels: Int,
        bitsPerSample: Int
    ): ByteArray {
        val byteRate = sampleRate.toLong() * channels * bitsPerSample / 8L
        val blockAlign = (channels * bitsPerSample / 8)
        val totalDataLen = pcmDataSize + 36L
        return ByteArray(44).apply {
            this[0] = 'R'.code.toByte()
            this[1] = 'I'.code.toByte()
            this[2] = 'F'.code.toByte()
            this[3] = 'F'.code.toByte()
            writeIntLe(this, 4, totalDataLen.toInt())
            this[8] = 'W'.code.toByte()
            this[9] = 'A'.code.toByte()
            this[10] = 'V'.code.toByte()
            this[11] = 'E'.code.toByte()
            this[12] = 'f'.code.toByte()
            this[13] = 'm'.code.toByte()
            this[14] = 't'.code.toByte()
            this[15] = ' '.code.toByte()
            writeIntLe(this, 16, 16)
            writeShortLe(this, 20, 1) // PCM
            writeShortLe(this, 22, channels)
            writeIntLe(this, 24, sampleRate)
            writeIntLe(this, 28, byteRate.toInt())
            writeShortLe(this, 32, blockAlign)
            writeShortLe(this, 34, bitsPerSample)
            this[36] = 'd'.code.toByte()
            this[37] = 'a'.code.toByte()
            this[38] = 't'.code.toByte()
            this[39] = 'a'.code.toByte()
            writeIntLe(this, 40, pcmDataSize.toInt())
        }
    }

    private fun writeIntLe(buf: ByteArray, offset: Int, value: Int) {
        buf[offset] = (value and 0xFF).toByte()
        buf[offset + 1] = ((value ushr 8) and 0xFF).toByte()
        buf[offset + 2] = ((value ushr 16) and 0xFF).toByte()
        buf[offset + 3] = ((value ushr 24) and 0xFF).toByte()
    }

    private fun writeShortLe(buf: ByteArray, offset: Int, value: Int) {
        buf[offset] = (value and 0xFF).toByte()
        buf[offset + 1] = ((value ushr 8) and 0xFF).toByte()
    }
}
