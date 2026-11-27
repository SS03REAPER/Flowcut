package com.example

import com.example.audio.AudioDspProcessor
import com.example.audio.BuiltInBeatSynthesizer
import com.example.audio.DspChainParams
import com.example.audio.SessionAudioStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

class AudioDspProcessorTest {

    @Test
    fun beatSynthesizer_generatesNonSilent44kSamples() {
        val synth = BuiltInBeatSynthesizer(sampleRate = 44100, bpm = 140, patternId = 0)
        val buffer = ShortArray(4096)
        synth.renderBlock(buffer, buffer.size)

        val maxAbs = buffer.maxOf { abs(it.toInt()) }
        assertTrue("Synthesized beat must produce audible waveform", maxAbs > 1000)
    }

    @Test
    fun dspProcessor_softLimiterPreventsHardClipping() {
        val processor = AudioDspProcessor(
            DspChainParams(
                sampleRate = 44100,
                vocalGainDb = 18.0,
                beatGainDb = 12.0,
                noiseGateDb = -75.0,
                highPassHz = 40.0,
                compThresholdDb = -12.0,
                compRatio = 4.0,
                targetLufs = -9.0,
                autoNormalizeEnabled = true
            )
        )
        val count = 2048
        val vocal = ShortArray(count) { i ->
            (sin(2.0 * PI * 440.0 * i / 44100.0) * 30000.0).toInt().toShort()
        }
        val beat = ShortArray(count) { i ->
            (sin(2.0 * PI * 110.0 * i / 44100.0) * 28000.0).toInt().toShort()
        }
        val out = ShortArray(count)

        processor.processMixBuffer(vocal, beat, out, count, normalizeGainLinear = 2.0)

        val maxSample = out.maxOf { abs(it.toInt()) }
        // Ceiling is -1.0 dBFS (~29200) + slight transient overshoot strictly under 32767
        assertTrue("Soft limiter must prevent digital 0dBFS clipping ($maxSample)", maxSample < 32700)
    }

    @Test
    fun wavHeader_hasValidRiffSignatureAndLength() {
        val header = SessionAudioStore.buildWavHeader(
            pcmDataSize = 88200L,
            sampleRate = 44100,
            channels = 1,
            bitsPerSample = 16
        )
        assertEquals(44, header.size)
        assertEquals('R'.code.toByte(), header[0])
        assertEquals('I'.code.toByte(), header[1])
        assertEquals('F'.code.toByte(), header[2])
        assertEquals('F'.code.toByte(), header[3])
        assertEquals('W'.code.toByte(), header[8])
        assertEquals('A'.code.toByte(), header[9])
        assertEquals('V'.code.toByte(), header[10])
        assertEquals('E'.code.toByte(), header[11])
    }
}
