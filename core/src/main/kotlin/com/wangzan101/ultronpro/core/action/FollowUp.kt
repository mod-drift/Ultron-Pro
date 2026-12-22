package com.wangzan101.ultronpro.core.action

import com.wangzan101.ultronpro.core.safety.gate.ConfirmationRequest
import com.wangzan101.ultronpro.core.safety.guard.GuardVerdict
import com.wangzan101.ultronpro.core.tool.ToolExecution
import kotlinx.serialization.json.JsonObject

/** The caller is inserted in the executive entrance (only one step for the model): the end of the user, the final processing before the model is handed over. */
interface FollowUp {
    /** After execution, before guard check: wait for the end of the user (confirmation, inquiry, takeover) to be replaced by the end result; return to null means the mission is cancelled. */
    suspend fun resolve(exec: ToolExecution): ToolExecution? = exec

    /** After guard checking and before recording: return the final result and the content handed to the model (also recorded in the running record). */
    suspend fun present(exec: ToolExecution, verdicts: List<GuardVerdict>): Presented = Presented(exec, exec.content)

    /** Stopped by the confirmation level: after the description is handed over to the model and before it is recorded in the running record. */
    fun refused(content: JsonObject) {}

    /**
     * A step not on screen, but a tool statement ([request] is a declaration for users): Ask the user on the spot and return the user's decision (ok is true when agreed to, but not for the user)
     * The first of these is the "Class of the People" (KK1KT) (see [Risk.taskWide]) which is the "all the same" card.
     */
    suspend fun approve(request: ConfirmationRequest, taskWide: Boolean = false): ToolExecution? = null

    companion object {
        val NONE = object : FollowUp {}
    }
}

data class Presented(val exec: ToolExecution, val content: JsonObject)
