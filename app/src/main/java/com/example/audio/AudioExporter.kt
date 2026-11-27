package com.example.audio

import android.content.Context
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import androidx.core.content.FileProvider
import com.example.model.ExportFormat
import com.example.model.FreestyleSession
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.nio.ByteOrder

data class ExportResult(
    val file: File,
    val shareUri: Uri,
    val format: ExportFormat,
    val sizeBytes: Long
)

/**
 * Constant-memory streaming exporter supporting full-length freestyle renders
 * regardless of session duration (24-bit WAV, 16-bit WAV, 256kbps M4A AAC, or isolated Vocal Stem WAV).
 */
object AudioExporter {

    suspend fun exportSession(
        context: Context,
        session: FreestyleSession,
        format: ExportFormat,
        estimatedLufs: Double = -20.0
    ): Result<ExportResult> = withContext(Dispatchers.IO) {
        try {
            val vocalFile = SessionAudioStore.vocalPcmFile(context, session.id)
            if (!vocalFile.exists() || vocalFile.length() < 4) {
                return@withContext Result.failure(IllegalStateException("Local raw vocal audio file not found on this device."))
            }
            val beatFile = SessionAudioStore.beatPcmFile(context, session.id)
                .takeIf { it.exists() && it.length() > 4 && format != ExportFormat.VOCAL_STEM_WAV }

            val safeName = session.title
                .replace(Regex("[^a-zA-Z0-9_\\-]"), "_")
                .take(40)
                .ifBlank { "flowcut_master" }
            val outDir = SessionAudioStore.exportsRoot(context)
            val suffix = if (format == ExportFormat.VOCAL_STEM_WAV) "_vocal_stem" else "_master"
            val outFile = File(outDir, "${safeName}${suffix}.${format.extension}")

            when (format) {
                ExportFormat.WAV_16, ExportFormat.VOCAL_STEM_WAV -> {
                    renderWav(vocalFile, beatFile, outFile, session, bitsPerSample = 16, estimatedLufs = estimatedLufs)
                }
                ExportFormat.WAV_24 -> {
                    renderWav(vocalFile, beatFile, outFile, session, bitsPerSample = 24, estimatedLufs = estimatedLufs)
                }
                ExportFormat.M4A_256 -> {
                    renderM4a(vocalFile, beatFile, outFile, session, estimatedLufs = estimatedLufs)
                }
            }

            val authority = "${context.packageName}.fileprovider"
            val shareUri = FileProvider.getUriForFile(context, authority, outFile)
            Result.success(
                ExportResult(
                    file = outFile,
                    shareUri = shareUri,
                    format = format,
                    sizeBytes = outFile.length()
                )
            )
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private fun renderWav(
        vocalFile: File,
        beatFile: File?,
        outFile: File,
        session: FreestyleSession,
        bitsPerSample: Int,
        estimatedLufs: Double
    ) {
        val sampleRate = session.sampleRate.toInt().coerceAtLeast(16000)
        val totalSamples = vocalFile.length() / 2L
        val bytesPerSample = bitsPerSample / 8
        val dataSize = totalSamples * bytesPerSample

        val dsp = AudioDspProcessor(DspChainParams.fromSession(session, bypassDsp = false))
        val normGain = if (session.autoNormalizeEnabled) {
            AudioDspProcessor.computeNormalizationGain(estimatedLufs, session.targetLufs)
        } else 1.0
        val offsetSamples = (session.latencyOffsetMs * sampleRate) / 1000L

        val blockSamples = 2048
        val vocalBytes = ByteArray(blockSamples * 2)
        val beatBytes = ByteArray(blockSamples * 2)
        val vocalShorts = ShortArray(blockSamples)
        val beatShorts = ShortArray(blockSamples)
        val outShorts = ShortArray(blockSamples)
        val outBytes = ByteArray(blockSamples * bytesPerSample)

        RandomAccessFile(vocalFile, "r").use { vocalRaf ->
            val beatRaf = beatFile?.let { RandomAccessFile(it, "r") }
            try {
                BufferedOutputStream(FileOutputStream(outFile), 65536).use { out ->
                    out.write(
                        SessionAudioStore.buildWavHeader(
                            pcmDataSize = dataSize,
                            sampleRate = sampleRate,
                            channels = 1,
                            bitsPerSample = bitsPerSample
                        )
                    )

                    var currentSample = 0L
                    while (currentSample < totalSamples) {
                        val count = (totalSamples - currentSample).toInt().coerceAtMost(blockSamples)
                        val vocalPos = (currentSample - offsetSamples).coerceAtLeast(0L)
                        vocalRaf.seek((vocalPos * 2L).coerceIn(0L, (vocalFile.length() - 2L).coerceAtLeast(0L)))
                        val vRead = vocalRaf.read(vocalBytes, 0, count * 2).coerceAtLeast(0)
                        val vCount = vRead / 2
                        for (i in 0 until vCount) {
                            val lo = vocalBytes[i * 2].toInt() and 0xFF
                            val hi = vocalBytes[i * 2 + 1].toInt()
                            vocalShorts[i] = ((hi shl 8) or lo).toShort()
                        }
                        for (i in vCount until count) vocalShorts[i] = 0

                        if (beatRaf != null && beatFile != null) {
                            val bPos = currentSample * 2L
                            if (bPos < beatFile.length()) {
                                beatRaf.seek(bPos)
                                val bRead = beatRaf.read(beatBytes, 0, count * 2).coerceAtLeast(0)
                                val bCount = bRead / 2
                                for (i in 0 until bCount) {
                                    val lo = beatBytes[i * 2].toInt() and 0xFF
                                    val hi = beatBytes[i * 2 + 1].toInt()
                                    beatShorts[i] = ((hi shl 8) or lo).toShort()
                                }
                                for (i in bCount until count) beatShorts[i] = 0
                            } else {
                                for (i in 0 until count) beatShorts[i] = 0
                            }
                        }

                        dsp.processMixBuffer(
                            vocalIn = vocalShorts,
                            beatIn = if (beatRaf != null) beatShorts else null,
                            outMixed = outShorts,
                            count = count,
                            normalizeGainLinear = normGain
                        )

                        if (bitsPerSample == 24) {
                            for (i in 0 until count) {
                                val s24 = outShorts[i].toInt() shl 8
                                outBytes[i * 3] = (s24 and 0xFF).toByte()
                                outBytes[i * 3 + 1] = ((s24 ushr 8) and 0xFF).toByte()
                                outBytes[i * 3 + 2] = ((s24 ushr 16) and 0xFF).toByte()
                            }
                            out.write(outBytes, 0, count * 3)
                        } else {
                            for (i in 0 until count) {
                                val s = outShorts[i].toInt()
                                outBytes[i * 2] = (s and 0xFF).toByte()
                                outBytes[i * 2 + 1] = ((s ushr 8) and 0xFF).toByte()
                            }
                            out.write(outBytes, 0, count * 2)
                        }
                        currentSample += count
                    }
                    out.flush()
                }
            } finally {
                try { beatRaf?.close() } catch (_: Exception) {}
            }
        }
    }

    private fun renderM4a(
        vocalFile: File,
        beatFile: File?,
        outFile: File,
        session: FreestyleSession,
        estimatedLufs: Double
    ) {
        val sampleRate = session.sampleRate.toInt().coerceAtLeast(16000)
        val totalSamples = vocalFile.length() / 2L
        val dsp = AudioDspProcessor(DspChainParams.fromSession(session, bypassDsp = false))
        val normGain = if (session.autoNormalizeEnabled) {
            AudioDspProcessor.computeNormalizationGain(estimatedLufs, session.targetLufs)
        } else 1.0
        val offsetSamples = (session.latencyOffsetMs * sampleRate) / 1000L

        val format = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, sampleRate, 1).apply {
            setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
            setInteger(MediaFormat.KEY_BIT_RATE, 256_000)
            setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16384)
        }

        val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
        codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        codec.start()

        val muxer = MediaMuxer(outFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        var trackIndex = -1
        var muxerStarted = false

        val blockSamples = 1024
        val vocalBytes = ByteArray(blockSamples * 2)
        val beatBytes = ByteArray(blockSamples * 2)
        val vocalShorts = ShortArray(blockSamples)
        val beatShorts = ShortArray(blockSamples)
        val outShorts = ShortArray(blockSamples)
        val bufferInfo = MediaCodec.BufferInfo()

        try {
            RandomAccessFile(vocalFile, "r").use { vocalRaf ->
                val beatRaf = beatFile?.let { RandomAccessFile(it, "r") }
                try {
                    var currentSample = 0L
                    var inputDone = false
                    var outputDone = false

                    while (!outputDone) {
                        if (!inputDone) {
                            val inIdx = codec.dequeueInputBuffer(10_000L)
                            if (inIdx >= 0) {
                                val inputBuf = codec.getInputBuffer(inIdx)!!
                                inputBuf.clear()
                                inputBuf.order(ByteOrder.LITTLE_ENDIAN)

                                if (currentSample >= totalSamples) {
                                    codec.queueInputBuffer(
                                        inIdx, 0, 0,
                                        (currentSample * 1_000_000L) / sampleRate,
                                        MediaCodec.BUFFER_FLAG_END_OF_STREAM
                                    )
                                    inputDone = true
                                } else {
                                    val count = (totalSamples - currentSample).toInt()
                                        .coerceAtMost(blockSamples)
                                        .coerceAtMost(inputBuf.remaining() / 2)
                                    val vocalPos = (currentSample - offsetSamples).coerceAtLeast(0L)
                                    vocalRaf.seek((vocalPos * 2L).coerceIn(0L, (vocalFile.length() - 2L).coerceAtLeast(0L)))
                                    val vRead = vocalRaf.read(vocalBytes, 0, count * 2).coerceAtLeast(0)
                                    val vCount = vRead / 2
                                    for (i in 0 until vCount) {
                                        val lo = vocalBytes[i * 2].toInt() and 0xFF
                                        val hi = vocalBytes[i * 2 + 1].toInt()
                                        vocalShorts[i] = ((hi shl 8) or lo).toShort()
                                    }
                                    for (i in vCount until count) vocalShorts[i] = 0

                                    if (beatRaf != null && beatFile != null) {
                                        val bPos = currentSample * 2L
                                        if (bPos < beatFile.length()) {
                                            beatRaf.seek(bPos)
                                            val bRead = beatRaf.read(beatBytes, 0, count * 2).coerceAtLeast(0)
                                            val bCount = bRead / 2
                                            for (i in 0 until bCount) {
                                                val lo = beatBytes[i * 2].toInt() and 0xFF
                                                val hi = beatBytes[i * 2 + 1].toInt()
                                                beatShorts[i] = ((hi shl 8) or lo).toShort()
                                            }
                                            for (i in bCount until count) beatShorts[i] = 0
                                        } else {
                                            for (i in 0 until count) beatShorts[i] = 0
                                        }
                                    }

                                    dsp.processMixBuffer(
                                        vocalIn = vocalShorts,
                                        beatIn = if (beatRaf != null) beatShorts else null,
                                        outMixed = outShorts,
                                        count = count,
                                        normalizeGainLinear = normGain
                                    )

                                    val shortView = inputBuf.asShortBuffer()
                                    shortView.put(outShorts, 0, count)
                                    val ptsUs = (currentSample * 1_000_000L) / sampleRate
                                    codec.queueInputBuffer(inIdx, 0, count * 2, ptsUs, 0)
                                    currentSample += count
                                }
                            }
                        }

                        val outIdx = codec.dequeueOutputBuffer(bufferInfo, 10_000L)
                        when {
                            outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                                trackIndex = muxer.addTrack(codec.outputFormat)
                                muxer.start()
                                muxerStarted = true
                            }
                            outIdx >= 0 -> {
                                val outBuf = codec.getOutputBuffer(outIdx)
                                if (outBuf != null && bufferInfo.size > 0 &&
                                    (bufferInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0 &&
                                    muxerStarted
                                ) {
                                    outBuf.position(bufferInfo.offset)
                                    outBuf.limit(bufferInfo.offset + bufferInfo.size)
                                    muxer.writeSampleData(trackIndex, outBuf, bufferInfo)
                                }
                                codec.releaseOutputBuffer(outIdx, false)
                                if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                                    outputDone = true
                                }
                            }
                        }
                    }
                } finally {
                    try { beatRaf?.close() } catch (_: Exception) {}
                }
            }
        } finally {
            try { codec.stop() } catch (_: Exception) {}
            try { codec.release() } catch (_: Exception) {}
            try { if (muxerStarted) muxer.stop() } catch (_: Exception) {}
            try { muxer.release() } catch (_: Exception) {}
        }
    }
}
