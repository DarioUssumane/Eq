package com.example.auto

import androidx.car.app.CarContext
import androidx.car.app.Screen
import androidx.car.app.model.Action
import androidx.car.app.model.CarColor
import androidx.car.app.model.ItemList
import androidx.car.app.model.ListTemplate
import androidx.car.app.model.Row
import androidx.car.app.model.Template
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.example.model.DEFAULT_BAND_FREQUENCIES
import com.example.model.formatFrequency
import com.example.service.GlobalEqService
import kotlinx.coroutines.launch
import kotlin.math.abs

/**
 * Displays Volume Gain and all 10 EQ bands split into three compact pages
 * so every Android Auto head unit stays within its 6-row limit.
 */
class CarBandsScreen(
    carContext: CarContext,
    private var page: Int = 0,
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
        val eq = CarEqHelpers.loadCurrentEq(carContext)
        val gains = eq.editableGains()
        val accent = CarEqHelpers.slotColor(eq)
        val safePage = page.coerceIn(0, 2)
        val listBuilder = ItemList.Builder()

        when (safePage) {
            0 -> {
                val inputGain = eq.editableInputGainDb()
                val gainColor = if (abs(inputGain) >= 0.05f) accent else CarColor.DEFAULT
                listBuilder.addItem(
                    Row.Builder()
                        .setTitle("Volume Gain")
                        .addText(CarEqHelpers.formatGainDb(inputGain))
                        .setImage(CarEqHelpers.eqIcon(carContext, gainColor), Row.IMAGE_TYPE_ICON)
                        .setBrowsable(true)
                        .setOnClickListener {
                            screenManager.push(CarBandDetailScreen(carContext, VOLUME_GAIN_INDEX))
                        }
                        .build()
                )
                for (bandIndex in 0..3) {
                    listBuilder.addItem(bandRow(bandIndex, gains, eq.bandMuted, accent))
                }
                listBuilder.addItem(switchRow("Next: Mid / High (500–8k Hz)", "Page 1 of 3") {
                    page = 1
                    invalidate()
                })
            }
            1 -> {
                for (bandIndex in 4..8) {
                    listBuilder.addItem(bandRow(bandIndex, gains, eq.bandMuted, accent))
                }
                listBuilder.addItem(switchRow("Next: Air (16k Hz)", "Page 2 of 3") {
                    page = 2
                    invalidate()
                })
            }
            else -> {
                listBuilder.addItem(bandRow(9, gains, eq.bandMuted, accent))
                listBuilder.addItem(switchRow("Back to Gain & Low", "Page 3 of 3") {
                    page = 0
                    invalidate()
                })
            }
        }

        val prefix = if (eq.dualMode) "${CarEqHelpers.slotShortLabel(eq)} · " else ""
        val rangeTitle = when (safePage) {
            0 -> "Gain & Low"
            1 -> "Mid / High"
            else -> "Air"
        }

        return ListTemplate.Builder()
            .setTitle("$prefix$rangeTitle")
            .setHeaderAction(Action.BACK)
            .setSingleList(listBuilder.build())
            .build()
    }

    private fun bandRow(
        bandIndex: Int,
        gains: List<Float>,
        mutes: List<Boolean>,
        accent: CarColor,
    ): Row {
        val freqLabel = formatFrequency(DEFAULT_BAND_FREQUENCIES[bandIndex])
        val gain = gains.getOrElse(bandIndex) { 0f }
        val muted = mutes.getOrElse(bandIndex) { false }
        val detail = if (muted) {
            "Muted (${CarEqHelpers.formatGainDb(gain)})"
        } else {
            CarEqHelpers.formatGainDb(gain)
        }
        val iconColor = if (!muted && abs(gain) >= 0.05f) accent else CarColor.DEFAULT

        return Row.Builder()
            .setTitle(freqLabel)
            .addText(detail)
            .setImage(CarEqHelpers.eqIcon(carContext, iconColor), Row.IMAGE_TYPE_ICON)
            .setBrowsable(true)
            .setOnClickListener {
                screenManager.push(CarBandDetailScreen(carContext, bandIndex))
            }
            .build()
    }

    private fun switchRow(title: String, subtitle: String, onClick: () -> Unit): Row =
        Row.Builder()
            .setTitle(title)
            .addText(subtitle)
            .setBrowsable(true)
            .setOnClickListener(onClick)
            .build()

    companion object {
        const val VOLUME_GAIN_INDEX = -1
    }
}
