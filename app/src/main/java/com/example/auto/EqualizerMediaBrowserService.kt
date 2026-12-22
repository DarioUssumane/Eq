package com.example.auto

import android.content.ServiceConnection
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Bundle
import android.support.v4.media.MediaBrowserCompat
import android.support.v4.media.MediaDescriptionCompat
import android.support.v4.media.MediaMetadataCompat
import android.support.v4.media.session.MediaSessionCompat
import android.support.v4.media.session.PlaybackStateCompat
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.DrawableCompat
import androidx.media.MediaBrowserServiceCompat
import com.example.R
import com.example.data.EqPreferences
import com.example.model.BAND_COUNT
import com.example.model.BlendSource
import com.example.model.DEFAULT_BAND_FREQUENCIES
import com.example.model.EqSlot
import com.example.model.EqState
import com.example.model.GAIN_MAX
import com.example.model.GAIN_MIN
import com.example.model.PresetMode
import com.example.model.formatFrequency
import com.example.service.GlobalEqService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.launch
import kotlin.math.abs

/**
 * Android Auto Media Browser integration so EQualizer appears in Customize Launcher
 * and opens directly on head units even when sideloaded with Unknown sources enabled.
 *
 * Intentionally never requests audio focus or plays audio so music apps keep playing.
 */
class EqualizerMediaBrowserService : MediaBrowserServiceCompat() {

    private lateinit var mediaSession: MediaSessionCompat
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val iconCache = mutableMapOf<Int, Bitmap>()
    private var eqServiceConnection: ServiceConnection? = null

    private val sessionCallback = object : MediaSessionCompat.Callback() {
        override fun onPlayFromMediaId(mediaId: String?, extras: Bundle?) {
            if (!mediaId.isNullOrBlank()) {
                handleMediaAction(mediaId)
            }
        }

        override fun onCustomAction(action: String?, extras: Bundle?) {
            when (action) {
                CUSTOM_POWER -> togglePower()
                CUSTOM_MODE -> toggleMode()
                CUSTOM_RESET -> resetActiveSlot()
            }
        }
    }

    override fun onCreate() {
        super.onCreate()

        mediaSession = MediaSessionCompat(this, "EqualizerMediaSession").apply {
            setCallback(sessionCallback)
            // Keep inactive so steering wheel buttons & audio focus stay with the music app.
            isActive = false
        }
        sessionToken = mediaSession.sessionToken
        val currentEq = CarEqHelpers.loadCurrentEq(this)
        eqServiceConnection = GlobalEqService.bindForHost(this, currentEq)
        GlobalEqService.ensureRunning(this, currentEq)

        updateSessionState()

        serviceScope.launch {
            merge(
                GlobalEqService.externalStateTick,
                GlobalEqService.status,
                GlobalEqService.connectedDevice,
            ).collect {
                updateSessionState()
                notifyAllMenusChanged()
            }
        }
    }

    override fun onDestroy() {
        GlobalEqService.unbindHost(this, eqServiceConnection)
        eqServiceConnection = null
        serviceScope.cancel()
        mediaSession.release()
        iconCache.clear()
        super.onDestroy()
    }

    override fun onGetRoot(
        clientPackageName: String,
        clientUid: Int,
        rootHints: Bundle?,
    ): BrowserRoot {
        val extras = Bundle().apply {
            putBoolean(CONTENT_STYLE_SUPPORTED, true)
            putInt(CONTENT_STYLE_BROWSABLE_HINT, CONTENT_STYLE_LIST_ITEM_HINT_VALUE)
            putInt(CONTENT_STYLE_PLAYABLE_HINT, CONTENT_STYLE_LIST_ITEM_HINT_VALUE)
            putBoolean(EXTRA_SEARCH_SUPPORTED, false)
        }
        return BrowserRoot(ROOT_ID, extras)
    }

