package com.wangzan101.ultronpro.chat.ui
import com.wangzan101.ultronpro.core.miniapp.PageValues
import com.wangzan101.ultronpro.chat.RetryAttachmentStatus
import com.wangzan101.ultronpro.chat.CurrentChat
import com.wangzan101.ultronpro.chat.ConversationStore
import com.wangzan101.ultronpro.cap.sandbox.ImportResult
import com.wangzan101.ultronpro.core.agent.QuoteMessage
import com.wangzan101.ultronpro.settings.Prerequisites
import com.wangzan101.ultronpro.settings.Problem
import com.wangzan101.ultronpro.task.SteerNote
import com.wangzan101.ultronpro.task.SteerState
import com.wangzan101.ultronpro.task.unconsumed
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import com.wangzan101.ultronpro.chat.ui.ChatReduce.state
import com.wangzan101.ultronpro.chat.ui.ChatReduce.withAttachments

/** Send: hand over to the front desk, answer, open task with attachment, quote, queue bar, stop, take over and other task buttons and picture-in-picture. */
internal class ChatSendOps(private val vm: ChatViewModel, private val session: ChatSession) {
    private val _ui = session._ui
    private val libraryImports = session.libraryImports
    private var sharedDraftSerial by session::sharedDraftSerial
    private val _deleted = session._deleted
    private var liveIndex by session::liveIndex
    private var lingerJob by session::lingerJob
    private var screenSeen by session::screenSeen
    private var pipClosed by session::pipClosed
    private val scope = vm.scope
    private val actions = vm.actions
    private val store = vm.store
    private val activeConversations = vm.activeConversations
    private val importAttachments = vm.importAttachments
    private val clock = vm.clock
    private val branchWorkspace = vm.branchWorkspace
    private val sharedDrafts = vm.sharedDrafts
    private val teaching = vm.teaching
    private val onTeachingBlocked = vm.onTeachingBlocked
    private val projectStore = vm.projectStore
    private val workspaceResolver = vm.workspaceResolver

    /** Slide message or long click `Reference ': add the quoted text to the list of to be sent above the input box, and send it with the next sentence. Empty does not quote. */
    fun quote(from: QuoteMessage.From, text: String) = addAnnotated(from, text)

    /** Select text "Refer and comment": Add the selected paragraph and comment to the list to be sent; empty text is not added. */
    fun addAnnotated(from: QuoteMessage.From, text: String, note: String = "") {
        val t = text.trim()
        if (t.isEmpty()) return
        session.draftConversation()
        _ui.update { it.copy(quote = it.quote.append(from, t, note.trim())) }
    }

    fun removeQuote(index: Int) {
        _ui.update { ui ->
            val q = ui.quote ?: return@update ui
            val items = q.items.filterIndexed { i, _ -> i != index }
            ui.copy(quote = if (items.isEmpty()) null else q.copy(items = items))
        }
    }

    /** The comment box is adjusted every time a word is typed: [note] is saved as it is - if the leading and trailing spaces are removed when typing, the controlled input box will delete the spaces just typed on the spot; they are removed only when the message is typed (see [QuoteMessage.compose]). */
    fun updateNote(index: Int, note: String) {
        _ui.update { ui ->
            val q = ui.quote ?: return@update ui
            if (index !in q.items.indices) return@update ui
            ui.copy(quote = q.copy(items = q.items.mapIndexed { i, it -> if (i == index) it.copy(note = note) else it }))
        }
    }

    fun clearQuote() = _ui.update { it.copy(quote = null) }

    /** Append a paragraph; when the referenced message and the existing list are not the same message (from different sources), the entire list is replaced with this paragraph from the new source. */
    private fun QuoteMessage.Quotes?.append(from: QuoteMessage.From, text: String, note: String): QuoteMessage.Quotes =
        if (this == null || this.from != from) QuoteMessage.Quotes(from, listOf(QuoteMessage.AnnotatedQuote(text, note)))
        else copy(items = items + QuoteMessage.AnnotatedQuote(text, note))

