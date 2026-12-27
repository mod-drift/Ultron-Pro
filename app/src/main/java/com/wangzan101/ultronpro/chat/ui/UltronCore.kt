package com.wangzan101.ultronpro.chat.ui

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.wangzan101.ultronpro.ui.theme.UltronProTheme

/**
 * ULTRON-PRO's idle AI core: a breathing cyan core inside a slowly turning halo.
 * It stands still when the system reduces motion.
 */
@Composable
internal fun UltronCore(modifier: Modifier = Modifier) {
    val c = UltronProTheme.colors
    val still = UltronProTheme.reduceMotion
    val pulse = if (still) 0.5f else rememberInfiniteTransition(label = "ultron-core-pulse").animateFloat(
        0f, 1f, infiniteRepeatable(tween(1800), RepeatMode.Reverse), label = "ultron-core-pulse",
    ).value
    val angle = if (still) 0f else rememberInfiniteTransition(label = "ultron-core-spin").animateFloat(
        0f, 360f, infiniteRepeatable(tween(9000, easing = LinearEasing)), label = "ultron-core-spin",
    ).value
    Canvas(modifier.testTag("ultron-core")) {
        val w = size.width
        val center = Offset(w / 2, size.height / 2)
        val ringStroke = 1.5.dp.toPx()
        // Outer halo: soft, breathing glow.
        drawCircle(c.accent.copy(alpha = 0.10f + 0.12f * pulse), radius = w * 0.48f, center = center)
        drawCircle(c.edge, radius = w * 0.40f, center = center, style = Stroke(ringStroke))
        // Turning holographic arc.
        val arcBox = Size(w * 0.32f, w * 0.32f)
        val arcTopLeft = Offset(center.x - arcBox.width / 2, center.y - arcBox.height / 2)
        drawArc(c.accentSoft, 0f, 360f, useCenter = false, topLeft = arcTopLeft, size = arcBox, style = Stroke(ringStroke))
        drawArc(
            c.accent, angle - 90f, 110f, useCenter = false, topLeft = arcTopLeft, size = arcBox,
            style = Stroke(2.dp.toPx(), cap = StrokeCap.Round),
        )
        // Inner core: bright centre with a pulsing halo.
        drawCircle(c.accent.copy(alpha = 0.20f + 0.25f * pulse), radius = w * 0.20f, center = center)
        drawCircle(c.accent, radius = w * 0.12f, center = center)
        drawCircle(c.ink, radius = w * 0.055f + w * 0.015f * pulse, center = center)
    }
}