    override fun onLoadChildren(
        parentId: String,
        result: Result<MutableList<MediaBrowserCompat.MediaItem>>,
    ) {
        val items = when {
            parentId == ROOT_ID -> buildRootItems()
            parentId == FOLDER_GAIN -> buildGainStepItems()
            parentId == FOLDER_BANDS -> buildBandListItems()
            parentId.startsWith(PREFIX_FOLDER_BAND) -> {
                val index = parentId.removePrefix(PREFIX_FOLDER_BAND).toIntOrNull()
                if (index != null && index in 0 until BAND_COUNT) {
                    buildBandDetailItems(index)
                } else {
                    emptyList()
                }
            }
            parentId == FOLDER_PRESETS -> buildPresetItems()
            else -> emptyList()
        }
        result.sendResult(items.toMutableList())
    }

    private fun buildRootItems(): List<MediaBrowserCompat.MediaItem> {
        val prefs = EqPreferences(this)
        val eq = CarEqHelpers.loadCurrentEq(this)
        val targetMode = if (eq.dualMode) PresetMode.DUAL else PresetMode.SINGLE
        val modeLabel = if (eq.dualMode) "Dual" else "Single"
        val presets = prefs.loadPresets().filter { it.mode == targetMode }
        val activePresetId = prefs.loadActivePresetId()
        val activePreset = presets.firstOrNull { it.id == activePresetId }
        val connectedDevice = GlobalEqService.connectedDevice.value
        val engineName = GlobalEqService.status.value.engineName
        val accentTint = accentColorFor(eq)

        if (!eq.eqEnabled) {
            return listOf(
                playableItem(
                    id = ACTION_POWER,
                    title = "EQualizer: Off",
                    subtitle = "Tap to turn on",
                    iconColor = COLOR_OFF_RED,
                ),
                playableItem(
                    id = ACTION_MODE,
                    title = "Mode: $modeLabel",
                    subtitle = "Tap to switch mode",
                    iconColor = COLOR_MUTED,
                ),
                browsableItem(
                    id = FOLDER_PRESETS,
                    title = "Presets",
                    subtitle = when {
                        activePreset != null -> activePreset.name
                        presets.isEmpty() -> "No $modeLabel presets saved"
                        else -> "${presets.size} $modeLabel presets"
                    },
                    iconColor = COLOR_WHITE,
                ),
                playableItem(
                    id = INFO_DEVICE,
                    title = connectedDevice.displayLabel(),
                    subtitle = "Engine: $engineName",
                    iconColor = COLOR_MUTED,
                ),
            )
        }

        val items = mutableListOf<MediaBrowserCompat.MediaItem>()
        items.add(
            playableItem(
                id = ACTION_POWER,
                title = "EQualizer: On",
                subtitle = "Tap to turn off",
                iconColor = COLOR_SINGLE_GREEN,
            )
        )
        items.add(
            playableItem(
                id = ACTION_MODE,
                title = "Mode: $modeLabel",
                subtitle = if (eq.dualMode) "Tap for Single mode" else "Tap for Dual mode",
                iconColor = if (eq.dualMode) COLOR_DUAL_CYAN else COLOR_SINGLE_GREEN,
            )
        )

        if (eq.dualMode) {
            val isMax = eq.activeSlot == EqSlot.EQ2
            val slotLabel = CarEqHelpers.slotLabel(eq)
            val volDbLabel = CarEqHelpers.liveVolumeDbLabel(this)
            items.add(
                playableItem(
                    id = ACTION_SLOT,
                    title = "Active: $slotLabel ($volDbLabel)",
                    subtitle = if (isMax) "Tap to edit Min Volume" else "Tap to edit Max Volume",
                    iconColor = accentTint,
                )
            )
        }

        val inputGain = eq.editableInputGainDb()
        items.add(
            browsableItem(
                id = FOLDER_GAIN,
                title = "Volume Gain",
                subtitle = CarEqHelpers.formatGainDb(inputGain),
                iconColor = if (abs(inputGain) >= 0.05f) accentTint else COLOR_WHITE,
            )
        )

        val editableSummary = CarEqHelpers.adjustedBandSummary(eq)
        items.add(
            browsableItem(
                id = FOLDER_BANDS,
                title = "10-Band EQ",
                subtitle = if (eq.dualMode) "${CarEqHelpers.slotShortLabel(eq)} · $editableSummary" else editableSummary,
                iconColor = if (eq.editableGains().any { abs(it) >= 0.05f }) accentTint else COLOR_WHITE,
            )
        )

        items.add(
            browsableItem(
                id = FOLDER_PRESETS,
                title = "Presets",
                subtitle = when {
                    activePreset != null -> activePreset.name
                    presets.isEmpty() -> "None saved"
                    else -> "${presets.size} saved"
                },
                iconColor = if (activePreset != null) {
                    if (eq.dualMode) COLOR_DUAL_CYAN else COLOR_SINGLE_GREEN
                } else {
                    COLOR_WHITE
                },
            )
        )

        val isFlat = CarEqHelpers.isActiveSlotFlat(eq)
        val resetTitle = if (eq.dualMode) "Reset ${CarEqHelpers.slotShortLabel(eq)}" else "Reset Flat"
        items.add(
            playableItem(
                id = if (isFlat) INFO_FLAT else ACTION_RESET,
                title = resetTitle,
                subtitle = if (isFlat) "Already flat" else "Zero gain & 10 bands",
                iconColor = if (!isFlat && eq.dualMode) accentTint else COLOR_WHITE,
            )
        )

        items.add(
            playableItem(
                id = INFO_DEVICE,
                title = connectedDevice.displayLabel(),
                subtitle = "Engine: $engineName",
                iconColor = if (eq.dualMode) COLOR_DUAL_CYAN else COLOR_SINGLE_GREEN,
            )
        )

        return items
    }

