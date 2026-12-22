package com.wangzan101.ultronpro.task

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WebPreviewTest {
    // Read only the pages in the backstage temporary label: the pages are not labelled, not on the web pages, and the windows are not available (previously they were white-faced)
    @Test fun backgroundReadsAloneDoNotOpenThePreview() {
        val p = WebPreview.of(onWeb = true, hasTab = false, handedOver = false)
        assertEquals(WebPreview.NoPage, p)
        assertFalse(p.open)
    }

    // Opens visible pages:
    @Test fun aVisibleTabShowsItsFrames() {
        val p = WebPreview.of(onWeb = true, hasTab = true, handedOver = false)
        assertEquals(WebPreview.Frames, p)
        assertTrue(p.open)
    }

    // Pages in the hands of users: still on the web page, no images
    @Test fun handedOverPageStaysOpenWithoutFrames() {
        val p = WebPreview.of(onWeb = true, hasTab = true, handedOver = true)
        assertEquals(WebPreview.Hidden, p)
        assertTrue(p.open)
    }

    @Test fun notOnTheWebIsOff() {
        assertEquals(WebPreview.Off, WebPreview.of(onWeb = false, hasTab = true, handedOver = false))
        assertEquals(WebPreview.Off, WebPreview.of(onWeb = false, hasTab = false, handedOver = true))
    }
}
