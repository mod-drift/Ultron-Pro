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

/** Conversations and projects: open, switch, create, jump, delete, archive, rename, pin. */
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
     * Switch to a certain conversation (you can switch even if the task is running): load its history; if it has a task running, let the service display that task and connect its current status.
     */
    fun switchTo(requested: String) {
        // The sub-dialogue does not show the user: the one that it belongs to, regardless of the number from the place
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
        // The dialogue without mandates and the process of taking over tasks; input only resumes the dialogue on targets in its own draft.
        _ui.update { session.restoreDraft(it.rebuildForConversation(conversationId = conversationId, exchanges = exchanges, projectId = session.projectFor(conversationId))) }
        vm.refreshMainModel()
        session.markCurrent(CurrentChat.Open(conversationId))
        if (conversationId !in activeConversations.value) { vm.live.unpark(conversationId); actions.drainFollowUps(conversationId); return }
        vm.live.follow(conversationId, vm.live.unpark(conversationId))
    }

    /**
     * Open a conversation and jump to the specified message. When already in this conversation, only jump will be set and no reload will be performed;
     * When it cannot be opened (for example, the conversation is being deleted), the jump will not be left. The caller can use [ChatUi.conversationId] to determine whether it is successful.
     */
    fun openConversationAt(requested: String, target: ChatTarget) {
        val id = store.shownConversation(requested)
        if (_ui.value.conversationId != id) openConversation(id)
        if (_ui.value.conversationId == id) _jump.value = ChatJump(id, target, ++jumpSerial)
    }

    /** Clear the request after the chat page scrolls to the target; do not clear it by mistake when a new request comes during the period. */
    fun consumeJump(jump: ChatJump) {
        _jump.update { if (it == jump) null else it }
    }

    /** Create a new project. */
    fun createProject(name: String): Result<Project>? = projectStore?.create(name)

    /** Rename the project. */
    fun renameProject(projectId: String, name: String): Result<Project>? = projectStore?.rename(projectId, name)

    fun projectDeleteImpact(projectId: String): ProjectDeleteImpact = projectDeletionImpact(projectId)

    /** Delete the project and all its member conversations and shared workspace `p-<projectId>`. */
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

    /** Switch to a certain conversation; while the foreground conversation of the task sub-conversation is still there, open the chat to which it belongs. */
    fun openConversation(requested: String) {
        // The sub-conversation used by ULTRON-PRO to do one thing is not shown to the user (notifications, small screens, and old links may point to it): open the chat to which it belongs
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
        // Other tasks may still be running: first give a new dialogue number, and its status will not be considered as such
        lingerJob?.cancel()
        vm.live.parkLive()
        liveIndex = -1
        val fresh = store.newConversation()
        workspaceResolver?.setDraftProject(fresh, validProject)
        _ui.update { it.rebuildForConversation(conversationId = fresh, projectId = validProject) }
        vm.refreshMainModel()
        // I haven't said a word yet: a new conversation card on the capsule
        session.markCurrent(CurrentChat.Fresh)
    }

    /** Check whether there are any tasks running or queued for this conversation on the screen at the moment. */
    fun currentRunning(): Boolean = _ui.value.conversationId?.let { it in activeConversations.value } == true

    /** What will happen if you delete [id]: The confirmation pop-up window in the sidebar will indicate that the task will be stopped and the scheduled task will be deleted. */
    fun deleteImpact(id: String): DeleteImpact = deletionImpact(id)

    /**
     * Delete conversation [id] (confirmed by the user in the sidebar): Remove it from the sidebar on the spot; the conversation on the screen will be replaced with a new empty conversation.
     * Stop tasks, delete scheduled tasks, and delete files in the background (see `ConversationDeleter`).
     */
    fun deleteConversation(id: String) {
        deleteConversations(listOf(id), report = false)
    }

    fun clearDeleteBatch() {
        _deleteBatch.value = null
    }

    /**
     * The user deletes [ids] at once after multiple selections in the sidebar: remove them from the sidebar on the spot, and then delete them one by one in the background.
     * When deleting, [deleteBatch] says how many items there are in total, how many items have been deleted, and how many items have failed. The sidebar displays the progress and results accordingly.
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
            // One item cannot be deleted (storage read and write failure, etc.) does not block the following ones; finally, tell the truth about the several failures.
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

    /** The user renames the conversation [id] in the sidebar: replace it with [title] (remove the blank spaces at both ends; do not change the empty ones). The title created later will not cover it up again. */
    fun renameConversation(id: String, title: String) {
        if (id in _deleted.value) return
        runCatching { store.rename(id, title) }
    }

    /** Pin or unpin conversation [id] in the sidebar. */
    fun setPinned(id: String, pinned: Boolean) {
        if (id in _deleted.value) return
        runCatching { store.setPinned(id, pinned, clock()) }
    }

    /**
     * Archive conversation [id] in the sidebar: retracted from the list, the content, workspace, and scheduled tasks will not move.
     * When the conversation on the screen is archived, first confirm that the conversation can be changed now, and then change it to a new empty conversation (keep the draft and continue using it after canceling the archive).
     * Conversations with running or scheduled tasks are not archived and return false.
     */
    fun archiveConversation(id: String): Boolean {
        if (id in _deleted.value || id in deleting) return false
        if (id in activeConversations.value) return false
        val current = _ui.value.conversationId == id
        if (current && session.busy()) return false
        val ok = runCatching { store.setArchived(id, true, clock()) }.getOrDefault(false)
        //Archive first and then change: When switching to a new conversation, the sidebar is reread, and the original one is no longer in the list.
        if (ok && current) newConversation()
        return ok
    }

    /** Unarchive the conversation [id] in the sidebar; it returns to its original position (the top one returns to the top). */
    fun unarchiveConversation(id: String) {
        if (id in _deleted.value) return
        runCatching { store.setArchived(id, false) }
    }

    /** Multi-select recovery in the archive view: unarchive one by one; skip the deleted ones. */
    fun unarchiveConversations(ids: Collection<String>) {
        ids.filter { it !in _deleted.value }.forEach { runCatching { store.setArchived(it, false) } }
    }

    /**
     * Archive after multiple selections in the normal sidebar [ids]: unsaved first-round drafts, running ones, deleted ones, skipped ones currently being viewed
     * (The current conversation archive needs to be replaced with a new conversation, and it is not changed quietly in batches). Return actual archived several.
     */
    fun archiveConversations(ids: Collection<String>): Int {
        val current = _ui.value.conversationId
        // Consistent with the basis for judging saved conversations in the sidebar, you cannot just look at the ID: unsent drafts also have IDs.
        val savedIds = store.list(includeArchived = true).mapTo(mutableSetOf()) { it.id }
        return ids.count { id ->
            id in savedIds && id != current && id !in _deleted.value && id !in deleting && id !in activeConversations.value &&
                runCatching { store.setArchived(id, true, clock()) }.getOrDefault(false)
        }
    }

    /** The dialogue on the screen has been deleted: it no longer has its task, and is replaced by a new empty dialogue. */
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
        // The screen is replaced with a new empty conversation: the one that the capsules will not be deleted
        session.markCurrent(CurrentChat.Fresh)
    }
}
