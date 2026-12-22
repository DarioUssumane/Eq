package com.example.audio

import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.sqrt

/**
 * Smooth, zero-allocation log-frequency EQ curve evaluator.
 *
 * Precomputes log-frequency grid and band X positions once and reuses scratch arrays so
 * evaluating the curve at 120 Hz performs zero heap allocations and runs in microseconds.
 */
object BiquadResponseEvaluator {

    private class CachedGeometry(
        val points: Int,
        val minFreq: Double,
        val maxFreq: Double,
        val frequencies: FloatArray,
    ) {
        val n = frequencies.size
        val logFreqs = FloatArray(points)
        val xs = FloatArray(n)
        val h = FloatArray((n - 1).coerceAtLeast(0))
        val invH = FloatArray((n - 1).coerceAtLeast(0))
        val segForPoint = IntArray(points)
        val tForPoint = FloatArray(points)
        val h00 = FloatArray(points)
        val h10 = FloatArray(points)
        val h01 = FloatArray(points)
        val h11 = FloatArray(points)
        val clampedLow = BooleanArray(points)
        val clampedHigh = BooleanArray(points)

        init {
            val logMin = ln(minFreq)
            val logSpan = ln(maxFreq / minFreq)
            val denom = (points - 1).coerceAtLeast(1)
            for (idx in 0 until points) {
                logFreqs[idx] = (logMin + logSpan * (idx.toDouble() / denom)).toFloat()
            }
            for (i in 0 until n) {
                xs[i] = ln(frequencies[i].toDouble().coerceIn(minFreq, maxFreq)).toFloat()
            }
            for (i in 0 until n - 1) {
                val dx = (xs[i + 1] - xs[i]).coerceAtLeast(1e-6f)
                h[i] = dx
                invH[i] = 1f / dx
            }
            if (n > 1) {
                var seg = 0
                for (idx in 0 until points) {
                    val x = logFreqs[idx]
                    if (x <= xs[0]) {
                        clampedLow[idx] = true
                        continue
                    }
                    if (x >= xs[n - 1]) {
                        clampedHigh[idx] = true
                        continue
                    }
                    while (seg < n - 2 && x > xs[seg + 1]) seg++
                    segForPoint[idx] = seg
                    val t = ((x - xs[seg]) * invH[seg]).coerceIn(0f, 1f)
                    val t2 = t * t
                    val t3 = t2 * t
                    tForPoint[idx] = t
                    h00[idx] = 2f * t3 - 3f * t2 + 1f
                    h10[idx] = (t3 - 2f * t2 + t) * h[seg]
                    h01[idx] = -2f * t3 + 3f * t2
                    h11[idx] = (t3 - t2) * h[seg]
                }
            }
        }

        fun matches(points: Int, minFreq: Double, maxFreq: Double, freqs: FloatArray): Boolean {
            if (this.points != points || this.minFreq != minFreq || this.maxFreq != maxFreq) return false
            if (this.frequencies.size != freqs.size) return false
            for (i in freqs.indices) {
                if (this.frequencies[i] != freqs[i]) return false
            }
            return true
        }
    }

    // Scratch buffers reused on UI thread (zero GC pressure at 120 Hz)
    private class ScratchBuffers(val n: Int) {
        val d = FloatArray((n - 1).coerceAtLeast(0))
        val m = FloatArray(n)
    }

    @Volatile
    private var cachedGeometry: CachedGeometry? = null
    private var scratch: ScratchBuffers? = null

    private fun getGeometry(
        points: Int,
        minFreq: Double,
        maxFreq: Double,
        frequencies: FloatArray,
    ): CachedGeometry {
        val existing = cachedGeometry
        if (existing != null && existing.matches(points, minFreq, maxFreq, frequencies)) {
            return existing
        }
        return CachedGeometry(points, minFreq, maxFreq, frequencies.copyOf()).also {
            cachedGeometry = it
        }
    }

