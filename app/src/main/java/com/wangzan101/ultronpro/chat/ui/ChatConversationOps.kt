package com.wangzan101.ultronpro.chat.ui
import com.wangzan101.ultronpro.chat.CurrentChat
import com.wangzan101.ultronpro.chat.DeleteBatch
import com.wangzan101.ultronpro.chat.DeleteImpact
import com.wangzan101.ultronpro.chat.Project
import com.wangzan101.ultronpro.chat.ProjectDeleteImpact
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import com.wangzan101.ultronpro.settings.ui.models.refresh

/** Conversations and projects: Open, switch, create, jump, delete, archive, rename, pin. */
internal class ChatConversationOps(private val vm: ChatViewModel, private val session: ChatSession) {
    private val _ui = session._ui
    private val _jump = session._jump
    private var jumpSerial by session::jumpSerial
    private val drafts = session.drafts
    private var draftStateChanged by session::draftStateChanged
    private val deviceImports = session.deviceImports
    private val _deleted = session._deleted
    private val deleting = session.deleting
    private var liveIndex by session::liveIndex
    private var lingerJob by session::lingerJob
    private var screenSeen by session::screenSeen
    private var pipClosed by session::pipClosed
    private val _deleteBatch = session._deleteBatch
    private val scope = vm.scope
    private val actions = vm.actions
    private val store = vm.store
    private val activeConversations = vm.activeConversations
    private val clock = vm.clock
    private val deletionImpact = vm.deletionImpact
    private val removeConversation = vm.removeConversation
    private val sharedDrafts = vm.sharedDrafts
    private val projectStore = vm.projectStore
    private val projectDeletionImpact = vm.projectDeletionImpact
    private val removeProject = vm.removeProject
    private val workspaceResolver = vm.workspaceResolver

    /**
     * Switch to a dialogue (even if the quest is running): load its history; If it has a running task, let the service display that task and pick up its current state.
     */
    fun switchTo(requested: String) {
        // Sub-conversations are not shown to users: regardless of where the number comes from, it is replaced with the chat it belongs to
        val conversationId = store.shownConversation(requested)
        if (conversationId == _ui.value.conversationId || conversationId in deleting) return
        if (_ui.value.conversationId == null) vm.clearUnnumberedMainChoice()
        vm.drafting.cancelPendingSharedDraft()
        session.keepDraft()
        lingerJob?.cancel()
        if (conversationId != _ui.value.conversationId) vm.live.parkLive()
        val past = session.saved(conversationId)
        val exchanges = vm.desking?.withPendingReplies(conversationId, past) ?: past
        liveIndex = -1
        // Dialogues without tasks do not carry progress for taking over other tasks; Input content only restores the target conversation's own draft.
        _ui.update { session.restoreDraft(it.rebuildForConversation(conversationId = conversationId, exchanges = exchanges, projectId = session.projectFor(conversationId))) }
        vm.refreshMainModel()
        session.markCurrent(CurrentChat.Open(conversationId))
        if (conversationId !in activeConversations.value) { vm.live.unpark(conversationId); actions.drainFollowUps(conversationId); return }
        vm.live.follow(conversationId, vm.live.unpark(conversationId))
    }

    /**
     * Open a conversation and jump to the specified message. When already in this dialogue, only redirects are set, no reloading;
     * If it cannot be opened (for example, if a conversation is being deleted), the jump will not be retained. The caller can use [ChatUi.conversationId] to check if successful.
     */
    fun openConversationAt(requested: String, target: ChatTarget) {
        val id = store.shownConversation(requested)
        if (_ui.value.conversationId != id) openConversation(id)
        if (_ui.value.conversationId == id) _jump.value = ChatJump(id, target, ++jumpSerial)
    }

    /** Scroll to the target chat page and clear the request; When new requests come in the meantime, don't make mistakes. */
    fun consumeJump(jump: ChatJump) {
        _jump.update { if (it == jump) null else it }
    }

    /** Create a new project. */
    fun createProject(name: String): Result<Project>? = projectStore?.create(name)

    /** Rename the project. */
    fun renameProject(projectId: String, name: String): Result<Project>? = projectStore?.rename(projectId, name)

    fun projectDeleteImpact(projectId: String): ProjectDeleteImpact = projectDeletionImpact(projectId)

