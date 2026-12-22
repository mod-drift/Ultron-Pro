package com.wangzan101.ultronpro.chat.ui

import org.junit.Assert.assertEquals
import org.junit.Test

/** The placement of the long-press menu in the side bar: if it can be placed at the bottom, put it below; if it cannot be placed, put it on the top; if it cannot be placed, move the row up. Available range 100..1000, row height 50, menu 150, interval 8. */
class ConversationMenuPlacementTest {
    private fun place(rowTop: Float) = placeMenu(rowTop, rowHeight = 50f, menuHeight = 150f, gap = 8f, top = 100f, bottom = 1000f)

    @Test fun roomBelowPutsTheMenuBelow() {
        assertEquals(MenuPlacement(rowTop = 300f, menuTop = 358f, above = false), place(300f))
        // Just in time: 792 + 50 + 8 + 150 = 1000
        assertEquals(MenuPlacement(792f, 850f, above = false), place(792f))
    }

    @Test fun nearTheBottomPutsTheMenuAbove() {
        assertEquals(MenuPlacement(rowTop = 800f, menuTop = 642f, above = true), place(800f))
        assertEquals(MenuPlacement(940f, 782f, above = true), place(940f))
    }

    @Test fun aRowPartlyOffTheUsableAreaIsMovedIn() {
        // Move a line below the status bar to the top of the available range, and the menu below
        assertEquals(MenuPlacement(100f, 158f, above = false), place(60f))
        // Move a line blocked by the keyboard above the bottom of the range available, with the menu above
        assertEquals(MenuPlacement(950f, 792f, above = true), place(990f))
    }

    @Test fun noRoomEitherSideMovesTheRowUp() {
        // Only 100.400 (with a half screen on the keyboard): cannot go up and down, move to 400-150-8-50 = 192, menu below
        assertEquals(MenuPlacement(192f, 250f, above = false), placeMenu(200f, 50f, 150f, 8f, top = 100f, bottom = 400f))
        // No small one can cross the top
        assertEquals(MenuPlacement(100f, 158f, above = false), placeMenu(150f, 50f, 150f, 8f, top = 100f, bottom = 250f))
    }
}
