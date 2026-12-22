package com.example.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.BluetoothAudio
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.DirectionsCar
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.LinkOff
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material.icons.rounded.Speaker
import androidx.compose.material.icons.rounded.Usb
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.model.AudioDeviceKind
import com.example.model.ConnectedAudioDevice
import com.example.model.DevicePresetLink
import com.example.model.EqPreset
import com.example.model.PresetMode
import com.example.ui.theme.DmSansFontFamily
import com.example.ui.theme.IbmPlexMonoFontFamily
import com.example.ui.theme.StudioColors
import com.example.ui.theme.StudioMotion
import com.example.ui.theme.StudioTheme
import com.example.ui.theme.liquidGlassSurface
import com.example.ui.theme.studioPressScale

private val ROW_SHAPE = RoundedCornerShape(10.dp)
private val DIALOG_ROW_SHAPE = RoundedCornerShape(12.dp)

@Composable
fun AudioDeviceCard(
    device: ConnectedAudioDevice,
    linkedPreset: EqPreset?,
    onOpenLinkDialog: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = StudioTheme.colors
    val deviceIcon = deviceKindIcon(device.kind)
    val linkAccent by animateColorAsState(
        targetValue = when (linkedPreset?.mode) {
            PresetMode.SINGLE -> colors.accentGreen
            PresetMode.DUAL -> if (colors.isDark) colors.accentCyanBright else colors.accentCyan
            null -> colors.bypassSlate
        },
        animationSpec = StudioMotion.ColorSpring,
        label = "device_link_accent",
    )

    Row(
        modifier = modifier
            .fillMaxWidth()
            .liquidGlassSurface(colors = colors, cornerRadius = 20.dp)
            .padding(horizontal = 13.dp, vertical = 11.dp)
            .testTag("audio_device_card"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(
            modifier = Modifier
                .size(38.dp)
                .liquidGlassSurface(colors = colors, cornerRadius = 10.dp, raised = true),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = deviceIcon,
                contentDescription = device.categoryLabel(),
                tint = linkAccent,
                modifier = Modifier.size(19.dp),
            )
        }

        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = device.displayLabel(),
                fontFamily = DmSansFontFamily,
                fontSize = 13.5.sp,
                fontWeight = FontWeight.SemiBold,
                color = colors.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.testTag("connected_device_label"),
            )
            AnimatedContent(
                targetState = linkedPreset,
                transitionSpec = { fadeIn(StudioMotion.CrispFloatSpring) togetherWith fadeOut(StudioMotion.CrispFloatSpring) },
                label = "linked_preset_content",
            ) { preset ->
                if (preset != null) {
                    val modeText = if (preset.mode == PresetMode.DUAL) "Dual" else "Single"
                    Text(
                        text = "${preset.name} · $modeText",
                        fontFamily = DmSansFontFamily,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                        color = colors.text,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.testTag("linked_preset_label"),
                    )
                }
            }
        }

        val linkInteraction = remember { MutableInteractionSource() }
        val pillTintOverride = when (linkedPreset?.mode) {
            PresetMode.DUAL -> colors.accentCyan
            PresetMode.SINGLE -> colors.accentGreen
            null -> null
        }
        val pillAccent by animateColorAsState(
            targetValue = pillTintOverride ?: colors.textMuted,
            animationSpec = StudioMotion.ColorSpring,
            label = "link_pill_accent",
        )
        val pillTextColor by animateColorAsState(
            targetValue = pillTintOverride ?: colors.text,
            animationSpec = StudioMotion.ColorSpring,
            label = "link_pill_text",
        )
        Row(
            modifier = Modifier
                .minimumInteractiveComponentSize()
                .studioPressScale(linkInteraction, pressedScale = 0.95f)
                .height(34.dp)
                .liquidGlassSurface(
                    colors = colors,
                    cornerRadius = 17.dp,
                    raised = true,
                    tintOverride = pillTintOverride,
                    borderOverride = pillTintOverride,
                )
                .clip(RoundedCornerShape(17.dp))
                .clickable(interactionSource = linkInteraction, indication = null, onClick = onOpenLinkDialog)
                .padding(horizontal = 12.dp)
                .testTag("link_device_button"),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Icon(
                imageVector = Icons.Rounded.Link,
                contentDescription = null,
                tint = pillAccent,
                modifier = Modifier.size(14.dp),
            )
            Text(
                text = stringResource(if (linkedPreset != null) R.string.linked_prefix else R.string.link_preset),
                fontFamily = DmSansFontFamily,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.SemiBold,
                color = pillTextColor,
                maxLines = 1,
            )
        }
    }
}

