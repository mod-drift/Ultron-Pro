package com.wangzan101.ultronpro.task

import com.wangzan101.ultronpro.core.remote.RunExportLookup
import com.wangzan101.ultronpro.core.remote.RunExportRecord
import com.wangzan101.ultronpro.core.remote.RunExportSource
import com.wangzan101.ultronpro.core.remote.RunRecordExport
import com.wangzan101.ultronpro.core.remote.RemoteTask
import com.wangzan101.ultronpro.record.RunRecordStore

/** How to match the computer task number with its running record. Only tasks registered in [RemoteTaskHub] will be recognized. */
interface RemoteRunIndex {
    fun scopeIndex(owner: String): RemoteRunIndex = this
    fun task(id: String): RemoteTask?
    /** Running record number; it is null when the record has not been opened. Tasks in progress will also be taken from the run that is still alive. */
    fun rememberedRunId(taskId: String): String?
    /** Which computer task does this running record belong to? There is no correspondence in the inbox, or the conversation has been deleted, so it is null. */
    fun taskForRun(runId: String): RemoteTask?
}

/**
 * For the run record export of the task API: read the run.json and events.jsonl that have been placed in [RunRecordStore] according to the task number or the run record number.
 * Runs initiated on the mobile phone are not exported. Screenshot files are not read.
 */
class RemoteRunExport(
    private val index: RemoteRunIndex,
    private val store: () -> RunRecordStore,
) : RunExportSource {
    override fun scope(owner: String): RunExportSource = RemoteRunExport(index.scopeIndex(owner), store)

    override fun load(id: String): RunExportLookup {
        val clean = id.trim()
        if (clean.isEmpty()) return RunExportLookup.Missing
        index.task(clean)?.let { return forTask(it) }
        if (!RunRecordExport.RUN_ID.matches(clean)) return RunExportLookup.Missing
        val runs = store()
        val summary = runs.summary(clean) ?: return RunExportLookup.Missing
        val known = index.taskForRun(clean) ?: return RunExportLookup.Missing
        // origin only runs metadata, not the ownership index; it cannot be exported when the index is missing.
        return RunExportLookup.Found(RunExportRecord(known.id, known.conversation, clean, summary, runs.events(clean)))
    }

    private fun forTask(task: RemoteTask): RunExportLookup {
        val runId = index.rememberedRunId(task.id)
            ?: return RunExportLookup.Found(RunExportRecord(task.id, task.conversation, null, null, emptyList()))
        val runs = store()
        val summary = runs.summary(runId) ?: return RunExportLookup.Gone(task.id, runId)
        return RunExportLookup.Found(RunExportRecord(task.id, task.conversation, runId, summary, runs.events(runId)))
    }
}