    /** Delete the project and all its member conversations and shared workspaces `p-<projectId>`. */
    fun deleteProject(projectId: String) {
        val members = store.projectConversationIds(projectId, activeConversations.value)
        val draftMembers = drafts.value.filterValues { it.projectId == projectId }.keys
        val openMember = _ui.value.conversationId?.takeIf {
            _ui.value.projectId == projectId || store.projectId(it) == projectId
        }
        val targets = (members + draftMembers + listOfNotNull(openMember)).distinct().filter { deleting.add(it) }
        targets.forEach { id ->
            drafts.update { it - id }
            sharedDrafts?.clear(id)
            workspaceResolver?.setDraftProject(id, null)
            _deleted.update { it + id }
            if (id == _ui.value.conversationId) startOver(id) else vm.live.unpark(id)
        }
        if (_ui.value.conversationId == null && _ui.value.projectId == projectId) {
            _ui.update { it.copy(projectId = null) }
        }
        session.releaseUnusedLibraryCopies()
        scope.launch {
            try {
                removeProject(projectId)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                _deleted.update { it - targets.toSet() }
            } finally {
                deleting.removeAll(targets.toSet())
            }
        }
    }

    /** Switch to a conversation; While the frontend conversation of a task sub-dialogue is still active, open the chat it belongs to. */
    fun openConversation(requested: String) {
        // The sub-chat used by ULTRON-PRO for a task is not shown to the user (notifications, mini-screens, old links may all point to it): open the chat it belongs to
        val id = store.shownConversation(requested)
        if (_ui.value.conversationId == id) return
        if (_ui.value.conversationId == null) vm.clearUnnumberedMainChoice()
        switchTo(id)
    }

    fun newConversation(projectId: String? = null) {
        if (_ui.value.conversationId == null) vm.clearUnnumberedMainChoice()
        val validProject = projectId?.takeIf { projectStore == null || projectStore.get(it) != null }
        vm.drafting.cancelPendingSharedDraft()
        session.keepDraft()
        // Other tasks might still be running: first assign a new dialogue number, so its status won't be treated as that dialogue
        lingerJob?.cancel()
        vm.live.parkLive()
        liveIndex = -1
        val fresh = store.newConversation()
        workspaceResolver?.setDraftProject(fresh, validProject)
        _ui.update { it.rebuildForConversation(conversationId = fresh, projectId = validProject) }
        vm.refreshMainModel()
        // Haven't spoken yet: The capsule contains a new dialogue card (number to be decided after being spoken, see begin)
        session.markCurrent(CurrentChat.Fresh)
    }

    /** On the screen, this conversation shows whether there is a task running or queuing at this moment. */
    fun currentRunning(): Boolean = _ui.value.conversationId?.let { it in activeConversations.value } == true

    /** What happens when deleting [id]: The sidebar confirmation popup clearly states that the task will be stopped and scheduled tasks deleted. */
    fun deleteImpact(id: String): DeleteImpact = deletionImpact(id)

    /**
     * Delete conversation [id] (user confirmed in sidebar): Remove from sidebar on the spot; If it's the dialogue on the screen, replace it with a new empty dialogue.
     * Stop tasks, delete scheduled tasks, and delete files in the background (see `ConversationDeleter`).
     */
    fun deleteConversation(id: String) {
        deleteConversations(listOf(id), report = false)
    }

    fun clearDeleteBatch() {
        _deleteBatch.value = null
    }

    /**
     * Users delete [ids] in the sidebar after multiple selections: remove them from the sidebar on the spot, then delete them one by one in the backend.
     * When deleting, [deleteBatch] shows how many entries there are, how many items were deleted, and how many failed entries were recorded; the sidebar displays progress and results accordingly.
     */
    fun deleteConversations(ids: Collection<String>) {
        deleteConversations(ids, report = true)
    }

