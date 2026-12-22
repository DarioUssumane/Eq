package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.InstallMobile
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.rememberModalBottomSheetState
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
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.ui.theme.DmSansFontFamily
import com.example.ui.theme.IbmPlexMonoFontFamily
import com.example.ui.theme.StudioMotion
import com.example.ui.theme.StudioTheme
import com.example.ui.theme.liquidGlassSurface
import com.example.ui.theme.studioPressScale
import com.example.updater.AvailableUpdate
import com.example.updater.UpdateStatus
import com.example.updater.UpdaterUiState

@Composable
fun UpdateAvailableBanner(
    updaterState: UpdaterUiState,
    accent: Color,
    onOpenSheet: () -> Unit,
    onDownloadAndInstall: (AvailableUpdate) -> Unit,
    onRetryInstall: (AvailableUpdate, String) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = StudioTheme.colors
    val status = updaterState.status
    val bannerVersion = when (status) {
        is UpdateStatus.UpdateAvailable -> status.update.versionName
        is UpdateStatus.Downloading -> status.update.versionName
        is UpdateStatus.NeedsInstallPermission -> status.update.versionName
        is UpdateStatus.ReadyToInstall -> status.update.versionName
        else -> null
    }
    val visible = bannerVersion != null && updaterState.bannerDismissedForVersion != bannerVersion

    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(StudioMotion.FloatSpring) + expandVertically(StudioMotion.SizeSpring),
        exit = fadeOut(StudioMotion.FloatSpring) + shrinkVertically(StudioMotion.SizeSpring),
        modifier = modifier,
    ) {
        val barInteraction = remember { MutableInteractionSource() }
        val bannerAccent = when (status) {
            is UpdateStatus.NeedsInstallPermission -> colors.accentAmber
            else -> accent
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .studioPressScale(barInteraction, pressedScale = 0.985f)
                .liquidGlassSurface(
                    colors = colors,
                    cornerRadius = 18.dp,
                    raised = true,
                    tintOverride = bannerAccent,
                    borderOverride = bannerAccent,
                )
                .clip(RoundedCornerShape(18.dp))
                .clickable(interactionSource = barInteraction, indication = null, onClick = onOpenSheet)
                .padding(horizontal = 13.dp, vertical = 10.dp)
                .testTag("update_available_banner"),
            verticalArrangement = Arrangement.spacedBy(7.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(9.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.SystemUpdate,
                    contentDescription = null,
                    tint = bannerAccent,
                    modifier = Modifier.size(18.dp),
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = when (status) {
                            is UpdateStatus.UpdateAvailable -> "Update v${status.update.versionName} available"
                            is UpdateStatus.Downloading -> "Downloading v${status.update.versionName}… ${(status.progress * 100).toInt()}%"
                            is UpdateStatus.NeedsInstallPermission -> "Allow installs to finish v${status.update.versionName}"
                            is UpdateStatus.ReadyToInstall -> "Ready to install v${status.update.versionName}"
                            else -> ""
                        },
                        fontFamily = DmSansFontFamily,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = "Installed v${updaterState.installedVersionName} (#${updaterState.installedVersionCode})",
                        fontFamily = IbmPlexMonoFontFamily,
                        fontSize = 10.sp,
                        color = colors.textMuted,
                    )
                }

                when (status) {
                    is UpdateStatus.UpdateAvailable -> {
                        CompactPillAction(
                            label = stringResource(R.string.update_now),
                            accent = bannerAccent,
                            onClick = { onDownloadAndInstall(status.update) },
                        )
                    }
                    is UpdateStatus.NeedsInstallPermission -> {
                        CompactPillAction(
                            label = stringResource(R.string.update_allow_install),
                            accent = bannerAccent,
                            onClick = { onRetryInstall(status.update, status.apkPath) },
                        )
                    }
                    is UpdateStatus.ReadyToInstall -> {
                        CompactPillAction(
                            label = stringResource(R.string.update_install),
                            accent = bannerAccent,
                            onClick = { onRetryInstall(status.update, status.apkPath) },
                        )
                    }
                    else -> {}
                }

                if (status !is UpdateStatus.Downloading) {
                    val closeInteraction = remember { MutableInteractionSource() }
                    Box(
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .size(28.dp)
                            .clickable(interactionSource = closeInteraction, indication = null, onClick = onDismiss),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "Dismiss",
                            tint = colors.textMuted,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                }
            }

            if (status is UpdateStatus.Downloading) {
                LinearProgressIndicator(
                    progress = { status.progress },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(4.dp)
                        .clip(RoundedCornerShape(2.dp)),
                    color = bannerAccent,
                    trackColor = colors.mutedChipBg,
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppUpdateSheet(
    updaterState: UpdaterUiState,
    accent: Color,
    onDismiss: () -> Unit,
    onSaveAndCheck: (repo: String, token: String) -> Unit,
    onCheckNow: () -> Unit,
    onDownloadAndInstall: (AvailableUpdate) -> Unit,
    onRetryInstall: (AvailableUpdate, String) -> Unit,
    onClearSource: () -> Unit,
) {
    val colors = StudioTheme.colors
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var repoText by remember(updaterState.config.repo) { mutableStateOf(updaterState.config.repo) }
    var tokenText by remember(updaterState.config.token) { mutableStateOf(updaterState.config.token) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = colors.dialogSurface,
        contentColor = colors.textPrimary,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 18.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.SystemUpdate,
                    contentDescription = null,
                    tint = accent,
                    modifier = Modifier.size(21.dp),
                )
                Column {
                    Text(
                        text = stringResource(R.string.updates_title),
                        fontFamily = DmSansFontFamily,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                        color = colors.textPrimary,
                    )
                    Text(
                        text = "Installed v${updaterState.installedVersionName} (build #${updaterState.installedVersionCode})",
                        fontFamily = IbmPlexMonoFontFamily,
                        fontSize = 11.sp,
                        color = colors.textMuted,
                    )
                }
            }

            // Live status card
            UpdateStatusBox(
                status = updaterState.status,
                accent = accent,
                onDownloadAndInstall = onDownloadAndInstall,
                onRetryInstall = onRetryInstall,
            )

            val fieldColors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = accent,
                unfocusedBorderColor = colors.divider,
                focusedTextColor = colors.textPrimary,
                unfocusedTextColor = colors.textPrimary,
                cursorColor = accent,
                focusedLabelColor = accent,
                unfocusedLabelColor = colors.textMuted,
            )

            OutlinedTextField(
                value = repoText,
                onValueChange = { repoText = it },
                label = { Text(stringResource(R.string.update_repo_label), fontFamily = DmSansFontFamily, fontSize = 12.sp) },
                placeholder = { Text("username/equalizer", fontFamily = IbmPlexMonoFontFamily, fontSize = 12.sp) },
                supportingText = {
                    Text(
                        text = stringResource(R.string.update_repo_hint),
                        fontFamily = DmSansFontFamily,
                        fontSize = 11.sp,
                        color = colors.textDim,
                    )
                },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                colors = fieldColors,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("update_repo_input"),
            )

            OutlinedTextField(
                value = tokenText,
                onValueChange = { tokenText = it },
                label = { Text(stringResource(R.string.update_token_label), fontFamily = DmSansFontFamily, fontSize = 12.sp) },
                supportingText = {
                    Text(
                        text = stringResource(R.string.update_token_hint),
                        fontFamily = DmSansFontFamily,
                        fontSize = 11.sp,
                        color = colors.textDim,
                    )
                },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                shape = RoundedCornerShape(14.dp),
                colors = fieldColors,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("update_token_input"),
            )

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .liquidGlassSurface(colors = colors, cornerRadius = 14.dp, raised = false)
                    .padding(10.dp),
                verticalAlignment = Alignment.Top,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Security,
                    contentDescription = null,
                    tint = colors.textMuted,
                    modifier = Modifier.size(16.dp),
                )
                Text(
                    text = "Sync changes from AI Studio to your GitHub repo—each push automatically builds and publishes a new versioned APK release. Private-repo tokens are encrypted with Android Keystore and excluded from backups.",
                    fontFamily = DmSansFontFamily,
                    fontSize = 11.sp,
                    lineHeight = 15.sp,
                    color = colors.textMuted,
                )
            }

            val isBusy = updaterState.status is UpdateStatus.Checking || updaterState.status is UpdateStatus.Downloading
            val saveInteraction = remember { MutableInteractionSource() }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .minimumInteractiveComponentSize()
                    .studioPressScale(saveInteraction, pressedScale = 0.97f)
                    .height(48.dp)
                    .liquidGlassSurface(
                        colors = colors,
                        cornerRadius = 16.dp,
                        raised = true,
                        tintOverride = accent,
                        borderOverride = accent,
                    )
                    .clip(RoundedCornerShape(16.dp))
                    .clickable(
                        interactionSource = saveInteraction,
                        indication = null,
                        enabled = !isBusy,
                        onClick = { onSaveAndCheck(repoText, tokenText) },
                    )
                    .testTag("update_save_check_button"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(7.dp, Alignment.CenterHorizontally),
            ) {
                Icon(Icons.Rounded.Refresh, contentDescription = null, tint = accent, modifier = Modifier.size(18.dp))
                Text(
                    text = stringResource(R.string.update_check_button),
                    fontFamily = DmSansFontFamily,
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = accent,
                )
            }

            if (updaterState.config.isConfigured) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    val recheckInteraction = remember { MutableInteractionSource() }
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .minimumInteractiveComponentSize()
                            .studioPressScale(recheckInteraction, pressedScale = 0.96f)
                            .height(42.dp)
                            .liquidGlassSurface(colors = colors, cornerRadius = 14.dp, raised = true)
                            .clip(RoundedCornerShape(14.dp))
                            .clickable(
                                interactionSource = recheckInteraction,
                                indication = null,
                                enabled = !isBusy,
                                onClick = onCheckNow,
                            ),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center,
                    ) {
                        Text(
                            text = stringResource(R.string.update_recheck),
                            fontFamily = DmSansFontFamily,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = colors.textPrimary,
                        )
                    }

                    val clearInteraction = remember { MutableInteractionSource() }
                    Row(
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .studioPressScale(clearInteraction, pressedScale = 0.96f)
                            .height(42.dp)
                            .liquidGlassSurface(
                                colors = colors,
                                cornerRadius = 14.dp,
                                raised = true,
                                borderOverride = colors.danger,
                            )
                            .clip(RoundedCornerShape(14.dp))
                            .clickable(
                                interactionSource = clearInteraction,
                                indication = null,
                                enabled = !isBusy,
                                onClick = onClearSource,
                            )
                            .padding(horizontal = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center,
                    ) {
                        Text(
                            text = stringResource(R.string.update_clear),
                            fontFamily = DmSansFontFamily,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = colors.danger,
                        )
                    }
                }
            }

            Spacer(Modifier.height(4.dp))
        }
    }
}

