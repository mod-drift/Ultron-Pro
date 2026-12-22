package com.wangzan101.ultronpro.core.learn.memory

import com.wangzan101.ultronpro.core.agent.AgentLoop
import com.wangzan101.ultronpro.core.agent.FakeModel
import com.wangzan101.ultronpro.core.assembly.toolDispatcher
import com.wangzan101.ultronpro.core.run.GUEST_VERBS
import com.wangzan101.ultronpro.core.run.RunId
import com.wangzan101.ultronpro.core.run.RunSpec
import com.wangzan101.ultronpro.core.testing.answerReply
import com.wangzan101.ultronpro.core.testing.assertAnswered
import com.wangzan101.ultronpro.core.tool.FakeScreen
import com.wangzan101.ultronpro.core.tool.ToolDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertTrue
import org.junit.Test

/** The group is not the one where the owner talks (only chatting): even if the caller brings the host's memory in, it's the only common tool that doesn't touch the master's data, without any screen. */
class GuestRunToolsTest {
    private val owner = RunSpec(RunId("r"), "goal", "c")
    private fun names(d: ToolDispatcher) = d.definitions().map { it.name }.toSet()
    private fun guest() = toolDispatcher(FakeScreen(), memory = memStore(), utterances = UserUtterances(), runSpec = owner.copy(guest = true))

    @Test fun guestRunKeepsOnlyWhitelistedGeneralTools() {
        val ownerTools = names(toolDispatcher(FakeScreen(), memory = memStore(), utterances = UserUtterances(), runSpec = owner))
        assertTrue("memory_save" in ownerTools)

        val guest = guest()
        val verbs = guest.definitions().map { guest.index.verb(it.name) }
        assertTrue("guest tools: ${names(guest)}", verbs.isNotEmpty() && verbs.all { it in GUEST_VERBS })
    }

    @Test fun guestRunWithoutAnyScreenStillAnswers() = runTest {
        assertAnswered("Hello", AgentLoop(FakeModel(answerReply("Hello")), guest(), "B").run("Hello?"))
    }
}