    private fun buildGainStepItems(): List<MediaBrowserCompat.MediaItem> {
        val eq = CarEqHelpers.loadCurrentEq(this)
        val current = eq.editableInputGainDb()
        val currentText = "Current: ${CarEqHelpers.formatGainDb(current)}"
        val accent = accentColorFor(eq)
        return listOf(
            playableItem("$PREFIX_ACTION_GAIN+5", "+5.0 dB", "$currentText · Boost strongly", accent),
            playableItem("$PREFIX_ACTION_GAIN+2", "+2.0 dB", "$currentText · Boost slightly", accent),
            playableItem("${PREFIX_ACTION_GAIN}0", "Reset to 0.0 dB", "$currentText · Set gain flat", COLOR_WHITE),
            playableItem("$PREFIX_ACTION_GAIN-2", "-2.0 dB", "$currentText · Cut slightly", accent),
            playableItem("$PREFIX_ACTION_GAIN-5", "-5.0 dB", "$currentText · Cut strongly", accent),
        )
    }

    private fun buildBandListItems(): List<MediaBrowserCompat.MediaItem> {
        val eq = CarEqHelpers.loadCurrentEq(this)
        val gains = eq.editableGains()
        val accent = accentColorFor(eq)
        return (0 until BAND_COUNT).map { index ->
            val freqLabel = formatFrequency(DEFAULT_BAND_FREQUENCIES[index])
            val gain = gains.getOrElse(index) { 0f }
            val muted = eq.bandMuted.getOrElse(index) { false }
            val detail = if (muted) {
                "Muted (${CarEqHelpers.formatGainDb(gain)})"
            } else {
                CarEqHelpers.formatGainDb(gain)
            }
            val iconColor = when {
                muted -> COLOR_MUTED
                abs(gain) >= 0.05f -> accent
                else -> COLOR_WHITE
            }
            browsableItem("$PREFIX_FOLDER_BAND$index", freqLabel, detail, iconColor)
        }
    }

