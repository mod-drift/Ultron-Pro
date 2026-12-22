package com.wangzan101.ultronpro.core.run

/** Minimal persistence record of running status. After the operation is interrupted, you will only be notified and allowed to rerun, and will not resume running from the screen. */
data class StoredRun(
    val id: RunId,
    val threadId: String,
    val goal: String,
    val phase: RunPhase,
    val reply: String? = null,
    val deliveryId: String? = null,
    val roundInProgress: Boolean = false,
    val triggerWindowKey: String? = null,
    val runSucceeded: Boolean? = null,
    /** The reply address and inbound number of non-native tasks; old records will still be restored as local tasks by default. */
    val channelPeer: ChannelPeer? = null,
    val channelMessageId: String? = null,
    /** The original words of the conversation that are shown to others and recorded; the [goal] of the condition check run is the generated check target, and the original text of the conditions written by the user is stored here. */
    val userText: String? = null,
    /** The number of the persistent queue entry; this is used to prevent registered runs from being requeued for execution during recovery. */
    val followUpId: String? = null,
    /** The number of the detailed running record; after the process is interrupted, it will only be read to generate an account, and the tool call will not be replayed accordingly. */
    val recordId: String? = null,
    /**
     * Run the persistent generation of this conversation when it was created (enqueued) (see the epoch of the app module ConversationStore).
     * Each time a conversation is deleted, the generation number is increased by one. Check it when finishing and restoring the write-back: the deleted conversation will no longer be written back in the round of writing after the expiration date.
     * Old records do not have this item and are treated as 0 (conversations that have never been deleted are also 0).
     */
    val epoch: Long = 0,
)

interface RunStore {
    /**
     * Keep a record. All realizations are made according to the "take over" agreement (in [putTakingOver]): newly registered timed running (not yet in the account book with this number, with triggerWindowKey)
     * In the same write, replace the records that have not started in the same period ([neverStartedScheduled]), that is, the handover records left before dispatch and the old runs queued before restarting.
     * Two things are placed together: if killed midway, the ledger will either still have the old one (redistributed according to the queue during recovery), or it will be a new run, and there will not be no entries at all.
     */
    fun save(record: StoredRun)
    fun get(id: RunId): StoredRun?
    fun all(): List<StoredRun>

    /**
     * When the process is restarted or the task service is destroyed, interrupts are marked one by one, and the tool call cannot be run silently again. [live] contains the runs that are still running at the moment, so don’t move them.
     * The scheduled operation ([neverStartedScheduled]), which has not yet started, remains intact: it did nothing, and was handed over to the fixed side for re-issuance in the original time slot or for "failed".
     * Both opportunities (restarting the aftermath and destroying the task service) pass here, and the rules are only written here.
     */
    fun interruptUnfinished(live: Set<RunId> = emptySet()): List<StoredRun> {
        val interrupted = all().filter {
            it.phase != RunPhase.Ended && it.phase != RunPhase.Interrupted && it.id !in live && !it.neverStartedScheduled
        }
        interrupted.forEach { save(it.copy(phase = RunPhase.Interrupted)) }
        return interrupted
    }
}

/**
 * This time, the scheduled task was only queued and did not start execution. The process was recycled or restarted before it started.
 * It did nothing: it was not "interrupted" at the time of restart, without suggesting results to be confirmed, and was reissued by the fixed side in the same time frame.
 */
val StoredRun.neverStartedScheduled: Boolean
    get() = phase == RunPhase.Queued && triggerWindowKey != null

/**
 * The takeover convention of [RunStore.save]: [record] is a newly registered scheduled runtime, first remove the records that have not started in the same period, and then put [record].
 * The records that were replaced have done nothing and have no replies. They only occupy the ledger, so they are deleted directly. Each implementation calls it in its own write.
 */
fun MutableMap<RunId, StoredRun>.putTakingOver(record: StoredRun) {
    val key = record.triggerWindowKey
    if (key != null && record.id !in this) values.removeAll { it.triggerWindowKey == key && it.neverStartedScheduled }
    this[record.id] = record
}

class MemoryRunStore : RunStore {
    private val records = linkedMapOf<RunId, StoredRun>()
    @Synchronized override fun save(record: StoredRun) { records.putTakingOver(record) }
    @Synchronized override fun get(id: RunId): StoredRun? = records[id]
    @Synchronized override fun all(): List<StoredRun> = records.values.toList()
}
