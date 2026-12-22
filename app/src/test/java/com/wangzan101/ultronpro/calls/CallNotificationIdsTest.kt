package com.wangzan101.ultronpro.calls

import org.junit.Assert.assertEquals
import org.junit.Test

class CallNotificationIdsTest {
    /** The notifications with the same number sent later will override the notifications sent first: several notifications that appear at the same time in the call each have their own number. */
    @Test fun standbyAndOwnerAskUseTheirOwnIds() {
        val ids = mapOf(
            "CallStandbyService" to CallStandbyService.NOTIFICATION_ID,
            "OwnerAskNotifier" to OwnerAskNotifier.NOTIFICATION_ID,
        )
        assertEquals(ids.toString(), ids.size, ids.values.toSet().size)
    }
}
