package com.wangzan101.ultronpro.chat.ui

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.wangzan101.ultronpro.R
import com.wangzan101.ultronpro.core.frontdesk.DeskStep
import com.wangzan101.ultronpro.core.frontdesk.DeskTaskPhase
import com.wangzan101.ultronpro.core.frontdesk.DeskTaskView
import dev.chrisbanes.haze.HazeState
import com.wangzan101.ultronpro.ui.components.GlassSurface
import com.wangzan101.ultronpro.ui.components.StepItem
import com.wangzan101.ultronpro.ui.components.StepState as TimelineState
import com.wangzan101.ultronpro.ui.theme.UltronProIcons
import com.wangzan101.ultronpro.ui.theme.UltronProShapes
import com.wangzan101.ultronpro.ui.theme.UltronProTheme
import com.wangzan101.ultronpro.ui.theme.UltronProType


/** The items that are being processed are arranged in order: the items you want to deal with are at the front, then the items that are in progress (the items that have been recently moved are at the front), and the last in the queue. */
internal fun trayOrder(tasks: List<DeskTaskView>): List<DeskTaskView> =
    tasks.filter { it.inProgress }.sortedWith(
        compareBy<DeskTaskView> {
            when (it.state) {
                DeskTaskPhase.NeedsYou -> 0
                DeskTaskPhase.Running -> 1
                else -> 2
            }
        }.thenByDescending { it.updatedAt },
    )

/**
 * A line of glass prompts above the input field: The cards that the front desk is doing ([deskTaskCards]) only appear when they scroll out of the screen. [hidden] are the cards that cannot be seen at this time.
 * One time: the status point, the name, the step at this point, the time; and a few times: "N is waiting for you." Point it back to the card (the one that awaits you first).
 */
@Composable
internal fun DeskPill(hidden: List<DeskTaskView>, reduceMotion: Boolean, haze: HazeState?, onOpen: (String) -> Unit) {
    val active = trayOrder(hidden)
    if (active.isEmpty()) return
    val c = UltronProTheme.colors
    val head = active.first()
    val waiting = active.count { it.state == DeskTaskPhase.NeedsYou }
    val now = rememberNow(head.startedAt != null)
    Box(Modifier.fillMaxWidth().padding(bottom = 8.dp), contentAlignment = Alignment.Center) {
        GlassSurface(Modifier.testTag("desk-pill"), haze, UltronProShapes.Pill) {
            Row(
                Modifier.clip(UltronProShapes.Pill).clickable(role = Role.Button) { onOpen(head.taskId) }
                    .height(38.dp).padding(start = 14.dp, end = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                StatusDot(head.state, reduceMotion)
                if (active.size > 1) {
                    Text(stringResource(R.string.desk_pill_many, active.size), style = TrayText, fontWeight = FontWeight.Medium, color = c.ink, maxLines = 1)
                    if (waiting > 0) Text(stringResource(R.string.desk_pill_waiting, waiting), style = TrayText, color = c.warn, maxLines = 1)
                } else {
                    Text(
                        head.title, Modifier.widthIn(max = 140.dp), style = TrayText, fontWeight = FontWeight.Medium, color = c.ink,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        currentStep(head), Modifier.widthIn(max = 150.dp), style = TrayText,
                        color = if (head.state == DeskTaskPhase.NeedsYou) c.warn else c.ink2, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                    head.startedAt?.let { Text(ChatCopy.clock((now - it).coerceAtLeast(0L)), style = ClockText, color = c.ink3, maxLines = 1) }
                }
                Icon(UltronProIcons.Chevron, null, Modifier.size(14.dp), tint = c.ink3)
            }
        }
    }
}

/** At this moment when you move once every second (only if you are on timer), the time on the card and prompts will be calculated accordingly. */
@Composable
internal fun rememberNow(ticking: Boolean): Long {
    val now by produceState(System.currentTimeMillis(), ticking) {
        while (ticking) {
            value = System.currentTimeMillis()
            kotlinx.coroutines.delay(1000)
        }
    }
    return now
}

internal val TrayText = UltronProType.Caption.copy(fontSize = 13.sp, lineHeight = 18.sp)

/** This step at this moment: If there is no sentence in the mission report, it is the last step recorded, and if there is no sentence, it is the stage name. */
@Composable
internal fun currentStep(view: DeskTaskView): String =
    view.line ?: view.steps.lastOrNull()?.text ?: deskPhaseStyle(view).label

internal fun DeskStep.cardState(last: Boolean, waiting: Boolean): TimelineState = when {
    failed -> TimelineState.Failed
    !last -> TimelineState.Done
    waiting -> TimelineState.Paused
    else -> TimelineState.Current
}

/** One step on the vertical line: the dot on the left (the vertical line below connects to the next step), the middle step, the time from the beginning to this step on the right. */
@Composable
internal fun DeskStepRow(step: DeskStep, startedAt: Long?, first: Boolean, last: Boolean, waiting: Boolean) {
    val c = UltronProTheme.colors
    val state = step.cardState(last, waiting)
    val ink = when (state) {
        TimelineState.Done -> c.ink2
        TimelineState.Current -> c.ink
        TimelineState.Paused -> c.warn
        TimelineState.Failed -> c.bad
    }
    StepItem(state, first, last, dotY = 12.dp) {
        Row(Modifier.fillMaxWidth().padding(top = 3.dp, bottom = 5.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(step.text, Modifier.weight(1f), style = TrayText, color = ink)
            startedAt?.let {
                Text(ChatCopy.clock((step.atMs - it).coerceAtLeast(0L)), style = ClockText.copy(fontSize = 11.5.sp, lineHeight = 18.sp), color = c.ink3)
            }
        }
    }
}

/** The frontmost status point is prompted above the task card and the input field: a circle of black dots spreads out when doing it, an orange dot with a circle of breath when you are required to process it, a gray dot when queuing; it remains still when the animation is turned off. */
@Composable
internal fun StatusDot(phase: DeskTaskPhase, reduceMotion: Boolean) {
    val c = UltronProTheme.colors
    val color = when (phase) {
        DeskTaskPhase.NeedsYou -> c.warnSolid
        DeskTaskPhase.Running -> c.ink
        else -> c.ink3
    }
    val t = if (reduceMotion || phase == DeskTaskPhase.Queued) 0f else {
        val spec = if (phase == DeskTaskPhase.Running) infiniteRepeatable<Float>(tween(1600, easing = LinearEasing))
        else infiniteRepeatable(tween(900, easing = FastOutSlowInEasing), RepeatMode.Reverse)
        rememberInfiniteTransition(label = "tray-dot").animateFloat(0f, 1f, spec, label = "tray-dot-t").value
    }
    Box(
        Modifier.size(8.dp).drawBehind {
            val r = size.minDimension / 2
            when {
                reduceMotion -> Unit
                phase == DeskTaskPhase.Running -> drawCircle(
                    color.copy(alpha = 0.7f * (1f - t)), radius = (r + 4.dp.toPx()) * (0.5f + 0.9f * t), style = Stroke(2.dp.toPx()),
                )
                phase == DeskTaskPhase.NeedsYou -> drawCircle(color.copy(alpha = 0.25f - 0.2f * t), radius = (r + 4.dp.toPx()) * (1f + 0.3f * t))
            }
        }.background(color, CircleShape),
    )
}
