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
 * su on your mobile phone: Find it, ask it, and run processes through it. Only judge based on capabilities (finding the su file, running uid), not identifying what kind of root it is.
 * All methods will block (su may be opening the authorization box and waiting for the user), and will only be adjusted on the IO thread.
 */
object RootShell {
    /** Full path to su; null if not found. */
    fun su(): String? = SuProbe.find(System.getenv("PATH")) { runCatching { File(it).exists() }.getOrDefault(false) }

    /**
     * Ask su once: run `id` as [uid] (0 is root, 2000 is shell), wait at most [timeoutMs] (the authorization box will pop up for the first time, give the user time).
     * su is null not found.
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

    /** Start a su process; standard error goes to standard output (the su instructions are there when rejected). */
    fun start(args: List<String>): Process = ProcessBuilder(args).redirectErrorStream(true).start()

    /**
     * Read process output until a line of uid is read (return it), the stream ends (null: su exits without running the command), or [timeoutMs] is reached (throws java.util.concurrent.TimeoutException).
     * The process is terminated by the caller after timeout.
     */
    fun readUid(p: Process, timeoutMs: Long): Int? {
        val f = onDaemonThread(THREAD) {
            val r = p.inputStream.bufferedReader()
            generateSequence { runCatching { r.readLine() }.getOrNull() }.firstNotNullOfOrNull(SuProbe::uid)
        }
        return f.get(timeoutMs, TimeUnit.MILLISECONDS)
    }

    /** Read [stream] on another thread (up to [max] bytes, any more will be discarded). */
    fun collect(stream: InputStream, max: Int = 16 * 1024): CompletableFuture<String> = onDaemonThread(THREAD) {
        String(drainBounded(stream, max).first, Charsets.UTF_8)
    }

    private const val THREAD = "ultronpro-su"
}
