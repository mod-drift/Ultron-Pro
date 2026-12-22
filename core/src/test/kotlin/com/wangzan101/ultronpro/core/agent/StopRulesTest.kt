package com.wangzan101.ultronpro.core.agent

import com.wangzan101.ultronpro.core.safety.guard.GuardCode
import com.wangzan101.ultronpro.core.safety.guard.GuardVerdict
import com.wangzan101.ultronpro.core.safety.guard.Severity
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The result of the injection of invalid / anti-automic interface (Weblin, GitHub client, etc.) from the self-drawn-out of /: To tell users that "the application is not automated," the user is not able to respond to the problem
 * The blogger says that the government is not going to be able to read the control, but rather that it is not just saying "not reading the control".
 */
class StopRulesTest {
    @Test fun treeBlindNoProgressSaysAppUnresponsive() {
        val v = GuardVerdict(GuardCode.NoProgress, Severity.Stop, buildJsonObject { put("treeBlind", true) })
        assertTrue(StopRules.guard(v).reason.contains("No response"))
    }

    @Test fun plainNoProgressKeepsGenericMessage() {
        val v = GuardVerdict(GuardCode.NoProgress, Severity.Stop, buildJsonObject { put("unchanged", 3) })
        assertTrue(StopRules.guard(v).reason.contains("The picture has not changed"))
    }

    /** Each code has its own description, and does not fall into the general "activated operational protection". */
    @Test fun everyGuardCodeHasItsOwnReason() {
        for (code in GuardCode.entries) {
            val end = StopRules.guard(GuardVerdict(code, Severity.Stop, buildJsonObject { }))
            assertTrue("$code", end.reason.contains(code.wire))
            assertTrue("$code", (end.code as FailureCode.GuardStop).code == code)
        }
        val circling = listOf(GuardCode.SameState, GuardCode.StateCycle).map { StopRules.guard(GuardVerdict(it, Severity.Stop, buildJsonObject { })) }
        assertTrue(circling.all { (it.code as FailureCode.GuardStop).why == GuardWhy.Circling })
    }
}
