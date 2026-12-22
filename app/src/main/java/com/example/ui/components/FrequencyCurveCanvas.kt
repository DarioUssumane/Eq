package com.example.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.audio.BiquadResponseEvaluator
import com.example.model.BAND_COUNT
import com.example.model.DEFAULT_BAND_FREQUENCIES
import com.example.model.DISPLAY_DB_RANGE
import com.example.model.EqSlot
import com.example.model.EqState
import com.example.model.GAIN_MAX
import com.example.model.GAIN_MIN
import com.example.model.SNAP_ZERO_THRESHOLD
import com.example.model.formatDb
import com.example.model.formatFrequency
import com.example.ui.theme.IbmPlexMonoFontFamily
import com.example.ui.theme.StudioColors
import com.example.ui.theme.StudioMotion
import com.example.ui.theme.StudioTheme
import com.example.ui.theme.liquidGlassSurface
import kotlinx.coroutines.channels.Channel
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.ln

private const val MIN_FREQ = 20.0
private const val MAX_FREQ = 20000.0
private const val RESPONSE_POINTS = 96
private const val CURVE_SETTLE_EPSILON = 0.03f
private val LOG_FREQ_RANGE = ln(MAX_FREQ / MIN_FREQ)
private val GRID_FREQS = floatArrayOf(30f, 50f, 100f, 200f, 500f, 1000f, 2000f, 5000f, 10000f, 20000f)
private val GRID_FREQ_LABELS = listOf("30", "50", "100", "200", "500", "1k", "2k", "5k", "10k", "20k")
private val GRID_DBS = floatArrayOf(-50f, -25f, 0f, 25f, 50f)
private val GRID_DB_LABELS = listOf("-50", "-25", "0", "+25", "+50")
private val CARD_SHAPE = RoundedCornerShape(22.dp)

