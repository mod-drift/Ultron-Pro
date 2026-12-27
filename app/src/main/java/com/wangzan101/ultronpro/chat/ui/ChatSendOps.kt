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

/** Send out: hand to the front desk, answer, open task with attachment, reference, queue bar, stop, take over, and other task buttons and picture-in-picture. */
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

    /** Swipe the message or long-press to select "Reference": The quoted content is added to the pending list above the input box, and sent along with the next sentence. Empty items are not introduced. */
    fun quote(from: QuoteMessage.From, text: String) = addAnnotated(from, text)

    /** Select text "Cite and Comment": Add the selected paragraph and comment to the pending list; Empty text is not appended. */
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

    /** Adjust the comment box once for each character typed: [note] Save as is—if you remove the beginning and end spaces when typing, the controlled input box will delete the space you just typed on the spot; Only go when you enter the message (see [QuoteMessage.compose]). */
    fun updateNote(index: Int, note: String) {
        _ui.update { ui ->
            val q = ui.quote ?: return@update ui
            if (index !in q.items.indices) return@update ui
            ui.copy(quote = q.copy(items = q.items.mapIndexed { i, it -> if (i == index) it.copy(note = note) else it }))
        }
    }

    fun clearQuote() = _ui.update { it.copy(quote = null) }

    /** An additional paragraph; If the cited message and the existing list are not the same (different sources), replace the entire list with the new source. */
    private fun QuoteMessage.Quotes?.append(from: QuoteMessage.From, text: String, note: String): QuoteMessage.Quotes =
        if (this == null || this.from != from) QuoteMessage.Quotes(from, listOf(QuoteMessage.AnnotatedQuote(text, note)))
        else copy(items = items + QuoteMessage.AnnotatedQuote(text, note))

    /**
     * Send the message in the input box; When there is a quote, write it before the sentence (see [QuoteMessage]), and clear it after sending it. Returning false means it was not sent (condition not met).
     * Orders of destination: the phone is handed over to the caller while waiting for the owner to reply; Tasks are answered while waiting for answers; A new task assigned to the front desk when attached (without going through the front desk model);
     * The rest is handed over to the front desk of the conversation (the front desk can still send messages when replying, so it doesn't become 'Mission running'). Do not post while learning from users.
     * Sub-tasks sent by the front desk do not go to the front desk (see [ChatDesk.handles]): insert this line into the task while running, open a new item when empty, and activate with the new task when it has attachments.
     */
    fun send(text: String, check: Prerequisites.Check): Boolean {
        val ui = _ui.value
        if (ui.editing != null) return false
        if (teaching()) {
            onTeachingBlocked()
            return false
        }
        if (ui.importing) return false
        // Words in the input box (typed, spoken, pasted): Remove the tags from the app page values, see PageValues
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

    /** Quotes are written before the words; If there are no citations or the list is empty, it is the original statement. */
    private fun composeGoal(quotes: QuoteMessage.Quotes?, words: String): String =
        if (quotes == null || quotes.items.isEmpty()) words else QuoteMessage.compose(quotes, words)

    private fun route(words: String, ui: ChatUi, check: Prerequisites.Check): Routed {
        val goal = composeGoal(ui.quote, words)
        val desk = vm.deskFor(ui.conversationId)
        // Waiting for the owner to reply during the call: this sentence is the reply, handed over to the call (it will be recorded in this conversation); Bring the attachment and hand it over to the call first; leave the attachment in the input box
        if (words.isNotEmpty() && ui.conversationId?.let { vm.ownerAnswer(it, goal) } == true) return Routed.Sent
        // Task waiting for answer: This sentence is the answer
        if (words.isNotEmpty() && ui.composer == ComposerMode.Answer) {
            act { actions.answerIn(it, goal) }
            return Routed.Sent
        }
        // Only "no main model" can be supplemented by effective choices in this dialogue; All other prerequisites remain unchanged.
        val check = withConversationMainModel(check)
        // With attachments: first copy into the workspace of this session, then assign it as a new task to follow the frontend (copy files into the subsession). Whether or not the task is running doesn't matter;
        // When not going to the front desk, the new quest will still be launched as usual; tasks will not be sent while running
        if (ui.attachments.isNotEmpty()) {
            if (desk == null && ui.composer != ComposerMode.Idle) return Routed.NotSent
            return if (sendWithAttachments(goal, ui.attachments, check)) Routed.Importing else Routed.NotSent
        }
        // Only quoting, not posting when not written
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
     * A sentence without a new attachment [goal] Hand over (input box sends, edit, then resend for sharing): Receive the front desk and hand it over to the front desk;
     * When not on the front desk, insert the quest into it while it is running (do not open it separately); when it is empty, start a new task. [editHistory] is the version before this sentence was revised when editing and reposting.
     * The reposted [beforeSend] truncates the old round only after the entry confirms it can accept this sentence.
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
     * Interject to the ongoing task in this session: hang below the ongoing question (first show "Pending Delivery"), and hand it over to the service.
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

    /** Sent out: Clear the sentence and the reference in the input box; If the system shares a draft without attachments, discard the entire copy; if attachments exist, only the text is cleared. */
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

    /** The number of this dialogue is set: bind the item selected during the draft and tell the hovercapsule that this is the current conversation (new dialogues only have numbers at this moment). */
    private fun claim(id: String) {
        val boundProject = (_ui.value.projectId ?: store.projectId(id))?.takeIf { projectStore == null || projectStore.get(it) != null }
        if (boundProject != null && store.projectId(id) != boundProject) {
            runCatching { store.setProject(id, boundProject) }
        }
        workspaceResolver?.setDraftProject(id, null)
        session.markCurrent(CurrentChat.Open(id))
    }

    /**
     * Send with attachments: first copy attachments into the inbox/ in the dialog workspace (the input box above the intertext box shows being added),
     * After copying all successfully, write each attachment as a line "Attachment: <Path>(<Size>)" followed by the message, then hand it to the front desk to assign a new task
     * (see [DeskChatOps.sendFiles]); If not answering the front desk, the task still starts in this conversation.
     * If attachments are confiscated, the draft is retained and failed items are listed, and the user can retry or remove them before submitting.
     * If you change dialogues, delete them, or start other tasks during copying, don't send them; keep drafts and attachments;
     * Any path that was successfully copied but not sent will be deleted from the newly created copy ([ImportResult.discard]]), and when the user resent, no extra copy will be given.
     * Resend after editing ([fromDraft] is false) and follow the same path: attachments are files already in the session workspace, without moving the draft in the input box;
     * It leaves the [commit] that has been cut off from the old round here: only after confirming it needs to be sent (all attachments have been accepted and still in this conversation), and if it returns false, it will not send.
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
            // Every route that wasn't sent ends up with sent = false: keep the draft, delete the newly created copy
            val sent = run send@{
                if (r.rejected.isNotEmpty()) return@send false
                val goal = withAttachments(text, r.added)
                val now = _ui.value
                if (goal.isEmpty() || now.conversationId != id || id in _deleted.value) return@send false
                // When handing tasks to the front desk, don't check if there are any tasks running; When not going to the front desk, continue as usual: once other tasks start during copying, no more postings; keep drafts and attachments
                if (desk == null && now.composer != ComposerMode.Idle) return@send false
                // After editing, resend here to cut off the old round, and the draft in the input box before editing is also returned at that step: the current attachment is read only after it finishes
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

    /** Title on the task card with attachments: User's Message (without reference); When only the file was sent, it was the filename. */
    private fun deskTitle(text: String, items: List<PendingAttachment>): String =
        QuoteMessage.words(text).trim().ifBlank { items.joinToString("、") { it.name } }

    /** Start a new task [[goal] in the conversation [id]: Add a Q&A to the interface and hand it over to the service. */
    private fun begin(
        goal: String,
        id: String,
        clearDraftAttachments: Boolean = true,
        editHistory: List<String> = emptyList(),
    ) {
        lingerJob?.cancel()
        // Once the task actually starts, draft attachments are already in the workspace, and you can clear your private temporary copy.
        if (clearDraftAttachments) vm.drafting.discardSharedDraft()
        claim(id)
        // At the end of the previous task, the screen was taken off and then the end was announced. Here, what you read is what the new task looks like before it starts;
        // When parallel, it's the screen for other dialogue tasks; the new quest doesn't have a screen
        // When a new message starts, it cannot inherit the screen from the last run; After the screen is fully built, screenOpen opens a small window.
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
                // If this line was originally posted optimistic on the queue bar but has already started, it cannot display another line
                queued = it.queued.filterNot { q -> q.text == goal },
            )
        }
        // The service is busy (other conversation tasks are running), and you can also hand it over directly
        actions.start(goal, id)
    }

    /** If there are no tasks currently running, start the first item in the queue (the "Start Now" on the queue bar). */
    fun startQueued() {
        val id = _ui.value.conversationId ?: return
        actions.drainFollowUps(id)
    }

    /** Cancel a persistent queue that hasn't even started yet; It is now time to return false. */
    fun cancelQueued(id: String): Boolean {
        val conversationId = _ui.value.conversationId ?: return false
        if (!actions.cancelFollowUp(conversationId, id)) return false
        _ui.update { it.copy(queued = it.queued.filterNot { q -> q.id == id }) }
        return true
    }

    /**
     * Retrieving a queue: cancel first, then return the text to the input box (parse as usual for references). Screen/page tags can only be canceled, not edited.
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

    /** "Repost" under the bubble: Resend the edited but not yet reposted [turnIndex] round as it is. */
    fun resendEditedTurn(turnIndex: Int, check: Prerequisites.Check): Boolean {
        val ex = _ui.value.exchanges.getOrNull(turnIndex) ?: return false
        return resend(turnIndex, ex.goal, ex.editHistory, check) { it }
    }

    /** Click "Save and Repost" in the edit box: if the changes are done, replace this round, discard its replies and subsequent rounds, and resend it. */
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
     * Two resend portals share: after cutting off the [turnIndex] round, [goal] is sent to the same distribution set ([dispatchResend]].
     * Cut off and distribute accordingly: When bringing attachments, wait until the documents have been verified and confirmed to be sent before sending; otherwise, if the attachment is no longer in the workspace, this round and subsequent rounds will be wasted.
     * After rerelease, this round is no longer 'edited but not republished'; the previous version [history] is left with the new round. [restore] Return the input box draft from before editing.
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
     * Resend and input box send the same distribution: When the original message carries attachments from the session workspace, they are still sent with attachments ([sendWithAttachments]:
     * When receiving the front end, it sends a background task with files, copying files into the subsession), otherwise it is treated as a normal sentence ([deliver]).
     * When bringing attachments, the file must be checked first, and the old round's [commit] should be cut off, then handed over to [sendWithAttachments]: when the attachment is no longer in the workspace
     * This round and subsequent rounds are kept, not sent, paused in edit mode, and the confiscated files are listed.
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

    /** Stop: The task and any interruptions not yet handed over to it are voided (interruptions are no longer considered the next matter). */
    fun cancel() {
        _ui.update { ui ->
            val exchanges = ui.exchanges.toMutableList()
            if (liveIndex in exchanges.indices) exchanges[liveIndex] = exchanges[liveIndex].let { ex ->
                ex.copy(steers = ex.steers.map { if (it.state.unconsumed) it.copy(state = SteerState.Cancelled) else it })
            }
            ui.copy(exchanges = exchanges)
        }
        // If this conversation has a task in the service (running or queuing), just stop it; If not, then no one will post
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

    /** In-app buttons: Bring the conversation on the screen at the moment you press it, only for its task; if the conversation doesn't have a task, it won't be posted. */
    private inline fun act(scoped: (String) -> Unit) {
        val id = _ui.value.conversationId ?: return
        if (id in activeConversations.value) scoped(id)
    }

    fun expandPip() = _ui.update { if (it.pip.visible) it.copy(pip = it.pip.copy(expanded = true)) else it }

    /** When you want to process it, tap picture-in-picture: Put it away, scroll from the interface to the card you want to process. */
    fun attendPip() = collapsePip()

    fun collapsePip() = _ui.update { it.copy(pip = it.pip.copy(expanded = false)) }

    /** When users close the small screen for this task, only the small button in the lower right corner remains, and the task will not appear again before it ends. */
    fun closePip() {
        if (liveIndex < 0) return
        pipClosed = true
        _ui.update { it.copy(pip = session.gated(it.pip)) }
    }

    /** Tap the small button: Open the small screen for this task again. */
    fun reopenPip() {
        pipClosed = false
        _ui.update { it.copy(pip = session.gated(it.pip)) }
    }

    /** Floating Layer Sound Switch: Only emits real audio actions, with direction determined by the real record in the task, and does not fake the switch state on the interface. */
    fun togglePipSound() {
        val id = _ui.value.conversationId ?: return
        actions.togglePipSoundIn(id)
    }
}
