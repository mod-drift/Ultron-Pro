package com.wangzan101.ultronpro.task

import com.wangzan101.ultronpro.core.run.ChannelPeer
import com.wangzan101.ultronpro.core.run.MemoryRunStore
import com.wangzan101.ultronpro.core.run.RunId
import com.wangzan101.ultronpro.core.run.RunPhase
import com.wangzan101.ultronpro.core.run.RunStore
import com.wangzan101.ultronpro.core.run.StoredRun
import com.wangzan101.ultronpro.core.screen.uistate.AppWait

sealed interface StartResult<out R> {
    data class Started<R>(val run: R) : StartResult<R>
    /** Exceeded the upper limit of the total number of tasks, ranked [position] in the queue. */
    data class Queued<R>(val run: R, val position: Int) : StartResult<R>
    /** Registered channel messages will not be executed again, including messages re-delivered by the server after the process is restarted. */
    data object DuplicateChannelMessage : StartResult<Nothing>
    /** This queue item has been registered to run; no matter whether the run is interrupted, canceled or ended, it cannot be executed again. */
    data object DuplicateFollowUp : StartResult<Nothing>
    /** This conversation already has a task (running or queuing): it will not be accepted according to M1 rules, and the conversation will queue itself. */
    data object AlreadyRunningInConversation : StartResult<Nothing>
}

/**
 * Running tasks by conversation index, maximum number of tasks, mobile seats ([seats]) and global locks across tasks.
 * [limit] is just the upper limit of the total number (wide constant, see [TaskCapacity]). The number of tasks operating the mobile phone at the same time is limited by the seat, and chatting is not affected by it.
 * [create] creates a task object during registration; R is [TaskRun] in the product, and is replaced with a normal object in the test.
 */
