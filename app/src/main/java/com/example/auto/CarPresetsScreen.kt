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
import com.example.data.EqPreferences
import com.example.model.PresetMode
import com.example.service.GlobalEqService
import kotlinx.coroutines.launch

/**
 * Paginated Android Auto preset picker filtered to the active EQ mode (Single or Dual).
 */
class CarPresetsScreen(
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
        val prefs = EqPreferences(carContext)
        val eq = CarEqHelpers.loadCurrentEq(carContext)
        val targetMode = if (eq.dualMode) PresetMode.DUAL else PresetMode.SINGLE
        val modeLabel = if (eq.dualMode) "Dual" else "Single"
        val presets = prefs.loadPresets().filter { it.mode == targetMode }
        val activeId = prefs.loadActivePresetId()
        val limit = CarEqHelpers.listItemLimit(carContext)
        val listBuilder = ItemList.Builder()

        if (presets.isEmpty()) {
            listBuilder.addItem(
                Row.Builder()
                    .setTitle("No $modeLabel presets")
                    .addText("Save presets on your phone")
                    .build()
            )
        } else {
            val needsPaging = presets.size > limit
            val pageSize = if (needsPaging) (limit - 1).coerceAtLeast(1) else limit
            val maxPage = ((presets.size - 1) / pageSize).coerceAtLeast(0)
            if (page > maxPage) page = maxPage
            val start = page * pageSize
            val slice = presets.drop(start).take(pageSize)

            val accent = if (eq.dualMode) CarColor.BLUE else CarColor.GREEN
            slice.forEach { preset ->
                val isActive = preset.id == activeId
                val row = Row.Builder()
                    .setTitle(preset.name)
                    .addText(if (isActive) "Active · $modeLabel" else modeLabel)
                    .setImage(
                        CarEqHelpers.eqIcon(
                            carContext,
                            if (isActive) accent else CarColor.DEFAULT,
                        ),
                        Row.IMAGE_TYPE_ICON,
                    )
                    .setOnClickListener {
                        val liveRatio = CarEqHelpers.liveVolumeRatio(carContext)
                        val updated = preset.applyTo(eq, liveRatio)
                        GlobalEqService.publishExternalState(
                            context = carContext,
                            state = updated,
                            activePresetId = preset.id,
                            updatePresetId = true,
                            ensureServiceRunning = true,
                        )
                        screenManager.pop()
                    }
                listBuilder.addItem(row.build())
            }

            if (needsPaging) {
                val nextPage = if (page < maxPage) page + 1 else 0
                val navLabel = if (page < maxPage) "More presets" else "First page"
                listBuilder.addItem(
                    Row.Builder()
                        .setTitle(navLabel)
                        .addText("Page ${page + 1} of ${maxPage + 1}")
                        .setBrowsable(true)
                        .setOnClickListener {
                            page = nextPage
                            invalidate()
                        }
                        .build()
                )
            }
        }

        return ListTemplate.Builder()
            .setTitle("Presets")
            .setHeaderAction(Action.BACK)
            .setSingleList(listBuilder.build())
            .build()
    }
}
