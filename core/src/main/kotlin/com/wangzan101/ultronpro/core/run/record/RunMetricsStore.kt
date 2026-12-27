package com.wangzan101.ultronpro.core.run.record

import com.wangzan101.ultronpro.core.workspace.AtomicFiles
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.io.File

/**
 * Each time a summary ([RunMetrics]) is run, one copy per line exists in [file](JSON Lines), keeping only the most recent [keep] copy; Only the most recent 30 runs are recorded,
 * If you don't follow the summary, you can see it more times in the statistics. A copy is recorded at the end of the run, and after submitting the answer, the ending is judged and then added ([update]).
 * Skip lines that can't be read, and if the entire file is corrupted, count it as empty; Writing is done by writing the entire document until the temporary file is replaced with a new one; if it fails, it is discarded only once.
 * The same file may have several instances (one per page and one per run), and the same lock is used within the process for reading and writing.
 */
class RunMetricsStore(private val file: File, private val keep: Int = DEFAULT_KEEP) {
    init { require(keep > 0) { "keep must be positive" } }

    /** The old ones come first. */
    fun all(): List<RunMetrics> = synchronized(LOCK) { read() }

    /**
     * Summary of these runs, organized by run number; What you don't have is not inside. Only parse rows containing these numbers (parse and then verify the numbers),
     * Do not parse the entire file (at most [keep] copy).
     */
    fun byIds(runIds: Set<String>): Map<String, RunMetrics> = synchronized(LOCK) {
        val ids = runIds.filter { it.isNotEmpty() }
        if (ids.isEmpty() || !file.isFile) return@synchronized emptyMap()
        val lines = runCatching { file.readLines() }.getOrDefault(emptyList())
        lines.asSequence()
            .filter { line -> ids.any { line.contains(it) } }
            .mapNotNull { runCatching { JSON.decodeFromString(RunMetrics.serializer(), it) }.getOrNull() }
            .filter { it.runId in runIds }
            .associateBy { it.runId }
    }

    /** Recent [n] (old first); All when [n] is null. */
    fun recent(n: Int?): List<RunMetrics> = all().let { if (n == null) it else it.takeLast(n) }

    /** Record one; Replace existing ones during the same run. */
    fun append(m: RunMetrics) = synchronized(LOCK) {
        write(read().filter { m.runId.isEmpty() || it.runId != m.runId } + m)
    }

    /** Change the one that runs once a time; If not, then don't move. */
    fun update(runId: String, change: (RunMetrics) -> RunMetrics) = synchronized(LOCK) {
        val list = read()
        if (list.none { it.runId == runId }) return@synchronized
        write(list.map { if (it.runId == runId) change(it) else it })
    }

    private fun read(): List<RunMetrics> {
        if (!file.isFile) return emptyList()
        val lines = runCatching { file.readLines() }.getOrDefault(emptyList())
        return lines.filter { it.isNotBlank() }.mapNotNull { runCatching { JSON.decodeFromString(RunMetrics.serializer(), it) }.getOrNull() }
    }

    private fun write(list: List<RunMetrics>) {
        runCatching {
            file.parentFile?.mkdirs()
            AtomicFiles.write(file, list.takeLast(keep).joinToString("") { JSON.encodeToString(RunMetrics.serializer(), it) + "\n" }, durable = false)
        }
    }

    companion object {
        const val DEFAULT_KEEP = 500
        const val FILE_NAME = "run-metrics.jsonl"
        private val LOCK = Any()
        val JSON = Json { ignoreUnknownKeys = true }

        /** Export for analysis: a JSON array, with the old one first. */
        fun export(list: List<RunMetrics>): String = EXPORT.encodeToString(ListSerializer(RunMetrics.serializer()), list)

        private val EXPORT = Json { encodeDefaults = true }
    }
}
