package com.wangzan101.ultronpro.core.safety.verify

import com.wangzan101.ultronpro.core.run.record.RunEvent
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.time.ZoneId

/**
 * Offline recalculation: Recheck the recorded run with the current [Grounding] (without adjusting the model). Skip if no directory is set.
 *
 *   ULTRONPRO_RESCORE_DIR=/path/to/runs ./gradlew :core:test --tests '*RescoreRecordedRuns*' --rerun
 *
 * Recursively search all events.jsonl in the directory; for each verification (verifier event), press [RecordedVerifications] to match the finish of its verification (regardless of the order) to get the answer.
 * Evidence is converted by the time of verification by all strings (excluding the finish itself) of all screen text and tool results prior to verification, as compared to the date (time zone taken)
 * ULTRONPRO_RESCORE_ZONE,It's not built.). The result is written <Contents>/rescore.tsv:Operation, conclusions and reasons at the time, now bottom-up conclusions, facts not found.
 */
class RescoreRecordedRuns {
    @Test fun rescore() {
        val dir = (System.getenv("ULTRONPRO_RESCORE_DIR") ?: System.getProperty("ultronpro.rescore.dir"))?.let(::File)
        assumeTrue("ULTRONPRO_RESCORE_DIR not set", dir != null && dir.isDirectory)
        val zone = System.getenv("ULTRONPRO_RESCORE_ZONE")?.let(ZoneId::of) ?: ZoneId.systemDefault()
        val rows = mutableListOf("run\tthen\tthen_reason\tnow\tnot_found")
        dir!!.walk().filter { it.name == "events.jsonl" }.sorted().forEach { f ->
            val events = f.readLines().mapNotNull { runCatching { RunEvent.decode(it) }.getOrNull() }
            val goal = events.filterIsInstance<RunEvent.TaskStarted>().firstOrNull()?.goal.orEmpty()
            for ((i, fi) in RecordedVerifications.pairs(events)) {
                val e = events[i] as RunEvent.Verifier
                val answer = RecordedVerifications.answer(events, fi) ?: continue
                val g = Grounding.check(goal, answer, RecordedVerifications.sources(events, i, fi),
                    java.time.Instant.ofEpochMilli(e.atMs).atZone(zone).toLocalDate())
                val now = when (g.found) { true -> "found"; false -> "not_found"; null -> "nothing_checkable" }
                val thenReason = RecordedVerifications.arg(e.detailJson, "reason").orEmpty()
                rows += listOf(f.parentFile.name, e.verdict, thenReason, now, g.unmatched.joinToString(" | ") { "${it.kind}:${it.text}" })
                    .joinToString("\t") { it.replace('\t', ' ').replace('\n', ' ') }
            }
        }
        File(dir, "rescore.tsv").writeText(rows.joinToString("\n") + "\n")
        println(rows.joinToString("\n"))
    }
}