@Composable
fun PresetsPanel(
    isDualMode: Boolean,
    presets: List<EqPreset>,
    activePresetId: String?,
    deviceLinks: List<DevicePresetLink>,
    connectedDevice: ConnectedAudioDevice,
    onApplyPreset: (EqPreset) -> Unit,
    onOpenSaveDialog: () -> Unit,
    onOpenPresetOptions: (EqPreset) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = StudioTheme.colors
    val accent by animateColorAsState(
        targetValue = if (isDualMode) {
            if (colors.isDark) colors.accentCyanBright else colors.accentCyan
        } else {
            colors.accentGreen
        },
        animationSpec = StudioMotion.ColorSpring,
        label = "presets_accent",
    )
    val saveInteraction = remember { MutableInteractionSource() }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .liquidGlassSurface(colors = colors, cornerRadius = 20.dp)
            .padding(horizontal = 13.dp, vertical = 11.dp)
            .testTag("presets_panel"),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(7.dp),
            ) {
                StudioLedDot(color = accent, sizeDp = 7)
                Text(
                    text = stringResource(R.string.presets_title),
                    fontFamily = DmSansFontFamily,
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.textPrimary,
                )
            }

            Row(
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .studioPressScale(saveInteraction, pressedScale = 0.95f)
                    .height(34.dp)
                    .liquidGlassSurface(
                        colors = colors,
                        cornerRadius = 17.dp,
                        raised = true,
                        tintOverride = accent,
                        borderOverride = accent,
                    )
                    .clip(RoundedCornerShape(17.dp))
                    .clickable(interactionSource = saveInteraction, indication = null, onClick = onOpenSaveDialog)
                    .padding(horizontal = 12.dp)
                    .testTag("save_preset_button"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Add,
                    contentDescription = null,
                    tint = accent,
                    modifier = Modifier.size(15.dp),
                )
                Text(
                    text = stringResource(R.string.save_preset),
                    fontFamily = DmSansFontFamily,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = accent,
                    maxLines = 1,
                )
            }
        }

        if (presets.isNotEmpty()) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(7.dp),
            ) {
                presets.forEach { preset ->
                    val isActive = preset.id == activePresetId
                    PresetRowItem(
                        preset = preset,
                        isActive = isActive,
                        accent = accent,
                        onClick = { onApplyPreset(preset) },
                        onMoreClick = { onOpenPresetOptions(preset) },
                    )
                }
            }
        }
    }
}

