package com.example.ui

import android.app.Application
import android.content.Context
import android.media.AudioManager
import androidx.compose.runtime.Immutable
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.audio.AudioOutputMonitor
import com.example.audio.VolumeDbUtils
import com.example.data.EqPreferences
import com.example.model.BAND_COUNT
import com.example.model.BlendSource
import com.example.model.ConnectedAudioDevice
import com.example.model.DevicePresetLink
import com.example.model.EqPreset
import com.example.model.EqSlot
import com.example.model.EqState
import com.example.model.GAIN_MAX
import com.example.model.GAIN_MIN
import com.example.model.PresetMode
import com.example.model.ServiceStatus
import com.example.service.EqTileService
import com.example.service.GlobalEqService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs

@Immutable
data class BandcraftUiState(
    val eq: EqState = EqState(),
    val serviceStatus: ServiceStatus = ServiceStatus(),
    val deviceVolumeStep: Int = 10,
    val deviceVolumeMax: Int = 15,
    val deviceVolumeDb: Float = -10f,
    val deviceVolumeDbLabel: String = "-10.0 dB",
    val presets: List<EqPreset> = emptyList(),
    val activePresetId: String? = null,
    val hasUnsavedEdits: Boolean = false,
    val connectedDevice: ConnectedAudioDevice = ConnectedAudioDevice.PhoneSpeaker,
    val deviceLinks: List<DevicePresetLink> = emptyList(),
) {
    val sampleRate: Int get() = 48000

    fun currentModePresets(): List<EqPreset> {
        val targetMode = if (eq.dualMode) PresetMode.DUAL else PresetMode.SINGLE
        return presets.filter { it.mode == targetMode }
    }

    fun currentDeviceLink(): DevicePresetLink? =
        deviceLinks.firstOrNull { it.deviceKey == connectedDevice.key }

    fun linkedPresetForCurrentDevice(): EqPreset? {
        val link = currentDeviceLink() ?: return null
        return presets.firstOrNull { it.id == link.presetId }
    }
}

class BandcraftViewModel(application: Application) : AndroidViewModel(application) {

    private val context: Context = application.applicationContext
    private val prefs = EqPreferences(context)
    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager

    private val _uiState = MutableStateFlow(BandcraftUiState())
    val uiState: StateFlow<BandcraftUiState> = _uiState.asStateFlow()

    private val vmCreatedAtMs = System.currentTimeMillis()
    private var hasBootedService = false
    private var sawServiceRunning = false
    private var lastAutoEventTs = vmCreatedAtMs
    private var persistJob: Job? = null
    private val persistDirty = AtomicBoolean(false)
    private val audioOutputMonitor: AudioOutputMonitor

    init {
        val loaded = GlobalEqService.currentStateSnapshot() ?: prefs.load()
        val loadedPresets = prefs.loadPresets()
        val loadedLinks = prefs.loadDeviceLinks()
        val loadedActivePresetId = prefs.loadActivePresetId()
            ?.takeIf { id -> loadedPresets.any { it.id == id } }
        val loadedUnsaved = prefs.loadHasUnsavedEdits()

        audioOutputMonitor = AudioOutputMonitor(context) { device ->
            onAudioDeviceSwitched(device)
        }
        val detectedDevice = audioOutputMonitor.refreshNow(forceNotify = false)
        // Always sync lastDeviceKey to the current device on startup so reopening never
        // triggers a false device-switch that would overwrite the user's unsaved edits.
        prefs.saveLastDeviceKey(detectedDevice.key)

        val volReading = VolumeDbUtils.read(audioManager, detectedDevice.kind)
        val initialBlend = if (loaded.dualMode) {
            volReading.normalizedRatio
        } else {
            loaded.eqBlend
        }
        val initialEq = loaded.copy(
            blendSource = BlendSource.VOLUME,
            eqBlend = initialBlend,
        )

        GlobalEqService.pushLiveState(initialEq, immediate = true, updateNotif = false)

        _uiState.value = BandcraftUiState(
            eq = initialEq,
            serviceStatus = GlobalEqService.status.value.copy(
                notificationsAllowed = GlobalEqService.areNotificationsAllowed(context)
            ),
            deviceVolumeStep = volReading.step,
            deviceVolumeMax = volReading.maxStep,
            deviceVolumeDb = volReading.currentDb,
            deviceVolumeDbLabel = volReading.formatLabel(),
            presets = loadedPresets,
            activePresetId = loadedActivePresetId,
            hasUnsavedEdits = loadedUnsaved,
            connectedDevice = detectedDevice,
            deviceLinks = loadedLinks,
        )

        audioOutputMonitor.start()
        observeServiceFlows()
    }

