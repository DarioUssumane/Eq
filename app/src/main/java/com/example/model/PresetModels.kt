package com.example.model

import androidx.compose.runtime.Immutable

enum class PresetMode {
    SINGLE,
    DUAL,
}

@Immutable
data class EqPreset(
    val id: String,
    val name: String,
    val mode: PresetMode,
    val eq1Gains: List<Float>,
    val eq2Gains: List<Float> = List(BAND_COUNT) { 0f },
    val eq1InputGainDb: Float = 0f,
    val eq2InputGainDb: Float = 0f,
    val bandMuted: List<Boolean> = List(BAND_COUNT) { false },
    val blendSource: BlendSource = BlendSource.VOLUME,
    val eqBlend: Float = 0.5f,
    val updatedAtMs: Long = System.currentTimeMillis(),
) {
    /**
     * Converts this preset into an updated [EqState], preserving power state and
     * driving dual blend directly from live hardware volume decibels.
     */
    fun applyTo(current: EqState, liveVolumeRatio: Float): EqState {
        val isDual = mode == PresetMode.DUAL
        return current.copy(
            dualMode = isDual,
            activeSlot = if (isDual) current.activeSlot else EqSlot.EQ1,
            eq1Gains = List(BAND_COUNT) { i -> eq1Gains.getOrElse(i) { 0f }.coerceIn(GAIN_MIN, GAIN_MAX) },
            eq2Gains = if (isDual) {
                List(BAND_COUNT) { i -> eq2Gains.getOrElse(i) { 0f }.coerceIn(GAIN_MIN, GAIN_MAX) }
            } else {
                current.eq2Gains
            },
            eq1InputGainDb = eq1InputGainDb.coerceIn(GAIN_MIN, GAIN_MAX),
            eq2InputGainDb = if (isDual) eq2InputGainDb.coerceIn(GAIN_MIN, GAIN_MAX) else current.eq2InputGainDb,
            bandMuted = List(BAND_COUNT) { i -> bandMuted.getOrElse(i) { false } },
            blendSource = BlendSource.VOLUME,
            eqBlend = if (isDual) liveVolumeRatio.coerceIn(0f, 1f) else current.eqBlend,
            hasInitializedDual = current.hasInitializedDual || isDual,
        )
    }
}

enum class AudioDeviceKind {
    BLUETOOTH,
    WIRED,
    USB,
    ANDROID_AUTO,
    SPEAKER,
}

@Immutable
data class ConnectedAudioDevice(
    val key: String,
    val kind: AudioDeviceKind,
    val name: String,
) {
    fun categoryLabel(): String = when (kind) {
        AudioDeviceKind.BLUETOOTH -> "Bluetooth"
        AudioDeviceKind.WIRED -> "Wired"
        AudioDeviceKind.USB -> "USB Audio"
        AudioDeviceKind.ANDROID_AUTO -> "Android Auto"
        AudioDeviceKind.SPEAKER -> "Phone Speaker"
    }

    /**
     * Concise display label (e.g. "Bluetooth · WH-1000XM5", "Wired · Headphones", "Phone Speaker").
     */
    fun displayLabel(): String {
        val category = categoryLabel()
        val trimmedName = name.trim()
        return when {
            kind == AudioDeviceKind.SPEAKER -> category
            trimmedName.isBlank() || trimmedName.equals(category, ignoreCase = true) -> category
            else -> "$category · $trimmedName"
        }
    }

    companion object {
        val PhoneSpeaker = ConnectedAudioDevice(
            key = "speaker:builtin",
            kind = AudioDeviceKind.SPEAKER,
            name = "Phone Speaker",
        )
    }
}

@Immutable
data class DevicePresetLink(
    val deviceKey: String,
    val deviceName: String,
    val deviceKind: AudioDeviceKind,
    val presetId: String,
)