@Composable
fun FrequencyCurveCanvas(
    state: EqState,
    sampleRate: Int,
    onBandGainChange: (bandIndex: Int, gainDb: Float) -> Unit,
    onBandReset: (bandIndex: Int) -> Unit,
    onGestureEnd: () -> Unit = {},
    modifier: Modifier = Modifier,
    height: Dp = 256.dp,
    visualizerTargets: FloatArray? = null,
    isVisualizerPlaying: Boolean = false,
    volumeRatio: Float = 1f,
) {
    val colors = StudioTheme.colors
    val haptics = LocalHapticFeedback.current
    val textMeasurer = rememberTextMeasurer()
    val density = LocalDensity.current

    var draggedBand by remember { mutableIntStateOf(-1) }
    var lastSnapZero by remember { mutableStateOf(false) }

    val targetOutputGains = remember { FloatArray(BAND_COUNT) }
    val targetEditableGains = remember { FloatArray(BAND_COUNT) }
    val targetEq1Gains = remember { FloatArray(BAND_COUNT) }
    val targetEq2Gains = remember { FloatArray(BAND_COUNT) }

    val displayOutputGains = remember { FloatArray(BAND_COUNT) }
    val displayEditableGains = remember { FloatArray(BAND_COUNT) }
    val displayEq1Gains = remember { FloatArray(BAND_COUNT) }
    val displayEq2Gains = remember { FloatArray(BAND_COUNT) }

    val initialized = remember { booleanArrayOf(false) }
    val animWake = remember { Channel<Unit>(Channel.CONFLATED) }
    var curveFrameTick by remember { mutableIntStateOf(0) }

    val outputCurve = remember { FloatArray(RESPONSE_POINTS) }
    val eq1Curve = remember { FloatArray(RESPONSE_POINTS) }
    val eq2Curve = remember { FloatArray(RESPONSE_POINTS) }
    val strokePath = remember { Path() }
    val fillPath = remember { Path() }
    val dashEffect = remember { PathEffect.dashPathEffect(floatArrayOf(10f, 7f), 0f) }

    val latestState by rememberUpdatedState(state)
    val latestOnGainChange by rememberUpdatedState(onBandGainChange)
    val latestOnBandReset by rememberUpdatedState(onBandReset)
    val latestOnGestureEnd by rememberUpdatedState(onGestureEnd)
    val latestDraggedBand by rememberUpdatedState(draggedBand)

    var anyTargetChanged = false
    val blend = state.eqBlend.coerceIn(0f, 1f)
    for (i in 0 until BAND_COUNT) {
        val g1 = state.eq1Gains.getOrElse(i) { 0f }.coerceIn(GAIN_MIN, GAIN_MAX)
        val g2 = state.eq2Gains.getOrElse(i) { 0f }.coerceIn(GAIN_MIN, GAIN_MAX)
        val muted = state.bandMuted.getOrElse(i) { false }
        val eff = when {
            muted -> 0f
            state.dualMode -> (g1 + (g2 - g1) * blend).coerceIn(GAIN_MIN, GAIN_MAX)
            else -> g1
        }
        val edit = if (state.dualMode && state.activeSlot == EqSlot.EQ2) g2 else g1
        if (targetEq1Gains[i] != g1 || targetEq2Gains[i] != g2 ||
            targetOutputGains[i] != eff || targetEditableGains[i] != edit
        ) {
            anyTargetChanged = true
        }
        targetEq1Gains[i] = g1
        targetEq2Gains[i] = g2
        targetOutputGains[i] = eff
        targetEditableGains[i] = edit
        if (!initialized[0]) {
            displayEq1Gains[i] = g1
            displayEq2Gains[i] = g2
            displayOutputGains[i] = eff
            displayEditableGains[i] = edit
        }
    }
    if (!initialized[0]) {
        initialized[0] = true
        anyTargetChanged = true
        BiquadResponseEvaluator.evaluateInto(displayOutputGains, DEFAULT_BAND_FREQUENCIES, outputCurve)
        BiquadResponseEvaluator.evaluateInto(displayEq1Gains, DEFAULT_BAND_FREQUENCIES, eq1Curve)
        BiquadResponseEvaluator.evaluateInto(displayEq2Gains, DEFAULT_BAND_FREQUENCIES, eq2Curve)
    }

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
                val activeDrag = latestDraggedBand
                val isDual = latestState.dualMode

                withFrameNanos { nowNanos ->
                    val dt = if (prevNanos == 0L) {
                        1f / 120f
                    } else {
                        ((nowNanos - prevNanos) / 1_000_000_000f).coerceIn(1f / 240f, 0.05f)
                    }
                    prevNanos = nowNanos

                    val smoothAlpha = (1f - exp(-28f * dt)).coerceIn(0f, 1f)
                    var outputDirty = false
                    var eq1Dirty = false
                    var eq2Dirty = false

                    for (i in 0 until BAND_COUNT) {
                        val alpha = if (i == activeDrag) 1f else smoothAlpha

                        val effTarget = targetOutputGains[i]
                        val effCur = displayOutputGains[i]
                        if (effCur != effTarget) {
                            val effNext = stepToward(effCur, effTarget, alpha)
                            displayOutputGains[i] = effNext
                            outputDirty = true
                            if (effNext != effTarget) needsMoreFrames = true
                        }

                        val editTarget = targetEditableGains[i]
                        val editCur = displayEditableGains[i]
                        if (editCur != editTarget) {
                            val editNext = stepToward(editCur, editTarget, alpha)
                            displayEditableGains[i] = editNext
                            outputDirty = true
                            if (editNext != editTarget) needsMoreFrames = true
                        }

                        if (isDual) {
                            val g1Target = targetEq1Gains[i]
                            val g1Cur = displayEq1Gains[i]
                            if (g1Cur != g1Target) {
                                val g1Next = stepToward(g1Cur, g1Target, alpha)
                                displayEq1Gains[i] = g1Next
                                eq1Dirty = true
                                if (g1Next != g1Target) needsMoreFrames = true
                            }

                            val g2Target = targetEq2Gains[i]
                            val g2Cur = displayEq2Gains[i]
                            if (g2Cur != g2Target) {
                                val g2Next = stepToward(g2Cur, g2Target, alpha)
                                displayEq2Gains[i] = g2Next
                                eq2Dirty = true
                                if (g2Next != g2Target) needsMoreFrames = true
                            }
                        } else {
                            displayEq1Gains[i] = targetEq1Gains[i]
                            displayEq2Gains[i] = targetEq2Gains[i]
                        }
                    }

                    if (outputDirty) {
                        BiquadResponseEvaluator.evaluateInto(displayOutputGains, DEFAULT_BAND_FREQUENCIES, outputCurve)
                    }
                    if (isDual && eq1Dirty) {
                        BiquadResponseEvaluator.evaluateInto(displayEq1Gains, DEFAULT_BAND_FREQUENCIES, eq1Curve)
                    }
                    if (isDual && eq2Dirty) {
                        BiquadResponseEvaluator.evaluateInto(displayEq2Gains, DEFAULT_BAND_FREQUENCIES, eq2Curve)
                    }
                    if (outputDirty || eq1Dirty || eq2Dirty) {
                        curveFrameTick++
                    }
                }
                if (!needsMoreFrames) break
            }
        }
    }

    val barCount = visualizerTargets?.size ?: 0
    val smoothedBars = remember(barCount) { FloatArray(barCount) }
    var visualizerFrameTick by remember { mutableIntStateOf(0) }
    var hasVisibleBars by remember { mutableStateOf(false) }
    val latestVolumeRatio by rememberUpdatedState(volumeRatio.coerceIn(0f, 1f))
    val hasVolume = volumeRatio > 0f

    LaunchedEffect(isVisualizerPlaying, visualizerTargets, state.eqEnabled, hasVolume) {
        if (visualizerTargets == null || barCount == 0) return@LaunchedEffect
        if (!state.eqEnabled) {
            smoothedBars.fill(0f)
            hasVisibleBars = false
            visualizerFrameTick++
            return@LaunchedEffect
        }
        val activeTarget = isVisualizerPlaying && hasVolume
        if (!activeTarget && !hasVisibleBars) return@LaunchedEffect

        var prevNanos = 0L
        while (true) {
            var peak = 0f
            val volScale = latestVolumeRatio
            val shouldShow = isVisualizerPlaying && volScale > 0f
            withFrameNanos { nowNanos ->
                val dt = if (prevNanos == 0L) {
                    1f / 120f
                } else {
                    ((nowNanos - prevNanos) / 1_000_000_000f).coerceIn(1f / 240f, 0.05f)
                }
                prevNanos = nowNanos

                val attackAlpha = (1f - exp(-24f * dt)).coerceIn(0f, 1f)
                val releaseAlpha = (1f - exp(-8.5f * dt)).coerceIn(0f, 1f)

                for (i in 0 until barCount) {
                    val target = if (shouldShow) visualizerTargets[i] * volScale else 0f
                    val current = smoothedBars[i]
                    val alpha = if (target > current) attackAlpha else releaseAlpha
                    val next = current + (target - current) * alpha
                    val clean = if (next < 0.003f && target == 0f) 0f else next
                    smoothedBars[i] = clean
                    if (clean > peak) peak = clean
                }
                visualizerFrameTick++
            }
            val stillVisible = peak > 0.003f
            hasVisibleBars = stillVisible
            if (!shouldShow && !stillVisible) break
        }
    }

    val targetNodeAccent = when {
        !state.eqEnabled -> colors.bypassSlate
        !state.dualMode -> colors.accentGreen
        state.activeSlot == EqSlot.EQ1 -> if (colors.isDark) colors.accentCyanBright else colors.accentCyan
        else -> if (colors.isDark) colors.accentAmberBright else colors.accentAmber
    }
    val nodeAccent by animateColorAsState(
        targetValue = targetNodeAccent,
        animationSpec = StudioMotion.ColorSpring,
        label = "curve_node_accent",
    )
    val eq1LineColor by animateColorAsState(
        targetValue = if (state.eqEnabled) {
            colors.accentCyan.copy(alpha = if (state.activeSlot == EqSlot.EQ1) 0.95f else 0.55f)
        } else {
            colors.bypassSlate.copy(alpha = 0.4f)
        },
        animationSpec = StudioMotion.ColorSpring,
        label = "eq1_line_color",
    )
    val eq2LineColor by animateColorAsState(
        targetValue = if (state.eqEnabled) {
            colors.accentAmber.copy(alpha = if (state.activeSlot == EqSlot.EQ2) 0.95f else 0.55f)
        } else {
            colors.bypassSlate.copy(alpha = 0.4f)
        },
        animationSpec = StudioMotion.ColorSpring,
        label = "eq2_line_color",
    )
    val primaryLineColor by animateColorAsState(
        targetValue = if (state.eqEnabled) colors.curvePrimary else colors.bypassSlate,
        animationSpec = StudioMotion.ColorSpring,
        label = "primary_line_color",
    )
    val dragHaloProgress by animateFloatAsState(
        targetValue = if (draggedBand >= 0) 1f else 0f,
        animationSpec = StudioMotion.PressSpring,
        label = "curve_drag_halo",
    )

    val axisStyle = remember(colors.textDim) {
        TextStyle(
            fontFamily = IbmPlexMonoFontFamily,
            fontSize = 9.5.sp,
            color = colors.textDim,
            fontWeight = FontWeight.Medium,
        )
    }
    val tooltipStyle = remember(colors.textPrimary) {
        TextStyle(
            fontFamily = IbmPlexMonoFontFamily,
            fontSize = 10.5.sp,
            color = colors.textPrimary,
            fontWeight = FontWeight.SemiBold,
        )
    }

    val freqLayouts = remember(textMeasurer, axisStyle) {
        GRID_FREQ_LABELS.map { textMeasurer.measure(it, axisStyle) }
    }
    val dbLayouts = remember(textMeasurer, axisStyle) {
        GRID_DB_LABELS.map { textMeasurer.measure(it, axisStyle) }
    }
    val tooltipCache = remember(colors.isDark) { TooltipLayoutCache() }

    val padLeftPx = remember(density) { with(density) { 30.dp.toPx() } }
    val padRightPx = remember(density) { with(density) { 12.dp.toPx() } }
    val padTopPx = remember(density) { with(density) { 18.dp.toPx() } }
    val padBottomPx = remember(density) { with(density) { 22.dp.toPx() } }
    val hitRadiusPx = remember(density) { with(density) { 28.dp.toPx() } }
    val capHPx = remember(density) { with(density) { 2.dp.toPx() } }
    val maxGapPx = remember(density) { with(density) { 3.dp.toPx() } }
    val freqLabelOffsetPx = remember(density) { with(density) { 5.dp.toPx() } }
    val dbPadRightPx = remember(density) { with(density) { 5.dp.toPx() } }
    val nodeRadiusBasePx = remember(density) { with(density) { 5.2.dp.toPx() } }
    val nodeRadiusDragDeltaPx = remember(density) { with(density) { 1.8.dp.toPx() } }
    val nodeOutlinePadPx = remember(density) { with(density) { 2.dp.toPx() } }
    val haloMaxRadiusPx = remember(density) { with(density) { 16.dp.toPx() } }
    val tooltipPadXPx = remember(density) { with(density) { 8.dp.toPx() } }
    val tooltipPadYPx = remember(density) { with(density) { 4.5.dp.toPx() } }
    val tooltipMarginPx = remember(density) { with(density) { 14.dp.toPx() } }
    val tooltipCorner = remember(density) { with(density) { CornerRadius(10.dp.toPx(), 10.dp.toPx()) } }
    val plotCorner = remember(density) { with(density) { CornerRadius(14.dp.toPx(), 14.dp.toPx()) } }

    val primaryStroke = remember(density) {
        with(density) { Stroke(width = 2.6.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round) }
    }
    val primaryDashedStroke = remember(density, dashEffect) {
        with(density) {
            Stroke(width = 2.4.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round, pathEffect = dashEffect)
        }
    }
    val refActiveStroke = remember(density, dashEffect) {
        with(density) {
            Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round, pathEffect = dashEffect)
        }
    }
    val refInactiveStroke = remember(density, dashEffect) {
        with(density) {
            Stroke(width = 1.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round, pathEffect = dashEffect)
        }
    }
    val mutedNodeStroke = remember(density) { with(density) { Stroke(width = 1.5.dp.toPx()) } }
    val tooltipBorderStroke = remember(density) { with(density) { Stroke(width = 1.dp.toPx()) } }
    val brushCache = remember { CurveBrushCache() }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(height)
            .graphicsLayer()
            .liquidGlassSurface(colors = colors, cornerRadius = 22.dp)
            .clip(CARD_SHAPE)
            .testTag("frequency_curve_canvas")
            .semantics { contentDescription = "Interactive 10-band frequency response curve" }
            .pointerInput(Unit) {
                detectTapGestures(
                    onDoubleTap = { pos ->
                        val plotW = (size.width - padLeftPx - padRightPx).coerceAtLeast(1f)
                        val plotH = (size.height - padTopPx - padBottomPx).coerceAtLeast(1f)
                        val idx = findNearestBand(pos, displayEditableGains, padLeftPx, padTopPx, plotW, plotH, hitRadiusPx * 1.25f)
                        if (idx >= 0) {
                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                            latestOnBandReset(idx)
                        }
                    }
                )
            }
            .pointerInput(Unit) {
                detectDragGestures(
                    onDragStart = { start ->
                        val plotW = (size.width - padLeftPx - padRightPx).coerceAtLeast(1f)
                        val plotH = (size.height - padTopPx - padBottomPx).coerceAtLeast(1f)
                        val nearest = findNearestBand(start, displayEditableGains, padLeftPx, padTopPx, plotW, plotH, hitRadiusPx * 1.4f)
                        draggedBand = nearest
                        lastSnapZero = nearest >= 0 && abs(displayEditableGains[nearest]) < 0.05f
                        if (nearest >= 0) {
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        }
                    },
                    onDragEnd = {
                        if (draggedBand >= 0) latestOnGestureEnd()
                        draggedBand = -1
                    },
                    onDragCancel = {
                        if (draggedBand >= 0) latestOnGestureEnd()
                        draggedBand = -1
                    },
                    onDrag = { change, _ ->
                        val idx = draggedBand
                        if (idx >= 0) {
                            change.consume()
                            val plotH = (size.height - padTopPx - padBottomPx).coerceAtLeast(1f)
                            val rawDb = yToDb(change.position.y, padTopPx, plotH)
                            val clamped = rawDb.coerceIn(GAIN_MIN, GAIN_MAX)
                            val snapped = if (abs(clamped) <= SNAP_ZERO_THRESHOLD) 0f else clamped
                            val atZero = snapped == 0f
                            if (atZero && !lastSnapZero) {
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            }
                            lastSnapZero = atZero
                            latestOnGainChange(idx, snapped)
                        }
                    },
                )
            },
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val _curveTick = curveFrameTick
            val _visTick = visualizerFrameTick

            val plotLeft = padLeftPx
            val plotRight = size.width - padRightPx
            val plotTop = padTopPx
            val plotBottom = size.height - padBottomPx
            val plotW = (plotRight - plotLeft).coerceAtLeast(1f)
            val plotH = (plotBottom - plotTop).coerceAtLeast(1f)
            val zeroY = dbToY(0f, plotTop, plotH)

            brushCache.ensureUpdated(
                plotLeft, plotRight, plotTop, plotBottom, plotCorner.x, state.dualMode, colors,
            )

            // 1. Soft translucent glass plot pane
            drawRoundRect(
                brush = brushCache.vignetteBrush,
                topLeft = Offset(plotLeft, plotTop),
                size = Size(plotW, plotH),
                cornerRadius = plotCorner,
            )

            // Clip bars & interior grid cleanly to the rounded plot corners
            clipPath(brushCache.plotClipPath) {
                // 1b. Live spectrum visualizer glowing gently through the glass
                if (_visTick >= 0 && barCount > 0 && hasVisibleBars && state.eqEnabled) {
                    val slotW = plotW / barCount
                    val gap = (slotW * 0.28f).coerceIn(1f, maxGapPx)
                    val barW = (slotW - gap).coerceAtLeast(1.2f)
                    val corner = CornerRadius(barW * 0.48f, barW * 0.48f)
                    val barBrush = brushCache.barBrush
                    val capColor = colors.textPrimary.copy(alpha = if (colors.isDark) 0.28f else 0.22f)
                    val maxBarH = plotH * 0.9f

                    for (i in 0 until barCount) {
                        val level = smoothedBars[i]
                        if (level <= 0.003f) continue
                        val bh = (level * maxBarH).coerceAtLeast(2f)
                        val bx = plotLeft + i * slotW + gap * 0.5f
                        val by = plotBottom - bh
                        drawRoundRect(
                            brush = barBrush,
                            topLeft = Offset(bx, by),
                            size = Size(barW, bh),
                            cornerRadius = corner,
                        )
                        if (bh > capHPx * 2f) {
                            drawRoundRect(
                                color = capColor,
                                topLeft = Offset(bx, by),
                                size = Size(barW, capHPx),
                                cornerRadius = corner,
                            )
                        }
                    }
                }

                // 2a. Logarithmic frequency grid lines
                for (idx in GRID_FREQS.indices) {
                    val x = freqToX(GRID_FREQS[idx].toDouble(), plotLeft, plotW)
                    drawLine(
                        color = colors.gridLine,
                        start = Offset(x, plotTop),
                        end = Offset(x, plotBottom),
                        strokeWidth = 1f,
                    )
                }

                // 3a. Horizontal dB grid lines + 0 dB center reference
                for (idx in GRID_DBS.indices) {
                    val db = GRID_DBS[idx]
                    val y = dbToY(db, plotTop, plotH)
                    val isZero = db == 0f
                    drawLine(
                        color = if (isZero) colors.gridZeroLine else colors.gridLine,
                        start = Offset(plotLeft, y),
                        end = Offset(plotRight, y),
                        strokeWidth = if (isZero) 1.5f else 1f,
                    )
                }

                // 5a. Primary output curve interior fill (clipped inside rounded plot)
                if (state.eqEnabled) {
                    drawResponseCurve(
                        points = outputCurve,
                        strokePath = strokePath,
                        fillPath = fillPath,
                        plotLeft = plotLeft, plotTop = plotTop, plotW = plotW, plotH = plotH,
                        zeroY = zeroY,
                        strokeColor = Color.Transparent,
                        stroke = primaryStroke,
                        fillBrush = brushCache.primaryFillBrush,
                    )
                }
            }

            // 2b. Frequency axis labels (outside plot clip)
            val freqLabelY = plotBottom + freqLabelOffsetPx
            for (idx in GRID_FREQS.indices) {
                val x = freqToX(GRID_FREQS[idx].toDouble(), plotLeft, plotW)
                val measured = freqLayouts[idx]
                val tx = (x - measured.size.width / 2f).coerceIn(plotLeft, plotRight - measured.size.width)
                drawText(textLayoutResult = measured, topLeft = Offset(tx, freqLabelY))
            }

            // 3b. dB axis labels (outside plot clip)
            for (idx in GRID_DBS.indices) {
                val db = GRID_DBS[idx]
                val y = dbToY(db, plotTop, plotH)
                val measured = dbLayouts[idx]
                drawText(
                    textLayoutResult = measured,
                    topLeft = Offset(
                        (plotLeft - measured.size.width - dbPadRightPx).coerceAtLeast(2f),
                        y - measured.size.height / 2f,
                    ),
                )
            }

            // 4. Dual EQ reference dashed curves
            if (_curveTick >= 0 && state.dualMode) {
                drawResponseCurve(
                    points = eq1Curve,
                    strokePath = strokePath,
                    fillPath = fillPath,
                    plotLeft = plotLeft, plotTop = plotTop, plotW = plotW, plotH = plotH,
                    zeroY = zeroY,
                    strokeColor = eq1LineColor,
                    stroke = if (state.activeSlot == EqSlot.EQ1) refActiveStroke else refInactiveStroke,
                    fillBrush = null,
                )
                drawResponseCurve(
                    points = eq2Curve,
                    strokePath = strokePath,
                    fillPath = fillPath,
                    plotLeft = plotLeft, plotTop = plotTop, plotW = plotW, plotH = plotH,
                    zeroY = zeroY,
                    strokeColor = eq2LineColor,
                    stroke = if (state.activeSlot == EqSlot.EQ2) refActiveStroke else refInactiveStroke,
                    fillBrush = null,
                )
            }

            // 5b. Primary output curve stroke
            drawResponseCurve(
                points = outputCurve,
                strokePath = strokePath,
                fillPath = fillPath,
                plotLeft = plotLeft, plotTop = plotTop, plotW = plotW, plotH = plotH,
                zeroY = zeroY,
                strokeColor = primaryLineColor,
                stroke = if (state.eqEnabled) primaryStroke else primaryDashedStroke,
                fillBrush = null,
            )

            // 6. Jewel-like glass band nodes
            for (i in 0 until BAND_COUNT) {
                val freq = DEFAULT_BAND_FREQUENCIES[i].toDouble()
                val gain = displayEditableGains[i]
                val muted = state.bandMuted.getOrElse(i) { false }
                val cx = freqToX(freq, plotLeft, plotW)
                val cy = dbToY(gain, plotTop, plotH)
                val isDragging = i == draggedBand

                if (isDragging) {
                    val haloAlpha = dragHaloProgress.coerceIn(0f, 1f)
                    drawLine(
                        color = nodeAccent.copy(alpha = 0.35f * haloAlpha),
                        start = Offset(cx, plotTop),
                        end = Offset(cx, plotBottom),
                        strokeWidth = 1f,
                    )
                    drawLine(
                        color = nodeAccent.copy(alpha = 0.35f * haloAlpha),
                        start = Offset(plotLeft, cy),
                        end = Offset(plotRight, cy),
                        strokeWidth = 1f,
                    )
                    drawCircle(
                        color = nodeAccent.copy(alpha = 0.24f * haloAlpha),
                        radius = haloMaxRadiusPx * (0.65f + 0.35f * haloAlpha),
                        center = Offset(cx, cy),
                    )
                }

                val r = if (isDragging) nodeRadiusBasePx + nodeRadiusDragDeltaPx * dragHaloProgress else nodeRadiusBasePx
                val fillCol = if (muted) colors.nodeOutline else nodeAccent
                drawCircle(color = colors.nodeOutline, radius = r + nodeOutlinePadPx, center = Offset(cx, cy))
                drawCircle(color = fillCol, radius = r, center = Offset(cx, cy))
                if (!muted) {
                    // Subtle specular highlight dot inside each glass node
                    drawCircle(
                        color = Color.White.copy(alpha = 0.55f),
                        radius = r * 0.32f,
                        center = Offset(cx - r * 0.24f, cy - r * 0.26f),
                    )
                } else {
                    drawCircle(
                        color = colors.textDim,
                        radius = r,
                        center = Offset(cx, cy),
                        style = mutedNodeStroke,
                    )
                }
            }

            // 7. Frosted glass band tooltip readout
            if (draggedBand in 0 until BAND_COUNT) {
                val freq = DEFAULT_BAND_FREQUENCIES[draggedBand]
                val gain = targetEditableGains[draggedBand]
                val cx = freqToX(freq.toDouble(), plotLeft, plotW)
                val cy = dbToY(displayEditableGains[draggedBand], plotTop, plotH)
                val label = "${formatFrequency(freq)} · ${formatDb(gain)} dB"
                val measured = tooltipCache.measure(label, textMeasurer, tooltipStyle)
                val boxW = measured.size.width + tooltipPadXPx * 2f
                val boxH = measured.size.height + tooltipPadYPx * 2f
                val bx = (cx - boxW / 2f).coerceIn(plotLeft + 2f, plotRight - boxW - 2f)
                val by = (cy - boxH - tooltipMarginPx).let { if (it < plotTop + 2f) cy + tooltipMarginPx else it }

                drawRoundRect(
                    color = colors.tooltipSurface,
                    topLeft = Offset(bx, by),
                    size = Size(boxW, boxH),
                    cornerRadius = tooltipCorner,
                )
                drawRoundRect(
                    color = nodeAccent.copy(alpha = 0.72f),
                    topLeft = Offset(bx, by),
                    size = Size(boxW, boxH),
                    cornerRadius = tooltipCorner,
                    style = tooltipBorderStroke,
                )
                drawText(
                    textLayoutResult = measured,
                    topLeft = Offset(bx + tooltipPadXPx, by + tooltipPadYPx),
                )
            }
        }
    }
}

