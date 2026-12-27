package com.wangzan101.ultronpro.frontdesk

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Write failure record for external entry. Failure is recorded by (caller, conversation, runId); Only the most recent 64 entries are retained, without recording the body or exception details.
 *
 * Semantics:
 * - When the send waits until its task ends, the failed run is reported directly by [Write.failed], and records with the same runId are cleared from the shared table.
 * - Send Task Fails After Waiting Timeout: The failure remains in the shared table. The next read receives any of the conversations, or the next send starts a new one
 *   Collect old runs before the run; whoever gets it first reports; The reader rejects the failed session and no longer treats a missed conversation as a success.
 * - Before starting a new send in the same conversation, claim and reject the old failed attempt, so that the old failure doesn't appear in the read until the new conversation succeeds.
 */
internal class DeskWriteFailures {
    private data class Failure(val caller: String, val conversation: String, val run: String)
    private val failures = MutableStateFlow<List<Failure>>(emptyList())

    /** A write task: [job] waits until it finishes; [failed] is its own failure flag (not affected by the shared table being claimed first by other calls). */
    class Write internal constructor(val job: Job, private val failedFlag: AtomicBoolean) {
        val failed: Boolean get() = failedFlag.get()
    }

    fun launch(scope: CoroutineScope, caller: String, conversation: String, run: String, block: suspend () -> Unit): Write {
        val failed = AtomicBoolean(false)
        val job = scope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                failed.set(true)
                failures.update { (it + Failure(caller, conversation, run)).takeLast(64) }
            }
        }
        return Write(job, failed)
    }

    /** Claim a failure record; [run] If null, claim any of the caller's entries in the conversation (in order recorded). */
    fun take(caller: String, conversation: String, run: String? = null): Boolean {
        var taken = false
        failures.update { current ->
            val index = current.indexOfFirst {
                it.caller == caller && it.conversation == conversation && (run == null || it.run == run)
            }
            if (index < 0) {
                taken = false
                current
            } else {
                taken = true
                current - current[index]
            }
        }
        return taken
    }

    fun changes(caller: String, conversation: String) =
        failures.filter { list -> list.any { it.caller == caller && it.conversation == conversation } }.map { }
}
