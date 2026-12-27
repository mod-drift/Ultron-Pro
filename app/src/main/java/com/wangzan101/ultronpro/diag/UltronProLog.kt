package com.wangzan101.ultronpro.diag

import android.util.Log
import com.wangzan101.ultronpro.core.workspace.AtomicFiles
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * Circular logs within the process: warnings and errors enter logcat as usual, while leaving the most recent [CAPACITY] in memory; Periodically, during crashes, when receiving diagnostic information or exporting records
 * Down to `files/logs/recent.log`. When the process starts, rename the last recent.log to previous.log, so you can keep the pre-crash segment.
 * Warnings and errors in the app are handled here ([w] / [[e], parameters are the same as `Log.w` / [`Log.e`), and you don't directly set `android.util.Log.w/e` (LogRuleTest is protected);
 * `Log.i` / [`Log.d` Only enter logcat, not here.
 */
object UltronProLog {
    const val CAPACITY = 300
    const val DIR = "logs"
    const val RECENT = "recent.log"
    const val PREVIOUS = "previous.log"
    const val LOGCAT = "logcat.txt"
    private const val FRAMES = 4
    private const val LOGCAT_LINES = 500
    private const val LOGCAT_WAIT_S = 3L

    private val ring = ArrayDeque<String>(CAPACITY)
    @Volatile private var dir: File? = null
    @Volatile private var dirty = false

    internal var clock: () -> Long = System::currentTimeMillis
    /** Transfer to logcat as-is; When running a single test on a computer, android.util.Log is unavailable, so I swallowed it. */
    internal var logcat: (level: Char, tag: String, msg: String, tr: Throwable?) -> Unit = { level, tag, msg, tr ->
        runCatching { if (level == 'E') Log.e(tag, msg, tr) else Log.w(tag, msg, tr) }
    }

    /** Adjust once when the process starts: set the directory and keep the recent.log of the previous process as previous.log. */
    fun init(filesDir: File) {
        val d = File(filesDir, DIR)
        dir = d
        runCatching {
            d.mkdirs()
            val recent = File(d, RECENT)
            if (recent.isFile) recent.renameTo(File(d, PREVIOUS).also { it.delete() })
        }
    }

    fun w(tag: String, msg: String, tr: Throwable? = null) = add('W', tag, msg, tr)

    fun e(tag: String, msg: String, tr: Throwable? = null) = add('E', tag, msg, tr)

    private fun add(level: Char, tag: String, msg: String, tr: Throwable?) {
        logcat(level, tag, msg, tr)
        val line = buildString {
            append(STAMP.get()!!.format(Date(clock()))).append(' ').append(level).append('/').append(tag).append(": ").append(msg)
            if (tr != null) {
                append(" | ").append(CrashRecords.headline(tr))
                tr.stackTrace.take(FRAMES).forEach { append("\n    at ").append(it) }
            }
        }
        synchronized(ring) {
            if (ring.size >= CAPACITY) ring.removeFirst()
            ring.addLast(line)
            dirty = true
        }
    }

    /** The old entries in memory come first. */
    fun recent(): List<String> = synchronized(ring) { ring.toList() }

    /** If there are new ones, write them to files/logs/recent.log; Return to the log directory (not yet [init] is null). */
    fun flush(): File? {
        val d = dir ?: return null
        val text = synchronized(ring) {
            if (!dirty) return d
            dirty = false
            ring.joinToString("\n", postfix = "\n")
        }
        runCatching {
            d.mkdirs()
            AtomicFiles.write(File(d, RECENT), text, durable = false, move = AtomicFiles.Move.Rename)
        }
        return d
    }

    /**
     * Grab a logcat for ULTRON-PRO's own warnings and errors (Android only lets the app read its own logs), and write it to files/logs/logcat.txt.
     * The Log calls that haven't been changed to [w]/[e] are also included. Cannot read returns null.
     */
    fun snapshotLogcat(): File? {
        val d = dir ?: return null
        return runCatching {
            val p = ProcessBuilder("logcat", "-d", "-t", "$LOGCAT_LINES", "*:W").redirectErrorStream(true).start()
            val out = File(d.apply { mkdirs() }, LOGCAT)
            p.inputStream.use { input -> out.outputStream().use { input.copyTo(it) } }
            if (!p.waitFor(LOGCAT_WAIT_S, TimeUnit.SECONDS)) p.destroy()
            out.takeIf { it.length() > 0 }
        }.getOrNull()
    }

    /** Log files for the order (found in Recent, Previous, Logcat). */
    fun files(): List<File> {
        val d = dir ?: return emptyList()
        return listOf(RECENT, PREVIOUS, LOGCAT).map { File(d, it) }.filter { it.isFile }
    }

    internal fun clearForTest() = synchronized(ring) { ring.clear(); dirty = false }

    private val STAMP = object : ThreadLocal<SimpleDateFormat>() {
        override fun initialValue() = SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US)
    }
}
