package com.example.audio

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Lightweight Hann-windowed radix-2 Cooley-Tukey FFT processor for live spectrum visualization.
 */
class FftProcessor(val fftSize: Int = 2048) {
    private val binCount = fftSize / 2
    private val window = FloatArray(fftSize) { i ->
        (0.5 * (1.0 - cos(2.0 * PI * i / (fftSize - 1)))).toFloat()
    }
    private val re = FloatArray(fftSize)
    private val im = FloatArray(fftSize)
    private val smoothDb = FloatArray(binCount) { -90f }

    @Synchronized
    fun pushAndComputeDb(samples: FloatArray, outBins: FloatArray, smoothing: Float = 0.72f) {
        val count = minOf(samples.size, fftSize)
        for (i in 0 until fftSize) {
            re[i] = if (i < count) samples[i] * window[i] else 0f
            im[i] = 0f
        }
        fft(re, im)
        val norm = 2.0 / (fftSize * 0.5)
        val outLen = minOf(outBins.size, binCount)
        for (i in 0 until outLen) {
            val mag = sqrt((re[i] * re[i] + im[i] * im[i]).toDouble()) * norm
            val db = (20.0 * log10(max(1e-5, mag))).toFloat().coerceIn(-90f, 0f)
            val prev = smoothDb[i]
            // Fast attack, graceful studio release
            val coeff = if (db > prev) 0.35f else smoothing
            val next = prev * coeff + db * (1f - coeff)
            smoothDb[i] = next
            outBins[i] = next
        }
    }

    @Synchronized
    fun decayTowardsSilence(outBins: FloatArray, factor: Float = 0.88f) {
        val outLen = minOf(outBins.size, binCount)
        for (i in 0 until outLen) {
            val next = -90f + (smoothDb[i] + 90f) * factor
            smoothDb[i] = if (next < -89.5f) -90f else next
            outBins[i] = smoothDb[i]
        }
    }

    private fun fft(re: FloatArray, im: FloatArray) {
        val n = re.size
        // Bit-reversal permutation
        var j = 0
        for (i in 1 until n) {
            var bit = n shr 1
            while ((j and bit) != 0) {
                j = j xor bit
                bit = bit shr 1
            }
            j = j xor bit
            if (i < j) {
                val tr = re[i]; re[i] = re[j]; re[j] = tr
                val ti = im[i]; im[i] = im[j]; im[j] = ti
            }
        }
        // Butterfly stages
        var len = 2
        while (len <= n) {
            val ang = -2.0 * PI / len
            val wLenRe = cos(ang).toFloat()
            val wLenIm = sin(ang).toFloat()
            var i = 0
            while (i < n) {
                var wRe = 1f
                var wIm = 0f
                val half = len shr 1
                for (k in 0 until half) {
                    val idx1 = i + k
                    val idx2 = idx1 + half
                    val uRe = re[idx1]
                    val uIm = im[idx1]
                    val vRe = re[idx2] * wRe - im[idx2] * wIm
                    val vIm = re[idx2] * wIm + im[idx2] * wRe
                    re[idx1] = uRe + vRe
                    im[idx1] = uIm + vIm
                    re[idx2] = uRe - vRe
                    im[idx2] = uIm - vIm
                    val nextWRe = wRe * wLenRe - wIm * wLenIm
                    wIm = wRe * wLenIm + wIm * wLenRe
                    wRe = nextWRe
                }
                i += len
            }
            len = len shl 1
        }
    }
}
