package com.wangzan101.ultronpro.capsule

import android.view.Gravity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import com.wangzan101.ultronpro.UltronProApp
import com.wangzan101.ultronpro.miniapp.MiniAppActivity
import com.wangzan101.ultronpro.miniapp.MiniApps
import com.wangzan101.ultronpro.chat.ui.ChatCopy
import com.wangzan101.ultronpro.settings.RecommendedTask
import com.wangzan101.ultronpro.cap.phone.a11y.OverlayPlacement
import com.wangzan101.ultronpro.capsule.CapsuleController.Companion.BALL_DP
import com.wangzan101.ultronpro.capsule.CapsuleController.Companion.EDGE_MARGIN_DP
import com.wangzan101.ultronpro.capsule.CapsuleController.Companion.NOTE_SENT_MS
import com.wangzan101.ultronpro.ui.theme.animationsOff
import kotlin.math.ceil
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

// Capacitors: Open, close, and set windows at sector entrances

/**
 * Where to place the buttons in the sector-shaped window (pixels): [spots] is the center of each button, x is the distance from the **outside** of the window (the side where the capsule stops; the right side of the stop is the right side of the window),
 * y is the distance from the top of the window; [from] is the center of the capsule (the same measurement method), from where the expansion animation grows. [reach] is the maximum width of the window:
 * The label stretches toward the screen, and is cut off when it cannot be placed, so that it does not exit the screen. [cover] is the minimum width and height of the window (the same measurement method): the piece left after the capsule is removed is also in the window,
 * Click the capsule again and the fan will catch it and put it away so that it will not be leaked to the app below. The window itself is placed according to [placement]: the outer side is fixed, and the window grows as wide as the width measured by the label.
 */
internal data class ArcFrame(
    val side: DockSide,
    val spots: List<ArcSpot>,
    val from: ArcSpot,
    val reach: Int,
    val cover: ArcSpot,
    val placement: OverlayPlacement,
) {
    companion object {
        /**
         * Replace the screen coordinates [screen] given by [ArcLayout.spots] with those in the window: [keep] the outside of the window, the outermost edge from the top, and the topmost button or capsule, leaving [pad] (shaded edge) for each.
         * The center of the capsule is at ([cx], [cy]), [keep] is the space occupied by the window before it opens (screen coordinates); [half] is the button radius;
         * The label extends up to the abscissa of the screen [inner] (when it stops on the right, it is the line on the left, when it stops on the left it is the line on the right); [screenWidth] is the width of the screen (when it stops on the right, the window is moved by the distance from the right).
         */
        fun of(
            screen: List<ArcSpot>, side: DockSide, cx: Int, cy: Int, screenWidth: Int, inner: Int, half: Int, pad: Int, keep: IntRect,
        ): ArcFrame? {
            if (screen.isEmpty()) return null
            val top = minOf(screen.minOf { it.y } - half, keep.top) - pad
            val bottom = keep.bottom - top
            return if (side == DockSide.Right) {
                val outer = maxOf(screen.maxOf { it.x } + half, keep.right) + pad
                ArcFrame(
                    side, screen.map { ArcSpot(outer - it.x, it.y - top) }, ArcSpot(outer - cx, cy - top),
                    reach = outer - inner, cover = ArcSpot(outer - keep.left, bottom),
                    placement = OverlayPlacement(Gravity.TOP or Gravity.RIGHT, screenWidth - outer, top),
                )
            } else {
                val outer = minOf(screen.minOf { it.x } - half, keep.left) - pad
                ArcFrame(
                    side, screen.map { ArcSpot(it.x - outer, it.y - top) }, ArcSpot(cx - outer, cy - top),
                    reach = inner - outer, cover = ArcSpot(keep.right - outer, bottom),
                    placement = OverlayPlacement(Gravity.TOP or Gravity.LEFT, outer, top),
                )
            }
        }
    }
}

/**
 * Click the capsule to expand the fan shape: press the button of the capsule at the moment (use the title of the thing the capsule is talking about at the moment for the status entry), arrange the window along the side where the capsule stops, and then display it;
 * The capsule is also out of the way, and it's a [arcFoot], and it's covered in a window. It's not a problem to spread the card as usual when it's not ready.
 * Expand the closing animation before it is finished ([arcClosing]): no need to re-assemble, the button will grow back from the current size.
 * The fan and the card are not opened at the same time: the card is not expanded when it is open (the actual touch point is not here, and the reading of the screen does not count); when the card is retracting, click on the capsule, the card is directly retracted and then the fan is expanded.
 */