    private fun deleteConversations(ids: Collection<String>, report: Boolean) {
        val targets = ids.filter { deleting.add(it) }
        if (targets.isEmpty()) return
        targets.forEach { id ->
            drafts.update { it - id }
            sharedDrafts?.clear(id)
            _deleted.update { it + id }
            vm.desking?.discardTextReplies(id)
            if (id == _ui.value.conversationId) startOver(id) else vm.live.unpark(id)
        }
        session.releaseUnusedLibraryCopies()
        if (report) _deleteBatch.value = DeleteBatch(targets.size, 0, 0)
        scope.launch {
            var done = 0
            var failed = 0
            // One cannot delete (such as storage, read/write failures, etc.) and does not block the rest; Finally, to be honest, I will say a few failures
            targets.forEach { id ->
                try {
                    deviceImports[id]?.join()
                    removeConversation(id)
                } catch (e: CancellationException) {
                    val unfinished = targets.drop(done).toSet()
                    deleting.removeAll(unfinished)
                    _deleted.update { it - unfinished }
                    throw e
                } catch (_: Exception) {
                    failed++
                    _deleted.update { it - id }
                }
                deleting -= id
                done++
                if (report) _deleteBatch.value = DeleteBatch(targets.size, done, failed)
            }
        }
    }

    /** Users rename the conversation [id] in the sidebar: replace it with [title] (remove both ends of the blank space; Empty ones remain unchanged). The title you have picked up afterward won't be overwritten again. */
    fun renameConversation(id: String, title: String) {
        if (id in _deleted.value) return
        runCatching { store.rename(id, title) }
    }

    /** Pinned or unpinned dialog in the sidebar [id]. */
    fun setPinned(id: String, pinned: Boolean) {
        if (id in _deleted.value) return
        runCatching { store.setPinned(id, pinned, clock()) }
    }

    /**
     * Archived dialogue in sidebar [id]: Collapse from list; content, workspace, and scheduled tasks remain unchanged.
     * When archiving the dialogue on the screen, first confirm that you can now switch dialogues, then switch to a new blank dialogue (keep the draft, unarchive and continue using it).
     * Conversations running or scheduled for tasks are not archived and return false.
     */
    fun archiveConversation(id: String): Boolean {
        if (id in _deleted.value || id in deleting) return false
        if (id in activeConversations.value) return false
        val current = _ui.value.conversationId == id
        if (current && session.busy()) return false
        val ok = runCatching { store.setArchived(id, true, clock()) }.getOrDefault(false)
        // Archive first, then switch: When switching to a new conversation, reread the sidebar; the original one is no longer in the list
        if (ok && current) newConversation()
        return ok
    }

    /** Cancel archived dialogue in the sidebar [id]; It returns to its original position (pinned to the top again). */
    fun unarchiveConversation(id: String) {
        if (id in _deleted.value) return
        runCatching { store.setArchived(id, false) }
    }

    /** Multiple Restore in Archive View: Unarchive one by one; Skip deleted ones. */
    fun unarchiveConversations(ids: Collection<String>) {
        ids.filter { it !in _deleted.value }.forEach { runCatching { store.setArchived(it, false) } }
    }

    /**
     * Archive after selecting multiple options in the normal sidebar [ids]: Skip drafts of the first round that are not saved, those currently running, deleted, and currently viewing
     * (The current dialogue archive needs to be replaced with a new one; do not quietly change it in the batch folder.) Return several actual archives.
     */
    fun archiveConversations(ids: Collection<String>): Int {
        val current = _ui.value.conversationId
        // This matches the sidebar's criteria for judging saved conversations; you can't just look at the ID: unsent drafts also have IDs.
        val savedIds = store.list(includeArchived = true).mapTo(mutableSetOf()) { it.id }
        return ids.count { id ->
            id in savedIds && id != current && id !in _deleted.value && id !in deleting && id !in activeConversations.value &&
                runCatching { store.setArchived(id, true, clock()) }.getOrDefault(false)
        }
    }

    /** The dialogue on the screen was deleted: no longer tasked with it, replaced with a new empty dialogue. */
    private fun startOver(id: String) {
        draftStateChanged = true
        vm.drafting.cancelPendingSharedDraft()
        vm.drafting.discardSharedDraft()
        lingerJob?.cancel()
        vm.live.unpark(id)
        liveIndex = -1
        screenSeen = false
        pipClosed = false
        val fresh = store.newConversation()
        _ui.update { it.rebuildForConversation(conversationId = fresh) }
        vm.refreshMainModel()
        // The screen switched to a new empty dialogue: the capsule no longer deleted
        session.markCurrent(CurrentChat.Fresh)
    }
}
