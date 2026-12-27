package com.wangzan101.ultronpro.diag

import java.io.File
import java.time.Instant

/**
 * Crash records under 'files/crash/': one file '<Millisecond time>-<Category>.txt' crashes at a time, with a maximum of [MAX_FILES] remaining.
 * There are two sources: exceptions not caught in the process (written on the spot by global handlers), and how the system recorded how the last process exited (ANR, native crashes, low memory kills,
 * Supplement at startup; [importExits] Record where you left by time; only record the same exit once).
 * The same record is also used to count "consecutive crashes in a short period" ([inCrashLoop]): when consecutive crashes occur, the startup does not automatically pull channels or proactive abilities for backend activities.
 */
class CrashRecords(private val dir: File, private val clock: () -> Long = System::currentTimeMillis) {

    enum class Kind(val id: String, val countsAsLoop: Boolean) {
        Crash("crash", true),
        Anr("anr", true),
        Native("native", true),
        /** System memory is being killed: It's not ULTRON-PRO's own error, just noted down, not continuous crashes. */
        LowMemory("lowmemory", false),
    }

    data class Entry(val atMs: Long, val kind: Kind, val process: String, val headline: String, val file: File)

    /** A process exited by the system (only the categories to be recorded); [trace] Read is the thread stack at the time of ANR. */
    data class Exit(val atMs: Long, val kind: Kind, val process: String, val description: String, val details: String, val trace: () -> String? = { null })

    fun record(kind: Kind, atMs: Long, process: String, headline: String, body: String): File? = runCatching {
        dir.mkdirs()
        var f = File(dir, "$atMs-${kind.id}.txt")
        if (f.exists()) f = File(dir, "$atMs-${kind.id}-${System.nanoTime() % 1000}.txt")
        f.writeText(
            "kind: ${kind.id}\nprocess: $process\nat: ${Instant.ofEpochMilli(atMs)}\nheadline: ${headline.lineSequence().firstOrNull().orEmpty().take(MAX_HEADLINE)}\n\n$body",
        )
        prune()
        f
    }.getOrNull()

    /** Uncaught exceptions: Class name and message (plus the innermost reason) as a single line title, with the entire stack as the main text. */
    fun recordUncaught(thread: Thread, error: Throwable, process: String): File? =
        record(Kind.Crash, clock(), process, headline(error), "thread: ${thread.name}\n\n${error.stackTraceToString()}")

    /** New first. */
    fun list(): List<Entry> = files().mapNotNull(::parse).sortedByDescending { it.atMs }

    /** Recently, the crashes in [[LOOP_WINDOW_MS] have been counted [LOOP_THRESHOLD] times. */
    fun inCrashLoop(): Boolean {
        val now = clock()
        return list().count { it.kind.countsAsLoop && now - it.atMs in 0..LOOP_WINDOW_MS } >= LOOP_THRESHOLD
    }

    /** Record the system's logged exit and supplement: only record the time after the last update; after completing the update, push the time forward. Returned to the new notes and recorded a few new ones. */
    fun importExits(exits: List<Exit>): Int {
        if (exits.isEmpty()) return 0
        val mark = File(dir, SEEN_FILE)
        val seen = runCatching { mark.readText().trim().toLong() }.getOrDefault(0L)
        val fresh = exits.filter { it.atMs > seen }.sortedBy { it.atMs }
        fresh.forEach { e ->
            val trace = runCatching { e.trace() }.getOrNull()
            record(e.kind, e.atMs, e.process, e.description.ifBlank { e.kind.id }, e.details + (trace?.let { "\n\n$it" }.orEmpty()))
        }
        runCatching {
            dir.mkdirs()
            mark.writeText(maxOf(seen, exits.maxOf { it.atMs }).toString())
        }
        return fresh.size
    }

    private fun files(): List<File> =
        dir.listFiles { f -> f.isFile && f.name.endsWith(".txt") }.orEmpty().toList()

    private fun prune() {
        files().sortedByDescending { it.name.substringBefore('-').toLongOrNull() ?: 0L }.drop(MAX_FILES).forEach { it.delete() }
    }

    private fun parse(f: File): Entry? = runCatching {
        val at = f.name.substringBefore('-').toLong()
        val kindId = f.name.removeSuffix(".txt").split('-').getOrNull(1)
        val kind = Kind.entries.firstOrNull { it.id == kindId } ?: return null
        val head = f.bufferedReader().useLines { lines -> lines.take(5).toList() }
        fun field(name: String) = head.firstOrNull { it.startsWith("$name: ") }?.substringAfter(": ").orEmpty()
        Entry(at, kind, field("process"), field("headline"), f)
    }.getOrNull()

    companion object {
        const val MAX_FILES = 20
        const val LOOP_WINDOW_MS = 10 * 60_000L
        const val LOOP_THRESHOLD = 3
        private const val MAX_HEADLINE = 300
        private const val SEEN_FILE = "exits-seen"

        fun headline(error: Throwable): String {
            val root = generateSequence(error) { it.cause.takeIf { c -> c !== it } }.take(20).last()
            fun one(t: Throwable) = t.javaClass.name + (t.message?.lineSequence()?.firstOrNull()?.let { ": $it" }.orEmpty())
            return one(error) + if (root !== error) " (caused by ${one(root)})" else ""
        }
    }
}
