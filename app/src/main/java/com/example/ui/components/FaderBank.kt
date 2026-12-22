package com.example.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Density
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
import com.example.ui.theme.IbmPlexMonoFontFamily
import com.example.ui.theme.StudioColors
import com.example.ui.theme.StudioMotion
import com.example.ui.theme.StudioTheme
import com.example.ui.theme.liquidGlassSurface
import kotlinx.coroutines.channels.Channel
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.roundToInt

private const val TOTAL_CHANNELS = BAND_COUNT + 1 // 0 = VOL, 1..10 = EQ bands
private const val FADER_SETTLE_EPSILON = 0.03f
private const val VELOCITY_SETTLE_EPSILON = 0.35f // dB/s
private val FADER_TICKS = floatArrayOf(50f, 40f, 30f, 20f, 10f, 0f, -10f, -20f, -30f, -40f, -50f)
private val FADER_LABEL_SHAPE = RoundedCornerShape(8.dp)

/**
 * 10-band Liquid Glass precision scroll fader bank with an integrated Volume Gain (VOL) fader.
 *
 * Interaction model:
 * - Relative scrolling (no jumping when your finger touches down on a track).
 * - Velocity-sensitive vernier precision: slow drags move at ultra-fine ~0.18x ratio for exact
 *   0.1–0.5 dB tuning; faster swipes ramp smoothly up to 1.25x for quick full-range sweeps.
 * - Gentle inertial coast on flicks + crisp haptic 0.0 dB magnetic detent.
 * - ONE centralized 120 Hz VSync loop with GPU layer isolation for locked zero-lag redraws.
 */