@Composable
private fun PresetRowItem(
    preset: EqPreset,
    isActive: Boolean,
    accent: Color,
    onClick: () -> Unit,
    onMoreClick: () -> Unit,
) {
    val colors = StudioTheme.colors
    val interactionSource = remember { MutableInteractionSource() }
    val dotColor by animateColorAsState(
        targetValue = if (isActive) accent else colors.textPrimary,
        animationSpec = StudioMotion.ColorSpring,
        label = "preset_row_dot",
    )
    val textColor by animateColorAsState(
        targetValue = if (isActive) colors.textPrimary else colors.text,
        animationSpec = StudioMotion.ColorSpring,
        label = "preset_row_text",
    )

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .studioPressScale(interactionSource, pressedScale = 0.985f)
            .heightIn(min = 48.dp)
            .liquidGlassSurface(
                colors = colors,
                cornerRadius = 10.dp,
                raised = true,
                tintOverride = if (isActive) accent else null,
                borderOverride = if (isActive) accent else null,
            )
            .clip(ROW_SHAPE)
            .clickable(interactionSource = interactionSource, indication = null, onClick = onClick)
            .padding(start = 13.dp, end = 2.dp)
            .testTag("preset_row_${preset.id}"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        StudioLedDot(
            color = dotColor,
            sizeDp = 7,
        )
        Spacer(Modifier.width(10.dp))
        Text(
            text = preset.name,
            fontFamily = DmSansFontFamily,
            fontSize = 13.sp,
            fontWeight = if (isActive) FontWeight.SemiBold else FontWeight.Medium,
            color = textColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )

        IconButton(
            onClick = onMoreClick,
            modifier = Modifier.testTag("preset_options_${preset.id}"),
        ) {
            Icon(
                imageVector = Icons.Rounded.MoreVert,
                contentDescription = stringResource(R.string.cd_preset_options),
                tint = colors.textPrimary,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

@Composable
fun PresetNameDialog(
    title: String,
    confirmLabel: String,
    initialValue: String = "",
    accent: Color,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    val colors = StudioTheme.colors
    var name by remember(initialValue) { mutableStateOf(initialValue) }
    val canSave = name.trim().isNotEmpty()

    AlertDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(24.dp),
        containerColor = colors.dialogSurface,
        titleContentColor = colors.textPrimary,
        textContentColor = colors.text,
        title = {
            Text(
                text = title,
                fontFamily = DmSansFontFamily,
                fontSize = 17.sp,
                fontWeight = FontWeight.Bold,
            )
        },
        text = {
            OutlinedTextField(
                value = name,
                onValueChange = { if (it.length <= 36) name = it },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                placeholder = {
                    Text(
                        text = stringResource(R.string.preset_name_placeholder),
                        fontFamily = DmSansFontFamily,
                        color = colors.textDim,
                    )
                },
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = accent,
                    unfocusedBorderColor = colors.divider,
                    focusedTextColor = colors.textPrimary,
                    unfocusedTextColor = colors.textPrimary,
                    cursorColor = accent,
                    focusedContainerColor = colors.glassRaisedTop,
                    unfocusedContainerColor = colors.glassFillTop,
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("preset_name_input"),
            )
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(
                    text = stringResource(R.string.cancel),
                    fontFamily = DmSansFontFamily,
                    color = colors.textMuted,
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = { if (canSave) onConfirm(name.trim()) },
                enabled = canSave,
                modifier = Modifier.testTag("preset_name_confirm_button"),
            ) {
                Text(
                    text = confirmLabel,
                    fontFamily = DmSansFontFamily,
                    fontWeight = FontWeight.SemiBold,
                    color = if (canSave) accent else colors.textDim,
                )
            }
        },
    )
}

@Composable
fun PresetOptionsDialog(
    preset: EqPreset,
    connectedDevice: ConnectedAudioDevice,
    isLinkedToCurrentDevice: Boolean,
    isSameModeAsCurrent: Boolean,
    onDismiss: () -> Unit,
    onToggleLinkCurrentDevice: () -> Unit,
    onUpdateWithCurrent: () -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit,
) {
    val colors = StudioTheme.colors
    val accent = if (preset.mode == PresetMode.DUAL) {
        if (colors.isDark) colors.accentCyanBright else colors.accentCyan
    } else {
        colors.accentGreen
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(24.dp),
        containerColor = colors.dialogSurface,
        titleContentColor = colors.textPrimary,
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = preset.name,
                    fontFamily = DmSansFontFamily,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = if (preset.mode == PresetMode.DUAL) "Dual Preset" else "Single Preset",
                    fontFamily = IbmPlexMonoFontFamily,
                    fontSize = 10.5.sp,
                    color = accent,
                )
            }
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(7.dp),
            ) {
                DialogActionRow(
                    icon = if (isLinkedToCurrentDevice) Icons.Rounded.LinkOff else Icons.Rounded.Link,
                    label = if (isLinkedToCurrentDevice) {
                        "Unlink from ${connectedDevice.displayLabel()}"
                    } else {
                        "Link to ${connectedDevice.displayLabel()}"
                    },
                    tint = if (isLinkedToCurrentDevice) colors.textMuted else accent,
                    onClick = onToggleLinkCurrentDevice,
                )
                if (isSameModeAsCurrent) {
                    DialogActionRow(
                        icon = Icons.Rounded.Save,
                        label = stringResource(R.string.update_preset),
                        tint = colors.text,
                        onClick = onUpdateWithCurrent,
                    )
                }
                DialogActionRow(
                    icon = Icons.Rounded.Edit,
                    label = stringResource(R.string.rename_preset),
                    tint = colors.text,
                    onClick = onRename,
                )
                DialogActionRow(
                    icon = Icons.Rounded.DeleteOutline,
                    label = stringResource(R.string.delete_preset),
                    tint = colors.danger,
                    onClick = onDelete,
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(
                    text = stringResource(R.string.cancel),
                    fontFamily = DmSansFontFamily,
                    color = colors.textMuted,
                )
            }
        },
    )
}