    private fun buildBandDetailItems(index: Int): List<MediaBrowserCompat.MediaItem> {
        val eq = CarEqHelpers.loadCurrentEq(this)
        val current = eq.editableGains().getOrElse(index) { 0f }
        val muted = eq.bandMuted.getOrElse(index) { false }
        val freqLabel = formatFrequency(DEFAULT_BAND_FREQUENCIES[index])
        val currentText = if (muted) "$freqLabel Muted (${CarEqHelpers.formatGainDb(current)})" else "$freqLabel: ${CarEqHelpers.formatGainDb(current)}"
        val accent = accentColorFor(eq)
        return listOf(
            playableItem("$PREFIX_ACTION_BAND$index:+5", "+5.0 dB", "$currentText · Boost strongly", accent),
            playableItem("$PREFIX_ACTION_BAND$index:+2", "+2.0 dB", "$currentText · Boost slightly", accent),
            playableItem("$PREFIX_ACTION_BAND$index:0", "Reset to 0.0 dB", "$currentText · Set band flat", COLOR_WHITE),
            playableItem("$PREFIX_ACTION_BAND$index:-2", "-2.0 dB", "$currentText · Cut slightly", accent),
            playableItem("$PREFIX_ACTION_BAND$index:-5", "-5.0 dB", "$currentText · Cut strongly", accent),
            playableItem(
                "$PREFIX_ACTION_MUTE$index",
                if (muted) "Unmute $freqLabel" else "Mute $freqLabel",
                if (muted) "Restore band output" else "Silence band temporarily",
                if (muted) COLOR_OFF_RED else COLOR_MUTED,
            ),
        )
    }

    private fun buildPresetItems(): List<MediaBrowserCompat.MediaItem> {
        val prefs = EqPreferences(this)
        val eq = CarEqHelpers.loadCurrentEq(this)
        val targetMode = if (eq.dualMode) PresetMode.DUAL else PresetMode.SINGLE
        val modeLabel = if (eq.dualMode) "Dual" else "Single"
        val presets = prefs.loadPresets().filter { it.mode == targetMode }
        val activeId = prefs.loadActivePresetId()

        if (presets.isEmpty()) {
            return listOf(
                playableItem(
                    id = INFO_EMPTY_PRESETS,
                    title = "No $modeLabel presets",
                    subtitle = "Save presets on your phone",
                    iconColor = COLOR_WHITE,
                )
            )
        }

        val activeTint = if (eq.dualMode) COLOR_DUAL_CYAN else COLOR_SINGLE_GREEN
        return presets.map { preset ->
            val isActive = preset.id == activeId
            playableItem(
                id = "$PREFIX_PRESET${preset.id}",
                title = preset.name,
                subtitle = if (isActive) "Active · $modeLabel" else modeLabel,
                iconColor = if (isActive) activeTint else COLOR_WHITE,
            )
        }
    }

    private fun handleMediaAction(mediaId: String) {
        when {
            mediaId == ACTION_POWER -> togglePower()
            mediaId == ACTION_MODE -> toggleMode()
            mediaId == ACTION_SLOT -> toggleSlot()
            mediaId == ACTION_RESET -> resetActiveSlot()
            mediaId.startsWith(PREFIX_ACTION_GAIN) -> {
                val delta = mediaId.removePrefix(PREFIX_ACTION_GAIN)
                adjustVolumeGain(delta)
            }
            mediaId.startsWith(PREFIX_ACTION_BAND) -> {
                val payload = mediaId.removePrefix(PREFIX_ACTION_BAND).split(":")
                val index = payload.getOrNull(0)?.toIntOrNull()
                val delta = payload.getOrNull(1)
                if (index != null && index in 0 until BAND_COUNT && delta != null) {
                    adjustBand(index, delta)
                }
            }
            mediaId.startsWith(PREFIX_ACTION_MUTE) -> {
                val index = mediaId.removePrefix(PREFIX_ACTION_MUTE).toIntOrNull()
                if (index != null && index in 0 until BAND_COUNT) {
                    toggleBandMute(index)
                }
            }
            mediaId.startsWith(PREFIX_PRESET) -> {
                val presetId = mediaId.removePrefix(PREFIX_PRESET)
                applyPreset(presetId)
            }
            else -> return
        }
        updateSessionState()
        notifyAllMenusChanged()
    }

