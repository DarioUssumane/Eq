package com.example.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.theme.DmSansFontFamily
import com.example.ui.theme.FaderCapBottom
import com.example.ui.theme.FaderCapTop
import com.example.ui.theme.StudioAmber
import com.example.ui.theme.StudioAmberBright
import com.example.ui.theme.StudioBorder
import com.example.ui.theme.StudioBorderStrong
import com.example.ui.theme.StudioCanvas
import com.example.ui.theme.StudioCyan
import com.example.ui.theme.StudioSurface
import com.example.ui.theme.StudioSurfaceRaised
import com.example.ui.theme.StudioText
import com.example.ui.theme.StudioTextMuted
import com.example.ui.theme.StudioTextPrimary
import com.example.ui.theme.StudioTrackRecess

/**
 * Custom dark studio horizontal slider matching `.studio-slider` aesthetic.
 * Optionally uses a cyan-to-amber gradient track for Dual EQ volume blending.
 */
@Composable
fun StudioSlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    isDualBlend: Boolean = false,
    accentColor: Color = StudioAmber,
    testTagName: String = "studio_slider",
    accessibilityLabel: String = "Studio slider",
) {
    val clamped = value.coerceIn(0f, 1f)
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(36.dp)
            .testTag(testTagName)
            .semantics { contentDescription = accessibilityLabel }
            .pointerInput(Unit) {
                detectTapGestures { offset ->
                    val pad = 12.dp.toPx()
                    val usable = (size.width - pad * 2f).coerceAtLeast(1f)
                    onValueChange(((offset.x - pad) / usable).coerceIn(0f, 1f))
                }
            }
            .pointerInput(Unit) {
                detectHorizontalDragGestures { change, _ ->
                    change.consume()
                    val pad = 12.dp.toPx()
                    val usable = (size.width - pad * 2f).coerceAtLeast(1f)
                    onValueChange(((change.position.x - pad) / usable).coerceIn(0f, 1f))
                }
            },
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val pad = 12.dp.toPx()
            val usable = (size.width - pad * 2f).coerceAtLeast(1f)
            val cy = size.height / 2f
            val trackH = 6.dp.toPx()

            // Recessed track
            drawRoundRect(
                color = StudioTrackRecess,
                topLeft = Offset(pad, cy - trackH / 2f),
                size = Size(usable, trackH),
                cornerRadius = CornerRadius(trackH / 2f, trackH / 2f),
            )

            if (isDualBlend) {
                drawRoundRect(
                    brush = Brush.horizontalGradient(
                        colors = listOf(StudioCyan, Color(0xFF94A3B8), StudioAmber),
                        startX = pad,
                        endX = pad + usable,
                    ),
                    topLeft = Offset(pad, cy - trackH / 2f),
                    size = Size(usable, trackH),
                    cornerRadius = CornerRadius(trackH / 2f, trackH / 2f),
                )
            } else {
                drawRoundRect(
                    color = accentColor,
                    topLeft = Offset(pad, cy - trackH / 2f),
                    size = Size(usable * clamped, trackH),
                    cornerRadius = CornerRadius(trackH / 2f, trackH / 2f),
                )
            }

            drawRoundRect(
                color = StudioBorderStrong.copy(alpha = 0.7f),
                topLeft = Offset(pad, cy - trackH / 2f),
                size = Size(usable, trackH),
                cornerRadius = CornerRadius(trackH / 2f, trackH / 2f),
                style = Stroke(width = 1f),
            )

            // Studio thumb knob
            val tx = pad + usable * clamped
            val r = 10.dp.toPx()
            drawCircle(
                color = Color.Black.copy(alpha = 0.55f),
                radius = r + 1.dp.toPx(),
                center = Offset(tx, cy + 1.5.dp.toPx()),
            )
            drawCircle(
                brush = Brush.verticalGradient(
                    colors = listOf(FaderCapTop, FaderCapBottom),
                    startY = cy - r,
                    endY = cy + r,
                ),
                radius = r,
                center = Offset(tx, cy),
            )
            val thumbRing = if (isDualBlend) {
                if (clamped < 0.5f) StudioCyan else StudioAmberBright
            } else {
                accentColor
            }
            drawCircle(
                color = thumbRing,
                radius = r,
                center = Offset(tx, cy),
                style = Stroke(width = 2.dp.toPx()),
            )
            drawCircle(
                color = StudioTextPrimary,
                radius = 2.8.dp.toPx(),
                center = Offset(tx, cy),
            )
        }
    }
}

/**
 * Compact dark studio segmented control (e.g. 1 EQ / Dual EQ, Test Slider / Phone Volume).
 */
@Composable
fun StudioSegmentedToggle(
    options: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    activeColor: Color = StudioAmber,
    testTagPrefix: String = "segment",
) {
    val shape = RoundedCornerShape(10.dp)
    Row(
        modifier = modifier
            .clip(shape)
            .background(StudioSurface)
            .border(1.dp, StudioBorder, shape)
            .padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        options.forEachIndexed { idx, label ->
            val selected = idx == selectedIndex
            Box(
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .height(32.dp)
                    .clip(RoundedCornerShape(7.dp))
                    .background(if (selected) activeColor.copy(alpha = 0.16f) else Color.Transparent)
                    .then(
                        if (selected) Modifier.border(1.dp, activeColor.copy(alpha = 0.55f), RoundedCornerShape(7.dp))
                        else Modifier
                    )
                    .clickable { onSelect(idx) }
                    .padding(horizontal = 8.dp)
                    .testTag("${testTagPrefix}_$idx"),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = label,
                    fontFamily = DmSansFontFamily,
                    fontSize = 11.5.sp,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                    color = if (selected) activeColor else StudioTextMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/**
 * Tactile dark hardware studio button with icon, label, and optional active indicator.
 */
@Composable
fun StudioActionButton(
    label: String,
    icon: ImageVector?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    isActive: Boolean = false,
    accentColor: Color = StudioAmber,
    filledWhenActive: Boolean = false,
    testTagName: String = "studio_button",
) {
    val shape = RoundedCornerShape(10.dp)
    val bgColor = when {
        isActive && filledWhenActive -> accentColor
        isActive -> accentColor.copy(alpha = 0.14f)
        else -> StudioSurfaceRaised
    }
    val borderColor = when {
        isActive -> accentColor.copy(alpha = if (filledWhenActive) 1f else 0.6f)
        else -> StudioBorderStrong
    }
    val fgColor = when {
        isActive && filledWhenActive -> StudioCanvas
        isActive -> accentColor
        else -> StudioText
    }

    Row(
        modifier = modifier
            .minimumInteractiveComponentSize()
            .height(38.dp)
            .clip(shape)
            .background(bgColor)
            .border(1.dp, borderColor, shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp)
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
