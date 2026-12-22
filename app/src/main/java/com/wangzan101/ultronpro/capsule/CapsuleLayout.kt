package com.wangzan101.ultronpro.capsule

import android.animation.ValueAnimator
import android.view.Gravity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import android.graphics.Rect
import com.wangzan101.ultronpro.cap.phone.a11y.OverlayPlacement
import com.wangzan101.ultronpro.ui.theme.animationsOff
import com.wangzan101.ultronpro.capsule.CapsuleController.Companion.EDGE_MARGIN_DP
import com.wangzan101.ultronpro.capsule.CapsuleController.Companion.TOP_GAP_DP
import com.wangzan101.ultronpro.capsule.CapsuleController.Companion.PILL_DP
import com.wangzan101.ultronpro.capsule.CapsuleController.Companion.BALL_DP
import com.wangzan101.ultronpro.capsule.CapsuleController.Companion.SLIVER_DP
import com.wangzan101.ultronpro.capsule.CapsuleController.Companion.BAR_DP
import com.wangzan101.ultronpro.capsule.CapsuleController.Companion.SNAP_MS

// Capacitors: position calculations, drag and paste
/** The range that can be placed; when [ime] is true, get out of the way of the input method ([at], the default is above the current input method). */
internal fun CapsuleController.area(ime: Boolean = true, at: Int? = imeTop): DockArea? = windowOn?.overlays()?.area()?.let {
    val room = room()
    DockArea.of(it, margin = dp(EDGE_MARGIN_DP), gap = dp(TOP_GAP_DP), room = room)
        .let { a -> if (ime) a.above(at, dp(TOP_GAP_DP), room) else a }
}

/** The range of the card: let go of the highest input method in this round; when the pinyin candidate line comes out and is withdrawn, the card will not become taller or move up or down. */
internal fun CapsuleController.cardArea(): DockArea? = area(at = cardImeTop)

internal fun CapsuleController.room() = dp(CapsuleShadowRoom.value.toInt())

internal fun CapsuleController.isBar() = view?.kind == CapsuleKind.HandedOver

/**
 * The window is set by the place where the note is made: the capsule is on the side of the note, the "you handle" is right in the top, the card is centered and the top is set by the percentage of the note;
 * If it cannot be placed or the input method cover is reached, move it up (the maximum height of the card becomes shorter at the same time). When the card changes height (the card is changed and the content is changed), the window changes accordingly and is placed again, but the top does not move.
 */
internal fun CapsuleController.place() {
    val w = window ?: return
    if (dragging || snap?.isRunning == true) return
    val a = area() ?: return
    placeCard()
    val h = w.height.coerceAtLeast(dp(PILL_DP))
    if (isBar()) {
        placedY = CapsuleDocking.fitY(CapsuleDocking.y(barFraction, a, dp(BAR_DP)), a, h)
        w.place(OverlayPlacement(Gravity.TOP or Gravity.CENTER_HORIZONTAL, 0, placedY))
        return
    }
    // The window was empty when the card was spread, and it was parked on the side: one came out when it was closed
    val d = dock
    // Enter the method to the original position: the capsule and the card are moved to it and then put it back on the ground
    val base = area(ime = false) ?: a
    val natural = CapsuleDocking.fitY(CapsuleDocking.y(d.fraction, base, dp(PILL_DP)), base, h)
    placedY = CapsuleDocking.fitY(natural, a, h)
    val side = if (d.side == DockSide.Left) Gravity.LEFT else Gravity.RIGHT
    // The window is still so big when hidden, the whole block is moved to the screen with only half a circle (see [CapsuleEdge.tuckedOffset]): the window size is the same when changed status.
    // [tuckPending]: The animation has just finished playing, but the content is still faded. The window has been moved first, and the semicircle will be changed in the next frame.
    val offset = if (edgeHidden || tuckPending) CapsuleEdge.tuckedOffset(d.side, a, room(), dp(BALL_DP - SLIVER_DP))
        else CapsuleDocking.edgeOffset(d.side, a)
    w.place(OverlayPlacement(Gravity.TOP or side, offset, placedY))
}

