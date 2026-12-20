package com.example.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.model.BAND_COUNT
import com.example.model.DEFAULT_BAND_LABELS
import com.example.model.EqSlot
import com.example.model.EqState
import com.example.model.GAIN_MAX
import com.example.model.GAIN_MIN
import com.example.model.SNAP_ZERO_THRESHOLD
import com.example.model.formatDb
import com.example.ui.theme.FaderCapBottom
import com.example.ui.theme.FaderCapMid
import com.example.ui.theme.FaderCapTop
import com.example.ui.theme.IbmPlexMonoFontFamily
import com.example.ui.theme.StudioAmber
import com.example.ui.theme.StudioAmberBright
import com.example.ui.theme.StudioBorder
import com.example.ui.theme.StudioBorderStrong
import com.example.ui.theme.StudioBypassSlate
import com.example.ui.theme.StudioChassis
import com.example.ui.theme.StudioCyan
import com.example.ui.theme.StudioCyanBright
import com.example.ui.theme.StudioText
import com.example.ui.theme.StudioTextDim
import com.example.ui.theme.StudioTextMuted
import com.example.ui.theme.StudioTextPrimary
import com.example.ui.theme.StudioTrackRecess
import kotlin.math.abs

/**
 * 10-band recessed aluminum-style vertical studio fader bank.
 * Supports drag with snap-to-zero (+/-0.35 dB), tap dB label to reset band,
 * tap frequency label to mute/unmute band, and Dual EQ live output markers.
 */
@Composable
fun FaderBank(
    state: EqState,
    onBandGainChange: (bandIndex: Int, gainDb: Float) -> Unit,
    onBandReset: (bandIndex: Int) -> Unit,
    onBandMuteToggle: (bandIndex: Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val editableGains = remember(state) { state.editableGains() }
    val effectiveGains = remember(state) { state.effectiveGains() }
    val accent = when {
        !state.eqEnabled -> StudioBypassSlate
        state.dualMode && state.activeSlot == EqSlot.EQ1 -> StudioCyan
        else -> StudioAmber
    }
    val accentBright = when {
        !state.eqEnabled -> StudioBypassSlate
        state.dualMode && state.activeSlot == EqSlot.EQ1 -> StudioCyanBright
        else -> StudioAmberBright
    }

    val panelShape = RoundedCornerShape(14.dp)

    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .clip(panelShape)
            .background(StudioChassis)
            .border(1.dp, StudioBorder, panelShape)
            .padding(vertical = 10.dp, horizontal = 6.dp),
    ) {
        val minTotalWidth = 520.dp
        val needsScroll = maxWidth < minTotalWidth
        val faderWidth = if (needsScroll) 52.dp else (maxWidth - 12.dp) / BAND_COUNT

        val rowModifier = if (needsScroll) {
            Modifier.horizontalScroll(rememberScrollState())
        } else {
            Modifier.fillMaxWidth()
        }

        Row(
            modifier = rowModifier,
            horizontalArrangement = if (needsScroll) Arrangement.spacedBy(2.dp) else Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            for (i in 0 until BAND_COUNT) {
                val gain = editableGains.getOrElse(i) { 0f }
                val outputGain = effectiveGains.getOrElse(i) { 0f }
                val muted = state.bandMuted.getOrElse(i) { false }
                val bandAccent = if (muted) StudioBypassSlate else accent
                val bandAccentBright = if (muted) StudioBypassSlate else accentBright

                FaderChannel(
                    index = i,
                    freqLabel = DEFAULT_BAND_LABELS[i],
                    gainDb = gain,
                    interpolatedDb = if (state.dualMode) outputGain else null,
                    muted = muted,
                    accent = bandAccent,
                    accentBright = bandAccentBright,
                    onGainChange = { onBandGainChange(i, it) },
                    onReset = { onBandReset(i) },
                    onMuteToggle = { onBandMuteToggle(i) },
                    modifier = Modifier.width(faderWidth),
                )
            }
        }
    }
}