private class CurveBrushCache {
    private var lastLeft = Float.NaN
    private var lastRight = Float.NaN
    private var lastTop = Float.NaN
    private var lastBottom = Float.NaN
    private var lastCorner = Float.NaN
    private var lastDual = false
    private var lastIsDark = true
    private var lastGreen = Color.Unspecified
    private var lastCyan = Color.Unspecified
    private var lastAmber = Color.Unspecified

    val plotClipPath = Path()
    lateinit var vignetteBrush: Brush
    lateinit var barBrush: Brush
    lateinit var primaryFillBrush: Brush

    fun ensureUpdated(
        left: Float,
        right: Float,
        top: Float,
        bottom: Float,
        cornerPx: Float,
        dualMode: Boolean,
        colors: StudioColors,
    ) {
        if (left == lastLeft &&
            right == lastRight &&
            top == lastTop &&
            bottom == lastBottom &&
            cornerPx == lastCorner &&
            dualMode == lastDual &&
            colors.isDark == lastIsDark &&
            colors.accentGreen == lastGreen &&
            colors.accentCyan == lastCyan &&
            colors.accentAmber == lastAmber
        ) {
            return
        }
        lastLeft = left
        lastRight = right
        lastTop = top
        lastBottom = bottom
        lastCorner = cornerPx
        lastDual = dualMode
        lastIsDark = colors.isDark
        lastGreen = colors.accentGreen
        lastCyan = colors.accentCyan
        lastAmber = colors.accentAmber

        plotClipPath.rewind()
        plotClipPath.addRoundRect(
            RoundRect(
                left = left,
                top = top,
                right = right,
                bottom = bottom,
                cornerRadius = CornerRadius(cornerPx, cornerPx),
            ),
        )

        vignetteBrush = Brush.verticalGradient(
            colors = listOf(colors.plotTop, colors.plotMid, colors.plotBottom),
            startY = top,
            endY = bottom,
        )
        barBrush = if (dualMode) {
            Brush.horizontalGradient(
                colors = listOf(
                    colors.accentCyan.copy(alpha = if (colors.isDark) 0.30f else 0.24f),
                    colors.accentAmber.copy(alpha = if (colors.isDark) 0.30f else 0.24f),
                ),
                startX = left,
                endX = right,
            )
        } else {
            Brush.verticalGradient(
                colors = listOf(
                    colors.accentGreen.copy(alpha = if (colors.isDark) 0.30f else 0.24f),
                    colors.accentGreen.copy(alpha = if (colors.isDark) 0.05f else 0.04f),
                ),
                startY = top,
                endY = bottom,
            )
        }
        primaryFillBrush = Brush.verticalGradient(
            colors = listOf(colors.curveFillTop, colors.curveFillBottom),
            startY = top,
            endY = bottom,
        )
    }
}

