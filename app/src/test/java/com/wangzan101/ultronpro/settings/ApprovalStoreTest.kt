package com.wangzan101.ultronpro.settings

import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ApprovalStoreTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun unreadableFileFallsBackToTheDefault() {
        val f = tmp.root.resolve("a.json").apply { writeText("{not json") }
        // Missing or corrupted settings must not silently enable autonomy: default is ask first.
        assertFalse(ApprovalStore(f).autonomous.value)
    }

    @Test fun olderFilesKeepTheirAutonomousSwitch() {
        // The old version also contains approval slots and permanent authorization: no, read only the /
        val f = tmp.root.resolve("a.json").apply {
            writeText("""{"mode": "AUTO", "autonomous":true, "grants":[("action": "send" , "app": "com.chat", "target": "Stand 3", "element": "Send"}""")
        }
        assertTrue(ApprovalStore(f).autonomous.value)
        ApprovalStore(f).setAutonomous(false)
        assertFalse("mode" in f.readText() || "grants" in f.readText())
    }

    /** A section starting from the inquiry (the default is autonomous, these items test how to follow each task when changing the switch). */
    private fun control() = ApprovalControl(ApprovalStore(tmp.root.resolve("a.json"))).also { it.setAutonomous(false) }

    @Test fun askFirstIsTheDefaultAndAChoiceSurvivesARestart() {
        val f = tmp.root.resolve("a.json")
        assertFalse(ApprovalStore(f).autonomous.value)
        ApprovalControl(ApprovalStore(f)).setAutonomous(true)
        val again = ApprovalStore(f)
        assertTrue(again.autonomous.value)
        assertFalse(tmp.root.resolve("a.json.tmp").exists())
        ApprovalControl(again).setAutonomous(false)
        assertFalse(ApprovalStore(f).autonomous.value)
    }

    @Test fun everyRunHasAGateBecauseMandatoryApprovalNeverSkipsIt() {
        val c = control()
        val ask = c.start()
        assertFalse(ask.startedAutonomous)
        assertFalse(ask.autonomous())
        assertNotNull(ask.gate())
        c.setAutonomous(true)
        val auto = c.start()
        assertTrue(auto.startedAutonomous)
        assertTrue(auto.autonomous())
        assertNotNull("autonomous mode still needs the gate for mandatory approvals", auto.gate())
    }

    @Test fun remoteRunsAlwaysAskAndIgnoreTheSwitch() {
        val c = control()
        c.setAutonomous(true)
        // Computers sent by MCP: Switches are open and started on enquiry, and stop-to-go switches are not followed
        val remote = c.start(alwaysAsk = true)
        assertFalse(remote.startedAutonomous)
        assertFalse(remote.autonomous())
        assertNotNull(remote.gate())
        c.setAutonomous(false)
        c.setAutonomous(true)
        assertFalse(remote.autonomous())
    }

    @Test fun switchingFollowsEveryRunningTask() {
        val c = control()
        val a = c.start()
        val b = c.start()
        c.setAutonomous(true)
        // The running tasks are not subject to payment from the next step; they start with the relevant cards, which is the same
        assertTrue(a.autonomous())
        assertTrue(b.autonomous())
        assertFalse(a.startedAutonomous)
        c.setAutonomous(false)
        assertFalse(a.autonomous())
        assertFalse(b.autonomous())
        // After that, you don't touch the mission; next mission starts with a new switch
        c.end(a)
        c.setAutonomous(true)
        assertFalse(a.autonomous())
        assertTrue(b.autonomous())
        assertTrue(c.start().startedAutonomous)
    }
}