@Composable
private fun UpdateStatusBox(
    status: UpdateStatus,
    accent: Color,
    onDownloadAndInstall: (AvailableUpdate) -> Unit,
    onRetryInstall: (AvailableUpdate, String) -> Unit,
) {
    val colors = StudioTheme.colors
    if (status is UpdateStatus.Idle) return

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .liquidGlassSurface(
                colors = colors,
                cornerRadius = 16.dp,
                raised = true,
                tintOverride = when (status) {
                    is UpdateStatus.Error -> colors.danger
                    is UpdateStatus.NeedsInstallPermission -> colors.accentAmber
                    is UpdateStatus.UpdateAvailable, is UpdateStatus.ReadyToInstall, is UpdateStatus.UpToDate, is UpdateStatus.InstallPrompted -> accent
                    else -> null
                },
                borderOverride = when (status) {
                    is UpdateStatus.Error -> colors.danger
                    is UpdateStatus.NeedsInstallPermission -> colors.accentAmber
                    is UpdateStatus.UpdateAvailable, is UpdateStatus.ReadyToInstall -> accent
                    else -> null
                },
            )
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        when (status) {
            UpdateStatus.Idle -> {}
            UpdateStatus.Checking -> {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = accent)
                    Text("Checking for newer version…", fontFamily = DmSansFontFamily, fontSize = 12.5.sp, color = colors.textPrimary)
                }
            }
            is UpdateStatus.UpToDate -> {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Rounded.CheckCircle, contentDescription = null, tint = accent, modifier = Modifier.size(17.dp))
                    Text("You are on the latest version.", fontFamily = DmSansFontFamily, fontSize = 12.5.sp, fontWeight = FontWeight.Medium, color = colors.textPrimary)
                }
            }
            is UpdateStatus.UpdateAvailable -> {
                Text(
                    text = "New version v${status.update.versionName} (build #${status.update.versionCode})",
                    fontFamily = DmSansFontFamily,
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.textPrimary,
                )
                Text(
                    text = status.update.releaseNotes.take(260),
                    fontFamily = DmSansFontFamily,
                    fontSize = 11.5.sp,
                    lineHeight = 16.sp,
                    color = colors.textMuted,
                )
                SheetFullActionButton(
                    label = stringResource(R.string.update_now),
                    accent = accent,
                    icon = Icons.Rounded.Download,
                    onClick = { onDownloadAndInstall(status.update) },
                )
            }
            is UpdateStatus.Downloading -> {
                Text(
                    text = "Downloading v${status.update.versionName}… ${(status.progress * 100).toInt()}%",
                    fontFamily = DmSansFontFamily,
                    fontSize = 12.5.sp,
                    color = colors.textPrimary,
                )
                LinearProgressIndicator(
                    progress = { status.progress },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(5.dp)
                        .clip(RoundedCornerShape(3.dp)),
                    color = accent,
                    trackColor = colors.mutedChipBg,
                )
            }
            is UpdateStatus.NeedsInstallPermission -> {
                Text(
                    text = "Allow EQualizer to install updates once in Settings; the install prompt will open automatically when you return.",
                    fontFamily = DmSansFontFamily,
                    fontSize = 12.sp,
                    color = colors.textPrimary,
                )
                SheetFullActionButton(
                    label = stringResource(R.string.update_allow_install),
                    accent = colors.accentAmber,
                    icon = Icons.Rounded.InstallMobile,
                    onClick = { onRetryInstall(status.update, status.apkPath) },
                )
            }
            is UpdateStatus.ReadyToInstall -> {
                SheetFullActionButton(
                    label = "${stringResource(R.string.update_install)} v${status.update.versionName}",
                    accent = accent,
                    icon = Icons.Rounded.InstallMobile,
                    onClick = { onRetryInstall(status.update, status.apkPath) },
                )
            }
            is UpdateStatus.InstallPrompted -> {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Rounded.CheckCircle, contentDescription = null, tint = accent, modifier = Modifier.size(17.dp))
                    Text("Installer opened for v${status.update.versionName}.", fontFamily = DmSansFontFamily, fontSize = 12.5.sp, color = colors.textPrimary)
                }
            }
            is UpdateStatus.Error -> {
                Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Rounded.ErrorOutline, contentDescription = null, tint = colors.danger, modifier = Modifier.size(17.dp))
                    Text(status.message, fontFamily = DmSansFontFamily, fontSize = 12.sp, color = colors.danger)
                }
            }
        }
    }
}

