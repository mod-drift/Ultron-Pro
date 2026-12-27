package com.wangzan101.ultronpro.browser.ui

import com.wangzan101.ultronpro.diag.UltronProLog
import com.wangzan101.ultronpro.R
import com.wangzan101.ultronpro.i18n.tr
import android.content.Context
import android.graphics.Rect
import android.view.ActionMode
import android.view.Menu
import android.view.MenuItem
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.wangzan101.ultronpro.UltronProApp
import com.wangzan101.ultronpro.browser.PageAskMode
import com.wangzan101.ultronpro.browser.PageAskModel
import com.wangzan101.ultronpro.browser.PageConversations
import com.wangzan101.ultronpro.browser.UserBrowser
import com.wangzan101.ultronpro.capsule.CapsuleModel
import com.wangzan101.ultronpro.capsule.CapsuleRun
import com.wangzan101.ultronpro.capsule.CapsuleThreads
import com.wangzan101.ultronpro.capsule.CardActions
import com.wangzan101.ultronpro.capsule.CardContent
import com.wangzan101.ultronpro.capsule.CardRun
import com.wangzan101.ultronpro.capsule.CapsuleCards
import com.wangzan101.ultronpro.capsule.ChatThread
import com.wangzan101.ultronpro.capsule.PastTurn
import com.wangzan101.ultronpro.capsule.Pinned
import com.wangzan101.ultronpro.capsule.Steps
import com.wangzan101.ultronpro.capsule.StopKey
import com.wangzan101.ultronpro.capsule.ThreadList
import com.wangzan101.ultronpro.chat.ConversationStore
import com.wangzan101.ultronpro.task.ConfirmationNotifier
import com.wangzan101.ultronpro.core.agent.TaskState
import com.wangzan101.ultronpro.core.agent.AttachedPage
import com.wangzan101.ultronpro.core.model.takeWhole
import com.wangzan101.ultronpro.core.run.record.RunEvent
import com.wangzan101.ultronpro.core.tool.PACKAGE_NAME_RE
import com.wangzan101.ultronpro.takeover.Takeover
import com.wangzan101.ultronpro.task.TaskRun
import com.wangzan101.ultronpro.task.TaskService
import com.wangzan101.ultronpro.task.TaskService.Companion.isActive
import com.wangzan101.ultronpro.ui.components.ButtonKind
import com.wangzan101.ultronpro.ui.components.ButtonSize
import com.wangzan101.ultronpro.ui.components.UltronProButton
import com.wangzan101.ultronpro.ui.components.floatShadow
import com.wangzan101.ultronpro.ui.theme.UltronProIcons
import com.wangzan101.ultronpro.ui.theme.UltronProShapes
import com.wangzan101.ultronpro.ui.theme.UltronProTheme
import com.wangzan101.ultronpro.ui.theme.UltronProType
import com.wangzan101.ultronpro.ui.theme.UltronProRadius
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID
import com.wangzan101.ultronpro.chat.ui.ChatCopy
import com.wangzan101.ultronpro.chat.ui.ChatViewModel
import com.wangzan101.ultronpro.chat.ui.Exchange
import com.wangzan101.ultronpro.chat.ui.ExchangeStatus
import com.wangzan101.ultronpro.chat.ui.SITE_PREFIX
import com.wangzan101.ultronpro.chat.ui.draft
import com.wangzan101.ultronpro.chat.ui.exchange
import com.wangzan101.ultronpro.settings.ui.models.Page
import com.wangzan101.ultronpro.settings.ui.models.pick
import com.wangzan101.ultronpro.ui.ToolLabels

/** The usual phrase on the browser page under "Ask ULTRON-PRO." */
object PageAskCopy {
    val HINT: String get() = tr(R.string.browser_ask_hint)
    val FROM_PAGE: String get() = tr(R.string.browser_ask_from_page)
    val OPEN_CHAT: String get() = tr(R.string.browser_ask_open_chat)
    val MENU: String get() = tr(R.string.browser_ask_menu)
    val SELECTION: String get() = tr(R.string.browser_ask_selection)
    val DROP_SELECTION: String get() = tr(R.string.browser_ask_drop_selection)
    val PAUSED: String get() = tr(R.string.browser_ask_paused)
    val PAUSED_CARD: String get() = tr(R.string.browser_ask_paused_card)
    val PAUSED_HINT: String get() = tr(R.string.browser_ask_paused_hint)
    val EXPAND: String get() = tr(R.string.browser_ask_expand)
    val WEB: String get() = tr(R.string.browser_ask_web)
    val APP: String get() = tr(R.string.browser_ask_app)
    val HANDLING: String get() = tr(R.string.browser_ask_handling)
    fun continuing(title: String): String = tr(R.string.browser_ask_continuing, title)
}

