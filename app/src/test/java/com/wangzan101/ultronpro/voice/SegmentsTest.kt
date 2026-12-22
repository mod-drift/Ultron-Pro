package com.wangzan101.ultronpro.voice

import org.junit.Assert.assertEquals
import org.junit.Test

class SegmentsTest {
    @Test
    fun chineseSegmentsJoinWithoutSpace() {
        val s = Segments()
        assertEquals("Help me", s.partial("Help me"))
        s.segmentDone("Get me a ticket")
        assertEquals("Order me a ticket tomorrow", s.partial("Tomorrow"))
    }

    @Test
    fun englishSegmentsJoinWithOneSpace() {
        val s = Segments()
        s.segmentDone("book a")
        assertEquals("book a train", s.partial("train"))
        s.segmentDone("train")
        assertEquals("book a train", s.full())
    }

    @Test
    fun fullTrimsAndIncludesPendingPartial() {
        val s = Segments()
        s.segmentDone("  hello ")
        s.partial(" world  ")
        assertEquals("hello world", s.full())
    }

    @Test
    fun blankSegmentsAreIgnored() {
        val s = Segments()
        s.segmentDone("Hello")
        s.segmentDone("")
        assertEquals("Hello", s.full())
    }

    @Test
    fun partialSplitsLastFourCodePointsAsTail() {
        assertEquals(SpeechEvent.Partial("Order for me", "Tomorrow afternoon"), Segments.split("Book me tomorrow afternoon"))
        assertEquals(SpeechEvent.Partial("", "hi"), Segments.split("hi"))
        // Emoticons in two UTF-16 units, by code points
        assertEquals(SpeechEvent.Partial("a", "b😀cd"), Segments.split("ab😀cd"))
    }
}
