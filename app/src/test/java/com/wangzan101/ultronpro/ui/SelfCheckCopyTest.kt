package com.wangzan101.ultronpro.ui

import com.wangzan101.ultronpro.about.Diagnostics
import com.wangzan101.ultronpro.core.selfcheck.Advice
import com.wangzan101.ultronpro.core.selfcheck.CheckResult
import com.wangzan101.ultronpro.core.selfcheck.CheckStatus
import com.wangzan101.ultronpro.core.selfcheck.DeviceFacts
import com.wangzan101.ultronpro.core.selfcheck.SelfCheck
import com.wangzan101.ultronpro.core.selfcheck.SelfCheckReport
import com.wangzan101.ultronpro.core.selfcheck.SelfCheckState
import com.wangzan101.ultronpro.i18n.ChineseTexts
import com.wangzan101.ultronpro.selfcheck.ui.SelfCheckCopy
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class SelfCheckCopyTest {
    @get:Rule val texts = ChineseTexts()

    private val jargon = listOf("shell", "Binder", "uid", "adb", "SDK", "ABI")

    /** The report uses the same set of dissensitisations: IP, port, mailbox, and proofed values. */
    @Test
    fun reportIsSanitizedLikeDiagnostics() {
        val facts = DeviceFacts("Acme", "Phone 7", "14", 34, listOf("arm64-v8a"), 8L shl 30, 1080, 2400, true, "0.1.21", "abc1234")
        val state = SelfCheckState(
            SelfCheckState.Phase.Done,
            SelfCheck.entries.map { CheckResult(it, CheckStatus.Pass, "ok") }.toMutableList().also {
                it[SelfCheck.HELPER.ordinal] = CheckResult(SelfCheck.HELPER, CheckStatus.Fail, "connect 192.168.1.20:37011 failed, token=abcdef123456 me@example.com", Advice.Error)
            },
            facts, 30_000,
        )
        val text = SelfCheckReport.render(state, Diagnostics::sanitize)
        assertFalse(text.contains("192.168"))
        assertFalse(text.contains("me@example.com"))
        assertFalse(text.contains("abcdef123456"))
        assertTrue(text.contains("3 helper: FAIL — connect <ip> failed"))
    }

    /** The key was rejected by the system (#1107): The sentence in item 7 clearly states the reason (lack of permission to inject the key), and then attaches which switch to change in the developer options; no jargon. */
    @Test
    fun keyInjectDeniedSaysWhyAndWhereToFixIt() {
        val line = SelfCheckCopy.line(CheckResult(SelfCheck.ACTIONS, CheckStatus.Fail, "back failed", Advice.KeyInjectDenied))
        assertTrue(line, line.contains("No permission to inject keys"))
        // The unit tests can't read the machine
        assertTrue(line, line.contains("Developer Options"))
        jargon.forEach { assertFalse("「$it」 in: $line", line.contains(it, ignoreCase = true)) }
    }
}
