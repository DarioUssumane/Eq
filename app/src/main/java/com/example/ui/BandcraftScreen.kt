package com.example.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AudioFile
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.VolumeUp
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.model.AudioSource
import com.example.model.BlendSource
import com.example.model.EqSlot
import com.example.model.formatFrequency
import com.example.model.formatTime
import com.example.ui.components.FaderBank
import com.example.ui.components.FrequencyCurveCanvas
import com.example.ui.components.StudioActionButton
import com.example.ui.components.StudioLedDot
import com.example.ui.components.StudioSegmentedToggle
import com.example.ui.components.StudioSlider
import com.example.ui.theme.DmSansFontFamily
import com.example.ui.theme.IbmPlexMonoFontFamily
import com.example.ui.theme.StudioAmber
import com.example.ui.theme.StudioAmberBright
import com.example.ui.theme.StudioBorder
import com.example.ui.theme.StudioBorderStrong
import com.example.ui.theme.StudioBypassSlate
import com.example.ui.theme.StudioCanvas
import com.example.ui.theme.StudioChassis
import com.example.ui.theme.StudioCyan
import com.example.ui.theme.StudioCyanBright
import com.example.ui.theme.StudioGreenLive
import com.example.ui.theme.StudioSurface
import com.example.ui.theme.StudioSurfaceRaised
import com.example.ui.theme.StudioText
import com.example.ui.theme.StudioTextDim
import com.example.ui.theme.StudioTextMuted
import com.example.ui.theme.StudioTextPrimary
import kotlin.math.ln

@Composable
fun BandcraftScreen(
    uiState: BandcraftUiState,
    onToggleDualMode: (Boolean) -> Unit,
    onTogglePower: () -> Unit,
    onTogglePlayStop: () -> Unit,
    onPickAudioFile: () -> Unit,
    onSelectSource: (AudioSource) -> Unit,
    onSineFreqNormChange: (Float) -> Unit,
    onSeekFileNorm: (Float) -> Unit,
    onToggleFileLoop: () -> Unit,
    onSelectBlendSource: (BlendSource) -> Unit,
    onBlendChange: (Float) -> Unit,
    onSelectSlot: (EqSlot) -> Unit,
    onCopySlot: () -> Unit,
    onResetActiveSlot: () -> Unit,
    onBandGainChange: (Int, Float) -> Unit,
    onBandReset: (Int) -> Unit,
    onBandMuteToggle: (Int) -> Unit,
    onToggleService: () -> Unit,
    onRequestNotifications: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val eq = uiState.eq
    val scrollState = rememberScrollState()

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colors = listOf(Color(0xFF101318), StudioCanvas, StudioCanvas)
                )
            )
            .windowInsetsPadding(WindowInsets.safeDrawing),
        contentAlignment = Alignment.TopCenter,
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 860.dp)
                .verticalScroll(scrollState)
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // 1. Studio Header
            StudioHeader(
                dualMode = eq.dualMode,
                eqEnabled = eq.eqEnabled,
                onToggleDualMode = onToggleDualMode,
                onTogglePower = onTogglePower,
            )

            // 2. Source & Dual Blend Panel
            SourceAndBlendPanel(
                uiState = uiState,
                onTogglePlayStop = onTogglePlayStop,
                onPickAudioFile = onPickAudioFile,
                onSelectSource = onSelectSource,
                onSineFreqNormChange = onSineFreqNormChange,
                onSeekFileNorm = onSeekFileNorm,
                onToggleFileLoop = onToggleFileLoop,
                onSelectBlendSource = onSelectBlendSource,
                onBlendChange = onBlendChange,
            )

            // 3. Interactive Frequency Curve Canvas with Live FFT Spectrum
            FrequencyCurveCanvas(
                state = eq,
                spectrumBins = uiState.spectrumBins,
                sampleRate = uiState.sampleRate,
                onBandGainChange = onBandGainChange,
                onBandReset = onBandReset,
                height = 248.dp,
            )

            // 4. Dual EQ Slot Switcher (shown only in Dual EQ mode)
            AnimatedVisibility(
                visible = eq.dualMode,
                enter = fadeIn() + expandVertically(),
                exit = fadeOut() + shrinkVertically(),
            ) {
                DualSlotBar(
                    activeSlot = eq.activeSlot,
                    onSelectSlot = onSelectSlot,
                    onCopySlot = onCopySlot,
                    onResetActiveSlot = onResetActiveSlot,
                )
            }

            // 5. Recessed Aluminum-Style 10-Band Vertical Fader Bank
            FaderBank(
                state = eq,
                onBandGainChange = onBandGainChange,
                onBandReset = onBandReset,
                onBandMuteToggle = onBandMuteToggle,
            )

            // 6. Native Service Status Footer
            StudioFooter(
                uiState = uiState,
                onToggleService = onToggleService,
                onRequestNotifications = onRequestNotifications,
                onResetFlat = onResetActiveSlot,
            )

            Spacer(Modifier.height(6.dp))
        }
    }
}

