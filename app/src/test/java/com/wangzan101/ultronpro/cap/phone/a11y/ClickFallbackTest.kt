package com.wangzan101.ultronpro.cap.phone.a11y

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ClickFallbackTest {
    private val w = 1080
    private val h = 2400

    @Test fun picksSmallestClickableTargetContainingPoint() {
        val card = ClickFallback.Candidate("card", 0, 200, 1080, 600, label = "Repository card")
        val star = ClickFallback.Candidate("star", 900, 240, 1040, 360, label = "Star")
        assertEquals("star", ClickFallback.pickTarget(960, 300, w, h, listOf(card, star)))
    }

    @Test fun rejectsLargeContainerScrollableAndWebView() {
        val fullScreen = ClickFallback.Candidate("root", 0, 0, 1080, 2200, label = "Container")
        val tallPane = ClickFallback.Candidate("tall", 0, 0, 500, 1300, label = "HalfHeight")
        val list = ClickFallback.Candidate("list", 0, 200, 1080, 500, scrollable = true)
        val web = ClickFallback.Candidate("web", 0, 200, 1080, 500, webView = true)
        assertNull(ClickFallback.pickTarget(200, 300, w, h, listOf(fullScreen, tallPane, list, web)))
    }

    @Test fun outwardButtonsAreNotRetriedOnSecondChannel() {
        assertTrue(ClickFallback.mayBeOutward("Send", null))
        assertTrue(ClickFallback.mayBeOutward("Immediate payment", null))
        assertTrue(ClickFallback.mayBeOutward("Delete", null))
        assertTrue(ClickFallback.mayBeOutward("Confirm", null))
        assertTrue(ClickFallback.mayBeOutward("Submit", null))
        assertTrue(ClickFallback.mayBeOutward(null, "com.app:id/btn_send"))
        assertTrue(ClickFallback.mayBeOutward(null, "com.app:id/confirmButton"))

        assertFalse(ClickFallback.mayBeOutward("Search", "com.github.android:id/search"))
        assertFalse(ClickFallback.mayBeOutward("Repositories", null))
        assertFalse(ClickFallback.mayBeOutward("Settings", "com.app:id/settings_tab"))

        // The name of the point control is also given: the unreversible decision before the point is not to be seen as the sum of the sum of the sum, and the unnamed container is linked to the word of the subpoint
        assertTrue(ClickFallback.mayBeOutward("Send message to Alice Johnson", null))
        assertTrue(ClickFallback.mayBeOutward("Immediate payment of ¥1,299.00 (including freight charges ¥12.00)", null))
        // Long text that cannot be clicked will not be blocked; switch words will be included according to the inclusion ratio, and long ones will not be checked.
        assertFalse(ClickFallback.mayBeOutward("Post-processing runs on every frame before it is shown", null, clickable = false))
        assertFalse(ClickFallback.mayBeOutward("Focus on our public domain, and send the latest open-source projects and tool sessions every week", null))

        val sendBtn = ClickFallback.Candidate("send", 800, 2100, 1040, 2220, label = "Send")
        assertNull(ClickFallback.pickTarget(900, 2160, w, h, listOf(sendBtn)))
    }

    /** Clicking the switch button for the second time will turn it back to the newly opened state (the self-drawn icon will not change on the screen), and can only be stopped by name. */
    @Test fun statefulTogglesAreNotRetriedOnSecondChannel() {
        assertTrue(ClickFallback.mayBeOutward("Collection", null))
        assertTrue(ClickFallback.mayBeOutward("Subject", null))
        assertTrue(ClickFallback.mayBeOutward("12", null))
        assertTrue(ClickFallback.mayBeOutward("Mute", null))
        assertTrue(ClickFallback.mayBeOutward("Answer", null))
        assertTrue(ClickFallback.mayBeOutward("Follow", null))
        assertTrue(ClickFallback.mayBeOutward(null, "com.app:id/btn_follow"))
        assertTrue(ClickFallback.mayBeOutward(null, "com.app:id/likeButton"))

        assertFalse(ClickFallback.mayBeOutward("Refresh", "com.app:id/refresh"))
        assertFalse(ClickFallback.mayBeOutward("Repositories", null))
    }
}