    /**
     * Send the words in the input box; if there is a quote, the quote is written in front of the word (see [QuoteMessage]), and it is cleared after sending. Returning false means it was not sent (the condition is not met).
     * (a) Go to order: call to call when waiting for the owner to answer; the mission is answered when waiting; a new task (without a front desk model) is assigned to the front desk when the attachment is accompanied;
     * The rest is given to the front desk of this session (which is available when you answer, and does not become "mission running").
     * The dialogue of subtasks dispatched by the front desk does not go to the front desk (see [ChatDesk.handles]): insert this sentence to the task when it is running, open a new one when it is empty, and open it with the new task when it has attachments.
     */
    fun send(text: String, check: Prerequisites.Check): Boolean {
        val ui = _ui.value
        if (ui.editing != null) return false
        if (teaching()) {
            onTeachingBlocked()
            return false
        }
        if (ui.importing) return false
        // Enter the words (typized, spoken, pasted) in the box: remove the tags for the small application page values, see PageValues
        val routed = route(PageValues.plain(text).trim(), ui, check)
        if (routed == Routed.Sent) {
            _ui.value.conversationId?.let(vm::flushPendingMainModel)
            clearSent(ui, text)
        }
        return routed != Routed.NotSent
    }

    private enum class Routed { NotSent, Sent, Importing }

    private fun withConversationMainModel(check: Prerequisites.Check): Prerequisites.Check {
        if (Problem.NoModel !in check.problems) return check
        val choice = vm.effectiveMainModelChoice(_ui.value.conversationId)
        if (vm.mainModels?.usable(choice) == null) return check
        return Prerequisites.Check(check.problems.filterNot { it == Problem.NoModel })
    }

    /** The quotation is written in front of the words; when there is no quotation or the list is empty, it is the original words. */
    private fun composeGoal(quotes: QuoteMessage.Quotes?, words: String): String =
        if (quotes == null || quotes.items.isEmpty()) words else QuoteMessage.compose(quotes, words)

    private fun route(words: String, ui: ChatUi, check: Prerequisites.Check): Routed {
        val goal = composeGoal(ui.quote, words)
        val desk = vm.deskFor(ui.conversationId)
        // The call is waiting for the host to answer: this is the answer, give it to the phone (it will be recorded in this conversation); give it to the phone with the attachment, leave the attachment in the input box
        if (words.isNotEmpty() && ui.conversationId?.let { vm.ownerAnswer(it, goal) } == true) return Routed.Sent
        // The task is waiting for an answer: this sentence is the answer
        if (words.isNotEmpty() && ui.composer == ComposerMode.Answer) {
            act { actions.answerIn(it, goal) }
            return Routed.Sent
        }
        // Only the "no master model" can be supplemented by a valid option for this dialogue; the rest of the prefix is retained as it is.
        val check = withConversationMainModel(check)
        // (a) Attached: copy this session into the working area and send a new task (document into the session) followed by the front desk, and whether or not the mission is running;
        // When not going to the front desk, the new task will be opened directly, and the task will not be sent while running.
        if (ui.attachments.isNotEmpty()) {
            if (desk == null && ui.composer != ComposerMode.Idle) return Routed.NotSent
            return if (sendWithAttachments(goal, ui.attachments, check)) Routed.Importing else Routed.NotSent
        }
        // Only when you're not writing
        if (words.isEmpty()) return Routed.NotSent
        if (!check.canStartTask) {
            _ui.update { it.copy(blocked = check.blockers) }
            return Routed.NotSent
        }
        val id = ui.conversationId ?: store.newConversation()
        if (ui.conversationId == null) vm.bindPendingMainModel(id)
        val accepted = deliver(id, goal, ui.composer)
        if (!accepted && desk != null && ui.conversationId == null) {
            vm.unbindPendingMainModel(id)
            vm.refreshMainModel()
        }
        return if (accepted) Routed.Sent else Routed.NotSent
    }

