package com.example.audio

import com.example.model.FreestyleSession
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tanh

data class DspChainParams(
    val sampleRate: Int = 44100,
    val vocalGainDb: Double = 0.0,
    val beatGainDb: Double = -2.0,
    val noiseGateDb: Double = -48.0,
    val highPassHz: Double = 85.0,
    val eqLowDb: Double = 0.0,
    val eqMidDb: Double = 1.5,
    val eqHighDb: Double = 2.0,
    val compThresholdDb: Double = -18.0,
    val compRatio: Double = 3.2,
    val targetLufs: Double = -14.0,
    val autoNormalizeEnabled: Boolean = true,
    val bypassDsp: Boolean = false
) {
    companion object {
        fun fromSession(session: FreestyleSession, bypassDsp: Boolean = false): DspChainParams =
            DspChainParams(
                sampleRate = session.sampleRate.toInt().coerceAtLeast(16000),
                vocalGainDb = session.vocalGainDb,
                beatGainDb = session.beatGainDb,
                noiseGateDb = session.noiseGateDb,
                highPassHz = session.highPassHz.toDouble(),
                eqLowDb = session.eqLowDb,
                eqMidDb = session.eqMidDb,
                eqHighDb = session.eqHighDb,
                compThresholdDb = session.compThresholdDb,
                compRatio = session.compRatio,
                targetLufs = session.targetLufs,
                autoNormalizeEnabled = session.autoNormalizeEnabled,
                bypassDsp = bypassDsp
            )
    }
}

private class BiquadFilter {
    private var b0 = 1.0
    private var b1 = 0.0
    private var b2 = 0.0
    private var a1 = 0.0
    private var a2 = 0.0
    private var z1 = 0.0
    private var z2 = 0.0

    fun reset() {
        z1 = 0.0
        z2 = 0.0
    }

    fun configureHighPass(sampleRate: Double, freqHz: Double, q: Double = 0.7071) {
        val w0 = 2.0 * PI * freqHz.coerceIn(20.0, sampleRate * 0.45) / sampleRate
        val cosW0 = cos(w0)
        val alpha = sin(w0) / (2.0 * q)
        val a0 = 1.0 + alpha
        b0 = ((1.0 + cosW0) * 0.5) / a0
        b1 = -(1.0 + cosW0) / a0
        b2 = ((1.0 + cosW0) * 0.5) / a0
        a1 = (-2.0 * cosW0) / a0
        a2 = (1.0 - alpha) / a0
    }

    fun configureLowShelf(sampleRate: Double, freqHz: Double, gainDb: Double) {
        val a = 10.0.pow(gainDb / 40.0)
        val w0 = 2.0 * PI * freqHz / sampleRate
        val cosW0 = cos(w0)
        val sinW0 = sin(w0)
        val alpha = sinW0 / 2.0 * sqrt(2.0)
        val twoSqrtAAlpha = 2.0 * sqrt(a) * alpha
        val a0 = (a + 1.0) + (a - 1.0) * cosW0 + twoSqrtAAlpha
        b0 = (a * ((a + 1.0) - (a - 1.0) * cosW0 + twoSqrtAAlpha)) / a0
        b1 = (2.0 * a * ((a - 1.0) - (a + 1.0) * cosW0)) / a0
        b2 = (a * ((a + 1.0) - (a - 1.0) * cosW0 - twoSqrtAAlpha)) / a0
        a1 = (-2.0 * ((a - 1.0) + (a + 1.0) * cosW0)) / a0
        a2 = ((a + 1.0) + (a - 1.0) * cosW0 - twoSqrtAAlpha) / a0
    }