internal fun CapsuleController.openArc() {
    if (view == null) return
    if (expanded) {
        if (!closing) return
        resetCard()
        refresh()
        if (view == null) return
    }
    if (arcOpen && arcClosing) {
        arcClosing = false
        syncWindowVisibility()
        wake()
        return
    }
    arcFoot = window?.let { IntSize(it.width, it.height) }?.takeIf { it.width > 0 && it.height > 0 }
    if (!layoutArc()) {
        expand()
        return
    }
    arcOpen = true
    arcClosing = false
    wake()
    syncWindowVisibility()
    // The little application with the nails may have changed its name and deleted it: read it backstage and re-sell it once it's open
    refreshMiniApps()
}

/**
 * Collapse the sector (click outside, click on a blank space, then click on the capsule, and select an entrance): the capsule will come back immediately, the button will retract into the capsule, and the window will be explicitly hidden and emptied after it is released ([arcClosed]).
 * [instant] or put it away directly when the animation is turned off: used when it becomes an emergency (the capsule must come out immediately as an emergency) or when the screen is rotated (the original position is no longer correct). Does nothing when not on.
 */
internal fun CapsuleController.closeArc(instant: Boolean = false) {
    if (!arcOpen) return
    if (instant || animationsOff(context)) {
        arcClosing = true
        arcClosed()
        return
    }
    if (arcClosing) return
    arcClosing = true
    syncWindowVisibility()
    wake()
}

/** The fan-shaped retracting animation is finished (or retracted directly): the window is hidden, the inside is emptied, and the capsule is returned. Do nothing when it is not folded (half-way unfolded). */
internal fun CapsuleController.arcClosed() {
    if (!arcOpen || !arcClosing) return
    arcOpen = false
    arcClosing = false
    arcFoot = null
    syncWindowVisibility()
    wake()
}

/**
 * Press the capsule button at the moment to reassemble the fan-shaped button, and reset the window (when it is open, the status changes when it is open, see [render]): the center of the capsule is calculated according to the position where it stops (the same set as [place] to place one),
 * The upper-down side (shows the status bar, bottom gesture bar and input method) is visible by the capsule. The block ([arcFoot], one count when not recorded) is also covered in the window.
 * Returns false if it cannot be placed.
 */
internal fun CapsuleController.layoutArc(): Boolean {
    val v = view ?: return false
    val w = arcWindow ?: return false
    val screen = windowOn?.overlays()?.area() ?: return false
    val a = area() ?: return false
    val items = CapsuleLauncher.items(
        v, statusTitle(v), flags.capsuleSlots(), savedTasks(), canTalk = canTalk(), miniApps = miniAppNames, unseen = model.unseen(),
    )
    val room = room()
    val density = context.resources.displayMetrics.density
    val side = dock.side
    // The window of a capsule is even with the shadow edge [BALL_DP]. It is square, and the visible capsule is in the center; when expanded into a capsule, the icon is still attached to the docked edge, and the center remains unchanged.
    val ball = dp(BALL_DP) / 2
    val cx = if (side == DockSide.Right) a.right - ball else a.left + ball
    val cy = placedY + ball
    // The window outside the capsule is attached to a.right, top of placedY
    val foot = arcFoot ?: IntSize(dp(BALL_DP), dp(BALL_DP))
    val keep = if (side == DockSide.Right) IntRect(a.right - foot.width, placedY, a.right, placedY + foot.height)
        else IntRect(a.left, placedY, a.left + foot.width, placedY + foot.height)
    // Also keep the system gesture area open at the bottom: the hidden button at the bottom does not fall in the area where it slides back to the desktop (clicking it will easily return to the desktop)
    val bottom = minOf(a.bottom - room, screen.height - screen.gestureBottom)
    val spots = ArcLayout.spots(items.size, side, cx, cy, top = a.top + room, bottom = bottom, density = density)
    val margin = dp(EDGE_MARGIN_DP)
    val inner = if (side == DockSide.Right) screen.insetLeft + margin else screen.width - screen.insetRight - margin
    val half = ceil(ArcLayout.BUTTON_DP * density / 2).toInt()
    val frame = ArcFrame.of(spots, side, cx, cy, screen.width, inner, half, room, keep) ?: return false
    arcItems = items
    arcFrame = frame
    w.place(frame.placement)
    return true
}

