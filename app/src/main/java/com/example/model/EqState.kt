package com.example.model

import androidx.compose.runtime.Immutable
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sqrt

const val BAND_COUNT = 10
const val GAIN_MIN = -50f
const val GAIN_MAX = 50f
const val DISPLAY_DB_RANGE = 58f
const val SNAP_ZERO_THRESHOLD = 0.6f

val DEFAULT_BAND_FREQUENCIES = floatArrayOf(
    32f, 64f, 125f, 250f, 500f, 1000f, 2000f, 4000f, 8000f, 16000f
)

val DEFAULT_BAND_LABELS = listOf(
    "32", "64", "125", "250", "500", "1k", "2k", "4k", "8k", "16k"
)

val DEFAULT_BAND_QS = floatArrayOf(
    0.707f, 1.414f, 1.414f, 1.414f, 1.414f, 1.414f, 1.414f, 1.414f, 1.414f, 0.707f
)

enum class BandType {
    LOW_SHELF,
    PEAKING,
    HIGH_SHELF;

    companion object {
        fun forIndex(index: Int): BandType = when (index) {
            0 -> LOW_SHELF
            BAND_COUNT - 1 -> HIGH_SHELF
            else -> PEAKING
        }
    }
}

enum class BlendSource {
    TEST,
    VOLUME,
}

enum class EqSlot {
    EQ1,
    EQ2,
}

@Immutable
data class EqState(
    val dualMode: Boolean = false,
    val activeSlot: EqSlot = EqSlot.EQ1,
    val eq1Gains: List<Float> = List(BAND_COUNT) { 0f },
    val eq2Gains: List<Float> = List(BAND_COUNT) { 0f },
    val eq1InputGainDb: Float = 0f,
    val eq2InputGainDb: Float = 0f,
    val bandMuted: List<Boolean> = List(BAND_COUNT) { false },
    val blendSource: BlendSource = BlendSource.VOLUME,
    val eqBlend: Float = 0.5f,
    val eqEnabled: Boolean = true,
    val hasInitializedDual: Boolean = false,
) {
    fun effectiveGains(blendOverride: Float? = null): List<Float> {
        val blend = (blendOverride ?: eqBlend).coerceIn(0f, 1f)
        return List(BAND_COUNT) { i ->
            if (bandMuted.getOrElse(i) { false }) {
                0f
            } else if (dualMode) {
                val g1 = eq1Gains.getOrElse(i) { 0f }
                val g2 = eq2Gains.getOrElse(i) { 0f }
                (g1 + (g2 - g1) * blend).coerceIn(GAIN_MIN, GAIN_MAX)
            } else {
                eq1Gains.getOrElse(i) { 0f }.coerceIn(GAIN_MIN, GAIN_MAX)
            }
        }
    }

    fun effectiveInputGainDb(blendOverride: Float? = null): Float {
        val blend = (blendOverride ?: eqBlend).coerceIn(0f, 1f)
        return if (dualMode) {
            (eq1InputGainDb + (eq2InputGainDb - eq1InputGainDb) * blend).coerceIn(GAIN_MIN, GAIN_MAX)
        } else {
            eq1InputGainDb.coerceIn(GAIN_MIN, GAIN_MAX)
        }
    }

    fun editableGains(): List<Float> = if (dualMode && activeSlot == EqSlot.EQ2) eq2Gains else eq1Gains

    fun editableInputGainDb(): Float = if (dualMode && activeSlot == EqSlot.EQ2) eq2InputGainDb else eq1InputGainDb

    fun isSlotFlat(slot: EqSlot): Boolean {
        val gains = if (slot == EqSlot.EQ2) eq2Gains else eq1Gains
        val inputGain = if (slot == EqSlot.EQ2) eq2InputGainDb else eq1InputGainDb
        return abs(inputGain) < 0.05f && gains.all { abs(it) < 0.05f }
    }

    fun isSingleModified(): Boolean =
        abs(eq1InputGainDb) >= 0.05f || eq1Gains.any { abs(it) >= 0.05f } || bandMuted.any { it }

    fun eq1Percent(): Int = ((1f - eqBlend.coerceIn(0f, 1f)) * 100f).roundToInt()
    fun eq2Percent(): Int = 100 - eq1Percent()
}

/**
 * Strictly monotonic upper-edge cutoff frequencies for Android DynamicsProcessing bands.
 * Each edge is the geometric mean between adjacent band centers; the final band ends at 20 kHz.
 */
fun computeUpperCutoffFrequencies(centers: FloatArray = DEFAULT_BAND_FREQUENCIES): FloatArray {
    return FloatArray(centers.size) { i ->
        if (i < centers.size - 1) {
            sqrt(centers[i] * centers[i + 1])
        } else {
            20000f
        }
    }
}

fun formatFrequency(freqHz: Float): String = when {
    freqHz >= 1000f -> {
        val khz = freqHz / 1000f
        if (abs(khz - khz.roundToInt()) < 0.05f) {
            "${khz.roundToInt()}k Hz"
        } else {
            "${"%.1f".format(khz)}k Hz"
        }
    }
    else -> "${freqHz.roundToInt()} Hz"
}

fun formatDb(db: Float): String {
    val rounded = if (abs(db) < 0.05f) 0f else db
    val sign = if (rounded > 0f) "+" else ""
    return "$sign${"%.1f".format(rounded)}"
}

@Immutable
data class ServiceStatus(
    val running: Boolean = false,
    val engineName: String = "Standby",
    val enabled: Boolean = true,
    val notificationsAllowed: Boolean = true,
    val errorMessage: String? = null,
)
