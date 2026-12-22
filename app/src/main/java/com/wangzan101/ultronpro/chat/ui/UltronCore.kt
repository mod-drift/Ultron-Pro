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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.wangzan101.ultronpro.ui.theme.UltronProTheme
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * The circular AI core in the center of the empty dialogue is driven by real application status and does not make decorative fake actions.
 *Status is calculated by the caller based on actual task, voice and confirmation status.
 */
internal enum class UltronCoreState(val label: String) {
    Idle("idle"),
    Listening("listening"),
    Thinking("thinking"),
    Executing("executing"),
    WaitingApproval("waiting_approval"),
    Speaking("speaking"),
}

/**
 * ULTRON-PRO 's circular AI core: Radial tic, scan arc, inner core pulse and wave shapes vary with [state].
 * Remain still when the system is turned on to reduce dynamic effects.
 */
@Composable
internal fun UltronCore(
    state: UltronCoreState = UltronCoreState.Idle,
    modifier: Modifier = Modifier,
) {
    val c = UltronProTheme.colors
    val still = UltronProTheme.reduceMotion
    val active = state != UltronCoreState.Idle
    val warm = state == UltronCoreState.WaitingApproval
    val ring = if (warm) c.warn else c.accent
    val pulseSpec = when (state) {
        UltronCoreState.Idle -> 2200
        UltronCoreState.Listening -> 1300
        UltronCoreState.Thinking -> 900
        UltronCoreState.Executing -> 700
        UltronCoreState.WaitingApproval -> 1100
        UltronCoreState.Speaking -> 520
    }
    val spinSpec = when (state) {
        UltronCoreState.Idle -> 9000
        UltronCoreState.Listening -> 5200
        UltronCoreState.Thinking -> 1700
        UltronCoreState.Executing -> 2300
        UltronCoreState.WaitingApproval -> 6000
        UltronCoreState.Speaking -> 4200
    }
    val pulse = if (still) 0.5f else rememberInfiniteTransition(label = "ultron-core-pulse").animateFloat(
        0f, 1f, infiniteRepeatable(tween(pulseSpec), RepeatMode.Reverse), label = "ultron-core-pulse",
    ).value
    val angle = if (still || !active) 0f else rememberInfiniteTransition(label = "ultron-core-spin").animateFloat(
        0f, 360f, infiniteRepeatable(tween(spinSpec, easing = LinearEasing)), label = "ultron-core-spin",
    ).value
    val wave = if (still) 0f else rememberInfiniteTransition(label = "ultron-core-wave").animateFloat(
        0f, 1f, infiniteRepeatable(tween(if (state == UltronCoreState.Speaking) 520 else 900, easing = LinearEasing)),
        label = "ultron-core-wave",
    ).value
    val scan = if (still || !active) 0f else rememberInfiniteTransition(label = "ultron-core-scan").animateFloat(
        0f, 1f, infiniteRepeatable(tween(2600, easing = LinearEasing)), label = "ultron-core-scan",
    ).value

    Canvas(
        modifier
            .testTag("ultron-core")
            .semantics { contentDescription = "ULTRON-PRO core ${state.label}" },
    ) {
        val w = size.width
        val center = Offset(w / 2, size.height / 2)
        val ringStroke = 1.5.dp.toPx()

        // Outer halo: soft breathing glow; amber and stronger when waiting for approval.
        drawCircle(ring.copy(alpha = if (warm) 0.14f + 0.14f * pulse else 0.08f + 0.12f * pulse), radius = w * 0.48f, center = center)
        drawCircle(c.edge, radius = w * 0.40f, center = center, style = Stroke(ringStroke))

        // Radial indicators: 36 ticks, brighter near the scan head.
        val tickCount = 36
        val scanAngle = (scan * 360f - 90f) * PI.toFloat() / 180f
        for (i in 0 until tickCount) {
            val a = i.toFloat() / tickCount * 2f * PI.toFloat()
            val inside = cos(a - scanAngle) > 0.55f
            val len = w * (if (inside) 0.035f else 0.020f) * (if (state == UltronCoreState.Thinking) 1.25f else 1f)
            val rim = w * 0.355f
            val start = Offset(center.x + cos(a) * rim, center.y + sin(a) * rim)
            val end = Offset(center.x + cos(a) * (rim - len), center.y + sin(a) * (rim - len))
            val alpha = when {
                still || !active -> 0.30f
                inside -> 0.80f
                else -> 0.24f
            }
            drawLine(ring.copy(alpha = alpha), start, end, strokeWidth = if (inside) 1.8.dp.toPx() else 1.dp.toPx(), cap = StrokeCap.Round)
        }

        // Turning holographic arcs.
        val arcBox = Size(w * 0.32f, w * 0.32f)
        val arcTopLeft = Offset(center.x - arcBox.width / 2, center.y - arcBox.height / 2)
        drawArc(c.accentSoft, 0f, 360f, useCenter = false, topLeft = arcTopLeft, size = arcBox, style = Stroke(ringStroke))
        val sweepSpan = when (state) {
            UltronCoreState.Thinking -> 240f
            UltronCoreState.Executing -> 150f
            UltronCoreState.Listening -> 120f
            UltronCoreState.Speaking -> 90f
            UltronCoreState.WaitingApproval -> 70f
            UltronCoreState.Idle -> 100f
        }
        drawArc(
            ring, angle - 90f, if (still) 90f else sweepSpan, useCenter = false, topLeft = arcTopLeft, size = arcBox,
            style = Stroke(2.dp.toPx(), cap = StrokeCap.Round),
        )

        // Scanning sweep: a faint radial line that rotates only for active states.
        if (!still && active) {
            val a = (scan * 360f - 90f) * PI.toFloat() / 180f
            val inner = w * 0.14f
            val outer = w * 0.395f
            drawLine(
                ring.copy(alpha = 0.40f),
                Offset(center.x + cos(a) * inner, center.y + sin(a) * inner),
                Offset(center.x + cos(a) * outer, center.y + sin(a) * outer),
                strokeWidth = 1.dp.toPx(), cap = StrokeCap.Round,
            )
        }

        // Inner core: bright centre with a pulsing halo.
        drawCircle(ring.copy(alpha = 0.18f + 0.28f * pulse), radius = w * 0.20f, center = center)
        drawCircle(ring, radius = w * 0.115f, center = center)
        drawCircle(c.ink, radius = w * 0.05f + w * 0.014f * pulse, center = center)

        // Waveform visualisation for listening and speaking; steady dots for the other active states.
        if (state == UltronCoreState.Listening || state == UltronCoreState.Speaking) {
            val bars = 9
            val barWidth = maxOf(1.5.dp.toPx(), w * 0.018f)
            val spread = w * 0.24f
            for (i in 0 until bars) {
                val t = (i + 0.5f) / bars
                val x = center.x + (t - 0.5f) * spread
                val shape = 0.35f + 0.65f * kotlin.math.abs(sin((wave * 2f * PI.toFloat()) + i * 0.8f))
                val amplitude = w * 0.085f * (if (state == UltronCoreState.Speaking) shape else 0.55f * shape + 0.15f)
                if (still) {
                    drawCircle(ring.copy(alpha = 0.7f), radius = barWidth * 0.6f, center = Offset(x, center.y))
                } else {
                    drawLine(ring.copy(alpha = 0.78f), Offset(x, center.y - amplitude), Offset(x, center.y + amplitude), strokeWidth = barWidth, cap = StrokeCap.Round)
                }
            }
        }
        if (state == UltronCoreState.Executing && !still) {
            // Small moving progress dot on the outer ring to show real execution.
            val a = (angle * PI / 180.0).toFloat()
            drawCircle(ring, radius = 2.4.dp.toPx(), center = Offset(center.x + cos(a) * w * 0.40f, center.y + sin(a) * w * 0.40f))
        }
        if (warm) {
            // Restrained red/amber warning ring while waiting for approval.
            drawCircle(Color(0xFFFF5A52).copy(alpha = 0.35f + 0.35f * pulse), radius = w * 0.44f, center = center, style = Stroke(1.dp.toPx()))
        }
    }
}
