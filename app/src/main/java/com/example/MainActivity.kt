package com.example

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Color as AndroidColor
import android.os.Build
import android.os.Bundle
import android.view.Display
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.audio.SystemAudioVisualizer
import com.example.ui.BandcraftScreen
import com.example.ui.BandcraftViewModel
import com.example.ui.theme.BandcraftTheme
import com.example.updater.UpdaterViewModel

class MainActivity : ComponentActivity() {

    private val viewModel: BandcraftViewModel by viewModels()
    private val updaterViewModel: UpdaterViewModel by viewModels()
    private lateinit var audioVisualizer: SystemAudioVisualizer

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.auto(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.auto(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT),
        )
        super.onCreate(savedInstanceState)

        audioVisualizer = SystemAudioVisualizer(this)
        requestHighRefreshRate()

        setContent {
            val isSystemDark = isSystemInDarkTheme()
            val uiState by viewModel.uiState.collectAsStateWithLifecycle()
            val updaterState by updaterViewModel.uiState.collectAsStateWithLifecycle()
            val isAudioPlaying by audioVisualizer.isAudioPlaying.collectAsStateWithLifecycle()
            SideEffect {
                WindowCompat.getInsetsController(window, window.decorView).apply {
                    isAppearanceLightStatusBars = !isSystemDark
                    isAppearanceLightNavigationBars = !isSystemDark
                }
            }

            val permsLauncher = rememberLauncherForActivityResult(
                contract = ActivityResultContracts.RequestMultiplePermissions(),
            ) {
                viewModel.refreshPermissions()
                viewModel.bootGlobalServiceOnce()
                startVisualizerIfPermitted()
            }

            LaunchedEffect(Unit) {
                val needed = buildList {
                    if (ContextCompat.checkSelfPermission(this@MainActivity, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                        add(Manifest.permission.RECORD_AUDIO)
                    }
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                        ContextCompat.checkSelfPermission(this@MainActivity, Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED
                    ) {
                        add(Manifest.permission.BLUETOOTH_CONNECT)
                    }
                }
                if (needed.isNotEmpty()) {
                    permsLauncher.launch(needed.toTypedArray())
                } else {
                    viewModel.bootGlobalServiceOnce()
                    startVisualizerIfPermitted()
                }
                updaterViewModel.autoCheckOnceIfConfigured()
            }

            BandcraftTheme(darkTheme = isSystemDark) {
                BandcraftScreen(
                    uiState = uiState,
                    onToggleDualMode = viewModel::toggleDualMode,
                    onTogglePower = viewModel::togglePower,
                    onBlendChange = viewModel::setEqBlend,
                    onSelectSlot = viewModel::selectSlot,
                    onResetActiveSlot = viewModel::resetActiveSlot,
                    onBandGainChange = viewModel::setBandGain,
                    onBandReset = viewModel::resetBand,
                    onBandMuteToggle = viewModel::toggleBandMute,
                    onInputGainChange = viewModel::setInputGain,
                    onInputGainReset = viewModel::resetInputGain,
                    onGestureEnd = viewModel::commitGesturePersist,
                    onSavePreset = viewModel::savePreset,
                    onApplyPreset = viewModel::applyPreset,
                    onUpdatePreset = viewModel::updatePresetWithCurrent,
                    onRenamePreset = viewModel::renamePreset,
                    onDeletePreset = viewModel::deletePreset,
                    onLinkPresetToCurrentDevice = viewModel::linkPresetToCurrentDevice,
                    onUnlinkDevice = viewModel::unlinkDevice,
                    updaterState = updaterState,
                    onSaveUpdateSource = updaterViewModel::saveSourceAndCheck,
                    onCheckUpdates = { updaterViewModel.checkForUpdates(silentIfUpToDate = false) },
                    onDownloadAndInstallUpdate = updaterViewModel::downloadAndInstall,
                    onRetryInstallUpdate = updaterViewModel::launchInstall,
                    onDismissUpdateBanner = updaterViewModel::dismissBanner,
                    onClearUpdateSource = updaterViewModel::clearSource,
                    visualizerTargets = audioVisualizer.targetLevels,
                    isVisualizerPlaying = isAudioPlaying,
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        requestHighRefreshRate()
        viewModel.refreshPermissions()
        viewModel.refreshHardwareVolume()
        updaterViewModel.onHostResumed()
        startVisualizerIfPermitted()
    }

    override fun onPause() {
        viewModel.flushPendingPersist()
        audioVisualizer.stop()
        super.onPause()
    }

    override fun onStop() {
        viewModel.flushPendingPersist()
        super.onStop()
    }

    override fun onDestroy() {
        viewModel.flushPendingPersist()
        audioVisualizer.stop()
        super.onDestroy()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            requestHighRefreshRate()
        }
    }

    private fun startVisualizerIfPermitted() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            audioVisualizer.start()
        }
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        val handled = super.onKeyDown(keyCode, event)
        if (keyCode == KeyEvent.KEYCODE_VOLUME_UP || keyCode == KeyEvent.KEYCODE_VOLUME_DOWN) {
            window.decorView.postDelayed({ viewModel.refreshHardwareVolume() }, 40L)
        }
        return handled
    }

    private fun requestHighRefreshRate() {
        runCatching {
            val activeDisplay: Display? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                display
            } else {
                @Suppress("DEPRECATION")
                windowManager.defaultDisplay
            }
            activeDisplay ?: return
            val currentMode = activeDisplay.mode ?: return
            val bestMode = activeDisplay.supportedModes
                .filter {
                    it.physicalWidth == currentMode.physicalWidth &&
                        it.physicalHeight == currentMode.physicalHeight &&
                        it.refreshRate <= MAX_PREFERRED_REFRESH_HZ
                }
                .maxByOrNull { it.refreshRate }
                ?: return

            val params: WindowManager.LayoutParams = window.attributes
            if (params.preferredDisplayModeId != bestMode.modeId ||
                params.preferredRefreshRate != bestMode.refreshRate
            ) {
                params.preferredDisplayModeId = bestMode.modeId
                params.preferredRefreshRate = bestMode.refreshRate
                window.attributes = params
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) {
                window.decorView.requestedFrameRate = View.REQUESTED_FRAME_RATE_CATEGORY_HIGH
            }
        }
    }

    companion object {
        private const val MAX_PREFERRED_REFRESH_HZ = 120.5f
    }
}
