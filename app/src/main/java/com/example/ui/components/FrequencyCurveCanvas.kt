package com.example.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.audio.computeCombinedResponseDb
import com.example.model.BAND_COUNT
import com.example.model.DEFAULT_BAND_FREQUENCIES
import com.example.model.DEFAULT_BAND_QS
import com.example.model.DISPLAY_DB_RANGE
import com.example.model.EqSlot
import com.example.model.EqState
import com.example.model.GAIN_MAX
import com.example.model.GAIN_MIN
import com.example.model.SNAP_ZERO_THRESHOLD
import com.example.model.formatDb
import com.example.model.formatFrequency
import com.example.ui.theme.IbmPlexMonoFontFamily
import com.example.ui.theme.StudioAmber
import com.example.ui.theme.StudioAmberBright
import com.example.ui.theme.StudioBorder
import com.example.ui.theme.StudioBorderSubtle
import com.example.ui.theme.StudioBypassSlate
import com.example.ui.theme.StudioCyan
import com.example.ui.theme.StudioCyanBright
import com.example.ui.theme.StudioPlot
import com.example.ui.theme.StudioSurfaceRaised
import com.example.ui.theme.StudioTextDim
import com.example.ui.theme.StudioTextMuted
import com.example.ui.theme.StudioTextPrimary
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.pow

private const val MIN_FREQ = 20.0
private const val MAX_FREQ = 20000.0
private const val RESPONSE_POINTS = 256
private val GRID_FREQS = listOf(30f, 50f, 100f, 200f, 500f, 1000f, 2000f, 5000f, 10000f, 20000f)
private val GRID_FREQ_LABELS = listOf("30", "50", "100", "200", "500", "1k", "2k", "5k", "10k", "20k")
private val GRID_DBS = listOf(-12f, -6f, 0f, 6f, 12f)