    fun bootGlobalServiceOnce() {
        if (hasBootedService) return
        hasBootedService = true
        val eq = _uiState.value.eq
        if (eq.eqEnabled && !GlobalEqService.status.value.running) {
            GlobalEqService.start(context, initialState = eq)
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
        refreshAudioDevice()
    }

    fun refreshAudioDevice() {
        val detected = audioOutputMonitor.refreshNow(forceNotify = false)
        _uiState.update { it.copy(connectedDevice = detected) }
        GlobalEqService.refreshConnectedDevice()
    }

    fun refreshHardwareVolume() {
        val deviceKind = _uiState.value.connectedDevice.kind
        val reading = VolumeDbUtils.read(audioManager, deviceKind)
        val ratio = reading.normalizedRatio
        val label = reading.formatLabel()
        _uiState.update { current ->
            val nextEq = if (current.eq.dualMode && abs(current.eq.eqBlend - ratio) > 0.002f) {
                current.eq.copy(blendSource = BlendSource.VOLUME, eqBlend = ratio)
            } else {
                current.eq
            }
            if (nextEq != current.eq) {
                GlobalEqService.pushLiveState(nextEq, immediate = false, updateNotif = false)
                schedulePersist()
            }
            if (current.deviceVolumeStep == reading.step &&
                current.deviceVolumeMax == reading.maxStep &&
                current.deviceVolumeDbLabel == label &&
                nextEq == current.eq
            ) {
                current
            } else {
                current.copy(
                    eq = nextEq,
                    deviceVolumeStep = reading.step,
                    deviceVolumeMax = reading.maxStep,
                    deviceVolumeDb = reading.currentDb,
                    deviceVolumeDbLabel = label,
                )
            }
        }
    }

    fun toggleDualMode(enableDual: Boolean) {
        _uiState.update { current ->
            val eq = current.eq
            if (eq.dualMode == enableDual) return@update current
            val nextBlend = if (enableDual) {
                VolumeDbUtils.read(audioManager, current.connectedDevice.kind).normalizedRatio
            } else {
                eq.eqBlend
            }
            val updated = eq.copy(
                dualMode = enableDual,
                activeSlot = if (enableDual) eq.activeSlot else EqSlot.EQ1,
                blendSource = BlendSource.VOLUME,
                eqBlend = nextBlend,
                hasInitializedDual = true,
            )
            persistImmediately(updated, unsaved = true)
            GlobalEqService.pushLiveState(updated, immediate = true, updateNotif = true)
            current.copy(eq = updated, hasUnsavedEdits = true)
        }
    }

    fun togglePower() {
        val nextEnabled = !_uiState.value.eq.eqEnabled
        val updated = _uiState.value.eq.copy(eqEnabled = nextEnabled)
        _uiState.update { it.copy(eq = updated) }
        persistImmediately(updated, unsaved = _uiState.value.hasUnsavedEdits)

        GlobalEqService.pushLiveState(updated, immediate = true, updateNotif = true)
        if (nextEnabled && !GlobalEqService.status.value.running) {
            GlobalEqService.start(context, initialState = updated)
        }
        EqTileService.requestTileUpdate(context)
    }

    fun selectSlot(slot: EqSlot) {
        _uiState.update { current ->
            if (current.eq.activeSlot == slot) return@update current
            val updated = current.eq.copy(activeSlot = slot)
            persistImmediately(updated, unsaved = current.hasUnsavedEdits)
            GlobalEqService.notifyUiChanged()
            current.copy(eq = updated)
        }
    }

    fun setEqBlend(blend: Float) {
        val clamped = blend.coerceIn(0f, 1f)
        val deviceKind = _uiState.value.connectedDevice.kind
        val targetStep = VolumeDbUtils.stepForRatio(audioManager, clamped, deviceKind)
        if (targetStep != _uiState.value.deviceVolumeStep) {
            runCatching { audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, targetStep, 0) }
        }
        val reading = VolumeDbUtils.read(audioManager, deviceKind)
        val exactRatio = if (abs(reading.normalizedRatio - clamped) < 0.01f) clamped else reading.normalizedRatio
        _uiState.update { current ->
            val updated = current.eq.copy(blendSource = BlendSource.VOLUME, eqBlend = exactRatio)
            GlobalEqService.pushLiveState(updated, immediate = false, updateNotif = false)
            schedulePersist()
            current.copy(
                eq = updated,
                deviceVolumeStep = reading.step,
                deviceVolumeMax = reading.maxStep,
                deviceVolumeDb = reading.currentDb,
                deviceVolumeDbLabel = reading.formatLabel(),
            )
        }
    }