@Composable
private fun CompactPillAction(
    label: String,
    accent: Color,
    onClick: () -> Unit,
) {
    val colors = StudioTheme.colors
    val interaction = remember { MutableInteractionSource() }
    Box(
        modifier = Modifier
            .minimumInteractiveComponentSize()
            .studioPressScale(interaction, pressedScale = 0.94f)
            .height(30.dp)
            .clip(RoundedCornerShape(15.dp))
            .background(accent.copy(alpha = if (colors.isDark) 0.22f else 0.16f))
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .padding(horizontal = 11.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            fontFamily = DmSansFontFamily,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            color = accent,
            maxLines = 1,
        )
    }
}

@Composable
private fun SheetFullActionButton(
    label: String,
    accent: Color,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    onClick: () -> Unit,
) {
    val colors = StudioTheme.colors
    val interaction = remember { MutableInteractionSource() }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .minimumInteractiveComponentSize()
            .studioPressScale(interaction, pressedScale = 0.97f)
            .height(42.dp)
            .liquidGlassSurface(
                colors = colors,
                cornerRadius = 12.dp,
                raised = true,
                tintOverride = accent,
                borderOverride = accent,
            )
            .clip(RoundedCornerShape(12.dp))
            .clickable(interactionSource = interaction, indication = null, onClick = onClick),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
    ) {
        Icon(icon, contentDescription = null, tint = accent, modifier = Modifier.size(16.dp))
        Text(
            text = label,
            fontFamily = DmSansFontFamily,
            fontSize = 12.5.sp,
            fontWeight = FontWeight.SemiBold,
            color = accent,
        )
    }
}
