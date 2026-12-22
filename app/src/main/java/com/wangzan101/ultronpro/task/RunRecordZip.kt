package com.wangzan101.ultronpro.task

import com.wangzan101.ultronpro.about.Diagnostics
import com.wangzan101.ultronpro.core.remote.RunExportRecord
import com.wangzan101.ultronpro.core.remote.RunRecordExport
import com.wangzan101.ultronpro.core.run.record.RunEvent
import com.wangzan101.ultronpro.core.run.record.RunSummary
import com.wangzan101.ultronpro.record.RunRecordStore
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * The "Export this Record" in the "See Process": First, take a snapshot of the video with [RunRecordStore.copyTo] (the mission is still running and half of the catalogue is not read)
 * And then pull the running record ([RunRecordExport]) desensitization, and then click with ULTRON-PRO's own log, crash record (the dissensitization set for the diagnosis).
 *Without screenshots.
 */
object RunRecordZip {
    const val RECORD = "run.jsonl"

    /**
     * Write into [out]. [staging] is a temporary directory, delete it after use; [logs] is a log file to be brought together, [crashes] is a crash record,
     * Place them under logs/ and crash/ in the zip. The record no longer throws [IOException].
     */
    fun write(store: RunRecordStore, runId: String, staging: File, out: OutputStream, logs: List<File> = emptyList(), crashes: List<File> = emptyList()) {
        staging.deleteRecursively()
        try {
            if (!store.copyTo(runId, staging)) throw IOException("Run is unavailable")
            val summary = runCatching {
                RunEvent.json.decodeFromString(RunSummary.serializer(), File(staging, RunRecordStore.RUN_JSON).readText())
            }.getOrNull()
            val eventsFile = File(staging, RunRecordStore.EVENTS)
            val events = if (eventsFile.isFile) eventsFile.readLines().filter { it.isNotBlank() }
                .mapNotNull { runCatching { RunEvent.decode(it) }.getOrNull() } else emptyList()
            val payload = RunRecordExport.of(RunExportRecord(null, null, summary?.let { runId }, summary, events))
            ZipOutputStream(out).use { zip ->
                zip.text(RECORD, payload.jsonl)
                logs.filter { it.isFile }.forEach { zip.text("logs/${it.name}", Diagnostics.sanitize(it.readText())) }
                crashes.filter { it.isFile }.forEach { zip.text("crash/${it.name}", Diagnostics.sanitize(it.readText())) }
            }
        } finally {
            staging.deleteRecursively()
        }
    }

    private fun ZipOutputStream.text(name: String, text: String) {
        putNextEntry(ZipEntry(name))
        write(text.toByteArray(Charsets.UTF_8))
        closeEntry()
    }
}