/** The title of the status entry: the target of the thing that the capsule is talking about at the moment (press [CapsuleView.Shown.runKey]), pressed into a line; if there is no such thing, it is null. */
internal fun CapsuleController.statusTitle(v: CapsuleView.Shown): String? {
    val goal = statusRun(v)?.run?.goal ?: return null
    return CapsuleLauncher.oneLineTitle(goal)
}

/** The thing that the status entry says: the thing that the capsule says at the moment (press [CapsuleView.Shown.runKey] to match); if not, it is null. */
private fun CapsuleController.statusRun(v: CapsuleView.Shown): CardRun? {
    val key = v.runKey ?: return null
    return model.cardRuns().firstOrNull { it.run.key == key }
}

/**
 * Common tasks (same as the dialog page): read it once before reading it. If the file is not yet available, use the built-in example to initialize it like the dialog page. When the process has just been pulled up and ULTRON-PRO has not been opened,
 * You can also get the list of frequently used tasks by switching to the fixed four-slot bar. Return directly after reading.
 */
internal fun CapsuleController.savedTasks(): List<RecommendedTask> {
    val app = context.applicationContext as UltronProApp
    val store = app.recommendedTasks
    store.ensureLoaded(seed = { ChatCopy.recommendationSeeds() }, retired = { ChatCopy.retiredRecommendationSeeds(app) })
    return store.tasks.value
}

/**
 * Fixed four spaces to which dialogue to send ([CapsuleLauncher.target]): when there is a task in progress, it is a new dialogue, there is no need to wait for the disk to be read, it will start immediately after clicking;
 * Otherwise, first reread the idle card according to which conversation the user is in at the moment. When reading the disk, the capsule is gone and it becomes an emergency ([CapsuleLauncher.keepsLaunch]): This time it does not count and is null.
 */
internal suspend fun CapsuleController.launchTarget(): CardView.Chat? {
    CapsuleLauncher.busyTarget(model.cardRuns())?.let { return it }
    val chat = loadIdle()
    idle = chat
    if (!CapsuleLauncher.keepsLaunch(view?.kind)) return null
    return CapsuleLauncher.target(model.cardRuns(), chat)
}

/**
 * If you click on an entrance in the fan shape: first collapse the fan shape (the clicks will not count when the animation effect is closed), and then go to the place where the entrance should go. Fixed four spaces are sent to the dialogue selected by [launchTarget]:
 * Open a new conversation when there is a task in progress. Do not interrupt or interrupt the task. The task will only be entered through the status entrance.
 * For those who go to the card (status entry, question screen, typing, new conversation, frequently used tasks, the one that needs to be filled in first), directly close it without releasing the animation: close the 180ms fan-shaped window and still press it on the card.
 * will swallow the click on the overlap; the fan shape must be no longer on the screen before taking a screenshot. From the time the button is clicked until the card comes out, the capsule keeps getting out of the way ([launchCard]).
 * The animation effects that go elsewhere (talking, sending directly, voice calls, teaching ULTRON-PRO, opening ULTRON-PRO, hiding) will be activated as usual.
 */
