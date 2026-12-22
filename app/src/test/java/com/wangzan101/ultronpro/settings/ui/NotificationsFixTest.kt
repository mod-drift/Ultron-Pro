package com.wangzan101.ultronpro.settings.ui

import com.wangzan101.ultronpro.settings.AccessibilityState
import com.wangzan101.ultronpro.core.device.shell.BuiltinShellStatus
import com.wangzan101.ultronpro.settings.SystemStatus
import org.junit.Assert.assertEquals
import org.junit.Test

/** Sets the first page of the "notices" line without its own page, and points to the right place in the system. */
class NotificationsFixTest {
    private val ok = SystemStatus(34, BuiltinShellStatus.Running, AccessibilityState.On, notificationsAllowed = true)

    @Test fun offAsksForPermission() =
        assertEquals(Fix.AllowNotifications, notificationsFix(ok.copy(notificationsAllowed = false, attentionLowered = true)))

    @Test fun loweredChannelOpensThatChannel() {
        assertEquals(Fix.OpenAttentionChannel, notificationsFix(ok.copy(attentionLowered = true, resultLowered = true)))
        assertEquals(Fix.OpenResultChannel, notificationsFix(ok.copy(resultLowered = true)))
    }

    @Test fun normalOpensSystemNotificationSettings() = assertEquals(Fix.AllowNotifications, notificationsFix(ok))
}
