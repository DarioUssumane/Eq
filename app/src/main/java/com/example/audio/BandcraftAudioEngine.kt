package com.example.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.net.Uri
import android.os.Process
import com.example.model.AudioSource
import com.example.model.BAND_COUNT
import com.example.model.BandType
import com.example.model.DEFAULT_BAND_FREQUENCIES
import com.example.model.DEFAULT_BAND_QS
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.tanh
import kotlin.random.Random

/**
 * Real-time stereo PCM DSP engine backed by Android AudioTrack.
 * Chain: source -> fadeGain -> dry/wet crossfade through 10 cascaded RBJ biquad filters
 * -> soft limiter + tanh soft-clipper -> post-FFT analyser -> outputGain -> AudioTrack.
 */
class BandcraftAudioEngine(private val context: Context) {
    val sampleRate: Int = 48000
    val fftProcessor = FftProcessor(fftSize = 2048)

    private val filters = Array(BAND_COUNT) { i ->
        BiquadFilter(
            type = BandType.forIndex(i),
            frequencyHz = DEFAULT_BAND_FREQUENCIES[i],
            q = DEFAULT_BAND_QS[i],
            gainDb = 0f,
            sampleRate = sampleRate.toDouble(),
        )
    }

    private val isRunning = AtomicBoolean(false)
    private var audioThread: Thread? = null
    private var audioTrack: AudioTrack? = null

    @Volatile var currentSource: AudioSource = AudioSource.DEMO
    @Volatile var sineFrequencyHz: Float = 440f
    @Volatile var eqEnabled: Boolean = true
    @Volatile var outputVolumeGain: Float = 1f
    @Volatile var loopFile: Boolean = true

    private var fileDecoder: AudioFileDecoder? = null
    private val spectrumLock = Any()
    private val spectrumBins = FloatArray(fftProcessor.fftSize / 2) { -90f }

    // Smooth wet/dry crossfade state (avoids clicks when bypassing)
    private var wetMix = 1.0
    private var masterFade = 0.0
    private var limiterEnv = 0.0

    // Pink noise Paul Kellet state (stereo)
    private var pL0 = 0.0; private var pL1 = 0.0; private var pL2 = 0.0
    private var pL3 = 0.0; private var pL4 = 0.0; private var pL5 = 0.0; private var pL6 = 0.0
    private var pR0 = 0.0; private var pR1 = 0.0; private var pR2 = 0.0
    private var pR3 = 0.0; private var pR4 = 0.0; private var pR5 = 0.0; private var pR6 = 0.0

    // Sine test tone phase
    private var sinePhase = 0.0

    // Demo musical loop state (116 BPM stereo synth chords + arpeggio + drums + studio reverb)
    private var demoSamplePos = 0L
    private val reverbCombL = Array(4) { i -> FloatArray(listOf(1557, 1617, 1491, 1422)[i]) }
    private val reverbCombR = Array(4) { i -> FloatArray(listOf(1580, 1640, 1514, 1445)[i]) }
    private val reverbCombIdxL = IntArray(4)
    private val reverbCombIdxR = IntArray(4)
    private val reverbCombFiltL = FloatArray(4)
    private val reverbCombFiltR = FloatArray(4)

    @Volatile
    var onFilePlaybackEnded: (() -> Unit)? = null

    fun isPlaying(): Boolean = isRunning.get()

    fun updateBands(gains: List<Float>) {
        val sr = sampleRate.toDouble()
        for (i in 0 until BAND_COUNT) {
            filters[i].update(
                frequencyHz = DEFAULT_BAND_FREQUENCIES[i],
                q = DEFAULT_BAND_QS[i],
                gainDb = gains.getOrElse(i) { 0f },
                sampleRate = sr,
            )
        }
    }

    fun copySpectrumBins(dest: FloatArray) {
        synchronized(spectrumLock) {
            val n = minOf(dest.size, spectrumBins.size)
            System.arraycopy(spectrumBins, 0, dest, 0, n)
        }
    }

