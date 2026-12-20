package com.example.ui

import android.app.Application
import android.content.Context
import android.media.AudioManager
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.audio.BandcraftAudioEngine
import com.example.data.EqPreferences
import com.example.model.AudioSource
import com.example.model.BAND_COUNT
import com.example.model.BlendSource
import com.example.model.DEFAULT_EQ1_SEED
import com.example.model.EqSlot
import com.example.model.EqState
import com.example.model.GAIN_MAX
import com.example.model.GAIN_MIN
import com.example.model.ServiceStatus
import com.example.service.GlobalEqService
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.pow

data class BandcraftUiState(
    val eq: EqState = EqState(),
    val isPlaying: Boolean = false,
    val source: AudioSource = AudioSource.DEMO,
    val sineFreqHz: Float = 440f,
    val fileName: String? = null,
    val filePositionSec: Double = 0.0,
    val fileDurationSec: Double = 0.0,
    val fileLoop: Boolean = true,
    val fileError: String? = null,
    val spectrumBins: FloatArray = FloatArray(1024) { -90f },
    val serviceStatus: ServiceStatus = ServiceStatus(),
    val deviceVolumeStep: Int = 10,
    val deviceVolumeMax: Int = 15,
    val spectrumTick: Long = 0L,
) {
    val sampleRate: Int get() = 48000
}

class BandcraftViewModel(application: Application) : AndroidViewModel(application) {

    private val context: Context = application.applicationContext
    private val prefs = EqPreferences(context)
    private val audioEngine = BandcraftAudioEngine(context)
    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager

    private val _uiState = MutableStateFlow(BandcraftUiState())
    val uiState: StateFlow<BandcraftUiState> = _uiState.asStateFlow()

    private var hasBootedService = false

    init {
        val loaded = prefs.load()
        val maxVol = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        val curVol = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC).coerceIn(0, maxVol)
        val initialBlend = if (loaded.dualMode && loaded.blendSource == BlendSource.VOLUME) {
            curVol.toFloat() / maxVol.toFloat()
        } else {
            loaded.eqBlend
        }
        val initialEq = loaded.copy(eqBlend = initialBlend)

        audioEngine.eqEnabled = initialEq.eqEnabled
        audioEngine.updateBands(initialEq.effectiveGains())
        audioEngine.onFilePlaybackEnded = {
            _uiState.update { it.copy(isPlaying = false, filePositionSec = it.fileDurationSec) }
        }

        _uiState.value = BandcraftUiState(
            eq = initialEq,
            serviceStatus = GlobalEqService.status.value.copy(
                notificationsAllowed = GlobalEqService.areNotificationsAllowed(context)
            ),
            deviceVolumeStep = curVol,
            deviceVolumeMax = maxVol,
        )

