package com.example.data

import android.content.Context
import com.example.model.BAND_COUNT
import com.example.model.BlendSource
import com.example.model.EqState
import com.example.model.GAIN_MAX
import com.example.model.GAIN_MIN

/**
 * SharedPreferences persistence shared synchronously between the UI ViewModel and GlobalEqService.
 */
class EqPreferences(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun load(): EqState {
        val dualMode = prefs.getBoolean(KEY_DUAL_MODE, false)
        val eq1 = decodeFloats(prefs.getString(KEY_EQ1_GAINS, null))
        val eq2 = decodeFloats(prefs.getString(KEY_EQ2_GAINS, null))
        val blendSourceName = prefs.getString(KEY_BLEND_SOURCE, BlendSource.TEST.name)
        val blendSource = runCatching { BlendSource.valueOf(blendSourceName ?: BlendSource.TEST.name) }
            .getOrDefault(BlendSource.TEST)
        val eqBlend = prefs.getFloat(KEY_EQ_BLEND, 0.5f).coerceIn(0f, 1f)
        val eqEnabled = prefs.getBoolean(KEY_EQ_ENABLED, true)
        val hasInitializedDual = prefs.getBoolean(KEY_HAS_INIT_DUAL, false)

        return EqState(
            dualMode = dualMode,
            eq1Gains = eq1,
            eq2Gains = eq2,
            blendSource = blendSource,
            eqBlend = eqBlend,
            eqEnabled = eqEnabled,
            hasInitializedDual = hasInitializedDual,
        )
    }

    fun save(state: EqState) {
        prefs.edit()
            .putBoolean(KEY_DUAL_MODE, state.dualMode)
            .putString(KEY_EQ1_GAINS, encodeFloats(state.eq1Gains))
            .putString(KEY_EQ2_GAINS, encodeFloats(state.eq2Gains))
            .putString(KEY_BLEND_SOURCE, state.blendSource.name)
            .putFloat(KEY_EQ_BLEND, state.eqBlend.coerceIn(0f, 1f))
            .putBoolean(KEY_EQ_ENABLED, state.eqEnabled)
            .putBoolean(KEY_HAS_INIT_DUAL, state.hasInitializedDual)
            .apply()
    }

    fun saveEnabledOnly(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_EQ_ENABLED, enabled).apply()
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

    companion object {
        private const val PREFS_NAME = "bandcraft_eq_state_v1"
        private const val KEY_DUAL_MODE = "dual_mode"
        private const val KEY_EQ1_GAINS = "eq1_gains"
        private const val KEY_EQ2_GAINS = "eq2_gains"
        private const val KEY_BLEND_SOURCE = "blend_source"
        private const val KEY_EQ_BLEND = "eq_blend"
        private const val KEY_EQ_ENABLED = "eq_enabled"
        private const val KEY_HAS_INIT_DUAL = "has_initialized_dual"
    }
}