internal fun CapsuleController.onArcItem(item: ArcItem) {
    if (!arcOpen || arcClosing) return
    val slot = (item as? ArcItem.Slot)?.slot
    // The usual task of changing to a fixed four; the spell button was deleted, and the only thing that was ordered was to close it
    val saved = slot?.takeIf { it.entry == LaunchEntry.Saved }?.let { s -> savedTasks().firstOrNull { it.id == s.taskId } }
    val toCard = when (slot?.entry) {
        null -> item is ArcItem.Status || item is ArcItem.Result
        LaunchEntry.AskScreen, LaunchEntry.Type, LaunchEntry.NewChat, LaunchEntry.Favorites -> true
        LaunchEntry.Saved -> saved != null && CapsuleLauncher.savedAction(saved) == SavedAction.Fill
        LaunchEntry.Talk, LaunchEntry.VoiceCall, LaunchEntry.Teach, LaunchEntry.OpenUltronPro, LaunchEntry.MiniApp -> false
    }
    // The launching: fan will be back as soon as it's closed
    if (toCard) launching = true
    closeArc(instant = toCard)
    when (item) {
        // Status: The card (progress, results, back-office pages, alerts) that is now going to be launched by the microscope is on the label that says it's about:
        // When you sent another one in the fan, you still saw the one on the label
        is ArcItem.Status -> launchCard {
            view?.let(::statusRun)?.run?.conversationId?.let { follow = it }
            expand()?.join()
        }
        // The result is not yet seen: the capsule is no longer talking about it, it's a card that's talking about it
        is ArcItem.Result -> launchCard { showResult(item.conversationId) }
        ArcItem.Hide -> actions.hideCapsule()
        is ArcItem.Slot -> when (item.slot.entry) {
            // Put the screen in the card preview, and wait for what you want to ask
            LaunchEntry.AskScreen -> launchCard { launchTarget()?.let { previewScreen(into = it) } }
            // Start listening at the click
            LaunchEntry.Talk -> scope.launch { launchTarget()?.let { beginTalk(byTouch = false, into = it) } }
            LaunchEntry.Type -> launchCard { launchTarget()?.let(::typeInto) }
            LaunchEntry.NewChat -> launchCard { typeInto(CardView.Chat(null, fresh = true)) }
            LaunchEntry.Favorites -> launchCard { launchTarget()?.let(::showSaved) }
            LaunchEntry.Saved -> saved?.let { task ->
                if (toCard) launchCard { launchTarget()?.let { pickSaved(task, it) } }
                else scope.launch { launchTarget()?.let { pickSaved(task, it) } }
            }
            LaunchEntry.VoiceCall -> actions.voiceChat()
            LaunchEntry.Teach -> openTeach()
            LaunchEntry.OpenUltronPro -> open(null)
            LaunchEntry.MiniApp -> openMiniApp(item.slot.taskId)
        }
    }
}

/**
 * Long-tight "Question this Screen": First, close the fan and let the capsule move, then move and press the same box as the camera.
 * Only open the [launchTarget] card after completion and put it in the selection, and it will not be automatically issued; canceling will not open the card or reopen the fan.
 * Set up [capturing] first to avoid [launchCard] putting the capsule back before the frame selection starts.
 */
internal fun CapsuleController.onArcItemLong(item: ArcItem) {
    if (!item.isAskScreen()) return
    startAskScreenRegionCapture()
}

internal fun CapsuleController.startAskScreenRegionCapture() {
    if (!arcOpen || arcClosing || capturing) return
    // First let go and then close the fan shape: synchronizing the visibility of the window will not put the capsule back when it is closed; then capture, and the click of the capsule during frame selection does not count.
    launching = true
    closeArc(instant = true)
    capturing = true
    launchCard {
        try {
            val target = launchTarget() ?: return@launchCard
            runRegionCapture(inputUi, into = target)
        } finally {
            // When launchTarget fails or is canceled midway, do not leave capturing in true and the capsule cannot be clicked.
            if (capturing) {
                capturing = false
                syncWindowVisibility()
                syncPanelWindow()
            }
        }
    }
}

/**
 * Small application pinned in four grids: open its interface (start another task, separate from the ULTRON-PRO main interface).
 * The application is already deleted by the interface itself, which suggests that it is "none" and shut down.
 */
private fun CapsuleController.openMiniApp(id: String?) {
    if (id == null) return
    MiniAppActivity.open(context, id)
}

/**
 * The background re-reads the names of the mini-applications pinned to the four grids ([CapsuleController.miniAppNames]); the disk is not read when there are no mini-applications in the four grids.
 * When what you read is different from the original one and the fan shape is still open (not closed), press New to re-spell. If it cannot be read, keep the original one.
 */
internal fun CapsuleController.refreshMiniApps() {
    if (flags.capsuleSlots().none { it.entry == LaunchEntry.MiniApp }) return
    scope.launch {
        val names = withContext(Dispatchers.IO) {
            runCatching { MiniApps.get(context).store.list().associate { it.id to it.name } }.getOrNull()
        } ?: return@launch
        if (names == miniAppNames) return@launch
        miniAppNames = names
        if (arcOpen && !arcClosing) layoutArc()
    }
}

