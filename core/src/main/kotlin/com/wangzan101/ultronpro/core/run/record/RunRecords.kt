package com.wangzan101.ultronpro.core.run.record

/**
 * Read saved runtime logs (read-only): summary (run.json) and events (events.jsonl). Record the order placed when desensitized or truncated, read it as is.
 * Returns null / empty tables when records have been cleared, numbered unrecognized, or cannot be read, without throwing exceptions. Achieved by the app side by pressing the record of the market entry.
 */
interface RunRecords {
    suspend fun summary(runId: String): RunSummary?
    suspend fun events(runId: String): List<RunEvent>
}