@Composable
fun DeviceLinkDialog(
    device: ConnectedAudioDevice,
    allPresets: List<EqPreset>,
    deviceLinks: List<DevicePresetLink>,
    onDismiss: () -> Unit,
    onSelectPreset: (EqPreset) -> Unit,
    onUnlinkDevice: (String) -> Unit,
) {
    val colors = StudioTheme.colors
    val currentLink = deviceLinks.firstOrNull { it.deviceKey == device.key }
    val otherLinks = deviceLinks.filter { it.deviceKey != device.key }

    AlertDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(24.dp),
        containerColor = colors.dialogSurface,
        titleContentColor = colors.textPrimary,
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(
                    text = stringResource(R.string.link_to_device_title),
                    fontFamily = DmSansFontFamily,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Icon(
                        imageVector = deviceKindIcon(device.kind),
                        contentDescription = null,
                        tint = deviceKindColor(device.kind, colors),
                        modifier = Modifier.size(14.dp),
                    )
                    Text(
                        text = device.displayLabel(),
                        fontFamily = DmSansFontFamily,
                        fontSize = 12.sp,
                        color = colors.textMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 360.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(7.dp),
            ) {
                if (allPresets.isEmpty()) {
                    Text(
                        text = stringResource(R.string.no_presets_to_link),
                        fontFamily = DmSansFontFamily,
                        fontSize = 12.5.sp,
                        color = colors.textMuted,
                    )
                } else {
                    allPresets.forEach { preset ->
                        val isLinkedHere = currentLink?.presetId == preset.id
                        val accent = if (preset.mode == PresetMode.DUAL) {
                            if (colors.isDark) colors.accentCyanBright else colors.accentCyan
                        } else {
                            colors.accentGreen
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .liquidGlassSurface(
                                    colors = colors,
                                    cornerRadius = 12.dp,
                                    raised = true,
                                    tintOverride = if (isLinkedHere) accent else null,
                                    borderOverride = if (isLinkedHere) accent else null,
                                )
                                .clip(DIALOG_ROW_SHAPE)
                                .clickable { onSelectPreset(preset) }
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            StudioLedDot(
                                color = if (isLinkedHere) accent else accent.copy(alpha = 0.45f),
                                sizeDp = 7,
                            )
                            Text(
                                text = preset.name,
                                fontFamily = DmSansFontFamily,
                                fontSize = 13.sp,
                                fontWeight = if (isLinkedHere) FontWeight.SemiBold else FontWeight.Medium,
                                color = colors.textPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            Text(
                                text = if (preset.mode == PresetMode.DUAL) "DUAL" else "SINGLE",
                                fontFamily = IbmPlexMonoFontFamily,
                                fontSize = 9.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = accent,
                            )
                        }
                    }
                }

                if (currentLink != null) {
                    Spacer(Modifier.height(4.dp))
                    DialogActionRow(
                        icon = Icons.Rounded.LinkOff,
                        label = "${stringResource(R.string.unlink)} ${device.displayLabel()}",
                        tint = colors.danger,
                        onClick = { onUnlinkDevice(device.key) },
                    )
                }

                if (otherLinks.isNotEmpty()) {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = stringResource(R.string.saved_device_links).uppercase(),
                        fontFamily = IbmPlexMonoFontFamily,
                        fontSize = 9.5.sp,
                        letterSpacing = 0.8.sp,
                        color = colors.textDim,
                    )
                    otherLinks.forEach { link ->
                        val presetName = allPresets.firstOrNull { it.id == link.presetId }?.name ?: "Preset"
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .liquidGlassSurface(colors = colors, cornerRadius = 12.dp, raised = true)
                                .padding(start = 10.dp, end = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                imageVector = deviceKindIcon(link.deviceKind),
                                contentDescription = null,
                                tint = deviceKindColor(link.deviceKind, colors),
                                modifier = Modifier.size(16.dp),
                            )
                            Spacer(Modifier.width(8.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = link.deviceName,
                                    fontFamily = DmSansFontFamily,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = colors.text,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = presetName,
                                    fontFamily = DmSansFontFamily,
                                    fontSize = 10.5.sp,
                                    color = colors.textMuted,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            IconButton(onClick = { onUnlinkDevice(link.deviceKey) }) {
                                Icon(
                                    imageVector = Icons.Rounded.LinkOff,
                                    contentDescription = stringResource(R.string.cd_unlink_device),
                                    tint = colors.textMuted,
                                    modifier = Modifier.size(17.dp),
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(
                    text = stringResource(R.string.cancel),
                    fontFamily = DmSansFontFamily,
                    color = colors.textMuted,
                )
            }
        },
    )
}

@Composable
private fun DialogActionRow(
    icon: ImageVector,
    label: String,
    tint: Color,
    onClick: () -> Unit,
) {
    val colors = StudioTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .liquidGlassSurface(colors = colors, cornerRadius = 12.dp, raised = true)
            .clip(DIALOG_ROW_SHAPE)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(18.dp),
        )
        Text(
            text = label,
            fontFamily = DmSansFontFamily,
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
            color = tint,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

private fun deviceKindIcon(kind: AudioDeviceKind): ImageVector = when (kind) {
    AudioDeviceKind.BLUETOOTH -> Icons.Rounded.BluetoothAudio
    AudioDeviceKind.WIRED -> Icons.Rounded.Headphones
    AudioDeviceKind.USB -> Icons.Rounded.Usb
    AudioDeviceKind.ANDROID_AUTO -> Icons.Rounded.DirectionsCar
    AudioDeviceKind.SPEAKER -> Icons.Rounded.Speaker
}

private fun deviceKindColor(kind: AudioDeviceKind, colors: StudioColors): Color = when (kind) {
    AudioDeviceKind.BLUETOOTH -> if (colors.isDark) colors.accentCyanBright else colors.accentCyan
    AudioDeviceKind.WIRED -> colors.accentGreen
    AudioDeviceKind.USB -> colors.textPrimary
    AudioDeviceKind.ANDROID_AUTO -> if (colors.isDark) colors.accentCyanBright else colors.accentCyan
    AudioDeviceKind.SPEAKER -> colors.textMuted
}
