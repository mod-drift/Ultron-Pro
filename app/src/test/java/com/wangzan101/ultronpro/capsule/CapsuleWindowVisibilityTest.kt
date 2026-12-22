package com.wangzan101.ultronpro.capsule

import org.junit.Assert.assertEquals
import org.junit.Test

class CapsuleWindowVisibilityTest {
    @Test fun finishingCloseHidesTheCardRegardlessOfAnimationProgress() {
        assertEquals(
            CapsuleWindowVisibility(capsule = true, card = false),
            capsuleWindowVisibility(expanded = false, cardOut = false, closing = false, arcOpen = false),
        )
    }

    @Test fun capsuleStaysVisibleUntilTheCardStartsOpening() {
        assertEquals(
            CapsuleWindowVisibility(capsule = true, card = true),
            capsuleWindowVisibility(expanded = true, cardOut = false, closing = false, arcOpen = false),
        )
        assertEquals(
            CapsuleWindowVisibility(capsule = false, card = true),
            capsuleWindowVisibility(expanded = true, cardOut = true, closing = false, arcOpen = false),
        )
    }

    @Test fun capsuleReturnsWhileTheCardIsClosing() {
        assertEquals(
            CapsuleWindowVisibility(capsule = true, card = true),
            capsuleWindowVisibility(expanded = true, cardOut = true, closing = true, arcOpen = false),
        )
    }

    @Test fun capsuleHidesWhileArcIsOpen() {
        assertEquals(false, capsuleWindowVisibility(false, false, false, arcOpen = true).capsule)
        // ♪ The fan ♪ ♪ The capsules come back ♪
        assertEquals(true, capsuleWindowVisibility(false, false, false, arcOpen = false).capsule)
    }

    @Test fun capsuleReturnsAsSoonAsTheArcStartsClosing() {
        // The pull-up is still on (the sector window still exists): The capsule has returned, the button has been turned back
        assertEquals(true, capsuleWindowVisibility(false, false, false, arcOpen = true, arcClosing = true).capsule)
        // Click the status entry from the sector: the capsule is still there before the card comes out
        assertEquals(
            CapsuleWindowVisibility(capsule = true, card = true),
            capsuleWindowVisibility(expanded = true, cardOut = false, closing = false, arcOpen = true, arcClosing = true),
        )
    }

    @Test fun capsuleStaysHiddenFromAnEntryTapUntilTheCardIsOut() {
        // The entrance to the card: the fan is closed, the card is not out yet. The capsule is not coming back for a flash
        assertEquals(
            CapsuleWindowVisibility(capsule = false, card = false),
            capsuleWindowVisibility(expanded = false, cardOut = false, closing = false, arcOpen = false, launching = true),
        )
        assertEquals(
            CapsuleWindowVisibility(capsule = false, card = true),
            capsuleWindowVisibility(expanded = true, cardOut = false, closing = false, arcOpen = false, launching = true),
        )
        // The cards come out and they're gonna be the same; the capsules come back as they go back
        assertEquals(
            CapsuleWindowVisibility(capsule = true, card = true),
            capsuleWindowVisibility(expanded = true, cardOut = true, closing = true, arcOpen = false, launching = false),
        )
    }
}