@Composable
fun FrequencyCurveCanvas(
    state: EqState,
    spectrumBins: FloatArray,
    sampleRate: Int,
    onBandGainChange: (bandIndex: Int, gainDb: Float) -> Unit,
    onBandReset: (bandIndex: Int) -> Unit,
    modifier: Modifier = Modifier,
    height: Dp = 240.dp,
) {
    val haptics = LocalHapticFeedback.current
    val textMeasurer = rememberTextMeasurer()
    val density = LocalDensity.current

    var draggedBand by remember { mutableIntStateOf(-1) }
    var lastCanvasSize by remember { mutableStateOf(Size.Zero) }
    var lastSnapZero by remember { mutableStateOf(false) }

    val effectiveGains = remember(state) { state.effectiveGains() }
    val outputCurve = remember(effectiveGains, sampleRate) {
        computeCombinedResponseDb(effectiveGains, DEFAULT_BAND_FREQUENCIES, DEFAULT_BAND_QS, sampleRate.toDouble(), RESPONSE_POINTS)
    }
    val eq1Curve = remember(state.eq1Gains, state.dualMode, sampleRate) {
        if (state.dualMode) {
            computeCombinedResponseDb(state.eq1Gains, DEFAULT_BAND_FREQUENCIES, DEFAULT_BAND_QS, sampleRate.toDouble(), RESPONSE_POINTS)
        } else null
    }
    val eq2Curve = remember(state.eq2Gains, state.dualMode, sampleRate) {
        if (state.dualMode) {
            computeCombinedResponseDb(state.eq2Gains, DEFAULT_BAND_FREQUENCIES, DEFAULT_BAND_QS, sampleRate.toDouble(), RESPONSE_POINTS)
        } else null
    }

    val axisStyle = remember {
        TextStyle(
            fontFamily = IbmPlexMonoFontFamily,
            fontSize = 9.5.sp,
            color = StudioTextDim,
            fontWeight = FontWeight.Normal,
        )
    }
    val tooltipStyle = remember {
        TextStyle(
            fontFamily = IbmPlexMonoFontFamily,
            fontSize = 10.5.sp,
            color = StudioTextPrimary,
            fontWeight = FontWeight.Medium,
        )
    }

    val padLeftPx = with(density) { 30.dp.toPx() }
    val padRightPx = with(density) { 12.dp.toPx() }
    val padTopPx = with(density) { 18.dp.toPx() }
    val padBottomPx = with(density) { 22.dp.toPx() }
    val hitRadiusPx = with(density) { 28.dp.toPx() }

    val shape = RoundedCornerShape(14.dp)

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(height)
            .clip(shape)
            .background(StudioPlot)
            .border(1.dp, StudioBorder, shape)
            .testTag("frequency_curve_canvas")
            .semantics { contentDescription = "Interactive 10-band frequency response curve" }
            .pointerInput(state.dualMode, state.activeSlot, state.eq1Gains, state.eq2Gains) {
                detectTapGestures(
                    onDoubleTap = { pos ->
                        val plotW = (size.width - padLeftPx - padRightPx).coerceAtLeast(1f)
                        val plotH = (size.height - padTopPx - padBottomPx).coerceAtLeast(1f)
                        val editable = state.editableGains()
                        val idx = findNearestBand(pos, editable, padLeftPx, padTopPx, plotW, plotH, hitRadiusPx * 1.25f)
                        if (idx >= 0) {
                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                            onBandReset(idx)
                        }
                    }
                )
            }
            .pointerInput(state.dualMode, state.activeSlot, state.eq1Gains, state.eq2Gains) {
                detectDragGestures(
                    onDragStart = { start ->
                        val plotW = (size.width - padLeftPx - padRightPx).coerceAtLeast(1f)
                        val plotH = (size.height - padTopPx - padBottomPx).coerceAtLeast(1f)
                        val editable = state.editableGains()
                        val nearest = findNearestBand(start, editable, padLeftPx, padTopPx, plotW, plotH, hitRadiusPx * 1.4f)
                        draggedBand = nearest
                        lastSnapZero = nearest >= 0 && abs(editable[nearest]) < 0.05f
                        if (nearest >= 0) {
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        }
                    },
                    onDragEnd = { draggedBand = -1 },
                    onDragCancel = { draggedBand = -1 },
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
                            onBandGainChange(idx, snapped)
                        }
                    },
                )
            },
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            lastCanvasSize = size
            val plotLeft = padLeftPx
            val plotRight = size.width - padRightPx
            val plotTop = padTopPx
            val plotBottom = size.height - padBottomPx
            val plotW = (plotRight - plotLeft).coerceAtLeast(1f)
            val plotH = (plotBottom - plotTop).coerceAtLeast(1f)
            val zeroY = dbToY(0f, plotTop, plotH)

            // 1. Subtle studio plot vignette
            drawRect(
                brush = Brush.verticalGradient(
                    colors = listOf(Color(0xFF141922), StudioPlot, Color(0xFF0A0D11)),
                    startY = plotTop,
                    endY = plotBottom,
                ),
                topLeft = Offset(plotLeft, plotTop),
                size = Size(plotW, plotH),
            )

            // 2. Logarithmic frequency grid
            GRID_FREQS.forEachIndexed { idx, freq ->
                val x = freqToX(freq.toDouble(), plotLeft, plotW)
                drawLine(
                    color = StudioBorderSubtle.copy(alpha = 0.7f),
                    start = Offset(x, plotTop),
                    end = Offset(x, plotBottom),
                    strokeWidth = 1f,
                )
                val label = GRID_FREQ_LABELS[idx]
                val measured = textMeasurer.measure(label, axisStyle)
                val tx = (x - measured.size.width / 2f).coerceIn(plotLeft, plotRight - measured.size.width)
                drawText(
                    textLayoutResult = measured,
                    topLeft = Offset(tx, plotBottom + 5.dp.toPx()),
                )
            }

            // 3. Horizontal dB grid + 0 dB center reference
            GRID_DBS.forEach { db ->
                val y = dbToY(db, plotTop, plotH)
                val isZero = db == 0f
                drawLine(
                    color = if (isZero) Color(0xFF3A4454) else StudioBorderSubtle.copy(alpha = 0.65f),
                    start = Offset(plotLeft, y),
                    end = Offset(plotRight, y),
                    strokeWidth = if (isZero) 1.5f else 1f,
                )
                val label = when {
                    db > 0f -> "+${db.toInt()}"
                    db < 0f -> "${db.toInt()}"
                    else -> "0"
                }
                val measured = textMeasurer.measure(label, axisStyle)
                drawText(
                    textLayoutResult = measured,
                    topLeft = Offset(
                        (plotLeft - measured.size.width - 5.dp.toPx()).coerceAtLeast(2f),
                        y - measured.size.height / 2f,
                    ),
                )
            }

            // 4. Live FFT spectrum fill behind the curve
            drawSpectrumFill(
                bins = spectrumBins,
                sampleRate = sampleRate,
                plotLeft = plotLeft,
                plotTop = plotTop,
                plotW = plotW,
                plotH = plotH,
                dualMode = state.dualMode,
                eqEnabled = state.eqEnabled,
            )

            val dashEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 7f), 0f)

            // 5. Dual EQ reference dashed curves
            if (state.dualMode && eq1Curve != null && eq2Curve != null) {
                val eq1Color = if (state.eqEnabled) StudioCyan.copy(alpha = if (state.activeSlot == EqSlot.EQ1) 0.92f else 0.55f) else StudioBypassSlate.copy(alpha = 0.4f)
                val eq2Color = if (state.eqEnabled) StudioAmber.copy(alpha = if (state.activeSlot == EqSlot.EQ2) 0.92f else 0.55f) else StudioBypassSlate.copy(alpha = 0.4f)
                drawResponseCurve(
                    points = eq1Curve,
                    plotLeft = plotLeft, plotTop = plotTop, plotW = plotW, plotH = plotH,
                    zeroY = zeroY,
                    strokeColor = eq1Color,
                    strokeWidth = if (state.activeSlot == EqSlot.EQ1) 2.dp.toPx() else 1.5.dp.toPx(),
                    dash = dashEffect,
                    fillBrush = null,
                )
                drawResponseCurve(
                    points = eq2Curve,
                    plotLeft = plotLeft, plotTop = plotTop, plotW = plotW, plotH = plotH,
                    zeroY = zeroY,
                    strokeColor = eq2Color,
                    strokeWidth = if (state.activeSlot == EqSlot.EQ2) 2.dp.toPx() else 1.5.dp.toPx(),
                    dash = dashEffect,
                    fillBrush = null,
                )
            }

            // 6. Primary output curve (white in Dual EQ, amber in 1 EQ, dashed slate when bypassed)
            val primaryColor = when {
                !state.eqEnabled -> StudioBypassSlate
                state.dualMode -> StudioTextPrimary
                else -> StudioAmber
            }
            val primaryFill = when {
                !state.eqEnabled -> null
                state.dualMode -> Brush.verticalGradient(
                    colors = listOf(Color.White.copy(alpha = 0.14f), Color.White.copy(alpha = 0.02f)),
                    startY = plotTop,
                    endY = plotBottom,
                )
                else -> Brush.verticalGradient(
                    colors = listOf(StudioAmber.copy(alpha = 0.24f), StudioAmber.copy(alpha = 0.02f)),
                    startY = plotTop,
                    endY = plotBottom,
                )
            }

            drawResponseCurve(
                points = outputCurve,
                plotLeft = plotLeft, plotTop = plotTop, plotW = plotW, plotH = plotH,
                zeroY = zeroY,
                strokeColor = primaryColor,
                strokeWidth = 2.4.dp.toPx(),
                dash = if (!state.eqEnabled) dashEffect else null,
                fillBrush = primaryFill,
            )

            // 7. Draggable band nodes for the active editable slot
            val editableGains = state.editableGains()
            val nodeAccent = when {
                !state.eqEnabled -> StudioBypassSlate
                state.dualMode && state.activeSlot == EqSlot.EQ1 -> StudioCyanBright
                else -> StudioAmberBright
            }

            for (i in 0 until BAND_COUNT) {
                val freq = DEFAULT_BAND_FREQUENCIES[i].toDouble()
                val gain = editableGains.getOrElse(i) { 0f }
                val muted = state.bandMuted.getOrElse(i) { false }
                val cx = freqToX(freq, plotLeft, plotW)
                val cy = dbToY(gain, plotTop, plotH)
                val isDragging = i == draggedBand

                if (isDragging) {
                    // Crosshair lines
                    drawLine(
                        color = nodeAccent.copy(alpha = 0.35f),
                        start = Offset(cx, plotTop),
                        end = Offset(cx, plotBottom),
                        strokeWidth = 1f,
                    )
                    drawLine(
                        color = nodeAccent.copy(alpha = 0.35f),
                        start = Offset(plotLeft, cy),
                        end = Offset(plotRight, cy),
                        strokeWidth = 1f,
                    )
                    drawCircle(
                        color = nodeAccent.copy(alpha = 0.22f),
                        radius = 15.dp.toPx(),
                        center = Offset(cx, cy),
                    )
                }

                val r = if (isDragging) 6.5.dp.toPx() else 5.dp.toPx()
                val fillCol = if (muted) StudioPlot else nodeAccent
                drawCircle(
                    color = StudioPlot,
                    radius = r + 1.8.dp.toPx(),
                    center = Offset(cx, cy),
                )
                drawCircle(
                    color = fillCol,
                    radius = r,
                    center = Offset(cx, cy),
                )
                if (muted) {
                    drawCircle(
                        color = StudioTextDim,
                        radius = r,
                        center = Offset(cx, cy),
                        style = Stroke(width = 1.5.dp.toPx()),
                    )
                }
            }

            // 8. Active band tooltip readout
            if (draggedBand in 0 until BAND_COUNT) {
                val freq = DEFAULT_BAND_FREQUENCIES[draggedBand]
                val gain = editableGains.getOrElse(draggedBand) { 0f }
                val cx = freqToX(freq.toDouble(), plotLeft, plotW)
                val cy = dbToY(gain, plotTop, plotH)
                val label = "${formatFrequency(freq)} · ${formatDb(gain)} dB"
                val measured = textMeasurer.measure(label, tooltipStyle)
                val boxW = measured.size.width + 14.dp.toPx()
                val boxH = measured.size.height + 8.dp.toPx()
                val bx = (cx - boxW / 2f).coerceIn(plotLeft + 2f, plotRight - boxW - 2f)
                val by = (cy - boxH - 14.dp.toPx()).let { if (it < plotTop + 2f) cy + 14.dp.toPx() else it }

                drawRoundRect(
                    color = StudioSurfaceRaised.copy(alpha = 0.96f),
                    topLeft = Offset(bx, by),
                    size = Size(boxW, boxH),
                    cornerRadius = CornerRadius(6.dp.toPx(), 6.dp.toPx()),
                )
                drawRoundRect(
                    color = nodeAccent.copy(alpha = 0.7f),
                    topLeft = Offset(bx, by),
                    size = Size(boxW, boxH),
                    cornerRadius = CornerRadius(6.dp.toPx(), 6.dp.toPx()),
                    style = Stroke(width = 1.dp.toPx()),
                )
                drawText(
                    textLayoutResult = measured,
                    topLeft = Offset(bx + 7.dp.toPx(), by + 4.dp.toPx()),
                )
            }
        }
    }
}

