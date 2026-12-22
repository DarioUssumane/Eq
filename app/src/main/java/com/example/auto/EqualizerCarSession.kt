package com.example.auto

import android.content.Intent
import androidx.car.app.Screen
import androidx.car.app.Session

/**
 * Car App session managing the EQualizer infotainment screen stack.
 */
class EqualizerCarSession : Session() {
    override fun onCreateScreen(intent: Intent): Screen {
        com.example.service.GlobalEqService.ensureRunning(
            carContext,
            com.example.auto.CarEqHelpers.loadCurrentEq(carContext),
        )
        return EqualizerCarScreen(carContext)
    }
}