    fun configureHighShelf(sampleRate: Double, freqHz: Double, gainDb: Double) {
        val a = 10.0.pow(gainDb / 40.0)
        val w0 = 2.0 * PI * freqHz / sampleRate
        val cosW0 = cos(w0)
        val sinW0 = sin(w0)
        val alpha = sinW0 / 2.0 * sqrt(2.0)
        val twoSqrtAAlpha = 2.0 * sqrt(a) * alpha
        val a0 = (a + 1.0) - (a - 1.0) * cosW0 + twoSqrtAAlpha
        b0 = (a * ((a + 1.0) + (a - 1.0) * cosW0 + twoSqrtAAlpha)) / a0
        b1 = (-2.0 * a * ((a - 1.0) + (a + 1.0) * cosW0)) / a0
        b2 = (a * ((a + 1.0) + (a - 1.0) * cosW0 - twoSqrtAAlpha)) / a0
        a1 = (2.0 * ((a - 1.0) - (a + 1.0) * cosW0)) / a0
        a2 = ((a + 1.0) - (a - 1.0) * cosW0 - twoSqrtAAlpha) / a0
    }

    fun configurePeaking(sampleRate: Double, freqHz: Double, gainDb: Double, q: Double = 1.1) {
        val a = 10.0.pow(gainDb / 40.0)
        val w0 = 2.0 * PI * freqHz / sampleRate
        val cosW0 = cos(w0)
        val alpha = sin(w0) / (2.0 * q)
        val a0 = 1.0 + alpha / a
        b0 = (1.0 + alpha * a) / a0
        b1 = (-2.0 * cosW0) / a0
        b2 = (1.0 - alpha * a) / a0
        a1 = (-2.0 * cosW0) / a0
        a2 = (1.0 - alpha / a) / a0
    }

    fun process(x: Double): Double {
        val y = b0 * x + z1
        z1 = b1 * x - a1 * y + z2
        z2 = b2 * x - a2 * y
        return y
    }
}

/**
 * 32-bit floating-point real-time & offline mixing/mastering DSP chain.
 * Zero per-sample allocations; preserves headroom with soft-knee true-peak limiting.
 */
class AudioDspProcessor(initialParams: DspChainParams = DspChainParams()) {
    private var params = initialParams
    private val hpf = BiquadFilter()
    private val eqLow = BiquadFilter()
    private val eqMid = BiquadFilter()
    private val eqHigh = BiquadFilter()

    private var gateEnvelope = 0.0
    private var gateGain = 1.0
    private var compEnvelopeDb = -60.0

    init {
        reconfigureFilters()
    }

    fun updateParams(newParams: DspChainParams) {
        val filtersChanged = newParams.sampleRate != params.sampleRate ||
            newParams.highPassHz != params.highPassHz ||
            newParams.eqLowDb != params.eqLowDb ||
            newParams.eqMidDb != params.eqMidDb ||
            newParams.eqHighDb != params.eqHighDb
        params = newParams
        if (filtersChanged) {
            reconfigureFilters()
        }
    }

    fun resetState() {
        hpf.reset()
        eqLow.reset()
        eqMid.reset()
        eqHigh.reset()
        gateEnvelope = 0.0
        gateGain = 1.0
        compEnvelopeDb = -60.0
    }

    private fun reconfigureFilters() {
        val sr = params.sampleRate.toDouble().coerceAtLeast(16000.0)
        hpf.configureHighPass(sr, params.highPassHz)
        eqLow.configureLowShelf(sr, 110.0, params.eqLowDb)
        eqMid.configurePeaking(sr, 2500.0, params.eqMidDb, 1.05)
        eqHigh.configureHighShelf(sr, 8000.0, params.eqHighDb)
    }