private class TooltipLayoutCache {
    private var lastText: String = ""
    private var lastLayout: TextLayoutResult? = null

    fun measure(
        text: String,
        measurer: TextMeasurer,
        style: TextStyle,
    ): TextLayoutResult {
        val cached = lastLayout
        if (cached != null && text == lastText) return cached
        val measured = measurer.measure(text, style)
        lastText = text
        lastLayout = measured
        return measured
    }
}

private fun stepToward(current: Float, target: Float, alpha: Float): Float {
    val diff = target - current
    if (abs(diff) <= CURVE_SETTLE_EPSILON) return target
    return current + diff * alpha
}

private fun DrawScope.drawResponseCurve(
    points: FloatArray,
    strokePath: Path,
    fillPath: Path,
    plotLeft: Float,
    plotTop: Float,
    plotW: Float,
    plotH: Float,
    zeroY: Float,
    strokeColor: Color,
    stroke: Stroke,
    fillBrush: Brush?,
) {
    if (points.isEmpty()) return
    strokePath.rewind()
    val hasFill = fillBrush != null
    if (hasFill) fillPath.rewind()

    val stepX = plotW / (points.size - 1)
    for (idx in points.indices) {
        val x = plotLeft + idx * stepX
        val y = dbToY(points[idx].coerceIn(-DISPLAY_DB_RANGE, DISPLAY_DB_RANGE), plotTop, plotH)
        if (idx == 0) {
            strokePath.moveTo(x, y)
            if (hasFill) {
                fillPath.moveTo(x, zeroY)
                fillPath.lineTo(x, y)
            }
        } else {
            strokePath.lineTo(x, y)
            if (hasFill) fillPath.lineTo(x, y)
        }
    }

    if (fillBrush != null) {
        fillPath.lineTo(plotLeft + plotW, zeroY)
        fillPath.close()
        drawPath(path = fillPath, brush = fillBrush)
    }

    if (strokeColor != Color.Transparent) {
        drawPath(
            path = strokePath,
            color = strokeColor,
            style = stroke,
        )
    }
}

