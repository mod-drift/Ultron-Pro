package com.wangzan101.ultronpro.core.action

import com.wangzan101.ultronpro.core.safety.gate.ConfirmationRequest
import com.wangzan101.ultronpro.core.safety.guard.GuardVerdict
import com.wangzan101.ultronpro.core.tool.ToolExecution
import kotlinx.serialization.json.JsonObject

/** The caller inserts several points in the execution entry (only for model single-step use): waiting for the user's final processing before handing over to the model. */
interface FollowUp {
    /** After execution and before guarding verification: wait for the user's outcome (confirmation, inquiry, takeover) to change to the final result; Returning null means the task is canceled. */
    suspend fun resolve(exec: ToolExecution): ToolExecution? = exec

    /** After guarding verification and before recording: returns the final result and the content handed over to the model (also recorded in the runlog). */
    suspend fun present(exec: ToolExecution, verdicts: List<GuardVerdict>): Presented = Presented(exec, exec.content)

    /** Confirmed level blocked: Indicates after handing over to the model and before recording in the runtime. */
    fun refused(content: JsonObject) {}

    /**
     * Not on the screen, the tool declares the step to ask ([request] is for the user to see): ask the user on the spot, return the user's decision (OK is true when agreed,
     * Agreed to be recorded at the confirmation level); Cannot ask for null (don't do this step). [taskWide] cards often grant "All types allowed within this mission" (see [Risk.taskWide]).
     */
    suspend fun approve(request: ConfirmationRequest, taskWide: Boolean = false): ToolExecution? = null

    companion object {
        val NONE = object : FollowUp {}
    }
}

data class Presented(val exec: ToolExecution, val content: JsonObject)
