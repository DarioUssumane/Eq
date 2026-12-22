package com.example.auto

import androidx.car.app.CarContext
import androidx.car.app.Screen
import androidx.car.app.model.Action
import androidx.car.app.model.ItemList
import androidx.car.app.model.ListTemplate
import androidx.car.app.model.Row
import androidx.car.app.model.Template
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.example.model.BAND_COUNT
import com.example.model.DEFAULT_BAND_FREQUENCIES
import com.example.model.EqSlot
import com.example.model.GAIN_MAX
import com.example.model.GAIN_MIN
import com.example.model.formatFrequency
import com.example.service.GlobalEqService
import kotlinx.coroutines.launch

/**
 * Driver-safe per-band and Volume Gain adjuster using 5 large step rows within the 6-row host limit.
 */
class CarBandDetailScreen(
    carContext: CarContext,
    private val bandIndex: Int,
) : Screen(carContext) {

    init {
        lifecycleScope.launch {
            lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                GlobalEqService.externalStateTick.collect {
                    invalidate()
                }
            }
        }
    }

    override fun onGetTemplate(): Template {
        val isVolumeGain = bandIndex == CarBandsScreen.VOLUME_GAIN_INDEX
        val safeIndex = bandIndex.coerceIn(0, BAND_COUNT - 1)
        val eq = CarEqHelpers.loadCurrentEq(carContext)
        val currentGain = if (isVolumeGain) {
            eq.editableInputGainDb()
        } else {
            eq.editableGains().getOrElse(safeIndex) { 0f }
        }
        val label = if (isVolumeGain) "Volume Gain" else formatFrequency(DEFAULT_BAND_FREQUENCIES[safeIndex])
        val prefix = if (eq.dualMode) "${CarEqHelpers.slotShortLabel(eq)} " else ""
        val title = "$prefix$label · ${CarEqHelpers.formatGainDb(currentGain)}"

        val listBuilder = ItemList.Builder()
            .addItem(stepRow("+5.0 dB", "Boost strongly") { adjust(isVolumeGain, safeIndex, currentGain + 5f) })
            .addItem(stepRow("+2.0 dB", "Boost slightly") { adjust(isVolumeGain, safeIndex, currentGain + 2f) })
            .addItem(stepRow("Reset to 0.0 dB", if (isVolumeGain) "Set gain flat" else "Set this band flat") { adjust(isVolumeGain, safeIndex, 0f) })
            .addItem(stepRow("-2.0 dB", "Cut slightly") { adjust(isVolumeGain, safeIndex, currentGain - 2f) })
            .addItem(stepRow("-5.0 dB", "Cut strongly") { adjust(isVolumeGain, safeIndex, currentGain - 5f) })

        return ListTemplate.Builder()
            .setTitle(title)
            .setHeaderAction(Action.BACK)
            .setSingleList(listBuilder.build())
            .build()
    }

    private fun stepRow(title: String, subtitle: String, onClick: () -> Unit): Row =
        Row.Builder()
            .setTitle(title)
            .addText(subtitle)
            .setOnClickListener(onClick)
            .build()

    private fun adjust(isVolumeGain: Boolean, index: Int, targetGain: Float) {
        val eq = CarEqHelpers.loadCurrentEq(carContext)
        val clamped = targetGain.coerceIn(GAIN_MIN, GAIN_MAX)
        val isMaxSlot = eq.dualMode && eq.activeSlot == EqSlot.EQ2
        val updated = if (isVolumeGain) {
            if (isMaxSlot) eq.copy(eq2InputGainDb = clamped) else eq.copy(eq1InputGainDb = clamped)
        } else if (isMaxSlot) {
            val next = eq.eq2Gains.toMutableList()
            next[index] = clamped
            eq.copy(eq2Gains = next)
        } else {
            val next = eq.eq1Gains.toMutableList()
            next[index] = clamped
            eq.copy(eq1Gains = next)
        }
        GlobalEqService.publishExternalState(
            context = carContext,
            state = updated,
            ensureServiceRunning = true,
        )
    }
}
