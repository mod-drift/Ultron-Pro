package com.wangzan101.ultronpro.chat.ui
import com.wangzan101.ultronpro.R
import com.wangzan101.ultronpro.i18n.tr
import com.wangzan101.ultronpro.chat.BranchCopyResult
import com.wangzan101.ultronpro.chat.BranchOrigin
import com.wangzan101.ultronpro.chat.RetryAttachmentResult
import com.wangzan101.ultronpro.chat.RetryAttachmentStatus
import com.wangzan101.ultronpro.cap.sandbox.AttachmentFailure
import com.wangzan101.ultronpro.cap.sandbox.AttachmentFailureReason
import com.wangzan101.ultronpro.core.agent.AttachmentLines
import com.wangzan101.ultronpro.core.agent.QuoteMessage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import com.wangzan101.ultronpro.core.agent.AttachedPage
import com.wangzan101.ultronpro.core.screen.user.UserScreenMessage

/** Branch from a certain round and ask again from a certain sentence. */
internal class ChatBranchOps(private val vm: ChatViewModel, private val session: ChatSession) {
    private val _ui = session._ui
    private val deleted get() = vm.deleted
    private val deleting = session.deleting
    private val _branchCopy = session._branchCopy
    private val store = vm.store
    private val activeConversations = vm.activeConversations
    private val clock = vm.clock
    private val branchWorkspace = vm.branchWorkspace
    private val branchTitle = vm.branchTitle
    private val io = vm.io

    /** This dialog on the screen cannot be separated at this moment: it has not been saved, there are tasks running or queued, it has been deleted or is being deleted, and the input box is busy. */
    private fun branchBlocked(): Boolean {
        val ui = _ui.value
        val id = ui.conversationId ?: return true
        // Branches take the historical sub-task number. They look at the taskboard when they're dispatched, and they look at the conversation when they're not on board.
        if (ui.deskTasks.any { it.inProgress } || id in vm.runningByShown.value) return true
        return id in activeConversations.value || id in deleted.value || id in deleting || session.busy()
    }

    /** The long presses the message that [key] can return the wheel when it can "beam here"; the menu shows that [branchFrom] uses the same judgment. */
    fun branchTurn(key: String): Int? = branchableTurn(_ui.value.exchanges, key, branchBlocked())

    /** The long message [key] can return the wheel when asked from here; the menu shows that [branchBefore] uses the same judgment. */
    fun retryTurn(key: String): Int? = retryableTurn(_ui.value.exchanges, key, branchBlocked())

    /** Clear the prompt for the last branch copy workspace. */
    fun clearBranchCopy() {
        _branchCopy.value = null
    }

    /**
     * Branch from the [throughTurn] round (from 0, including this round) of the current conversation: copy the round and title/webpage source, then copy the workspace inbox/, and switch to the new conversation after success.
     * Returns the new conversation number; [canBranchAt] is not established (there are tasks running or queued, being deleted, the input box is busy, the round is out of bounds, the round is not over yet) or null when the copy fails.
     * The results of workspace copying (exceeding the upper limit, etc.) are placed in [branchCopy] and are not regarded as failures.
     */
    suspend fun branchFrom(throughTurn: Int): String? =
        branchInto(throughTurn, afterTurn = true, allowed = ::canBranchAt)

