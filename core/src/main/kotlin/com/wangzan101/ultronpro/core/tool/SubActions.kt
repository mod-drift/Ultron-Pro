package com.wangzan101.ultronpro.core.tool

import com.wangzan101.ultronpro.core.model.Part

/**
 * One action in the tool (page script) of the immobile interface returns to loop execution: guarding, locking screen level, irreversibility check, and running log—all the same as when the model calls this tool alone.
 * If blocked and not executed, the result is error confirmation_required / guard_stopped / target_unresolved, and executed is false.
 */
fun interface SubActions {
    suspend fun run(call: Part.ToolCall): ToolExecution
}