@Composable
fun FaderBank(
    state: EqState,
    onBandGainChange: (bandIndex: Int, gainDb: Float) -> Unit,
    onBandReset: (bandIndex: Int) -> Unit,
    onBandMuteToggle: (bandIndex: Int) -> Unit,
    onInputGainChange: (gainDb: Float) -> Unit,
    onInputGainReset: () -> Unit,
    onGestureEnd: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val colors = StudioTheme.colors
    val density = LocalDensity.current

    val targetGains = remember { FloatArray(TOTAL_CHANNELS) }
    val targetInterp = remember { FloatArray(TOTAL_CHANNELS) }
    val displayGains = remember { FloatArray(TOTAL_CHANNELS) }
    val displayInterp = remember { FloatArray(TOTAL_CHANNELS) }
    val draggingFlags = remember { BooleanArray(TOTAL_CHANNELS) }
    val coastVelocities = remember { FloatArray(TOTAL_CHANNELS) } // dB / sec
    val initialized = remember { booleanArrayOf(false) }
    val animWake = remember { Channel<Unit>(Channel.CONFLATED) }
    var frameTick by remember { mutableIntStateOf(0) }

    val latestOnBandGain by rememberUpdatedState(onBandGainChange)
    val latestOnInputGain by rememberUpdatedState(onInputGainChange)
    val latestOnGestureEnd by rememberUpdatedState(onGestureEnd)

    var anyTargetChanged = false
    val blend = state.eqBlend.coerceIn(0f, 1f)
    val volEdit = state.editableInputGainDb()
    val volEff = if (state.dualMode) {
        (state.eq1InputGainDb + (state.eq2InputGainDb - state.eq1InputGainDb) * blend).coerceIn(GAIN_MIN, GAIN_MAX)
    } else {
        volEdit
    }
    if (targetGains[0] != volEdit || targetInterp[0] != volEff) anyTargetChanged = true
    targetGains[0] = volEdit
    targetInterp[0] = volEff
    if (!initialized[0]) {
        displayGains[0] = volEdit
        displayInterp[0] = volEff
    }
    for (i in 0 until BAND_COUNT) {
        val g1 = state.eq1Gains.getOrElse(i) { 0f }.coerceIn(GAIN_MIN, GAIN_MAX)
        val g2 = state.eq2Gains.getOrElse(i) { 0f }.coerceIn(GAIN_MIN, GAIN_MAX)
        val edit = if (state.dualMode && state.activeSlot == EqSlot.EQ2) g2 else g1
        val eff = if (state.bandMuted.getOrElse(i) { false }) {
            0f
        } else if (state.dualMode) {
            (g1 + (g2 - g1) * blend).coerceIn(GAIN_MIN, GAIN_MAX)
        } else {
            g1
        }
        val ch = i + 1
        if (targetGains[ch] != edit || targetInterp[ch] != eff) anyTargetChanged = true
        targetGains[ch] = edit
        targetInterp[ch] = eff
        if (!initialized[0]) {
            displayGains[ch] = edit
            displayInterp[ch] = eff
        }
    }
    initialized[0] = true

    SideEffect {
        if (anyTargetChanged) {
            animWake.trySend(Unit)
        }
    }

    LaunchedEffect(Unit) {
        for (signal in animWake) {
            var prevNanos = 0L
            while (true) {
                var needsMoreFrames = false
                withFrameNanos { nowNanos ->
                    val dt = if (prevNanos == 0L) {
                        1f / 120f
                    } else {
                        ((nowNanos - prevNanos) / 1_000_000_000f).coerceIn(1f / 240f, 0.05f)
                    }
                    prevNanos = nowNanos
                    val smoothAlpha = (1f - exp(-28f * dt)).coerceIn(0f, 1f)
                    val coastDecay = exp(-9.5f * dt)
                    var anyChanged = false

                    for (ch in 0 until TOTAL_CHANNELS) {
                        if (draggingFlags[ch]) {
                            coastVelocities[ch] = 0f
                            continue
                        }

                        // Inertial precision-scroll coasting after flick release
                        val vel = coastVelocities[ch]
                        if (abs(vel) > VELOCITY_SETTLE_EPSILON) {
                            val rawNext = (displayGains[ch] + vel * dt).coerceIn(GAIN_MIN, GAIN_MAX)
                            val snappedNext = if (abs(rawNext) <= 0.15f && abs(vel) < 6f) 0f else rawNext
                            val hitWall = (snappedNext == GAIN_MIN && vel < 0f) || (snappedNext == GAIN_MAX && vel > 0f)
                            displayGains[ch] = snappedNext
                            targetGains[ch] = snappedNext
                            coastVelocities[ch] = if (hitWall || snappedNext == 0f && abs(vel) < 6f) 0f else vel * coastDecay
                            val quantized = quantizeTenthDb(snappedNext)
                            if (ch == 0) {
                                latestOnInputGain(quantized)
                            } else {
                                latestOnBandGain(ch - 1, quantized)
                            }
                            anyChanged = true
                            if (abs(coastVelocities[ch]) > VELOCITY_SETTLE_EPSILON) {
                                needsMoreFrames = true
                            } else {
                                coastVelocities[ch] = 0f
                                latestOnGestureEnd()
                            }
                            continue
                        }

                        val gTarget = targetGains[ch]
                        val gCur = displayGains[ch]
                        if (gCur != gTarget) {
                            val diff = gTarget - gCur
                            val next = if (abs(diff) <= FADER_SETTLE_EPSILON) gTarget else gCur + diff * smoothAlpha
                            displayGains[ch] = next
                            anyChanged = true
                            if (next != gTarget) needsMoreFrames = true
                        }

                        val iTarget = targetInterp[ch]
                        val iCur = displayInterp[ch]
                        if (iCur != iTarget) {
                            val diff = iTarget - iCur
                            val next = if (abs(diff) <= FADER_SETTLE_EPSILON) iTarget else iCur + diff * smoothAlpha
                            displayInterp[ch] = next
                            anyChanged = true
                            if (next != iTarget) needsMoreFrames = true
                        }
                    }
                    if (anyChanged) frameTick++
                }
                if (!needsMoreFrames) break
            }
        }
    }

    val targetAccent = when {
        !state.eqEnabled -> colors.bypassSlate
        !state.dualMode -> colors.accentGreen
        state.activeSlot == EqSlot.EQ1 -> colors.accentCyan
        else -> colors.accentAmber
    }
    val targetAccentBright = when {
        !state.eqEnabled -> colors.bypassSlate
        !state.dualMode -> colors.accentGreenBright
        state.activeSlot == EqSlot.EQ1 -> if (colors.isDark) colors.accentCyanBright else colors.accentCyan
        else -> if (colors.isDark) colors.accentAmberBright else colors.accentAmber
    }
    val accent by animateColorAsState(
        targetValue = targetAccent,
        animationSpec = StudioMotion.ColorSpring,
        label = "fader_bank_accent",
    )
    val accentBright by animateColorAsState(
        targetValue = targetAccentBright,
        animationSpec = StudioMotion.ColorSpring,
        label = "fader_bank_accent_bright",
    )

    val style = remember(density, colors.isDark) { FaderDrawStyle(density, colors) }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .graphicsLayer()
            .liquidGlassSurface(colors = colors, cornerRadius = 22.dp)
            .padding(vertical = 11.dp, horizontal = 4.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(0.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FaderChannel(
                channelIndex = 0,
                label = "VOL",
                targetGain = volEdit,
                showDualMarker = state.dualMode,
                muted = false,
                colors = colors,
                accent = accent,
                accentBright = accentBright,
                displayGains = displayGains,
                displayInterp = displayInterp,
                draggingFlags = draggingFlags,
                coastVelocities = coastVelocities,
                frameTickProvider = { frameTick },
                onForceTick = { frameTick++ },
                onWakeLoop = { animWake.trySend(Unit) },
                style = style,
                trackHeightDp = 176f,
                slowRatio = 0.18f,
                fastRatio = 1.25f,
                hapticsEnabled = true,
                onGainChange = { g ->
                    draggingFlags[0] = true
                    displayGains[0] = g
                    targetGains[0] = g
                    onInputGainChange(g)
                },
                onDragFinish = { velDbPerSec ->
                    draggingFlags[0] = false
                    if (abs(velDbPerSec) > 10f) {
                        coastVelocities[0] = velDbPerSec.coerceIn(-120f, 120f)
                        animWake.trySend(Unit)
                    } else {
                        coastVelocities[0] = 0f
                        onGestureEnd()
                    }
                },
                onReset = {
                    coastVelocities[0] = 0f
                    onInputGainReset()
                },
                onLabelClick = {
                    coastVelocities[0] = 0f
                    onInputGainReset()
                },
                resetTag = "input_gain_reset",
                trackTag = "input_gain_track",
                labelTag = "input_gain_label",
                resetContentDesc = "Reset volume gain to 0 dB",
                trackContentDesc = "Precision scroll volume gain fader at ${formatDb(volEdit)} dB",
                labelContentDesc = "Reset volume gain to 0 dB",
                labelColor = if (abs(volEdit) >= 0.05f && state.eqEnabled) accentBright else colors.textPrimary,
                modifier = Modifier.weight(1f),
            )

            Box(
                modifier = Modifier
                    .padding(horizontal = 4.dp)
                    .width(1.dp)
                    .height(186.dp)
                    .background(colors.divider),
            )

            for (i in 0 until BAND_COUNT) {
                val ch = i + 1
                val muted = state.bandMuted.getOrElse(i) { false }
                val bandAccent = if (muted) colors.bypassSlate else accent
                val bandAccentBright = if (muted) colors.bypassSlate else accentBright
                val freqLabel = DEFAULT_BAND_LABELS[i]
                val targetGain = targetGains[ch]

                FaderChannel(
                    channelIndex = ch,
                    label = freqLabel,
                    targetGain = targetGain,
                    showDualMarker = state.dualMode,
                    muted = muted,
                    colors = colors,
                    accent = bandAccent,
                    accentBright = bandAccentBright,
                    displayGains = displayGains,
                    displayInterp = displayInterp,
                    draggingFlags = draggingFlags,
                    coastVelocities = coastVelocities,
                    frameTickProvider = { frameTick },
                    onForceTick = { frameTick++ },
                    onWakeLoop = { animWake.trySend(Unit) },
                    style = style,
                    trackHeightDp = 176f,
                    slowRatio = 0.18f,
                    fastRatio = 1.25f,
                    hapticsEnabled = true,
                    onGainChange = { g ->
                        draggingFlags[ch] = true
                        displayGains[ch] = g
                        targetGains[ch] = g
                        onBandGainChange(i, g)
                    },
                    onDragFinish = { velDbPerSec ->
                        draggingFlags[ch] = false
                        if (abs(velDbPerSec) > 10f) {
                            coastVelocities[ch] = velDbPerSec.coerceIn(-120f, 120f)
                            animWake.trySend(Unit)
                        } else {
                            coastVelocities[ch] = 0f
                            onGestureEnd()
                        }
                    },
                    onReset = {
                        coastVelocities[ch] = 0f
                        onBandReset(i)
                    },
                    onLabelClick = { onBandMuteToggle(i) },
                    resetTag = "fader_reset_$i",
                    trackTag = "fader_track_$i",
                    labelTag = "fader_freq_$i",
                    resetContentDesc = "Reset $freqLabel Hz band to 0 dB",
                    trackContentDesc = "Precision scroll $freqLabel Hz equalizer fader at ${formatDb(targetGain)} dB",
                    labelContentDesc = "Toggle mute for $freqLabel Hz band",
                    labelColor = if (muted) colors.textDim else colors.textMuted,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

private class FaderDrawStyle(density: Density, colors: StudioColors) {
    val dpPx = with(density) { 1.dp.toPx() }.coerceAtLeast(1f)
    val capHeightPx = with(density) { 25.dp.toPx() }
    val trackPadPx = capHeightPx / 2f + with(density) { 4.dp.toPx() }
    val slotWPx = with(density) { 5.dp.toPx() }
    val slotPadPx = with(density) { 2.dp.toPx() }
    val barInsetPx = with(density) { 0.8.dp.toPx() }
    val capMinWPx = with(density) { 18.dp.toPx() }
    val capMaxWPx = with(density) { 28.dp.toPx() }
    val capMarginPx = with(density) { 5.dp.toPx() }
    val capShadowOffsetPx = with(density) { 2.5.dp.toPx() }
    val groovePadPx = with(density) { 4.dp.toPx() }
    val grooveOffsetPx = with(density) { 4.5.dp.toPx() }
    val ledInsetPx = with(density) { 3.5.dp.toPx() }
    val ledHalfHPx = with(density) { 1.3.dp.toPx() }
    val ledHPx = with(density) { 2.6.dp.toPx() }
    val markerStrokePx = with(density) { 2.dp.toPx() }
    val maxTickOffsetPx = with(density) { 5.dp.toPx() }
    val maxShortTickPx = with(density) { 4.5.dp.toPx() }
    val maxCenterTickPx = with(density) { 8.dp.toPx() }

    val slotCorner = with(density) { CornerRadius(2.5.dp.toPx(), 2.5.dp.toPx()) }
    val slotStrokeHalf = 0.5f
    val slotStrokeCorner = with(density) {
        CornerRadius((2.5.dp.toPx() - slotStrokeHalf).coerceAtLeast(0f), (2.5.dp.toPx() - slotStrokeHalf).coerceAtLeast(0f))
    }
    val barCorner = with(density) { CornerRadius(1.7.dp.toPx(), 1.7.dp.toPx()) }
    val capCornerPx = with(density) { 8.dp.toPx() }
    val capCorner = CornerRadius(capCornerPx, capCornerPx)
    val ledCorner = with(density) { CornerRadius(1.3.dp.toPx(), 1.3.dp.toPx()) }
    val focusWashCorner = with(density) { CornerRadius(10.dp.toPx(), 10.dp.toPx()) }
    val slotOutlineStroke = Stroke(width = 1f)
    val capIdleStrokeW = with(density) { 1.dp.toPx() }
    val capActiveStrokeW = with(density) { 1.4.dp.toPx() }
    val capIdleStroke = Stroke(width = capIdleStrokeW)
    val capActiveStroke = Stroke(width = capActiveStrokeW)
    val capIdleCorner = CornerRadius((capCornerPx - capIdleStrokeW * 0.5f).coerceAtLeast(0f), (capCornerPx - capIdleStrokeW * 0.5f).coerceAtLeast(0f))
    val capActiveCorner = CornerRadius((capCornerPx - capActiveStrokeW * 0.5f).coerceAtLeast(0f), (capCornerPx - capActiveStrokeW * 0.5f).coerceAtLeast(0f))

    val capBrush = Brush.verticalGradient(
        colors = listOf(colors.capTop, colors.capMid, colors.capBottom),
        startY = 0f,
        endY = capHeightPx,
    )
}

@Composable
private fun FaderChannel(
    channelIndex: Int,
    label: String,
    targetGain: Float,
    showDualMarker: Boolean,
    muted: Boolean,
    colors: StudioColors,
    accent: Color,
    accentBright: Color,
    displayGains: FloatArray,
    displayInterp: FloatArray,
    draggingFlags: BooleanArray,
    coastVelocities: FloatArray,
    frameTickProvider: () -> Int,
    onForceTick: () -> Unit,
    onWakeLoop: () -> Unit,
    style: FaderDrawStyle,
    trackHeightDp: Float,
    slowRatio: Float,
    fastRatio: Float,
    hapticsEnabled: Boolean,
    onGainChange: (Float) -> Unit,
    onDragFinish: (velocityDbPerSec: Float) -> Unit,
    onReset: () -> Unit,
    onLabelClick: () -> Unit,
    resetTag: String,
    trackTag: String,
    labelTag: String,
    resetContentDesc: String,
    trackContentDesc: String,
    labelContentDesc: String,
    labelColor: Color,
    modifier: Modifier = Modifier,
) {
    val haptics = LocalHapticFeedback.current
    val latestOnGainChange by rememberUpdatedState(onGainChange)
    val latestOnDragFinish by rememberUpdatedState(onDragFinish)
    val latestTargetGain by rememberUpdatedState(targetGain)
    val latestSlowRatio by rememberUpdatedState(slowRatio)
    val latestFastRatio by rememberUpdatedState(fastRatio)
    val latestHapticsEnabled by rememberUpdatedState(hapticsEnabled)
    var wasAtZero by remember { mutableStateOf(abs(targetGain) < 0.05f) }
    var isDragging by remember { mutableStateOf(false) }

    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            modifier = Modifier
                .minimumInteractiveComponentSize()
                .height(26.dp)
                .clip(FADER_LABEL_SHAPE)
                .clickable(onClick = {
                    if (latestHapticsEnabled) haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onReset()
                })
                .testTag(resetTag)
                .semantics { contentDescription = resetContentDesc },
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = if (muted) "OFF" else formatCompactDb(targetGain),
                fontFamily = IbmPlexMonoFontFamily,
                fontSize = 8.5.sp,
                letterSpacing = (-0.4).sp,
                fontWeight = if (isDragging || abs(targetGain) >= 0.05f) FontWeight.SemiBold else FontWeight.Normal,
                color = when {
                    muted -> colors.textDim
                    isDragging -> accentBright
                    abs(targetGain) >= 0.05f -> colors.textPrimary
                    else -> colors.textDim
                },
                maxLines = 1,
                softWrap = false,
                textAlign = TextAlign.Center,
            )
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(trackHeightDp.dp)
                .testTag(trackTag)
                .semantics { contentDescription = trackContentDesc }
                .pointerInput(channelIndex) {
                    val velocityTracker = VelocityTracker()
                    var virtualGain = latestTargetGain
                    var lastEmitted = latestTargetGain
                    var lastEventTimeMs = 0L

                    detectVerticalDragGestures(
                        onDragStart = {
                            isDragging = true
                            coastVelocities[channelIndex] = 0f
                            draggingFlags[channelIndex] = true
                            velocityTracker.resetTracking()
                            virtualGain = displayGains[channelIndex]
                            lastEmitted = virtualGain
                            lastEventTimeMs = 0L
                            wasAtZero = abs(virtualGain) < 0.05f
                            if (latestHapticsEnabled) {
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            }
                            onForceTick()
                        },
                        onDragEnd = {
                            val pxPerSec = velocityTracker.calculateVelocity().y
                            val usable = (size.height - style.trackPadPx * 2f).coerceAtLeast(1f)
                            val baseDbPerPx = (GAIN_MAX - GAIN_MIN) / usable
                            val speedDpPerSec = abs(pxPerSec) / style.dpPx
                            val ratio = precisionRatioForSpeed(speedDpPerSec, latestSlowRatio, latestFastRatio)
                            // Scrolling UP (negative y velocity) increases gain
                            val dbPerSec = (-pxPerSec * baseDbPerPx * ratio)
                            isDragging = false
                            latestOnDragFinish(dbPerSec)
                            onWakeLoop()
                        },
                        onDragCancel = {
                            isDragging = false
                            latestOnDragFinish(0f)
                            onWakeLoop()
                        },
                        onVerticalDrag = { change, dragAmount ->
                            change.consume()
                            velocityTracker.addPosition(change.uptimeMillis, change.position)
                            val usable = (size.height - style.trackPadPx * 2f).coerceAtLeast(1f)
                            val baseDbPerPx = (GAIN_MAX - GAIN_MIN) / usable

                            val dtSec = if (lastEventTimeMs == 0L) {
                                1f / 120f
                            } else {
                                ((change.uptimeMillis - lastEventTimeMs) / 1000f).coerceIn(1f / 240f, 0.05f)
                            }
                            lastEventTimeMs = change.uptimeMillis

                            // Velocity-sensitive precision ratio: fine micro-steps when scrolling slowly,
                            // smooth acceleration when swiping quickly across the range.
                            val speedDpPerSec = (abs(dragAmount) / style.dpPx) / dtSec
                            val ratio = precisionRatioForSpeed(speedDpPerSec, latestSlowRatio, latestFastRatio)
                            val deltaDb = -dragAmount * baseDbPerPx * ratio

                            virtualGain = (virtualGain + deltaDb).coerceIn(GAIN_MIN, GAIN_MAX)
                            val snapped = if (abs(virtualGain) <= SNAP_ZERO_THRESHOLD) 0f else virtualGain
                            val quantized = quantizeTenthDb(snapped)

                            val atZero = quantized == 0f
                            if (atZero && !wasAtZero && latestHapticsEnabled) {
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            }
                            wasAtZero = atZero

                            displayGains[channelIndex] = snapped
                            onForceTick()
                            if (abs(quantized - lastEmitted) >= 0.05f || (atZero && lastEmitted != 0f)) {
                                lastEmitted = quantized
                                latestOnGainChange(quantized)
                            }
                        },
                    )
                },
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val _tick = frameTickProvider()
                val centerX = size.width / 2f
                val usableH = (size.height - style.trackPadPx * 2f).coerceAtLeast(1f)
                val zeroY = style.trackPadPx + usableH * 0.5f

                fun gainToY(g: Float): Float {
                    val t = (GAIN_MAX - g.coerceIn(GAIN_MIN, GAIN_MAX)) / (GAIN_MAX - GAIN_MIN)
                    return style.trackPadPx + t * usableH
                }

                // Soft glowing focus column while actively precision-scrolling this fader
                if (isDragging) {
                    drawRoundRect(
                        color = accentBright.copy(alpha = if (colors.isDark) 0.10f else 0.12f),
                        topLeft = Offset(1f, style.trackPadPx - 8f),
                        size = Size((size.width - 2f).coerceAtLeast(0f), usableH + 16f),
                        cornerRadius = style.focusWashCorner,
                    )
                }

                // Calibrated tick marks
                val tickOffset = (size.width * 0.14f).coerceAtMost(style.maxTickOffsetPx)
                val shortTick = (size.width * 0.12f).coerceAtMost(style.maxShortTickPx)
                val centerTick = (size.width * 0.2f).coerceAtMost(style.maxCenterTickPx)
                for (tDb in FADER_TICKS) {
                    val ty = gainToY(tDb)
                    val isCenter = tDb == 0f
                    val tickW = if (isCenter) centerTick else shortTick
                    val tickColor = if (isCenter) colors.tickCenter else colors.tickMinor
                    val strokeW = if (isCenter) 1.5f else 1f
                    drawLine(
                        color = tickColor,
                        start = Offset(centerX - tickOffset - tickW, ty),
                        end = Offset(centerX - tickOffset, ty),
                        strokeWidth = strokeW,
                    )
                    drawLine(
                        color = tickColor,
                        start = Offset(centerX + tickOffset, ty),
                        end = Offset(centerX + tickOffset + tickW, ty),
                        strokeWidth = strokeW,
                    )
                }

                // Frosted recessed track slot
                val slotLeft = centerX - style.slotWPx / 2f
                val slotHeight = usableH + style.slotPadPx * 2f
                drawRoundRect(
                    color = colors.trackRecess,
                    topLeft = Offset(slotLeft, style.trackPadPx - style.slotPadPx),
                    size = Size(style.slotWPx, slotHeight),
                    cornerRadius = style.slotCorner,
                )
                drawRoundRect(
                    color = colors.trackOutline,
                    topLeft = Offset(slotLeft + style.slotStrokeHalf, style.trackPadPx - style.slotPadPx + style.slotStrokeHalf),
                    size = Size(style.slotWPx - style.slotStrokeHalf * 2f, slotHeight - style.slotStrokeHalf * 2f),
                    cornerRadius = style.slotStrokeCorner,
                    style = style.slotOutlineStroke,
                )

                // Bipolar luminous liquid gain bar
                val shownGain = if (_tick >= 0) displayGains[channelIndex] else targetGain
                val handleY = gainToY(shownGain)
                if (abs(shownGain) > 0.05f && !muted) {
                    val barTop = minOf(zeroY, handleY)
                    val barH = abs(handleY - zeroY)
                    drawRoundRect(
                        color = accent.copy(alpha = 0.88f),
                        topLeft = Offset(slotLeft + style.barInsetPx, barTop),
                        size = Size(style.slotWPx - style.barInsetPx * 2f, barH),
                        cornerRadius = style.barCorner,
                    )
                }

                val capW = (size.width - style.capMarginPx).coerceIn(style.capMinWPx, style.capMaxWPx)

                // Dual EQ live interpolated marker
                if (showDualMarker && !muted && _tick >= 0) {
                    val iy = gainToY(displayInterp[channelIndex])
                    val markerHalf = capW * 0.44f
                    drawLine(
                        color = colors.textPrimary,
                        start = Offset(centerX - markerHalf, iy),
                        end = Offset(centerX + markerHalf, iy),
                        strokeWidth = style.markerStrokePx,
                    )
                }

                val capH = style.capHeightPx
                val capLeft = centerX - capW / 2f
                val capTop = handleY - capH / 2f

                drawRoundRect(
                    color = colors.glassShadow,
                    topLeft = Offset(capLeft, capTop + style.capShadowOffsetPx),
                    size = Size(capW, capH),
                    cornerRadius = style.capCorner,
                )
                translate(top = capTop) {
                    drawRoundRect(
                        brush = style.capBrush,
                        topLeft = Offset(capLeft, 0f),
                        size = Size(capW, capH),
                        cornerRadius = style.capCorner,
                    )
                }
                val capHalfSw = if (isDragging) style.capActiveStrokeW * 0.5f else style.capIdleStrokeW * 0.5f
                drawRoundRect(
                    color = if (isDragging) accentBright.copy(alpha = 0.9f) else colors.capBorderIdle,
                    topLeft = Offset(capLeft + capHalfSw, capTop + capHalfSw),
                    size = Size((capW - capHalfSw * 2f).coerceAtLeast(0f), (capH - capHalfSw * 2f).coerceAtLeast(0f)),
                    cornerRadius = if (isDragging) style.capActiveCorner else style.capIdleCorner,
                    style = if (isDragging) style.capActiveStroke else style.capIdleStroke,
                )

                // Subtle specular glass grooves
                drawLine(
                    color = colors.capGroove,
                    start = Offset(capLeft + style.groovePadPx, handleY - style.grooveOffsetPx),
                    end = Offset(capLeft + capW - style.groovePadPx, handleY - style.grooveOffsetPx),
                    strokeWidth = 1f,
                )
                drawLine(
                    color = colors.capGroove,
                    start = Offset(capLeft + style.groovePadPx, handleY + style.grooveOffsetPx),
                    end = Offset(capLeft + capW - style.groovePadPx, handleY + style.grooveOffsetPx),
                    strokeWidth = 1f,
                )

                // Glowing crystal core indicator bar
                drawRoundRect(
                    color = if (muted) colors.textDim else accentBright,
                    topLeft = Offset(capLeft + style.ledInsetPx, handleY - style.ledHalfHPx),
                    size = Size(capW - style.ledInsetPx * 2f, style.ledHPx),
                    cornerRadius = style.ledCorner,
                )
            }
        }

        Box(
            modifier = Modifier
                .minimumInteractiveComponentSize()
                .height(26.dp)
                .clip(FADER_LABEL_SHAPE)
                .background(if (muted) colors.mutedChipBg else Color.Transparent)
                .clickable(onClick = {
                    if (latestHapticsEnabled) haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onLabelClick()
                })
                .testTag(labelTag)
                .semantics { contentDescription = labelContentDesc },
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = label,
                fontFamily = IbmPlexMonoFontFamily,
                fontSize = 9.sp,
                letterSpacing = (-0.2).sp,
                fontWeight = if (channelIndex == 0) FontWeight.SemiBold else FontWeight.Medium,
                color = labelColor,
                maxLines = 1,
                softWrap = false,
                textAlign = TextAlign.Center,
            )
        }
    }
}

