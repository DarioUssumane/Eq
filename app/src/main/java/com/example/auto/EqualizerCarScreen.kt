package com.example.auto

import androidx.car.app.CarContext
import androidx.car.app.Screen
import androidx.car.app.model.Action
import androidx.car.app.model.ActionStrip
import androidx.car.app.model.CarColor
import androidx.car.app.model.ItemList
import androidx.car.app.model.ListTemplate
import androidx.car.app.model.Row
import androidx.car.app.model.Template
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.example.data.EqPreferences
import com.example.model.BlendSource
import com.example.model.EqSlot
import com.example.model.PresetMode
import com.example.service.GlobalEqService
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.launch

/**
 * Root Android Auto screen providing driver-safe controls synced live with the phone app.
 */
class EqualizerCarScreen(carContext: CarContext) : Screen(carContext) {

    init {
        lifecycleScope.launch {
            lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                merge(
                    GlobalEqService.externalStateTick,
                    GlobalEqService.status,
                    GlobalEqService.connectedDevice,
                ).collect {
                    invalidate()
                }
            }
        }
    }

    override fun onGetTemplate(): Template {
        val prefs = EqPreferences(carContext)
        val eq = CarEqHelpers.loadCurrentEq(carContext)
        val mode = if (eq.dualMode) PresetMode.DUAL else PresetMode.SINGLE
        val modeLabel = if (eq.dualMode) "Dual" else "Single"
        val presets = prefs.loadPresets().filter { it.mode == mode }
        val activePresetId = prefs.loadActivePresetId()
        val activePreset = presets.firstOrNull { it.id == activePresetId }
        val connectedDevice = GlobalEqService.connectedDevice.value
        val engineName = GlobalEqService.status.value.engineName

        val powerAction = Action.Builder()
            .setTitle(if (eq.eqEnabled) "EQ On" else "EQ Off")
            .setOnClickListener {
                val next = eq.copy(eqEnabled = !eq.eqEnabled)
                GlobalEqService.publishExternalState(
                    context = carContext,
                    state = next,
                    ensureServiceRunning = true,
                )
            }
            .build()

        val listBuilder = ItemList.Builder()

        if (!eq.eqEnabled) {
            listBuilder.addItem(
                Row.Builder()
                    .setTitle("EQualizer is Off")
                    .addText("Tap to enable global equalization")
                    .setImage(CarEqHelpers.eqIcon(carContext, CarColor.DEFAULT), Row.IMAGE_TYPE_ICON)
                    .setOnClickListener {
                        GlobalEqService.publishExternalState(
                            context = carContext,
                            state = eq.copy(eqEnabled = true),
                            ensureServiceRunning = true,
                        )
                    }
                    .build()
            )
            listBuilder.addItem(
                Row.Builder()
                    .setTitle(connectedDevice.displayLabel())
                    .addText("Mode: $modeLabel · $engineName")
                    .build()
            )
            listBuilder.addItem(
                Row.Builder()
                    .setTitle("Presets")
                    .addText(
                        when {
                            presets.isEmpty() -> "No $modeLabel presets saved"
                            activePreset != null -> activePreset.name
                            else -> "${presets.size} $modeLabel presets"
                        }
                    )
                    .setBrowsable(true)
                    .setOnClickListener {
                        screenManager.push(CarPresetsScreen(carContext))
                    }
                    .build()
            )
        } else {
            val accent = CarEqHelpers.slotColor(eq)

            val volDbLabel = CarEqHelpers.liveVolumeDbLabel(carContext)
            // Row 1: Mode toggle (Single <-> Dual)
            listBuilder.addItem(
                Row.Builder()
                    .setTitle("Mode: $modeLabel")
                    .addText(if (eq.dualMode) "Tap for Single mode" else "Tap for Dual mode")
                    .setImage(
                        CarEqHelpers.eqIcon(
                            carContext,
                            if (eq.dualMode) CarColor.BLUE else CarColor.GREEN,
                        ),
                        Row.IMAGE_TYPE_ICON,
                    )
                    .setOnClickListener {
                        val enableDual = !eq.dualMode
                        val nextBlend = if (enableDual) {
                            CarEqHelpers.liveVolumeRatio(carContext)
                        } else {
                            eq.eqBlend
                        }
                        val next = eq.copy(
                            dualMode = enableDual,
                            activeSlot = if (enableDual) eq.activeSlot else EqSlot.EQ1,
                            blendSource = BlendSource.VOLUME,
                            eqBlend = nextBlend,
                            hasInitializedDual = true,
                        )
                        GlobalEqService.publishExternalState(
                            context = carContext,
                            state = next,
                            ensureServiceRunning = true,
                        )
                    }
                    .build()
            )

            if (eq.dualMode) {
                val isMax = eq.activeSlot == EqSlot.EQ2
                val slotLabel = CarEqHelpers.slotLabel(eq)

                // Row 2: Active Dual Slot (Min / Max) with real dB volume readout
                listBuilder.addItem(
                    Row.Builder()
                        .setTitle("Active: $slotLabel ($volDbLabel)")
                        .addText(if (isMax) "Tap to edit Min Volume" else "Tap to edit Max Volume")
                        .setImage(CarEqHelpers.eqIcon(carContext, accent), Row.IMAGE_TYPE_ICON)
                        .setOnClickListener {
                            val nextSlot = if (isMax) EqSlot.EQ1 else EqSlot.EQ2
                            GlobalEqService.publishExternalState(
                                context = carContext,
                                state = eq.copy(activeSlot = nextSlot),
                                ensureServiceRunning = true,
                            )
                        }
                        .build()
                )
            }

            // Adjust Bands & Volume Gain row (browsable to 3-page picker)
            val editableSummary = CarEqHelpers.adjustedBandSummary(eq)
            listBuilder.addItem(
                Row.Builder()
                    .setTitle("Gain & Bands")
                    .addText(
                        if (eq.dualMode) "${CarEqHelpers.slotShortLabel(eq)} · $editableSummary"
                        else editableSummary
                    )
                    .setBrowsable(true)
                    .setOnClickListener {
                        screenManager.push(CarBandsScreen(carContext, page = 0))
                    }
                    .build()
            )

            // Presets row (browsable)
            listBuilder.addItem(
                Row.Builder()
                    .setTitle("Presets")
                    .addText(
                        when {
                            activePreset != null -> activePreset.name
                            presets.isEmpty() -> "None saved"
                            else -> "${presets.size} saved"
                        }
                    )
                    .setBrowsable(true)
                    .setOnClickListener {
                        screenManager.push(CarPresetsScreen(carContext))
                    }
                    .build()
            )

            // Reset row
            val isFlat = CarEqHelpers.isActiveSlotFlat(eq)
            val resetTitle = if (eq.dualMode) "Reset ${CarEqHelpers.slotShortLabel(eq)}" else "Reset Flat"
            val resetRow = Row.Builder()
                .setTitle(resetTitle)
                .addText(if (isFlat) "Already flat" else "Zero gain & 10 bands")
            if (!isFlat) {
                resetRow.setOnClickListener {
                    GlobalEqService.publishExternalState(
                        context = carContext,
                        state = CarEqHelpers.resetActiveSlot(eq),
                        activePresetId = null,
                        updatePresetId = true,
                        ensureServiceRunning = true,
                    )
                }
            }
            listBuilder.addItem(resetRow.build())

            // In Single mode there's a free 5th slot for output route status
            if (!eq.dualMode) {
                listBuilder.addItem(
                    Row.Builder()
                        .setTitle(connectedDevice.displayLabel())
                        .addText("Engine: $engineName")
                        .build()
                )
            }
        }

        return ListTemplate.Builder()
            .setTitle("EQualizer")
            .setHeaderAction(Action.APP_ICON)
            .setActionStrip(ActionStrip.Builder().addAction(powerAction).build())
            .setSingleList(listBuilder.build())
            .build()
    }
}