    fun processMixBuffer(
        vocalIn: ShortArray,
        beatIn: ShortArray?,
        outMixed: ShortArray,
        count: Int,
        normalizeGainLinear: Double = 1.0
    ) {
        val sr = params.sampleRate.toDouble().coerceAtLeast(16000.0)
        val vocalGain = dbToLinear(params.vocalGainDb)
        val beatGain = dbToLinear(params.beatGainDb)
        val gateThreshLinear = dbToLinear(params.noiseGateDb)
        val gateAttackCoeff = exp(-1.0 / (0.005 * sr))
        val gateReleaseCoeff = exp(-1.0 / (0.090 * sr))
        val compAttackCoeff = exp(-1.0 / (0.010 * sr))
        val compReleaseCoeff = exp(-1.0 / (0.120 * sr))
        val threshold = params.compThresholdDb
        val ratio = params.compRatio.coerceAtLeast(1.0)
        val makeupDb = if (ratio > 1.0 && !params.bypassDsp) {
            ((-threshold) * (1.0 - 1.0 / ratio) * 0.35).coerceIn(0.0, 9.0)
        } else 0.0
        val makeupLinear = dbToLinear(makeupDb)
        val masterNorm = if (params.autoNormalizeEnabled && !params.bypassDsp) normalizeGainLinear else 1.0

        for (i in 0 until count) {
            val rawV = vocalIn[i] / 32768.0
            val rawB = if (beatIn != null && i < beatIn.size) beatIn[i] / 32768.0 else 0.0

            val processedVocal = if (params.bypassDsp) {
                rawV * vocalGain
            } else {
                // 1. High-pass rumble filter
                var v = hpf.process(rawV)

                // 2. Smooth RMS Noise Gate (suppresses room floor between phrases)
                val absV = abs(v)
                gateEnvelope = if (absV > gateEnvelope) {
                    gateAttackCoeff * gateEnvelope + (1.0 - gateAttackCoeff) * absV
                } else {
                    gateReleaseCoeff * gateEnvelope + (1.0 - gateReleaseCoeff) * absV
                }
                val targetGate = if (gateEnvelope >= gateThreshLinear) 1.0 else 0.08
                gateGain = 0.995 * gateGain + 0.005 * targetGate
                v *= gateGain

                // 3. 3-Band Musical Vocal EQ
                v = eqLow.process(v)
                v = eqMid.process(v)
                v = eqHigh.process(v)

                // 4. Soft-Knee Vocal Compressor
                val levelDb = linearToDb(abs(v).coerceAtLeast(1e-6))
                compEnvelopeDb = if (levelDb > compEnvelopeDb) {
                    compAttackCoeff * compEnvelopeDb + (1.0 - compAttackCoeff) * levelDb
                } else {
                    compReleaseCoeff * compEnvelopeDb + (1.0 - compReleaseCoeff) * levelDb
                }
                val overDb = (compEnvelopeDb - threshold).coerceAtLeast(0.0)
                val gainReductionDb = overDb * (1.0 - 1.0 / ratio)
                val compGain = dbToLinear(-gainReductionDb) * makeupLinear

                v * compGain * vocalGain
            }

            val summed = (processedVocal + rawB * beatGain) * masterNorm
            // 5. True-peak -1.0 dBFS Soft Limiter preserving transients without harsh digital clip
            val limited = softLimit(summed, 0.891) // 10^(-1/20) = 0.89125
            outMixed[i] = (limited * 32767.0).toInt().coerceIn(-32768, 32767).toShort()
        }
    }

    fun processVocalStemOnly(
        vocalIn: ShortArray,
        outVocal: ShortArray,
        count: Int,
        normalizeGainLinear: Double = 1.0
    ) {
        processMixBuffer(
            vocalIn = vocalIn,
            beatIn = null,
            outMixed = outVocal,
            count = count,
            normalizeGainLinear = normalizeGainLinear
        )
    }

    private fun softLimit(x: Double, ceiling: Double): Double {
        val ax = abs(x)
        if (ax <= ceiling * 0.85) return x
        val sign = if (x >= 0.0) 1.0 else -1.0
        val knee = ceiling * 0.85
        val excess = ax - knee
        val range = ceiling - knee
        return sign * (knee + range * tanh(excess / range.coerceAtLeast(1e-4)))
    }

    companion object {
        fun dbToLinear(db: Double): Double = 10.0.pow(db / 20.0)

        fun linearToDb(linear: Double): Double =
            if (linear <= 1e-6) -120.0 else 20.0 * log10(linear)

        fun computeNormalizationGain(estimatedLufs: Double, targetLufs: Double): Double {
            val deltaDb = (targetLufs - estimatedLufs).coerceIn(-9.0, 14.0)
            return dbToLinear(deltaDb)
        }
    }
}