    /**
     * From the current dialogue 's [turn] user message "Revisit": Copy the rotation before this round, return the new dialogue number and text to be prefilled, and do not automatically send.
     * The attachments/screens of the original message will not be brought into the input box. Use [BranchRetry.needsReattach] to tell the interface to prompt for re-adding.
     * If [canRetryAt] is not established (same as [branchFrom], plus it is empty for this round of users) or null when the copy fails.
     */
    suspend fun branchBefore(turn: Int): BranchRetry? {
        val exchanges = _ui.value.exchanges
        val raw = exchanges.getOrNull(turn)?.goal.orEmpty()
        fun attachmentPaths(text: String) = AttachmentLines.parse(QuoteMessage.words(AttachedPage.words(text))).files.map { it.first }
        val paths = attachmentPaths(raw).distinct()
        val historyPaths = exchanges.take(turn.coerceAtLeast(0)).flatMap { attachmentPaths(it.goal) }.filterNot { it in paths }.distinct()
        var copied = emptyList<RetryAttachmentResult>()
        val targetId = branchInto(turn, afterTurn = false, allowed = ::canRetryAt, retryPaths = paths + historyPaths) { copied = it } ?: return null
        val restored = copied.take(paths.size).filter { it.status == RetryAttachmentStatus.COPIED && it.sizeBytes != null }
        val attachments = restored.map {
            PendingAttachment("workspace:$targetId:${it.path}", it.path.substringAfterLast('/'), it.sizeBytes!!,
                workspaceConversationId = targetId, workspacePath = it.path)
        }
        val (accepted, _) = AttachTray.add(emptyList(), attachments)
        val failures = copied.filter { it.status != RetryAttachmentStatus.COPIED || it.sizeBytes == null } +
            restored.drop(accepted.size).map { it.copy(status = RetryAttachmentStatus.OVER_LIMIT) }
        val prefill = retryText(raw)
        session.updateDraft(targetId) {
            it.copy(input = prefill, attachments = accepted,
                rejected = if (_ui.value.conversationId == targetId) emptyList() else failures.map { failure ->
                    AttachmentFailure(failure.path.substringAfterLast('/'), AttachmentFailureReason.IO_ERROR)
                })
        }
        val screen = UserScreenMessage.parse(AttachmentMessage.parse(QuoteMessage.words(AttachedPage.words(raw))).words).hasScreen
        return BranchRetry(targetId, prefill, screen || failures.isNotEmpty(), failures, screenNeedsReattach = screen)
    }

    /**
     * [branchFrom] and [branchBefore] share: [allowed] creates a new dialogue when it is established, and copies it to the [turn] round (when [afterTurn] includes this round, otherwise it only goes before it),
     * Add a suffix to the title, write the branch source, copy the workspace inbox/, and then switch to a new conversation. Returns the new conversation number; if it is not allowed or the copy fails, it will be null and it will not be cut.
     */
    private suspend fun branchInto(
        turn: Int, afterTurn: Boolean, allowed: (List<Exchange>, Int, Boolean) -> Boolean,
        retryPaths: List<String>? = null, onRetryCopied: (List<RetryAttachmentResult>) -> Unit = {},
    ): String? {
        _branchCopy.value = null
        val ui = _ui.value
        val sourceId = ui.conversationId ?: return null
        if (!allowed(ui.exchanges, turn, branchBlocked())) return null
        val targetId = store.newConversation()
        val base = withContext(io) { store.title(sourceId) }?.takeIf { it.isNotBlank() }
            ?: ChatCopy.title(ui.exchanges).ifBlank { tr(R.string.chat_new) }
        val origin = BranchOrigin(sourceId, turn, afterTurn, at = clock())
        var missing = emptyList<String>()
        val created = withContext(io) {
            val title = branchTitle(base)
            val checkActive = { ensureActive() }
            val onMissing: (List<String>) -> Unit = { missing = it }
            if (afterTurn) store.branch(sourceId, targetId, turn, title, origin, checkActive, onMissing)
            else store.branchBefore(sourceId, targetId, turn, title, origin, checkActive, onMissing)
        }
        if (!created) return null
        val copy = if (!retryPaths.isNullOrEmpty()) {
            val failed = retryPaths.map { RetryAttachmentResult(it, RetryAttachmentStatus.FAILED) }
            val results = try {
                branchWorkspace?.copyInboxForRetry(sourceId, targetId, retryPaths) ?: failed
            } catch (e: CancellationException) { throw e } catch (e: Exception) { failed }
            onRetryCopied(if (results.map { it.path } == retryPaths) results else failed)
            null
        } else {
            try { branchWorkspace?.copyInbox(sourceId, targetId) } catch (e: CancellationException) { throw e } catch (e: Exception) { null }
        }
        _branchCopy.value = if (missing.isEmpty()) copy else (copy ?: BranchCopyResult(0)).copy(missingHistoryFiles = missing)
        if (_ui.value.conversationId == sourceId && !branchBlocked()) vm.chats.openConversation(targetId)
        return targetId
    }
}