    /**
     * Hand over the sentence [goal] without a new attachment (shared between sending in the input box and re-sending after editing): Accept it and hand it over to the front desk;
     * When the task is not running in the foreground, insert it into it (do not open another one), and open a new task when it is empty. [editHistory] is the revised version of this sentence when the editor reposted it.
     * The resent [beforeSend] will truncate the old round after confirming that the sentence can be received at the entrance.
     */
    private fun deliver(
        id: String,
        goal: String,
        composer: ComposerMode,
        editHistory: List<String> = emptyList(),
        beforeSend: (() -> Boolean)? = null,
    ): Boolean {
        val desk = vm.deskFor(id)
        if (desk != null) {
            claim(id)
            return desk.line(id).send(goal, editHistory, beforeSend)
        }
        if (composer == ComposerMode.Busy && beforeSend == null) return steer(id, goal)
        if (composer != ComposerMode.Idle || beforeSend?.invoke() == false) return false
        begin(goal, id, editHistory = editHistory)
        return true
    }

    /**
     * Interpolation for running tasks for this session: hangs below the question in progress (shows "to be delivered" first) and gives them to service.
     */
    private fun steer(id: String, text: String): Boolean {
        if (liveIndex !in _ui.value.exchanges.indices) return false
        val note = SteerNote(java.util.UUID.randomUUID().toString(), text, SteerState.Pending)
        _ui.update { ui ->
            if (liveIndex !in ui.exchanges.indices) return@update ui
            val exchanges = ui.exchanges.toMutableList()
            exchanges[liveIndex] = exchanges[liveIndex].let { it.copy(steers = it.steers + note) }
            ui.copy(exchanges = exchanges)
        }
        actions.steer(id, note.id, text)
        return true
    }

    /** Sent: clear the sentence and quotation in the input box; if the draft shared by the system does not have attachments, it will be discarded in its entirety. If there are attachments, only the text will be cleared. */
    private fun clearSent(ui: ChatUi, text: String) {
        val shared = ui.sharedDraft
        if (shared != null) {
            if (shared.attachments.isEmpty()) {
                vm.drafting.discardSharedDraft(shared)
            } else {
                val textCleared = shared.copy(text = "")
                sharedDrafts?.save(textCleared)
                _ui.update { if (it.sharedDraft == shared) it.copy(sharedDraft = textCleared) else it }
            }
        }
        _ui.update {
            it.copy(input = if (it.input == text) "" else it.input, quote = null)
        }
    }

    /** The number of this conversation has been determined: tie the item selected during the draft and tell the floating capsule to be in this conversation at this moment (newly opened conversations will not have numbers until this moment). */
    private fun claim(id: String) {
        val boundProject = (_ui.value.projectId ?: store.projectId(id))?.takeIf { projectStore == null || projectStore.get(it) != null }
        if (boundProject != null && store.projectId(id) != boundProject) {
            runCatching { store.setProject(id, boundProject) }
        }
        workspaceResolver?.setDraftProject(id, null)
        session.markCurrent(CurrentChat.Open(id))
    }

