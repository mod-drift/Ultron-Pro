package com.wangzan101.ultronpro.frontdesk

import com.wangzan101.ultronpro.chat.ConversationStore
import kotlinx.coroutines.Job
import java.util.concurrent.ConcurrentHashMap

/** There is no dialogue file before the first round of reply is placed. Waiting for a timeout will not cancel the background task, and the real end of the task will be tracked. */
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

    // Check the ongoing tasks before checking the documents to avoid dropping the discs between the two inspection sessions and leaving them behind at the end.
    fun available(id: String): Boolean = replying(id) || store.exists(id)
}
