package com.example.ui.theme

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize

/**
 * Shared snappy motion specs tuned for crisp, zero-jank 120 Hz VSync playback.
 */
object StudioMotion {
    val FloatSpring = tween<Float>(durationMillis = 170, easing = FastOutSlowInEasing)
    val CrispFloatSpring = tween<Float>(durationMillis = 130, easing = FastOutSlowInEasing)
    val SizeSpring = tween<IntSize>(durationMillis = 190, easing = FastOutSlowInEasing)
    val ColorSpring = tween<Color>(durationMillis = 150, easing = FastOutSlowInEasing)
    val DpSpring = tween<Dp>(durationMillis = 190, easing = FastOutSlowInEasing)
    val PressSpring = spring<Float>(dampingRatio = 0.85f, stiffness = Spring.StiffnessHigh)
}

/**
 * GPU-composited tactile press scale (zero layout invalidation, smooth at 120 Hz).
 */
fun Modifier.studioPressScale(
    interactionSource: InteractionSource,
    pressedScale: Float = 0.96f,
): Modifier = composed {
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) pressedScale else 1f,
        animationSpec = StudioMotion.PressSpring,
        label = "studio_press_scale",
    )
    graphicsLayer {
        scaleX = scale
        scaleY = scale
    }
}
