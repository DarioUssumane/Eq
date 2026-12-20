package com.example.audio

import com.example.model.BandType
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Robert Bristow-Johnson (RBJ) Audio EQ Cookbook biquad filter (Direct Form II Transposed).
 * Thread-safe coefficient updates via immutable [Coeffs] snapshot.
 */
class BiquadFilter(
    private val type: BandType,
    frequencyHz: Float,
    q: Float,
    gainDb: Float = 0f,
    sampleRate: Double = 48000.0,
) {
    data class Coeffs(
        val b0: Double,
        val b1: Double,
        val b2: Double,
        val a1: Double,
        val a2: Double,
    ) {
        companion object {
            val IDENTITY = Coeffs(1.0, 0.0, 0.0, 0.0, 0.0)
        }
    }

    @Volatile
    var coeffs: Coeffs = computeCoeffs(type, frequencyHz, q, gainDb, sampleRate)
        private set

    // Stereo filter state (Direct Form II Transposed)
    private var z1L = 0.0
    private var z2L = 0.0
    private var z1R = 0.0
    private var z2R = 0.0

    fun update(frequencyHz: Float, q: Float, gainDb: Float, sampleRate: Double) {
        coeffs = computeCoeffs(type, frequencyHz, q, gainDb, sampleRate)
    }

    fun resetState() {
        z1L = 0.0
        z2L = 0.0
        z1R = 0.0
        z2R = 0.0
    }

    fun processLeft(input: Double): Double {
        val c = coeffs
        val out = c.b0 * input + z1L
        z1L = c.b1 * input - c.a1 * out + z2L
        z2L = c.b2 * input - c.a2 * out
        return out
    }

    fun processRight(input: Double): Double {
        val c = coeffs
        val out = c.b0 * input + z1R
        z1R = c.b1 * input - c.a1 * out + z2R
        z2R = c.b2 * input - c.a2 * out
        return out
    }

    fun magnitudeDbAt(freqHz: Double, sampleRate: Double): Double {
        val c = coeffs
        val w = 2.0 * PI * freqHz / sampleRate
        val cosW = cos(w)
        val sinW = sin(w)
        val cos2W = cos(2.0 * w)
        val sin2W = sin(2.0 * w)

        val numRe = c.b0 + c.b1 * cosW + c.b2 * cos2W
        val numIm = -(c.b1 * sinW + c.b2 * sin2W)

        val denRe = 1.0 + c.a1 * cosW + c.a2 * cos2W
        val denIm = -(c.a1 * sinW + c.a2 * sin2W)

        val numMag2 = numRe * numRe + numIm * numIm
        val denMag2 = max(1e-18, denRe * denRe + denIm * denIm)
        val mag = sqrt(numMag2 / denMag2)
        return 20.0 * log10(max(1e-9, mag))
    }

    companion object {
        fun computeCoeffs(
            type: BandType,
            frequencyHz: Float,
            q: Float,
            gainDb: Float,
            sampleRate: Double,
        ): Coeffs {
            if (kotlin.math.abs(gainDb) < 0.01f) return Coeffs.IDENTITY

            val f0 = frequencyHz.toDouble().coerceIn(10.0, sampleRate * 0.45)
            val safeQ = q.toDouble().coerceIn(0.1, 18.0)
            val a = 10.0.pow(gainDb.toDouble() / 40.0)
            val w0 = 2.0 * PI * f0 / sampleRate
            val cosW0 = cos(w0)
            val sinW0 = sin(w0)
            val alpha = sinW0 / (2.0 * safeQ)

            val b0: Double
            val b1: Double
            val b2: Double
            val a0: Double
            val a1: Double
            val a2: Double

            when (type) {
                BandType.PEAKING -> {
                    b0 = 1.0 + alpha * a
                    b1 = -2.0 * cosW0
                    b2 = 1.0 - alpha * a
                    a0 = 1.0 + alpha / a
                    a1 = -2.0 * cosW0
                    a2 = 1.0 - alpha / a
                }
                BandType.LOW_SHELF -> {
                    val sqrtA2Alpha = 2.0 * sqrt(a) * alpha
                    b0 = a * ((a + 1.0) - (a - 1.0) * cosW0 + sqrtA2Alpha)
                    b1 = 2.0 * a * ((a - 1.0) - (a + 1.0) * cosW0)
                    b2 = a * ((a + 1.0) - (a - 1.0) * cosW0 - sqrtA2Alpha)
                    a0 = (a + 1.0) + (a - 1.0) * cosW0 + sqrtA2Alpha
                    a1 = -2.0 * ((a - 1.0) + (a + 1.0) * cosW0)
                    a2 = (a + 1.0) + (a - 1.0) * cosW0 - sqrtA2Alpha
                }
                BandType.HIGH_SHELF -> {
                    val sqrtA2Alpha = 2.0 * sqrt(a) * alpha
                    b0 = a * ((a + 1.0) + (a - 1.0) * cosW0 + sqrtA2Alpha)
                    b1 = -2.0 * a * ((a - 1.0) + (a + 1.0) * cosW0)
                    b2 = a * ((a + 1.0) + (a - 1.0) * cosW0 - sqrtA2Alpha)
                    a0 = (a + 1.0) - (a - 1.0) * cosW0 + sqrtA2Alpha
                    a1 = 2.0 * ((a - 1.0) - (a + 1.0) * cosW0)
                    a2 = (a + 1.0) - (a - 1.0) * cosW0 - sqrtA2Alpha
                }
            }

            val invA0 = 1.0 / a0
            return Coeffs(
                b0 = b0 * invA0,
                b1 = b1 * invA0,
                b2 = b2 * invA0,
                a1 = a1 * invA0,
                a2 = a2 * invA0,
            )
        }
    }
}

/**
 * Computes combined magnitude response in dB across 256 log-spaced frequency points (20 Hz..20 kHz)
 * for any 10-band gain array. Used directly by FrequencyCurveCanvas so visuals match real DSP.
 */
fun computeCombinedResponseDb(
    gains: List<Float>,
    frequencies: FloatArray,
    qs: FloatArray,
    sampleRate: Double = 48000.0,
    points: Int = 256,
    minFreq: Double = 20.0,
    maxFreq: Double = 20000.0,
): FloatArray {
    val filters = Array(frequencies.size) { i ->
        BiquadFilter(
            type = BandType.forIndex(i),
            frequencyHz = frequencies[i],
            q = qs[i],
            gainDb = gains.getOrElse(i) { 0f },
            sampleRate = sampleRate,
        )
    }
    val logRatio = maxFreq / minFreq
    return FloatArray(points) { idx ->
        val t = idx.toDouble() / (points - 1).coerceAtLeast(1)
        val freq = minFreq * logRatio.pow(t)
        var totalDb = 0.0
        for (filter in filters) {
            totalDb += filter.magnitudeDbAt(freq, sampleRate)
        }
        totalDb.toFloat()
    }
}
