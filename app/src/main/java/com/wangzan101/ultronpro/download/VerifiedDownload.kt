package com.wangzan101.ultronpro.download

import com.wangzan101.ultronpro.about.DownloadPhase
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import kotlin.coroutines.coroutineContext

/**
 * A file in the task: Proceed to [target] in the order of [sources], and after each source, go through [verify] (size, summary, etc.) first,
 * If it doesn't pass, consider the source a failure. [size] is the number of bytes known in advance (listed in the list), used to calculate the progress of the entire task; Not sure if it is -1.
 */
data class DownloadFile(
    val target: File,
    val sources: List<String>,
    val verify: (File) -> Unit,
    val size: Long = -1,
)

/** Progress of a task. [totalBytes] -1 when unknown; [error] is the last failure reason for [DownloadPhase.Failed]. */
data class DownloadProgress(
    val phase: DownloadPhase,
    val doneBytes: Long,
    val totalBytes: Long,
    val error: Throwable? = null,
)

/**
 * A universal checksumable downloader, with App updates (`about/`) and offline voice packs ([`voice/`) shared as separate top-level packages.
 *
 * - One task follows a set of files in order; Each file is attempted in the order of its source; the entire group is not required to be downloaded from the same source.
 * - Each file is written up to '<Objective>.part', then renamed to the target only after the file is complete, and only after ** does it pass verification; Files that are already at the start and validated are skipped.
 * - Having the target file with its final name **does not equal ** has been verified: verification in progress, not yet deleted, or the last time it was interrupted.
 *   The caller (such as voice pack installation) can only use these files in [[start] `onComplete` or after re-verifying themselves.
 * - If all sources of a file fail (or `onComplete` fail), the entire task fails, and none of the target files for that task are retained,
 *   Including those skipped at the start because the validation has already passed. Cancel only clearing the file currently underneath; keep the verified files and skip them when retrying.
 * - Tasks are distinguished by key: the same key has only one task simultaneously; different keys do not cancel each other.
 * - If a process is killed and not fully installed, it is considered a failure; the user can retry. The download only starts when requested by the caller (user tap).
 */