    fun setBandGain(bandIndex: Int, gainDb: Float) {
        if (bandIndex !in 0 until BAND_COUNT) return
        val clamped = gainDb.coerceIn(GAIN_MIN, GAIN_MAX)
        _uiState.update { current ->
            val eq = current.eq
            val prev = if (eq.dualMode && eq.activeSlot == EqSlot.EQ2) eq.eq2Gains else eq.eq1Gains
            if (abs(prev[bandIndex] - clamped) < 0.02f) return@update current

            val updated = if (eq.dualMode && eq.activeSlot == EqSlot.EQ2) {
                val list = eq.eq2Gains.toMutableList()
                list[bandIndex] = clamped
                eq.copy(eq2Gains = list)
            } else {
                val list = eq.eq1Gains.toMutableList()
                list[bandIndex] = clamped
                eq.copy(eq1Gains = list)
            }
            GlobalEqService.pushLiveState(updated, immediate = false, updateNotif = false)
            schedulePersist()
            current.copy(eq = updated, hasUnsavedEdits = true)
        }
    }

    fun commitGesturePersist() {
        val snapshot = _uiState.value
        GlobalEqService.pushLiveState(snapshot.eq, immediate = true, updateNotif = false)
        persistDirty.set(false)
        prefs.save(snapshot.eq, synchronous = false)
        prefs.saveHasUnsavedEdits(snapshot.hasUnsavedEdits, synchronous = false)
        GlobalEqService.notifyUiChanged()
    }

    fun resetBand(bandIndex: Int) {
        if (bandIndex !in 0 until BAND_COUNT) return
        setBandGain(bandIndex, 0f)
        commitGesturePersist()
    }

    fun toggleBandMute(bandIndex: Int) {
        if (bandIndex !in 0 until BAND_COUNT) return
        _uiState.update { current ->
            val mutes = current.eq.bandMuted.toMutableList()
            mutes[bandIndex] = !mutes[bandIndex]
            val updated = current.eq.copy(bandMuted = mutes)
            persistImmediately(updated, unsaved = true)
            GlobalEqService.pushLiveState(updated, immediate = true, updateNotif = false)
            current.copy(eq = updated, hasUnsavedEdits = true)
        }
    }

    fun setInputGain(gainDb: Float) {
        val clamped = gainDb.coerceIn(GAIN_MIN, GAIN_MAX)
        _uiState.update { current ->
            val eq = current.eq
            val prev = if (eq.dualMode && eq.activeSlot == EqSlot.EQ2) eq.eq2InputGainDb else eq.eq1InputGainDb
            if (abs(prev - clamped) < 0.02f) return@update current
            val updated = if (eq.dualMode && eq.activeSlot == EqSlot.EQ2) {
                eq.copy(eq2InputGainDb = clamped)
            } else {
                eq.copy(eq1InputGainDb = clamped)
            }
            GlobalEqService.pushLiveState(updated, immediate = false, updateNotif = false)
            schedulePersist()
            current.copy(eq = updated, hasUnsavedEdits = true)
        }
    }