/** When continuing to chat, the dialogue name at the top of the sentence says: remove webpage descriptions and references, only take the first line, and if it becomes too long, truncate to [TITLE_MAX] units, without cutting a character in half. */
internal fun pageAskTitle(raw: String?): String = ChatCopy.plainTitle(AttachedPage.words(raw.orEmpty())).takeWhole(TITLE_MAX)

/**
 * On the browser page, ask about ULTRON-PRO's status on this page: which conversation is followed on this page ([conversationId], or recent questions on the same page or website, see [PageConversations];
 * When "New Dialogue" is selected, [fresh]), the bottom section is open or not ([open]), the text in the input box and the selected text on the label; The task in that dialogue at this moment ([[run], [[card])
 * Back-and-forth dialogue ([thread], same arrangement as the dialogue cards for the Floating Capsule).
 * The first sentence sent includes the description of this page ([AttachedPage]), and the page is lent to that task ([UserBrowser.lend]); When running a task, what is said is a interruption (when answering a question, it is an answer).
 * All use the existing entry points for task services. Only used on the main thread.
 */
@Stable
class PageChat(private val context: Context, private val browser: UserBrowser, private val scope: CoroutineScope) {
    private val app = context.applicationContext as UltronProApp
    private val store = ConversationStore.shared(context)
    private val model = CapsuleModel()
    private val toolLabels by lazy { ToolLabels() }
    private val appLabels = HashMap<String, String>()

    var conversationId by mutableStateOf<String?>(null)
        private set
    /** The title of the next conversation (for the line "Followed by ..."). */
    var title by mutableStateOf<String?>(null)
        private set
    /** This page has already asked (this conversation started or continues on this page), and the phrase "Continue · New Dialogue." */
    var started by mutableStateOf(false)
        private set
    var fresh by mutableStateOf(false)
    var open by mutableStateOf(false)
    var draft by mutableStateOf("")
    var selection by mutableStateOf<String?>(null)
    /** Click "Ask ULTRON-PRO" in the text selection menu: the input box should focus (increment one each time). */
    var focusAsk by mutableIntStateOf(0)
        private set

    var card by mutableStateOf<CardRun?>(null)
        private set
    var thread by mutableStateOf<ChatThread?>(null)
        private set
    /** Where is the step for that event at this moment ("webpage", "app"), corresponding one-to-one to the step in [CardContent.Working]. */
    var stepTags by mutableStateOf<List<String?>>(emptyList())
        private set
    private var run: TaskRun? = null
    private var past: List<PastTurn>? = null
    private var shown = CapsuleThreads.PAGE
    private var watching: Job? = null
    private var loading: Job? = null
    private var lastState: TaskState? = null
    private var exchange: Exchange? = null

    val state: TaskState? get() = card?.run?.state
    val mode: PageAskMode get() = PageAskModel.mode(state?.takeIf { it.isActive() }, open)
    val target: String? get() = if (fresh) null else conversationId

    /** Open a page (or switch to a new page): If you haven't asked on this page yet, click this page to find the next conversation. */
    fun onPage(url: String?) {
        if (url == null) {
            reset()
            return
        }
        if (started) return
        scope.launch {
            val pick = withContext(Dispatchers.IO) { runCatching { PageConversations.pick(store.list(), url, System.currentTimeMillis()) }.getOrNull() }
            if (started) return@launch
            follow(pick?.id, pick?.title)
        }
    }

    /** Page closed: Back to nothing. */
    private fun reset() {
        started = false
        fresh = false
        open = false
        selection = null
        follow(null, null)
    }

    /** For the selected text, ask ULTRON-PRO: Bring it on, input box to focus. */
    fun askAbout(text: String) {
        selection = AttachedPage.clip(text)
        focusAsk++
    }

