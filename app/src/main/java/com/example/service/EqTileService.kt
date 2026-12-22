package com.example.service

import android.content.ComponentName
import android.content.Context
import android.graphics.drawable.Icon
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.example.R
import com.example.data.EqPreferences

/**
 * Quick Settings tile to toggle EQualizer on/off directly from the notification shade.
 * Uses STATE_ACTIVE (colored) when EQ is enabled and STATE_INACTIVE (greyed out) when off.
 */
class EqTileService : TileService() {

    override fun onTileAdded() {
        super.onTileAdded()
        updateTile()
    }

    override fun onStartListening() {
        super.onStartListening()
        updateTile()
    }

    override fun onClick() {
        super.onClick()
        val prefs = EqPreferences(this)
        val base = GlobalEqService.currentStateSnapshot() ?: prefs.load()
        val nextEnabled = !base.eqEnabled
        val updated = base.copy(eqEnabled = nextEnabled)

        prefs.saveEnabledOnly(nextEnabled, synchronous = true)
        GlobalEqService.pushLiveState(updated, immediate = true, updateNotif = true)
        if (nextEnabled && !GlobalEqService.status.value.running) {
            GlobalEqService.start(this, initialState = updated)
        }
        updateTile(enabledOverride = nextEnabled)
    }

    private fun updateTile(enabledOverride: Boolean? = null) {
        val tile = qsTile ?: return
        val enabled = enabledOverride
            ?: GlobalEqService.currentStateSnapshot()?.eqEnabled
            ?: EqPreferences(this).load().eqEnabled

        tile.state = if (enabled) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.label = getString(R.string.app_name)
        tile.icon = Icon.createWithResource(this, R.drawable.ic_tile_equalizer)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.subtitle = null
        }
        tile.contentDescription = getString(if (enabled) R.string.eq_on else R.string.eq_off)
        tile.updateTile()
    }

    companion object {
        fun requestTileUpdate(context: Context) {
            runCatching {
                requestListeningState(
                    context.applicationContext,
                    ComponentName(context.applicationContext, EqTileService::class.java),
                )
            }
        }
    }
}