    fun resetInputGain() {
        setInputGain(0f)
        commitGesturePersist()
    }

    fun resetActiveSlot() {
        _uiState.update { current ->
            val eq = current.eq
            val flat = List(BAND_COUNT) { 0f }
            val updated = if (eq.dualMode && eq.activeSlot == EqSlot.EQ2) {
                eq.copy(eq2Gains = flat, eq2InputGainDb = 0f)
            } else {
                eq.copy(eq1Gains = flat, eq1InputGainDb = 0f, bandMuted = List(BAND_COUNT) { false })
            }
            persistImmediately(updated, unsaved = true)
            prefs.saveActivePresetId(null, synchronous = false)
            GlobalEqService.pushLiveState(updated, immediate = true, updateNotif = true)
            current.copy(eq = updated, activePresetId = null, hasUnsavedEdits = true)
        }
    }

    fun savePreset(rawName: String) {
        val trimmed = rawName.trim()
        if (trimmed.isEmpty()) return
        _uiState.update { current ->
            val eq = current.eq
            val mode = if (eq.dualMode) PresetMode.DUAL else PresetMode.SINGLE
            val newPreset = EqPreset(
                id = UUID.randomUUID().toString(),
                name = trimmed,
                mode = mode,
                eq1Gains = eq.eq1Gains.toList(),
                eq2Gains = if (mode == PresetMode.DUAL) eq.eq2Gains.toList() else List(BAND_COUNT) { 0f },
                eq1InputGainDb = eq.eq1InputGainDb,
                eq2InputGainDb = if (mode == PresetMode.DUAL) eq.eq2InputGainDb else 0f,
                bandMuted = eq.bandMuted.toList(),
                blendSource = BlendSource.VOLUME,
                eqBlend = eq.eqBlend,
                updatedAtMs = System.currentTimeMillis(),
            )
            val nextPresets = current.presets + newPreset
            prefs.savePresets(nextPresets)
            prefs.saveActivePresetId(newPreset.id, synchronous = false)
            prefs.saveHasUnsavedEdits(false, synchronous = false)
            GlobalEqService.notifyUiChanged()
            current.copy(presets = nextPresets, activePresetId = newPreset.id, hasUnsavedEdits = false)
        }
    }

    fun applyPreset(presetId: String) {
        val current = _uiState.value
        val preset = current.presets.firstOrNull { it.id == presetId } ?: return
        val liveRatio = VolumeDbUtils.read(audioManager, current.connectedDevice.kind).normalizedRatio
        val updatedEq = preset.applyTo(current.eq, liveRatio)
        persistImmediately(updatedEq, unsaved = false)
        prefs.saveActivePresetId(preset.id, synchronous = false)
        GlobalEqService.pushLiveState(updatedEq, immediate = true, updateNotif = true)
        _uiState.update { it.copy(eq = updatedEq, activePresetId = preset.id, hasUnsavedEdits = false) }
    }

    fun updatePresetWithCurrent(presetId: String) {
        _uiState.update { current ->
            val existing = current.presets.firstOrNull { it.id == presetId } ?: return@update current
            val eq = current.eq
            val isDual = existing.mode == PresetMode.DUAL
            val updatedPreset = existing.copy(
                eq1Gains = eq.eq1Gains.toList(),
                eq2Gains = if (isDual) eq.eq2Gains.toList() else existing.eq2Gains,
                eq1InputGainDb = eq.eq1InputGainDb,
                eq2InputGainDb = if (isDual) eq.eq2InputGainDb else existing.eq2InputGainDb,
                bandMuted = eq.bandMuted.toList(),
                blendSource = BlendSource.VOLUME,
                eqBlend = if (isDual) eq.eqBlend else existing.eqBlend,
                updatedAtMs = System.currentTimeMillis(),
            )
            val nextPresets = current.presets.map { if (it.id == presetId) updatedPreset else it }
            prefs.savePresets(nextPresets)
            prefs.saveActivePresetId(presetId, synchronous = false)
            prefs.saveHasUnsavedEdits(false, synchronous = false)
            GlobalEqService.notifyUiChanged()
            current.copy(presets = nextPresets, activePresetId = presetId, hasUnsavedEdits = false)
        }
    }