        observeServiceFlows()
        startVisualTicker()
    }

    fun bootGlobalServiceOnce() {
        if (hasBootedService) return
        hasBootedService = true
        if (!GlobalEqService.status.value.running) {
            GlobalEqService.start(context)
        }
    }

    fun refreshPermissions() {
        _uiState.update {
            it.copy(
                serviceStatus = it.serviceStatus.copy(
                    notificationsAllowed = GlobalEqService.areNotificationsAllowed(context)
                )
            )
        }
    }

    fun refreshHardwareVolume() {
        val maxVol = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        val curVol = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC).coerceIn(0, maxVol)
        val ratio = curVol.toFloat() / maxVol.toFloat()
        _uiState.update { current ->
            val nextEq = if (current.eq.dualMode && current.eq.blendSource == BlendSource.VOLUME) {
                current.eq.copy(eqBlend = ratio)
            } else {
                current.eq
            }
            if (nextEq != current.eq) {
                applyEq(nextEq, persist = true, notifyService = true)
            }
            current.copy(
                eq = nextEq,
                deviceVolumeStep = curVol,
                deviceVolumeMax = maxVol,
            )
        }
    }

    fun toggleDualMode(enableDual: Boolean) {
        _uiState.update { current ->
            val eq = current.eq
            if (eq.dualMode == enableDual) return@update current
            var nextEq1 = eq.eq1Gains
            var nextInit = eq.hasInitializedDual
            if (enableDual && !eq.hasInitializedDual && eq.isSlotFlat(EqSlot.EQ1) && eq.isSlotFlat(EqSlot.EQ2)) {
                nextEq1 = DEFAULT_EQ1_SEED.toList()
                nextInit = true
            }
            val nextBlend = if (enableDual && eq.blendSource == BlendSource.VOLUME) {
                current.deviceVolumeStep.toFloat() / current.deviceVolumeMax.coerceAtLeast(1).toFloat()
            } else {
                eq.eqBlend
            }
            val updated = eq.copy(
                dualMode = enableDual,
                activeSlot = if (enableDual) eq.activeSlot else EqSlot.EQ1,
                eq1Gains = nextEq1,
                eqBlend = nextBlend,
                hasInitializedDual = nextInit,
            )
            applyEq(updated, persist = true, notifyService = true)
            current.copy(eq = updated)
        }
    }

    fun togglePower() {
        _uiState.update { current ->
            val updated = current.eq.copy(eqEnabled = !current.eq.eqEnabled)
            applyEq(updated, persist = true, notifyService = true)
            current.copy(eq = updated)
        }
    }

    fun selectSlot(slot: EqSlot) {
        _uiState.update { it.copy(eq = it.eq.copy(activeSlot = slot)) }
    }

    fun setBlendSource(source: BlendSource) {
        _uiState.update { current ->
            val nextBlend = if (source == BlendSource.VOLUME) {
                current.deviceVolumeStep.toFloat() / current.deviceVolumeMax.coerceAtLeast(1).toFloat()
            } else {
                current.eq.eqBlend
            }
            val updated = current.eq.copy(blendSource = source, eqBlend = nextBlend)
            applyEq(updated, persist = true, notifyService = true)
            current.copy(eq = updated)
        }
    }

    fun setEqBlend(blend: Float) {
        val clamped = blend.coerceIn(0f, 1f)
        _uiState.update { current ->
            val updated = current.eq.copy(eqBlend = clamped)
            // If user drags slider while in Phone Volume mode, adjust STREAM_MUSIC smoothly
            if (current.eq.blendSource == BlendSource.VOLUME) {
                val maxVol = current.deviceVolumeMax.coerceAtLeast(1)
                val step = (clamped * maxVol).toInt().coerceIn(0, maxVol)
                runCatching {
                    audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, step, 0)
                }
                applyEq(updated, persist = true, notifyService = true)
                return@update current.copy(eq = updated, deviceVolumeStep = step)
            }
            applyEq(updated, persist = true, notifyService = true)
            current.copy(eq = updated)
        }
    }

    fun setBandGain(bandIndex: Int, gainDb: Float) {
        if (bandIndex !in 0 until BAND_COUNT) return
        val clamped = gainDb.coerceIn(GAIN_MIN, GAIN_MAX)
        _uiState.update { current ->
            val eq = current.eq
            val updated = if (eq.dualMode && eq.activeSlot == EqSlot.EQ2) {
                val list = eq.eq2Gains.toMutableList()
                list[bandIndex] = clamped
                eq.copy(eq2Gains = list)
            } else {
                val list = eq.eq1Gains.toMutableList()
                list[bandIndex] = clamped
                eq.copy(eq1Gains = list)
            }
            applyEq(updated, persist = true, notifyService = true)
            current.copy(eq = updated)
        }
    }

    fun resetBand(bandIndex: Int) {
        setBandGain(bandIndex, 0f)
    }

    fun toggleBandMute(bandIndex: Int) {
        if (bandIndex !in 0 until BAND_COUNT) return
        _uiState.update { current ->
            val mutes = current.eq.bandMuted.toMutableList()
            mutes[bandIndex] = !mutes[bandIndex]
            val updated = current.eq.copy(bandMuted = mutes)
            applyEq(updated, persist = true, notifyService = true)
            current.copy(eq = updated)
        }
    }

    fun copyActiveSlotToOther() {
        _uiState.update { current ->
            val eq = current.eq
            val updated = if (eq.activeSlot == EqSlot.EQ1) {
                eq.copy(eq2Gains = eq.eq1Gains.toList())
            } else {
                eq.copy(eq1Gains = eq.eq2Gains.toList())
            }
            applyEq(updated, persist = true, notifyService = true)
            current.copy(eq = updated)
        }
    }

    fun resetActiveSlot() {
        _uiState.update { current ->
            val eq = current.eq
            val flat = List(BAND_COUNT) { 0f }
            val updated = if (eq.dualMode && eq.activeSlot == EqSlot.EQ2) {
                eq.copy(eq2Gains = flat)
            } else {
                eq.copy(eq1Gains = flat, bandMuted = List(BAND_COUNT) { false })
            }
            applyEq(updated, persist = true, notifyService = true)
            current.copy(eq = updated)
        }
    }

    fun togglePlayStop() {
        if (audioEngine.isPlaying()) {
            audioEngine.stop()
            _uiState.update { it.copy(isPlaying = false) }
        } else {
            audioEngine.currentSource = _uiState.value.source
            audioEngine.eqEnabled = _uiState.value.eq.eqEnabled
            audioEngine.updateBands(_uiState.value.eq.effectiveGains())
            audioEngine.start()
            _uiState.update { it.copy(isPlaying = true, fileError = null) }
        }
    }

    fun selectSource(source: AudioSource) {
        if (source == AudioSource.FILE && !audioEngine.hasLoadedFile()) return
        audioEngine.currentSource = source
        _uiState.update { it.copy(source = source, fileError = null) }
    }

    fun setSineFrequencyNorm(norm: Float) {
        val t = norm.coerceIn(0f, 1f).toDouble()
        val freq = (20.0 * (20000.0 / 20.0).pow(t)).toFloat().coerceIn(20f, 20000f)
        audioEngine.sineFrequencyHz = freq
        _uiState.update { it.copy(sineFreqHz = freq) }
    }

    fun sineFrequencyNorm(): Float {
        val f = _uiState.value.sineFreqHz.toDouble().coerceIn(20.0, 20000.0)
        return (ln(f / 20.0) / ln(20000.0 / 20.0)).toFloat().coerceIn(0f, 1f)
    }

    fun loadAudioFile(uri: Uri) {
        viewModelScope.launch {
            val (ok, name, duration) = audioEngine.loadAudioFile(uri)
            if (ok) {
                audioEngine.currentSource = AudioSource.FILE
                if (!audioEngine.isPlaying()) {
                    audioEngine.start()
                }
                _uiState.update {
                    it.copy(
                        source = AudioSource.FILE,
                        fileName = name,
                        fileDurationSec = duration,
                        filePositionSec = 0.0,
                        fileError = null,
                        isPlaying = true,
                    )
                }
            } else {
                _uiState.update { it.copy(fileError = name) }
            }
        }
    }

    fun seekFileNorm(norm: Float) {
        val duration = _uiState.value.fileDurationSec
        if (duration <= 0.0) return
        val target = duration * norm.coerceIn(0f, 1f).toDouble()
        audioEngine.seekFile(target)
        _uiState.update { it.copy(filePositionSec = target) }
    }

    fun toggleFileLoop() {
        val next = !_uiState.value.fileLoop
        audioEngine.setFileLoop(next)
        _uiState.update { it.copy(fileLoop = next) }
    }

    fun toggleGlobalService() {
        if (GlobalEqService.status.value.running) {
            GlobalEqService.stop(context)
        } else {
            GlobalEqService.start(context)
        }
    }

    private fun applyEq(eq: EqState, persist: Boolean, notifyService: Boolean) {
        audioEngine.eqEnabled = eq.eqEnabled
        audioEngine.updateBands(eq.effectiveGains())
        if (persist) prefs.save(eq)
        if (notifyService) GlobalEqService.notifyStateUpdated(context)
    }

    private fun observeServiceFlows() {
        viewModelScope.launch {
            GlobalEqService.status.collect { status ->
                _uiState.update { current ->
                    val syncedEnabled = if (status.running && status.enabled != current.eq.eqEnabled) {
                        audioEngine.eqEnabled = status.enabled
                        status.enabled
                    } else {
                        current.eq.eqEnabled
                    }
                    current.copy(
                        serviceStatus = status.copy(
                            notificationsAllowed = GlobalEqService.areNotificationsAllowed(context)
                        ),
                        eq = if (syncedEnabled != current.eq.eqEnabled) {
                            current.eq.copy(eqEnabled = syncedEnabled)
                        } else {
                            current.eq
                        },
                    )
                }
            }
        }
        viewModelScope.launch {
            GlobalEqService.deviceVolumeStep.collect { step ->
                val maxVol = GlobalEqService.deviceVolumeMax.value.coerceAtLeast(1)
                _uiState.update { current ->
                    val ratio = step.toFloat() / maxVol.toFloat()
                    val nextEq = if (current.eq.dualMode && current.eq.blendSource == BlendSource.VOLUME && abs(current.eq.eqBlend - ratio) > 0.005f) {
                        val updated = current.eq.copy(eqBlend = ratio)
                        audioEngine.updateBands(updated.effectiveGains())
                        updated
                    } else {
                        current.eq
                    }
                    current.copy(
                        eq = nextEq,
                        deviceVolumeStep = step,
                        deviceVolumeMax = maxVol,
                    )
                }
            }
        }
    }

    private fun startVisualTicker() {
        viewModelScope.launch {
            val buffer = FloatArray(audioEngine.fftProcessor.fftSize / 2)
            while (isActive) {
                val playing = audioEngine.isPlaying()
                if (playing) {
                    audioEngine.copySpectrumBins(buffer)
                    val filePos = if (_uiState.value.source == AudioSource.FILE) {
                        audioEngine.getFilePositionSeconds()
                    } else {
                        _uiState.value.filePositionSec
                    }
                    _uiState.update {
                        it.copy(
                            spectrumBins = buffer.copyOf(),
                            filePositionSec = filePos,
                            spectrumTick = it.spectrumTick + 1L,
                        )
                    }
                    delay(33L)
                } else {
                    audioEngine.decaySpectrumWhenStopped()
                    audioEngine.copySpectrumBins(buffer)
                    _uiState.update {
                        it.copy(
                            spectrumBins = buffer.copyOf(),
                            spectrumTick = it.spectrumTick + 1L,
                        )
                    }
                    delay(65L)
                }
            }
        }
    }

    override fun onCleared() {
        audioEngine.release()
        super.onCleared()
    }
}