    /** Send the message in the input box: 'That matter is interrupted when running (answered when asked), otherwise starts on this page (with page description, borrow page). */
    fun send() {
        val words = draft.trim()
        val sel = selection
        val live = run?.takeIf { it.state.value.isActive() && it.conversationId == target }
        if (live != null) {
            if (words.isEmpty() && sel == null) return
            if (live.state.value is TaskState.WaitingInput) TaskService.answer(context, words.ifEmpty { sel.orEmpty() }, live.key)
            else {
                // Insert the newly selected words: write the page description as at the beginning (this page looks like it at this moment)
                val text = sel?.let { browser.pageInfo()?.let { p -> AttachedPage.compose(p.copy(selection = it), words) } } ?: words
                TaskService.start(context, text, live.conversationId, messageId = UUID.randomUUID().toString())
            }
            draft = ""
            selection = null
            return
        }
        if (words.isEmpty() && sel == null) return
        val page = browser.pageInfo() ?: return
        val id = target ?: store.newConversation()
        val origin = PageConversations.origin(page.url, page.title)
        browser.lend(id)
        TaskService.start(context, AttachedPage.compose(page.copy(selection = sel), words), id)
        if (origin != null) scope.launch(Dispatchers.IO) { runCatching { store.setPageOrigin(id, origin) } }
        draft = ""
        selection = null
        fresh = false
        started = true
        open = true
        follow(id, title.takeIf { id == conversationId })
    }

