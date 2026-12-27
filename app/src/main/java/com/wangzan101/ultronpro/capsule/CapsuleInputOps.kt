package com.wangzan101.ultronpro.capsule

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import com.wangzan101.ultronpro.R
import com.wangzan101.ultronpro.i18n.tr
import com.wangzan101.ultronpro.chat.ConversationStore
import com.wangzan101.ultronpro.chat.UserScreenSend
import java.util.UUID
import kotlinx.coroutines.withContext
import com.wangzan101.ultronpro.UltronProApp
import com.wangzan101.ultronpro.cap.phone.a11y.MainScreenCapture
import com.wangzan101.ultronpro.cap.phone.a11y.awaitOverlaysGone
import com.wangzan101.ultronpro.cap.phone.a11y.ScreenAccessibility
import com.wangzan101.ultronpro.task.ConfirmationNotifier
import com.wangzan101.ultronpro.core.screen.user.CapturedScreen
import com.wangzan101.ultronpro.core.screen.user.UserScreenMessage
import com.wangzan101.ultronpro.task.TaskService
import com.wangzan101.ultronpro.chat.ui.FollowUpMode
import com.wangzan101.ultronpro.chat.ui.ScreenCopy
import com.wangzan101.ultronpro.chat.ui.screenThumbnail
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import com.wangzan101.ultronpro.capsule.CapsuleController.Companion.IME_GONE_MS
import com.wangzan101.ultronpro.capsule.CapsuleController.Companion.IME_POLL_MS

// Capsule: input box, sending and screenshot attachment
/** Click on the input box: Only then can the floating layer receive the keyboard, and the input method pops up against it. */
internal fun CapsuleController.openInput() {
    if (inputUi.open) return
    cardWindow?.setFocusable(true)
    inputUi = inputUi.copy(open = true)
}

/** Close the input box and immediately return the focus to the app below. */
internal fun CapsuleController.closeInput() {
    if (!inputUi.open) return
    inputUi = inputUi.copy(open = false)
    cardWindow?.setFocusable(false)
}

/** Return key: first close the input box, then close the enlarged screen, and finally close the card. When filling in the space for frequently used tasks ([FillCard]), put the card away directly, just like clicking outside. */
internal fun CapsuleController.back() {
    when {
        savedFill != null && expanded -> collapse()
        inputUi.open -> closeInput()
        zoomed -> zoom(false)
        expanded -> collapse()
    }
}

/** Enlarge or close the screen; cards cannot be dragged when zoomed in (there is no title bar). */
internal fun CapsuleController.zoom(on: Boolean) {
    zoomed = on
    applyDrag()
}

/**
 * The words sent in the input box follow the same path as those sent in the dialogue page (both are recorded in that dialogue): insert words into it when running or waiting for conditions,
 * When ULTRON-PRO asks you, it will be used as an answer. After completing the task, it will be continued in the same conversation. When free, it will be continued with the most recent conversation or a new conversation. After the latter two, the card will follow the task of that conversation to see the answer.
 */
internal fun CapsuleController.send() {
    // Teaching ULTRON-PRO: Leave the words in the input box as they are without erasing them or sending them.
    if (sendBlocked()) return
    val text = inputUi.draft.trim()
    val shot = inputUi.screen?.shot
    val c = card ?: return
    val kind = CapsuleCards.input(c)?.kind ?: return
    if (text.isEmpty() && shot == null) return
    val mode = inputUi.followUpMode
    inputUi = CardInputUi()
    cardWindow?.setFocusable(false)
    if (shot != null) deliver(c, kind, shot, text, mode) else submit(c, kind, text, CapsuleCards.conversationOf(c), mode)
    refresh()
}

/** When teaching ULTRON-PRO, do not send: prompt and return true. */
internal fun CapsuleController.sendBlocked(): Boolean {
    val app = context.applicationContext as? com.wangzan101.ultronpro.UltronProApp
    if (app != null && app.teachReady && app.teach.blocksTasks()) {
        android.widget.Toast.makeText(context, com.wangzan101.ultronpro.i18n.tr(com.wangzan101.ultronpro.R.string.teach_blocked_task), android.widget.Toast.LENGTH_LONG).show()
        return true
    }
    return false
}

