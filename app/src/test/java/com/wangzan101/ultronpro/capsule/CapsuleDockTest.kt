package com.wangzan101.ultronpro.capsule

import com.wangzan101.ultronpro.cap.phone.a11y.OverlayArea
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CapsuleDockTest {
    // 1000×2000 screen, status bar 80, bottom gesture bar 40; visible capsule distance 30, top and bottom 20, shadow edge 10
    private val area = DockArea.of(OverlayArea(1000, 2000, insetTop = 80, insetBottom = 40), margin = 30, gap = 20, room = 10)

    @Test fun areaAvoidsBarsAndKeepsMargins() {
        assertEquals(DockArea(1000, left = 20, top = 90, right = 980, bottom = 1950, edgeLeft = -10, edgeRight = 1010), area)
    }

    @Test fun fractionAndYRoundTrip() {
        assertEquals(90, CapsuleDocking.y(0f, area, 100))
        assertEquals(1850, CapsuleDocking.y(1f, area, 100))
        assertEquals(970, CapsuleDocking.y(0.5f, area, 100))
        assertEquals(0.5f, CapsuleDocking.fraction(970, area, 100), 0.001f)
        // Overstacked
        assertEquals(0f, CapsuleDocking.fraction(-500, area, 100))
        assertEquals(1f, CapsuleDocking.fraction(5000, area, 100))
        assertEquals(90, CapsuleDocking.y(-3f, area, 100))
    }

    @Test fun sameFractionAfterRotation() {
        val landscape = DockArea.of(OverlayArea(2000, 1000, insetLeft = 80, insetTop = 40), margin = 30, gap = 20, room = 10)
        val f = CapsuleDocking.fraction(CapsuleDocking.y(0.25f, area, 100), area, 100)
        val y = CapsuleDocking.y(f, landscape, 100)
        // Screen: Up 50, Down 990, a quarter of 840
        assertEquals(50 + 210, y)
        // Liu Hai is left: clear it when the left docks
        assertEquals(100, CapsuleDocking.dockedX(DockSide.Left, landscape, 200))
        assertEquals(1780, CapsuleDocking.dockedX(DockSide.Right, landscape, 200))
    }

    @Test fun tallerWindowMovesUpToFit() {
        // Card 600 high, from the capsule high
        assertEquals(1950 - 600, CapsuleDocking.fitY(CapsuleDocking.y(1f, area, 100), area, 600))
        assertEquals(500, CapsuleDocking.fitY(500, area, 600))
        // It's bigger than the whole area: the top
        assertEquals(90, CapsuleDocking.fitY(500, area, 5000))
    }

    @Test fun dragStopsAtTheScreenEdge() {
        assertEquals(-10, CapsuleDocking.dragX(-300, area, 200))
        assertEquals(1010 - 200, CapsuleDocking.dragX(5000, area, 200))
        assertEquals(400, CapsuleDocking.dragX(400, area, 200))
    }

    @Test fun tuckedBallStartsAtThePhysicalEdge() {
        // Drag one out of the semicircle against the real edge (visible starting from 0 to 1000), and then follow the hand from here
        assertEquals(-10, CapsuleDocking.tuckedX(DockSide.Left, area, 56))
        assertEquals(1010 - 56, CapsuleDocking.tuckedX(DockSide.Right, area, 56))
        assertEquals(-10, CapsuleDocking.dragX(CapsuleDocking.tuckedX(DockSide.Left, area, 56) - 400, area, 56))
        assertEquals(1010 - 56, CapsuleDocking.dragX(CapsuleDocking.tuckedX(DockSide.Right, area, 56) + 400, area, 56))
    }

    @Test fun releaseSnapsToTheNearestSide() {
        assertEquals(CapsuleDock(DockSide.Left, 0f), CapsuleDocking.release(250, 90, 200, 100, area))
        assertEquals(DockSide.Right, CapsuleDocking.release(450, 500, 200, 100, area).side)
        assertEquals(DockSide.Left, CapsuleDocking.release(380, 500, 200, 100, area).side)
        assertEquals(20, CapsuleDocking.dockedX(DockSide.Left, area, 200))
        assertEquals(780, CapsuleDocking.dockedX(DockSide.Right, area, 200))
        // Liu Hai moves away from the left side with different widths: 100 to the left, 20 to the right
        val lopsided = DockArea.of(OverlayArea(2000, 1000, insetLeft = 80, insetTop = 40), margin = 30, gap = 20, room = 10)
        assertEquals(100, CapsuleDocking.edgeOffset(DockSide.Left, lopsided))
        assertEquals(20, CapsuleDocking.edgeOffset(DockSide.Right, lopsided))
    }

    @Test fun keyboardPushesTheRangeUp() {
        // The input method is above 1200: the visible part is away from it 20
        val up = area.above(1200, gap = 20, room = 10)
        assertEquals(1190, up.bottom)
        assertEquals(1190 - 600, CapsuleDocking.fitY(CapsuleDocking.y(1f, area, 100), up, 600))
        assertEquals(area, area.above(null, 20, 10))
        // Input method is higher than the manageable range: do not cross the top
        assertEquals(area.top, area.above(10, 20, 10).bottom)
    }

    @Test fun keyboardDragSavesTheReleaseHeightInTheFullArea() {
        val up = area.above(1200, gap = 20, room = 10)
        val releaseY = 900
        val dock = CapsuleDocking.release(450, releaseY, 200, 100, up, fractionArea = area)

        // The release ratio is marked by the full area; the place after the paste is finished is returned to the height of the release, as is the no-amotion direct place
        assertEquals((releaseY - area.top) / (area.bottom - area.top - 100).toFloat(), dock.fraction, 0.0001f)
        assertEquals(releaseY, CapsuleDocking.y(dock.fraction, area, 100))
        assertEquals(releaseY, CapsuleDocking.fitY(CapsuleDocking.y(dock.fraction, area, 100), up, 100))
        // Enter method to recover and return to this height
        assertEquals(releaseY, CapsuleDocking.fitY(CapsuleDocking.y(dock.fraction, area, 100), area, 100))

        // The switch screen is still used in the same full area ratio and is then caught by the new direction input method
        val landscape = DockArea.of(OverlayArea(2000, 1000, insetLeft = 80, insetTop = 40), margin = 30, gap = 20, room = 10)
        val landscapeUp = landscape.above(600, gap = 20, room = 10)
        val rotatedY = CapsuleDocking.y(dock.fraction, landscape, 100)
        assertEquals(rotatedY, CapsuleDocking.fitY(rotatedY, landscapeUp, 100))
    }

    @Test fun cardKeepsTheTallestImeOfThisRound() {
        val jump = 300
        // Input method pop-up: Upside 1200, write down
        assertEquals(1200, CapsuleDocking.tallestImeTop(null, 1200, jump))
        // One more line of candidates for spelling (Keyboards higher, top to 1120): Follow immediately, the card does not stay behind the input method
        assertEquals(1120, CapsuleDocking.tallestImeTop(1200, 1120, jump))
        // Candidate rows are taken back (return to 1200 above): only one row shorter, no more
        assertEquals(1120, CapsuleDocking.tallestImeTop(1120, 1200, jump))
        // Replace with a higher input method (less than a threshold): Neither
        assertEquals(1120, CapsuleDocking.tallestImeTop(1120, 1400, jump))
        // It's a lot shorter to change the face panel: yes, the card is back
        assertEquals(1500, CapsuleDocking.tallestImeTop(1120, 1500, jump))
        // Put it away: Clear it and re-link it next time
        assertNull(CapsuleDocking.tallestImeTop(1500, null, jump))
    }

    // ---------- Card ----------

    /** The tallest card (visible 1160 high) along with the window height of the upper and lower shadow sides. */
    private val full = 1160 + 20

    @Test fun cardCapIsAShareOfTheScreen() {
        // 2000 high screen: up to 58%, it can fit in it (dialogue cards are only this high, task cards are at most this high)
        assertEquals(1160, CardDocking.maxHeight(2000, area, room = 10))
        // Input method pop-up (top 1200): Over it, the middle is shorter
        val up = area.above(1200, gap = 20, room = 10)
        assertEquals(1190 - 90 - 20, CardDocking.maxHeight(2000, up, room = 10))
        // Screen: Altitude by screen
        val landscape = DockArea.of(OverlayArea(2000, 1000, insetLeft = 80, insetTop = 40), margin = 30, gap = 20, room = 10)
        assertEquals(580, CardDocking.maxHeight(1000, landscape, room = 10))
    }

    @Test fun cardTopFollowsItsFraction() {
        // The top is placed proportionally between 90..(1950 - the highest card): the highest card is in the middle, top and bottom
        assertEquals(90 + 340, CardDocking.y(0.5f, area, area, full, full))
        assertEquals(90, CardDocking.y(0f, area, area, full, full))
        assertEquals(1950 - full, CardDocking.y(1f, area, area, full, full))
        // Same ratio after switch
        val landscape = DockArea.of(OverlayArea(2000, 1000, insetLeft = 80, insetTop = 40), margin = 30, gap = 20, room = 10)
        assertEquals(50 + 170, CardDocking.y(0.5f, landscape, landscape, 600, 600))
    }

    @Test fun shorterTaskCardSharesTheTopWithTheChatCard() {
        // The task card is only 500 high according to the content: the top is the same as the dialogue card of the same proportion, and the bottom is shorter
        for (f in listOf(0f, 0.3f, 0.5f, 1f)) {
            assertEquals(CardDocking.y(f, area, area, full, full), CardDocking.y(f, area, area, full, 500))
        }
        // In the past, the fixed high card recording ratio was used as the above ratio to read: the dialogue cards were returned to their original positions.
        assertEquals(CapsuleDocking.y(0.7f, area, full), CardDocking.y(0.7f, area, area, full, full))
    }

    @Test fun switchingCardsKeepsTheTopAndShiftsUpOnlyWhenItOverflows() {
        val top = CardDocking.y(1f, area, area, full, 500)
        //The task card is replaced by a dialogue card: it can be placed down, the top does not move, and the bottom grows
        assertEquals(top, CardDocking.y(1f, area, area, full, full))
        // Input method popup (top 1200): Short card stays unscathed, dialogue card (short to 1100+ Shadow) moves up to just drop
        val up = area.above(1200, gap = 20, room = 10)
        val shortTop = CardDocking.y(0f, area, up, full, 500)
        assertEquals(90, shortTop)
        assertEquals(90 + 204, CardDocking.y(0.3f, area, up, full, 500))
        assertEquals(1190 - 700, CardDocking.y(1f, area, up, full, 700))
        assertEquals(90, CardDocking.y(0.5f, area, up, full, 1100))
    }

    @Test fun cardDragStaysOnScreenAndRemembersTheTopFraction() {
        assertEquals(90, CardDocking.dragY(430, -1000f, area, area, full, full))
        assertEquals(1950 - full, CardDocking.dragY(430, 2000f, area, area, full, full))
        assertEquals(530, CardDocking.dragY(430, 100f, area, area, full, full))
        // Short task cards are dragged down: they're parked up there where the talking cards can be put, and they're not recorded in range
        assertEquals(1950 - full, CardDocking.dragY(430, 2000f, area, area, full, 500))
        assertEquals(1f, CardDocking.release(1950 - full, area, full))
        assertEquals(0.5f, CardDocking.release(430, area, full), 0.001f)
        // Press range of input method: the input method is collected and is still in place, as is the other height
        assertEquals(430, CardDocking.y(CardDocking.release(430, area, full), area, area, full, full))
        assertEquals(430, CardDocking.y(CardDocking.release(430, area, full), area, area, full, 500))
        // Drag when entering method pops up: Not a single one above it
        val up = area.above(1200, gap = 20, room = 10)
        assertEquals(1190 - 500, CardDocking.dragY(430, 2000f, area, up, full, 500))
    }
}
