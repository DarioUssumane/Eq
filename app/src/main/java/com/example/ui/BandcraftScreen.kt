package com.example.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.model.EqPreset
import com.example.model.EqSlot
import com.example.model.PresetMode
import com.example.ui.components.AppUpdateSheet
import com.example.ui.components.AudioDeviceCard
import com.example.ui.components.DeviceLinkDialog
import com.example.ui.components.FaderBank
import com.example.ui.components.FrequencyCurveCanvas
import com.example.ui.components.PresetNameDialog
import com.example.ui.components.PresetOptionsDialog
import com.example.ui.components.PresetsPanel
import com.example.ui.components.StudioLedDot
import com.example.ui.components.StudioSlider
import com.example.ui.components.UpdateAvailableBanner
import com.example.ui.theme.DmSansFontFamily
import com.example.ui.theme.IbmPlexMonoFontFamily
import com.example.ui.theme.StudioMotion
import com.example.ui.theme.StudioTheme
import com.example.ui.theme.ambientGlassBackdrop
import com.example.ui.theme.liquidGlassSurface
import com.example.ui.theme.studioPressScale
import com.example.updater.AvailableUpdate
import com.example.updater.UpdaterUiState

@Composable
fun BandcraftScreen(
    uiState: BandcraftUiState,
    onToggleDualMode: (Boolean) -> Unit,
    onTogglePower: () -> Unit,
    onBlendChange: (Float) -> Unit,
    onSelectSlot: (EqSlot) -> Unit,
    onResetActiveSlot: () -> Unit,
    onBandGainChange: (Int, Float) -> Unit,
    onBandReset: (Int) -> Unit,
    onBandMuteToggle: (Int) -> Unit,
    onInputGainChange: (Float) -> Unit,
    onInputGainReset: () -> Unit,
    onGestureEnd: () -> Unit = {},
    onSavePreset: (String) -> Unit,
    onApplyPreset: (String) -> Unit,
    onUpdatePreset: (String) -> Unit,
    onRenamePreset: (String, String) -> Unit,
    onDeletePreset: (String) -> Unit,
    onLinkPresetToCurrentDevice: (String) -> Unit,
    onUnlinkDevice: (String) -> Unit,
    updaterState: UpdaterUiState = UpdaterUiState(),
    onSaveUpdateSource: (String, String) -> Unit = { _, _ -> },
    onCheckUpdates: () -> Unit = {},
    onDownloadAndInstallUpdate: (AvailableUpdate) -> Unit = {},
    onRetryInstallUpdate: (AvailableUpdate, String) -> Unit = { _, _ -> },
    onDismissUpdateBanner: () -> Unit = {},
    onClearUpdateSource: () -> Unit = {},
    modifier: Modifier = Modifier,
    visualizerTargets: FloatArray? = null,
    isVisualizerPlaying: Boolean = false,
) {
    val eq = uiState.eq
    val colors = StudioTheme.colors
    val scrollState = rememberScrollState()

    var showSaveDialog by remember { mutableStateOf(false) }
    var showLinkDialog by remember { mutableStateOf(false) }
    var showUpdateSheet by remember { mutableStateOf(false) }
    var optionsPreset by remember { mutableStateOf<EqPreset?>(null) }
    var renamingPreset by remember { mutableStateOf<EqPreset?>(null) }
    val modeAccent = if (eq.dualMode) {
        if (colors.isDark) colors.accentCyanBright else colors.accentCyan
    } else {
        colors.accentGreen
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .ambientGlassBackdrop(
                colors = colors,
                eqEnabled = eq.eqEnabled,
                dualMode = eq.dualMode,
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
            // 1. Liquid Glass Studio Header
            StudioHeader(
                dualMode = eq.dualMode,
                eqEnabled = eq.eqEnabled,
                activeSlot = eq.activeSlot,
                isActiveSlotFlat = eq.isSlotFlat(eq.activeSlot),
                hasUpdateBadge = updaterState.hasUpdateBadge,
                onToggleDualMode = onToggleDualMode,
                onReset = onResetActiveSlot,
                onOpenUpdates = { showUpdateSheet = true },
                onTogglePower = onTogglePower,
            )

            // Update Available Banner (visible even when EQ is bypassed)
            UpdateAvailableBanner(
                updaterState = updaterState,
                accent = modeAccent,
                onOpenSheet = { showUpdateSheet = true },
                onDownloadAndInstall = onDownloadAndInstallUpdate,
                onRetryInstall = onRetryInstallUpdate,
                onDismiss = onDismissUpdateBanner,
            )

            // Everything below the header hides cleanly when EQ is turned off
            AnimatedVisibility(
                visible = eq.eqEnabled,
                enter = fadeIn(StudioMotion.FloatSpring) + expandVertically(StudioMotion.SizeSpring),
                exit = fadeOut(StudioMotion.FloatSpring) + shrinkVertically(StudioMotion.SizeSpring),
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    // 2. Dual Mode Volume Blend Panel (shown only in Dual mode)
                    AnimatedVisibility(
                        visible = eq.dualMode,
                        enter = fadeIn(StudioMotion.FloatSpring) + expandVertically(StudioMotion.SizeSpring),
                        exit = fadeOut(StudioMotion.FloatSpring) + shrinkVertically(StudioMotion.SizeSpring),
                    ) {
                        DualBlendPanel(
                            uiState = uiState,
                            onBlendChange = onBlendChange,
                        )
                    }

                    // 3. Interactive 10-Band Frequency Curve Glass Window (anchored height for 120 Hz fluidity)
                    val volumeRatio = eq.eqBlend.coerceIn(0f, 1f)
                    FrequencyCurveCanvas(
                        state = eq,
                        sampleRate = uiState.sampleRate,
                        onBandGainChange = onBandGainChange,
                        onBandReset = onBandReset,
                        onGestureEnd = onGestureEnd,
                        height = 256.dp,
                        visualizerTargets = visualizerTargets,
                        isVisualizerPlaying = isVisualizerPlaying,
                        volumeRatio = volumeRatio,
                    )

                    // 4. Min/Max Volume Slot Switcher (shown only in Dual mode)
                    AnimatedVisibility(
                        visible = eq.dualMode,
                        enter = fadeIn(StudioMotion.FloatSpring) + expandVertically(StudioMotion.SizeSpring),
                        exit = fadeOut(StudioMotion.FloatSpring) + shrinkVertically(StudioMotion.SizeSpring),
                    ) {
                        DualSlotBar(
                            activeSlot = eq.activeSlot,
                            onToggleSlot = {
                                onSelectSlot(if (eq.activeSlot == EqSlot.EQ1) EqSlot.EQ2 else EqSlot.EQ1)
                            },
                        )
                    }

                    // 5. Liquid Glass Volume Gain + 10-Band Precision Scroll Fader Bank
                    FaderBank(
                        state = eq,
                        onBandGainChange = onBandGainChange,
                        onBandReset = onBandReset,
                        onBandMuteToggle = onBandMuteToggle,
                        onInputGainChange = onInputGainChange,
                        onInputGainReset = onInputGainReset,
                        onGestureEnd = onGestureEnd,
                    )

                    // 6. Connected Audio Output Device Glass Card
                    AudioDeviceCard(
                        device = uiState.connectedDevice,
                        linkedPreset = uiState.linkedPresetForCurrentDevice(),
                        onOpenLinkDialog = { showLinkDialog = true },
                    )

                    // 7. Mode-Specific Presets Glass Panel
                    PresetsPanel(
                        isDualMode = eq.dualMode,
                        presets = uiState.currentModePresets(),
                        activePresetId = uiState.activePresetId,
                        deviceLinks = uiState.deviceLinks,
                        connectedDevice = uiState.connectedDevice,
                        onApplyPreset = { preset -> onApplyPreset(preset.id) },
                        onOpenSaveDialog = { showSaveDialog = true },
                        onOpenPresetOptions = { preset -> optionsPreset = preset },
                    )
                }
            }

            Spacer(Modifier.height(10.dp))
        }
    }

    if (showSaveDialog) {
        val accent = if (eq.dualMode) colors.accentCyan else colors.accentGreen
        PresetNameDialog(
            title = stringResource(if (eq.dualMode) R.string.save_dual_preset_title else R.string.save_single_preset_title),
            confirmLabel = stringResource(R.string.save_preset),
            accent = accent,
            onDismiss = { showSaveDialog = false },
            onConfirm = { name ->
                onSavePreset(name)
                showSaveDialog = false
            },
        )
    }

    renamingPreset?.let { preset ->
        val accent = if (preset.mode == PresetMode.DUAL) colors.accentCyan else colors.accentGreen
        PresetNameDialog(
            title = stringResource(R.string.rename_preset),
            confirmLabel = stringResource(R.string.save_preset),
            initialValue = preset.name,
            accent = accent,
            onDismiss = { renamingPreset = null },
            onConfirm = { newName ->
                onRenamePreset(preset.id, newName)
                renamingPreset = null
            },
        )
    }

    optionsPreset?.let { preset ->
        val isLinkedHere = uiState.currentDeviceLink()?.presetId == preset.id
        val currentMode = if (eq.dualMode) PresetMode.DUAL else PresetMode.SINGLE
        PresetOptionsDialog(
            preset = preset,
            connectedDevice = uiState.connectedDevice,
            isLinkedToCurrentDevice = isLinkedHere,
            isSameModeAsCurrent = preset.mode == currentMode,
            onDismiss = { optionsPreset = null },
            onToggleLinkCurrentDevice = {
                if (isLinkedHere) {
                    onUnlinkDevice(uiState.connectedDevice.key)
                } else {
                    onLinkPresetToCurrentDevice(preset.id)
                }
                optionsPreset = null
            },
            onUpdateWithCurrent = {
                onUpdatePreset(preset.id)
                optionsPreset = null
            },
            onRename = {
                renamingPreset = preset
                optionsPreset = null
            },
            onDelete = {
                onDeletePreset(preset.id)
                optionsPreset = null
            },
        )
    }

    if (showLinkDialog) {
        DeviceLinkDialog(
            device = uiState.connectedDevice,
            allPresets = uiState.presets,
            deviceLinks = uiState.deviceLinks,
            onDismiss = { showLinkDialog = false },
            onSelectPreset = { preset ->
                onLinkPresetToCurrentDevice(preset.id)
                showLinkDialog = false
            },
            onUnlinkDevice = { deviceKey ->
                onUnlinkDevice(deviceKey)
            },
        )
    }

    if (showUpdateSheet) {
        AppUpdateSheet(
            updaterState = updaterState,
            accent = modeAccent,
            onDismiss = { showUpdateSheet = false },
            onSaveAndCheck = onSaveUpdateSource,
            onCheckNow = onCheckUpdates,
            onDownloadAndInstall = onDownloadAndInstallUpdate,
            onRetryInstall = onRetryInstallUpdate,
            onClearSource = onClearUpdateSource,
        )
    }
}