/**
 * Arrange the card window: Center the left and right, and press the ratio noted on the top. The maximum height of the card is determined by the screen and input rules. If the content is changed, it will be rearranged, and the window will be resized and repositioned.
 * The input method is calculated based on the highest form in this round ([cardArea]): when typing, one extra line of Pinyin candidate lines will be retracted, and the card will not change in height or move up or down.
 * When it is just expanded and the window is still empty, place the cards according to their height (conversation cards are fixed at a fixed height; task cards are taller according to content, and the shortest one is calculated first), and there is no need to move it when the content comes out.
 */
internal fun CapsuleController.placeCard() {
    val w = cardWindow ?: return
    val c = card ?: return
    val a = cardArea() ?: return
    windowOn?.overlays()?.area()?.let { cardHeight = CardDocking.maxHeight(it.height, a, room()) }
    val base = area(ime = false) ?: a
    val expected = if (c is CardView.Chat) cardHeight + 2 * room() else dp(PILL_DP)
    cardY = CardDocking.y(cardFraction, base, a, cardFull(base), maxOf(w.height, expected))
    cardTop = cardY
    w.place(OverlayPlacement(Gravity.TOP or Gravity.CENTER_HORIZONTAL, 0, cardY))
}

/** The window height of the tallest card (dialogue card) in the range [base] without input method (including the shaded edge): the proportion of the top of the card is calculated according to this. */
internal fun CapsuleController.cardFull(base: DockArea): Int =
    CardDocking.maxHeight(windowOn?.overlays()?.area()?.height ?: 0, base, room()) + 2 * room()

/**
 * Where can I drag: The capsule and the whole one can be dragged; the card can only be dragged by pressing the title bar (swiping up and down in the middle is scrolling), and cannot be dragged when the screen is enlarged.
 * You can also press and hold a capsule to speak (that one cannot; it also cannot be used when voice input is set to not be used, long pressing is still a click).
 * Turns off the "long-on-capacitor" and does nothing: it's taken long and cut down (not as a click on a fan) and gives it to [ignoreHold] to swallow.
 */
internal fun CapsuleController.applyDrag() {
    window?.draggable(drag)
    val talkable = canTalk()
    // Says you can't say that
    if (!talkable && talk.active) talk.abort()
    val hold = when (CapsuleLauncher.longPress(talkable, flags.capsuleHoldToTalk())) {
        CapsuleLongPress.Talk -> talkHold
        CapsuleLongPress.Ignore -> ignoreHold
        CapsuleLongPress.Tap -> null
    }
    window?.holdable(hold, CapsuleTalk.HOLD_MS)
    cardWindow?.draggable(cardDrag, cardHandle.takeIf { !zoomed } ?: Rect())
}

/** The card reports the position of the title bar. */
internal fun CapsuleController.onHandle(r: Rect) {
    if (r == cardHandle) return
    cardHandle = r
    applyDrag()
}

/** Slide to the edge after letting go; swing directly over when the animation is turned off. */
internal fun CapsuleController.snapTo(fromX: Int, y: Int, toX: Int) {
    val w = window ?: return
    placedY = y
    if (animationsOff(context) || fromX == toX) {
        place()
        return
    }
    snap = ValueAnimator.ofInt(fromX, toX).setDuration(SNAP_MS).apply {
        addUpdateListener { w.place(OverlayPlacement(Gravity.TOP or Gravity.LEFT, it.animatedValue as Int, y)) }
        addListener(object : android.animation.AnimatorListenerAdapter() {
            override fun onAnimationEnd(animation: android.animation.Animator) {
                snap = null
                place()
            }
        })
        start()
    }
}

/** Instead of dragging when reading the screen: switch to the other side. */
internal fun CapsuleController.swapSide() {
    dock = dock.copy(side = if (dock.side == DockSide.Left) DockSide.Right else DockSide.Left)
    flags.setCapsuleDock(dock)
    place()
}
