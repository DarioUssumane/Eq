package com.example.audio

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.core.content.ContextCompat
import com.example.model.AudioDeviceKind
import com.example.model.ConnectedAudioDevice
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale

/**
 * Monitors active audio output routing (Bluetooth with friendly name, Wired headphones,
 * USB Audio, or Built-in Speaker) using Android's native [AudioDeviceCallback].
 */
class AudioOutputMonitor(
    context: Context,
    private val onDeviceChanged: ((ConnectedAudioDevice) -> Unit)? = null,
) {
    private val appContext = context.applicationContext
    private val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val mainHandler = Handler(Looper.getMainLooper())

    private val _activeDevice = MutableStateFlow(ConnectedAudioDevice.PhoneSpeaker)
    val activeDevice: StateFlow<ConnectedAudioDevice> = _activeDevice.asStateFlow()

    @Volatile
    private var isStarted = false

    private val deviceCallback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>?) {
            refreshNow()
        }

        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>?) {
            refreshNow()
        }
    }

    fun start() {
        if (isStarted) {
            refreshNow()
            return
        }
        isStarted = true
        runCatching {
            audioManager.registerAudioDeviceCallback(deviceCallback, mainHandler)
        }
        refreshNow(forceNotify = false)
    }

    fun stop() {
        if (!isStarted) return
        isStarted = false
        runCatching {
            audioManager.unregisterAudioDeviceCallback(deviceCallback)
        }
    }

    fun refreshNow(forceNotify: Boolean = false): ConnectedAudioDevice {
        val detected = queryActiveOutputDevice(appContext, audioManager)
        val previous = _activeDevice.value
        _activeDevice.value = detected
        if (forceNotify || detected.key != previous.key || detected.name != previous.name) {
            if (detected.key != previous.key) {
                onDeviceChanged?.invoke(detected)
            }
        }
        return detected
    }

    companion object {
        fun queryActiveOutputDevice(context: Context, audioManager: AudioManager): ConnectedAudioDevice {
            val outputs = runCatching {
                audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
            }.getOrNull().orEmpty()

            if (outputs.isEmpty()) return ConnectedAudioDevice.PhoneSpeaker

            val best = outputs
                .filter { it.isSink && devicePriority(it.type) > 0 }
                .maxByOrNull { devicePriority(it.type) }
                ?: return ConnectedAudioDevice.PhoneSpeaker

            val kind = mapDeviceKind(best.type)
            val rawProductName = best.productName?.toString()?.trim().orEmpty()
            val cleanedProductName = rawProductName.takeUnless { isGenericModelName(it, kind) }.orEmpty()

            val displayName = when (kind) {
                AudioDeviceKind.BLUETOOTH -> {
                    val resolvedBt = cleanedProductName
                        .ifBlank { resolveBluetoothNameFallback(context, best) }
                        .ifBlank { "Audio Device" }
                    resolvedBt
                }
                AudioDeviceKind.WIRED -> cleanedProductName.ifBlank {
                    when (best.type) {
                        AudioDeviceInfo.TYPE_WIRED_HEADSET -> "Headset"
                        AudioDeviceInfo.TYPE_WIRED_HEADPHONES -> "Headphones"
                        AudioDeviceInfo.TYPE_HDMI,
                        AudioDeviceInfo.TYPE_HDMI_ARC,
                        AudioDeviceInfo.TYPE_AUX_LINE,
                        -> "Line / HDMI"
                        else -> "Headphones"
                    }
                }
                AudioDeviceKind.USB -> cleanedProductName.ifBlank { "USB Audio" }
                AudioDeviceKind.ANDROID_AUTO -> cleanedProductName.ifBlank { "Android Auto" }
                AudioDeviceKind.SPEAKER -> "Phone Speaker"
            }

            val deviceKey = buildStableKey(best, kind, displayName)
            return ConnectedAudioDevice(
                key = deviceKey,
                kind = kind,
                name = displayName,
            )
        }

        private fun devicePriority(type: Int): Int {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                when (type) {
                    AudioDeviceInfo.TYPE_BLE_HEADSET -> return 110
                    AudioDeviceInfo.TYPE_BLE_SPEAKER -> return 105
                }
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                type == AudioDeviceInfo.TYPE_BLE_BROADCAST
            ) {
                return 100
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P &&
                type == AudioDeviceInfo.TYPE_HEARING_AID
            ) {
                return 98
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
                type == AudioDeviceInfo.TYPE_USB_HEADSET
            ) {
                return 82
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                type == AudioDeviceInfo.TYPE_HDMI_EARC
            ) {
                return 60
            }
            return when (type) {
                AudioDeviceInfo.TYPE_BLUETOOTH_A2DP -> 95
                AudioDeviceInfo.TYPE_BLUETOOTH_SCO -> 90
                AudioDeviceInfo.TYPE_WIRED_HEADSET -> 88
                AudioDeviceInfo.TYPE_WIRED_HEADPHONES -> 86
                AudioDeviceInfo.TYPE_USB_DEVICE -> 80
                AudioDeviceInfo.TYPE_USB_ACCESSORY -> 78
                AudioDeviceInfo.TYPE_REMOTE_SUBMIX -> 70
                AudioDeviceInfo.TYPE_LINE_DIGITAL,
                AudioDeviceInfo.TYPE_LINE_ANALOG,
                AudioDeviceInfo.TYPE_AUX_LINE,
                AudioDeviceInfo.TYPE_HDMI_ARC,
                AudioDeviceInfo.TYPE_HDMI,
                -> 60
                AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> 10
                else -> 0
            }
        }

        private fun mapDeviceKind(type: Int): AudioDeviceKind {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                if (type == AudioDeviceInfo.TYPE_BLE_HEADSET ||
                    type == AudioDeviceInfo.TYPE_BLE_SPEAKER
                ) return AudioDeviceKind.BLUETOOTH
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                type == AudioDeviceInfo.TYPE_BLE_BROADCAST
            ) return AudioDeviceKind.BLUETOOTH
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P &&
                type == AudioDeviceInfo.TYPE_HEARING_AID
            ) return AudioDeviceKind.BLUETOOTH
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
                type == AudioDeviceInfo.TYPE_USB_HEADSET
            ) return AudioDeviceKind.USB
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                type == AudioDeviceInfo.TYPE_HDMI_EARC
            ) return AudioDeviceKind.WIRED

            return when (type) {
                AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
                AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
                -> AudioDeviceKind.BLUETOOTH
                AudioDeviceInfo.TYPE_WIRED_HEADSET,
                AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
                AudioDeviceInfo.TYPE_LINE_DIGITAL,
                AudioDeviceInfo.TYPE_LINE_ANALOG,
                AudioDeviceInfo.TYPE_AUX_LINE,
                AudioDeviceInfo.TYPE_HDMI_ARC,
                AudioDeviceInfo.TYPE_HDMI,
                -> AudioDeviceKind.WIRED
                AudioDeviceInfo.TYPE_USB_DEVICE,
                AudioDeviceInfo.TYPE_USB_ACCESSORY,
                -> AudioDeviceKind.USB
                AudioDeviceInfo.TYPE_REMOTE_SUBMIX -> AudioDeviceKind.ANDROID_AUTO
                else -> AudioDeviceKind.SPEAKER
            }
        }

        private fun buildStableKey(
            device: AudioDeviceInfo,
            kind: AudioDeviceKind,
            displayName: String,
        ): String {
            if (kind == AudioDeviceKind.SPEAKER) return ConnectedAudioDevice.PhoneSpeaker.key

            val address = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                runCatching { device.address?.trim().orEmpty() }.getOrDefault("")
            } else {
                ""
            }
            val prefix = when (kind) {
                AudioDeviceKind.BLUETOOTH -> "bt"
                AudioDeviceKind.WIRED -> "wired"
                AudioDeviceKind.USB -> "usb"
                AudioDeviceKind.ANDROID_AUTO -> "auto"
                AudioDeviceKind.SPEAKER -> "speaker"
            }
            val normalizedAddr = address.takeIf { it.isNotBlank() && it != "00:00:00:00:00:00" }
            val normalizedName = displayName.lowercase(Locale.ROOT).replace(Regex("\\s+"), "_")
            return if (normalizedAddr != null && kind == AudioDeviceKind.BLUETOOTH) {
                "$prefix:${normalizedAddr.lowercase(Locale.ROOT)}"
            } else {
                "$prefix:$normalizedName"
            }
        }

        private fun isGenericModelName(name: String, kind: AudioDeviceKind): Boolean {
            if (name.isBlank()) return true
            val lower = name.lowercase(Locale.ROOT)
            if (kind == AudioDeviceKind.SPEAKER) return true
            val modelLower = Build.MODEL.orEmpty().lowercase(Locale.ROOT)
            if (modelLower.isNotBlank() && lower == modelLower) return true
            return lower in GENERIC_NAMES
        }

        private fun resolveBluetoothNameFallback(
            context: Context,
            device: AudioDeviceInfo,
        ): String {
            val hasBtPermission = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.BLUETOOTH_CONNECT,
                ) == PackageManager.PERMISSION_GRANTED
            } else {
                true
            }
            if (!hasBtPermission) return ""

            return runCatching {
                val manager = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
                val adapter: BluetoothAdapter = manager?.adapter ?: return ""
                val address = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    device.address?.trim().orEmpty()
                } else {
                    ""
                }
                val bonded: Set<BluetoothDevice> = adapter.bondedDevices.orEmpty()
                if (address.isNotBlank()) {
                    bonded.firstOrNull { it.address.equals(address, ignoreCase = true) }
                        ?.name
                        ?.trim()
                        ?.takeIf { it.isNotBlank() }
                        ?.let { return it }
                }
                val isA2dpConnected = adapter.getProfileConnectionState(BluetoothProfile.A2DP) ==
                    BluetoothProfile.STATE_CONNECTED
                if (isA2dpConnected) {
                    bonded.firstOrNull { bt ->
                        runCatching {
                            val method = bt.javaClass.getMethod("isConnected")
                            method.invoke(bt) as? Boolean == true
                        }.getOrDefault(false)
                    }?.name?.trim()?.takeIf { it.isNotBlank() } ?: ""
                } else {
                    ""
                }
            }.getOrDefault("")
        }

        private val GENERIC_NAMES = setOf(
            "unknown",
            "audio",
            "audio device",
            "bluetooth",
            "headset",
            "speaker",
            "built-in speaker",
            "android",
            "remote submix",
            "r_submix",
        )
    }
}