@Composable
private fun StudioHeader(
    dualMode: Boolean,
    eqEnabled: Boolean,
    activeSlot: EqSlot,
    isActiveSlotFlat: Boolean,
    hasUpdateBadge: Boolean,
    onToggleDualMode: (Boolean) -> Unit,
    onReset: () -> Unit,
    onOpenUpdates: () -> Unit,
    onTogglePower: () -> Unit,
) {
    val colors = StudioTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // Brand wordmark
        Row(
            modifier = Modifier
                .weight(1f)
                .padding(end = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(32.dp)
                    .liquidGlassSurface(colors = colors, cornerRadius = 11.dp, raised = true),
                contentAlignment = Alignment.Center,
            ) {
                val logoTint by animateColorAsState(
                    targetValue = when {
                        !eqEnabled -> colors.bypassSlate
                        dualMode -> if (colors.isDark) colors.accentCyanBright else colors.accentCyan
                        else -> colors.accentGreen
                    },
                    animationSpec = StudioMotion.ColorSpring,
                    label = "logo_tint",
                )
                Icon(
                    imageVector = Icons.Rounded.GraphicEq,
                    contentDescription = null,
                    tint = logoTint,
                    modifier = Modifier.size(17.dp),
                )
            }
            Text(
                text = stringResource(R.string.app_name),
                fontFamily = DmSansFontFamily,
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
                color = colors.textPrimary,
                letterSpacing = (-0.4).sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }

        // Reset + Single/Dual pill + Power button
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            AnimatedVisibility(
                visible = eqEnabled,
                enter = fadeIn(StudioMotion.FloatSpring) + expandHorizontally(StudioMotion.SizeSpring),
                exit = fadeOut(StudioMotion.FloatSpring) + shrinkHorizontally(StudioMotion.SizeSpring),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    val isDualResetDisabled = dualMode && isActiveSlotFlat
                    val resetInteraction = remember { MutableInteractionSource() }
                    val resetTintOverride = when {
                        !dualMode || isDualResetDisabled -> null
                        activeSlot == EqSlot.EQ1 -> colors.accentCyan
                        else -> colors.accentAmber
                    }
                    val resetIconColor by animateColorAsState(
                        targetValue = when {
                            !dualMode || isDualResetDisabled -> colors.textPrimary
                            activeSlot == EqSlot.EQ1 -> colors.accentCyan
                            else -> colors.accentAmber
                        },
                        animationSpec = StudioMotion.ColorSpring,
                        label = "reset_icon_color",
                    )
                    Box(
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .studioPressScale(resetInteraction, pressedScale = 0.92f)
                            .size(38.dp)
                            .liquidGlassSurface(
                                colors = colors,
                                cornerRadius = 19.dp,
                                raised = true,
                                tintOverride = resetTintOverride,
                                borderOverride = resetTintOverride,
                            )
                            .clip(RoundedCornerShape(19.dp))
                            .clickable(
                                interactionSource = resetInteraction,
                                indication = null,
                                enabled = !isDualResetDisabled,
                                onClick = onReset,
                            )
                            .testTag("reset_flat_button"),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.RestartAlt,
                            contentDescription = stringResource(R.string.reset_flat),
                            tint = resetIconColor,
                            modifier = Modifier.size(18.dp),
                        )
                    }

                    val modeInteraction = remember { MutableInteractionSource() }
                    val modeColor by animateColorAsState(
                        targetValue = if (dualMode) {
                            if (colors.isDark) colors.accentCyanBright else colors.accentCyan
                        } else {
                            colors.accentGreen
                        },
                        animationSpec = StudioMotion.ColorSpring,
                        label = "mode_color",
                    )
                    Row(
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .studioPressScale(modeInteraction, pressedScale = 0.94f)
                            .height(38.dp)
                            .liquidGlassSurface(
                                colors = colors,
                                cornerRadius = 19.dp,
                                raised = true,
                                tintOverride = modeColor,
                                borderOverride = modeColor,
                            )
                            .clip(RoundedCornerShape(19.dp))
                            .clickable(interactionSource = modeInteraction, indication = null) {
                                onToggleDualMode(!dualMode)
                            }
                            .padding(horizontal = 12.dp)
                            .testTag("eq_mode_switch"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        StudioLedDot(color = modeColor, sizeDp = 7)
                        AnimatedContent(
                            targetState = dualMode,
                            transitionSpec = {
                                fadeIn(StudioMotion.CrispFloatSpring) togetherWith fadeOut(StudioMotion.CrispFloatSpring)
                            },
                            label = "mode_label_transition",
                        ) { isDual ->
                            Text(
                                text = stringResource(if (isDual) R.string.mode_dual_eq else R.string.mode_single_eq),
                                fontFamily = DmSansFontFamily,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = modeColor,
                                maxLines = 1,
                            )
                        }
                    }
                }
            }

            val updatesInteraction = remember { MutableInteractionSource() }
            val updatesColor by animateColorAsState(
                targetValue = when {
                    hasUpdateBadge -> if (dualMode) colors.accentCyan else colors.accentGreen
                    else -> colors.textPrimary
                },
                animationSpec = StudioMotion.ColorSpring,
                label = "updates_icon_color",
            )
            Box(
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .studioPressScale(updatesInteraction, pressedScale = 0.92f)
                    .size(38.dp)
                    .liquidGlassSurface(
                        colors = colors,
                        cornerRadius = 19.dp,
                        raised = true,
                        tintOverride = if (hasUpdateBadge) updatesColor else null,
                        borderOverride = if (hasUpdateBadge) updatesColor else null,
                    )
                    .clip(RoundedCornerShape(19.dp))
                    .clickable(interactionSource = updatesInteraction, indication = null, onClick = onOpenUpdates)
                    .testTag("updates_button"),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Rounded.SystemUpdate,
                    contentDescription = stringResource(R.string.update_button_desc),
                    tint = updatesColor,
                    modifier = Modifier.size(18.dp),
                )
                if (hasUpdateBadge) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(top = 6.dp, end = 6.dp)
                            .size(7.dp)
                            .background(updatesColor, CircleShape),
                    )
                }
            }

            val powerInteraction = remember { MutableInteractionSource() }
            val powerColor by animateColorAsState(
                targetValue = if (eqEnabled) colors.accentGreen else colors.danger,
                animationSpec = StudioMotion.ColorSpring,
                label = "power_color",
            )
            Box(
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .studioPressScale(powerInteraction, pressedScale = 0.92f)
                    .size(38.dp)
                    .liquidGlassSurface(
                        colors = colors,
                        cornerRadius = 19.dp,
                        raised = true,
                        tintOverride = powerColor,
                        borderOverride = powerColor,
                    )
                    .clip(RoundedCornerShape(19.dp))
                    .clickable(interactionSource = powerInteraction, indication = null, onClick = onTogglePower)
                    .testTag("eq_power_button"),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Rounded.PowerSettingsNew,
                    contentDescription = stringResource(if (eqEnabled) R.string.eq_on else R.string.eq_off),
                    tint = powerColor,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
}

