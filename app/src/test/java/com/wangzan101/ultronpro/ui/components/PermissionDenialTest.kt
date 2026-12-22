package com.wangzan101.ultronpro.ui.components

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PermissionDenialTest {
    private val single = PermissionDenial("p", "k", "android.permission.CAMERA")
    private val pair = PermissionDenial("p", "k", "a", "b")

    /** Has not been rejected (the first or last result is not recorded as rejected): if rationale is false, the system box will pop up as usual without going to the settings page. */
    @Test fun neverDeniedIsNotBlockedEvenWithoutRationale() {
        assertFalse(single.isBlocked(denied = false) { false })
    }

    /** If rejected, the system will no longer ask for an explanation: the system will not pop up the box again and can only go to the App information page. */
    @Test fun deniedWithoutRationaleIsBlocked() {
        assertTrue(single.isBlocked(denied = true) { false })
    }

    /** Rejected, but the system still requires an explanation (rejected once): If you can ask again, it does not count as being blocked. */
    @Test fun deniedWithRationaleCanStillAsk() {
        assertFalse(single.isBlocked(denied = true) { true })
    }

    /** As long as there is one item in a set of permissions that can be asked again, the system box will pop up. */
    @Test fun anyPermissionThatCanStillBeAskedUnblocks() {
        assertFalse(pair.isBlocked(denied = true) { it == "b" })
        assertTrue(pair.isBlocked(denied = true) { false })
    }
}
