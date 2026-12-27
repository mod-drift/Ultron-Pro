package com.wangzan101.ultronpro.cap.phone.setup

import com.wangzan101.ultronpro.cap.drainBounded
import com.wangzan101.ultronpro.cap.onDaemonThread
import com.wangzan101.ultronpro.core.device.shell.SuAnswer
import com.wangzan101.ultronpro.core.device.shell.SuProbe
import java.io.File
import java.io.InputStream
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

/**
 * su on the phone: find it, ask it, run processes through it. It only judges by ability (finding su files, running UIDs), not recognizing which root it is.
 * All methods will be blocked (su may be popping up authorization boxes and other users), and only the IO thread is uplevel.
 */
object RootShell {
    /** The complete path of su; Not found for null. */
    fun su(): String? = SuProbe.find(System.getenv("PATH")) { runCatching { File(it).exists() }.getOrDefault(false) }

    /**
     * Ask su once: run [[[0] with [uid] (0 is root, 2000 is shell), and wait at most [timeoutMs] (the first time the authorization box pops up, so give the user some time).
     * SU not found as null.
     */
    fun ask(uid: Int, timeoutMs: Long): SuAnswer? {
        val su = su() ?: return null
        val args = if (uid == 0) SuProbe.rootArgs(su, "id") else SuProbe.shellArgs(su, "id")
        val p = runCatching { start(args) }.getOrElse { return SuAnswer.Denied }
        val out = collect(p.inputStream)
        val exited = p.waitFor(timeoutMs, TimeUnit.MILLISECONDS)
        if (!exited) p.destroyForcibly()
        val text = runCatching { out.get(1, TimeUnit.SECONDS) }.getOrDefault("")
        return SuProbe.answer(text, timedOut = !exited, expectUid = uid)
    }

    /** Start an su process; Standard error parallel standard output (instructions for su when rejected). */
    fun start(args: List<String>): Process = ProcessBuilder(args).redirectErrorStream(true).start()

    /**
     * Read process output until it reaches a line of uid (which returns it), stream ends (null:su exits without running the command), or to [timeoutMs] (throws java.util.concurrent.TimeoutException).
     * Timeout is terminated by the caller.
     */
    fun readUid(p: Process, timeoutMs: Long): Int? {
        val f = onDaemonThread(THREAD) {
            val r = p.inputStream.bufferedReader()
            generateSequence { runCatching { r.readLine() }.getOrNull() }.firstNotNullOfOrNull(SuProbe::uid)
        }
        return f.get(timeoutMs, TimeUnit.MILLISECONDS)
    }

    /** Read all [stream] on another thread (at most [max] bytes, discard any more). */
    fun collect(stream: InputStream, max: Int = 16 * 1024): CompletableFuture<String> = onDaemonThread(THREAD) {
        String(drainBounded(stream, max).first, Charsets.UTF_8)
    }

    private const val THREAD = "ultronpro-su"
}
