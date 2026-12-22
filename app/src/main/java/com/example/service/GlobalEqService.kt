package com.example.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.ServiceConnection
import android.content.pm.ServiceInfo
import android.database.ContentObserver
import android.media.AudioManager
import android.media.audiofx.AudioEffect
import android.media.audiofx.DynamicsProcessing
import android.media.audiofx.Equalizer
import android.os.Binder
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R
import com.example.audio.AudioOutputMonitor
import com.example.audio.VolumeDbUtils
import com.example.data.EqPreferences
import com.example.model.BAND_COUNT
import com.example.model.BlendSource
import com.example.model.ConnectedAudioDevice
import com.example.model.DEFAULT_BAND_FREQUENCIES
import com.example.model.EqState
import com.example.model.ServiceStatus
import com.example.model.computeUpperCutoffFrequencies
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.math.abs
import kotlin.math.ln

/**
 * Optimized service applying Equalizer's 10-band EQ system-wide on both global session 0
 * and active media app audio sessions (via ACTION_OPEN_AUDIO_EFFECT_CONTROL_SESSION),
 * ensuring reliable audio processing over phone speakers, Bluetooth, USB DACs, and Android Auto.
 */
class GlobalEqService : Service() {

    private class EffectHolder(val sessionId: Int) {
        var dynamicsProcessing: DynamicsProcessing? = null
        var legacyEqualizer: Equalizer? = null
        var engineName: String = "Standby"
        val lastAppliedGains = FloatArray(BAND_COUNT) { Float.NaN }
        var lastAppliedInputGain: Float = Float.NaN
        var lastAppliedEnabled: Boolean? = null

        fun resetTracking() {
            lastAppliedGains.fill(Float.NaN)
            lastAppliedInputGain = Float.NaN
            lastAppliedEnabled = null
        }

        val isAttached: Boolean
            get() = dynamicsProcessing != null || legacyEqualizer != null
    }

    private lateinit var prefs: EqPreferences
    private lateinit var audioManager: AudioManager
    private var audioOutputMonitor: AudioOutputMonitor? = null
    private var lastHandledDeviceKey: String? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    private var dspThread: HandlerThread? = null
    private var dspHandler: Handler? = null

    private val globalEffect = EffectHolder(sessionId = 0)
    private val sessionEffects = LinkedHashMap<Int, EffectHolder>()
    private var activeEngineName: String = "Standby"
    private var currentState: EqState = EqState()
    private val upperCutoffs = computeUpperCutoffFrequencies(DEFAULT_BAND_FREQUENCIES)
    private var effectiveCutoffs = upperCutoffs.copyOf()

    @Volatile
    private var isDspApplyPending = false
    private var isForegroundStarted = false

    private val applyRunnable = Runnable {
        isDspApplyPending = false
        val snapshot = liveStateSnapshot ?: currentState
        currentState = snapshot
        applyEqToAllTargets(snapshot, force = false)
    }

    private val volumeContentObserver = object : ContentObserver(mainHandler) {
        override fun onChange(selfChange: Boolean) {
            onHardwareVolumeChanged()
        }
    }

