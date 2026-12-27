package com.wangzan101.ultronpro.record

import com.wangzan101.ultronpro.diag.UltronProLog
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Log
import com.wangzan101.ultronpro.core.run.record.Redactor
import com.wangzan101.ultronpro.core.run.record.RunEvent
import com.wangzan101.ultronpro.core.run.record.RunMetrics
import com.wangzan101.ultronpro.core.run.record.RunMetricsStore
import com.wangzan101.ultronpro.core.run.record.RunRecords
import com.wangzan101.ultronpro.core.run.record.RunSink
import com.wangzan101.ultronpro.core.run.record.RunSummary
import com.wangzan101.ultronpro.core.run.trace.TraceStore
import com.wangzan101.ultronpro.core.workspace.AtomicFiles
import com.wangzan101.ultronpro.core.workspace.DirQuota
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.random.Random
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

private const val TAG = "RunRecordStore"
private const val MAX_WIDTH = 720
private const val JPEG_QUALITY = 70

/**
 * Run record placement: 'files/runs/<yyyyMMdd-HHmmss>-<6-bit>/' Next run.json (summary), events.jsonl (one event per line),
 * screens/NNNN.jpg (screen reading screen). Keep all within [keepDays] days, and at least the most recent [keep] times; delete the other two,
 * Then press the total byte upper limit [maxBytes] to delete from the oldest one (and track the same set of quotas in detail, see [DirQuota]). If a disk writing error occurs, only the log will be recorded and the task will not be affected.
 * The summary of each run ([RunMetrics]) is stored in `files/run-metrics.jsonl`([metrics]) and will not be cleared along with the record.
 * There is only one copy in the process (held by UltronProApp): the running collection and directory volume cache are recorded in this copy.
 */
