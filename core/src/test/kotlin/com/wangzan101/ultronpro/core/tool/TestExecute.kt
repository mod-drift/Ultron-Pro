package com.wangzan101.ultronpro.core.tool

import com.wangzan101.ultronpro.core.model.Part
import kotlinx.serialization.json.JsonObject
import com.wangzan101.ultronpro.core.assembly.toolDispatcher

/** Directly drives the distributor in the test (testing the tool itself, excluding the execution sequence); the product code can only obtain the certificate through the execution entrance. */
internal suspend fun ToolDispatcher.execute(call: Part.ToolCall, step: Int? = null, sub: SubActions? = null): ToolExecution =
    execute(call, ActionPass(), step, sub)

/** Ask the declaration of the tool by name in the test (the product code is asked by the distributor of this task). */
internal fun isWritingTool(name: String, @Suppress("UNUSED_PARAMETER") args: JsonObject): Boolean = toolDispatcher(FakeScreen()).writesScreen(name)

internal fun isSandboxTool(name: String): Boolean = toolDispatcher(FakeScreen()).index[name]?.capability == "sandbox"
