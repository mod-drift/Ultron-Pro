package com.wangzan101.ultronpro.core.safety.guard

import com.wangzan101.ultronpro.core.model.Part
import kotlinx.serialization.json.JsonObject

/** Guarding tools that don't move the screen (like sandboxes), one for each task; Screen guards don't look at these tools. */
interface OffScreenGuard {
    /** The conclusion of a halt; Didn't stop and was null. */
    val stop: GuardVerdict?

    /** When the quota for these tools runs out, they replace the execution results; Unused as null. */
    fun exhausted(tool: String): JsonObject?

    /** Adjust calls based on the remaining quota before execution; No need to adjust and return as is. */
    fun capTimeout(call: Part.ToolCall, args: JsonObject): Part.ToolCall

    /** Conclusions after implementation. */
    fun result(tool: String, args: JsonObject, content: JsonObject): List<GuardVerdict>
}