class RunRecordStore internal constructor(
    filesDir: File,
    private val externalDir: () -> File?,
    private val keep: Int,
    private val clock: () -> Long,
    private val keepDays: Int = KEEP_DAYS,
    private val maxBytes: Long = TraceStore.DEFAULT_LIMIT_MIB * TraceStore.MIB,
    private val encode: (ByteArray) -> ByteArray?,
) {
    constructor(context: Context, keep: Int = 30) : this(
        context.applicationContext.filesDir,
        { context.applicationContext.getExternalFilesDir(null) },
        keep,
        System::currentTimeMillis,
        encode = { png -> toJpeg(png) },
    )

    init { require(keep > 0) { "keep must be positive" } }

    private val root = File(filesDir, "runs")

    /** Running collection and directory size cache for each runs/ directory (one internal copy, one external mirror). */
    private class DirState {
        val live = mutableSetOf<String>()
        val sizes = mutableMapOf<String, Long>()
    }

    private val dirStates = mutableMapOf<File, DirState>()

    private fun stateOf(parent: File): DirState = synchronized(dirStates) { dirStates.getOrPut(parent) { DirState() } }

    private fun clearSizes(parent: File) {
        val state = synchronized(dirStates) { dirStates[parent] } ?: return
        synchronized(state.sizes) { state.sizes.clear() }
    }

    private fun invalidateSize(parent: File, runId: String) {
        val state = synchronized(dirStates) { dirStates[parent] } ?: return
        synchronized(state.sizes) { state.sizes.remove(runId) }
    }

    /** Summary of each run; a copy is recorded by the writing thread when the run record is turned off (see [RunHandle]). */
    val metrics = RunMetricsStore(File(filesDir, RunMetricsStore.FILE_NAME))

    fun open(goal: String): RunHandle {
        val start = clock()
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date(start))
        val suffix = (1..6).map { ALPHABET[Random.nextInt(ALPHABET.length)] }.joinToString("")
        val id = "$stamp-$suffix"
        val dir = File(root, id)
        dir.mkdirs()
        val state = stateOf(root)
        synchronized(state.live) { state.live += id }
        val handle = RunHandle(id, dir, RunSummary(id = id, goal = Redactor.text(goal), startedAtMs = start), encode, metrics::append) {
            synchronized(state.live) { state.live -= id }
        }
        prune(root, runDirs())
        return handle
    }

    /** New first. */
    fun list(): List<RunSummary> = runDirs().reversed().mapNotNull { d ->
        runCatching { RunEvent.json.decodeFromString(RunSummary.serializer(), File(d, RUN_JSON).readText()) }.getOrNull()
    }

    /** Summary of a run; records have been cleared or cannot be read as null. */
    fun summary(runId: String): RunSummary? = dirOf(runId)?.let { d ->
        runCatching { RunEvent.json.decodeFromString(RunSummary.serializer(), File(d, RUN_JSON).readText()) }.getOrNull()
    }

    /** Read-only to the core (check the records of previous rounds of this conversation, see history_read); read on the IO thread. */
    fun reader(): RunRecords = object : RunRecords {
        override suspend fun summary(runId: String) = withContext(Dispatchers.IO) { this@RunRecordStore.summary(runId) }
        override suspend fun events(runId: String) = withContext(Dispatchers.IO) { this@RunRecordStore.events(runId) }
    }

    fun events(runId: String): List<RunEvent> {
        val f = File(dirOf(runId) ?: return emptyList(), EVENTS)
        if (!f.isFile) return emptyList()
        return f.readLines().filter { it.isNotBlank() }.mapNotNull { runCatching { RunEvent.decode(it) }.getOrNull() }
    }

    /** Get the usage fields from existing JSONL in original order. Null values ​​for old records, multiple replies for the same step, and compression events without step numbers are left intact. */
    fun usageLog(runId: String): String {
        val dir = dirOf(runId) ?: throw FileNotFoundException("Run is unavailable")
        return File(dir, EVENTS).useLines { lines ->
            buildString {
                for ((index, line) in lines.withIndex()) {
                    if (line.isBlank()) continue
                    val event = try {
                        RunEvent.json.parseToJsonElement(line) as? JsonObject
                    } catch (_: SerializationException) { null }
                    val type = event?.get("type") as? JsonPrimitive
                    if (event == null || type == null) {
                        // A process interruption may leave an unfinished line of records. Mark the gaps and keep the remaining events.
                        appendLine("""{"type":"unreadable_event","line":${index + 1}}""")
                        continue
                    }
                    val fields = USAGE_FIELDS[type.content] ?: continue
                    val metadata = event.filter { (key, value) ->
                        value is JsonPrimitive && (key == "type" || key == "atMs" || key in fields)
                    }
                    appendLine(JsonObject(metadata).toString())
                }
            }.ifEmpty { throw IOException("No run usage events") }
        }
    }

    /**
     * After the run record is closed, an additional event is recorded (the outcome is judged after handing in the answer): append to events.jsonl and included in the summary of run.json.
     * If the record has been cleared or disk writing fails, only the log will be recorded and the task will not be affected.
     */
    @Synchronized
    fun append(runId: String, e: RunEvent) {
        val dir = dirOf(runId) ?: return
        runCatching {
            File(dir, EVENTS).appendText(RunEvent.encode(e) + "\n")
            val summaryFile = File(dir, RUN_JSON)
            val summary = RunEvent.json.decodeFromString(RunSummary.serializer(), summaryFile.readText()).with(e)
            val text = RunEvent.json.encodeToString(RunSummary.serializer(), summary)
            if (!AtomicFiles.write(summaryFile, text, durable = false, move = AtomicFiles.Move.Rename)) error("rename failed")
            invalidateSize(root, runId)
            if (e is RunEvent.OutcomeJudged) metrics.update(runId) { it.copy(judged = e.outcome) }
        }.onFailure { runCatching { UltronProLog.w(TAG, "could not append to run $runId", it) } }
    }

    fun screen(runId: String, id: Int): File? = dirOf(runId)?.let { File(it, screenPath(id)) }?.takeIf { it.isFile }

    /** Copy it to runs/ in the external file directory for easy pulling to the development machine (for debugging and evaluation); keep it there according to the same rules. */
    fun mirrorToExternal(runId: String) {
        val ext = File(externalDir() ?: return, "runs")
        if (copyTo(runId, File(ext, runId))) runCatching { prune(ext, dirsIn(ext)) }
    }

    /** Copy the entire directory of a run to [dest] (the assessment puts the records of each question in its own results directory). */
    fun copyTo(runId: String, dest: File): Boolean {
        val src = dirOf(runId) ?: return false
        return runCatching { src.copyRecursively(dest, overwrite = true) }
            .onFailure { runCatching { UltronProLog.w(TAG, "could not copy run $runId", it) } }
            .getOrDefault(false)
    }

    /** Only accept real operations in this directory to prevent spelling out other paths. */
    private fun dirOf(runId: String): File? =
        File(root, runId).takeIf { ID_RE.matches(runId) && it.isDirectory }

    /** Delete all screen reading screens in the running record, leaving events and summaries (used when "Save Operation Screenshots" is turned off). */
    fun clearScreens() {
        clearSizes(root)
        runDirs().forEach { File(it, "screens").deleteRecursively() }
        clearSizes(root)
        externalDir()?.let { external ->
            val ext = File(external, "runs")
            clearSizes(ext)
            dirsIn(ext).forEach { File(it, "screens").deleteRecursively() }
            clearSizes(ext)
        }
    }

    private fun runDirs(): List<File> = dirsIn(root)

    private fun dirsIn(parent: File): List<File> =
        parent.listFiles { f -> f.isDirectory && ID_RE.matches(f.name) }.orEmpty().sortedBy { it.name }

    /** The time when the operation starts: take the timestamp in the directory name (local time, consistent with [open] naming); the directory time cannot be parsed. */
    private fun startedAt(dir: File): Long =
        runCatching { SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).parse(dir.name.take(15))?.time }.getOrNull() ?: dir.lastModified()

    /** [dirs] From oldest to newest: Delete first those that are neither within [keepDays] days nor within the most recent [keep] times; the remaining ones that are older than [maxBytes] are deleted starting from the oldest. If you are still writing, run it and do not delete it. */
    private fun prune(parent: File, dirs: List<File>) {
        val state = stateOf(parent)
        val running = synchronized(state.live) { state.live.toSet() }
        val cutoff = clock() - keepDays * DAY_MS
        val recent = dirs.takeLast(keep).toSet()
        val (kept, expired) = dirs.partition { it.name in running || it in recent || startedAt(it) >= cutoff }
        expired.forEach { it.deleteRecursively() }
        val keptNames = kept.mapTo(HashSet()) { it.name }
        val measured = synchronized(state.sizes) {
            state.sizes.keys.retainAll(keptNames)
            kept.associateWith { d -> if (d.name in running) DirQuota.sizeOf(d) else state.sizes.getOrPut(d.name) { DirQuota.sizeOf(d) } }
        }
        val over = measured.values.sum() - maxBytes
        if (over <= 0) return
        val evictable = kept.filter { it.name !in running }
        DirQuota.evict(evictable, measured, over)
        synchronized(state.sizes) { evictable.filterNot(File::exists).forEach { state.sizes.remove(it.name) } }
    }

    companion object {
        internal const val RUN_JSON = "run.json"
        internal const val EVENTS = "events.jsonl"
        private val USAGE_FIELDS = mapOf(
            "task_started" to setOf("model"),
            "model_reply" to setOf("step", "model", "role", "tool", "inputTokens", "cachedTokens",
                "outputTokens", "repliedAtMs", "latencyMs", "retryWaitMs"),
            "compressed" to setOf("foldedSteps"),
            "model_calls" to setOf("calls", "httpCalls", "unreported", "httpUnreported", "inputTokens", "cachedTokens", "outputTokens"),
            "task_ended" to setOf("outcome", "kind"),
        )
        /** Keep all running records for at least this many days. */
        const val KEEP_DAYS = 7
        private const val DAY_MS = 24L * 60 * 60 * 1000
        private const val ALPHABET = "abcdefghijklmnopqrstuvwxyz0123456789"
        private val ID_RE = Regex("""\d{8}-\d{6}-[a-z0-9]{6}""")

        internal fun screenPath(id: Int) = "screens/%04d.jpg".format(Locale.US, id)
    }
}