/**
 * Velocity-sensitive vernier precision curve:
 * - Very slow scroll (<= 110 dp/s): 0.18x ultra-fine precision (~0.12 dB per dp)
 * - Normal scroll (350 dp/s): ~0.48x comfortable precision
 * - Fast flick (>= 680 dp/s): ramps smoothly up to 1.25x for quick sweeps
 */
private fun precisionRatioForSpeed(
    speedDpPerSec: Float,
    slowRatio: Float = 0.18f,
    fastRatio: Float = 1.25f,
): Float {
    val lo = slowRatio.coerceIn(0.05f, 0.60f)
    val hi = fastRatio.coerceIn(lo, 2.50f)
    return when {
        speedDpPerSec <= 110f -> lo
        speedDpPerSec >= 680f -> hi
        else -> {
            val t = ((speedDpPerSec - 110f) / (680f - 110f)).coerceIn(0f, 1f)
            // Smooth cubic ease-in so low speeds stay remarkably steady and controllable
            lo + (hi - lo) * (t * t)
        }
    }
}

private fun quantizeTenthDb(value: Float): Float =
    ((value * 10f).roundToInt() / 10f).coerceIn(GAIN_MIN, GAIN_MAX)

private fun formatCompactDb(db: Float): String {
    val rounded = if (abs(db) < 0.05f) 0f else db
    if (rounded == 0f) return "0.0"
    val sign = if (rounded > 0f) "+" else ""
    return if (abs(rounded) >= 10f) {
        "$sign${"%.0f".format(rounded)}"
    } else {
        "$sign${"%.1f".format(rounded)}"
    }
}
