package com.wangzan101.ultronpro.voice

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackTicketsTest {

    @Test
    fun `New request invalidates old request`() {
        val tickets = PlaybackTickets()
        val first = tickets.begin()
        assertTrue(tickets.owns(first))
        val second = tickets.begin()
        assertFalse(tickets.owns(first))
        assertTrue(tickets.owns(second))
    }

    @Test
    fun `The callback of the old request was discarded when the writing file was completed`() {
        val tickets = PlaybackTickets()
        // First request to start writing (mounting) and second request to follow
        val staleWrite = tickets.begin()
        val freshWrite = tickets.begin()
        // The old file is finished first: it is obsolete and no player is allowed to land
        assertFalse(tickets.owns(staleWrite))
        // New file complete: only it can continue to build MediaPlayer
        assertTrue(tickets.owns(freshWrite))
    }

    @Test
    fun `The echo of the old player was discarded after the voluntary stop`() {
        val tickets = PlaybackTickets()
        val playing = tickets.begin()
        // User stopped; prepare is still on the way to MediaPlayer before returning to onPrepared
        tickets.invalidate()
        assertFalse(tickets.owns(playing))
        // The next playback will get a new generation and will not be affected by this invalidation.
        val next = tickets.begin()
        assertTrue(tickets.owns(next))
    }

    @Test
    fun `I've been counting back and forth in the same generation.`() {
        val tickets = PlaybackTickets()
        val ticket = tickets.begin()
        assertTrue(tickets.owns(ticket))
        assertTrue(tickets.owns(ticket))
    }
}