@Composable
private fun StudioHeader(
    dualMode: Boolean,
    eqEnabled: Boolean,
    onToggleDualMode: (Boolean) -> Unit,
    onTogglePower: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // Brand wordmark
        Row(
            modifier = Modifier.weight(1f).padding(end = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(7.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(28.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(StudioSurfaceRaised)
                    .border(1.dp, StudioBorderStrong, RoundedCornerShape(8.dp)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Rounded.GraphicEq,
                    contentDescription = null,
                    tint = if (eqEnabled) StudioAmber else StudioBypassSlate,
                    modifier = Modifier.size(16.dp),
                )
            }
            Text(
                text = stringResource(R.string.app_name),
                fontFamily = DmSansFontFamily,
                fontSize = 17.sp,
                fontWeight = FontWeight.Bold,
                color = StudioTextPrimary,
                letterSpacing = (-0.4).sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }

        // Mode toggle + power button
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            StudioSegmentedToggle(
                options = listOf(stringResource(R.string.mode_single_eq), stringResource(R.string.mode_dual_eq)),
                selectedIndex = if (dualMode) 1 else 0,
                onSelect = { onToggleDualMode(it == 1) },
                activeColor = if (dualMode) StudioCyanBright else StudioAmber,
                testTagPrefix = "eq_mode",
            )

            StudioActionButton(
                label = stringResource(if (eqEnabled) R.string.eq_on else R.string.eq_off),
                icon = Icons.Rounded.PowerSettingsNew,
                onClick = onTogglePower,
                isActive = eqEnabled,
                accentColor = StudioAmber,
                filledWhenActive = true,
                testTagName = "eq_power_button",
            )
        }
    }
}

@Composable
private fun SourceAndBlendPanel(
    uiState: BandcraftUiState,
    onTogglePlayStop: () -> Unit,
    onPickAudioFile: () -> Unit,
    onSelectSource: (AudioSource) -> Unit,
    onSineFreqNormChange: (Float) -> Unit,
    onSeekFileNorm: (Float) -> Unit,
    onToggleFileLoop: () -> Unit,
    onSelectBlendSource: (BlendSource) -> Unit,
    onBlendChange: (Float) -> Unit,
) {
    val eq = uiState.eq
    val shape = RoundedCornerShape(14.dp)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(StudioChassis)
            .border(1.dp, StudioBorder, shape)
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        // Primary playback row
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            StudioActionButton(
                label = stringResource(if (uiState.isPlaying) R.string.stop else R.string.play),
                icon = if (uiState.isPlaying) Icons.Rounded.Stop else Icons.Rounded.PlayArrow,
                onClick = onTogglePlayStop,
                isActive = uiState.isPlaying,
                accentColor = StudioAmber,
                filledWhenActive = true,
                testTagName = "play_stop_button",
                modifier = Modifier.weight(1f),
            )

            StudioActionButton(
                label = stringResource(R.string.your_music),
                icon = Icons.Rounded.AudioFile,
                onClick = onPickAudioFile,
                isActive = uiState.source == AudioSource.FILE,
                accentColor = StudioCyan,
                testTagName = "pick_audio_button",
                modifier = Modifier.weight(1f),
            )
        }

        // Scrollable segmented sample switcher
        val sampleSources = listOf(AudioSource.DEMO, AudioSource.PINK, AudioSource.WHITE, AudioSource.SINE)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            sampleSources.forEach { src ->
                val active = uiState.source == src
                Box(
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .height(32.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(if (active) StudioSurfaceRaised else StudioSurface)
                        .border(
                            1.dp,
                            if (active) StudioAmber.copy(alpha = 0.65f) else StudioBorder,
                            RoundedCornerShape(8.dp),
                        )
                        .clickable { onSelectSource(src) }
                        .padding(horizontal = 12.dp)
                        .testTag("source_${src.name.lowercase()}"),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = src.label,
                        fontFamily = DmSansFontFamily,
                        fontSize = 11.5.sp,
                        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                        color = if (active) StudioAmberBright else StudioTextMuted,
                        maxLines = 1,
                    )
                }
            }
        }

        // File error message if unsupported format
        uiState.fileError?.let { err ->
            Text(
                text = err,
                fontFamily = DmSansFontFamily,
                fontSize = 11.5.sp,
                color = Color(0xFFF87171),
                modifier = Modifier.padding(horizontal = 2.dp),
            )
        }

        // Local file seek timeline + loop toggle
        AnimatedVisibility(visible = uiState.source == AudioSource.FILE && uiState.fileName != null) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = uiState.fileName.orEmpty(),
                        fontFamily = DmSansFontFamily,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        color = StudioText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = "${formatTime(uiState.filePositionSec)} / ${formatTime(uiState.fileDurationSec)}",
                        fontFamily = IbmPlexMonoFontFamily,
                        fontSize = 10.5.sp,
                        color = StudioTextMuted,
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    val progress = if (uiState.fileDurationSec > 0.0) {
                        (uiState.filePositionSec / uiState.fileDurationSec).toFloat().coerceIn(0f, 1f)
                    } else 0f
                    StudioSlider(
                        value = progress,
                        onValueChange = onSeekFileNorm,
                        accentColor = StudioCyan,
                        testTagName = "file_seek_slider",
                        accessibilityLabel = "Audio file seek position",
                        modifier = Modifier.weight(1f),
                    )
                    StudioActionButton(
                        label = stringResource(R.string.loop),
                        icon = Icons.Rounded.Repeat,
                        onClick = onToggleFileLoop,
                        isActive = uiState.fileLoop,
                        accentColor = StudioCyan,
                        testTagName = "file_loop_button",
                    )
                }
            }
        }

        // Logarithmic sine frequency slider (20 Hz .. 20 kHz)
        AnimatedVisibility(visible = uiState.source == AudioSource.SINE) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = "Test Tone Frequency",
                        fontFamily = DmSansFontFamily,
                        fontSize = 11.5.sp,
                        color = StudioTextMuted,
                    )
                    Text(
                        text = formatFrequency(uiState.sineFreqHz),
                        fontFamily = IbmPlexMonoFontFamily,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Medium,
                        color = StudioAmberBright,
                    )
                }
                val norm = (ln(uiState.sineFreqHz.toDouble().coerceIn(20.0, 20000.0) / 20.0) / ln(1000.0))
                    .toFloat()
                    .coerceIn(0f, 1f)
                StudioSlider(
                    value = norm,
                    onValueChange = onSineFreqNormChange,
                    accentColor = StudioAmber,
                    testTagName = "sine_freq_slider",
                    accessibilityLabel = "Test tone frequency slider",
                )
            }
        }

        // Dual EQ blend control bar
        AnimatedVisibility(
            visible = eq.dualMode,
            enter = fadeIn() + expandVertically(),
            exit = fadeOut() + shrinkVertically(),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(StudioSurface)
                    .border(1.dp, StudioBorder, RoundedCornerShape(10.dp))
                    .padding(horizontal = 10.dp, vertical = 9.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    StudioSegmentedToggle(
                        options = listOf(
                            stringResource(R.string.blend_test_slider),
                            stringResource(R.string.blend_phone_volume),
                        ),
                        selectedIndex = if (eq.blendSource == BlendSource.VOLUME) 1 else 0,
                        onSelect = { onSelectBlendSource(if (it == 1) BlendSource.VOLUME else BlendSource.TEST) },
                        activeColor = if (eq.blendSource == BlendSource.VOLUME) StudioCyanBright else StudioAmber,
                        testTagPrefix = "blend_source",
                    )

                    if (eq.blendSource == BlendSource.VOLUME) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.VolumeUp,
                                contentDescription = null,
                                tint = StudioCyan,
                                modifier = Modifier.size(14.dp),
                            )
                            Text(
                                text = "${uiState.deviceVolumeStep}/${uiState.deviceVolumeMax}",
                                fontFamily = IbmPlexMonoFontFamily,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Medium,
                                color = StudioText,
                            )
                        }
                    }
                }

                StudioSlider(
                    value = eq.eqBlend,
                    onValueChange = onBlendChange,
                    isDualBlend = true,
                    testTagName = "dual_blend_slider",
                    accessibilityLabel = "Blend slider between EQ 1 and EQ 2",
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = "EQ 1  ${eq.eq1Percent()}%",
                        fontFamily = IbmPlexMonoFontFamily,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = StudioCyanBright,
                    )
                    Text(
                        text = "${eq.eq2Percent()}%  EQ 2",
                        fontFamily = IbmPlexMonoFontFamily,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = StudioAmberBright,
                    )
                }
            }
        }
    }
}

