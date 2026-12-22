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
 * Write failure records for external entries. Failure is recorded by (caller, conversation, runId); only the last 64 numbers are retained, and the text and exception details are not recorded.
 *
 * Semantics:
 * - send waits until its own task ends: the failed run is directly reported by [Write.failed], and the record with the same runId is cleared from the shared table.
 * - send waits for a timeout before the task fails: failure remains in the shared table. The next read will retrieve any message from the conversation, or the next send will start a new one.
 * Receive the old run before running, and whoever gets it first will report; the reader will reject it if it fails, and no longer regard a conversation that is not saved in one round as a successful save.
 * - Before starting a new send of the same conversation, collect the old failure and reject it to prevent the old failure from appearing in the read after the new conversation succeeds.
 */
internal class DeskWriteFailures {
    private data class Failure(val caller: String, val conversation: String, val run: String)
    private val failures = MutableStateFlow<List<Failure>>(emptyList())

    /** Write-once task: [job] waits for it to end, [failed] is its own failure mark (not affected by the shared table being claimed first by other calls). */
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

    /** Get a failure record; when [run] is null, get any record of the caller in the conversation (in order of records). */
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
