package com.wangzan101.ultronpro.core.run

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RunProvenanceOwnerTest {
    // The submissions follow its main mission: the main computer mission of the main mission, the group chatting or the computer
    @Test fun childFollowsItsParent() {
        assertTrue(RunProvenance(RunOrigin.Child, Attendance.Unattended, ownerParent = true).ownerTask)
        assertFalse(RunProvenance(RunOrigin.Child, Attendance.Unattended, ownerParent = false).ownerTask)
        assertFalse(RunProvenance(RunOrigin.Child, Attendance.Unattended, groupChat = true, ownerParent = true).ownerTask)
    }
}