/** Press the input box to whomever you want to give it to at the moment ([kind]) to issue [text]; start to say [conversationId] (open a new one when it is null). */
internal fun CapsuleController.submit(c: CardView, kind: CardInputKind, text: String, conversationId: String?, mode: FollowUpMode = FollowUpMode.Steer) {
    val run = when (c) {
        is CardView.Detail -> c.run.run
        is CardView.Chat -> c.run?.run
        is CardView.Kept -> null
    }
    when (kind) {
        CardInputKind.Steer -> run?.let {
            if (mode == FollowUpMode.Queue) {
                TaskService.enqueueFollowUp(context, it.conversationId, UUID.randomUUID().toString(), text)
            } else {
                TaskService.start(context, text, it.conversationId, messageId = UUID.randomUUID().toString())
            }
        }
        CardInputKind.Answer -> run?.let { TaskService.answer(context, text, it.key) }
        CardInputKind.Continue -> run?.let { startIn(it.conversationId, text) }
        CardInputKind.Start -> {
            startIn(conversationId ?: ConversationStore.shared(context).newConversation(), text)
            // The designated card at the fan-shaped entrance has been used up: the card continues [follow] See answer
            pinned = null
        }
    }
}

/**
 * The screenshot is sent together with the postscript [words]: first save the conversation to which this sentence is going (the new conversation will be numbered at this time),
 * Then write it as a sentence with a screen ([UserScreenMessage]) and send it as usual; if it cannot be saved, it will not be sent.
 */
internal fun CapsuleController.deliver(c: CardView, kind: CardInputKind, shot: CapturedScreen, words: String, mode: FollowUpMode = FollowUpMode.Steer) =
    UserScreenSend.send(
        context, scope, shot, words,
        conversationId = { CapsuleCards.conversationOf(c) ?: ConversationStore.shared(context).newConversation() },
        onExpired = { inputUi = inputUi.copy(screen = null) },
    ) { text, conversationId ->
        submit(c, kind, text, conversationId, mode)
        refresh()
    }

/**
 * The "Send Screen" operation of screen reading: Expand the card that will be opened by [expand], and attach the current screen to the preview of the existing input box.
 * Here we only take a screenshot and fill in [PendingScreen], but do not save it into the conversation or submit it. After the user checks the preview and presses the existing send key, [send] calls [deliver].
 * When the card does not have an input box (requiring you to take over and agree), there is no place to preview it. It is just expanded like [expand].
 * The fan-shaped "Ask this screen" is given to [into]: it is the chat card (it is a new conversation when there is a task in progress, see [launchTarget]), no longer press [CapsuleCards.of] to select.
 */
internal fun CapsuleController.previewScreen(into: CardView.Chat? = null) {
    val v = view ?: return
    if (capturing) return
    scope.launch {
        if (into == null && (v.kind == CapsuleKind.Idle || v.kind == CapsuleKind.Notice)) idle = loadIdle()
        val target = into ?: CapsuleCards.of(model.cardRuns(), follow, idle)
        val kind = target?.let(CapsuleCards::input)?.kind
        if (target == null || kind == null) {
            expand()
            return@launch
        }
        if (into != null) pinned = into else CapsuleCards.conversationOf(target)?.let { follow = it }
        open()
        refresh()
        val shot = captureScreen() ?: return@launch
        val thumb = withContext(Dispatchers.Default) { shot.jpeg?.let(::screenThumbnail) }
        if (expanded) inputUi = inputUi.copy(screen = PendingScreen(shot, thumb))
    }
}

/** Screenshot button in the card: take a screenshot and hang it on the input box, and you can add or not a sentence. */
internal fun CapsuleController.captureForCard() {
    if (capturing) return
    scope.launch {
        val shot = captureScreen() ?: return@launch
        val thumb = withContext(Dispatchers.Default) { shot.jpeg?.let(::screenThumbnail) }
        if (expanded) inputUi = inputUi.copy(screen = PendingScreen(shot, thumb))
    }
}

/**
 * Hide all the overlays of ULTRON-PRO and take a screenshot of the home screen. After taking a normal screenshot, put the floating layer back;
 * The area screenshot needs to be framed using this frame, and the returned [FreshShot.conceal] is responsible for recovery when [keepHidden].
 * The front desk is ULTRON-PRO itself, there is no authorization, it is null when the deadline is not reached, and the floating layer has been restored.
 */