@Composable
private fun DualBlendPanel(
    uiState: BandcraftUiState,
    onBlendChange: (Float) -> Unit,
) {
    val eq = uiState.eq
    val colors = StudioTheme.colors

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .liquidGlassSurface(
                colors = colors,
                cornerRadius = 20.dp,
            )
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(R.string.volume_label),
                fontFamily = DmSansFontFamily,
                fontSize = 13.5.sp,
                fontWeight = FontWeight.SemiBold,
                color = colors.textPrimary,
                modifier = Modifier.testTag("volume_label"),
            )

            Text(
                text = uiState.deviceVolumeDbLabel,
                fontFamily = IbmPlexMonoFontFamily,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.SemiBold,
                color = colors.textPrimary,
                modifier = Modifier.testTag("volume_db_label"),
            )
        }

        StudioSlider(
            value = eq.eqBlend,
            onValueChange = onBlendChange,
            isDualBlend = true,
            testTagName = "dual_blend_slider",
            accessibilityLabel = "Volume decibel blend slider between Min Volume and Max Volume EQ",
        )
    }
}

@Composable
private fun DualSlotBar(
    activeSlot: EqSlot,
    onToggleSlot: () -> Unit,
) {
    val colors = StudioTheme.colors
    val isEq1 = activeSlot == EqSlot.EQ1
    val accent by animateColorAsState(
        targetValue = if (isEq1) colors.accentCyan else colors.accentAmber,
        animationSpec = StudioMotion.ColorSpring,
        label = "dual_slot_accent",
    )
    SlotSelectorChip(
        label = stringResource(if (isEq1) R.string.eq1_label else R.string.eq2_label),
        selected = true,
        accentColor = accent,
        onClick = onToggleSlot,
        testTagName = "slot_switch_button",
        modifier = Modifier.fillMaxWidth(),
    )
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
    val colors = StudioTheme.colors
    val interactionSource = remember { MutableInteractionSource() }
    val fgColor by animateColorAsState(
        targetValue = if (selected) accentColor else colors.textMuted,
        animationSpec = StudioMotion.ColorSpring,
        label = "slot_chip_fg",
    )
    Row(
        modifier = modifier
            .minimumInteractiveComponentSize()
            .studioPressScale(interactionSource, pressedScale = 0.97f)
            .height(40.dp)
            .liquidGlassSurface(
                colors = colors,
                cornerRadius = 20.dp,
                raised = true,
                tintOverride = if (selected) accentColor else null,
                borderOverride = if (selected) accentColor else null,
            )
            .clip(RoundedCornerShape(20.dp))
            .clickable(interactionSource = interactionSource, indication = null, onClick = onClick)
            .padding(horizontal = 12.dp)
            .testTag(testTagName),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        StudioLedDot(color = if (selected) accentColor else colors.bypassSlate)
        Spacer(Modifier.width(7.dp))
        AnimatedContent(
            targetState = label,
            transitionSpec = {
                fadeIn(StudioMotion.CrispFloatSpring) togetherWith fadeOut(StudioMotion.CrispFloatSpring)
            },
            label = "slot_label_transition",
        ) { currentLabel ->
            Text(
                text = currentLabel,
                fontFamily = DmSansFontFamily,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                color = fgColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
