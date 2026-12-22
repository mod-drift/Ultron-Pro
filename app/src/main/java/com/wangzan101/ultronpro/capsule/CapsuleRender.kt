package com.wangzan101.ultronpro.capsule

import com.wangzan101.ultronpro.diag.UltronProLog
import android.view.Gravity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import com.wangzan101.ultronpro.cap.phone.a11y.OverlayPlacement
import com.wangzan101.ultronpro.cap.phone.a11y.OverlayWindow
import com.wangzan101.ultronpro.cap.phone.a11y.ScreenAccessibility
import com.wangzan101.ultronpro.capsule.CapsuleController.Snapshot
import com.wangzan101.ultronpro.capsule.CapsuleController.Companion.TAG

// Capsules: render windows by status, visible sync and reset
internal fun CapsuleController.render(s: Snapshot) {
    last = s
    val service = s.service
    if (windowOn != null && windowOn !== service) {
        regionSession.end()
        talk.abort()
        window = null
        cardWindow = null
        panelWindow = null
        arcWindow = null
        arcOpen = false
        arcClosing = false
        arcFoot = null
        windowOn = null
    }
    val inputs = CapsuleInputs(
        s.runs, s.mode, s.ultronproInForeground, screenInteractive = !s.locked,
        serviceAvailable = service != null && service !== failedOn, cardOpen = expanded, kept = s.kept, fullscreen = s.fullscreen,
        notices = s.notices, viewing = s.viewing,
    )
    val shown = model.update(inputs, System.currentTimeMillis()) as? CapsuleView.Shown
    schedule(model.nextChangeAt)
    if (shown == null || service == null) {
        val suppressed = s.mode == CapsuleMode.Off || service == null || service === failedOn ||
            s.fullscreen || s.ultronproInForeground || s.locked
        hide(clearLastLook = s.mode == CapsuleMode.Off || !suppressed)
        return
    }
    // The App has been handed over to you: the one at the top replaces the card
    if (shown.kind == CapsuleKind.HandedOver) resetCard()
    view = shown
    // The fan becomes an emergency when it's open (or App in your hands): the fan is closed (no action) and the capsule comes out as it is
    if (CapsuleLauncher.closesOnChange(arcOpen, shown.kind)) closeArc(instant = true)
    // It turns into an emergency: the one that's at the entrance, the card picks up the thing as usual
    if (shown.kind.needsYou) {
        pinned = null
        savedList = false
        savedFill = null
    }
    card = if (expanded) pinned ?: CapsuleCards.of(model.cardRuns(), follow, idle, s.kept) else null
    // The conversation in the card (not on a list of commonly used tasks, in a box) and if it is finished, the fan is not left with the "see the results."
    if (!savedList && savedFill == null) (card as? CardView.Chat)?.let(CapsuleCards::conversationOf)?.let(model::viewed)
    if (expanded && card == null) resetCard()
    updateThread(card as? CardView.Chat, s.runs)
    // Replace with content without input box (e.g., you want to agree): close the input box and focus on App below
    if (inputUi.open && card?.let(CapsuleCards::input) == null) closeInput()
    val detail = card as? CardView.Detail
    val keptCard = card as? CardView.Kept
    if (keptCard != null) watchKept(keptCard.page.id)
    else watchPreview(detail?.takeIf { CapsuleCards.showsScreen(it.content) }?.run?.run?.key)
    val nowLook = CapsuleLook.of(shown)
    val previousLook = look
    val wakeOnShow = CapsuleEdge.shouldWake(
        hideAtEdge = s.hideAtEdge,
        visible = previousLook != null,
        previous = previousLook ?: lastLook,
        current = nowLook,
    )
    look = nowLook
    if (wakeOnShow) wake() else fade()
    val w = window ?: openWindows(service)
    if (w == null) {
        fadeJob?.cancel()
        look = null
        lastActive = 0L
        edgeHidden = false
        view = null
        card = null
        _showing.value = false
        return
    }
    lastLook = nowLook
    applyDrag()
    place()
    // The fan is on: re-spelled in a new shape (pacing changed, finished), the buttons change position and focus; they are closing and closing
    if (arcOpen && !arcClosing) layoutArc()
    _showing.value = true
}