class VerifiedDownload(
    private val http: OkHttpClient,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
) {
    private class Run(val files: List<DownloadFile>) {
        lateinit var job: Job
        @Volatile var call: Call? = null
        @Volatile var current: File? = null
        /** Reasons for mission failure; If the task is empty and does not complete properly, it will be canceled. */
        @Volatile var failure: Throwable? = null
        /** The bytes and total bytes of each file; The total bytes are first fetched [DownloadFile.size], the response length obtained during download, and updated when the actual length is obtained after downloading. */
        val done = LongArray(files.size)
        val sizes = LongArray(files.size) { files[it].size }
    }

    private val runs = mutableMapOf<String, Run>()
    /** The most recent task for each key; The new task with the same key only begins when it is completely finished (connection disconnected, half of the file cleared). */
    private val last = mutableMapOf<String, Job>()
    private val flows = mutableMapOf<String, MutableStateFlow<DownloadProgress>>()

    /**
     * Start downloading [files]; [key] There are already tasks that do nothing while running, returning false.
     * [client] is the [1]]] given when empty (using application proxy); After all passes are completed, first run [onComplete] (for example, move the file to the installation location),
     * It only counts as [DownloadPhase.Ready], and if it throws an error, it counts as failure.
     *
     * [prepare] Run in the task before the first file is added (for example, creating an empty target directory in a background thread), throwing an error counts as failure.
     * [onEnd] Adjust once after the mission is completely completed, regardless of success, failure, cancellation, or whether the scope was canceled before the mission starts;
     * It becomes final before progress, and the caller cleans up their own stuff inside (abandoning staging, releasing locks). It shouldn't have thrown it wrong; if it did, it would just swallow it.
     */
    @Synchronized
    fun start(
        key: String,
        files: List<DownloadFile>,
        client: OkHttpClient? = null,
        prepare: suspend () -> Unit = {},
        onEnd: () -> Unit = {},
        onComplete: suspend () -> Unit = {},
    ): Boolean {
        require(files.isNotEmpty()) { "nothing to download" }
        require(files.all { it.sources.isNotEmpty() }) { "no download source" }
        if (key in runs) return false
        val run = Run(files)
        val previous = last[key]
        runs[key] = run
        flow(key).value = progress(run, DownloadPhase.Downloading)
        val job = scope.launch(start = CoroutineStart.LAZY) {
            previous?.join()
            try {
                prepare()
                download(key, run, client ?: http)
                onComplete()
            } catch (e: Throwable) {
                // True cancellation (the task itself is no longer running) is treated as canceled; Everything else is considered a failure, including Error,
                // and CancellationExceptions (such as timeouts) that appear in verify/onComplete while the task is still running.
                if (e is CancellationException && !isActive) throw e
                run.failure = e
                files.forEach { it.target.delete() }
                // Memory exhaustion causes VM errors to be thrown after cleanup, not as a normal failure and swallowed; Other failures are only recorded in the progress.
                if (e is VirtualMachineError) throw e
            }
        }
        run.job = job
        last[key] = job
        // Wrap up in the completion callback: If the scope is canceled before the task starts, the task body will not execute a single line and must release the key.
        job.invokeOnCompletion { cause ->
            try {
                runCatching(onEnd)
            } finally {
                finish(key, run, cause)
            }
        }
        job.start()
        return true
    }

    @Synchronized
    private fun finish(key: String, run: Run, cause: Throwable?) {
        if (last[key] === run.job) last.remove(key)
        // When stopped by [cancel], the IDLE has already been removed and sent out.
        if (runs[key] !== run) return
        runs.remove(key)
        val failure = run.failure
        flow(key).value = when {
            failure != null -> progress(run, DownloadPhase.Failed, failure)
            cause == null -> progress(run, DownloadPhase.Ready)
            else -> DownloadProgress(DownloadPhase.Idle, 0, -1)
        }
    }

    @Synchronized
    fun progress(key: String): StateFlow<DownloadProgress> = flow(key).asStateFlow()

    /**
     * Waiting for the most recent [key] task to be completely completed (including [[[[2] disconnecting afterwards, clearing half files, and `onComplete` finishing); If not, return immediately.
     * The caller uses it to clean up their own stuff after the task ends (such as staging voice packs), not just the progress: canceling immediately reverts to Idle, and the task may not stop yet.
     */
    suspend fun join(key: String) {
        val job = synchronized(this) { last[key] }
        job?.join()
    }

    /** Stop the [key] task: Cut off the connection without waiting for the section to finish; Delete the half-section of the file below, and the progress will return to [DownloadPhase.Idle]. */
    @Synchronized
    fun cancel(key: String) {
        val run = runs.remove(key) ?: return
        run.job.cancel()
        run.call?.cancel()
        run.call = null
        run.current?.let { File(it.path + PART).delete() }
        flow(key).value = DownloadProgress(DownloadPhase.Idle, 0, -1)
    }

    private suspend fun download(key: String, run: Run, client: OkHttpClient) {
        for ((index, file) in run.files.withIndex()) {
            coroutineContext.ensureActive()
            if (alreadyVerified(file)) {
                update(key, run) { run.sizes[index] = file.target.length(); run.done[index] = run.sizes[index] }
                continue
            }
            run.current = file.target
            var failure: Exception? = null
            for (url in file.sources) {
                coroutineContext.ensureActive()
                // When changing sources, this file is counted from the beginning.
                update(key, run) { run.done[index] = 0; run.sizes[index] = file.size }
                try {
                    fetch(client, url, file.target, onCall = { next ->
                        synchronized(this) {
                            if (runs[key] === run && run.job.isActive) run.call = next else next.cancel()
                        }
                    }) { done, size ->
                        update(key, run) {
                            run.done[index] = done
                            if (file.size < 0) run.sizes[index] = size
                        }
                    }
                    coroutineContext.ensureActive()
                    file.verify(file.target)
                    coroutineContext.ensureActive()
                    failure = null
                    break
                } catch (e: CancellationException) {
                    file.target.delete()
                    throw e
                } catch (e: Exception) {
                    // Connection exceptions caused by cancellation cannot trigger the next source.
                    file.target.delete()
                    coroutineContext.ensureActive()
                    failure = e
                }
            }
            failure?.let { throw it }
            update(key, run) { run.sizes[index] = file.target.length(); run.done[index] = run.sizes[index] }
        }
        run.current = null
    }

    private fun alreadyVerified(file: DownloadFile): Boolean {
        if (!file.target.isFile) return false
        return try {
            file.verify(file.target)
            true
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            file.target.delete()
            false
        }
    }

    /** Only change the progress of the task that is still running; Late callbacks that have been canceled or replaced do not override the new state. */
    private inline fun update(key: String, run: Run, change: () -> Unit) {
        synchronized(this) {
            if (runs[key] !== run) return
            change()
            flow(key).value = progress(run, DownloadPhase.Downloading)
        }
    }

    private fun progress(run: Run, phase: DownloadPhase, error: Throwable? = null) = DownloadProgress(
        phase,
        run.done.sum(),
        if (run.sizes.any { it < 0 }) -1 else run.sizes.sum(),
        error,
    )

    private fun flow(key: String) = flows.getOrPut(key) { MutableStateFlow(DownloadProgress(DownloadPhase.Idle, 0, -1)) }

    companion object {
        private const val PART = ".part"

        /** Move [url] down to [file]: report progress while downloading (already downloaded, total, unknown total -1); If it's not 2xx or incomplete, throw the wrong file, and don't leave the target file. */
        suspend fun fetch(http: OkHttpClient, url: String, file: File, onCall: (Call) -> Unit = {}, progress: (Long, Long) -> Unit) {
            val part = File(file.path + PART)
            try {
                val call = http.newCall(Request.Builder().url(url).build())
                onCall(call)
                coroutineContext.ensureActive()
                call.execute().use { resp ->
                    if (!resp.isSuccessful) throw IOException("HTTP ${resp.code}")
                    val body = resp.body ?: throw IOException("empty body")
                    val size = body.contentLength()
                    var done = 0L
                    progress(0, size)
                    body.byteStream().use { input ->
                        part.outputStream().use { out ->
                            val buf = ByteArray(64 * 1024)
                            while (true) {
                                coroutineContext.ensureActive()
                                val n = input.read(buf)
                                if (n < 0) break
                                out.write(buf, 0, n)
                                done += n
                                progress(done, size)
                            }
                        }
                    }
                    if (size >= 0 && done != size) throw IOException("incomplete download")
                }
                coroutineContext.ensureActive()
                if (!part.renameTo(file)) throw IOException("cannot move download")
            } finally {
                part.delete()
            }
        }
    }
}
