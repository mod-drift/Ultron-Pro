package com.wangzan101.ultronpro.chat.ui
import com.wangzan101.ultronpro.cap.sandbox.AttachmentFailure
import com.wangzan101.ultronpro.chat.BranchCopyResult
import com.wangzan101.ultronpro.chat.CurrentChat
import com.wangzan101.ultronpro.chat.DeleteBatch
import com.wangzan101.ultronpro.chat.SharedDraft
import com.wangzan101.ultronpro.chat.SharedDraftAttachment
import com.wangzan101.ultronpro.cap.sandbox.SharedFile
import com.wangzan101.ultronpro.core.agent.Turn
import com.wangzan101.ultronpro.memory.RunNotes
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import com.wangzan101.ultronpro.chat.ui.ChatReduce.fromTurn
import com.wangzan101.ultronpro.files.ui.LibraryFileHandle

/** Shared status: The interface status of this conversation on the screen, each conversation draft, the task being followed, the conversation being deleted, as well as the drafts and conversation gadgets used in each block. */
internal class ChatSession(private val vm: ChatViewModel) {
    private val store = vm.store
    private val shownTask = vm.shownTask
    private val runNotes = vm.runNotes
    private val summarizing = vm.summarizing
    private val sharedDrafts = vm.sharedDrafts
    private val sharedDraftUri = vm.sharedDraftUri
    private val projectStore = vm.projectStore
    private val workspaceResolver = vm.workspaceResolver

    /** The answer that has been automatically read aloud; the same answer will not be read repeatedly. */
    var autoReadKey: String? = null
    val _ui = MutableStateFlow(ChatUi())

    /** A one-time jump from search or file library; the chat page is cleared after scrolling to the target. */
    val _jump = MutableStateFlow<ChatJump?>(null)
    var jumpSerial = 0L
    val drafts = MutableStateFlow<Map<String, ComposerDraft>>(emptyMap())
    var draftStateChanged = false
    val libraryCopies = mutableMapOf<String, () -> Unit>()
    val librarySources = mutableMapOf<String, LibraryFileHandle>()
    val libraryImports = mutableMapOf<String, Int>()
    val deviceImports = mutableMapOf<String, kotlinx.coroutines.Job>()

    /** Only the copy registered by this process is recycled; URIs in imports or any draft references continue to be retained. */
    fun releaseUnusedLibraryCopies() {
        val referenced = _ui.value.attachments.map { it.uri }.toSet() +
            _ui.value.editing?.stashedDraft?.attachments?.map { it.uri }.orEmpty() +
            drafts.value.values.flatMap { it.attachments.map(PendingAttachment::uri) } + libraryImports.keys
        val unused = libraryCopies.keys.filter { it !in referenced }
        unused.forEach { uri ->
            librarySources.remove(uri)
            libraryCopies.remove(uri)?.let { runCatching { it() } }
        }
    }

    /** Add one each time a share is put into the current session; asynchronous operations rely on this to determine whether the draft has been replaced by a new share, or whether the user has only changed the text. */
    var sharedDraftSerial = 0L
    var pendingSharedFailures: List<AttachmentFailure> = emptyList()
    var pendingSharedOverLimit: Int = 0

    fun draftConversation(): String {
        draftStateChanged = true
        return _ui.value.conversationId ?: store.newConversation().also { id ->
            workspaceResolver?.setDraftProject(id, _ui.value.projectId)
            vm.bindPendingMainModel(id)
            _ui.update { it.copy(conversationId = id) }
            markCurrent(CurrentChat.Open(id))
        }
    }

    fun keepDraft() {
        draftStateChanged = true
        val ui = _ui.value
        val id = ui.conversationId ?: return
        val draft = ui.editing?.stashedDraft ?: run {
            val shared = ui.sharedDraft?.copy(text = ui.input)?.takeIf { it.text.isNotBlank() || it.attachments.isNotEmpty() }
            if (ui.sharedDraft != null) {
                if (shared == null) sharedDrafts?.clear(id)
                else sharedDrafts?.save(shared)
            }
            ui.draft().copy(sharedDraft = shared)
        }
        drafts.update { if (draft.hasContent) it + (id to draft) else it - id }
    }

    fun restoreDraft(ui: ChatUi): ChatUi {
        val id = ui.conversationId ?: return ui
        val draft = drafts.value[id] ?: return ui
        drafts.update { it - id }
        return draft.applyTo(ui)
    }

    fun updateDraft(id: String, change: (ComposerDraft) -> ComposerDraft) {
        if (id in _deleted.value) return
        if (_ui.value.conversationId == id) _ui.update { change(it.draft()).applyTo(it) }
        else drafts.update { saved ->
            val draft = change(saved[id] ?: ComposerDraft())
            if (draft.hasContent) saved + (id to draft) else saved - id
        }
    }

    /** Deleted (or in the process of deleting) conversations: The sidebar will no longer list them on the spot until the deletion is completed. */
    val _deleted = MutableStateFlow<Set<String>>(emptySet())

    /** Not yet deleted. */
    val deleting = mutableSetOf<String>()