    private fun getScratch(n: Int): ScratchBuffers {
        val existing = scratch
        if (existing != null && existing.n == n) return existing
        return ScratchBuffers(n).also { scratch = it }
    }

    /**
     * Zero-allocation fast path using a primitive [FloatArray].
     */
    fun evaluateInto(
        gains: FloatArray,
        frequencies: FloatArray,
        outDb: FloatArray,
        minFreq: Double = 20.0,
        maxFreq: Double = 20000.0,
    ) {
        val points = outDb.size
        if (points == 0) return

        val n = frequencies.size
        if (n == 0) {
            outDb.fill(0f)
            return
        }

        var allZero = true
        for (i in 0 until n) {
            val g = if (i < gains.size) gains[i] else 0f
            if (abs(g) >= 0.01f) {
                allZero = false
                break
            }
        }
        if (allZero) {
            outDb.fill(0f)
            return
        }

        if (n == 1) {
            outDb.fill(gains[0])
            return
        }

        val geom = getGeometry(points, minFreq, maxFreq, frequencies)
        val buf = getScratch(n)
        val h = geom.h
        val invH = geom.invH
        val d = buf.d
        val m = buf.m

        // Secant slopes
        for (i in 0 until n - 1) {
            val y0 = if (i < gains.size) gains[i] else 0f
            val y1 = if (i + 1 < gains.size) gains[i + 1] else 0f
            d[i] = (y1 - y0) * invH[i]
        }

        // Weighted harmonic mean tangents at interior nodes; flat tangents at outer shelves
        m[0] = 0f
        m[n - 1] = 0f
        for (i in 1 until n - 1) {
            val prevD = d[i - 1]
            val nextD = d[i]
            if (prevD * nextD <= 0f) {
                m[i] = 0f
            } else {
                val w1 = 2f * h[i] + h[i - 1]
                val w2 = h[i] + 2f * h[i - 1]
                m[i] = (w1 + w2) / (w1 / prevD + w2 / nextD)
            }
        }

        // Fritsch-Carlson monotonicity clamp
        for (i in 0 until n - 1) {
            val secant = d[i]
            if (abs(secant) < 1e-6f) {
                m[i] = 0f
                m[i + 1] = 0f
            } else {
                val alpha = m[i] / secant
                val beta = m[i + 1] / secant
                val r2 = alpha * alpha + beta * beta
                if (r2 > 9f) {
                    val tau = 3f / sqrt(r2)
                    m[i] = tau * alpha * secant
                    m[i + 1] = tau * beta * secant
                }
            }
        }

        val clampedLow = geom.clampedLow
        val clampedHigh = geom.clampedHigh
        val segForPoint = geom.segForPoint
        val h00 = geom.h00
        val h10 = geom.h10
        val h01 = geom.h01
        val h11 = geom.h11
        val yFirst = gains[0]
        val yLast = if (n - 1 < gains.size) gains[n - 1] else 0f

        for (idx in 0 until points) {
            if (clampedLow[idx]) {
                outDb[idx] = yFirst
            } else if (clampedHigh[idx]) {
                outDb[idx] = yLast
            } else {
                val seg = segForPoint[idx]
                val y0 = if (seg < gains.size) gains[seg] else 0f
                val y1 = if (seg + 1 < gains.size) gains[seg + 1] else 0f
                outDb[idx] = h00[idx] * y0 + h10[idx] * m[seg] + h01[idx] * y1 + h11[idx] * m[seg + 1]
            }
        }
    }

    /**
     * Convenience overload for callers holding a [List].
     */
    fun evaluateInto(
        gains: List<Float>,
        frequencies: FloatArray,
        outDb: FloatArray,
        minFreq: Double = 20.0,
        maxFreq: Double = 20000.0,
    ) {
        val arr = FloatArray(frequencies.size) { i -> gains.getOrElse(i) { 0f } }
        evaluateInto(arr, frequencies, outDb, minFreq, maxFreq)
    }
}