    fun decaySpectrumWhenStopped() {
        val temp = FloatArray(fftProcessor.fftSize / 2)
        fftProcessor.decayTowardsSilence(temp, factor = 0.86f)
        synchronized(spectrumLock) {
            System.arraycopy(temp, 0, spectrumBins, 0, spectrumBins.size)
        }
    }

    fun loadAudioFile(uri: Uri): Triple<Boolean, String, Double> {
        fileDecoder?.release()
        val dec = AudioFileDecoder(context, uri, targetSampleRate = sampleRate)
        dec.loop = loopFile
        val ok = dec.open()
        return if (ok) {
            fileDecoder = dec
            currentSource = AudioSource.FILE
            Triple(true, dec.displayName, dec.durationSeconds)
        } else {
            dec.release()
            fileDecoder = null
            Triple(false, "Unsupported audio file", 0.0)
        }
    }

    fun hasLoadedFile(): Boolean = fileDecoder != null

    fun getFilePositionSeconds(): Double = fileDecoder?.currentSeconds ?: 0.0

    fun getFileDurationSeconds(): Double = fileDecoder?.durationSeconds ?: 0.0

    fun seekFile(seconds: Double) {
        fileDecoder?.seekTo(seconds)
    }

    fun setFileLoop(enabled: Boolean) {
        loopFile = enabled
        fileDecoder?.loop = enabled
    }

    fun start() {
        if (isRunning.getAndSet(true)) return
        filters.forEach { it.resetState() }
        masterFade = 0.0
        wetMix = if (eqEnabled) 1.0 else 0.0
        limiterEnv = 0.0

        val minBuf = AudioTrack.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_OUT_STEREO,
            AudioFormat.ENCODING_PCM_16BIT,
        ).coerceAtLeast(4096)

