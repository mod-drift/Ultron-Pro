package com.wangzan101.ultronpro.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SystemPermissionsTest {
    /** The only thing that is not available is the one that is missing: the privileges it needs when it is not functioning, and the "optimised" battery is not working. */
    @Test
    fun onlyUsedAndOffCountsAsMissing() {
        assertTrue(PermissionRow(SystemPermission.Phone, PermissionLevel.Off, used = true).missing)
        assertFalse(PermissionRow(SystemPermission.Phone, PermissionLevel.Off, used = false).missing)
        assertFalse(PermissionRow(SystemPermission.Battery, PermissionLevel.Partly, used = true).missing)
        assertFalse(PermissionRow(SystemPermission.ExactAlarm, PermissionLevel.On, used = true).missing)
    }

    /** The four items that are always used for work are in the upper group, and the rest are needed when the functions are used. */
    @Test
    fun groups() {
        assertEquals(
            listOf(SystemPermission.Accessibility, SystemPermission.Notifications, SystemPermission.Battery, SystemPermission.ExactAlarm),
            SystemPermission.entries.filter { it.always },
        )
    }
}
