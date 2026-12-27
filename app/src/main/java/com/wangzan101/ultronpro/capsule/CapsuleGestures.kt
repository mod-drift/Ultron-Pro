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

// Capsule: click, expand, collapse and card actions
/**
 * Click on a pill or capsule (real touch is the same as screen reading, not double-clicking): when a sentence is flashing, only process that sentence (if it says you want to open ULTRON-PRO, open it, otherwise close it);
 * Start by "speaking" in the fan shape and speak immediately while you are still listening; close the fan shape when it is open; expand the fan shape immediately when you can make a fan shape; if there is an emergency and the app has been handed over to you, just expand the card as usual.
 */
internal fun CapsuleController.tapCapsule() {
    val n = note
    clearNote()
    if (n != null) {
        if (n.opensUltronPro) open(null)
        return
    }
    // Taking a screenshot; I clicked on the fan to go to the entrance of the card, but the card has not yet come out (the capsule is left open, and I can only click on it to read the screen): this does not count.
    if (capturing || launching) return
    val v = view ?: return
    // There is no kind of talking without finger pressing (fan-shaped "talking", screen-reading "talking"): clicking the capsule means "sending", and does not wait for it to finish listening.
    if (talk.active && !talk.byTouch && !talk.released) {
        toggleTalk()
        return
    }
    when {
        // Defensive: When the fan-shaped window is open, the window of the star is hidden, and the fan-shaped window covers its area (see [ArcFrame.cover]), and the real touch point cannot be here;
        // The other way (reading the screen) will still close it when you reach this point. When it is being folded, one has returned. Click it to re-expand it.
        arcOpen && !arcClosing -> closeArc()
        CapsuleLauncher.opensArc(v.kind) -> openArc()
        else -> expand()
    }
}

/**
 * Expand the card (the idle icon is an idle card). Each time it is expanded, the idle card is reread according to which conversation the user is in at the moment, without taking the last copy.
 * If the disk needs to be read first before expanding (reminder, idle), it returns [Job], and the card has been expanded when it is completed; if it is expanded immediately, null is returned.
 */
internal fun CapsuleController.expand(): Job? {
    val v = view ?: return null
    // What is expanded is the one that should be seen at the moment (progress, results, urgent matters), not the one designated last time at the fan-shaped entrance.
    pinned = null
    savedList = false
    savedFill = null
    // It is worth reminding: when you click on it, write the selected notifications into today's reminder conversation (a message from ULTRON-PRO, do not adjust the model), and that conversation becomes the current conversation;
    // Expand the card again just like when you are free, and the next card will be it. Even if it is not written (an error occurred), it will be unfolded as usual. Send screen, press and hold to talk the same as when idle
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
 * Expand the card: first note the position of the one at the moment, and the card will grow from there. The fan and the card are not open at the same time: close the fan directly when it is still there (including being folded),
 * There is no need to close the 180ms fan-shaped window of the activation effect that presses on the card and swallows the click at the overlap.
 */
internal fun CapsuleController.open() {
    if (arcOpen) closeArc(instant = true)
    if (!expanded) anchorY = placedY + (window?.height ?: 0) / 2
    expanded = true
    closing = false
    syncWindowVisibility()
}

/** Go back to the ULTRON-PRO dialog (the same entry as the notification point). */
internal fun CapsuleController.open(conversationId: String?) {
    runCatching { context.startActivity(TaskService.openAppIntent(context, conversationId)) }
        .onFailure { UltronProLog.w(TAG, "could not open ULTRON-PRO from capsule", it) }
}

/** Open the "Teach ULTRON-PRO" of ULTRON-PRO; [hint] is to bring the past target (words that are not issued in the card input box), and it will not be brought when there is none. */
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
 * To hide the normally displayed welt: take the same path as when idle, first clear the time of the last activity and then [fade] start and close the animation.
 * After playing, use [finishTuck] to move the window and [commitTuck] to change the semicircle; no additional animation will be created.
 */
internal fun CapsuleController.tuckAtEdge() {
    lastActive = 0L
    fade()
}

internal fun CapsuleController.freshChat(fresh: Boolean) {
    idle = idle?.copy(fresh = fresh)
    // The one designated by the fan-shaped entrance (which continues the user's conversation at the moment) can also be changed to a new conversation and then back again.
    pinned = pinned?.copy(fresh = fresh)
    refresh()
}

/** Collapse the card: The input box is immediately collapsed (the focus is returned to the app below), and the card is actually collapsed only after it is retracted to that position ([closed]); it is collapsed directly when the animation is turned off. */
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

/** The origin of the card scaling: the side where the card is docked, and the height is the position of the center of the card on the card (take the upper and lower sides when it exceeds the card). */
internal fun CapsuleController.cardOrigin(size: Size): TransformOrigin {
    val y = if (size.height > 0f) ((anchorY - cardTop) / size.height).coerceIn(0f, 1f) else 0f
    return TransformOrigin(if (dock.side == DockSide.Right) 1f else 0f, y)
}

internal fun CapsuleController.runFor(key: String): TaskRun? = tasks.runs.value.firstOrNull { it.key == key }
