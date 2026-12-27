package com.wangzan101.ultronpro.frontdesk

import com.wangzan101.ultronpro.chat.ConversationStore
import kotlinx.coroutines.Job
import java.util.concurrent.ConcurrentHashMap

/** There was no dialogue file before the first round of responses was placed. Waiting timeout does not cancel background tasks; tracking until the task is truly finished. */
internal class PendingDeskReplies(private val store: ConversationStore) {
    private val counts = ConcurrentHashMap<Pair<String, Long>, Int>()

    fun track(id: String, epoch: Long, job: Job) {
        val key = id to epoch
        counts.compute(key) { _, n -> (n ?: 0) + 1 }
        job.invokeOnCompletion {
            counts.computeIfPresent(key) { _, n -> if (n == 1) null else n - 1 }
        }
    }

    fun replying(id: String): Boolean = counts.containsKey(id to store.epoch(id))

    // Start by reviewing ongoing tasks, then check documents to avoid missing items when the transaction is completed and completed between two checks.
    fun available(id: String): Boolean = replying(id) || store.exists(id)
}