private fun DrawScope.drawResponseCurve(
    points: FloatArray,
    plotLeft: Float,
    plotTop: Float,
    plotW: Float,
    plotH: Float,
    zeroY: Float,
    strokeColor: Color,
    strokeWidth: Float,
    dash: PathEffect?,
    fillBrush: Brush?,
) {
    if (points.isEmpty()) return
    val strokePath = Path()
    val fillPath = if (fillBrush != null) Path() else null

    points.forEachIndexed { idx, db ->
        val x = plotLeft + (idx.toFloat() / (points.size - 1)) * plotW
        val y = dbToY(db.coerceIn(-DISPLAY_DB_RANGE, DISPLAY_DB_RANGE), plotTop, plotH)
        if (idx == 0) {
            strokePath.moveTo(x, y)
            fillPath?.moveTo(x, zeroY)
            fillPath?.lineTo(x, y)
        } else {
            strokePath.lineTo(x, y)
            fillPath?.lineTo(x, y)
        }
    }

    if (fillPath != null && fillBrush != null) {
        fillPath.lineTo(plotLeft + plotW, zeroY)
        fillPath.close()
        drawPath(path = fillPath, brush = fillBrush)
    }

    drawPath(
        path = strokePath,
        color = strokeColor,
        style = Stroke(
            width = strokeWidth,
            cap = StrokeCap.Round,
            join = StrokeJoin.Round,
            pathEffect = dash,
        ),
    )
}