    private fun togglePower() {
        val eq = CarEqHelpers.loadCurrentEq(this)
        GlobalEqService.publishExternalState(
            context = this,
            state = eq.copy(eqEnabled = !eq.eqEnabled),
            ensureServiceRunning = true,
        )
    }

    private fun toggleMode() {
        val eq = CarEqHelpers.loadCurrentEq(this)
        val enableDual = !eq.dualMode
        val nextBlend = if (enableDual) {
            CarEqHelpers.liveVolumeRatio(this)
        } else {
            eq.eqBlend
        }
        GlobalEqService.publishExternalState(
            context = this,
            state = eq.copy(
                dualMode = enableDual,
                activeSlot = if (enableDual) eq.activeSlot else EqSlot.EQ1,
                blendSource = BlendSource.VOLUME,
                eqBlend = nextBlend,
                hasInitializedDual = true,
            ),
            ensureServiceRunning = true,
        )
    }

    private fun toggleSlot() {
        val eq = CarEqHelpers.loadCurrentEq(this)
        if (!eq.dualMode) return
        val nextSlot = if (eq.activeSlot == EqSlot.EQ2) EqSlot.EQ1 else EqSlot.EQ2
        GlobalEqService.publishExternalState(
            context = this,
            state = eq.copy(activeSlot = nextSlot),
            ensureServiceRunning = true,
        )
    }

    private fun resetActiveSlot() {
        val eq = CarEqHelpers.loadCurrentEq(this)
        if (CarEqHelpers.isActiveSlotFlat(eq)) return
        GlobalEqService.publishExternalState(
            context = this,
            state = CarEqHelpers.resetActiveSlot(eq),
            activePresetId = null,
            updatePresetId = true,
            ensureServiceRunning = true,
        )
    }

    private fun adjustVolumeGain(step: String) {
        val eq = CarEqHelpers.loadCurrentEq(this)
        val current = eq.editableInputGainDb()
        val target = when (step) {
            "0" -> 0f
            else -> current + (step.toFloatOrNull() ?: return)
        }.coerceIn(GAIN_MIN, GAIN_MAX)
        val updated = if (eq.dualMode && eq.activeSlot == EqSlot.EQ2) {
            eq.copy(eq2InputGainDb = target)
        } else {
            eq.copy(eq1InputGainDb = target)
        }
        GlobalEqService.publishExternalState(
            context = this,
            state = updated,
            ensureServiceRunning = true,
        )
    }

    private fun adjustBand(index: Int, step: String) {
        val eq = CarEqHelpers.loadCurrentEq(this)
        val current = eq.editableGains().getOrElse(index) { 0f }
        val target = when (step) {
            "0" -> 0f
            else -> current + (step.toFloatOrNull() ?: return)
        }.coerceIn(GAIN_MIN, GAIN_MAX)
        val updated = if (eq.dualMode && eq.activeSlot == EqSlot.EQ2) {
            val next = eq.eq2Gains.toMutableList()
            next[index] = target
            eq.copy(eq2Gains = next)
        } else {
            val next = eq.eq1Gains.toMutableList()
            next[index] = target
            eq.copy(eq1Gains = next)
        }
        GlobalEqService.publishExternalState(
            context = this,
            state = updated,
            ensureServiceRunning = true,
        )
    }