/**
 * Record of a run; task ended at [close].
 * Both disk writing and image compression are done on a dedicated thread. [event]/[screen] only join the queue and never block the Agent loop; the summary ([RunMetrics]) is also written and calculated on this thread.
 * After writing the last event, hand it to [finished] (only if it has been run before);
 * When the screen backlog exceeds [MAX_PENDING_FRAMES], the oldest one is discarded. [close] will wait for the queue to finish writing (up to [CLOSE_WAIT_MS]).
 */
class RunHandle internal constructor(
    val runId: String,
    private val dir: File,
    private var summary: RunSummary,
    private val encode: (ByteArray) -> ByteArray?,
    private val finished: (RunMetrics) -> Unit = {},
    private val drained: () -> Unit = {},
) : RunSink, Closeable {
    private val lock = Object()
    private val events = ArrayDeque<RunEvent>()
    private val frames = ArrayDeque<Pair<Int, ByteArray>>()
    private var closing = false
    private var sinceSummary = 0
    private val metrics = RunMetrics.Builder(runId)
    private val writer = Thread(::drain, "ultronpro-run-$runId").apply { isDaemon = true }

    init {
        writeSummary()
        writer.start()
    }

    override fun event(e: RunEvent) {
        synchronized(lock) {
            if (closing) return
            events.addLast(e)
            lock.notifyAll()
        }
    }

    override fun media(mediaId: Int, png: ByteArray) {
        synchronized(lock) {
            if (closing) return
            if (frames.size >= MAX_PENDING_FRAMES) frames.removeFirst()
            frames.addLast(mediaId to png)
            lock.notifyAll()
        }
    }

    override fun close() {
        synchronized(lock) {
            if (closing) return
            closing = true
            lock.notifyAll()
        }
        writer.join(CLOSE_WAIT_MS)
    }

    private fun drain() {
        while (true) {
            var batch: List<RunEvent> = emptyList()
            var frame: Pair<Int, ByteArray>? = null
            var done = false
            synchronized(lock) {
                while (events.isEmpty() && frames.isEmpty() && !closing) lock.wait()
                if (events.isEmpty() && frames.isEmpty()) {
                    writeSummary()
                    done = true
                } else {
                    batch = events.toList().also { events.clear() }
                    // Events take priority; one picture is taken at a time, checking back in the middle to see if there are any new events.
                    frame = if (batch.isEmpty()) frames.removeFirstOrNull() else null
                }
            }
            if (done) {
                // Summary is written outside the lock: it is written to another file and does not block other threads.
                metrics.build()?.let { m -> safely("metrics") { finished(m) } }
                safely("drained") { drained() }
                return
            }
            batch.forEach(::write)
            frame?.let { (id, png) -> writeFrame(id, png) }
        }
    }

    private fun write(e: RunEvent) {
        // It is included in the summary first and then appended. Even if the append fails, the ending will be written into run.json.
        summary = summary.with(e)
        metrics.add(e)
        safely("event") { File(dir, RunRecordStore.EVENTS).appendText(RunEvent.encode(e) + "\n") }
        sinceSummary += 1
        // Regular refresh summary: when the process is killed, the run.json also has the approximate number of steps and usage
        if (e is RunEvent.TaskEnded || sinceSummary >= SUMMARY_EVERY) writeSummary()
    }

    private fun writeFrame(id: Int, png: ByteArray) {
        val jpg = safely("screen") { encode(png) } ?: return
        safely("screen") {
            val f = File(dir, RunRecordStore.screenPath(id))
            f.parentFile?.mkdirs()
            f.writeBytes(jpg)
        }
    }

    private fun writeSummary() {
        sinceSummary = 0
        safely("summary") {
            val text = RunEvent.json.encodeToString(RunSummary.serializer(), summary)
            if (!AtomicFiles.write(File(dir, RunRecordStore.RUN_JSON), text, durable = false, move = AtomicFiles.Move.Rename)) error("rename failed")
        }
    }

    private inline fun <T> safely(what: String, block: () -> T): T? = try {
        block()
    } catch (e: Throwable) {
        runCatching { UltronProLog.w(TAG, "could not write run $what", e) }
        null
    }

    internal companion object {
        const val MAX_PENDING_FRAMES = 4
        const val SUMMARY_EVERY = 10
        const val CLOSE_WAIT_MS = 10_000L
    }
}

/** First read only the size, downsample and decode by the power of 2, and then shrink to width ≤ 720, JPEG quality 70. */
private fun toJpeg(png: ByteArray): ByteArray? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(png, 0, png.size, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
    var sample = 1
    while (bounds.outWidth / (sample * 2) >= MAX_WIDTH) sample *= 2
    val src = BitmapFactory.decodeByteArray(png, 0, png.size, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return null
    val scaled = if (src.width <= MAX_WIDTH) src
    else Bitmap.createScaledBitmap(src, MAX_WIDTH, (src.height.toLong() * MAX_WIDTH / src.width).toInt().coerceAtLeast(1), true)
    return try {
        ByteArrayOutputStream().use { out ->
            scaled.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, out)
            out.toByteArray()
        }
    } finally {
        if (scaled !== src) scaled.recycle()
        src.recycle()
    }
}