/** Add several windows (first one, then card, fan-shaped at the top); if there is one that cannot be added, don’t add any, and return the notification. */
internal fun CapsuleController.openWindows(service: ScreenAccessibility): OverlayWindow? {
    val overlays = service.overlays()
    // The panel is first added, under one: the layer that's pressed and darkened when you're talking, does not cover the capsule
    val panel = overlays.open(OverlayPlacement(Gravity.TOP or Gravity.LEFT), touchable = false) { VoicePanelOverlay() }
    // Normal display of one: point closes the edge outside it (half circle, / fan is blocked by [CapsuleEdge.shouldTuckOnOutside])
    val ball = overlays.open(OverlayPlacement(Gravity.TOP or Gravity.RIGHT), onOutside = ::outside, allowOffscreen = true) { CapsuleOverlay() }
    val cardW = ball?.let { overlays.open(OverlayPlacement(Gravity.TOP or Gravity.CENTER_HORIZONTAL), ::outside) { CardOverlay() } }
    // A window with a fan: point outside it and close it
    val arcW = cardW?.let { overlays.open(OverlayPlacement(Gravity.TOP or Gravity.LEFT), ::closeArc) { ArcOverlay() } }
    if (ball == null || cardW == null || arcW == null) {
        ball?.close()
        cardW?.close()
        panel?.close()
        failedOn = service
        UltronProLog.w(TAG, "capsule overlay unavailable, falling back to notifications")
        return null
    }
    window = ball
    cardWindow = cardW
    arcWindow = arcW
    panelWindow = panel
    windowOn = service
    syncWindowVisibility()
    // The new panel window hides first: it shouldn't leave anything on the screen without talking
    syncPanelWindow()
    for (it in listOf(ball, cardW)) it.onResize(::place)
    ball.onTouch {
        // Replacing the half-circle on ACTION_DOWN would turn the same touch into a full-ball click.
        if (!edgeHidden) wake()
    }
    cardW.onTouch { wake() }
    cardW.onBack(::back)
    watchIme(service)
    return ball
}

internal fun CapsuleController.refresh() {
    last?.let(::render)
}

/**
 * Dialogue [id] has been deleted: the task it just ended will be removed from the capsule and card immediately, and the card will no longer continue it (the one that just sent a message in the card; the idle card will continue it,
 * When expanded, change it to the one that opens the new conversation), press [CapsuleCards.of] to re-select the expanded card (if there is nothing, close it). To delete a conversation, first stop its task.
 * Wait for it to finish (up to 15 seconds) before deleting the record, so its task is generally over by this time; those who cannot wait for it to finish, or continue talking in the card after finishing but before deleting the record
 * (A new task will be opened in this conversation), and the next saved round will recreate the conversation and the capsule will display it as usual.
 */
internal fun CapsuleController.forget(id: String) {
    model.forget(id)
    if (follow == id) follow = null
    if (idle?.conversationId == id) idle = if (expanded) CardView.Chat(null) else null
    if (pinned?.conversationId == id) pinned = CardView.Chat(null)
    refresh()
}

internal fun CapsuleController.hide(clearLastLook: Boolean = false) {
    // The boxed freezer is not a capsule window, and the capsule goes down, and it's off, or it's covered in a lock, or a call, or capturing can't be restored
    regionSession.end()
    snap?.cancel()
    fadeJob?.cancel()
    look = null
    if (clearLastLook) lastLook = null
    lastActive = 0L
    imeJob?.cancel()
    imeJob = null
    imeTop = null
    cardImeTop = null
    dragging = false
    tucking = false
    tuckJob?.cancel()
    tuckPending = false
    revealInstant = false
    edgeHidden = false
    talk.abort()
    talkIdle = null
    talkInto = null
    noteJob?.cancel()
    note = null
    window?.close()
    window = null
    cardWindow?.close()
    cardWindow = null
    panelWindow?.close()
    panelWindow = null
    arcWindow?.close()
    arcWindow = null
    launchJob?.cancel()
    launchJob = null
    arcOpen = false
    arcClosing = false
    arcFoot = null
    windowOn = null
    view = null
    resetCard()
    card = null
    _showing.value = false
}

internal fun CapsuleController.resetCard() {
    expanded = false
    closing = false
    cardOut = false
    launching = false
    syncWindowVisibility()
    follow = null
    pinned = null
    savedList = false
    savedFill = null
    zoomed = false
    cardHandle = null
    closeInput()
    inputUi = inputUi.collapsed()
    watchPreview(null)
    updateThread(null, emptyList())
}

/** Several windows are visible and visible when they alternate; empty content is only layouted and does not assume the responsibility of removing the screen from the old frame of the system window. A sector window is displayed before the sector is opened and the start of the start is closed. */
internal fun CapsuleController.syncWindowVisibility() {
    val visible = capsuleWindowVisibility(expanded, cardOut, closing, arcOpen, arcClosing, launching)
    window?.setVisible(visible.capsule)
    cardWindow?.setVisible(visible.card)
    arcWindow?.setVisible(arcOpen)
}

/**
 * Talk panel window: When talking, it fills the entire screen (dark the back) before appearing; when folded, it is first explicitly set to invisible and then retracted to no size.
 * Just like a card or a card, empty content and zero size cannot be regarded as invisible: after the Compose content is cleared, new frames may no longer appear.
 * The last frame of the canvas is "Transcript"... and the panel looks stuck on the screen.
 */
internal fun CapsuleController.syncPanelWindow() {
    val w = panelWindow ?: return
    // The "talk" of the fan is not pressed by the finger, and the "cancelled" point on the panel is obtained: this is when the panel is touched (the dark layer is also attached and not passed to the App below);
    // The finger was on one while you were pressing. The panel was still off
    w.setTouchable(talkCancellable())
    if (talk.active) {
        w.setFullScreen(true)
        w.setVisible(true)
    } else {
        w.setVisible(false)
        w.setFullScreen(false)
    }
}