    private fun toggleBandMute(index: Int) {
        val eq = CarEqHelpers.loadCurrentEq(this)
        val next = eq.bandMuted.toMutableList()
        next[index] = !next.getOrElse(index) { false }
        GlobalEqService.publishExternalState(
            context = this,
            state = eq.copy(bandMuted = next),
            ensureServiceRunning = true,
        )
    }

    private fun applyPreset(presetId: String) {
        val prefs = EqPreferences(this)
        val eq = CarEqHelpers.loadCurrentEq(this)
        val preset = prefs.loadPresets().firstOrNull { it.id == presetId } ?: return
        val updated = preset.applyTo(eq, CarEqHelpers.liveVolumeRatio(this))
        GlobalEqService.publishExternalState(
            context = this,
            state = updated,
            activePresetId = preset.id,
            updatePresetId = true,
            ensureServiceRunning = true,
        )
    }

    private fun updateSessionState() {
        val eq = CarEqHelpers.loadCurrentEq(this)
        val modeLabel = if (eq.dualMode) "Dual" else "Single"
        val powerLabel = if (eq.eqEnabled) "On" else "Off"
        val statusLine = "$powerLabel · $modeLabel · ${CarEqHelpers.adjustedBandSummary(eq)}"
        val connectedDevice = GlobalEqService.connectedDevice.value

        val metadata = MediaMetadataCompat.Builder()
            .putString(MediaMetadataCompat.METADATA_KEY_MEDIA_ID, ROOT_ID)
            .putString(MediaMetadataCompat.METADATA_KEY_TITLE, getString(R.string.app_name))
            .putString(MediaMetadataCompat.METADATA_KEY_ARTIST, statusLine)
            .putString(MediaMetadataCompat.METADATA_KEY_ALBUM, connectedDevice.displayLabel())
            .putBitmap(MediaMetadataCompat.METADATA_KEY_DISPLAY_ICON, iconBitmap(accentColorFor(eq)))
            .build()
        mediaSession.setMetadata(metadata)

        val resetLabel = if (eq.dualMode) "Reset ${CarEqHelpers.slotShortLabel(eq)}" else "Reset"
        val stateBuilder = PlaybackStateCompat.Builder()
            .setActions(PlaybackStateCompat.ACTION_PLAY_FROM_MEDIA_ID)
            .setState(PlaybackStateCompat.STATE_PAUSED, 0L, 0f)
            .addCustomAction(
                PlaybackStateCompat.CustomAction.Builder(
                    CUSTOM_POWER,
                    if (eq.eqEnabled) "Turn Off" else "Turn On",
                    R.drawable.ic_tile_equalizer,
                ).build()
            )
            .addCustomAction(
                PlaybackStateCompat.CustomAction.Builder(
                    CUSTOM_MODE,
                    if (eq.dualMode) "Single Mode" else "Dual Mode",
                    R.drawable.ic_tile_equalizer,
                ).build()
            )
            .addCustomAction(
                PlaybackStateCompat.CustomAction.Builder(
                    CUSTOM_RESET,
                    resetLabel,
                    R.drawable.ic_tile_equalizer,
                ).build()
            )
        mediaSession.setPlaybackState(stateBuilder.build())
    }

    private fun notifyAllMenusChanged() {
        notifyChildrenChanged(ROOT_ID)
        notifyChildrenChanged(FOLDER_GAIN)
        notifyChildrenChanged(FOLDER_BANDS)
        notifyChildrenChanged(FOLDER_PRESETS)
        for (i in 0 until BAND_COUNT) {
            notifyChildrenChanged("$PREFIX_FOLDER_BAND$i")
        }
    }

    private fun browsableItem(
        id: String,
        title: String,
        subtitle: String,
        iconColor: Int,
    ): MediaBrowserCompat.MediaItem {
        val description = MediaDescriptionCompat.Builder()
            .setMediaId(id)
            .setTitle(title)
            .setSubtitle(subtitle)
            .setIconBitmap(iconBitmap(iconColor))
            .build()
        return MediaBrowserCompat.MediaItem(description, MediaBrowserCompat.MediaItem.FLAG_BROWSABLE)
    }

