package com.example.audio

import android.content.Context
import android.media.AudioManager
import android.media.audiofx.Visualizer
import android.os.SystemClock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.pow

/**
 * Lightweight, session-0 system FFT audio visualizer backed by Android's [Visualizer] API.
 *
 * Completely isolated from the equalizer DSP chain so it never affects audio quality or latency.
 * Writes logarithmically spaced magnitude bars (`0f..1f`) into a reusable [targetLevels] buffer
 * for silky 120 Hz frame-interpolated rendering inside the EQ plot canvas.
 */
class SystemAudioVisualizer(context: Context) {

    private val audioManager = context.applicationContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private var visualizer: Visualizer? = null

    /**
     * Reusable target spectrum buffer written by the Visualizer callback thread and read on
     * the UI frame clock (lock-free single-float reads are completely tear-free on ART).
     */
    val targetLevels = FloatArray(BAR_COUNT)

    private val _isAudioPlaying = MutableStateFlow(false)
    val isAudioPlaying: StateFlow<Boolean> = _isAudioPlaying.asStateFlow()

    @Volatile
    private var lastSignalElapsedMs = 0L

    private val barMinFreqs = FloatArray(BAR_COUNT)
    private val barMaxFreqs = FloatArray(BAR_COUNT)
    private val barTiltGain = FloatArray(BAR_COUNT)

    init {
        val logSpan = ln(MAX_FREQ / MIN_FREQ)
        for (i in 0 until BAR_COUNT) {
            val t0 = i.toFloat() / BAR_COUNT
            val t1 = (i + 1).toFloat() / BAR_COUNT
            val f0 = (MIN_FREQ * (MAX_FREQ / MIN_FREQ).pow(t0.toDouble())).toFloat()
            val f1 = (MIN_FREQ * (MAX_FREQ / MIN_FREQ).pow(t1.toDouble())).toFloat()
            barMinFreqs[i] = f0
            barMaxFreqs[i] = max(f1, f0 + 1f)
            // Subtle pink-tilt boost so treble/vocals stay lively alongside bass energy
            val tCenter = (ln(((f0 + f1) * 0.5f) / MIN_FREQ) / logSpan).toFloat().coerceIn(0f, 1f)
            barTiltGain[i] = 0.85f + tCenter * 0.95f
        }
    }

    fun start() {
        if (visualizer != null) return
        runCatching {
            val range = Visualizer.getCaptureSizeRange()
            val captureSize = range[1].coerceIn(range[0], 1024)
            val vis = Visualizer(0)
            vis.captureSize = captureSize
            vis.scalingMode = Visualizer.SCALING_MODE_NORMALIZED
            vis.setDataCaptureListener(
                object : Visualizer.OnDataCaptureListener {
                    override fun onWaveFormDataCapture(
                        visualizer: Visualizer?,
                        waveform: ByteArray?,
                        samplingRate: Int,
                    ) = Unit

                    override fun onFftDataCapture(
                        visualizer: Visualizer?,
                        fft: ByteArray?,
                        samplingRate: Int,
                    ) {
                        if (fft == null || fft.size < 4) return
                        processFftFrame(fft, samplingRate)
                    }
                },
                Visualizer.getMaxCaptureRate(),
                false,
                true,
            )
            vis.enabled = true
            visualizer = vis
        }
    }

    fun stop() {
        val vis = visualizer
        visualizer = null
        if (vis != null) {
            runCatching { vis.enabled = false }
            runCatching { vis.setDataCaptureListener(null, 0, false, false) }
            runCatching { vis.release() }
        }
        targetLevels.fill(0f)
        _isAudioPlaying.value = false
    }

    private fun processFftFrame(fft: ByteArray, samplingRateMilliHz: Int) {
        val sampleRateHz = (samplingRateMilliHz / 1000f).takeIf { it >= 8000f } ?: 48000f
        val binCount = fft.size / 2
        val hzPerBin = sampleRateHz / fft.size.toFloat()

        // Quick energy check to detect actual audio playback vs silence
        var peakMag = 0f
        for (k in 1 until binCount) {
            val re = fft[2 * k].toFloat()
            val im = fft[2 * k + 1].toFloat()
            val mag = hypot(re, im)
            if (mag > peakMag) peakMag = mag
        }

        val now = SystemClock.elapsedRealtime()
        val hasEnergy = peakMag >= SILENCE_MAG_THRESHOLD
        val musicActive = runCatching { audioManager.isMusicActive }.getOrDefault(false)

        if (hasEnergy) {
            lastSignalElapsedMs = now
        }

        val playing = hasEnergy || (musicActive && now - lastSignalElapsedMs < SILENCE_HOLD_MS)
        if (!playing) {
            targetLevels.fill(0f)
            if (_isAudioPlaying.value) _isAudioPlaying.value = false
            return
        }

        for (bar in 0 until BAR_COUNT) {
            val fStart = barMinFreqs[bar]
            val fEnd = barMaxFreqs[bar]
            val binStart = (fStart / hzPerBin).toInt().coerceIn(1, binCount - 1)
            val binEnd = (fEnd / hzPerBin).toInt().coerceIn(binStart, binCount - 1)

            val rawMag = if (binStart == binEnd) {
                // Smooth linear interpolation between neighboring FFT bins for sub-bass bars
                val exactBin = (fStart + fEnd) * 0.5f / hzPerBin
                val k0 = exactBin.toInt().coerceIn(1, binCount - 1)
                val k1 = (k0 + 1).coerceAtMost(binCount - 1)
                val frac = (exactBin - k0).coerceIn(0f, 1f)
                val m0 = hypot(fft[2 * k0].toFloat(), fft[2 * k0 + 1].toFloat())
                val m1 = hypot(fft[2 * k1].toFloat(), fft[2 * k1 + 1].toFloat())
                m0 + (m1 - m0) * frac
            } else {
                // Peak-biased magnitude across bins in the bar's octave slice
                var maxInBand = 0f
                var sumInBand = 0f
                var count = 0
                for (k in binStart..binEnd) {
                    val m = hypot(fft[2 * k].toFloat(), fft[2 * k + 1].toFloat())
                    if (m > maxInBand) maxInBand = m
                    sumInBand += m
                    count++
                }
                val avg = sumInBand / max(1, count)
                maxInBand * 0.65f + avg * 0.35f
            }

            val tilted = rawMag * barTiltGain[bar]
            // Smooth log/dB mapping from quiet room nuance to full-scale peaks
            val dbNorm = if (tilted <= 0.35f) {
                0f
            } else {
                val db = 20f * log10(tilted / 128f)
                ((db + DB_FLOOR) / DB_FLOOR).coerceIn(0f, 1f)
            }
            targetLevels[bar] = dbNorm
        }

        if (!_isAudioPlaying.value) {
            _isAudioPlaying.value = true
        }
    }

    companion object {
        const val BAR_COUNT = 48
        private const val MIN_FREQ = 24.0
        private const val MAX_FREQ = 18000.0
        private const val DB_FLOOR = 44f
        private const val SILENCE_MAG_THRESHOLD = 1.1f
        private const val SILENCE_HOLD_MS = 280L
    }
}