    fun renamePreset(presetId: String, rawNewName: String) {
        val trimmed = rawNewName.trim()
        if (trimmed.isEmpty()) return
        _uiState.update { current ->
            val nextPresets = current.presets.map {
                if (it.id == presetId) it.copy(name = trimmed, updatedAtMs = System.currentTimeMillis()) else it
            }
            prefs.savePresets(nextPresets)
            GlobalEqService.notifyUiChanged()
            current.copy(presets = nextPresets)
        }
    }

    fun deletePreset(presetId: String) {
        _uiState.update { current ->
            val nextPresets = current.presets.filterNot { it.id == presetId }
            val nextLinks = current.deviceLinks.filterNot { it.presetId == presetId }
            val nextActive = if (current.activePresetId == presetId) null else current.activePresetId
            prefs.savePresets(nextPresets)
            prefs.saveDeviceLinks(nextLinks)
            prefs.saveActivePresetId(nextActive, synchronous = false)
            GlobalEqService.notifyUiChanged()
            current.copy(
                presets = nextPresets,
                deviceLinks = nextLinks,
                activePresetId = nextActive,
            )
        }
    }

    fun linkPresetToCurrentDevice(presetId: String) {
        val current = _uiState.value
        val preset = current.presets.firstOrNull { it.id == presetId } ?: return
        val device = current.connectedDevice
        val newLink = DevicePresetLink(
            deviceKey = device.key,
            deviceName = device.displayLabel(),
            deviceKind = device.kind,
            presetId = preset.id,
        )
        val nextLinks = current.deviceLinks.filterNot { it.deviceKey == device.key } + newLink
        prefs.saveDeviceLinks(nextLinks)

        val liveRatio = VolumeDbUtils.read(audioManager, device.kind).normalizedRatio
        val updatedEq = preset.applyTo(current.eq, liveRatio)
        persistImmediately(updatedEq, unsaved = false)
        prefs.saveActivePresetId(preset.id, synchronous = false)
        GlobalEqService.pushLiveState(updatedEq, immediate = true, updateNotif = true)

        _uiState.update {
            it.copy(
                eq = updatedEq,
                deviceLinks = nextLinks,
                activePresetId = preset.id,
                hasUnsavedEdits = false,
            )
        }
    }

    fun unlinkDevice(deviceKey: String) {
        _uiState.update { current ->
            val nextLinks = current.deviceLinks.filterNot { it.deviceKey == deviceKey }
            prefs.saveDeviceLinks(nextLinks)
            GlobalEqService.notifyUiChanged()
            current.copy(deviceLinks = nextLinks)
        }
    }

    private fun onAudioDeviceSwitched(device: ConnectedAudioDevice) {
        val current = _uiState.value
        val previousKey = prefs.loadLastDeviceKey() ?: current.connectedDevice.key
        if (device.key == previousKey) {
            if (device.key != current.connectedDevice.key || device.name != current.connectedDevice.name) {
                _uiState.update { it.copy(connectedDevice = device) }
            }
            return
        }
        prefs.saveLastDeviceKey(device.key)

        // Never overwrite unsaved manual edits when a device reconnects or changes route.
        val matchedLink = current.deviceLinks.firstOrNull { it.deviceKey == device.key }
        val matchedPreset = matchedLink?.let { link ->
            current.presets.firstOrNull { it.id == link.presetId }
        }
        if (matchedPreset != null && !current.hasUnsavedEdits) {
            val liveRatio = VolumeDbUtils.read(audioManager, device.kind).normalizedRatio
            val updatedEq = matchedPreset.applyTo(current.eq, liveRatio)
            persistImmediately(updatedEq, unsaved = false)
            prefs.saveActivePresetId(matchedPreset.id, synchronous = false)
            GlobalEqService.pushLiveState(updatedEq, immediate = true, updateNotif = true)
            _uiState.update {
                it.copy(
                    connectedDevice = device,
                    eq = updatedEq,
                    activePresetId = matchedPreset.id,
                    hasUnsavedEdits = false,
                )
            }
        } else {
            _uiState.update { it.copy(connectedDevice = device) }
        }
    }