    private fun playableItem(
        id: String,
        title: String,
        subtitle: String,
        iconColor: Int,
    ): MediaBrowserCompat.MediaItem {
        val description = MediaDescriptionCompat.Builder()
            .setMediaId(id)
            .setTitle(title)
            .setSubtitle(subtitle)
            .setIconBitmap(iconBitmap(iconColor))
            .build()
        return MediaBrowserCompat.MediaItem(description, MediaBrowserCompat.MediaItem.FLAG_PLAYABLE)
    }

    private fun accentColorFor(eq: EqState): Int = when {
        !eq.eqEnabled -> COLOR_OFF_RED
        !eq.dualMode -> COLOR_SINGLE_GREEN
        eq.activeSlot == EqSlot.EQ2 -> COLOR_MAX_AMBER
        else -> COLOR_DUAL_CYAN
    }

    private fun iconBitmap(color: Int): Bitmap {
        iconCache[color]?.let { return it }
        val sizePx = 96
        val pad = 16
        val bitmap = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val drawable = ContextCompat.getDrawable(this, R.drawable.ic_tile_equalizer)?.mutate()
        if (drawable != null) {
            DrawableCompat.setTint(drawable, color)
            drawable.setBounds(pad, pad, sizePx - pad, sizePx - pad)
            drawable.draw(canvas)
        }
        iconCache[color] = bitmap
        return bitmap
    }

    companion object {
        private const val ROOT_ID = "eq_root"
        private const val FOLDER_GAIN = "folder:gain"
        private const val FOLDER_BANDS = "folder:bands"
        private const val FOLDER_PRESETS = "folder:presets"
        private const val PREFIX_FOLDER_BAND = "folder:band:"

        private const val ACTION_POWER = "action:power"
        private const val ACTION_MODE = "action:mode"
        private const val ACTION_SLOT = "action:slot"
        private const val ACTION_VOL_LINK = "action:vol_link"
        private const val ACTION_RESET = "action:reset"
        private const val PREFIX_ACTION_GAIN = "action:gain:"
        private const val PREFIX_ACTION_BAND = "action:band:"
        private const val PREFIX_ACTION_MUTE = "action:band_mute:"
        private const val PREFIX_PRESET = "preset:"

        private const val INFO_DEVICE = "info:device"
        private const val INFO_FLAT = "info:flat"
        private const val INFO_EMPTY_PRESETS = "info:empty_presets"

        private const val CUSTOM_POWER = "custom:power"
        private const val CUSTOM_MODE = "custom:mode"
        private const val CUSTOM_RESET = "custom:reset"

        private const val CONTENT_STYLE_SUPPORTED = "android.media.browse.CONTENT_STYLE_SUPPORTED"
        private const val CONTENT_STYLE_BROWSABLE_HINT = "android.media.browse.CONTENT_STYLE_BROWSABLE_HINT"
        private const val CONTENT_STYLE_PLAYABLE_HINT = "android.media.browse.CONTENT_STYLE_PLAYABLE_HINT"
        private const val CONTENT_STYLE_LIST_ITEM_HINT_VALUE = 1
        private const val EXTRA_SEARCH_SUPPORTED = "android.media.browse.SEARCH_SUPPORTED"

        private const val COLOR_SINGLE_GREEN = 0xFF22C55E.toInt()
        private const val COLOR_DUAL_CYAN = 0xFF38BDF8.toInt()
        private const val COLOR_MAX_AMBER = 0xFFF59E0B.toInt()
        private const val COLOR_OFF_RED = 0xFFEF4444.toInt()
        private const val COLOR_WHITE = 0xFFFFFFFF.toInt()
        private const val COLOR_MUTED = 0xFF9CA3AF.toInt()
    }
}
