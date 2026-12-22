package com.example.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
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
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.theme.DmSansFontFamily
import com.example.ui.theme.StudioMotion
import com.example.ui.theme.StudioTheme
import com.example.ui.theme.liquidGlassSurface
import com.example.ui.theme.studioPressScale
import kotlin.math.abs
import kotlin.math.exp

private const val SLIDER_SETTLE_EPSILON = 0.001f

private class DualSliderBrushCache {
    private var lastPad = Float.NaN
    private var lastUsable = Float.NaN
    private var lastIsDark = false
    private var cached: Brush? = null

    fun get(pad: Float, usable: Float, left: Color, mid: Color, right: Color, isDark: Boolean): Brush {
        val existing = cached
        if (existing != null && pad == lastPad && usable == lastUsable && isDark == lastIsDark) return existing
        lastPad = pad
        lastUsable = usable
        lastIsDark = isDark
        return Brush.horizontalGradient(
            colors = listOf(left, mid, right),
            startX = pad,
            endX = pad + usable,
        ).also { cached = it }
    }
}

/**
 * Custom Liquid Glass horizontal slider with crystal thumb knob.
 * Tracks 1:1 during drag and glides smoothly at 120 Hz on taps or hardware volume changes.
 */
@Composable
fun StudioSlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    isDualBlend: Boolean = false,
    accentColor: Color? = null,
    testTagName: String = "studio_slider",
    accessibilityLabel: String = "Studio slider",
) {
    val colors = StudioTheme.colors
    val resolvedAccent = accentColor ?: colors.accentAmber
    val density = LocalDensity.current
    val clamped = value.coerceIn(0f, 1f)
    val latestOnValueChange by rememberUpdatedState(onValueChange)
    var isDragging by remember { mutableStateOf(false) }

    var displayValue by remember { mutableFloatStateOf(clamped) }
    LaunchedEffect(clamped, isDragging) {
        if (isDragging) {
            displayValue = clamped
            return@LaunchedEffect
        }
        var prevNanos = 0L
        while (abs(clamped - displayValue) > SLIDER_SETTLE_EPSILON) {
            withFrameNanos { nowNanos ->
                val dt = if (prevNanos == 0L) {
                    1f / 120f
                } else {
                    ((nowNanos - prevNanos) / 1_000_000_000f).coerceIn(1f / 240f, 0.05f)
                }
                prevNanos = nowNanos
                val alpha = (1f - exp(-24f * dt)).coerceIn(0f, 1f)
                displayValue += (clamped - displayValue) * alpha
            }
        }
        displayValue = clamped
    }

    val thumbScale by animateFloatAsState(
        targetValue = if (isDragging) 1.12f else 1f,
        animationSpec = StudioMotion.PressSpring,
        label = "slider_thumb_scale",
    )

    val padPx = remember(density) { with(density) { 12.dp.toPx() } }
    val trackHPx = remember(density) { with(density) { 7.dp.toPx() } }
    val trackCorner = remember(trackHPx) { CornerRadius(trackHPx / 2f, trackHPx / 2f) }
    val thumbBaseRPx = remember(density) { with(density) { 11.dp.toPx() } }
    val thumbShadowPadPx = remember(density) { with(density) { 1.dp.toPx() } }
    val thumbShadowOffsetPx = remember(density) { with(density) { 2.dp.toPx() } }
    val thumbDotRPx = remember(density) { with(density) { 3.dp.toPx() } }
    val trackStroke = remember { Stroke(width = 1f) }
    val thumbRingStroke = remember(density) { with(density) { Stroke(width = 1.8.dp.toPx()) } }
    val thumbBrush = remember(thumbBaseRPx, colors.isDark) {
        Brush.verticalGradient(
            colors = listOf(colors.capTop, colors.capBottom),
            startY = -thumbBaseRPx,
            endY = thumbBaseRPx,
        )
    }
    val dualBrushCache = remember { DualSliderBrushCache() }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(36.dp)
            .testTag(testTagName)
            .semantics { contentDescription = accessibilityLabel }
            .pointerInput(Unit) {
                detectTapGestures { offset ->
                    val usable = (size.width - padPx * 2f).coerceAtLeast(1f)
                    latestOnValueChange(((offset.x - padPx) / usable).coerceIn(0f, 1f))
                }
            }
            .pointerInput(Unit) {
                detectHorizontalDragGestures(
                    onDragStart = { isDragging = true },
                    onDragEnd = { isDragging = false },
                    onDragCancel = { isDragging = false },
                    onHorizontalDrag = { change, _ ->
                        change.consume()
                        val usable = (size.width - padPx * 2f).coerceAtLeast(1f)
                        val next = ((change.position.x - padPx) / usable).coerceIn(0f, 1f)
                        displayValue = next
                        latestOnValueChange(next)
                    },
                )
            },
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val usable = (size.width - padPx * 2f).coerceAtLeast(1f)
            val cy = size.height / 2f
            val shown = displayValue

            // Frosted recessed track
            drawRoundRect(
                color = colors.trackRecess,
                topLeft = Offset(padPx, cy - trackHPx / 2f),
                size = Size(usable, trackHPx),
                cornerRadius = trackCorner,
            )

            if (isDualBlend) {
                val midColor = if (colors.isDark) Color(0xFF94A3B8) else Color(0xFFCBD5E1)
                drawRoundRect(
                    brush = dualBrushCache.get(
                        padPx,
                        usable,
                        colors.accentCyan,
                        midColor,
                        colors.accentAmber,
                        colors.isDark,
                    ),
                    topLeft = Offset(padPx, cy - trackHPx / 2f),
                    size = Size(usable, trackHPx),
                    cornerRadius = trackCorner,
                )
            } else {
                drawRoundRect(
                    color = resolvedAccent,
                    topLeft = Offset(padPx, cy - trackHPx / 2f),
                    size = Size(usable * shown, trackHPx),
                    cornerRadius = trackCorner,
                )
            }

            drawRoundRect(
                color = colors.trackOutline,
                topLeft = Offset(padPx, cy - trackHPx / 2f),
                size = Size(usable, trackHPx),
                cornerRadius = trackCorner,
                style = trackStroke,
            )

            // Crystal glass thumb knob
            val tx = padPx + usable * shown
            val r = thumbBaseRPx * thumbScale
            drawCircle(
                color = colors.glassShadow,
                radius = r + thumbShadowPadPx,
                center = Offset(tx, cy + thumbShadowOffsetPx),
            )
            translate(top = cy) {
                drawCircle(
                    brush = thumbBrush,
                    radius = r,
                    center = Offset(tx, 0f),
                )
            }
            val thumbRing = if (isDualBlend) {
                lerp(colors.accentCyan, colors.accentAmberBright, shown)
            } else {
                resolvedAccent
            }
            drawCircle(
                color = thumbRing,
                radius = r,
                center = Offset(tx, cy),
                style = thumbRingStroke,
            )
            // Tiny top specular crescent dot inside glass knob
            drawCircle(
                color = if (colors.isDark) Color.White.copy(alpha = 0.92f) else thumbRing,
                radius = thumbDotRPx,
                center = Offset(tx, cy),
            )
        }
    }
}

