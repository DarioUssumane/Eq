package com.example.auto

import android.content.Intent
import android.content.ServiceConnection
import androidx.car.app.Screen
import androidx.car.app.Session
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import com.example.service.GlobalEqService

/**
 * Car App session managing the EQualizer infotainment screen stack.
 */
class EqualizerCarSession : Session() {

    private var eqServiceConnection: ServiceConnection? = null

    init {
        lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onDestroy(owner: LifecycleOwner) {
                GlobalEqService.unbindHost(carContext, eqServiceConnection)
                eqServiceConnection = null
            }
        })
    }

    override fun onCreateScreen(intent: Intent): Screen {
        val currentEq = CarEqHelpers.loadCurrentEq(carContext)
        if (eqServiceConnection == null) {
            eqServiceConnection = GlobalEqService.bindForHost(carContext, currentEq)
        }
        GlobalEqService.ensureRunning(carContext, currentEq)
        return EqualizerCarScreen(carContext)
    }
}
