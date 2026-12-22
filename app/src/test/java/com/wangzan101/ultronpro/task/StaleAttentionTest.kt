package com.wangzan101.ultronpro.task

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StaleAttentionTest {
    // The "need you" notification from users like the job is buttoned: the kind that goes away
    @Test fun attentionNotificationWithButtonsIsStale() {
        assertTrue(TaskService.staleAttention(TaskService.CHANNEL_ATTENTION, hasActions = true))
    }

    // There is no button on the same channel to save to the user; notification on other channels (timeline with button, result notification) does not touch
    @Test fun guardAndOtherChannelsStay() {
        assertFalse(TaskService.staleAttention(TaskService.CHANNEL_ATTENTION, hasActions = false))
        assertFalse(TaskService.staleAttention(TaskService.CHANNEL_PROGRESS, hasActions = true))
        assertFalse(TaskService.staleAttention(TaskService.CHANNEL_RESULT, hasActions = true))
        assertFalse(TaskService.staleAttention(null, hasActions = true))
    }
}
