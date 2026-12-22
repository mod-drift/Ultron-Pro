package com.wangzan101.ultronpro.proactive

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppAutoPickTest {
    // When it is open: never changed, the list is empty, the default text message is selected; the changed, the chosen is not moved
    @Test fun enablingPreselectsTheDefaultSmsAppOnlyForAnUntouchedList() {
        assertEquals(setOf("com.sms"), AppAutoPick.onEnable(edited = false, current = emptySet(), defaultSms = "com.sms"))
        assertEquals(emptySet<String>(), AppAutoPick.onEnable(edited = false, current = emptySet(), defaultSms = null))
        assertNull(AppAutoPick.onEnable(edited = true, current = emptySet(), defaultSms = "com.sms"))
        assertNull(AppAutoPick.onEnable(edited = false, current = setOf("com.a"), defaultSms = "com.sms"))
    }

    // Message is identified by the Anjo type or session style, as any App
    @Test fun messagesAreRecognisedByCategoryOrMessagingStyle() {
        assertTrue(AppAutoPick.isMessage("msg", null))
        assertTrue(AppAutoPick.isMessage(null, "android.app.Notification\$MessagingStyle"))
        assertFalse(AppAutoPick.isMessage("email", "android.app.Notification\$BigTextStyle"))
        assertFalse(AppAutoPick.isMessage(null, null))
    }

    // App, which is only transmitted when automatically selected; ULTRON-PRO, which is not; user changed (no more automatic)
    @Test fun onlyMessagingAppsAreAddedWhileAuto() {
        assertTrue(AppAutoPick.adds(auto = true, pkg = "com.chat", allowed = emptySet(), message = true))
        assertFalse(AppAutoPick.adds(auto = true, pkg = "com.shop", allowed = emptySet(), message = false))
        assertFalse(AppAutoPick.adds(auto = false, pkg = "com.chat", allowed = emptySet(), message = true))
        assertFalse(AppAutoPick.adds(auto = true, pkg = "com.chat", allowed = setOf("com.chat"), message = true))
        assertFalse(AppAutoPick.adds(auto = true, pkg = "com.wangzan101.ultronpro", allowed = emptySet(), message = true))
    }
}
