package com.wangzan101.ultronpro

import com.wangzan101.ultronpro.core.action.ActionExecutor
import com.wangzan101.ultronpro.core.action.ActionRecorder
import com.wangzan101.ultronpro.core.action.Origin
import com.wangzan101.ultronpro.core.action.execution
import com.wangzan101.ultronpro.core.safety.guard.OperationGuards
import com.wangzan101.ultronpro.core.model.Part
import com.wangzan101.ultronpro.core.run.record.RunSink
import com.wangzan101.ultronpro.core.tool.ToolDispatcher
import com.wangzan101.ultronpro.core.tool.ToolExecution

/** Directly make a tool call in the device test: the same execution entry as the product (no confirmation level, no waiting for lock screen). */
suspend fun ToolDispatcher.runAction(call: Part.ToolCall): ToolExecution =
    ActionExecutor(this, OperationGuards(), null, gate = {}, recorder = ActionRecorder(RunSink.NONE)).run(call, Origin.Model(0)).execution()