    fun flushPendingPersist() {
        persistJob?.cancel()
        persistDirty.set(false)
        val snapshot = _uiState.value
        prefs.save(snapshot.eq, synchronous = true)
        prefs.saveHasUnsavedEdits(snapshot.hasUnsavedEdits, synchronous = true)
    }

    private fun schedulePersist() {
        persistDirty.set(true)
        if (persistJob?.isActive == true) return
        persistJob = viewModelScope.launch(Dispatchers.IO) {
            while (persistDirty.getAndSet(false)) {
                delay(PERSIST_DEBOUNCE_MS)
                val snapshot = _uiState.value
                prefs.save(snapshot.eq, synchronous = true)
                prefs.saveHasUnsavedEdits(snapshot.hasUnsavedEdits, synchronous = true)
            }
        }
    }

    private fun persistImmediately(eq: EqState, unsaved: Boolean) {
        persistDirty.set(false)
        persistJob?.cancel()
        prefs.save(eq, synchronous = false)
        prefs.saveHasUnsavedEdits(unsaved, synchronous = false)
    }

    private fun observeServiceFlows() {
        viewModelScope.launch {
            GlobalEqService.status.collect { status ->
                val wasRunning = sawServiceRunning
                if (status.running) sawServiceRunning = true

                _uiState.update { current ->
                    val syncedEnabled = when {
                        status.running && status.enabled != current.eq.eqEnabled -> {
                            prefs.saveEnabledOnly(status.enabled, synchronous = false)
                            status.enabled
                        }
                        wasRunning && !status.running && current.eq.eqEnabled -> {
                            prefs.saveEnabledOnly(false, synchronous = false)
                            false
                        }
                        else -> current.eq.eqEnabled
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
                val db = GlobalEqService.deviceVolumeDb.value
                val label = GlobalEqService.deviceVolumeDbLabel.value
                _uiState.update { current ->
                    val reading = VolumeDbUtils.read(audioManager, current.connectedDevice.kind)
                    val ratio = reading.normalizedRatio
                    val nextEq = if (current.eq.dualMode && abs(current.eq.eqBlend - ratio) > 0.002f) {
                        current.eq.copy(blendSource = BlendSource.VOLUME, eqBlend = ratio)
                    } else {
                        current.eq
                    }
                    current.copy(
                        eq = nextEq,
                        deviceVolumeStep = step,
                        deviceVolumeMax = maxVol,
                        deviceVolumeDb = db,
                        deviceVolumeDbLabel = if (label.isNotBlank()) label else reading.formatLabel(),
                    )
                }
            }
        }
        viewModelScope.launch {
            GlobalEqService.autoAppliedPresetEvent.collect { event ->
                event ?: return@collect
                if (event.timestampMs <= lastAutoEventTs) return@collect
                lastAutoEventTs = event.timestampMs
                _uiState.update { current ->
                    current.copy(
                        eq = event.eqState,
                        activePresetId = event.presetId,
                        hasUnsavedEdits = prefs.loadHasUnsavedEdits(),
                    )
                }
            }
        }
        viewModelScope.launch {
            GlobalEqService.connectedDevice.collect { device ->
                _uiState.update { current ->
                    if (device.key == current.connectedDevice.key && device.name == current.connectedDevice.name) {
                        current
                    } else {
                        current.copy(connectedDevice = device)
                    }
                }
            }
        }
    }

    override fun onCleared() {
        audioOutputMonitor.stop()
        flushPendingPersist()
        super.onCleared()
    }

    companion object {
        private const val PERSIST_DEBOUNCE_MS = 160L
    }
}
