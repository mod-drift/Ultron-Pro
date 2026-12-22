package com.wangzan101.ultronpro.capsule

import com.wangzan101.ultronpro.diag.UltronProLog
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.TransformOrigin
import com.wangzan101.ultronpro.task.TaskRun
import com.wangzan101.ultronpro.task.TaskService
import com.wangzan101.ultronpro.ui.theme.animationsOff
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import com.wangzan101.ultronpro.capsule.CapsuleController.Companion.TAG

// Capsule: Click, expand and close and card moves
/**
 * Click on a pill or capsule (real touch is the same as screen reading, not double-click): when a sentence is flashing, only process that sentence (if it says you want to open ULTRON-PRO, open it, otherwise close it);
 * It starts with a fan "talk" and starts with a sound; it closes when it is open; it can start with a fan, and it's urgent that App is handed over to you, and it's going to go straight to you.
 */
internal fun CapsuleController.tapCapsule() {
    val n = note
    clearNote()
    if (n != null) {
        if (n.opensUltronPro) open(null)
        return
    }
    // We're blocking it; we've ordered a sector to the card entrance, the card's still out
    if (capturing || launching) return
    val v = view ?: return
    // No fingers to talk like that
    if (talk.active && !talk.byTouch && !talk.released) {
        toggleTalk()
        return
    }
    when {
        // (a) Defensive: the window that is hidden in the sector, the window that is covered in the sector (see [ArcFrame.cover]), does not really touch it;
        // The other way around is to close it up when it comes here. One is coming back and it's just re-opening
        arcOpen && !arcClosing -> closeArc()
        CapsuleLauncher.opensArc(v.kind) -> openArc()
        else -> expand()
    }
}

/**
 * Expand the card (the idle icon is an idle card). Each time it is expanded, the idle card is reread according to which conversation the user is in at the moment, without taking the last copy.
 * If the disk needs to be read first and then expanded (reminder, idle), the [Job] will be returned. When the job is completed, the card will have been expanded; if it is expanded immediately, null will be returned.
 */
internal fun CapsuleController.expand(): Job? {
    val v = view ?: return null
    // The one you should see at this point, not the one you were given the last time you were in the fan entrance
    pinned = null
    savedList = false
    savedFill = null
    // It is worth recalling that the selected notifications were entered in today ' s reminder dialogue (a message from ULTRON-PRO, not a model), which became the current dialogue;
    // And then you start the card as if you were free. And then the card goes on. And then you do it without writing
    if (v.kind == CapsuleKind.Notice) {
        return scope.launch {
            com.wangzan101.ultronpro.proactive.NoticeHintList.openTalk(context)
            idle = loadIdle()
            open()
            refresh()
        }
    }
    if (v.kind == CapsuleKind.Idle) return openIdle()
    open()
    refresh()
    scope.launch {
        val fresh = loadIdle()
        if (fresh != idle) {
            idle = fresh
            refresh()
        }
    }
    return null
}

/**
 * Expand the card: first note the position of the one at the moment, and the card will grow from there. The fan shape and the card are not open at the same time: close the fan shape directly when it is still there (including being folded),
 * Do not leave out the 180ms fan-shaped window of the activation effect that presses on the card and swallows the point at the overlap.
 */
internal fun CapsuleController.open() {
    if (arcOpen) closeArc(instant = true)
    if (!expanded) anchorY = placedY + (window?.height ?: 0) / 2
    expanded = true
    closing = false
    syncWindowVisibility()
}

/** Return to the ULTRON-PRO dialogue (the same entrance as the click notification). */
internal fun CapsuleController.open(conversationId: String?) {
    runCatching { context.startActivity(TaskService.openAppIntent(context, conversationId)) }
        .onFailure { UltronProLog.w(TAG, "could not open ULTRON-PRO from capsule", it) }
}

/** ULTRON-PRO is "ULTRON-PRO" for "ULTRON-PRO"; [hint] is a target with the past (words not sent in the card input box), not always with. */
internal fun CapsuleController.openTeach(hint: String? = null) {
    val intent = TaskService.openAppIntent(context).putExtra(com.wangzan101.ultronpro.ui.MainActivity.EXTRA_OPEN_TEACH, true)
    if (hint != null) intent.putExtra(com.wangzan101.ultronpro.ui.MainActivity.EXTRA_TEACH_GOAL, hint)
    runCatching { context.startActivity(intent) }.onFailure { UltronProLog.w(TAG, "could not open teaching from capsule", it) }
}

/** Click outside the window: first close the enlarged screen, and then close the card; the normally displayed one closes the border (the same path as when it is idle). */
internal fun CapsuleController.outside() {
    val v = view
    when {
        zoomed -> zoom(false)
        expanded -> collapse()
        v != null && CapsuleEdge.shouldTuckOnOutside(
            hideAtEdge = last?.hideAtEdge == true,
            edgeHidden = edgeHidden,
            kind = v.kind,
            pill = v.pill,
            needs = v.needCount,
            expanded = expanded,
            arcOpen = arcOpen,
            dragging = dragging,
            talking = talk.active,
            note = note != null,
        ) -> tuckAtEdge()
    }
}

/**
 * Hide the normally displayed welt: take the same path as when idle, first clear the last active time and then [fade] start and close the animation.
 * After playing, use [finishTuck] to move the window and [commitTuck] to change the semicircle; no additional animation will be created.
 */
internal fun CapsuleController.tuckAtEdge() {
    lastActive = 0L
    fade()
}

internal fun CapsuleController.freshChat(fresh: Boolean) {
    idle = idle?.copy(fresh = fresh)
    // The one that's specified at the fan entrance can be replaced by a new conversation
    pinned = pinned?.copy(fresh = fresh)
    refresh()
}

/** Close the card: The input box is immediately closed (the focus is returned to the app below), and the card is really closed only after it is retracted to that position ([closed]); it is closed directly when the animation is turned off. */
internal fun CapsuleController.collapse() {
    if (capturing || !expanded) return
    closeInput()
    if (closing) return
    if (animationsOff(context) || card == null) {
        resetCard()
        refresh()
        return
    }
    closing = true
    syncWindowVisibility()
}

internal fun CapsuleController.closed() {
    if (!closing) return
    resetCard()
    refresh()
}

/** The origin of card scaling: the side where the one is docked, and the height is the position of the center of that one on the card (take the upper and lower sides when it exceeds the card). */
internal fun CapsuleController.cardOrigin(size: Size): TransformOrigin {
    val y = if (size.height > 0f) ((anchorY - cardTop) / size.height).coerceIn(0f, 1f) else 0f
    return TransformOrigin(if (dock.side == DockSide.Right) 1f else 0f, y)
}

internal fun CapsuleController.runFor(key: String): TaskRun? = tasks.runs.value.firstOrNull { it.key == key }
