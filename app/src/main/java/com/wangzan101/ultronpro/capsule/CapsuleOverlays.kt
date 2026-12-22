package com.wangzan101.ultronpro.capsule

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.graphics.TransformOrigin
import com.wangzan101.ultronpro.UltronProApp
import com.wangzan101.ultronpro.R
import com.wangzan101.ultronpro.i18n.tr
import com.wangzan101.ultronpro.task.ConfirmationNotifier
import com.wangzan101.ultronpro.task.TaskService
import com.wangzan101.ultronpro.chat.ui.ChatCopy
import com.wangzan101.ultronpro.ui.theme.UltronProTheme
import com.wangzan101.ultronpro.ui.theme.animationsOff
import kotlinx.coroutines.delay

// Capsule: interface between card, voice panel and capsule body
/** Card window: is a card at length, the window is hidden visibly when it is closed, the content is empty. The point of the power button in the title bar is replaced by the checkout confirmation, the small list is the one in which the "common task" is clicked, and the first one is ticked is a box.
 * In non-standard mode, the entire card is replaced by [Density.zoomed] density rendering: width, font, and spacing are scaled proportionally; the upper limit of height is still converted according to the real screen height (toDp in Provider). */
@Composable
internal fun CapsuleController.CardOverlay() {
    val c = card ?: return
    UltronProTheme(reduceMotion = animationsOff(context)) {
        val scale = last?.cardScale ?: CapsuleCardScale.DEFAULT
        CompositionLocalProvider(
            LocalDensity provides LocalDensity.current.zoomed(scale.factor),
            LocalCapsuleCardScale provides scale,
        ) {
            val height = if (cardHeight > 0) with(LocalDensity.current) { cardHeight.toDp() } else Dp.Unspecified
            OverlayMotion(open = !closing, origin = ::cardOrigin, onClosed = ::closed, onOpened = {
                cardOut = true
                // From the fan-shaped entrance: the card comes out, and the capsule no longer needs to get out of the way (it already gets out of the way when the card is open)
                launching = false
                syncWindowVisibility()
            }) {
                val fill = savedFill
                if (fill != null) {
                    FillCard(
                        fill, focusable = inputUi.open, onValue = { i, text -> savedFill = savedFill?.with(i, text) },
                        onFocus = ::openInput, onSend = ::sendFill, onClose = ::collapse, height = height,
                    )
                } else if (savedList) {
                    val tasks by (context.applicationContext as UltronProApp).recommendedTasks.tasks.collectAsState()
                    SavedCard(
                        tasks, onPick = { task -> pinned?.let { pickSaved(task, it) } },
                        onManage = {
                            open(null)
                            collapse()
                        },
                        onClose = ::collapse, height = height,
                    )
                } else CapsuleCard(
                    c, preview, zoomed, actions, { elapsed(it) }, input = inputUi, thread = thread, height = height, onHandle = ::onHandle,
                    queuedCount = CapsuleCards.conversationOf(c)?.let { id ->
                        followUps.count { it.conversationId == id && !it.claimed && it.source == com.wangzan101.ultronpro.task.QueuedSource.Explicit }
                    } ?: 0,
                    onQueued = { CapsuleCards.conversationOf(c)?.let(::open) },
                )
            }
        }
    }
}

/** In the panel window: press the layer that fills the screen when speaking, and stick to the current position of the star; usually there is nothing. */
@Composable
internal fun CapsuleController.VoicePanelOverlay() {
    if (!talk.active) return
    val a = windowOn?.overlays()?.area()
    val top = placedY + room()
    val bottom = placedY + (window?.height ?: 0) - room()
    UltronProTheme(reduceMotion = animationsOff(context)) {
        CapsuleVoicePanel(
            talk, top, bottom.coerceAtLeast(top), a?.insetTop ?: 0, a?.insetBottom ?: 0, tapSends = talkInto != null,
            onCancel = if (talkInto != null) ::cancelTalk else null,
        )
    }
}