    /**
     * Send with attachments: first copy the attachments into inbox/ in the conversation workspace (the top of the input box displays adding during the period),
     * After all copy successfully,Write each attachment into a row of 'Annexes':<Path>(<Size>)* And then I'll take it back *,Give it to the front desk for a new mission.
     * (See [DeskChatOps.sendFiles]); When not connected to the front desk, the task will still be started in this session.
     * When an attachment is confiscated, the draft will be retained and failed items will be listed, and the user will retry or remove them before sending.
     * If the conversation is changed during copying, the conversation is deleted, or another task is started, it will not be sent. The draft and attachments will be kept;
     * For all paths that are successfully copied but not sent out, the newly created copy ([ImportResult.discard]) will be deleted, and no extra copy will be generated when the user sends it again.
     * After editing and resending ([fromDraft] is false), take the same path: the attachment is an existing file in the session workspace, and the draft in the input box is not moved;
     * It leaves the [commit] that cuts off the old round here: do it only after you are sure to send it (the attachments have been accepted and are still in this conversation), and do not send it if it returns false.
     */
    private fun sendWithAttachments(
        text: String,
        items: List<PendingAttachment>,
        check: Prerequisites.Check,
        fromDraft: Boolean = true,
        editHistory: List<String> = emptyList(),
        commit: () -> Boolean = { true },
    ): Boolean {
        if (!check.canStartTask) {
            _ui.update { it.copy(blocked = check.blockers) }
            return false
        }
        val id = session.draftConversation()
        val submitted = _ui.value.draft()
        val serialBefore = sharedDraftSerial
        val importingFileNames = if (fromDraft) submitted.sharedDraft?.attachments?.map { it.fileName }.orEmpty() else emptyList()
        sharedDrafts?.setImporting(importingFileNames, true)
        val importedUris = items.map { it.uri }.distinct()
        importedUris.forEach { uri -> libraryImports[uri] = (libraryImports[uri] ?: 0) + 1 }
        _ui.update { it.copy(importing = true, rejectedAttachments = emptyList(), overLimit = 0) }
        val desk = vm.deskFor(id)
        val preparing = scope.launch(start = if (desk != null) CoroutineStart.UNDISPATCHED else CoroutineStart.DEFAULT) {
            val r = try {
                val workspaceItems = items.filter { it.workspacePath != null }
                val checks = if (workspaceItems.all { it.workspaceConversationId == id }) {
                    branchWorkspace?.checkInboxAttachments(id, workspaceItems.map { it.workspacePath!! }).orEmpty()
                } else emptyList()
                if (workspaceItems.isEmpty()) {
                    importAttachments(id, items.map { it.uri })
                } else if (checks.size != workspaceItems.size || checks.any { it.status != RetryAttachmentStatus.COPIED || it.sizeBytes == null }) {
                    ImportResult(emptyList(), workspaceItems.map { it.name })
                } else {
                    val uris = items.filter { it.workspacePath == null }.map { it.uri }
                    val imported = if (uris.isEmpty()) ImportResult(emptyList(), emptyList()) else importAttachments(id, uris)
                    if (imported.rejected.isNotEmpty()) {
                        imported
                    } else {
                        val checked = checks.iterator()
                        val added = imported.added.iterator()
                        imported.copy(added = items.map { item ->
                            if (item.workspacePath == null) added.next()
                            else checked.next().let { it.path to it.sizeBytes!! }
                        })
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                ImportResult(emptyList(), items.map { it.name })
            } finally {
                sharedDrafts?.setImporting(importingFileNames, false)
                importedUris.forEach { uri ->
                    val count = (libraryImports[uri] ?: 1) - 1
                    if (count == 0) libraryImports.remove(uri) else libraryImports[uri] = count
                }
                session.updateDraft(id) { it.copy(importing = false) }
                session.releaseUnusedLibraryCopies()
            }
            session.updateDraft(id) { it.copy(importing = false, rejected = r.failures) }
            // Every road that didn't go down was left in the sent = false: draft, and this new copy was deleted
            val sent = run send@{
                if (r.rejected.isNotEmpty()) return@send false
                val goal = withAttachments(text, r.added)
                val now = _ui.value
                if (goal.isEmpty() || now.conversationId != id || id in _deleted.value) return@send false
                // When handing it to the front desk, it does not check whether there are any tasks running; when not leaving the front desk, it is the same: if other tasks start during the copying period, it will not be sent, and the draft and attachments will be kept.
                if (desk == null && now.composer != ComposerMode.Idle) return@send false
                // Edit and re-mail the old wheel here, and the draft in the pre-editing box is put back: the current attachment is read after it is finished
                if (!commit()) return@send false
                val currentAttachments = _ui.value.attachments
                val draftReplaced = !fromDraft || sharedDraftSerial != serialBefore
                val keepNewerAttachments = draftReplaced || currentAttachments != submitted.attachments
                if (desk != null) {
                    if (!keepNewerAttachments) vm.drafting.discardSharedDraft()
                    claim(id)
                    desk.line(id).sendFiles(text, goal, r.added, deskTitle(text, items), editHistory)
                } else {
                    begin(goal, id, clearDraftAttachments = !keepNewerAttachments, editHistory = editHistory)
                }
                vm.flushPendingMainModel(id)
                if (!draftReplaced) vm.drafting.discardSharedDraft()
                _ui.update {
                    it.copy(
                        input = if (!draftReplaced && it.input == submitted.input) "" else it.input,
                        quote = if (!draftReplaced && it.quote == submitted.quote) null else it.quote,
                        attachments = if (keepNewerAttachments) currentAttachments else emptyList(),
                    )
                }
                session.releaseUnusedLibraryCopies()
                true
            }
            if (!sent) r.discard()
        }
        desk?.line(id)?.trackAttachmentImport(preparing)
        return true
    }

    /** Title on the attachment taskcard: Users ' words (without reference); file name when only file is issued. */
    private fun deskTitle(text: String, items: List<PendingAttachment>): String =
        QuoteMessage.words(text).trim().ifBlank { items.joinToString("、") { it.name } }

    /** Start a new task [goal] in the conversation [id]: add a question and answer to the interface and hand it over to the service. */
    private fun begin(
        goal: String,
        id: String,
        clearDraftAttachments: Boolean = true,
        editHistory: List<String> = emptyList(),
    ) {
        lingerJob?.cancel()
        // After the real start of the task, the draft annex is already in the working area and private temporary copies can be cleared.
        if (clearDraftAttachments) vm.drafting.discardSharedDraft()
        claim(id)
        // At the end of the previous task, remove the screen and then report the end. What you read here is what it looked like before the new task started;
        // In parallel, that's another dialogue mission. New missions are not
        // New messages cannot start with the last run screen; really build this screen back with a small window open by screenOpen.
        screenSeen = false
        pipClosed = false
        _ui.update {
            liveIndex = it.exchanges.size
            val nextAttachments = if (clearDraftAttachments) emptyList() else it.attachments
            it.copy(
                conversationId = id,
                exchanges = it.exchanges + Exchange(
                    goal,
                    emptyList(),
                    ExchangeStatus.Working,
                    live = true,
                    startedAt = clock(),
                    editHistory = editHistory,
                ),
                blocked = null,
                attachments = nextAttachments,
                pip = session.gated(PipUi(visible = true)),
                composer = ComposerMode.Busy,
                // If that line was on the line, and it's already started, it's not gonna show a line
                queued = it.queued.filterNot { q -> q.text == goal },
            )
        }
        // It's also a service that's been busy
        actions.start(goal, id)
    }

    /** There is no current task running, so start the first line of line ( "now" on line). */
    fun startQueued() {
        val id = _ui.value.conversationId ?: return
        actions.drainFollowUps(id)
    }

    /** Cancel a persistent queue that has not yet started; it has already been turned and returns false. */
    fun cancelQueued(id: String): Boolean {
        val conversationId = _ui.value.conversationId ?: return false
        if (!actions.cancelFollowUp(conversationId, id)) return false
        _ui.update { it.copy(queued = it.queued.filterNot { q -> q.id == id }) }
        return true
    }

    /**
     * Retrieve a queue: cancel first, then put the text back into the input box after success (references are still parsed). Screen/page tags can only be canceled and cannot be edited.
     */
    fun editQueued(id: String): String? {
        val ui = _ui.value
        if (ui.input.isNotBlank() || ui.quote != null || ui.attachments.isNotEmpty() || ui.importing) return null
        val item = ui.queued.firstOrNull { it.id == id } ?: return null
        if (!editableSteer(item.text)) return null
        if (!cancelQueued(id)) return null
        val parsed = QuoteMessage.parseQuotes(item.text)
        _ui.update { it.copy(input = parsed.words, quote = parsed.quotes) }
        return parsed.words
    }

    fun withdrawSteer(messageId: String): Boolean {
        val ui = _ui.value
        val id = ui.conversationId ?: return false
        val note = ui.exchanges.getOrNull(liveIndex)?.steers?.firstOrNull { it.id == messageId } ?: return false
        if (!note.state.unconsumed || note.remote) return false
        if (!actions.withdrawSteer(id, messageId)) return false
        _ui.update { now -> now.copy(exchanges = now.exchanges.map { ex ->
            ex.copy(steers = ex.steers.map { if (it.id == messageId) it.copy(state = SteerState.Withdrawn) else it })
        }) }
        return true
    }

    fun editSteer(messageId: String): String? {
        val ui = _ui.value
        if (ui.input.isNotBlank() || ui.quote != null || ui.attachments.isNotEmpty() || ui.importing) return null
        val note = ui.exchanges.getOrNull(liveIndex)?.steers?.firstOrNull { it.id == messageId } ?: return null
        if (!editableSteer(note.text) || !withdrawSteer(messageId)) return null
        val parsed = QuoteMessage.parseQuotes(note.text)
        _ui.update { it.copy(input = parsed.words, quote = parsed.quotes) }
        return parsed.words
    }

    fun editBlocked(): Boolean {
        val ui = _ui.value
        val id = ui.conversationId ?: return true
        if (id in activeConversations.value || id in _deleted.value || id in session.deleting) return true
        if (session.busy() || ui.importing || ui.queued.isNotEmpty()) return true
        if (ui.deskTasks.any { it.inProgress } || ui.exchanges.any { it.deskReply != null && it.status == ExchangeStatus.Working }) return true
        return false
    }

    fun editableTurn(key: String): Int? =
        retryableTurn(_ui.value.exchanges, key, editBlocked())

    fun startEditMessage(turnIndex: Int): Boolean {
        if (editBlocked()) return false
        val ui = _ui.value
        if (!canRetryAt(ui.exchanges, turnIndex, false)) return false
        val ex = ui.exchanges[turnIndex]
        val parts = EditableMessageParts.parse(ex.goal)
        val stashed = ui.editing?.stashedDraft ?: ui.draft()
        val hasReply = when (val st = ex.status) {
            is ExchangeStatus.Done -> st.answer.isNotBlank()
            is ExchangeStatus.Failed -> true
            is ExchangeStatus.Cancelled -> st.summary != null
            else -> false
        } || ex.deskReply?.isNotBlank() == true || ex.deskTasks.isNotEmpty()
        val preview = parts.words.ifBlank { parts.quote?.text.orEmpty() }.trim()
        val editing = EditingMessage(
            turnIndex = turnIndex,
            originalGoal = ex.goal,
            previewText = preview,
            hasLaterTurns = turnIndex < ui.exchanges.lastIndex,
            hasReply = hasReply,
            hasNonTextPayload = parts.hasNonTextPayload,
            stashedDraft = stashed,
        )
        _ui.update {
            it.copy(
                editing = editing,
                input = parts.words,
                quote = parts.quote?.let { QuoteMessage.Quotes(it.from, listOf(QuoteMessage.AnnotatedQuote(it.text))) },
                attachments = emptyList(),
                sharedDraft = null,
                rejectedAttachments = emptyList(),
                overLimit = 0,
                blocked = null,
            )
        }
        return true
    }

    fun cancelEditMessage() {
        val ui = _ui.value
        val editing = ui.editing ?: return
        _ui.update {
            editing.stashedDraft.applyTo(it).copy(editing = null, blocked = null)
        }
    }

    fun hasPendingEditChanges(): Boolean {
        val ui = _ui.value
        val editing = ui.editing ?: return false
        val parts = EditableMessageParts.parse(editing.originalGoal)
        if (!parts.canSave(ui.input)) return false
        return parts.composeWithQuotes(ui.input, ui.quote) != editing.originalGoal
    }

    fun saveEditOnly(): Boolean {
        if (editBlocked()) return false
        val ui = _ui.value
        val id = ui.conversationId ?: return false
        val editing = ui.editing ?: return false
        if (editing.turnIndex !in ui.exchanges.indices) return false
        val parts = EditableMessageParts.parse(editing.originalGoal)
        if (!parts.canSave(ui.input)) return false
        val newGoal = parts.composeWithQuotes(ui.input, ui.quote)
        val changed = newGoal != editing.originalGoal
        if (changed && !store.editTurnUserText(id, editing.turnIndex, newGoal)) {
            return false
        }
        _ui.update { now ->
            val updatedExchanges = if (editing.turnIndex in now.exchanges.indices) {
                now.exchanges.toMutableList().also { list ->
                    val current = list[editing.turnIndex]
                    list[editing.turnIndex] = current.copy(
                        goal = newGoal,
                        edited = current.edited || changed,
                        editHistory = if (changed) (current.editHistory + current.goal).takeLast(ConversationStore.MAX_EDIT_HISTORY) else current.editHistory,
                    )
                }
            } else now.exchanges
            editing.stashedDraft.applyTo(now).copy(
                exchanges = updatedExchanges,
                editing = null,
                blocked = null,
            )
        }
        return true
    }

    /** The "re-emerge" in the bubble: re-send the edited, unreissued [turnIndex] wheel as it is. */
    fun resendEditedTurn(turnIndex: Int, check: Prerequisites.Check): Boolean {
        val ex = _ui.value.exchanges.getOrNull(turnIndex) ?: return false
        return resend(turnIndex, ex.goal, ex.editHistory, check) { it }
    }

    /** The edit box does "Saving and re-issuing": replace the wheel with a change, discard its reply and subsequent rotation and re-send it. */
    fun saveEditAndResend(check: Prerequisites.Check): Boolean {
        val ui = _ui.value
        val editing = ui.editing ?: return false
        val current = ui.exchanges.getOrNull(editing.turnIndex) ?: return false
        val parts = EditableMessageParts.parse(editing.originalGoal)
        if (!parts.canSave(ui.input)) return false
        val newGoal = parts.composeWithQuotes(ui.input, ui.quote)
        val history = if (newGoal != editing.originalGoal) (current.editHistory + editing.originalGoal).takeLast(ConversationStore.MAX_EDIT_HISTORY)
            else current.editHistory
        return resend(editing.turnIndex, newGoal, history, check) { editing.stashedDraft.applyTo(it) }
    }

    /**
     * Shared by two resending entrances: cut off the [turnIndex] round and later, and then give [goal] to the same set of distribution ([dispatchResend]) as the input box.
     * Cut off and follow the distribution: When attaching attachments, you must wait until the file has been checked and confirmed to be sent before cutting, otherwise this round and subsequent rounds will be deleted in vain when the attachment is no longer in the workspace.
     * After re-issuing, this round is no longer “edited but not re-posted”, and the [history] of the previous version will remain with the new round. [restore] Put back the draft of the input box before editing.
     */
    private fun resend(turnIndex: Int, goal: String, history: List<String>, check: Prerequisites.Check, restore: (ChatUi) -> ChatUi): Boolean {
        if (teaching()) {
            onTeachingBlocked()
            return false
        }
        if (editBlocked()) return false
        val ui = _ui.value
        val id = ui.conversationId ?: return false
        if (!canRetryAt(ui.exchanges, turnIndex, false)) return false
        val effectiveCheck = withConversationMainModel(check)
        if (!effectiveCheck.canStartTask) {
            _ui.update { it.copy(blocked = effectiveCheck.blockers) }
            return false
        }
        fun commit(): Boolean {
            if (!store.truncateFrom(id, turnIndex)) return false
            store.carryEditHistory(id, goal, history)
            _ui.update { now ->
                restore(now).copy(exchanges = now.exchanges.take(turnIndex), editing = null, blocked = null)
            }
            vm.flushPendingMainModel(id)
            return true
        }
        return dispatchResend(id, goal, history, effectiveCheck, commit = ::commit)
    }

    /**
     * The same distribution is used for resending and input box sending: the original message is sent with attachments in the conversation workspace ([sendWithAttachments]:
     * When the foreground is connected, it will be dispatched as a background task with files, and the files will be copied into the sub-session), otherwise the normal sentence ([deliver]) will be used.
     * When adding attachments, the file must be checked first, and the old round of [commit] should be cut off and then handed over to [sendWithAttachments]: when the attachment is no longer in the workspace
     * This round and subsequent rounds are kept, not sent, stopped in the editing state and the confiscated files are listed.
     */
    private fun dispatchResend(id: String, goal: String, history: List<String>, check: Prerequisites.Check, commit: () -> Boolean): Boolean {
        val parts = EditableMessageParts.parse(goal)
        if (parts.files.isEmpty()) return deliver(id, goal, _ui.value.composer, history, beforeSend = commit)
        val items = parts.files.map { (path, _) ->
            PendingAttachment("workspace:$id:$path", path.substringAfterLast('/'), 0L, workspaceConversationId = id, workspacePath = path)
        }
        return sendWithAttachments(parts.withoutFiles(), items, check, fromDraft = false, editHistory = history, commit = commit)
    }

    fun dismissBlocked() = _ui.update { it.copy(blocked = null) }

    /** Stop: The task is invalidated together with the interrupts that have not been handed over to it (interruptions are no longer regarded as the next thing). */
    fun cancel() {
        _ui.update { ui ->
            val exchanges = ui.exchanges.toMutableList()
            if (liveIndex in exchanges.indices) exchanges[liveIndex] = exchanges[liveIndex].let { ex ->
                ex.copy(steers = ex.steers.map { if (it.state.unconsumed) it.copy(state = SteerState.Cancelled) else it })
            }
            ui.copy(exchanges = exchanges)
        }
        // This conversation is done in service, and it's stopped; no
        act { actions.cancelIn(it) }
    }

    fun resume() = act { actions.resumeIn(it) }

    fun takeOver() = act { actions.takeOverIn(it) }

    fun handBack() = act { actions.handBackIn(it) }

    fun finishedMyself() = act { actions.finishedMyselfIn(it) }

    fun skip() = act { actions.skipIn(it) }

    fun answer(text: String) = act { actions.answerIn(it, text) }

    fun approve(key: Int) = act { actions.approveIn(it, key) }

    fun approveForTask(key: Int) = act { actions.approveForTaskIn(it, key) }

    fun decline(key: Int) = act { actions.declineIn(it, key) }

    /** In-application button: with the dialogue on the screen at the moment of pressing, it only acts on its task. This dialogue will not be sent if there is no task. */
    private inline fun act(scoped: (String) -> Unit) {
        val id = _ui.value.conversationId ?: return
        if (id in activeConversations.value) scoped(id)
    }

    fun expandPip() = _ui.update { if (it.pip.visible) it.copy(pip = it.pip.copy(expanded = true)) else it }

    /** Click Picture-in-Picture when you want to deal with it: put it away, and scroll from the interface to the card you want to deal with. */
    fun attendPip() = collapsePip()

    fun collapsePip() = _ui.update { it.copy(pip = it.pip.copy(expanded = false)) }

    /** The user closes the small screen of this task: only the small button in the lower right corner is left, and it will no longer appear before the task ends. */
    fun closePip() {
        if (liveIndex < 0) return
        pipClosed = true
        _ui.update { it.copy(pip = session.gated(it.pip)) }
    }

    /** Click the small button: Open the small screen of this task again. */
    fun reopenPip() {
        pipClosed = false
        _ui.update { it.copy(pip = session.gated(it.pip)) }
    }

    /** The sound switch of the floating layer: only sends real audio actions, the direction is determined by the real record in the task, and does not fake the switch state on the interface. */
    fun togglePipSound() {
        val id = _ui.value.conversationId ?: return
        actions.togglePipSoundIn(id)
    }
}
