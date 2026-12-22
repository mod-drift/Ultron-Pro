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
 * root command: Runs with `su -c`, standard output, standard error split (maximum 1 MB each) through the end of the time limit.
 * The command is to create a base64 and untie it to `sh -c` in root: The line on the outer layer is always a valid sh, and the quotation marks in the command arrive as well as the line changes
 * The error command is reported by the sh in the inner layer and is separated by "su rejected" (the outer layer is marked with a line, and without a mark su is not running).
 * The Root side independently supervises the command process group. When the App reaches the time limit or is canceled, it closes the standard input and notifies the Root side to end the process group.
 * [allowed] Recheck before each execution: when the task is installed with a port, the user turns off the settings, and subsequent calls cannot start su.
 * [su] gives the full path of su (null if not found); when su does not run this command, it is reported by [refused] (null means su is no longer available), and the setting side records and turns off this item.
 */
class RootCommands(
    private val su: () -> String?,
    private val allowed: () -> Boolean,
    private val refused: (SuAnswer?) -> Unit,
) : RootPort {
    override suspend fun run(command: String, timeoutMs: Long): RootRun = runInterruptible(Dispatchers.IO) {
        // Settings can be changed during the operation; ports are assembly results and not valid valid valid authorization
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
            // The tag didn't come out: su didn't run the order
            val a = if (!exited) SuAnswer.NoAnswer else SuAnswer.Denied
            refused(a)
            return@runInterruptible if (a == SuAnswer.NoAnswer) RootRun.NoAnswer else RootRun.Denied
        }
        val exit = if (exited) p.exitValue() else -1
        RootRun.Done(exit, !exited, stdout.removePrefix(MARK).removePrefix("\n"), stderr, outDropped + errDropped, duration)
    }

    private fun stop(p: Process) {
        // Even if su is the dæmon client, the closing conduit will notify the Root end of the actual execution order.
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
                    // EOF is processed by monitoring scripts to avoid killing su, which has not begun listening.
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

    /** After reading a stream, keep at most [MAX_BYTES], and discard more as you count. */
    private fun drain(stream: InputStream): Pair<String, Long> =
        drainBounded(stream, MAX_BYTES).let { (kept, dropped) -> String(kept, Charsets.UTF_8) to dropped }

    private companion object {
        const val MARK = "__ultronpro_root_ok__"
        const val MAX_BYTES = 1 shl 20
        const val STOP_GRACE_MS = 2_000L
        const val THREAD = "ultronpro-root"
    }
}