private fun freqToX(freqHz: Double, plotLeft: Float, plotW: Float): Float {
    val t = (ln(freqHz.coerceIn(MIN_FREQ, MAX_FREQ) / MIN_FREQ) / LOG_FREQ_RANGE).toFloat()
    return plotLeft + t * plotW
}

private fun dbToY(db: Float, plotTop: Float, plotH: Float): Float {
    val t = (DISPLAY_DB_RANGE - db.coerceIn(-DISPLAY_DB_RANGE, DISPLAY_DB_RANGE)) / (DISPLAY_DB_RANGE * 2f)
    return plotTop + t * plotH
}

private fun yToDb(y: Float, plotTop: Float, plotH: Float): Float {
    val t = ((y - plotTop) / plotH).coerceIn(0f, 1f)
    return DISPLAY_DB_RANGE - t * (DISPLAY_DB_RANGE * 2f)
}

private fun findNearestBand(
    point: Offset,
    gains: FloatArray,
    plotLeft: Float,
    plotTop: Float,
    plotW: Float,
    plotH: Float,
    maxDistPx: Float,
): Int {
    var bestIdx = -1
    var bestDist = maxDistPx
    for (i in 0 until BAND_COUNT) {
        val bx = freqToX(DEFAULT_BAND_FREQUENCIES[i].toDouble(), plotLeft, plotW)
        val by = dbToY(gains[i], plotTop, plotH)
        val d = hypot(point.x - bx, point.y - by)
        if (d < bestDist) {
            bestDist = d
            bestIdx = i
        }
    }
    return bestIdx
}