    /** The result of the latest branch copy workspace (exceeding the upper limit, the target already has an inbox, etc.); the interface prompts [clearBranchCopy] to complete the adjustment. */
    val _branchCopy = MutableStateFlow<BranchCopyResult?>(null)
    val parked = mutableMapOf<String, Parked>()
    val parkedJobs = mutableMapOf<String, Job>()

    /** The position of the task being tracked in exchanges; -1 means none. */
    var liveIndex = -1
    var lingerJob: Job? = null

    /** The task being tracked is opened across the screen; once opened, picture-in-picture will be displayed until the end of the task (including the few seconds after completion). */
    var screenSeen = false

    /** The user has closed the small screen of the task being tracked (cleared when changing tasks, see [PipUi.closed]). */
    var pipClosed = false

    fun attachmentUri(attachment: SharedDraftAttachment): String? =
        runCatching { sharedDraftUri(attachment) }.getOrNull()?.takeIf { it.isNotEmpty() }

    fun sharedAttachments(draft: SharedDraft): List<PendingAttachment> = draft.attachments.mapNotNull { attachment ->
        attachmentUri(attachment)?.let { PendingAttachment(it, attachment.name, attachment.size, attachment.photo) }
    }

    /** The round that stopped: the statement was "in the process of being processed" on the timescale; it was written and it was written or not taken off. */
    fun withSummarizing(ex: Exchange, set: Set<String> = summarizing.value): Exchange {
        val st = ex.status as? ExchangeStatus.Cancelled ?: return ex
        val on = st.summary == null && ex.runId != null && ex.runId in set
        return if (st.summarizing == on) ex else ex.copy(status = st.copy(summarizing = on))
    }

    /** Whether the external items of the service (takeover progress, whether there is a screen, exported files) are the tasks of the dialogue on the screen at the moment: see who is displayed. */
    fun ownTask() = shownTask.value?.first == _ui.value.conversationId

    fun withNotes(ex: Exchange, notes: Map<String, RunNotes>): Exchange {
        val n = ex.runId?.let(notes::get) ?: return ex
        return ex.copy(memoryNotes = n.memoryNotes, usedMemory = n.usedMemory, skillNotes = n.skillNotes)
    }

    /**
     * Whether attachments can be added: You can add them at any time when you connect to the front desk (a sentence with attachments is sent as a new task, it doesn’t matter whether there is a task running);
     * When the front desk is not connected (only in test), the attachment will be opened directly with the new task. It can only be added when there is no task in this session.
     */
    fun canAttach(ui: ChatUi) = ui.attachEnabled && !ui.importing && (vm.deskFor(ui.conversationId) != null || ui.composer == ComposerMode.Idle)

    /**
     * When to give the small screen: the screen must be opened (the other fields will be calculated accordingly and used directly when the screen is opened). When the user closes the small screen of this task, only the small button is left.
     * It will no longer automatically expand (it will also not pop up when the takeover starts, the things you need to deal with are in the conversation card, and the small button will turn orange).
     */
    fun gated(p: PipUi) = when {
        !screenSeen -> p.copy(visible = false, expanded = false, closed = false)
        pipClosed -> p.copy(expanded = false, closed = true)
        else -> p.copy(closed = false)
    }

    /** The saved rounds of this conversation, together with the exported files of each round and the memory and skill tips at this moment. */
    fun saved(conversationId: String): List<Exchange> = saved(savedRecords(conversationId))

    /** Read the disk and parse the saved rounds of this conversation; it can be adjusted in the background thread (parsing the entire conversation JSON should not occupy the main thread). */
    fun savedRecords(conversationId: String): List<Pair<Turn, List<SharedFile>>> =
        runCatching { store.records(conversationId) }.getOrDefault(emptyList())

    /** Replace the read round with the entry on the screen, along with the memory notes and summary status at the moment; call in the main thread. */
    fun saved(records: List<Pair<Turn, List<SharedFile>>>): List<Exchange> =
        records.map { (t, files) -> withSummarizing(withNotes(fromTurn(t).copy(files = files), runNotes.value)) }

    /** The item id saved by this conversation; falls back to null when the item does not exist. */
    fun projectFor(conversationId: String?): String? =
        conversationId?.let { store.projectId(it) }?.takeIf { projectStore == null || projectStore.get(it) != null }

    /**
     * Tell the suspension capsule users what conversation ([CurrentChat]) they have at this point: the capsule's free card goes on instead of being guessed by who wrote the dialogue document at the end.
     * Failure to write will not affect the interface.
     */
    fun markCurrent(current: CurrentChat) {
        runCatching { store.setCurrent(current) }
    }

    /** The progress and results of a batch deletion; the sidebar is displayed at the bottom, prompting the completion of [clearDeleteBatch]. */
    val _deleteBatch = MutableStateFlow<DeleteBatch?>(null)

    fun busy() = _ui.value.composer != ComposerMode.Idle
}

/**
 * Conversations that were cut away during parallelism while the task is still running: the questions and answers (original words, standards, steps, documents) and whether the screen is opened or not are retained.
 * The background continues the update step according to the status of its own task, and switches back to the original state. Discarded at the end of the mission (that round is saved into the conversation by the service).
 */
internal class Parked(val exchange: Exchange, val screenSeen: Boolean, val pipClosed: Boolean = false)