class TaskCenter<R : Any>(
    private val limit: () -> ParallelLimit,
    private val conversationOf: (R) -> String,
    /** The unique number of the task (the notification button carries it); the numbers of the two tasks before and after the same conversation are different. */
    private val keyOf: (R) -> String,
    val store: RunStore = MemoryRunStore(),
    val resources: ResourceScheduler = ResourceScheduler(),
    /** The persistent queue of the next task in the same conversation; replaced by memory implementation in the test. */
    val followUps: FollowUpQueue = FollowUpQueue(),
    /** The key used for serialization of the same workspace; by default, they are isolated by conversation. After being passed to the workspace parser, conversations with the same project will be queued for serialization. */
    private val workspaceOf: (R) -> String = conversationOf,
    private val resolveWorkspace: (String) -> String = { it },
    /** The number of mobile phone seats, read each time; called in the lock of [PhoneSeats], must be cheap and do not use other locks. */
    seatCount: () -> Int = { 1 },
    private val create: (conversationId: String, goal: String) -> R,
) {
    private val running = mutableListOf<R>()
    private val queued = mutableListOf<R>()
    /** The quota for operating mobile phones at the same time is occupied according to the task number ([keyOf]); it will be released in [onEnded] when the task ends. */
    val seats = PhoneSeats(seatCount)
    /** The caller during migration continues to take resources from here, and the actual ownership belongs to [resources]. */
    val clipLock get() = resources.clipboard
    val takeoverQueue get() = resources.takeoverQueue

    /**
     * [epoch] is the persistent generation of the conversation at the moment when it is created/enqueued (retrieved from ConversationStore by the caller), and is saved together with the running ledger;
     * When a conversation is subsequently deleted, its generation number is incremented by one, and the final writeback of this run becomes expired and will not be written back again.
     */
    @Synchronized
    fun tryStart(conversationId: String, goal: String, queueInConversation: Boolean = false,
        channelPeer: ChannelPeer? = null, channelMessageId: String? = null,
        followUp: QueuedFollowUp? = null, epoch: Long = 0,
        triggerWindowKey: String? = null, triggerCondition: String? = null): StartResult<R> {
        if (channelMessageId != null) {
            val source = channelPeer?.withoutReplyReference()
            if (store.all().any {
                it.channelMessageId == channelMessageId && it.channelPeer?.withoutReplyReference() == source
            }) return StartResult.DuplicateChannelMessage
        }
        if (followUp != null && store.all().any { it.followUpId == followUp.id }) {
            followUps.remove(followUp.id)
            return StartResult.DuplicateFollowUp
        }
        val workspace = resolveWorkspace(conversationId)
        val sameConversation = byConversation(conversationId) != null
        if (sameConversation && !queueInConversation) {
            // Sending a dot and closing the task: Put it back in line in the same lock, and the caller knows that the next one is still in line
            followUp?.let { followUps.add(it) }
            return StartResult.AlreadyRunningInConversation
        }
        val sameWorkspaceActive = runs().any { workspaceOf(it) == workspace }
        val run = create(conversationId, goal)
        val record = StoredRun(RunId(keyOf(run)), conversationId, goal, RunPhase.Preparing,
            triggerWindowKey = triggerWindowKey, channelPeer = channelPeer, channelMessageId = channelMessageId,
            userText = triggerCondition, followUpId = followUp?.id, epoch = epoch)
        return if (!sameConversation && !sameWorkspaceActive && running.size < limit().max) {
            store.save(record)
            running += run
            StartResult.Started(run)
        } else {
            // The capacity queue also maintains a persistent queue item, which is removed when the real markRunning is removed; process death does not leave an unrecoverable gap.
            store.save(record.copy(phase = RunPhase.Queued))
            queued += run
            StartResult.Queued(run, queued.size)
        }
    }

    @Synchronized fun runs(): List<R> = running + queued
    @Synchronized fun running(): List<R> = running.toList()
    @Synchronized fun queued(): List<R> = queued.toList()
    @Synchronized fun isQueued(run: R): Boolean = queued.any { it === run }
    @Synchronized fun byConversation(id: String): R? = runs().firstOrNull { conversationOf(it) == id }
    @Synchronized fun byKey(key: String): R? = runs().firstOrNull { keyOf(it) == key }

    /**
     * Tasks that occupy or wait for the mobile phone seat (excluding [ignore]); those who only chat without touching the mobile phone are not counted.
     * The lock sequence is TaskCenter → [PhoneSeats], the seat side does not call back here.
     */
    @Synchronized fun phoneUsers(ignore: R? = null): List<R> {
        val keys = seats.holders().toSet() + seats.waiting()
        return runs().filter { it !== ignore && keyOf(it) in keys }
    }

    /**
     * The task [owner] wants to open [pkg] on his own screen: no one owns it, he owns it, or the occupied task no longer uses it ([stillUsed] is false,
     * For example, if the App itself is closed), it will occupy and return true; otherwise, if another task is in use, it will return false. Checking and accounting are in the same lock. Only one of them can succeed in opening the same app at the same time.
     */
    @Synchronized
    fun reserve(pkg: String, owner: String, stillUsed: () -> Boolean): Boolean {
        return resources.reserveApp(pkg, owner, { byKey(it) != null }, stillUsed)
    }

    /** Whether the task [owner] can occupy [pkg] at this moment (only check but not occupy, the rules are the same as [reserve]). */
    @Synchronized
    fun appFree(pkg: String, owner: String, stillUsed: () -> Boolean): Boolean =
        resources.appFree(pkg, owner, { byKey(it) != null }, stillUsed)

    /**
     * Task [owner] waits for other tasks to release [pkg], up to [timeoutMs] (see [ResourceScheduler.awaitApp]: wait for each other).
     * Hang and wait, do not take the lock here; click Run to start waiting for the task list at that moment.
     */
    suspend fun awaitApp(pkg: String, owner: String, timeoutMs: Long, free: suspend () -> Boolean): AppWait {
        val active = synchronized(this) { runs().map(keyOf).toSet() }
        return resources.awaitApp(pkg, owner, timeoutMs, { it in active }, free)
    }

    /** If it is still in the queue, it will be removed from the queue and return true (the caller records it as canceled); if it has started, it will return false and the task will be canceled by itself. */
    @Synchronized
    fun cancelIfQueued(run: R): Boolean {
        if (queued.none { it === run }) return false
        val record = store.get(RunId(keyOf(run)))
        record?.let { store.save(it.copy(phase = RunPhase.Ended)) }
        record?.followUpId?.let(followUps::remove)
        return queued.removeAll { it === run }
    }

    /** The task ends (or is canceled while queuing); returns the task that was released from the queue and should start running. */
    @Synchronized
    fun onEnded(run: R): List<R> {
        if (queued.removeAll { it === run }) return emptyList()
        running.removeAll { it === run }
        resources.releaseOwner(keyOf(run))
        seats.release(keyOf(run))
        val started = mutableListOf<R>()
        while (queued.isNotEmpty() && running.size < limit().max) {
            val index = queued.indexOfFirst { candidate ->
                val conv = conversationOf(candidate)
                val ws = workspaceOf(candidate)
                running.none { conversationOf(it) == conv || workspaceOf(it) == ws } &&
                    queued.takeWhile { it !== candidate }.none {
                        conversationOf(it) == conv || workspaceOf(it) == ws
                    }
            }
            if (index < 0) break
            val next = queued.removeAt(index)
            running += next
            store.get(RunId(keyOf(next)))?.let { store.save(it.copy(phase = RunPhase.Preparing)) }
            started += next
        }
        return started
    }

    @Synchronized fun markRunning(run: R) {
        val record = store.get(RunId(keyOf(run)))
        record?.let { store.save(it.copy(phase = RunPhase.Running, roundInProgress = true)) }
        // It was at this point that the protracted life cycle of the queue items was completed; the previous collapse was re-heated by the running books and reported interruptions.
        record?.followUpId?.let(followUps::remove)
    }

    /** The detailed record has been issued: the ledger only stores its number, and the event generation account can be read after the process is restarted. */
    @Synchronized fun markRecord(run: R, recordId: String) {
        store.get(RunId(keyOf(run)))?.let { store.save(it.copy(recordId = recordId)) }
    }

    @Synchronized fun markResult(run: R, reply: String?, deliveryId: String? = null, successful: Boolean? = null) {
        store.get(RunId(keyOf(run)))?.let { store.save(it.copy(phase = RunPhase.Aftercare, reply = reply,
            deliveryId = deliveryId, runSucceeded = successful)) }
    }

    @Synchronized fun markDelivered(run: R) {
        store.get(RunId(keyOf(run)))?.let { store.save(it.copy(phase = RunPhase.Ended, roundInProgress = false)) }
    }

    /**
     * The ending boundary received the original words of the user who can no longer inject the original Run: This conversation will return true if there is no task at the moment (the caller tries to start);
     * Also, write the persistent queue first, return false if the write is successful, and return true if the write fails, allowing the caller to retry persistence with concurrency protection.
     * Check and stay in the same lock, and [onEnded] will not be staggered.
     */
    @Synchronized fun deferOrStart(threadId: String, text: String, id: String, source: QueuedSource = QueuedSource.Fallback): Boolean {
        if (byConversation(threadId) == null) return true
        // The writing failure is also given to startFollowUp, which will stop the simultaneous distribution in the same lock and never report the unset item as already queued.
        return !followUps.add(QueuedFollowUp(id, threadId, text, System.currentTimeMillis(), source))
    }

    /** Before starting, make sure the queued items are persisted; claimed items already in the ledger do not need to be rewritten. */
    @Synchronized fun persistFollowUp(item: QueuedFollowUp): Boolean {
        if (store.all().any { it.followUpId == item.id }) {
            followUps.remove(item.id)
            return true
        }
        return followUps.containsId(item.id) || followUps.add(item)
    }

    /** The next item in this dialogue; only take one item, only when there is no task in the dialogue. */
    @Synchronized fun takeReady(conversationId: String? = null): List<QueuedFollowUp> {
        val started = store.all().mapNotNull { it.followUpId }.toSet()
        started.forEach(followUps::remove)
        return followUps.claimNext({ byConversation(it) == null }, conversationId) { it.id in started }
    }

    @Synchronized fun cancelFollowUp(id: String): Boolean = followUps.cancel(id) != null

}

/** Old name during migration, existing callers and tests can still be gradually moved to TaskCenter. */
typealias TaskRegistry<R> = TaskCenter<R>