/**
 * Liquid glass segmented control with smooth 120 Hz color transitions.
 */
@Composable
fun StudioSegmentedToggle(
    options: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    activeColor: Color? = null,
    testTagPrefix: String = "segment",
) {
    val colors = StudioTheme.colors
    val resolvedAccent = activeColor ?: colors.accentAmber
    Row(
        modifier = modifier
            .liquidGlassSurface(colors = colors, cornerRadius = 16.dp)
            .padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        options.forEachIndexed { idx, label ->
            val selected = idx == selectedIndex
            val interactionSource = remember { MutableInteractionSource() }
            val fgColor by animateColorAsState(
                targetValue = if (selected) resolvedAccent else colors.textMuted,
                animationSpec = StudioMotion.ColorSpring,
                label = "segment_fg_$idx",
            )
            Box(
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .studioPressScale(interactionSource, pressedScale = 0.95f)
                    .height(32.dp)
                    .then(
                        if (selected) {
                            Modifier.liquidGlassSurface(
                                colors = colors,
                                cornerRadius = 13.dp,
                                raised = true,
                                tintOverride = resolvedAccent,
                                borderOverride = resolvedAccent,
                            )
                        } else {
                            Modifier
                        }
                    )
                    .clip(RoundedCornerShape(13.dp))
                    .clickable(
                        interactionSource = interactionSource,
                        indication = null,
                        onClick = { onSelect(idx) },
                    )
                    .padding(horizontal = 10.dp)
                    .testTag("${testTagPrefix}_$idx"),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = label,
                    fontFamily = DmSansFontFamily,
                    fontSize = 11.5.sp,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                    color = fgColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/**
 * Tactile Liquid Glass button with icon, label, and optional active accent tint.
 */
@Composable
fun StudioActionButton(
    label: String,
    icon: ImageVector?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    isActive: Boolean = false,
    accentColor: Color? = null,
    filledWhenActive: Boolean = false,
    testTagName: String = "studio_button",
) {
    val colors = StudioTheme.colors
    val resolvedAccent = accentColor ?: colors.accentAmber
    val interactionSource = remember { MutableInteractionSource() }
    val fgColor by animateColorAsState(
        targetValue = when {
            isActive && filledWhenActive -> if (colors.isDark) Color(0xFF0A0F18) else Color.White
            isActive -> resolvedAccent
            else -> colors.text
        },
        animationSpec = StudioMotion.ColorSpring,
        label = "action_btn_fg",
    )

    Row(
        modifier = modifier
            .minimumInteractiveComponentSize()
            .studioPressScale(interactionSource, pressedScale = 0.96f)
            .height(38.dp)
            .liquidGlassSurface(
                colors = colors,
                cornerRadius = 19.dp,
                raised = true,
                tintOverride = if (isActive) resolvedAccent else null,
                borderOverride = if (isActive) resolvedAccent else null,
            )
            .clip(RoundedCornerShape(19.dp))
            .clickable(interactionSource = interactionSource, indication = null, onClick = onClick)
            .padding(horizontal = 14.dp)
            .testTag(testTagName),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        if (icon != null) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = fgColor,
                modifier = Modifier.size(16.dp),
            )
            Spacer(Modifier.width(6.dp))
        }
        Text(
            text = label,
            fontFamily = DmSansFontFamily,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            color = fgColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * Tiny glowing hardware status LED dot.
 */
@Composable
fun StudioLedDot(
    color: Color,
    modifier: Modifier = Modifier,
    sizeDp: Int = 7,
) {
    Box(
        modifier = modifier
            .size(sizeDp.dp)
            .clip(CircleShape)
            .background(color),
    )
}
