package com.wangzan101.ultronpro.cap.root

import android.os.SystemClock
import android.util.Base64
import com.wangzan101.ultronpro.cap.drainBounded
import com.wangzan101.ultronpro.cap.onDaemonThread
import com.wangzan101.ultronpro.core.cap.root.RootCommandClass
import com.wangzan101.ultronpro.core.cap.root.RootPort
import com.wangzan101.ultronpro.core.cap.root.RootRun
import com.wangzan101.ultronpro.core.device.shell.RootCommandSession
import com.wangzan101.ultronpro.core.device.shell.SuAnswer
import com.wangzan101.ultronpro.core.device.shell.SuProbe
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import java.io.InputStream
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

/**
 * Agent root command: run as root `su -c`, with standard output and standard error collected separately (each up to 1 MB), until the time limit ends.
 * The command is first set to base64, then unpacked in the root sh and handed over to `sh -c`: the outer line is always valid sh, and the quotes and line breaks in the command arrive as is,
 * Incorrect commands are reported by the inner layer sh, which can be separated from "su rejected" (the outer layer first marks a line; if the flag is missing, it means su did not run).
 * The root side independently supervises the command process group. Disable standard input when the app reaches a timeout or cancellation, notifying the root side to terminate the process group.
 * [allowed] Recheck before each execution: When the task is mounted on a port, the user closes the settings, and subsequent calls cannot start su again.
 * [su] Provides the full path of su (not found as null); When su does not run this command, it is reported by [refused] (null means su is gone). The settings side records and disables this item.
 */
class RootCommands(
    private val su: () -> String?,
    private val allowed: () -> Boolean,
    private val refused: (SuAnswer?) -> Unit,
) : RootPort {
    override suspend fun run(command: String, timeoutMs: Long): RootRun = runInterruptible(Dispatchers.IO) {
        // Settings can also be changed while the task is running; Ports are only assembly results, not long-term valid authorization credentials
        if (!allowed()) return@runInterruptible RootRun.Denied
        val su = su() ?: return@runInterruptible RootRun.Unavailable.also { refused(null) }
        val started = SystemClock.elapsedRealtime()
        val p = runCatching { ProcessBuilder(SuProbe.rootArgs(su, script(command))).start() }
            .getOrElse { return@runInterruptible RootRun.Denied.also { refused(SuAnswer.Denied) } }
        val out = onDaemonThread(THREAD) { drain(p.inputStream) }
        val err = onDaemonThread(THREAD) { drain(p.errorStream) }
        val exited = try {
            p.waitFor(timeoutMs, TimeUnit.MILLISECONDS)
        } finally {
            stop(p)
        }
        val duration = SystemClock.elapsedRealtime() - started
        val (stdout, outDropped) = awaitOutput(out)
        val (stderr, errDropped) = awaitOutput(err)
        if (!stdout.startsWith(MARK)) {
            // The mark hasn't even been typed: su hasn't run this command
            val a = if (!exited) SuAnswer.NoAnswer else SuAnswer.Denied
            refused(a)
            return@runInterruptible if (a == SuAnswer.NoAnswer) RootRun.NoAnswer else RootRun.Denied
        }
        val exit = if (exited) p.exitValue() else -1
        RootRun.Done(exit, !exited, stdout.removePrefix(MARK).removePrefix("\n"), stderr, outDropped + errDropped, duration)
    }

    private fun stop(p: Process) {
        // Even if su is the daemon's client, closing the pipeline will notify the root side that actually executes the command.
        runCatching { p.outputStream.close() }
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(STOP_GRACE_MS)
        var interrupted = false
        try {
            while (p.isAlive) {
                val remaining = deadline - System.nanoTime()
                if (remaining <= 0) {
                    p.destroyForcibly()
                    return
                }
                try {
                    if (p.waitFor(remaining, TimeUnit.NANOSECONDS)) return
                } catch (_: InterruptedException) {
                    // Give the supervisor script time to process the EOF, avoiding killing su before it starts monitoring.
                    interrupted = true
                }
            }
        } finally {
            if (interrupted) Thread.currentThread().interrupt()
        }
    }

    private fun script(command: String): String {
        val b64 = Base64.encodeToString(command.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
        val path = if (RootCommandClass.classify(command) == RootCommandClass.Kind.ReadOnly) {
            "export PATH=${RootCommandClass.SYSTEM_COMMAND_PATH}; "
        } else ""
        return path + "echo $MARK; c=\"\$(echo $b64 | base64 -d)\"; " +
            RootCommandSession.androidScript
    }

    private fun awaitOutput(output: CompletableFuture<Pair<String, Long>>): Pair<String, Long> = try {
        output.get(2, TimeUnit.SECONDS)
    } catch (e: InterruptedException) {
        throw e
    } catch (_: Exception) {
        "" to 0L
    }

    /** After reading a stream, you can keep at most [MAX_BYTES], and count and discard the more. */
    private fun drain(stream: InputStream): Pair<String, Long> =
        drainBounded(stream, MAX_BYTES).let { (kept, dropped) -> String(kept, Charsets.UTF_8) to dropped }

    private companion object {
        const val MARK = "__ultronpro_root_ok__"
        const val MAX_BYTES = 1 shl 20
        const val STOP_GRACE_MS = 2_000L
        const val THREAD = "ultronpro-root"
    }
}