@Composable
private fun FaderChannel(
    index: Int,
    freqLabel: String,
    gainDb: Float,
    interpolatedDb: Float?,
    muted: Boolean,
    accent: Color,
    accentBright: Color,
    onGainChange: (Float) -> Unit,
    onReset: () -> Unit,
    onMuteToggle: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val haptics = LocalHapticFeedback.current
    val density = LocalDensity.current
    var wasAtZero by remember { mutableStateOf(abs(gainDb) < 0.05f) }
    var isDragging by remember { mutableStateOf(false) }

    val capHeightPx = with(density) { 26.dp.toPx() }
    val trackPadPx = capHeightPx / 2f + with(density) { 4.dp.toPx() }

    Column(
        modifier = modifier
            .padding(horizontal = 1.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        // Clickable dB readout (resets band to 0 dB)
        Box(
            modifier = Modifier
                .minimumInteractiveComponentSize()
                .height(28.dp)
                .clip(RoundedCornerShape(6.dp))
                .clickable(onClick = {
                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onReset()
                })
                .testTag("fader_reset_$index")
                .semantics { contentDescription = "Reset $freqLabel Hz band to 0 dB" },
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = if (muted) "OFF" else formatDb(gainDb),
                fontFamily = IbmPlexMonoFontFamily,
                fontSize = 10.sp,
                fontWeight = if (isDragging || abs(gainDb) >= 0.05f) FontWeight.SemiBold else FontWeight.Normal,
                color = when {
                    muted -> StudioTextDim
                    isDragging -> accentBright
                    abs(gainDb) >= 0.05f -> StudioText
                    else -> StudioTextDim
                },
                maxLines = 1,
                textAlign = TextAlign.Center,
            )
        }

        // Recessed vertical fader track
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(176.dp)
                .testTag("fader_track_$index")
                .semantics { contentDescription = "$freqLabel Hz equalizer fader at ${formatDb(gainDb)} dB" }
                .pointerInput(index) {
                    detectVerticalDragGestures(
                        onDragStart = {
                            isDragging = true
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        },
                        onDragEnd = { isDragging = false },
                        onDragCancel = { isDragging = false },
                        onVerticalDrag = { change, _ ->
                            change.consume()
                            val usable = (size.height - trackPadPx * 2f).coerceAtLeast(1f)
                            val y = (change.position.y - trackPadPx).coerceIn(0f, usable)
                            val raw = GAIN_MAX - (y / usable) * (GAIN_MAX - GAIN_MIN)
                            val snapped = if (abs(raw) <= SNAP_ZERO_THRESHOLD) 0f else raw
                            val atZero = snapped == 0f
                            if (atZero && !wasAtZero) {
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            }
                            wasAtZero = atZero
                            onGainChange(snapped.coerceIn(GAIN_MIN, GAIN_MAX))
                        },
                    )
                },
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val centerX = size.width / 2f
                val usableH = (size.height - trackPadPx * 2f).coerceAtLeast(1f)
                val zeroY = trackPadPx + usableH * 0.5f

                fun gainToY(g: Float): Float {
                    val t = (GAIN_MAX - g.coerceIn(GAIN_MIN, GAIN_MAX)) / (GAIN_MAX - GAIN_MIN)
                    return trackPadPx + t * usableH
                }

                // Calibrated side tick marks
                val ticks = listOf(15f, 12f, 6f, 0f, -6f, -12f, -15f)
                ticks.forEach { tDb ->
                    val ty = gainToY(tDb)
                    val isCenter = tDb == 0f
                    val tickW = if (isCenter) 9.dp.toPx() else 5.dp.toPx()
                    val tickColor = if (isCenter) StudioBorderStrong else Color(0xFF2B323E)
                    drawLine(
                        color = tickColor,
                        start = Offset(centerX - 6.dp.toPx() - tickW, ty),
                        end = Offset(centerX - 6.dp.toPx(), ty),
                        strokeWidth = if (isCenter) 1.5f else 1f,
                    )
                    drawLine(
                        color = tickColor,
                        start = Offset(centerX + 6.dp.toPx(), ty),
                        end = Offset(centerX + 6.dp.toPx() + tickW, ty),
                        strokeWidth = if (isCenter) 1.5f else 1f,
                    )
                }

                // Recessed slot groove
                val slotW = 6.dp.toPx()
                val slotLeft = centerX - slotW / 2f
                drawRoundRect(
                    color = StudioTrackRecess,
                    topLeft = Offset(slotLeft, trackPadPx - 2.dp.toPx()),
                    size = Size(slotW, usableH + 4.dp.toPx()),
                    cornerRadius = CornerRadius(3.dp.toPx(), 3.dp.toPx()),
                )
                drawRoundRect(
                    color = Color(0xFF1F2530),
                    topLeft = Offset(slotLeft, trackPadPx - 2.dp.toPx()),
                    size = Size(slotW, usableH + 4.dp.toPx()),
                    cornerRadius = CornerRadius(3.dp.toPx(), 3.dp.toPx()),
                    style = Stroke(width = 1f),
                )

                // Bipolar illuminated gain bar from 0 dB center
                val handleY = gainToY(gainDb)
                if (abs(gainDb) > 0.05f && !muted) {
                    val barTop = minOf(zeroY, handleY)
                    val barH = abs(handleY - zeroY)
                    drawRoundRect(
                        color = accent.copy(alpha = 0.85f),
                        topLeft = Offset(slotLeft + 1.dp.toPx(), barTop),
                        size = Size(slotW - 2.dp.toPx(), barH),
                        cornerRadius = CornerRadius(2.dp.toPx(), 2.dp.toPx()),
                    )
                }

                // Dual EQ live interpolated output marker (crisp white line)
                if (interpolatedDb != null && !muted) {
                    val iy = gainToY(interpolatedDb)
                    drawLine(
                        color = StudioTextPrimary,
                        start = Offset(centerX - 11.dp.toPx(), iy),
                        end = Offset(centerX + 11.dp.toPx(), iy),
                        strokeWidth = 2.dp.toPx(),
                    )
                }

                // Brushed aluminum-style vertical studio fader cap
                val capW = 28.dp.toPx()
                val capH = capHeightPx
                val capLeft = centerX - capW / 2f
                val capTop = handleY - capH / 2f

                // Cap drop shadow
                drawRoundRect(
                    color = Color.Black.copy(alpha = 0.5f),
                    topLeft = Offset(capLeft, capTop + 2.5.dp.toPx()),
                    size = Size(capW, capH),
                    cornerRadius = CornerRadius(5.dp.toPx(), 5.dp.toPx()),
                )

                // Metallic gradient body
                drawRoundRect(
                    brush = Brush.verticalGradient(
                        colors = listOf(FaderCapTop, FaderCapMid, FaderCapBottom),
                        startY = capTop,
                        endY = capTop + capH,
                    ),
                    topLeft = Offset(capLeft, capTop),
                    size = Size(capW, capH),
                    cornerRadius = CornerRadius(5.dp.toPx(), 5.dp.toPx()),
                )

                // Subtle rim highlight
                drawRoundRect(
                    color = if (isDragging) accentBright.copy(alpha = 0.8f) else Color(0xFF475061),
                    topLeft = Offset(capLeft, capTop),
                    size = Size(capW, capH),
                    cornerRadius = CornerRadius(5.dp.toPx(), 5.dp.toPx()),
                    style = Stroke(width = if (isDragging) 1.3.dp.toPx() else 0.9.dp.toPx()),
                )

                // Subtle knurled grooves above & below indicator
                drawLine(
                    color = Color.Black.copy(alpha = 0.35f),
                    start = Offset(capLeft + 5.dp.toPx(), handleY - 5.dp.toPx()),
                    end = Offset(capLeft + capW - 5.dp.toPx(), handleY - 5.dp.toPx()),
                    strokeWidth = 1f,
                )
                drawLine(
                    color = Color.Black.copy(alpha = 0.35f),
                    start = Offset(capLeft + 5.dp.toPx(), handleY + 5.dp.toPx()),
                    end = Offset(capLeft + capW - 5.dp.toPx(), handleY + 5.dp.toPx()),
                    strokeWidth = 1f,
                )

                // Glowing center indicator LED slit
                drawRoundRect(
                    color = if (muted) StudioTextDim else accentBright,
                    topLeft = Offset(capLeft + 4.dp.toPx(), handleY - 1.3.dp.toPx()),
                    size = Size(capW - 8.dp.toPx(), 2.6.dp.toPx()),
                    cornerRadius = CornerRadius(1.3.dp.toPx(), 1.3.dp.toPx()),
                )
            }
        }

        // Clickable frequency label (mutes/unmutes band)
        Box(
            modifier = Modifier
                .minimumInteractiveComponentSize()
                .height(28.dp)
                .clip(RoundedCornerShape(6.dp))
                .background(if (muted) Color(0xFF1A1F27) else Color.Transparent)
                .clickable(onClick = {
                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onMuteToggle()
                })
                .testTag("fader_freq_$index")
                .semantics { contentDescription = "Toggle mute for $freqLabel Hz band" },
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = freqLabel,
                fontFamily = IbmPlexMonoFontFamily,
                fontSize = 10.5.sp,
                fontWeight = FontWeight.Medium,
                color = if (muted) StudioTextDim else StudioTextMuted,
                maxLines = 1,
                textAlign = TextAlign.Center,
            )
        }
    }
}