internal suspend fun CapsuleController.takeFreshShot(keepHidden: Boolean): FreshShot? {
    val service = windowOn ?: return null
    if (window == null || cardWindow == null) return null
    if (inputUi.open) {
        closeInput()
        withTimeoutOrNull(IME_GONE_MS) { while (imeTop != null) delay(IME_POLL_MS) }
    }
    val store = (context.applicationContext as UltronProApp).appAccess
    val strict = store.current().blocked.isNotEmpty()
    val sources = MainScreenCapture.sourcePackages(service, strict) ?: return null
    if (context.packageName in sources) return null
    for (pkg in sources) {
        if (!store.current().canShare(pkg) && !com.wangzan101.ultronpro.cap.phone.a11y.requestScreenShare(service, store, pkg, appLabel(pkg))) return null
    }
    val conceal = service.overlays().conceal()
    var keep = false
    try {
        // The fan shape may still be on the screen when it is first closed; concceal hides the windows that are still displayed and waits for them to go down before taking screenshots.
        awaitOverlaysGone(listOf(arcWindow, window, cardWindow, panelWindow))
        service.overlays().awaitFrames()
        // When the app is disabled, check once before and after cutting to see that the window has not changed and you can still share it; if it is not disabled, there is no need to check.
        fun changed() = strict && (MainScreenCapture.sourcePackages(service, true) != sources || sources.any { !store.current().canShare(it) })
        if (changed()) return null
        val (shot, read) = MainScreenCapture.shoot(service)
        if (changed()) {
            (shot as? ScreenAccessibility.MainShot.Ok)?.bitmap?.recycle()
            return null
        }
        val result = FreshShot(sources, service.overlays().area(), shot, read, if (keepHidden) conceal else null)
        keep = keepHidden
        return result
    } finally {
        if (!keep) conceal.restore()
    }
}

/**
 * Take a screenshot of the user's current screen: the input box is open and closed first (waiting for the input method to be removed), the floating layer is hidden, and it is really removed from the screen before taking a screenshot. It will come out immediately after the cut-off, and the icon will flash upward;
 * Then organize the words on the screen in the background. The front end is ULTRON-PRO itself, null if not available.
 */
internal suspend fun CapsuleController.captureScreen(): CapturedScreen? {
    val service = windowOn ?: return null
    capturing = true
    try {
        val fresh = takeFreshShot(keepHidden = false) ?: return null
        flash++
        wake()
        val area = fresh.area
        val r = MainScreenCapture.build(service, fresh.shot, fresh.read, area.insetTop, area.insetBottom) { ConfirmationNotifier.appLabel(context, it) }
        val store = (context.applicationContext as UltronProApp).appAccess
        if (store.current().blocked.isNotEmpty() &&
            (fresh.sources.any { !store.current().canShare(it) } || MainScreenCapture.sourcePackages(service, true) != fresh.sources)) return null
        val captured = (r as? MainScreenCapture.Result.Captured)?.shot ?: return null
        return CapturedScreen(captured.jpeg, captured.screen, fresh.sources)
    } finally {
        capturing = false
        syncWindowVisibility()
        syncPanelWindow()
    }
}

/** A silent screenshot. [conceal] The floating layer is still hidden when it is not empty, and must be restored after use. */
internal class FreshShot(
    val sources: Set<String>,
    val area: com.wangzan101.ultronpro.cap.phone.a11y.OverlayArea,
    val shot: ScreenAccessibility.MainShot,
    val read: com.wangzan101.ultronpro.cap.phone.a11y.ScreenRead?,
    val conceal: com.wangzan101.ultronpro.cap.phone.a11y.OverlayConceal?,
)

/**
 * Start saying [text] in the dialogue [conversationId]; other tasks will be queued up while running and will not be lost. The card then talks to this;
 * The idle card is also changed to continue this conversation (the title of the newly opened conversation is this sentence), and it is recorded as the current conversation, and it will still be the next time you expand and reread the idle card.
 */
internal fun CapsuleController.startIn(conversationId: String, text: String) {
    TaskService.start(context, text, conversationId)
    follow = conversationId
    CapsuleIdle.started(ConversationStore.shared(context), conversationId)
    idle = idle?.let { CardView.Chat(conversationId, title = if (it.target == conversationId) it.title else ScreenCopy.plain(text)) }
}
