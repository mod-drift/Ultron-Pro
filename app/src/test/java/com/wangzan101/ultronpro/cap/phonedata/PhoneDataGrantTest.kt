package com.wangzan101.ultronpro.cap.phonedata

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** The general rules for the authorization of data supplementation on mobile phones: failure to see other applications is not read; the manufacturer's additional permission is counted in the system; and SecurityException does not believe in "seted" records. */
class PhoneDataGrantTest {
    private val own = "com.wangzan101.ultronpro"

    @Test fun appListWithOnlyUltronProIsNotASuccessfulRead() {
        for (list in listOf(listOf(own), emptyList())) {
            try {
                requireOtherApps(list, own) { it }
                fail("a list with no app but ULTRON-PRO must not count as read: $list")
            } catch (_: SecurityException) {
            }
        }
    }

    @Test fun appListWithOtherAppsPassesThrough() {
        val list = listOf(own, "android", "com.android.systemui")
        assertEquals(list, requireOtherApps(list, own) { it })
    }

    @Test fun vendorPermissionsCountOnlyWhereTheSystemDefinesThem() {
        assertEquals(emptyList<String>(), Access.Apps.applicablePermissions { false })
        assertEquals(listOf(GET_INSTALLED_APPS), Access.Apps.applicablePermissions { it == GET_INSTALLED_APPS })
        // Read storage occupancy and use time to see other applications
        assertEquals(listOf(GET_INSTALLED_APPS), Access.Usage.applicablePermissions { true })
        // Original permissions are not affected
        assertEquals(Access.Contacts.permissions, Access.Contacts.applicablePermissions { false })
    }

    @Test fun appOpsAreSetOnceThenSkipped() {
        val first = grantCommands(own, 0, emptyList(), listOf("GET_USAGE_STATS"), opsApplied = false, recheck = false)
        assertEquals(listOf("appops set --user 0 $own GET_USAGE_STATS allow"), first)
        assertTrue(grantCommands(own, 0, emptyList(), listOf("GET_USAGE_STATS"), opsApplied = true, recheck = false).isEmpty())
    }

    /** After being set and then turned off: when a SecurityException is encountered and retried (recheck), the permission operations of each group must be reset. */
    @Test fun recheckReappliesEveryAppOpEvenIfRecordedAsApplied() {
        for (access in Access.entries.filter { it.appOps.isNotEmpty() }) {
            val cmds = grantCommands(own, 10, emptyList(), access.appOps, opsApplied = true, recheck = true)
            assertEquals(access.appOps.map { "appops set --user 10 $own $it allow" }, cmds)
        }
    }

    @Test fun missingRuntimePermissionsAreGrantedEveryTime() {
        val cmds = grantCommands(own, 0, listOf(GET_INSTALLED_APPS), emptyList(), opsApplied = true, recheck = false)
        assertEquals(listOf("pm grant --user 0 $own $GET_INSTALLED_APPS"), cmds)
        assertTrue(grantCommands(own, 0, emptyList(), emptyList(), opsApplied = false, recheck = true).isEmpty())
    }
}
