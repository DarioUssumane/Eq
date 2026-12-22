package com.example.data

import android.content.Context
import com.example.model.AudioDeviceKind
import com.example.model.BAND_COUNT
import com.example.model.BlendSource
import com.example.model.DevicePresetLink
import com.example.model.EqPreset
import com.example.model.EqSlot
import com.example.model.EqState
import com.example.model.GAIN_MAX
import com.example.model.GAIN_MIN
import com.example.model.PresetMode
import org.json.JSONArray
import org.json.JSONObject

/**
 * SharedPreferences persistence shared synchronously between the UI ViewModel and GlobalEqService.
 */
class EqPreferences(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun load(): EqState {
        val dualMode = prefs.getBoolean(KEY_DUAL_MODE, false)
        val activeSlotName = prefs.getString(KEY_ACTIVE_SLOT, EqSlot.EQ1.name)
        val activeSlot = runCatching { EqSlot.valueOf(activeSlotName ?: EqSlot.EQ1.name) }
            .getOrDefault(EqSlot.EQ1)
        val eq1 = decodeFloats(prefs.getString(KEY_EQ1_GAINS, null))
        val eq2 = decodeFloats(prefs.getString(KEY_EQ2_GAINS, null))
        val eq1InputGainDb = prefs.getFloat(KEY_EQ1_INPUT_GAIN, 0f).coerceIn(GAIN_MIN, GAIN_MAX)
        val eq2InputGainDb = prefs.getFloat(KEY_EQ2_INPUT_GAIN, 0f).coerceIn(GAIN_MIN, GAIN_MAX)
        val bandMuted = decodeBooleans(prefs.getString(KEY_BAND_MUTED, null))
        val eqBlend = prefs.getFloat(KEY_EQ_BLEND, 0.5f).coerceIn(0f, 1f)
        val eqEnabled = prefs.getBoolean(KEY_EQ_ENABLED, true)
        val hasInitializedDual = prefs.getBoolean(KEY_HAS_INIT_DUAL, false)

        return EqState(
            dualMode = dualMode,
            activeSlot = activeSlot,
            eq1Gains = eq1,
            eq2Gains = eq2,
            eq1InputGainDb = eq1InputGainDb,
            eq2InputGainDb = eq2InputGainDb,
            bandMuted = bandMuted,
            blendSource = BlendSource.VOLUME,
            eqBlend = eqBlend,
            eqEnabled = eqEnabled,
            hasInitializedDual = hasInitializedDual,
        )
    }

    fun save(state: EqState, synchronous: Boolean = false) {
        val editor = prefs.edit()
            .putBoolean(KEY_DUAL_MODE, state.dualMode)
            .putString(KEY_ACTIVE_SLOT, state.activeSlot.name)
            .putString(KEY_EQ1_GAINS, encodeFloats(state.eq1Gains))
            .putString(KEY_EQ2_GAINS, encodeFloats(state.eq2Gains))
            .putFloat(KEY_EQ1_INPUT_GAIN, state.eq1InputGainDb.coerceIn(GAIN_MIN, GAIN_MAX))
            .putFloat(KEY_EQ2_INPUT_GAIN, state.eq2InputGainDb.coerceIn(GAIN_MIN, GAIN_MAX))
            .putString(KEY_BAND_MUTED, encodeBooleans(state.bandMuted))
            .putString(KEY_BLEND_SOURCE, state.blendSource.name)
            .putFloat(KEY_EQ_BLEND, state.eqBlend.coerceIn(0f, 1f))
            .putBoolean(KEY_EQ_ENABLED, state.eqEnabled)
            .putBoolean(KEY_HAS_INIT_DUAL, state.hasInitializedDual)
        if (synchronous) editor.commit() else editor.apply()
    }

    fun saveEnabledOnly(enabled: Boolean, synchronous: Boolean = true) {
        val editor = prefs.edit().putBoolean(KEY_EQ_ENABLED, enabled)
        if (synchronous) editor.commit() else editor.apply()
    }

    fun loadLastDeviceKey(): String? = prefs.getString(KEY_LAST_DEVICE_KEY, null)?.takeIf { it.isNotBlank() }

    fun saveLastDeviceKey(key: String?) {
        val editor = prefs.edit()
        if (key.isNullOrBlank()) editor.remove(KEY_LAST_DEVICE_KEY) else editor.putString(KEY_LAST_DEVICE_KEY, key)
        editor.commit()
    }

    fun loadActivePresetId(): String? = prefs.getString(KEY_ACTIVE_PRESET_ID, null)?.takeIf { it.isNotBlank() }

    fun saveActivePresetId(id: String?, synchronous: Boolean = true) {
        val editor = prefs.edit()
        if (id.isNullOrBlank()) editor.remove(KEY_ACTIVE_PRESET_ID) else editor.putString(KEY_ACTIVE_PRESET_ID, id)
        if (synchronous) editor.commit() else editor.apply()
    }

    fun loadHasUnsavedEdits(): Boolean = prefs.getBoolean(KEY_HAS_UNSAVED_EDITS, false)

    fun saveHasUnsavedEdits(dirty: Boolean, synchronous: Boolean = false) {
        val editor = prefs.edit().putBoolean(KEY_HAS_UNSAVED_EDITS, dirty)
        if (synchronous) editor.commit() else editor.apply()
    }

    fun loadPresets(): List<EqPreset> {
        val raw = prefs.getString(KEY_PRESETS_JSON, null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val id = obj.optString("id").takeIf { it.isNotBlank() } ?: continue
                    val name = obj.optString("name").takeIf { it.isNotBlank() } ?: continue
                    val mode = runCatching { PresetMode.valueOf(obj.optString("mode")) }
                        .getOrDefault(PresetMode.SINGLE)
                    add(
                        EqPreset(
                            id = id,
                            name = name,
                            mode = mode,
                            eq1Gains = decodeJsonFloats(obj.optJSONArray("eq1Gains")),
                            eq2Gains = decodeJsonFloats(obj.optJSONArray("eq2Gains")),
                            eq1InputGainDb = obj.optDouble("eq1InputGainDb", 0.0).toFloat().coerceIn(GAIN_MIN, GAIN_MAX),
                            eq2InputGainDb = obj.optDouble("eq2InputGainDb", 0.0).toFloat().coerceIn(GAIN_MIN, GAIN_MAX),
                            bandMuted = decodeJsonBooleans(obj.optJSONArray("bandMuted")),
                            blendSource = BlendSource.VOLUME,
                            eqBlend = obj.optDouble("eqBlend", 0.5).toFloat().coerceIn(0f, 1f),
                            updatedAtMs = obj.optLong("updatedAtMs", 0L),
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    fun savePresets(presets: List<EqPreset>) {
        val arr = JSONArray()
        presets.forEach { preset ->
            val obj = JSONObject().apply {
                put("id", preset.id)
                put("name", preset.name)
                put("mode", preset.mode.name)
                put("eq1Gains", encodeJsonFloats(preset.eq1Gains))
                put("eq2Gains", encodeJsonFloats(preset.eq2Gains))
                put("eq1InputGainDb", preset.eq1InputGainDb.coerceIn(GAIN_MIN, GAIN_MAX).toDouble())
                put("eq2InputGainDb", preset.eq2InputGainDb.coerceIn(GAIN_MIN, GAIN_MAX).toDouble())
                put("bandMuted", encodeJsonBooleans(preset.bandMuted))
                put("blendSource", preset.blendSource.name)
                put("eqBlend", preset.eqBlend.coerceIn(0f, 1f).toDouble())
                put("updatedAtMs", preset.updatedAtMs)
            }
            arr.put(obj)
        }
        prefs.edit().putString(KEY_PRESETS_JSON, arr.toString()).apply()
    }

    fun loadDeviceLinks(): List<DevicePresetLink> {
        val raw = prefs.getString(KEY_DEVICE_LINKS_JSON, null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val deviceKey = obj.optString("deviceKey").takeIf { it.isNotBlank() } ?: continue
                    val presetId = obj.optString("presetId").takeIf { it.isNotBlank() } ?: continue
                    val deviceName = obj.optString("deviceName").ifBlank { "Audio Device" }
                    val kind = runCatching { AudioDeviceKind.valueOf(obj.optString("deviceKind")) }
                        .getOrDefault(AudioDeviceKind.SPEAKER)
                    add(
                        DevicePresetLink(
                            deviceKey = deviceKey,
                            deviceName = deviceName,
                            deviceKind = kind,
                            presetId = presetId,
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    fun saveDeviceLinks(links: List<DevicePresetLink>) {
        val arr = JSONArray()
        links.forEach { link ->
            val obj = JSONObject().apply {
                put("deviceKey", link.deviceKey)
                put("deviceName", link.deviceName)
                put("deviceKind", link.deviceKind.name)
                put("presetId", link.presetId)
            }
            arr.put(obj)
        }
        prefs.edit().putString(KEY_DEVICE_LINKS_JSON, arr.toString()).apply()
    }

    private fun encodeFloats(list: List<Float>): String =
        (0 until BAND_COUNT).joinToString(",") { i ->
            "%.2f".format(list.getOrElse(i) { 0f }.coerceIn(GAIN_MIN, GAIN_MAX))
        }

    private fun decodeFloats(raw: String?): List<Float> {
        if (raw.isNullOrBlank()) return List(BAND_COUNT) { 0f }
        val parts = raw.split(",")
        return List(BAND_COUNT) { i ->
            parts.getOrNull(i)?.toFloatOrNull()?.coerceIn(GAIN_MIN, GAIN_MAX) ?: 0f
        }
    }

    private fun encodeBooleans(list: List<Boolean>): String =
        (0 until BAND_COUNT).joinToString(",") { i -> if (list.getOrElse(i) { false }) "1" else "0" }

    private fun decodeBooleans(raw: String?): List<Boolean> {
        if (raw.isNullOrBlank()) return List(BAND_COUNT) { false }
        val parts = raw.split(",")
        return List(BAND_COUNT) { i -> parts.getOrNull(i) == "1" }
    }

    private fun encodeJsonFloats(list: List<Float>): JSONArray = JSONArray().apply {
        for (i in 0 until BAND_COUNT) {
            put(list.getOrElse(i) { 0f }.coerceIn(GAIN_MIN, GAIN_MAX).toDouble())
        }
    }

    private fun decodeJsonFloats(arr: JSONArray?): List<Float> = List(BAND_COUNT) { i ->
        arr?.optDouble(i, 0.0)?.toFloat()?.coerceIn(GAIN_MIN, GAIN_MAX) ?: 0f
    }

    private fun encodeJsonBooleans(list: List<Boolean>): JSONArray = JSONArray().apply {
        for (i in 0 until BAND_COUNT) {
            put(list.getOrElse(i) { false })
        }
    }

    private fun decodeJsonBooleans(arr: JSONArray?): List<Boolean> = List(BAND_COUNT) { i ->
        arr?.optBoolean(i, false) ?: false
    }

    companion object {
        private const val PREFS_NAME = "equalizer_eq_state_v1"
        private const val KEY_DUAL_MODE = "dual_mode"
        private const val KEY_ACTIVE_SLOT = "active_slot"
        private const val KEY_EQ1_GAINS = "eq1_gains"
        private const val KEY_EQ2_GAINS = "eq2_gains"
        private const val KEY_EQ1_INPUT_GAIN = "eq1_input_gain_db"
        private const val KEY_EQ2_INPUT_GAIN = "eq2_input_gain_db"
        private const val KEY_BAND_MUTED = "band_muted"
        private const val KEY_BLEND_SOURCE = "blend_source"
        private const val KEY_EQ_BLEND = "eq_blend"
        private const val KEY_EQ_ENABLED = "eq_enabled"
        private const val KEY_HAS_INIT_DUAL = "has_initialized_dual"
        private const val KEY_PRESETS_JSON = "presets_json_v1"
        private const val KEY_DEVICE_LINKS_JSON = "device_links_json_v1"
        private const val KEY_ACTIVE_PRESET_ID = "active_preset_id"
        private const val KEY_HAS_UNSAVED_EDITS = "has_unsaved_edits"
        private const val KEY_LAST_DEVICE_KEY = "last_device_key"
    }
}
