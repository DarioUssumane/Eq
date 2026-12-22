package com.example.audio

import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import com.example.model.AudioDeviceKind
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.pow

/**
 * Snapshot of hardware media volume measured in acoustic decibels (dB).
 */
data class VolumeDbReading(
    val step: Int,
    val maxStep: Int,
    val currentDb: Float,
    val minDb: Float,
    val maxDb: Float,
    val normalizedRatio: Float,
    val isMuted: Boolean,
) {
    fun formatLabel(): String = when {
        isMuted || step <= 0 -> "Muted"
        abs(currentDb) < 0.05f -> "0.0 dB"
        else -> "${"%.1f".format(currentDb)} dB"
    }
}

/**
 * Converts Android STREAM_MUSIC hardware volume steps to real decibels (dB) via
 * AudioManager.getStreamVolumeDb (API 28+) with a logarithmic fallback on API 24–27.
 */
object VolumeDbUtils {
    private const val FALLBACK_MIN_DB = -48f

    fun read(
        audioManager: AudioManager,
        deviceKind: AudioDeviceKind = AudioDeviceKind.SPEAKER,
    ): VolumeDbReading {
        val maxStep = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        val step = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC).coerceIn(0, maxStep)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val deviceType = deviceTypeFor(deviceKind)
            val dbAt = { index: Int -> queryDbSafe(audioManager, index, deviceType) }

            val maxDbRaw = dbAt(maxStep)
            val minDbRaw = (1..maxStep).firstNotNullOfOrNull { idx -> dbAt(idx) }

            if (maxDbRaw != null && minDbRaw != null && maxDbRaw > minDbRaw + 0.1f) {
                val curDb = if (step <= 0) {
                    minDbRaw
                } else {
                    dbAt(step) ?: fallbackDbForStep(step, maxStep, minDbRaw, maxDbRaw)
                }
                val ratio = if (step <= 0) {
                    0f
                } else {
                    ((curDb - minDbRaw) / (maxDbRaw - minDbRaw)).coerceIn(0f, 1f)
                }
                return VolumeDbReading(
                    step = step,
                    maxStep = maxStep,
                    currentDb = curDb.coerceIn(minDbRaw, maxDbRaw),
                    minDb = minDbRaw,
                    maxDb = maxDbRaw,
                    normalizedRatio = ratio,
                    isMuted = step <= 0,
                )
            }
        }

        // Smooth logarithmic dB fallback for API 24–27 or devices returning invalid dB values
        val curDb = if (step <= 0) {
            FALLBACK_MIN_DB
        } else {
            (20f * log10(step.toFloat() / maxStep.toFloat())).coerceIn(FALLBACK_MIN_DB, 0f)
        }
        val ratio = if (step <= 0) {
            0f
        } else {
            ((curDb - FALLBACK_MIN_DB) / (0f - FALLBACK_MIN_DB)).coerceIn(0f, 1f)
        }
        return VolumeDbReading(
            step = step,
            maxStep = maxStep,
            currentDb = curDb,
            minDb = FALLBACK_MIN_DB,
            maxDb = 0f,
            normalizedRatio = ratio,
            isMuted = step <= 0,
        )
    }

    /**
     * Maps a normalized dB blend ratio [0..1] back to the nearest hardware volume step.
     */
    fun stepForRatio(
        audioManager: AudioManager,
        ratio: Float,
        deviceKind: AudioDeviceKind = AudioDeviceKind.SPEAKER,
    ): Int {
        val clamped = ratio.coerceIn(0f, 1f)
        val reading = read(audioManager, deviceKind)
        val maxStep = reading.maxStep
        if (clamped <= 0.005f) return 0
        if (clamped >= 0.995f) return maxStep

        val targetDb = reading.minDb + (reading.maxDb - reading.minDb) * clamped
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val deviceType = deviceTypeFor(deviceKind)
            var bestStep = 1
            var bestDist = Float.MAX_VALUE
            var foundAny = false
            for (s in 1..maxStep) {
                val db = queryDbSafe(audioManager, s, deviceType) ?: continue
                foundAny = true
                val dist = abs(db - targetDb)
                if (dist < bestDist) {
                    bestDist = dist
                    bestStep = s
                }
            }
            if (foundAny) return bestStep
        }

        val linear = 10f.pow(targetDb / 20f).coerceIn(0f, 1f)
        return (linear * maxStep).toInt().coerceIn(0, maxStep)
    }

    private fun queryDbSafe(
        audioManager: AudioManager,
        index: Int,
        deviceType: Int,
    ): Float? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return null
        val primary = runCatching {
            audioManager.getStreamVolumeDb(AudioManager.STREAM_MUSIC, index, deviceType)
        }.getOrNull()
        if (primary != null && primary.isFinite()) return primary

        val fallback = runCatching {
            audioManager.getStreamVolumeDb(AudioManager.STREAM_MUSIC, index, AudioDeviceInfo.TYPE_BUILTIN_SPEAKER)
        }.getOrNull()
        return fallback?.takeIf { it.isFinite() }
    }

    private fun fallbackDbForStep(step: Int, maxStep: Int, minDb: Float, maxDb: Float): Float {
        val t = (step.toFloat() / maxStep.toFloat()).coerceIn(0f, 1f)
        return minDb + (maxDb - minDb) * t
    }

    private fun deviceTypeFor(kind: AudioDeviceKind): Int = when (kind) {
        AudioDeviceKind.BLUETOOTH -> AudioDeviceInfo.TYPE_BLUETOOTH_A2DP
        AudioDeviceKind.WIRED -> AudioDeviceInfo.TYPE_WIRED_HEADPHONES
        AudioDeviceKind.USB -> AudioDeviceInfo.TYPE_USB_DEVICE
        AudioDeviceKind.ANDROID_AUTO -> AudioDeviceInfo.TYPE_BLUETOOTH_A2DP
        AudioDeviceKind.SPEAKER -> AudioDeviceInfo.TYPE_BUILTIN_SPEAKER
    }
}