private fun DrawScope.drawSpectrumFill(
    bins: FloatArray,
    sampleRate: Int,
    plotLeft: Float,
    plotTop: Float,
    plotW: Float,
    plotH: Float,
    dualMode: Boolean,
    eqEnabled: Boolean,
) {
    if (bins.isEmpty()) return
    val binCount = bins.size
    val nyquist = sampleRate * 0.5
    val columns = 96
    val path = Path()
    var hasEnergy = false

    val plotBottom = plotTop + plotH
    path.moveTo(plotLeft, plotBottom)

    val logRatio = MAX_FREQ / MIN_FREQ
    for (c in 0..columns) {
        val t = c.toDouble() / columns
        val freq = MIN_FREQ * logRatio.pow(t)
        val binIdx = ((freq / nyquist) * binCount).toInt().coerceIn(1, binCount - 1)
        val db = bins[binIdx]
        val norm = ((db + 82f) / 72f).coerceIn(0f, 1f)
        if (norm > 0.02f) hasEnergy = true
        val x = plotLeft + t.toFloat() * plotW
        val y = plotBottom - norm * plotH * 0.88f
        path.lineTo(x, y)
    }
    if (!hasEnergy) return

    path.lineTo(plotLeft + plotW, plotBottom)
    path.close()

    val brush = when {
        !eqEnabled -> Brush.verticalGradient(
            colors = listOf(StudioBypassSlate.copy(alpha = 0.22f), Color.Transparent),
            startY = plotTop,
            endY = plotBottom,
        )
        dualMode -> Brush.horizontalGradient(
            colors = listOf(
                StudioCyan.copy(alpha = 0.16f),
                StudioTextMuted.copy(alpha = 0.10f),
                StudioAmber.copy(alpha = 0.16f),
            ),
            startX = plotLeft,
            endX = plotLeft + plotW,
        )
        else -> Brush.verticalGradient(
            colors = listOf(StudioAmber.copy(alpha = 0.18f), StudioCyan.copy(alpha = 0.04f), Color.Transparent),
            startY = plotTop,
            endY = plotBottom,
        )
    }
    drawPath(path = path, brush = brush)
}

private fun freqToX(freqHz: Double, plotLeft: Float, plotW: Float): Float {
    val t = (ln(freqHz.coerceIn(MIN_FREQ, MAX_FREQ) / MIN_FREQ) / ln(MAX_FREQ / MIN_FREQ)).toFloat()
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
    gains: List<Float>,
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
        val by = dbToY(gains.getOrElse(i) { 0f }, plotTop, plotH)
        val d = hypot(point.x - bx, point.y - by)
        if (d < bestDist) {
            bestDist = d
            bestIdx = i
        }
    }
    return bestIdx
}
