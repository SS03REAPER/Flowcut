package com.example.audio

import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin
import kotlin.math.tanh

/**
 * Zero-allocation procedural 44.1kHz studio beat synthesizer.
 * Generates punchy kick, snare/clap, closed/open hi-hat, 808 bassline, and synth stabs
 * directly into caller-provided buffers for minimal latency on low-CPU devices.
 */
class BuiltInBeatSynthesizer(
    val sampleRate: Int = 44100,
    var bpm: Int = 140,
    var patternId: Int = 0
) {
    private var sampleIndex: Long = 0L

    fun reset() {
        sampleIndex = 0L
    }

    fun renderBlock(output: ShortArray, count: Int) {
        val samplesPerStep = ((sampleRate * 60.0) / (bpm.coerceIn(40, 240) * 4.0)).toLong().coerceAtLeast(1L)
        val totalBarSteps = 16L

        for (i in 0 until count) {
            val idx = sampleIndex++
            val step = ((idx / samplesPerStep) % totalBarSteps).toInt()
            val posInStep = (idx % samplesPerStep).toDouble() / sampleRate.toDouble()
            val barIdx = ((idx / (samplesPerStep * totalBarSteps)) % 4L).toInt()

            var mix = 0.0

            // 1. Kick drum
            val kickHit = when (patternId) {
                0 -> step == 0 || step == 3 || step == 10 || (barIdx == 3 && step == 14) // Trap
                1 -> step == 0 || step == 7 || step == 10 // Lo-Fi
                2 -> step == 0 || step == 6 || step == 11 // Drill
                else -> step == 0 || step == 2 || step == 7 || step == 10 // Boom Bap
            }
            if (kickHit && posInStep < 0.22) {
                val freq = 48.0 + 115.0 * exp(-posInStep * 34.0)
                val env = exp(-posInStep * 13.0)
                mix += tanh(sin(2.0 * PI * freq * posInStep) * 1.9) * env * 0.62
            }

            // 2. Snare / Clap on 2 and 4 (steps 4 and 12) or drill offset
            val snareHit = when (patternId) {
                2 -> step == 4 || step == 13 || (barIdx == 3 && step == 15)
                else -> step == 4 || step == 12
            }
            if (snareHit && posInStep < 0.16) {
                val body = sin(2.0 * PI * 185.0 * posInStep) * exp(-posInStep * 28.0)
                val noise = pseudoNoise(idx) * exp(-posInStep * 22.0)
                mix += (body * 0.35 + noise * 0.45) * 0.55
            }

            // 3. Hi-Hat groove
            val hatHit = when (patternId) {
                0 -> step % 2 == 0 || (barIdx % 2 == 1 && step in 12..15)
                1 -> step % 2 == 0
                2 -> step in listOf(0, 2, 3, 5, 6, 8, 10, 11, 14, 15)
                else -> step % 2 == 0 || step == 15
            }
            if (hatHit && posInStep < 0.055) {
                val hatNoise = (pseudoNoise(idx * 3L) - pseudoNoise(idx * 3L - 1L)) * 0.5
                val env = exp(-posInStep * 65.0)
                mix += hatNoise * env * 0.22
            }

            // 4. 808 / Bass groove
            val bassNoteHz = when (patternId) {
                0 -> when {
                    barIdx == 0 && step in 0..7 -> 43.65 // F1
                    barIdx == 1 && step in 0..7 -> 49.00 // G1
                    barIdx == 2 && step in 0..11 -> 38.89 // Eb1
                    else -> 43.65
                }
                1 -> if (barIdx % 2 == 0) 73.42 else 65.41 // D2 / C2
                2 -> if (barIdx == 3 && step >= 8) 51.91 else 34.65 // C#1 / G#1
                else -> if (barIdx % 2 == 0) 49.00 else 58.27 // G1 / Bb1
            }
            val bassActive = when (patternId) {
                0 -> step in listOf(0, 1, 3, 4, 10, 11)
                1 -> step in listOf(0, 1, 2, 7, 8, 10, 11)
                2 -> step in listOf(0, 1, 6, 7, 11, 12)
                else -> step in listOf(0, 1, 7, 8, 10)
            }
            if (bassActive) {
                val env = exp(-posInStep * 4.5)
                mix += tanh(sin(2.0 * PI * bassNoteHz * posInStep) * 1.35) * env * 0.42
            }

            // 5. Warm harmonic chord pad / stab on bar downbeat
            val chordHit = step == 0 || (patternId == 1 && step == 8)
            if (chordHit && posInStep < 0.35) {
                val root = bassNoteHz * 4.0
                val third = root * 1.1892 // minor 3rd
                val fifth = root * 1.4983 // perfect 5th
                val env = exp(-posInStep * 6.0)
                val tone = (sin(2.0 * PI * root * posInStep) +
                    sin(2.0 * PI * third * posInStep) +
                    sin(2.0 * PI * fifth * posInStep)) * 0.33
                mix += tone * env * 0.16
            }

            val limited = tanh(mix).coerceIn(-0.98, 0.98)
            output[i] = (limited * 32767.0).toInt().toShort()
        }
    }

    private fun pseudoNoise(seed: Long): Double {
        var x = seed xor (seed shl 13)
        x = x xor (x ushr 17)
        x = x xor (x shl 5)
        return ((x and 0xFFFF).toDouble() / 32767.5) - 1.0
    }
}