    /** Switch to following the dialogue [id]]: Read the turn it recorded and focus on its current task. */
    private fun follow(id: String?, title: String?) {
        this.title = title
        if (id == conversationId && watching != null) return
        conversationId = id
        past = null
        shown = CapsuleThreads.PAGE
        card = null
        thread = null
        run = null
        exchange = null
        lastState = null
        watching?.cancel()
        if (id == null) {
            watching = null
            return
        }
        loadPast(id)
        watching = scope.launch {
            launch { store.changes.collect { if (it == id) loadPast(id) } }
            watch(id)
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    private suspend fun watch(id: String) {
        app.taskState.runs.map { runs -> runs.firstOrNull { it.conversationId == id } }.flatMapLatest { r ->
            if (r == null) flowOf(null)
            else combine(r.state, r.takeoverStage, r.activities, r.steers) { s, st, acts, steers ->
                r to CapsuleRun(r.key, r.conversationId, s, st, r.shownGoal, exchangeOf(r, s, acts), runId = r.runId.value, onScreen = true, steers = steers)
            }
        }.collect { pair ->
            val r = pair?.first
            if (r != null) run = r
            val c = pair?.second ?: card?.run?.takeIf { !it.state.isActive() } ?: run?.let { gone ->
                // The task has been removed from the list: keep it in its final state, and record it in the dialogue this round
                CapsuleRun(gone.key, gone.conversationId, gone.state.value, Takeover.Stage.None, gone.shownGoal, exchange, runId = gone.runId.value)
            }
            val next = c?.let(model::cardRunOf)
            val before = lastState
            lastState = next?.run?.state
            card = next
            stepTags = tagsOf(next)
            PageAskModel.follow(before, lastState)?.let { open = it }
            if (before?.isActive() == true && lastState?.isActive() != true) loadPast(id)
            rebuild()
        }
    }

    private fun exchangeOf(r: TaskRun, s: TaskState, acts: List<RunEvent.Activity>): Exchange {
        val before = exchange?.takeIf { it.goal == r.shownGoal } ?: Exchange(r.shownGoal, emptyList(), ExchangeStatus.Working, live = true)
        return ChatViewModel.reduce(before.copy(activities = acts), s, ::appLabel, toolLabels::label).also { exchange = it }
    }

    // Where is each step: The activity target at that step is "website..." means webpage, and if it's the package name, it means app
    private fun tagsOf(c: CardRun?): List<String?> {
        val ex = c?.run?.exchange ?: return emptyList()
        val content = CapsuleCards.content(c) as? CardContent.Working ?: return emptyList()
        val rows = ex.steps
        return content.steps.mapIndexed { i, _ ->
            val row = rows.getOrNull(i) ?: return@mapIndexed null
            val target = ex.activities.lastOrNull { it.step == row.step }?.target?.trim().orEmpty()
            when {
                target.startsWith(SITE_PREFIX) -> PageAskCopy.WEB
                PACKAGE_NAME_RE.matches(target) -> PageAskCopy.APP
                else -> null
            }
        }
    }

    private fun loadPast(id: String) {
        loading?.cancel()
        val n = shown
        loading = scope.launch {
            val (turns, name) = withContext(Dispatchers.IO) {
                runCatching { store.turns(id) to store.title(id) }.getOrDefault(emptyList<com.wangzan101.ultronpro.core.agent.Turn>() to null)
            }
            if (conversationId != id) return@launch
            if (name != null && title == null) title = name
            past = turns.takeLast(n.coerceAtLeast(turns.size)).map { PastTurn(it) }
            rebuild()
        }
    }

    private fun rebuild() {
        val id = conversationId ?: return
        val p = past ?: return
        val live = listOfNotNull(card).let { CapsuleThreads.liveTail(it, id, p.mapNotNull { t -> t.turn.runId }.toSet()) }
        thread = CapsuleThreads.build(p, shown, live, app.taskState.summarizing.value) { r ->
            CapsuleThreads.places(r.run.exchange?.activities.orEmpty(), ::appLabel)
        }
    }

    private fun appLabel(pkg: String): String = appLabels.getOrPut(pkg) { ConfirmationNotifier.appLabel(context, pkg) }

    /** Panels and buttons on small cards: all perform the task service action, with the item number. */
    val actions = object : CardActions {
        override fun collapse() { open = false }
        override fun stop(runKey: String) = TaskService.cancel(context, runKey)
        override fun takeOver(runKey: String) = TaskService.takeOver(context, waitKey = run?.takeover?.waitKey, runKey = runKey)
        override fun resume(runKey: String) = TaskService.resume(context, runKey)
        override fun answer(runKey: String, text: String) = TaskService.answer(context, text, runKey)
        override fun approve(runKey: String, requestKey: Int) = TaskService.approve(context, requestKey, runKey)
        override fun approveForTask(runKey: String, requestKey: Int) = TaskService.approveForTask(context, requestKey, runKey)
        override fun decline(runKey: String, requestKey: Int) = TaskService.decline(context, requestKey, runKey)
        override fun openUltronPro(conversationId: String) {
            runCatching { context.startActivity(TaskService.openAppIntent(context, conversationId)) }
                .onFailure { UltronProLog.w(TAG, "could not open the conversation", it) }
        }
        override fun zoom(on: Boolean) = Unit
        override fun openInput() = Unit
        override fun draft(text: String) { draft = text }
        override fun send() = this@PageChat.send()
        override fun freshChat(fresh: Boolean) { this@PageChat.fresh = fresh }
        override fun loadEarlier() {
            val id = conversationId ?: return
            if ((past?.size ?: 0) < shown) return
            shown += CapsuleThreads.PAGE
            loadPast(id)
        }
        override fun captureScreen() = Unit
        override fun dropScreen() = Unit
    }

    /** For interface testing: without following any tasks, directly display [[card] and [[thread] (dialogue [[id]). */
    @androidx.annotation.VisibleForTesting
    internal fun show(id: String?, card: CardRun?, thread: ChatThread?) {
        watching?.cancel()
        watching = null
        conversationId = id
        this.card = card
        this.thread = thread
        PageAskModel.follow(lastState, card?.run?.state)?.let { open = it }
        lastState = card?.run?.state
    }

    /** Return the handover page ("Handled"). */
    fun handBack() {
        val r = run ?: return
        TaskService.handBack(context, waitKey = r.takeover?.waitKey, runKey = r.key)
    }

    /** Users touch the page with their own hands. */
    fun touched() = browser.userTouched()

    private companion object {
        const val TAG = "UltronProPageChat"
        /** The object on the web page in the running record is written as "website <domain name>". */
        const val SITE_PREFIX = "website "
    }
}

/**
 * Web view container: Taps the finger to tell [onTouch]. Only real touches sent through the window will pass through here; ULTRON-PRO's own input (DevTools' mouse and keyboard directly enter the page,
 * native touch sends directly to the web view) without passing through it, so it does not treat your actions as if you were the user.
 * In the webpage's text selection menu, add an option to "Ask ULTRON-PRO" ([[onAsk]), click to read the selected words first, then switch to the done option after reading to close the menu.
 */
class PageFrame(context: Context, private val onTouch: () -> Unit, private val onAsk: (done: () -> Unit) -> Unit) : FrameLayout(context) {
    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (ev.actionMasked == MotionEvent.ACTION_DOWN) onTouch()
        return super.dispatchTouchEvent(ev)
    }

    override fun startActionModeForChild(originalView: View, callback: ActionMode.Callback, type: Int): ActionMode? =
        super.startActionModeForChild(originalView, AskCallback(callback), type)

    private inner class AskCallback(private val inner: ActionMode.Callback) : ActionMode.Callback2() {
        override fun onCreateActionMode(mode: ActionMode, menu: Menu): Boolean = inner.onCreateActionMode(mode, menu).also { if (it) addAsk(menu) }

        // When the web kernel prepares menus, they will be cleared and rearranged: add more after they are done
        override fun onPrepareActionMode(mode: ActionMode, menu: Menu): Boolean = inner.onPrepareActionMode(mode, menu).also { addAsk(menu) }

        override fun onActionItemClicked(mode: ActionMode, item: MenuItem): Boolean {
            if (item.itemId != ASK_ID) return inner.onActionItemClicked(mode, item)
            // Load the selected words before closing the menu (the selected words may be canceled when folded)
            onAsk { mode.finish() }
            return true
        }

        override fun onDestroyActionMode(mode: ActionMode) = inner.onDestroyActionMode(mode)

        override fun onGetContentRect(mode: ActionMode, view: View, outRect: Rect) {
            (inner as? ActionMode.Callback2)?.onGetContentRect(mode, view, outRect) ?: super.onGetContentRect(mode, view, outRect)
        }

        private fun addAsk(menu: Menu) {
            if (menu.findItem(ASK_ID) == null) menu.add(Menu.NONE, ASK_ID, 0, PageAskCopy.MENU).setShowAsAction(MenuItem.SHOW_AS_ACTION_IF_ROOM)
        }
    }

    private companion object {
        val ASK_ID = View.generateViewId()
    }
}

/**
 * The items placed on the webpage (placed in the box in the webpage area): the polished edges around the work while working; When you do something on the page, when ULTRON-PRO pauses, you click "Continue";
 * When the panel is open, the lower half of the dialogue panel ([[PagePanel]) is collected, and when the matter is not yet over, the bottom card is held ([[PageCard]). The usual input bar is not here (at the bottom of the webpage).
 */
@Composable
fun BoxScope.PageAskOverlay(chat: PageChat, site: String, pageTitle: String) {
    val state = chat.state
    if (PageAskModel.glow(state)) PageGlow()
    if (PageAskModel.pausedForUser(state)) {
        PausedBanner({ chat.card?.run?.key?.let(chat.actions::resume) }, Modifier.align(Alignment.TopCenter).padding(10.dp))
    }
    when (chat.mode) {
        PageAskMode.Panel -> PagePanel(chat, site, pageTitle, Modifier.align(Alignment.BottomCenter).fillMaxHeight(PANEL_SHARE).imePadding())
        PageAskMode.Card -> PageCard(chat, Modifier.align(Alignment.BottomCenter).padding(10.dp))
        PageAskMode.Bar -> Unit
    }
}

/** The height ratio of the dialog panel to the web page area: the webpage shown above is the page where ULTRON-PRO operates. */
private const val PANEL_SHARE = 0.58f

/** A pale purple edge around the pages: ULTRON-PRO is working on this page. Do not block touch. */
@Composable
fun PageGlow(modifier: Modifier = Modifier) {
    Box(
        modifier.fillMaxSize().testTag("page-glow").drawBehind {
            val w = 2.dp.toPx()
            for (i in 0 until GLOW_LAYERS) {
                val inset = w / 2 + i * w * 2
                drawRoundRect(
                    GlowColor.copy(alpha = 0.7f / (i + 1)), topLeft = androidx.compose.ui.geometry.Offset(inset, inset),
                    size = androidx.compose.ui.geometry.Size(size.width - inset * 2, size.height - inset * 2),
                    cornerRadius = CornerRadius(6.dp.toPx()), style = Stroke(w),
                )
            }
        },
    )
}

private const val GLOW_LAYERS = 4
/** The color of the ULTRON-PRO edges when working on the page (light purple, which is separate from the page's own color). */
private val GlowColor = Color(0xFF7B5CFF)

/**
 * The bar at the bottom of the browser page: "✦ Ask ULTRON-PRO..." input box; On this page, when continuing the conversation, the line above says, "Then "..." · "New Dialogue";
 * When selecting text, the above "Selected text" and ×.
 */
@Composable
fun PageAskBar(chat: PageChat, modifier: Modifier = Modifier) {
    val c = UltronProTheme.colors
    Column(modifier.fillMaxWidth().background(c.bg).padding(start = 12.dp, end = 12.dp, top = 8.dp, bottom = 6.dp).testTag("page-ask-bar")) {
        val continuing = chat.conversationId
        if (continuing != null && !chat.started) {
            Row(Modifier.fillMaxWidth().padding(bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    if (chat.fresh) CardCopyText.NEW_CHAT else PageAskCopy.continuing(pageAskTitle(chat.title)),
                    Modifier.weight(1f, fill = false), style = UltronProType.Hint, color = c.ink3, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                Text(" · ", style = UltronProType.Hint, color = c.ink3)
                Text(
                    if (chat.fresh) CardCopyText.CONTINUE_LAST else CardCopyText.NEW_CHAT,
                    Modifier.clip(UltronProShapes.Pill).clickable(role = Role.Button) { chat.fresh = !chat.fresh }.padding(horizontal = 4.dp, vertical = 2.dp)
                        .testTag("page-ask-fresh"),
                    style = UltronProType.Hint, color = c.accent,
                )
            }
        }
        chat.selection?.let { SelectionChip(it) { chat.selection = null } }
        AskField(chat, PageAskCopy.HINT, stop = null)
    }
}

private const val TITLE_MAX = 16

/** The phrases "new dialogue" and "continuing from last chat" on the card (same wording as the floating capsule). */
private object CardCopyText {
    val NEW_CHAT: String get() = tr(R.string.chat_new)
    val CONTINUE_LAST: String get() = tr(R.string.card_continue_last)
}

/** Selected text above the input box: a light strip, with the right × not included. */
@Composable
private fun SelectionChip(text: String, onRemove: () -> Unit) {
    val c = UltronProTheme.colors
    Row(
        Modifier.padding(bottom = 6.dp).fillMaxWidth().clip(UltronProShapes.Chip).background(c.ink.copy(alpha = 0.05f))
            .padding(start = 10.dp, top = 6.dp, bottom = 6.dp, end = 4.dp).testTag("page-ask-selection"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(PageAskCopy.SELECTION, style = UltronProType.Hint, color = c.ink3)
            Text(text, style = UltronProType.Caption, color = c.ink2, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        Box(
            Modifier.size(28.dp).clip(UltronProShapes.Pill).clickable(role = Role.Button, onClick = onRemove)
                .semantics { contentDescription = PageAskCopy.DROP_SELECTION },
            contentAlignment = Alignment.Center,
        ) { Icon(UltronProIcons.Close, null, Modifier.size(15.dp), tint = c.ink3) }
    }
}

/** Input box: Left ✦, written (or with a selected word), right side sends; When [stop] is present, there is always a stop button on the right. */
@Composable
private fun AskField(chat: PageChat, hint: String, stop: (() -> Unit)?) {
    val c = UltronProTheme.colors
    val shape = UltronProShapes.Card
    val focus = remember { FocusRequester() }
    LaunchedEffect(chat.focusAsk) { if (chat.focusAsk > 0) runCatching { focus.requestFocus() } }
    val canSend = chat.draft.isNotBlank() || chat.selection != null
    Row(
        Modifier.fillMaxWidth().heightIn(min = 44.dp).clip(shape).background(c.fill).padding(start = 12.dp, end = 5.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(UltronProIcons.Spark, null, Modifier.size(17.dp), tint = GlowColor)
        Box(Modifier.weight(1f).padding(vertical = 11.dp)) {
            if (chat.draft.isEmpty()) Text(hint, style = UltronProType.Body, color = c.ink3, maxLines = 1, overflow = TextOverflow.Ellipsis)
            BasicTextField(
                chat.draft, { chat.draft = it },
                Modifier.fillMaxWidth().focusRequester(focus).testTag("page-ask-field").semantics { contentDescription = hint },
                textStyle = UltronProType.Body.copy(color = c.ink, textDirection = androidx.compose.ui.text.style.TextDirection.Content), maxLines = 4, cursorBrush = SolidColor(c.accent),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(onSend = { if (canSend) chat.send() }),
            )
        }
        stop?.let { StopKey(it) }
        if (stop == null || canSend) {
            Box(
                Modifier.testTag("page-ask-send").size(32.dp).clip(UltronProShapes.Pill).background(if (canSend) c.ink else c.ink3.copy(alpha = 0.3f))
                    .clickable(enabled = canSend, role = Role.Button, onClick = chat::send)
                    .semantics { contentDescription = tr(R.string.chat_send) },
                contentAlignment = Alignment.Center,
            ) { Icon(UltronProIcons.Up, null, Modifier.size(16.dp), tint = c.bg) }
        }
    }
}

private val PanelShape = UltronProShapes.SheetTop
private val CardShape = UltronProShapes.Card

/**
 * Half-screen dialog panel: Placed on the lower half of the webpage, the page displayed above is the page ULTRON-PRO is currently working on. At the top is the website name, "Starting from this page · Page Title",
 * "Open in chat" and collapse; The middle is the back-and-forth of this dialogue (arranged in the same way as the Floating Capsule dialogue cards); Below are the steps in the work, indicating whether the step is on the webpage or the app;
 * The buttons you want to click (answer options, agree, take over, continue) are fixed below; At the bottom is the input box: when running, you interject (right stop button); when ULTRON-PRO asks you, it responds,
 * After finishing, continue asking on this page. When the page is in your hands (in handover), it is "handled."
 */
@Composable
fun PagePanel(chat: PageChat, site: String, pageTitle: String, modifier: Modifier = Modifier) {
    val c = UltronProTheme.colors
    val card = chat.card
    val content = card?.let(CapsuleCards::content)
    val live = card?.run?.state?.isActive() == true
    Column(
        modifier.fillMaxWidth().clip(PanelShape).background(c.bg).border(0.5.dp, c.hair, PanelShape)
            .padding(horizontal = 14.dp).testTag("page-panel"),
    ) {
        Box(
            Modifier.fillMaxWidth().clickable(role = Role.Button, onClickLabel = tr(R.string.collapse)) { chat.open = false }.padding(vertical = 8.dp),
            contentAlignment = Alignment.Center,
        ) { Box(Modifier.width(36.dp).height(4.dp).clip(UltronProShapes.Pill).background(c.hair)) }
        Row(Modifier.fillMaxWidth().padding(bottom = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Column(Modifier.weight(1f)) {
                Text(site, style = UltronProType.Label.copy(fontWeight = FontWeight.SemiBold), color = c.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    listOf(PageAskCopy.FROM_PAGE, pageTitle).filter(String::isNotBlank).joinToString(" · "),
                    style = UltronProType.Hint, color = c.ink3, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
            chat.conversationId?.let { id ->
                Row(
                    Modifier.clip(UltronProShapes.Pill).clickable(role = Role.Button) { chat.actions.openUltronPro(id) }.padding(horizontal = 6.dp, vertical = 6.dp)
                        .testTag("page-panel-open-chat"),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    Text(PageAskCopy.OPEN_CHAT, style = UltronProType.Hint, color = c.accent)
                    Icon(UltronProIcons.External, null, Modifier.size(13.dp), tint = c.accent)
                }
            }
            Box(
                Modifier.size(30.dp).clip(UltronProShapes.Pill).clickable(role = Role.Button, onClick = chat.actions::collapse)
                    .semantics { contentDescription = tr(R.string.collapse) }.testTag("page-panel-collapse"),
                contentAlignment = Alignment.Center,
            ) { Icon(UltronProIcons.Close, null, Modifier.size(17.dp), tint = c.ink3) }
        }
        Box(Modifier.fillMaxWidth().height(0.5.dp).background(c.hair))
        // The steps immediately follow the last item in the back-and-forth dialogue ("Website · Under the "Work" line, just like the talk page, it extends downward, without pressing down to the bottom of the panel
        val steps: (@Composable () -> Unit)? = if (content is CardContent.Working && content.steps.isNotEmpty()) {
            { Box(Modifier.padding(bottom = 6.dp)) { Steps(content.steps, StepsMax, chat.stepTags) } }
        } else null
        Box(Modifier.weight(1f).fillMaxWidth().padding(top = 6.dp)) {
            chat.thread?.let { t -> androidx.compose.runtime.key(chat.conversationId) { ThreadList(t, chat.conversationId, chat.actions, footer = steps) } }
        }
        if (card != null && card.run.stage == Takeover.Stage.HandedOver) {
            Column(Modifier.padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(PageAskCopy.HANDLING, style = UltronProType.Caption, color = c.ink2)
                UltronProButton(tr(R.string.action_hand_back), chat::handBack, Modifier.fillMaxWidth().testTag("page-panel-hand-back"), kind = ButtonKind.Primary, size = ButtonSize.Medium)
            }
        } else if (card != null && content != null && live) {
            Box(Modifier.padding(top = 4.dp)) { Pinned(content, card.run.key, chat.actions) }
        }
        val hint = when (content) {
            is CardContent.Takeover, is CardContent.Confirm -> null
            is CardContent.Question -> CapsuleCards.HINT_ANSWER
            is CardContent.Working, is CardContent.Held -> CapsuleCards.HINT_STEER
            else -> CapsuleCards.HINT_CONTINUE
        }
        val stoppable = live && (content is CardContent.Working || content is CardContent.Question || content is CardContent.Held)
        if (hint != null) Column(Modifier.padding(top = 8.dp, bottom = 10.dp)) {
            chat.selection?.let { SelectionChip(it) { chat.selection = null } }
            AskField(chat, hint, stop = if (stoppable) ({ card?.run?.key?.let(chat.actions::stop) }) else null)
        } else Box(Modifier.height(10.dp))
    }
}

private val StepsMax = 132.dp

/**
 * When the panel is closed, the small card at the bottom asks: What is that thing doing right now? Click to expand. When you pause your hand on the page, write "Paused" and "Continued."
 */
@Composable
fun PageCard(chat: PageChat, modifier: Modifier = Modifier) {
    val c = UltronProTheme.colors
    val card = chat.card ?: return
    val paused = PageAskModel.pausedForUser(card.run.state)
    val warn = paused || card.kind.needsYou
    Row(
        modifier.fillMaxWidth().floatShadow(c, CardShape).clip(CardShape).background(c.bg).border(0.5.dp, c.hair, CardShape)
            .clickable(role = Role.Button, onClickLabel = PageAskCopy.EXPAND) { chat.open = true }
            .padding(start = 12.dp, end = 8.dp, top = 10.dp, bottom = 10.dp).testTag("page-card"),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(Modifier.size(8.dp).clip(UltronProShapes.Pill).background(if (warn) c.warnSolid else GlowColor))
        Column(Modifier.weight(1f)) {
            Text(
                if (paused) PageAskCopy.PAUSED_CARD else card.line.ifBlank { CapsuleCards.status(card.kind) },
                style = UltronProType.Label, color = c.ink, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            if (paused) Text(PageAskCopy.PAUSED_HINT, style = UltronProType.Hint, color = c.ink3, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        if (paused) UltronProButton(tr(R.string.chat_continue), { chat.actions.resume(card.run.key) }, Modifier.testTag("page-card-resume"), kind = ButtonKind.Primary, size = ButtonSize.Small)
        Icon(UltronProIcons.Up, PageAskCopy.EXPAND, Modifier.size(18.dp), tint = c.ink3)
    }
}

/** When you are working on the page and ULTRON-PRO stops, the message that appears on top: "You are operating, ULTRON-PRO is paused · Continue." */
@Composable
fun PausedBanner(onResume: () -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier.fillMaxWidth().clip(UltronProShapes.Chip).background(Color(0xFF1D1F24))
            .padding(start = 12.dp, end = 6.dp, top = 6.dp, bottom = 6.dp).testTag("page-paused-banner"),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(UltronProIcons.Hand, null, Modifier.size(16.dp), tint = Color.White)
        Text(PageAskCopy.PAUSED, Modifier.weight(1f), style = UltronProType.Caption, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(
            tr(R.string.chat_continue),
            Modifier.clip(UltronProShapes.Tile).background(Color.White).clickable(role = Role.Button, onClick = onResume)
                .padding(horizontal = 12.dp, vertical = 5.dp).testTag("page-paused-resume"),
            style = UltronProType.Label.copy(fontWeight = FontWeight.SemiBold), color = Color(0xFF111111),
        )
    }
}

/** The sentence on the talk page was asked on a browser page pointing to a page: a small piece of 'web page · When the selected text is included, the text below is the same passage. */
@Composable
internal fun SentPage(page: AttachedPage.Page, maxWidth: androidx.compose.ui.unit.Dp) {
    val c = UltronProTheme.colors
    val host = com.wangzan101.ultronpro.core.cap.web.WebUrlPolicy.host(page.url) ?: page.url
    Column(
        Modifier.padding(bottom = 4.dp).widthIn(max = maxWidth).background(c.ink.copy(alpha = 0.05f), UltronProShapes.Chip)
            .padding(horizontal = 10.dp, vertical = 6.dp).testTag("sent-page"),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            Icon(UltronProIcons.Globe, null, Modifier.size(13.dp), tint = c.ink3)
            Text("${PageAskCopy.WEB} · $host", style = UltronProType.Hint, color = c.ink2, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        page.selection?.let { Text(it, style = UltronProType.Caption, color = c.ink2, maxLines = 3, overflow = TextOverflow.Ellipsis) }
    }
}
