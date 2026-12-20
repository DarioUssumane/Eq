package com.example

import android.Manifest
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.core.view.WindowCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.ui.BandcraftScreen
import com.example.ui.BandcraftViewModel
import com.example.ui.theme.BandcraftTheme
import com.example.ui.theme.StudioCanvas

class MainActivity : ComponentActivity() {

    private val viewModel: BandcraftViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        val barColor = StudioCanvas.toArgb()
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(barColor),
            navigationBarStyle = SystemBarStyle.dark(barColor),
        )
        super.onCreate(savedInstanceState)

        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = false
            isAppearanceLightNavigationBars = false
        }

        setContent {
            val uiState by viewModel.uiState.collectAsStateWithLifecycle()

            val notifLauncher = rememberLauncherForActivityResult(
                contract = ActivityResultContracts.RequestPermission(),
            ) {
                viewModel.refreshPermissions()
                viewModel.bootGlobalServiceOnce()
            }

            val audioPickerLauncher = rememberLauncherForActivityResult(
                contract = ActivityResultContracts.OpenDocument(),
            ) { uri ->
                if (uri != null) {
                    runCatching {
                        contentResolver.takePersistableUriPermission(
                            uri,
                            Intent.FLAG_GRANT_READ_URI_PERMISSION,
                        )
                    }
                    viewModel.loadAudioFile(uri)
                }
            }

            LaunchedEffect(Unit) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                } else {
                    viewModel.bootGlobalServiceOnce()
                }
            }

            BandcraftTheme {
                BandcraftScreen(
                    uiState = uiState,
                    onToggleDualMode = viewModel::toggleDualMode,
                    onTogglePower = viewModel::togglePower,
                    onTogglePlayStop = viewModel::togglePlayStop,
                    onPickAudioFile = {
                        audioPickerLauncher.launch(arrayOf("audio/*"))
                    },
                    onSelectSource = viewModel::selectSource,
                    onSineFreqNormChange = viewModel::setSineFrequencyNorm,
                    onSeekFileNorm = viewModel::seekFileNorm,
                    onToggleFileLoop = viewModel::toggleFileLoop,
                    onSelectBlendSource = viewModel::setBlendSource,
                    onBlendChange = viewModel::setEqBlend,
                    onSelectSlot = viewModel::selectSlot,
                    onCopySlot = viewModel::copyActiveSlotToOther,
                    onResetActiveSlot = viewModel::resetActiveSlot,
                    onBandGainChange = viewModel::setBandGain,
                    onBandReset = viewModel::resetBand,
                    onBandMuteToggle = viewModel::toggleBandMute,
                    onToggleService = viewModel::toggleGlobalService,
                    onRequestNotifications = {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                        }
                    },
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        viewModel.refreshPermissions()
        viewModel.refreshHardwareVolume()
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        val handled = super.onKeyDown(keyCode, event)
        if (keyCode == KeyEvent.KEYCODE_VOLUME_UP || keyCode == KeyEvent.KEYCODE_VOLUME_DOWN) {
            window.decorView.postDelayed({ viewModel.refreshHardwareVolume() }, 40L)
        }
        return handled
    }
}
