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

/** Shared Status: The interface state of the dialogue on the screen, each dialogue draft, ongoing tasks, ongoing conversations, and all the drafts and dialogue widgets you need to use. */
internal class ChatSession(private val vm: ChatViewModel) {
    private val store = vm.store
    private val shownTask = vm.shownTask
    private val runNotes = vm.runNotes
    private val summarizing = vm.summarizing
    private val sharedDrafts = vm.sharedDrafts
    private val sharedDraftUri = vm.sharedDraftUri
    private val projectStore = vm.projectStore
    private val workspaceResolver = vm.workspaceResolver

    /** The answer that has already been read aloud automatically; Do not read the same item repeatedly. */
    var autoReadKey: String? = null
    val _ui = MutableStateFlow(ChatUi())

    /** One-time redirects from search or file libraries; Scroll to the target and clear the chat page. */
    val _jump = MutableStateFlow<ChatJump?>(null)
    var jumpSerial = 0L
    val drafts = MutableStateFlow<Map<String, ComposerDraft>>(emptyMap())
    var draftStateChanged = false
    val libraryCopies = mutableMapOf<String, () -> Unit>()
    val librarySources = mutableMapOf<String, LibraryFileHandle>()
    val libraryImports = mutableMapOf<String, Int>()
    val deviceImports = mutableMapOf<String, kotlinx.coroutines.Job>()

    /** Only copies registered in this process are recovered; URIs in import or any draft references continue to be retained. */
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

    /** Add one each time you share and add it to the current session; Asynchronous operations use it to distinguish whether the draft was replaced by a new share or if the user only changed the text. */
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

    /** Deleted (or currently deleting) conversations: The sidebar will no longer be listed immediately until the deletion is complete. */
    val _deleted = MutableStateFlow<Set<String>>(emptySet())

    /** The ones that haven't been deleted yet. */
    val deleting = mutableSetOf<String>()

    /** Results of the most recent branch replication workspace (exceeding limit, target already inboxed, etc.); The interface prompts for full key [clearBranchCopy]. */
    val _branchCopy = MutableStateFlow<BranchCopyResult?>(null)
    val parked = mutableMapOf<String, Parked>()
    val parkedJobs = mutableMapOf<String, Job>()

    /** The location of the task being tracked in Exchanges; -1 means no. */
    var liveIndex = -1
    var lingerJob: Job? = null

    /** The task being tracked has been screened; Once activated, the picture within picture is displayed until the mission ends (including the few seconds left after completion). */
    var screenSeen = false

    /** The user has turned off the small screen of the task being tracked (clear it when switching tasks, see [PipUi.closed]). */
    var pipClosed = false

    fun attachmentUri(attachment: SharedDraftAttachment): String? =
        runCatching { sharedDraftUri(attachment) }.getOrNull()?.takeIf { it.isNotEmpty() }

    fun sharedAttachments(draft: SharedDraft): List<PendingAttachment> = draft.attachments.mapNotNull { attachment ->
        attachmentUri(attachment)?.let { PendingAttachment(it, attachment.name, attachment.size, attachment.photo) }
    }

    /** The stopped round: Explanation is still writing 'Organizing' on the timemark; If you write well, remove it if you can't. */
    fun withSummarizing(ex: Exchange, set: Set<String> = summarizing.value): Exchange {
        val st = ex.status as? ExchangeStatus.Cancelled ?: return ex
        val on = st.summary == null && ex.runId != null && ex.runId in set
        return if (st.summarizing == on) ex else ex.copy(status = st.copy(summarizing = on))
    }

    /** The services for external services (taking over progress, whether there is a screen, exporting files) are currently the tasks of the dialogue on the screen: see who is on display. */
    fun ownTask() = shownTask.value?.first == _ui.value.conversationId

    fun withNotes(ex: Exchange, notes: Map<String, RunNotes>): Exchange {
        val n = ex.runId?.let(notes::get) ?: return ex
        return ex.copy(memoryNotes = n.memoryNotes, usedMemory = n.usedMemory, skillNotes = n.skillNotes)
    }

    /**
     * Can attachments be added: Can be added anytime when receiving the front end (a line with attachments is assigned as a new task; whether or not the task is running);
     * If you haven't connected to the frontend (only in testing), attachments open directly with new tasks, and can only be added when there are no tasks running in this session.
     */
    fun canAttach(ui: ChatUi) = ui.attachEnabled && !ui.importing && (vm.deskFor(ui.conversationId) != null || ui.composer == ComposerMode.Idle)

    /**
     * When does the small screen appear: the screen must be turned on (other fields count as usual, used immediately at the moment the screen is activated). When users close the small screen for this task, only the small buttons remain,
     * It no longer expands automatically (it also doesn't pop up at the start of the takeover; tasks you need to handle are in the dialogue card, and the small buttons turn orange).
     */
    fun gated(p: PipUi) = when {
        !screenSeen -> p.copy(visible = false, expanded = false, closed = false)
        pipClosed -> p.copy(expanded = false, closed = true)
        else -> p.copy(closed = false)
    }

    /** The rounds saved from this dialogue, along with the exported files from each round and the current memories and skill prompts. */
    fun saved(conversationId: String): List<Exchange> = saved(savedRecords(conversationId))

    /** Read the disc and parse the rounds saved in this conversation; You can call it in the background thread (parsing the entire conversation JSON should not occupy the main thread). */
    fun savedRecords(conversationId: String): List<Pair<Turn, List<SharedFile>>> =
        runCatching { store.records(conversationId) }.getOrDefault(emptyList())

    /** Replace the reading cycle with the entry on the screen, accompanied by current memorization notes and summary status; Tune in the main thread. */
    fun saved(records: List<Pair<Turn, List<SharedFile>>>): List<Exchange> =
        records.map { (t, files) -> withSummarizing(withNotes(fromTurn(t).copy(files = files), runNotes.value)) }

    /** The project ID saved in this conversation; Falls back to null when the item does not exist. */
    fun projectFor(conversationId: String?): String? =
        conversationId?.let { store.projectId(it) }?.takeIf { projectStore == null || projectStore.get(it) != null }

    /**
     * Tell the user which conversation the Capsule is currently in ([CurrentChat]): the capsule's free card is used instead of guessing one by the last person in the conversation file.
     * Writing that can't be written doesn't affect the interface.
     */
    fun markCurrent(current: CurrentChat) {
        runCatching { store.setCurrent(current) }
    }

    /** Progress and results of batch deletions; The sidebar is displayed at the bottom, indicating the perfect key [clearDeleteBatch]. */
    val _deleteBatch = MutableStateFlow<DeleteBatch?>(null)

    fun busy() = _ui.value.composer != ComposerMode.Idle
}

/**
 * Dialogues that switch off during parallel or where tasks are still running: those Q&A (original words, standards, steps, files) and whether the screen has been turned on are all preserved.
 * The backend updates the steps according to its own task status, then switches back and reconnects as is. Discard at the end of the task (that round is saved by the service into the conversation).
 */
internal class Parked(val exchange: Exchange, val screenSeen: Boolean, val pipClosed: Boolean = false)