    private val volumeReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == ACTION_VOLUME_CHANGED) {
                val streamType = intent.getIntExtra(EXTRA_VOLUME_STREAM_TYPE, -1)
                if (streamType == AudioManager.STREAM_MUSIC || streamType == -1) {
                    onHardwareVolumeChanged()
                }
            }
        }
    }

    private val audioSessionReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val action = intent?.action ?: return
            val sessionId = intent.getIntExtra(AudioEffect.EXTRA_AUDIO_SESSION, AudioEffect.ERROR_BAD_VALUE)
            if (sessionId <= 0) return
            val pkg = intent.getStringExtra(AudioEffect.EXTRA_PACKAGE_NAME)
            if (pkg == packageName) return

            when (action) {
                AudioEffect.ACTION_OPEN_AUDIO_EFFECT_CONTROL_SESSION -> {
                    dspHandler?.post { onPlaybackSessionOpened(sessionId) }
                }
                AudioEffect.ACTION_CLOSE_AUDIO_EFFECT_CONTROL_SESSION -> {
                    dspHandler?.post { onPlaybackSessionClosed(sessionId) }
                }
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        activeInstance = this
        prefs = EqPreferences(this)
        audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        currentState = liveStateSnapshot ?: prefs.load()
        liveStateSnapshot = currentState

        val thread = HandlerThread("EqualizerDspThread").also { it.start() }
        dspThread = thread
        dspHandler = Handler(thread.looper)

        createNotificationChannel()
        registerVolumeListeners()
        registerAudioSessionReceiver()
        updateDeviceVolumeFlow()

        audioOutputMonitor = AudioOutputMonitor(this) { device ->
            handleAudioDeviceChanged(device)
        }.also { monitor ->
            val initialDevice = monitor.refreshNow(forceNotify = false)
            _connectedDevice.value = initialDevice
            lastHandledDeviceKey = prefs.loadLastDeviceKey() ?: initialDevice.key.also {
                prefs.saveLastDeviceKey(it)
            }
            monitor.start()
        }

        dspHandler?.post {
            attachAllEffects()
            applyEqToAllTargets(currentState, force = true)
            publishStatus()
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopForegroundAndSelf()
                return START_NOT_STICKY
            }
            ACTION_TOGGLE_ENABLED -> {
                if (!isForegroundStarted) startForegroundSafely()
                val base = liveStateSnapshot ?: prefs.load()
                val next = base.copy(eqEnabled = !base.eqEnabled)
                liveStateSnapshot = next
                currentState = next
                prefs.saveEnabledOnly(next.eqEnabled, synchronous = true)
                scheduleDspApply(immediate = true)
                publishStatus()
                notifyUiChanged()
                EqTileService.requestTileUpdate(this)
                return START_STICKY
            }
            ACTION_START_NO_FGS -> {
                // Started while bound/invoked from Android Auto when FGS start is restricted.
                currentState = liveStateSnapshot ?: prefs.load()
                liveStateSnapshot = currentState
                dspHandler?.post {
                    if (!globalEffect.isAttached && sessionEffects.values.none { it.isAttached }) {
                        attachAllEffects()
                    }
                    applyEqToAllTargets(currentState, force = true)
                    publishStatus()
                }
                return START_STICKY
            }
        }

        if (!isForegroundStarted) startForegroundSafely()
        currentState = liveStateSnapshot ?: prefs.load()
        liveStateSnapshot = currentState
        scheduleDspApply(immediate = true)
        publishStatus()
        return START_STICKY
    }

    inner class LocalBinder : Binder() {
        val service: GlobalEqService get() = this@GlobalEqService
    }

    private val localBinder = LocalBinder()

    override fun onBind(intent: Intent?): IBinder = localBinder

    override fun onDestroy() {
        if (activeInstance === this) activeInstance = null
        audioOutputMonitor?.stop()
        audioOutputMonitor = null
        unregisterVolumeListeners()
        unregisterAudioSessionReceiver()
        dspHandler?.removeCallbacks(applyRunnable)
        dspHandler?.post { releaseAllEffects() }
        dspThread?.quitSafely()
        dspThread = null
        dspHandler = null
        isForegroundStarted = false
        _status.value = _status.value.copy(
            running = false,
            engineName = "Standby",
            notificationsAllowed = areNotificationsAllowed(this),
        )
        super.onDestroy()
    }

    private fun startForegroundSafely() {
        val notification = buildNotification()
        val fgsType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
        } else {
            0
        }
        runCatching {
            ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, fgsType)
            isForegroundStarted = true
        }.onFailure { err ->
            isForegroundStarted = false
            _status.value = _status.value.copy(errorMessage = err.message)
        }
    }

    private fun stopForegroundAndSelf() {
        isForegroundStarted = false
        runCatching { ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE) }
        stopSelf()
    }

    private fun scheduleDspApply(immediate: Boolean = false) {
        val handler = dspHandler ?: return
        if (immediate) {
            handler.removeCallbacks(applyRunnable)
            isDspApplyPending = true
            handler.post(applyRunnable)
        } else if (!isDspApplyPending) {
            isDspApplyPending = true
            handler.postDelayed(applyRunnable, DSP_THROTTLE_MS)
        }
    }

    private fun onPlaybackSessionOpened(sessionId: Int) {
        effectiveCutoffs = computeSafeCutoffs()
        val existing = sessionEffects[sessionId]
        val holder = existing ?: EffectHolder(sessionId).also { sessionEffects[sessionId] = it }
        attachHolder(holder, applyActiveEq = true)
        if (holder.isAttached) {
            // Avoid double-EQing when a streaming app's audio session also flows through session 0.
            applyEqToHolder(globalEffect, currentState, force = true, forceBypass = true)
        }
        updateActiveEngineName()
        publishStatus()
    }

    private fun onPlaybackSessionClosed(sessionId: Int) {
        val removed = sessionEffects.remove(sessionId) ?: return
        releaseHolder(removed)
        if (sessionEffects.values.none { it.isAttached }) {
            // No active app-specific sessions left — restore global session 0 processing.
            if (!globalEffect.isAttached) {
                attachHolder(globalEffect, applyActiveEq = true)
            }
            applyEqToHolder(globalEffect, currentState, force = true, forceBypass = false)
        }
        updateActiveEngineName()
        publishStatus()
    }

    private fun computeSafeCutoffs(): FloatArray {
        val sampleRate = runCatching {
            audioManager.getProperty(AudioManager.PROPERTY_OUTPUT_SAMPLE_RATE)?.toFloatOrNull()
        }.getOrNull()?.takeIf { it >= 8000f } ?: 48000f
        val maxCutoff = (sampleRate * 0.45f).coerceIn(8000f, 20000f)
        val result = FloatArray(BAND_COUNT)
        for (i in 0 until BAND_COUNT) {
            val raw = upperCutoffs[i].coerceAtMost(maxCutoff)
            result[i] = if (i == 0) raw else maxOf(raw, result[i - 1] + 1f).coerceAtMost(maxCutoff)
        }
        return result
    }

    private fun buildPreEqConfig(enabled: Boolean, gains: List<Float>, cutoffs: FloatArray): DynamicsProcessing.Eq {
        val preEq = DynamicsProcessing.Eq(true, enabled, BAND_COUNT)
        for (i in 0 until BAND_COUNT) {
            val targetGain = if (enabled) gains.getOrElse(i) { 0f } else 0f
            preEq.setBand(i, DynamicsProcessing.EqBand(true, cutoffs[i], targetGain))
        }
        return preEq
    }

    private fun attachAllEffects() {
        effectiveCutoffs = computeSafeCutoffs()
        val hasSessions = sessionEffects.isNotEmpty()
        if (hasSessions) {
            for (holder in sessionEffects.values) {
                attachHolder(holder, applyActiveEq = true)
            }
        }
        attachHolder(globalEffect, applyActiveEq = sessionEffects.values.none { it.isAttached })
        updateActiveEngineName()
    }

    private fun attachHolder(holder: EffectHolder, applyActiveEq: Boolean) {
        releaseHolder(holder)
        val effectiveEnabled = applyActiveEq && currentState.eqEnabled
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            // Prioritize high-resolution 20 ms frequency-domain processing for cleaner bass separation
            // and smoother highs, with progressive fallbacks if rejected by the device HAL.
            val attachedDp = tryAttachDynamicsProcessing(
                holder = holder,
                variant = DynamicsProcessing.VARIANT_FAVOR_FREQUENCY_RESOLUTION,
                preferredFrameMs = 20.0f,
                effectiveEnabled = effectiveEnabled,
            ) || tryAttachDynamicsProcessing(
                holder = holder,
                variant = DynamicsProcessing.VARIANT_FAVOR_FREQUENCY_RESOLUTION,
                preferredFrameMs = null,
                effectiveEnabled = effectiveEnabled,
            ) || tryAttachDynamicsProcessing(
                holder = holder,
                variant = DynamicsProcessing.VARIANT_FAVOR_TIME_RESOLUTION,
                preferredFrameMs = null,
                effectiveEnabled = effectiveEnabled,
            )
            if (attachedDp) return
        }

        // Graceful fallback to legacy Equalizer(priority, sessionId)
        runCatching {
            val eq = Equalizer(EFFECT_PRIORITY, holder.sessionId)
            eq.enabled = effectiveEnabled
            holder.legacyEqualizer = eq
            holder.engineName = "Equalizer"
        }.onFailure { err ->
            holder.engineName = "Standby"
            if (holder.sessionId == 0) {
                _status.value = _status.value.copy(errorMessage = err.localizedMessage)
            }
        }
    }

    private fun tryAttachDynamicsProcessing(
        holder: EffectHolder,
        variant: Int,
        preferredFrameMs: Float?,
        effectiveEnabled: Boolean,
    ): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return false
        return runCatching {
            val gains = currentState.effectiveGains()
            val inputGain = if (effectiveEnabled) currentState.effectiveInputGainDb() else 0f
            val preEq = buildPreEqConfig(effectiveEnabled, gains, effectiveCutoffs)

            val builder = DynamicsProcessing.Config.Builder(
                variant,
                2,
                true,       // preEqInUse: shape raw audio directly with zero volume reduction
                BAND_COUNT,
                false,      // mbcInUse: no unnecessary multiband coloration
                0,
                false,      // postEqInUse: avoid double-filtering phase smearing
                0,
                false,      // limiterInUse: disabled so volume is never turned down automatically
            )
            if (preferredFrameMs != null) {
                builder.setPreferredFrameDuration(preferredFrameMs)
            }
            builder.setInputGainAllChannelsTo(inputGain)
            builder.setPreEqAllChannelsTo(preEq)

            val dp = DynamicsProcessing(EFFECT_PRIORITY, holder.sessionId, builder.build())
            dp.enabled = effectiveEnabled
            holder.dynamicsProcessing = dp
            for (i in 0 until BAND_COUNT) {
                holder.lastAppliedGains[i] = if (effectiveEnabled) gains.getOrElse(i) { 0f } else 0f
            }
            holder.lastAppliedInputGain = inputGain
            holder.lastAppliedEnabled = effectiveEnabled
            holder.engineName = if (variant == DynamicsProcessing.VARIANT_FAVOR_FREQUENCY_RESOLUTION) {
                "DynamicsProcessing"
            } else {
                "DynamicsProcessing (TR)"
            }
            true
        }.getOrDefault(false)
    }

    private fun releaseAllEffects() {
        for (holder in sessionEffects.values) {
            releaseHolder(holder)
        }
        sessionEffects.clear()
        releaseHolder(globalEffect)
        activeEngineName = "Standby"
    }

    private fun releaseHolder(holder: EffectHolder) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val dp = holder.dynamicsProcessing
            if (dp != null) {
                runCatching {
                    val flatPreEq = buildPreEqConfig(false, List(BAND_COUNT) { 0f }, effectiveCutoffs)
                    dp.setPreEqAllChannelsTo(flatPreEq)
                    dp.setInputGainAllChannelsTo(0f)
                    dp.enabled = false
                }
                runCatching { dp.release() }
            }
        }
        holder.dynamicsProcessing = null

        val eq = holder.legacyEqualizer
        if (eq != null) {
            runCatching {
                val bandCount = eq.numberOfBands.toInt().coerceAtLeast(0)
                for (b in 0 until bandCount) {
                    eq.setBandLevel(b.toShort(), 0.toShort())
                }
                eq.enabled = false
            }
            runCatching { eq.release() }
        }
        holder.legacyEqualizer = null
        holder.engineName = "Standby"
        holder.resetTracking()
    }

    private fun updateActiveEngineName() {
        val attachedSessions = sessionEffects.values.filter { it.isAttached }
        activeEngineName = when {
            attachedSessions.isNotEmpty() -> {
                val primary = attachedSessions.first().engineName
                if (attachedSessions.size == 1) "$primary (App)" else "$primary (${attachedSessions.size})"
            }
            globalEffect.isAttached -> globalEffect.engineName
            else -> "Standby"
        }
    }

    private fun onHardwareVolumeChanged() {
        val ratio = updateDeviceVolumeFlow()
        val state = liveStateSnapshot ?: currentState
        if (state.dualMode) {
            val next = state.copy(blendSource = BlendSource.VOLUME, eqBlend = ratio)
            liveStateSnapshot = next
            currentState = next
            prefs.save(next, synchronous = false)
            scheduleDspApply(immediate = false)
        }
    }

    private fun updateDeviceVolumeFlow(): Float {
        val reading = VolumeDbUtils.read(audioManager, _connectedDevice.value.kind)
        _deviceVolumeStep.value = reading.step
        _deviceVolumeMax.value = reading.maxStep
        _deviceVolumeDb.value = reading.currentDb
        _deviceVolumeDbLabel.value = reading.formatLabel()
        return reading.normalizedRatio
    }

    private fun handleAudioDeviceChanged(device: ConnectedAudioDevice) {
        _connectedDevice.value = device
        val previousKey = lastHandledDeviceKey ?: prefs.loadLastDeviceKey()
        if (device.key == previousKey) return
        lastHandledDeviceKey = device.key
        prefs.saveLastDeviceKey(device.key)

        val links = prefs.loadDeviceLinks()
        val matchedLink = links.firstOrNull { it.deviceKey == device.key }
        val matchedPreset = matchedLink?.let { link ->
            prefs.loadPresets().firstOrNull { it.id == link.presetId }
        }

        val hasUnsavedEdits = prefs.loadHasUnsavedEdits()
        if (matchedPreset != null && !hasUnsavedEdits) {
            val liveRatio = updateDeviceVolumeFlow()
            val base = liveStateSnapshot ?: currentState
            val next = matchedPreset.applyTo(base, liveRatio)
            liveStateSnapshot = next
            currentState = next
            prefs.save(next, synchronous = true)
            prefs.saveActivePresetId(matchedPreset.id)
            prefs.saveHasUnsavedEdits(false, synchronous = true)
            _autoAppliedPresetEvent.value = AutoAppliedPresetEvent(
                presetId = matchedPreset.id,
                eqState = next,
                deviceKey = device.key,
                timestampMs = System.currentTimeMillis(),
            )
            dspHandler?.post {
                attachAllEffects()
                applyEqToAllTargets(next, force = true)
                publishStatus()
            }
            notifyUiChanged()
        } else {
            val active = liveStateSnapshot ?: currentState
            dspHandler?.post {
                attachAllEffects()
                applyEqToAllTargets(active, force = true)
                publishStatus()
            }
            notifyUiChanged()
        }
    }

    private fun applyEqToAllTargets(state: EqState, force: Boolean) {
        val attachedSessions = sessionEffects.values.filter { it.isAttached }
        if (attachedSessions.isNotEmpty()) {
            var anyLiveSession = false
            for (holder in attachedSessions) {
                val ok = applyEqToHolder(holder, state, force = force, forceBypass = false)
                if (ok) {
                    anyLiveSession = true
                } else {
                    // Self-heal if Android Auto or the OEM HAL invalidated this session's effect.
                    attachHolder(holder, applyActiveEq = true)
                    val retriedOk = holder.isAttached && applyEqToHolder(holder, state, force = true, forceBypass = false)
                    if (retriedOk) {
                        anyLiveSession = true
                    } else {
                        releaseHolder(holder)
                        sessionEffects.remove(holder.sessionId)
                    }
                }
            }
            if (anyLiveSession) {
                // Keep session 0 flat/bypassed while live app-specific sessions are active to prevent double EQ.
                applyEqToHolder(globalEffect, state, force = force, forceBypass = true)
                updateActiveEngineName()
                return
            }
        }

        if (!globalEffect.isAttached) {
            attachHolder(globalEffect, applyActiveEq = true)
        }
        val ok = applyEqToHolder(globalEffect, state, force = force, forceBypass = false)
        if (!ok) {
            attachHolder(globalEffect, applyActiveEq = true)
            applyEqToHolder(globalEffect, state, force = true, forceBypass = false)
        }
        updateActiveEngineName()
    }

    private fun applyEqToHolder(
        holder: EffectHolder,
        state: EqState,
        force: Boolean,
        forceBypass: Boolean,
    ): Boolean {
        val gains = state.effectiveGains()
        val enabled = state.eqEnabled && !forceBypass
        val targetInputGain = if (enabled) state.effectiveInputGainDb() else 0f

        if (!force && holder.lastAppliedEnabled == enabled) {
            var anyChanged = abs(targetInputGain - holder.lastAppliedInputGain) >= 0.04f
            if (!anyChanged) {
                for (i in 0 until BAND_COUNT) {
                    if (abs(gains[i] - holder.lastAppliedGains[i]) >= 0.04f) {
                        anyChanged = true
                        break
                    }
                }
            }
            if (!anyChanged) return true
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val dp = holder.dynamicsProcessing
            if (dp != null) {
                val ok = runCatching {
                    val sentBands = if (force) {
                        val preEq = buildPreEqConfig(enabled, gains, effectiveCutoffs)
                        runCatching {
                            dp.setPreEqAllChannelsTo(preEq)
                        }.isSuccess
                    } else {
                        false
                    }
                    if (!sentBands) {
                        for (i in 0 until BAND_COUNT) {
                            val targetGain = if (enabled) gains[i] else 0f
                            if (force || holder.lastAppliedEnabled != enabled || abs(targetGain - holder.lastAppliedGains[i]) >= 0.04f) {
                                val band = DynamicsProcessing.EqBand(true, effectiveCutoffs[i], targetGain)
                                dp.setPreEqBandAllChannelsTo(i, band)
                            }
                        }
                    }
                    if (force || abs(targetInputGain - holder.lastAppliedInputGain) >= 0.04f) {
                        dp.setInputGainAllChannelsTo(targetInputGain)
                        holder.lastAppliedInputGain = targetInputGain
                    }
                    for (i in 0 until BAND_COUNT) {
                        holder.lastAppliedGains[i] = if (enabled) gains[i] else 0f
                    }
                    if (force || holder.lastAppliedEnabled != enabled) {
                        dp.enabled = enabled
                        holder.lastAppliedEnabled = enabled
                    }
                }.isSuccess
                if (ok) return true
            }
        }

        val eq = holder.legacyEqualizer ?: return false
        return runCatching {
            val bandCount = eq.numberOfBands.toInt().coerceAtLeast(0)
            val range = eq.bandLevelRange
            val minMb = range[0].toInt()
            val maxMb = range[1].toInt()
            for (b in 0 until bandCount) {
                val centerHz = (eq.getCenterFreq(b.toShort()) / 1000f).coerceAtLeast(20f)
                val gainDb = sampleLogInterpolatedGain(centerHz, gains) + targetInputGain
                val mb = (gainDb * 100f).toInt().coerceIn(minMb, maxMb)
                eq.setBandLevel(b.toShort(), (if (enabled) mb else 0).toShort())
            }
            eq.enabled = enabled
            for (i in 0 until BAND_COUNT) holder.lastAppliedGains[i] = if (enabled) gains[i] else 0f
            holder.lastAppliedInputGain = targetInputGain
            holder.lastAppliedEnabled = enabled
        }.isSuccess
    }

    private fun sampleLogInterpolatedGain(freqHz: Float, gains: List<Float>): Float {
        val f = DEFAULT_BAND_FREQUENCIES
        if (freqHz <= f.first()) return gains.firstOrNull() ?: 0f
        if (freqHz >= f.last()) return gains.lastOrNull() ?: 0f
        for (i in 0 until f.size - 1) {
            if (freqHz >= f[i] && freqHz <= f[i + 1]) {
                val t = ((ln(freqHz) - ln(f[i])) / (ln(f[i + 1]) - ln(f[i]))).coerceIn(0f, 1f)
                return gains[i] + (gains[i + 1] - gains[i]) * t
            }
        }
        return 0f
    }

    private fun registerVolumeListeners() {
        runCatching {
            val musicUri = Settings.System.getUriFor("volume_music") ?: Settings.System.CONTENT_URI
            contentResolver.registerContentObserver(musicUri, false, volumeContentObserver)
        }
        runCatching {
            val filter = IntentFilter(ACTION_VOLUME_CHANGED)
            ContextCompat.registerReceiver(
                this,
                volumeReceiver,
                filter,
                ContextCompat.RECEIVER_EXPORTED,
            )
        }
    }

    private fun unregisterVolumeListeners() {
        runCatching { contentResolver.unregisterContentObserver(volumeContentObserver) }
        runCatching { unregisterReceiver(volumeReceiver) }
    }

    private fun registerAudioSessionReceiver() {
        runCatching {
            val filter = IntentFilter().apply {
                addAction(AudioEffect.ACTION_OPEN_AUDIO_EFFECT_CONTROL_SESSION)
                addAction(AudioEffect.ACTION_CLOSE_AUDIO_EFFECT_CONTROL_SESSION)
            }
            ContextCompat.registerReceiver(
                this,
                audioSessionReceiver,
                filter,
                ContextCompat.RECEIVER_EXPORTED,
            )
        }
    }

    private fun unregisterAudioSessionReceiver() {
        runCatching { unregisterReceiver(audioSessionReceiver) }
    }

    private fun publishStatus() {
        _status.value = ServiceStatus(
            running = true,
            engineName = activeEngineName,
            enabled = currentState.eqEnabled,
            notificationsAllowed = areNotificationsAllowed(this),
            errorMessage = null,
        )
        EqTileService.requestTileUpdate(this)
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(NotificationManager::class.java) ?: return
            runCatching { nm.deleteNotificationChannel(LEGACY_CHANNEL_ID) }
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.notif_channel_name),
                NotificationManager.IMPORTANCE_MIN,
            ).apply {
                description = getString(R.string.notif_channel_desc)
                setShowBadge(false)
                setSound(null, null)
                enableVibration(false)
                enableLights(false)
            }
            nm.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openPending = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_equalizer)
            .setContentTitle(getString(R.string.app_name))
            .setContentIntent(openPending)
            .setOngoing(true)
            .setSilent(true)
            .setShowWhen(false)
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .setVisibility(NotificationCompat.VISIBILITY_SECRET)
            .build()
    }

    companion object {
        private const val LEGACY_CHANNEL_ID = "equalizer_global_eq_channel"
        const val CHANNEL_ID = "equalizer_background_service_v2"
        const val NOTIFICATION_ID = 1042
        const val ACTION_START = "com.example.equalizer.ACTION_START"
        const val ACTION_START_NO_FGS = "com.example.equalizer.ACTION_START_NO_FGS"
        const val ACTION_STOP = "com.example.equalizer.ACTION_STOP"
        const val ACTION_TOGGLE_ENABLED = "com.example.equalizer.ACTION_TOGGLE_ENABLED"
        private const val ACTION_VOLUME_CHANGED = "android.media.VOLUME_CHANGED_ACTION"
        private const val EXTRA_VOLUME_STREAM_TYPE = "android.media.EXTRA_VOLUME_STREAM_TYPE"
        private const val EFFECT_PRIORITY = 1000
        private const val DSP_THROTTLE_MS = 28L

        @Volatile
        private var activeInstance: GlobalEqService? = null

        @Volatile
        private var liveStateSnapshot: EqState? = null

        private val _status = MutableStateFlow(ServiceStatus())
        val status: StateFlow<ServiceStatus> = _status.asStateFlow()

        private val _deviceVolumeStep = MutableStateFlow(10)
        val deviceVolumeStep: StateFlow<Int> = _deviceVolumeStep.asStateFlow()

        private val _deviceVolumeMax = MutableStateFlow(15)
        val deviceVolumeMax: StateFlow<Int> = _deviceVolumeMax.asStateFlow()

        private val _deviceVolumeDb = MutableStateFlow(-10f)
        val deviceVolumeDb: StateFlow<Float> = _deviceVolumeDb.asStateFlow()

        private val _deviceVolumeDbLabel = MutableStateFlow("-10.0 dB")
        val deviceVolumeDbLabel: StateFlow<String> = _deviceVolumeDbLabel.asStateFlow()

        private val _connectedDevice = MutableStateFlow(ConnectedAudioDevice.PhoneSpeaker)
        val connectedDevice: StateFlow<ConnectedAudioDevice> = _connectedDevice.asStateFlow()

        private val _autoAppliedPresetEvent = MutableStateFlow<AutoAppliedPresetEvent?>(null)
        val autoAppliedPresetEvent: StateFlow<AutoAppliedPresetEvent?> = _autoAppliedPresetEvent.asStateFlow()

        private val _externalStateTick = MutableStateFlow(0L)
        val externalStateTick: StateFlow<Long> = _externalStateTick.asStateFlow()

        fun notifyUiChanged() {
            _externalStateTick.value = _externalStateTick.value + 1L
        }

        fun currentStateSnapshot(): EqState? = liveStateSnapshot

        fun refreshConnectedDevice() {
            activeInstance?.audioOutputMonitor?.refreshNow(forceNotify = false)?.let {
                _connectedDevice.value = it
            }
        }

        fun areNotificationsAllowed(context: Context): Boolean =
            NotificationManagerCompat.from(context).areNotificationsEnabled()

        fun start(context: Context, initialState: EqState? = null) {
            if (initialState != null) liveStateSnapshot = initialState
            val appContext = context.applicationContext
            val intent = Intent(appContext, GlobalEqService::class.java).apply {
                action = ACTION_START
            }
            runCatching {
                ContextCompat.startForegroundService(appContext, intent)
            }.onFailure {
                // Fallback when triggered from a bound Android Auto component under Android 12+ FGS restrictions.
                runCatching {
                    appContext.startService(
                        Intent(appContext, GlobalEqService::class.java).apply {
                            action = ACTION_START_NO_FGS
                        }
                    )
                }
            }
        }

        fun bindForHost(context: Context, initialState: EqState? = null): ServiceConnection? {
            if (initialState != null) liveStateSnapshot = initialState
            val appContext = context.applicationContext
            val connection = object : ServiceConnection {
                override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
                    val service = (binder as? LocalBinder)?.service ?: return
                    val state = liveStateSnapshot ?: service.currentState
                    service.currentState = state
                    service.scheduleDspApply(immediate = true)
                    service.publishStatus()
                }

                override fun onServiceDisconnected(name: ComponentName?) = Unit
            }
            val bound = runCatching {
                appContext.bindService(
                    Intent(appContext, GlobalEqService::class.java),
                    connection,
                    Context.BIND_AUTO_CREATE,
                )
            }.getOrDefault(false)
            return if (bound) connection else null
        }

        fun unbindHost(context: Context, connection: ServiceConnection?) {
            if (connection == null) return
            runCatching { context.applicationContext.unbindService(connection) }
        }

        fun ensureRunning(context: Context, initialState: EqState? = null) {
            val service = activeInstance
            if (service != null) {
                if (initialState != null) {
                    liveStateSnapshot = initialState
                    service.currentState = initialState
                    service.scheduleDspApply(immediate = true)
                    service.publishStatus()
                }
                return
            }
            start(context, initialState)
        }

        fun stop(context: Context) {
            val intent = Intent(context, GlobalEqService::class.java).apply {
                action = ACTION_STOP
            }
            runCatching { context.startService(intent) }
        }

        /**
         * Publishes a state change initiated outside the phone ViewModel (e.g. Android Auto).
         * Persists synchronously, updates DSP, tile, phone UI, and car screens.
         */
        fun publishExternalState(
            context: Context,
            state: EqState,
            activePresetId: String? = null,
            updatePresetId: Boolean = false,
            ensureServiceRunning: Boolean = false,
        ) {
            val appContext = context.applicationContext
            val prefs = EqPreferences(appContext)
            liveStateSnapshot = state
            prefs.save(state, synchronous = true)
            val resolvedPresetId = if (updatePresetId) {
                prefs.saveActivePresetId(activePresetId)
                prefs.saveHasUnsavedEdits(activePresetId == null, synchronous = false)
                activePresetId
            } else {
                prefs.saveHasUnsavedEdits(true, synchronous = false)
                prefs.loadActivePresetId()
            }

            val service = activeInstance
            if (service != null) {
                service.currentState = state
                service.scheduleDspApply(immediate = true)
                service.publishStatus()
            } else if (ensureServiceRunning && state.eqEnabled) {
                start(appContext, initialState = state)
            }

            _autoAppliedPresetEvent.value = AutoAppliedPresetEvent(
                presetId = resolvedPresetId,
                eqState = state,
                deviceKey = _connectedDevice.value.key,
                timestampMs = System.currentTimeMillis(),
            )
            notifyUiChanged()
            EqTileService.requestTileUpdate(appContext)
        }

        /**
         * Zero-IPC in-process state push with throttled DSP binder application.
         * Set [updateNotif] true for discrete user actions (mode/reset/power) to sync status,
         * tile, and Android Auto screens without posting any notification updates.
         */
        fun pushLiveState(state: EqState, immediate: Boolean = false, updateNotif: Boolean = false) {
            liveStateSnapshot = state
            val service = activeInstance
            if (service != null) {
                service.currentState = state
                service.scheduleDspApply(immediate = immediate)
                if (updateNotif) {
                    service.publishStatus()
                }
            }
            if (updateNotif) {
                notifyUiChanged()
            }
        }
    }
}

data class AutoAppliedPresetEvent(
    val presetId: String?,
    val eqState: EqState,
    val deviceKey: String,
    val timestampMs: Long,
)

