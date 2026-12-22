package com.wangzan101.ultronpro.core.testing

import com.wangzan101.ultronpro.core.assembly.knownTools
import com.wangzan101.ultronpro.core.assembly.recordedTools
import com.wangzan101.ultronpro.core.cap.sandbox.SANDBOX
import com.wangzan101.ultronpro.core.cap.web.WEB
import com.wangzan101.ultronpro.core.tool.ToolIndex
import com.wangzan101.ultronpro.core.tool.Verb

/** For testing: Statement of all ULTRON-PRO tools. */
internal val TOOLS: ToolIndex get() = knownTools()

/** For testing: Tool statement for reading running records (the old name before the name change is also recognized). */
internal val RECORDED_TOOLS: ToolIndex get() = recordedTools()

/** For testing: press the tool name to check the actions it performs. */
internal fun verb(name: String): Verb? = TOOLS.verb(name)

/** For testing: the tool names that can be put into do_steps, in the order in the definition. */
internal val BATCHABLE: List<String> get() = TOOLS.names.filter { TOOLS[it]!!.batchable }

/** For testing: the tool name of a set of web pages and sandboxes. */
internal val WEB_TOOLS: Set<String> get() = TOOLS.names.filter { TOOLS[it]!!.capability == WEB }.toSet()
internal val SANDBOX_TOOLS: Set<String> get() = TOOLS.names.filter { TOOLS[it]!!.capability == SANDBOX }.toSet()

internal const val WEB_SCRIPT_TOOL = "web_script"
internal const val INTERACT_TOOL = "web_interact"

/** For testing: the reply without call is the final answer given to the user. */
internal fun answerReply(text: String) =
    com.wangzan101.ultronpro.core.model.ModelReply(listOf(com.wangzan101.ultronpro.core.model.Part.Text(text)), com.wangzan101.ultronpro.core.model.StopReason.EndTurn, null)

/** For testing: The task is completed, the answer is [answer], there is no verification problem (it has been verified, or there is nothing to verify; the source will be tested separately). */
internal fun assertAnswered(answer: String, end: com.wangzan101.ultronpro.core.agent.TaskState) {
    val s = end as? com.wangzan101.ultronpro.core.agent.TaskState.Succeeded ?: throw AssertionError("not succeeded: $end")
    org.junit.Assert.assertEquals(answer, s.answer)
    org.junit.Assert.assertTrue("$end", !s.doubtful && s.unconfirmed.isEmpty())
}
