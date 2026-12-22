package com.wangzan101.ultronpro.diag

import android.util.Log
import com.wangzan101.ultronpro.core.workspace.AtomicFiles
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * In-process ring log: warnings and errors are entered into logcat as usual, while keeping the most recent [CAPACITY] entries in memory; periodically, when crashing, when receiving diagnostic information or exporting records
 * Dropped into `files/logs/recent.log`. When the process starts up, rename the last recent.log to previous.log so that the period before the crash can be retained.
 * Warnings and errors in the App are passed here ([w] / [e], the parameters are the same as `Log.w` / `Log.e`), and `android.util.Log.w/e` (LogRuleTest guarded) is not directly called;
 * `Log.i` / `Log.d` only enter logcat, not here.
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
    /** Transfer to logcat as it is; when running a single test on the computer, android.util.Log is unavailable and swallowed. */
    internal var logcat: (level: Char, tag: String, msg: String, tr: Throwable?) -> Unit = { level, tag, msg, tr ->
        runCatching { if (level == 'E') Log.e(tag, msg, tr) else Log.w(tag, msg, tr) }
    }

    /** Adjust once when the process starts up: set the directory and leave the recent.log of the previous process as previous.log. */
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

    /** These strips in memory, the oldest ones first. */
    fun recent(): List<String> = synchronized(ring) { ring.toList() }

    /** If there are new ones, write them to files/logs/recent.log; return to the log directory ([init] is null yet). */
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
     * Grab a logcat with a ULTRON-PRO warning and error (Anjo only allowed App to read its own log), write to files/logs/logcat.txt.
     * Log calls that have not been changed to [w]/[e] are also included. Returns null if not read.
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

    /** The log files of disk placement (included in recent, previous, and logcat). */
    fun files(): List<File> {
        val d = dir ?: return emptyList()
        return listOf(RECENT, PREVIOUS, LOGCAT).map { File(d, it) }.filter { it.isFile }
    }

    internal fun clearForTest() = synchronized(ring) { ring.clear(); dirty = false }

    private val STAMP = object : ThreadLocal<SimpleDateFormat>() {
        override fun initialValue() = SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US)
    }
}