/** In the window on the side: a pill, a capsule or that one; after the card comes out, it is empty when the fan is open (before it starts to be folded), and when the card is retracted, a pill pops out from the side at the same time. Display that sentence when the sentence is flashing on the capsule. */
@Composable
internal fun CapsuleController.CapsuleOverlay() {
    val shown = view ?: return
    if (card != null && cardOut && !closing) return
    // The fan is open: a side away, the fan comes out of the side at the beginning, the button goes back to it
    if (arcOpen && !arcClosing) return
    // I've been ordered to go to the entrance of the card, the card is still out: then move aside, and then I'll come back and get the card
    if (launching) return
    val n = note
    val v = if (n == null || shown.kind == CapsuleKind.HandedOver) shown
        else shown.copy(kind = n.kind, text = n.text, detail = null, count = 0, needCount = 0, pill = true, widthEpoch = -n.id)
    if (edgeHidden) {
        UltronProTheme(reduceMotion = animationsOff(context)) {
            // The window is as big as a one, and the whole block is moved outside the screen, leaving only the 20dp half circle with the square:
            // When the window sizes change, the system does not run the window zoom
            Box(
                Modifier.size(CapsuleController.BALL_DP.dp),
                contentAlignment = if (dock.side == DockSide.Right) Alignment.CenterStart else Alignment.CenterEnd,
            ) {
                CapsuleEdgeContent(dock.side, alpha, running = CapsuleEdge.showsRunningGlow(v.kind, v.needCount)) {
                    wake()
                    place()
                }
            }
        }
        return
    }
    val talking = talk.active && !talk.released
    UltronProTheme(reduceMotion = animationsOff(context)) {
        // Put the action effect away and change it to a half-round ([finishTuck]) frame when it's closed; and don't put another one out of the frame of [tuckPending].
        // Drag it out from the semicircle and place it directly (instant)
        OverlayMotion(open = !tucking && !tuckPending, origin = { TransformOrigin(if (dock.side == DockSide.Right) 1f else 0f, 0.5f) },
            onClosed = { finishTuck() }, instant = revealInstant) {
            CapsuleContent(
                v,
                onTap = ::tapCapsule,
                onSendScreen = ::previewScreen,
                flash = flash,
                onStop = { v.runKey?.let { TaskService.cancel(context, it) } },
                onHandBack = { v.runKey?.let { TaskService.handBack(context, runKey = it) } },
                side = dock.side,
                tapLabel = CapsuleLauncher.tapLabel(v.kind, noteOpensUltronPro = n?.opensUltronPro == true),
                onSwapSide = if (v.kind == CapsuleKind.HandedOver) null else ::swapSide,
                alpha = alpha,
                holding = talking && talk.byTouch,
                onTalk = if (canTalk()) ::toggleTalk else null,
                talkLabel = tr(if (talking && !talk.byTouch) R.string.capsule_voice_send else R.string.capsule_voice_talk),
            )
        }
    }
}

/** Elapsed time, updated every second; null when the elapsed time is not displayed. */
@Composable
internal fun CapsuleController.elapsed(startedAt: Long?): String? {
    if (startedAt == null) return null
    val now by produceState(System.currentTimeMillis(), startedAt) {
        while (true) {
            value = System.currentTimeMillis()
            delay(1_000L - value % 1_000L)
        }
    }
    return ChatCopy.clock(now - startedAt)
}

internal fun CapsuleController.appLabel(pkg: String): String = appLabels.getOrPut(pkg) { ConfirmationNotifier.appLabel(context, pkg) }

internal fun CapsuleController.reasonLabel(reason: String): String? = when (reason) {
    "captcha" -> R.string.takeover_reason_captcha
    "login" -> R.string.takeover_reason_login
    "access_blocked" -> R.string.takeover_reason_access_blocked
    "payment" -> R.string.takeover_reason_payment
    // "I need you to decide," and then "I need you: "" and repeat, "in model."
    else -> null
}?.let(context::getString)