/**
 * Access to the card: From the moment you click to the card coming out (cardOut in [CardOverlay]), the capsule keeps getting out of the way ([launching], see [capsuleWindowVisibility]),
 * If you don’t come back and play it again first to show the animation effect, and then be pushed away by the card; clicking the capsule at this time does not count ([tapCapsule]). [block] is finished (wait for those who want to read the disk) and the card has not been expanded yet.
 * (This time it is thrown away and there is no place to open it) The capsule will come back immediately. When I ordered another entry, I didn’t want the previous one.
 */
private fun CapsuleController.launchCard(block: suspend () -> Unit) {
    launchJob?.cancel()
    launching = true
    syncWindowVisibility()
    val job = scope.launch(start = CoroutineStart.LAZY) {
        try {
            block()
        } finally {
            // launching, end of the latter
            if (launchJob === coroutineContext[Job]) {
                launchJob = null
                if (!expanded) endLaunch()
            }
        }
    }
    launchJob = job
    job.start()
}

/** The process of removing the card is over (the card comes out, is thrown away, and the card is put away): the capsule is displayed as usual. */
internal fun CapsuleController.endLaunch() {
    if (!launching) return
    launching = false
    syncWindowVisibility()
}

/** "Typ" "New Dialogue": The chat card (never the back page) was launched with the input box to get the focus. */
internal fun CapsuleController.typeInto(chat: CardView.Chat) {
    if (view == null) return
    pinned = chat
    open()
    refresh()
    // This is an emergency, the card is changed to that. (No input box): Do not rob the keyboard below App
    if (card?.let(CapsuleCards::input) != null) openInput()
}

/** Unseen results in the sector: Expand the [conversationId] card of the conversation to see if it has been completed; expand it to count as seen (see [render]). */
internal fun CapsuleController.showResult(conversationId: String) {
    if (view == null) return
    pinned = CardView.Chat(conversationId)
    open()
    refresh()
}

/** "A common task": Expand a card with a small list of commonly used tasks ([SavedCard]); click a line into [chat] or fill it in the [chat] card. */
internal fun CapsuleController.showSaved(chat: CardView.Chat) {
    if (view == null) return
    savedTasks()
    pinned = chat
    savedList = true
    open()
    refresh()
}

/**
 * A common task (a line in the list, or a fixed four-bar): direct dispatch of [chat] without waiting, flashing of capsules "sent:...", and closing of the list when it is open;
 * Cards to be filled in are replaced with [FillCard]: each item to be filled in has an input box, the first one gets the focus and the keyboard pops up. Only when each item is filled can it be sent ([sendFill]).
 * ULTRON-PRO is paused and does not send when teaching ULTRON-PRO. Please give a reminder.
 */
internal fun CapsuleController.pickSaved(task: RecommendedTask, chat: CardView.Chat) {
    if (view == null) return
    when (CapsuleLauncher.savedAction(task)) {
        SavedAction.Send -> sendSaved(chat, task.prompt, task.title)
        SavedAction.Fill -> {
            savedList = false
            pinned = chat
            savedFill = SavedFill(task)
            open()
            refresh()
            // The card window can focus and enter a box to type a word (as when the card input box is open); this is an emergency, and the filling box is opened without stealing the keyboard of App
            if (expanded && savedFill != null) openInput()
        }
    }
}

/** The send key of [FillCard]: it will be sent after each item is filled in ([SavedFill.text] is not null), and the filled-in prompt word will be sent. */
internal fun CapsuleController.sendFill() {
    val fill = savedFill ?: return
    val chat = pinned ?: return
    val text = fill.text ?: return
    sendSaved(chat, text, fill.task.title)
}

/** Send a common task ([text] is the prompt word to be sent) into [chat] as a new one; close the card when it is open. When it is closed, it will still be a list or fill-in box, and will not be replaced by the one just sent. */
private fun CapsuleController.sendSaved(chat: CardView.Chat, text: String, title: String) {
    if (sendBlocked()) return
    collapse()
    submit(chat, CardInputKind.Start, text, chat.target)
    showNote(CapsuleVoice.sent(CardInputKind.Start, title), CapsuleKind.Done, opensUltronPro = false, NOTE_SENT_MS)
    refresh()
}
