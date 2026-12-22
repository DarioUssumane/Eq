package com.example.auto

import android.content.Context
import android.media.AudioManager
import androidx.car.app.CarContext
import androidx.car.app.constraints.ConstraintManager
import androidx.car.app.model.CarColor
import androidx.car.app.model.CarIcon
import androidx.core.graphics.drawable.IconCompat
import com.example.R
import com.example.audio.VolumeDbUtils
import com.example.data.EqPreferences
import com.example.model.BAND_COUNT
import com.example.model.EqSlot
import com.example.model.EqState
import com.example.service.GlobalEqService
import kotlin.math.abs

internal object CarEqHelpers {

    fun loadCurrentEq(context: Context): EqState =
        GlobalEqService.currentStateSnapshot() ?: EqPreferences(context).load()

    fun liveVolumeRatio(context: Context): Float {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        return VolumeDbUtils.read(am, GlobalEqService.connectedDevice.value.kind).normalizedRatio
    }

    fun liveVolumeDbLabel(context: Context): String {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        return VolumeDbUtils.read(am, GlobalEqService.connectedDevice.value.kind).formatLabel()
    }

    fun listItemLimit(carContext: CarContext): Int = runCatching {
        carContext.getCarService(ConstraintManager::class.java)
            .getContentLimit(ConstraintManager.CONTENT_LIMIT_TYPE_LIST)
    }.getOrDefault(6).coerceAtLeast(6)

    fun eqIcon(carContext: CarContext, tint: CarColor): CarIcon =
        CarIcon.Builder(IconCompat.createWithResource(carContext, R.drawable.ic_tile_equalizer))
            .setTint(tint)
            .build()

    fun slotLabel(eq: EqState): String = when {
        !eq.dualMode -> "Single"
        eq.activeSlot == EqSlot.EQ2 -> "Max Volume"
        else -> "Min Volume"
    }

    fun slotShortLabel(eq: EqState): String = when {
        !eq.dualMode -> ""
        eq.activeSlot == EqSlot.EQ2 -> "Max"
        else -> "Min"
    }

    fun slotColor(eq: EqState): CarColor = when {
        !eq.eqEnabled -> CarColor.DEFAULT
        !eq.dualMode -> CarColor.GREEN
        eq.activeSlot == EqSlot.EQ2 -> CarColor.YELLOW
        else -> CarColor.BLUE
    }

    fun adjustedBandSummary(eq: EqState): String {
        val gain = eq.editableInputGainDb()
        val hasGain = abs(gain) >= 0.05f
        val bandCount = eq.editableGains().count { abs(it) >= 0.05f }
        val bandText = when (bandCount) {
            0 -> null
            1 -> "1 band"
            else -> "$bandCount bands"
        }
        return when {
            hasGain && bandText != null -> "Vol ${formatGainDb(gain)} · $bandText"
            hasGain -> "Vol ${formatGainDb(gain)}"
            bandCount == 1 -> "1 band adjusted"
            bandCount > 1 -> "$bandCount bands adjusted"
            else -> "Flat"
        }
    }

    fun formatGainDb(gainDb: Float): String {
        val rounded = if (abs(gainDb) < 0.05f) 0f else gainDb
        val sign = if (rounded > 0f) "+" else ""
        return "$sign${"%.1f".format(rounded)} dB"
    }

    fun isActiveSlotFlat(eq: EqState): Boolean = if (eq.dualMode) {
        eq.isSlotFlat(eq.activeSlot)
    } else {
        !eq.isSingleModified()
    }

    fun resetActiveSlot(eq: EqState): EqState {
        val flat = List(BAND_COUNT) { 0f }
        return if (eq.dualMode && eq.activeSlot == EqSlot.EQ2) {
            eq.copy(eq2Gains = flat, eq2InputGainDb = 0f)
        } else {
            eq.copy(eq1Gains = flat, eq1InputGainDb = 0f, bandMuted = List(BAND_COUNT) { false })
        }
    }
}
