package com.example.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.database.ContentObserver
import android.media.AudioManager
import android.media.audiofx.DynamicsProcessing
import android.media.audiofx.Equalizer
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R
import com.example.data.EqPreferences
import com.example.model.BAND_COUNT
import com.example.model.BlendSource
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
 * Foreground service applying Bandcraft's 10-band EQ system-wide on audio session 0.
 * Uses DynamicsProcessing (post-EQ + soft limiter) on API 28+, falling back to legacy Equalizer(0, 0).
 * Monitors STREAM_MUSIC hardware volume in real time for Dual EQ volume-driven interpolation.
 */
class GlobalEqService : Service() {

    private lateinit var prefs: EqPreferences
    private lateinit var audioManager: AudioManager
    private val mainHandler = Handler(Looper.getMainLooper())

    private var dynamicsProcessing: DynamicsProcessing? = null
    private var legacyEqualizer: Equalizer? = null
    private var activeEngineName: String = "Standby"
    private var currentState: EqState = EqState()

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

    override fun onCreate() {
        super.onCreate()
        prefs = EqPreferences(this)
        audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        currentState = prefs.load()
        createNotificationChannel()
        attachAudioEffect()
        registerVolumeListeners()
        updateDeviceVolumeFlow()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopForegroundAndSelf()
                return START_NOT_STICKY
            }
            ACTION_TOGGLE_ENABLED -> {
                currentState = prefs.load().copy(eqEnabled = !currentState.eqEnabled)
                prefs.saveEnabledOnly(currentState.eqEnabled)
                applyEqToEngine()
                publishStatus()
                updateNotification()
                return START_STICKY
            }
            ACTION_UPDATE_STATE -> {
                currentState = prefs.load()
                applyEqToEngine()
                publishStatus()
                updateNotification()
                return START_STICKY
            }
        }

        currentState = prefs.load()
        startForegroundSafely()
        applyEqToEngine()
        publishStatus()
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        unregisterVolumeListeners()
        releaseAudioEffect()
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
        }.onFailure { err ->
            _status.value = _status.value.copy(errorMessage = err.message)
        }
    }

    private fun stopForegroundAndSelf() {
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun attachAudioEffect() {
        releaseAudioEffect()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val attachedDp = runCatching {
                val config = DynamicsProcessing.Config.Builder(
                    DynamicsProcessing.VARIANT_FAVOR_FREQUENCY_RESOLUTION,
                    2,
                    false,
                    0,
                    false,
                    0,
                    true,
                    BAND_COUNT,
                    true,
                ).build()
                val dp = DynamicsProcessing(0, 0, config)
                val upperCutoffs = computeUpperCutoffFrequencies(DEFAULT_BAND_FREQUENCIES)
                val postEq = dp.getPostEqByChannelIndex(0)
                for (i in 0 until BAND_COUNT) {
                    val band = postEq.getBand(i)
                    band.isEnabled = true
                    band.cutoffFrequency = upperCutoffs[i]
                    band.gain = 0f
                    dp.setPostEqBandAllChannelsTo(i, band)
                }
                val limiter = DynamicsProcessing.Limiter(
                    true,
                    true,
                    0,
                    2.0f,
                    100.0f,
                    12.0f,
                    -1.0f,
                    0.0f,
                )
                dp.setLimiterAllChannelsTo(limiter)
                dp.enabled = currentState.eqEnabled
                dynamicsProcessing = dp
                activeEngineName = "DynamicsProcessing"
                true
            }.getOrDefault(false)

            if (attachedDp) return
        }

        // Graceful fallback to legacy Equalizer(0, 0)
        runCatching {
            val eq = Equalizer(0, 0)
            eq.enabled = currentState.eqEnabled
            legacyEqualizer = eq
            activeEngineName = "Equalizer"
        }.onFailure { err ->
            activeEngineName = "Preview Only"
            _status.value = _status.value.copy(errorMessage = err.localizedMessage)
        }
    }

    private fun releaseAudioEffect() {
        runCatching { dynamicsProcessing?.release() }
        dynamicsProcessing = null
        runCatching { legacyEqualizer?.release() }
        legacyEqualizer = null
    }

    private fun onHardwareVolumeChanged() {
        val ratio = updateDeviceVolumeFlow()
        if (currentState.dualMode && currentState.blendSource == BlendSource.VOLUME) {
            currentState = currentState.copy(eqBlend = ratio)
            applyEqToEngine(blendOverride = ratio)
        }
    }

    private fun updateDeviceVolumeFlow(): Float {
        val max = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        val current = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC).coerceIn(0, max)
        _deviceVolumeStep.value = current
        _deviceVolumeMax.value = max
        return current.toFloat() / max.toFloat()
    }

    private fun applyEqToEngine(blendOverride: Float? = null) {
        val gains = currentState.effectiveGains(blendOverride)
        val enabled = currentState.eqEnabled

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val dp = dynamicsProcessing
            if (dp != null) {
                runCatching {
                    val upperCutoffs = computeUpperCutoffFrequencies(DEFAULT_BAND_FREQUENCIES)
                    val postEq = dp.getPostEqByChannelIndex(0)
                    for (i in 0 until BAND_COUNT) {
                        val band = postEq.getBand(i)
                        band.isEnabled = true
                        band.cutoffFrequency = upperCutoffs[i]
                        band.gain = if (enabled) gains[i] else 0f
                        dp.setPostEqBandAllChannelsTo(i, band)
                    }
                    dp.enabled = enabled
                }
                return
            }
        }

        val eq = legacyEqualizer ?: return
        runCatching {
            val bandCount = eq.numberOfBands.toInt().coerceAtLeast(0)
            val range = eq.bandLevelRange
            val minMb = range[0].toInt()
            val maxMb = range[1].toInt()
            for (b in 0 until bandCount) {
                val centerHz = (eq.getCenterFreq(b.toShort()) / 1000f).coerceAtLeast(20f)
                val gainDb = sampleLogInterpolatedGain(centerHz, gains)
                val mb = (gainDb * 100f).toInt().coerceIn(minMb, maxMb)
                eq.setBandLevel(b.toShort(), (if (enabled) mb else 0).toShort())
            }
            eq.enabled = enabled
        }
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
            contentResolver.registerContentObserver(
                Settings.System.CONTENT_URI,
                true,
                volumeContentObserver,
            )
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

    private fun publishStatus() {
        _status.value = ServiceStatus(
            running = true,
            engineName = activeEngineName,
            enabled = currentState.eqEnabled,
            notificationsAllowed = areNotificationsAllowed(this),
            errorMessage = null,
        )
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.notif_channel_name),
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = getString(R.string.notif_channel_desc)
                setShowBadge(false)
            }
            val nm = getSystemService(NotificationManager::class.java)
            nm?.createNotificationChannel(channel)
        }
    }

    private fun updateNotification() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
        nm?.notify(NOTIFICATION_ID, buildNotification())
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

        val toggleIntent = Intent(this, GlobalEqService::class.java).apply {
            action = ACTION_TOGGLE_ENABLED
        }
        val togglePending = PendingIntent.getService(
            this,
            1,
            toggleIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val stopIntent = Intent(this, GlobalEqService::class.java).apply {
            action = ACTION_STOP
        }
        val stopPending = PendingIntent.getService(
            this,
            2,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val isEnabled = currentState.eqEnabled
        val title = getString(if (isEnabled) R.string.notif_title_active else R.string.notif_title_bypassed)
        val modeSummary = if (currentState.dualMode) {
            "Dual EQ · ${currentState.eq1Percent()}% / ${currentState.eq2Percent()}% · $activeEngineName"
        } else {
            val activeCount = currentState.eq1Gains.count { abs(it) >= 0.05f }
            val bandLabel = if (activeCount == 0) "Flat" else "$activeCount bands adjusted"
            "10-Band EQ · $bandLabel · $activeEngineName"
        }

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_bandcraft)
            .setContentTitle(title)
            .setContentText(modeSummary)
            .setContentIntent(openPending)
            .setOngoing(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .addAction(
                0,
                getString(if (isEnabled) R.string.notif_action_bypass else R.string.notif_action_enable),
                togglePending,
            )
            .addAction(0, getString(R.string.notif_action_stop), stopPending)
            .build()
    }

    companion object {
        const val CHANNEL_ID = "bandcraft_global_eq_channel"
        const val NOTIFICATION_ID = 1042
        const val ACTION_START = "com.example.bandcraft.ACTION_START"
        const val ACTION_STOP = "com.example.bandcraft.ACTION_STOP"
        const val ACTION_TOGGLE_ENABLED = "com.example.bandcraft.ACTION_TOGGLE_ENABLED"
        const val ACTION_UPDATE_STATE = "com.example.bandcraft.ACTION_UPDATE_STATE"
        private const val ACTION_VOLUME_CHANGED = "android.media.VOLUME_CHANGED_ACTION"
        private const val EXTRA_VOLUME_STREAM_TYPE = "android.media.EXTRA_VOLUME_STREAM_TYPE"

        private val _status = MutableStateFlow(ServiceStatus())
        val status: StateFlow<ServiceStatus> = _status.asStateFlow()

        private val _deviceVolumeStep = MutableStateFlow(10)
        val deviceVolumeStep: StateFlow<Int> = _deviceVolumeStep.asStateFlow()

        private val _deviceVolumeMax = MutableStateFlow(15)
        val deviceVolumeMax: StateFlow<Int> = _deviceVolumeMax.asStateFlow()

        fun areNotificationsAllowed(context: Context): Boolean =
            NotificationManagerCompat.from(context).areNotificationsEnabled()

        fun start(context: Context) {
            val intent = Intent(context, GlobalEqService::class.java).apply {
                action = ACTION_START
            }
            runCatching {
                ContextCompat.startForegroundService(context, intent)
            }
        }

        fun stop(context: Context) {
            val intent = Intent(context, GlobalEqService::class.java).apply {
                action = ACTION_STOP
            }
            runCatching { context.startService(intent) }
        }

        fun notifyStateUpdated(context: Context) {
            if (!_status.value.running) return
            val intent = Intent(context, GlobalEqService::class.java).apply {
                action = ACTION_UPDATE_STATE
            }
            runCatching { context.startService(intent) }
        }
    }
}
