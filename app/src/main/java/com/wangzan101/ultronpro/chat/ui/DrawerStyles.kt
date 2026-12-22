package com.wangzan101.ultronpro.chat.ui


import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.foundation.layout.size

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import com.wangzan101.ultronpro.ui.theme.UltronProType
import com.wangzan101.ultronpro.ui.theme.UltronProShapes

internal const val MENU_IN_MS = 200
internal const val MENU_OUT_MS = 140
internal val DrawerWidth = 360.dp

/** The card is first shortened vertically, and the outline remains an arc on the screen, without pressing the upper and lower corners into an ellipse. */
internal class DrawerCardShape(private val progress: Float) : Shape {
    override fun createOutline(size: androidx.compose.ui.geometry.Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val radius = with(density) { 32.dp.toPx() } * progress
        return Outline.Rounded(RoundRect(
            rect = Rect(Offset.Zero, size),
            cornerRadius = CornerRadius(radius, radius / (1f - 0.04f * progress)),
        ))
    }
}
internal val NavShape = UltronProShapes.Chip

// The dimensions of the sidebar are taken from here. The two lines on the left: 24 is for icon columns, section titles, and common conversations; 60 is for navigation text, project names, conversations in the project, and search prompts.
// The right line: 24, to the right, gear, tweak, new, +, time is here.
internal val DrawerEdge = 24.dp
internal val DrawerTextLine = 60.dp
/** Icon column width; the icon is placed in the column starting from [DrawerEdge], and the text starts from [DrawerTextLine]. */
internal val DrawerIconColumn = 20.dp
internal val DrawerIconGap = DrawerTextLine - DrawerEdge - DrawerIconColumn
//The light gray bottom of a row is 12 away from the edge of the sidebar, leaving another 12 inside, and the content falls exactly at 24
internal val DrawerRowOuter = 12.dp
internal val DrawerRowInner = DrawerEdge - DrawerRowOuter
// The blanks in the row are clearly smaller than between the paragraphs, so that one paragraph is read as a piece
internal val DrawerRowHeight = 36.dp
// The functional area is more compact than the dialogue line: up and down, and one can split
internal val DrawerNavRowHeight = 32.dp
internal val DrawerSectionTop = 24.dp
internal val DrawerBottomHeight = 48.dp
/** The dialogue in the project has been so narrow to the right, the title is right; the "no dialogue" is also on the line. */
internal val ProjectRowIndent = DrawerTextLine - DrawerEdge
internal val ProjectContentStart = DrawerTextLine
internal val SectionText = UltronProType.Hint.copy(fontWeight = FontWeight.Medium)
// Titles are heavy in the normal word and a column does not appear black; only the current conversation is thicker
internal val ConversationTitle = UltronProType.Body.copy(fontSize = 15.sp, letterSpacing = 0.1.sp)
internal val ConversationTitleCurrent = ConversationTitle.copy(fontWeight = FontWeight.Medium)
internal val ConversationTime = UltronProType.Hint
internal val ConversationTag = UltronProType.Micro.copy(fontWeight = FontWeight.Medium)
