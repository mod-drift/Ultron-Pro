package com.wangzan101.ultronpro.core.run

/** Minimum persistent record of running state. After interruption, only notify and allow restart; do not resume from the middle of the screen. */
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
    /** Reply addresses and inbound numbers for non-local tasks; Old records are restored as local tasks even when defaulted. */
    val channelPeer: ChannelPeer? = null,
    val channelMessageId: String? = null,
    /** Showing people and recording the original words of dialogue; The [goal] of the condition check run is the generated check target, which stores the original condition text written by the user. */
    val userText: String? = null,
    /** Number of persistent queue items; During recovery, this prevents registered runs from being re-queued for execution. */
    val followUpId: String? = null,
    /** Detailed operation record number; After the process is interrupted, it only reads the output and generates the instructions, without replaying the tool call accordingly. */
    val recordId: String? = null,
    /**
     * Run the persistent generation of this conversation when creating (teaming) (see epoch in the app module ConversationStore).
     * If a conversation is deleted once, add one generation to the next generation. When finishing or rewriting, check: the cycle written after running expires will not rewrite deleted conversations.
     * Old records do not have this item and treat it as 0 (conversations that have never been deleted are also 0).
     */
    val epoch: Long = 0,
)

interface RunStore {
    /**
     * Keep a record. All implementations follow the "takeover" convention (uniformly write [putTakingOver]): Scheduled execution of newly registered entries (this number is not yet in the ledger, with triggerWindowKey)
     * In the same write, records that have not yet started in the same time period ([neverStartedScheduled]) are replaced by handover records left before dispatch, or old runs queued before restart.
     * Two things were done together: if they were killed midway, the ledger would either be the old one (reassigned as queued when restored), or it was already running anew, so there wouldn't be none at all.
     */
    fun save(record: StoredRun)
    fun get(id: RunId): StoredRun?
    fun all(): List<StoredRun>

    /**
     * When processes restart or task services are destroyed, each interrupt is marked one by one; you cannot silently run the tool call again. [live] is still running at this moment, so don't touch them.
     * Scheduled runs that have not yet started ([neverStartedScheduled]) are not moved: it has done nothing and is handed over to the timing side to redistribute or indicate "failed to start" according to the original time slot.
     * Both timing (reboot and aftermath, quest service destruction) go through here; the rules are only listed here.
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
 * This time, the scheduled task just got queued and never started executing; the process was reclaimed or restarted before it even started.
 * It did nothing: rebooting does not count as a "interrupt," no result prompt to be confirmed, and the timer side reissues according to the original time slot.
 */
val StoredRun.neverStartedScheduled: Boolean
    get() = phase == RunPhase.Queued && triggerWindowKey != null

/**
 * [RunStore.save] takeover convention: [[record] is a newly registered scheduled run by first removing records that have not started in the same time period, then placing them in [record].
 * The replaced record shows nothing was done or responded to, only occupying the ledger, so it was simply removed. Each implementation calls it in its own write.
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