        val track = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build()
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setSampleRate(sampleRate)
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                    .build()
            )
            .setBufferSizeInBytes(minBuf * 2)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()

        audioTrack = track
        track.play()

        audioThread = Thread({
            Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO)
            val blockFrames = 512
            val srcL = FloatArray(blockFrames)
            val srcR = FloatArray(blockFrames)
            val pcmOut = ShortArray(blockFrames * 2)
            val fftAccum = FloatArray(fftProcessor.fftSize)
            var fftPos = 0
            val fftOut = FloatArray(fftProcessor.fftSize / 2)
            val rng = Random(42)

            while (isRunning.get()) {
                when (currentSource) {
                    AudioSource.DEMO -> renderDemoLoop(srcL, srcR, blockFrames, rng)
                    AudioSource.PINK -> renderPinkNoise(srcL, srcR, blockFrames, rng)
                    AudioSource.WHITE -> renderWhiteNoise(srcL, srcR, blockFrames, rng)
                    AudioSource.SINE -> renderSineTone(srcL, srcR, blockFrames)
                    AudioSource.FILE -> {
                        val dec = fileDecoder
                        if (dec != null) {
                            dec.readStereo(srcL, srcR, blockFrames)
                            if (dec.reachedEnd && !dec.loop) {
                                isRunning.set(false)
                                onFilePlaybackEnded?.invoke()
                            }
                        } else {
                            renderDemoLoop(srcL, srcR, blockFrames, rng)
                        }
                    }
                }

                val targetWet = if (eqEnabled) 1.0 else 0.0
                val gainTarget = outputVolumeGain.toDouble().coerceIn(0.0, 1.0)

                for (i in 0 until blockFrames) {
                    masterFade += (1.0 - masterFade) * 0.004
                    wetMix += (targetWet - wetMix) * 0.0025

                    val dryL = srcL[i].toDouble() * masterFade
                    val dryR = srcR[i].toDouble() * masterFade

                    // Cascaded 10-band RBJ biquad filter bank
                    var wL = dryL
                    var wR = dryR
                    for (b in 0 until BAND_COUNT) {
                        wL = filters[b].processLeft(wL)
                        wR = filters[b].processRight(wR)
                    }

                    // Dry/wet crossfade + gentle headroom pad before soft limiter
                    var outL = (dryL * (1.0 - wetMix) + wL * wetMix) * 0.85
                    var outR = (dryR * (1.0 - wetMix) + wR * wetMix) * 0.85

                    // Soft safety limiter (attack ~2ms, release ~100ms)
                    val peak = maxOf(abs(outL), abs(outR))
                    val targetEnv = if (peak > 0.89) peak / 0.89 else 1.0
                    val coeff = if (targetEnv > limiterEnv) 0.01 else 0.00025
                    limiterEnv += (targetEnv - limiterEnv) * coeff
                    if (limiterEnv > 1.0) {
                        outL /= limiterEnv
                        outR /= limiterEnv
                    }

                    // Tanh soft-clipper: linear below 0.88, smooth ceiling to 0.99
                    outL = softClip(outL) * gainTarget
                    outR = softClip(outR) * gainTarget

                    val mono = ((outL + outR) * 0.5).toFloat()
                    fftAccum[fftPos++] = mono
                    if (fftPos >= fftAccum.size) {
                        fftProcessor.pushAndComputeDb(fftAccum, fftOut, smoothing = 0.72f)
                        synchronized(spectrumLock) {
                            System.arraycopy(fftOut, 0, spectrumBins, 0, fftOut.size)
                        }
                        // 50% overlap for crisp 60 fps updates
                        System.arraycopy(fftAccum, fftAccum.size / 2, fftAccum, 0, fftAccum.size / 2)
                        fftPos = fftAccum.size / 2
                    }

                    pcmOut[i * 2] = (outL.coerceIn(-1.0, 1.0) * 32767.0).toInt().toShort()
                    pcmOut[i * 2 + 1] = (outR.coerceIn(-1.0, 1.0) * 32767.0).toInt().toShort()
                }

                val written = track.write(pcmOut, 0, pcmOut.size)
                if (written < 0) break
            }

            runCatching { track.pause() }
            runCatching { track.flush() }
            runCatching { track.stop() }
            runCatching { track.release() }
        }, "BandcraftAudioThread").also { it.start() }
    }

    fun stop() {
        isRunning.set(false)
        audioThread?.join(250)
        audioThread = null
        audioTrack = null
    }

    fun release() {
        stop()
        fileDecoder?.release()
        fileDecoder = null
    }

    private fun softClip(x: Double): Double {
        val ax = abs(x)
        if (ax <= 0.88) return x
        val sign = if (x >= 0.0) 1.0 else -1.0
        val excess = (ax - 0.88) / 0.11
        return sign * (0.88 + 0.11 * tanh(excess))
    }

    private fun renderWhiteNoise(outL: FloatArray, outR: FloatArray, frames: Int, rng: Random) {
        val amp = 0.22f
        for (i in 0 until frames) {
            outL[i] = (rng.nextFloat() * 2f - 1f) * amp
            outR[i] = (rng.nextFloat() * 2f - 1f) * amp
        }
    }

    private fun renderPinkNoise(outL: FloatArray, outR: FloatArray, frames: Int, rng: Random) {
        val scale = 0.055f
        for (i in 0 until frames) {
            val wL = rng.nextDouble() * 2.0 - 1.0
            pL0 = 0.99886 * pL0 + wL * 0.0555179
            pL1 = 0.99332 * pL1 + wL * 0.0750759
            pL2 = 0.96900 * pL2 + wL * 0.1538520
            pL3 = 0.86650 * pL3 + wL * 0.3104856
            pL4 = 0.55000 * pL4 + wL * 0.5329522
            pL5 = -0.7616 * pL5 - wL * 0.0168980
            val pinkL = pL0 + pL1 + pL2 + pL3 + pL4 + pL5 + pL6 + wL * 0.5362
            pL6 = wL * 0.115926

            val wR = rng.nextDouble() * 2.0 - 1.0
            pR0 = 0.99886 * pR0 + wR * 0.0555179
            pR1 = 0.99332 * pR1 + wR * 0.0750759
            pR2 = 0.96900 * pR2 + wR * 0.1538520
            pR3 = 0.86650 * pR3 + wR * 0.3104856
            pR4 = 0.55000 * pR4 + wR * 0.5329522
            pR5 = -0.7616 * pR5 - wR * 0.0168980
            val pinkR = pR0 + pR1 + pR2 + pR3 + pR4 + pR5 + pR6 + wR * 0.5362
            pR6 = wR * 0.115926

            outL[i] = (pinkL * scale).toFloat()
            outR[i] = (pinkR * scale).toFloat()
        }
    }

    private fun renderSineTone(outL: FloatArray, outR: FloatArray, frames: Int) {
        val freq = sineFrequencyHz.toDouble().coerceIn(20.0, 20000.0)
        val inc = 2.0 * PI * freq / sampleRate
        val amp = 0.38
        for (i in 0 until frames) {
            val s = (sin(sinePhase) * amp).toFloat()
            outL[i] = s
            outR[i] = s
            sinePhase += inc
            if (sinePhase >= 2.0 * PI) sinePhase -= 2.0 * PI
        }
    }

    /**
     * Studio-grade procedural musical loop (116 BPM, 4-bar chord progression Dm9 -> Bbmaj7 -> Fmaj7 -> C6)
     * with full-spectrum energy (sub bass kick, warm Rhodes chords, crisp hi-hats, stereo room reverb).
     */
    private fun renderDemoLoop(outL: FloatArray, outR: FloatArray, frames: Int, rng: Random) {
        val sr = sampleRate.toDouble()
        val beatsPerSec = 116.0 / 60.0
        val samplesPerBeat = sr / beatsPerSec
        val barSamples = samplesPerBeat * 4.0
        val loopSamples = barSamples * 4.0

        // MIDI note chords: Dm9, Bbmaj7, Fmaj7, C6
        val chords = arrayOf(
            intArrayOf(50, 57, 60, 64, 69),
            intArrayOf(46, 53, 57, 60, 62),
            intArrayOf(53, 57, 60, 64, 67),
            intArrayOf(48, 55, 57, 60, 64),
        )
        val bassNotes = intArrayOf(38, 34, 41, 36)

        for (i in 0 until frames) {
            val pos = (demoSamplePos % loopSamples.toLong()).toDouble()
            demoSamplePos++
            val barIdx = (pos / barSamples).toInt().coerceIn(0, 3)
            val barPos = pos - barIdx * barSamples
            val beatInBar = barPos / samplesPerBeat
            val beatFrac = beatInBar - beatInBar.toInt()
            val beatTimeSec = beatFrac / beatsPerSec
            val barTimeSec = barPos / sr
            val tSec = demoSamplePos / sr

            val chord = chords[barIdx]
            // 1. Warm Rhodes/pad chord (stereo spread)
            var padL = 0.0
            var padR = 0.0
            val padEnv = (1.0 - exp(-barTimeSec * 8.0)) * exp(-barTimeSec * 0.42)
            for (nIdx in chord.indices) {
                val freq = midiToHz(chord[nIdx])
                val phase = 2.0 * PI * freq * tSec
                val voice = (sin(phase) + 0.30 * sin(phase * 2.0) * exp(-barTimeSec * 1.4) + 0.12 * sin(phase * 3.0) * exp(-barTimeSec * 2.6))
                val pan = -0.55 + (nIdx.toDouble() / (chord.size - 1)) * 1.1
                padL += voice * (0.5 - pan * 0.35)
                padR += voice * (0.5 + pan * 0.35)
            }
            padL *= padEnv * 0.075
            padR *= padEnv * 0.075

            // 2. Melodic eighth-note electric piano pluck
            val eighthIdx = (beatInBar * 2.0).toInt()
            val eighthFrac = (beatInBar * 2.0) - eighthIdx
            val eighthSec = eighthFrac / (beatsPerSec * 2.0)
            val pluckNote = chord[(eighthIdx * 2 + barIdx) % chord.size] + 12
            val pluckFreq = midiToHz(pluckNote)
            val pluckEnv = (1.0 - exp(-eighthSec * 90.0)) * exp(-eighthSec * 9.5)
            val pluck = (sin(2.0 * PI * pluckFreq * tSec) + 0.35 * sin(4.0 * PI * pluckFreq * tSec)) * pluckEnv * 0.095
            val pluckPan = if (eighthIdx % 2 == 0) 0.32 else -0.32

            // 3. Punchy studio bass line
            val bassFreq = midiToHz(bassNotes[barIdx])
            val bassHit = (beatInBar * 2.0) % 4.0
            val bassSec = (bassHit - bassHit.toInt()) / (beatsPerSec * 2.0)
            val bassEnv = (1.0 - exp(-bassSec * 45.0)) * exp(-bassSec * 3.2)
            val bass = (sin(2.0 * PI * bassFreq * tSec) + 0.25 * sin(4.0 * PI * bassFreq * tSec)) * bassEnv * 0.22

            // 4. Tight acoustic-style kick on beats 0, 1, 2, 3
            val kickPitch = 46.0 + 115.0 * exp(-beatTimeSec * 28.0)
            val kickEnv = exp(-beatTimeSec * 12.5)
            val kick = sin(2.0 * PI * kickPitch * beatTimeSec) * kickEnv * 0.36

            // 5. Crisp brushed hi-hat on 16th/8th off-beats + soft rim on 1 & 3
            val noise = rng.nextDouble() * 2.0 - 1.0
            val hatEnv = if (eighthIdx % 2 == 1) exp(-eighthSec * 42.0) else exp(-eighthSec * 65.0) * 0.45
            val hat = noise * hatEnv * 0.075
            val snareOn = beatInBar.toInt() == 1 || beatInBar.toInt() == 3
            val snareEnv = if (snareOn) exp(-beatTimeSec * 22.0) else 0.0
            val snare = (noise * 0.65 + sin(2.0 * PI * 195.0 * beatTimeSec) * 0.35) * snareEnv * 0.14

            val dryL = (padL + pluck * (0.5 - pluckPan * 0.5) + bass + kick + snare + hat * 0.85).toFloat()
            val dryR = (padR + pluck * (0.5 + pluckPan * 0.5) + bass + kick + snare + hat * 1.0).toFloat()

            // Lightweight stereo studio room reverb on pad + pluck
            val verbInL = (padL + pluck * 0.5).toFloat()
            val verbInR = (padR + pluck * 0.5).toFloat()
            var revL = 0f
            var revR = 0f
            for (c in 0 until 4) {
                val bufL = reverbCombL[c]
                val idxL = reverbCombIdxL[c]
                val outCL = bufL[idxL]
                reverbCombFiltL[c] = outCL * 0.55f + reverbCombFiltL[c] * 0.45f
                bufL[idxL] = verbInL + reverbCombFiltL[c] * 0.72f
                reverbCombIdxL[c] = (idxL + 1) % bufL.size
                revL += outCL

                val bufR = reverbCombR[c]
                val idxR = reverbCombIdxR[c]
                val outCR = bufR[idxR]
                reverbCombFiltR[c] = outCR * 0.55f + reverbCombFiltR[c] * 0.45f
                bufR[idxR] = verbInR + reverbCombFiltR[c] * 0.72f
                reverbCombIdxR[c] = (idxR + 1) % bufR.size
                revR += outCR
            }

            outL[i] = dryL + revL * 0.11f
            outR[i] = dryR + revR * 0.11f
        }
    }

    private fun midiToHz(midi: Int): Double = 440.0 * 2.0.pow((midi - 69) / 12.0)
}