@Composable
private fun DualSlotBar(
    activeSlot: EqSlot,
    onSelectSlot: (EqSlot) -> Unit,
    onCopySlot: () -> Unit,
    onResetActiveSlot: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            SlotSelectorChip(
                label = stringResource(R.string.eq1_label),
                selected = activeSlot == EqSlot.EQ1,
                accentColor = StudioCyan,
                onClick = { onSelectSlot(EqSlot.EQ1) },
                testTagName = "slot_eq1_button",
                modifier = Modifier.weight(1f),
            )
            SlotSelectorChip(
                label = stringResource(R.string.eq2_label),
                selected = activeSlot == EqSlot.EQ2,
                accentColor = StudioAmber,
                onClick = { onSelectSlot(EqSlot.EQ2) },
                testTagName = "slot_eq2_button",
                modifier = Modifier.weight(1f),
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            StudioActionButton(
                label = stringResource(if (activeSlot == EqSlot.EQ1) R.string.copy_to_eq2 else R.string.copy_to_eq1),
                icon = Icons.Rounded.ContentCopy,
                onClick = onCopySlot,
                testTagName = "copy_slot_button",
                modifier = Modifier.weight(1f),
            )
            StudioActionButton(
                label = stringResource(if (activeSlot == EqSlot.EQ1) R.string.reset_eq1 else R.string.reset_eq2),
                icon = Icons.Rounded.RestartAlt,
                onClick = onResetActiveSlot,
                testTagName = "reset_slot_button",
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun SlotSelectorChip(
    label: String,
    selected: Boolean,
    accentColor: Color,
    onClick: () -> Unit,
    testTagName: String,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(10.dp)
    Row(
        modifier = modifier
            .minimumInteractiveComponentSize()
            .height(38.dp)
            .clip(shape)
            .background(if (selected) accentColor.copy(alpha = 0.14f) else StudioChassis)
            .border(1.dp, if (selected) accentColor else StudioBorder, shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp)
            .testTag(testTagName),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        StudioLedDot(color = if (selected) accentColor else StudioBypassSlate)
        Spacer(Modifier.width(7.dp))
        Text(
            text = label,
            fontFamily = DmSansFontFamily,
            fontSize = 11.5.sp,
            fontWeight = FontWeight.SemiBold,
            color = if (selected) accentColor else StudioTextMuted,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun StudioFooter(
    uiState: BandcraftUiState,
    onToggleService: () -> Unit,
    onRequestNotifications: () -> Unit,
    onResetFlat: () -> Unit,
) {
    val status = uiState.serviceStatus
    val eq = uiState.eq
    val shape = RoundedCornerShape(12.dp)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(StudioChassis)
            .border(1.dp, StudioBorder, shape)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.weight(1f),
            ) {
                StudioLedDot(
                    color = when {
                        status.running && eq.eqEnabled -> StudioGreenLive
                        status.running -> StudioAmber
                        else -> StudioBypassSlate
                    },
                    sizeDp = 8,
                )
                Column {
                    Text(
                        text = if (status.running) status.engineName else "Service Stopped",
                        fontFamily = IbmPlexMonoFontFamily,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                        color = StudioText,
                        maxLines = 1,
                    )
                    Text(
                        text = when {
                            status.running && eq.eqEnabled -> "Global session active"
                            status.running -> "Bypassed in background"
                            else -> "In-app DSP preview only"
                        },
                        fontFamily = DmSansFontFamily,
                        fontSize = 10.5.sp,
                        color = StudioTextDim,
                        maxLines = 1,
                    )
                }
            }

            StudioActionButton(
                label = stringResource(if (status.running) R.string.stop_service else R.string.start_service),
                icon = null,
                onClick = onToggleService,
                isActive = status.running,
                accentColor = StudioAmber,
                testTagName = "service_toggle_button",
            )
        }

        val showNotifButton = !status.notificationsAllowed
        val showResetFlat = !eq.dualMode && eq.isSingleModified()
        if (showNotifButton || showResetFlat) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (showNotifButton) {
                    StudioActionButton(
                        label = stringResource(R.string.allow_notifications),
                        icon = Icons.Rounded.NotificationsActive,
                        onClick = onRequestNotifications,
                        accentColor = StudioCyan,
                        isActive = true,
                        testTagName = "allow_notifications_button",
                        modifier = Modifier.weight(1f),
                    )
                }
                if (showResetFlat) {
                    StudioActionButton(
                        label = stringResource(R.string.reset_flat),
                        icon = Icons.Rounded.RestartAlt,
                        onClick = onResetFlat,
                        testTagName = "reset_flat_button",
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }
}
