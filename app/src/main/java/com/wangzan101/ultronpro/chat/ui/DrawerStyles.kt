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

/** The card is first shortened vertically, with the outline still curved on the screen, and the top and bottom corners are not compressed into an ellipse. */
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

// The sidebar dimensions are all taken from here. The two lines on the left: 24 Display chart column, paragraph title, and regular dialogue; 60 Include navigation text, project name, dialogue within the project, and search prompts.
// A line on the right: 24 from the right, gears, ›, new, +, and time all stored here.
internal val DrawerEdge = 24.dp
internal val DrawerTextLine = 60.dp
/** Icon column width; Icons are placed in the column starting from [DrawerEdge], and text starts from [DrawerTextLine]. */
internal val DrawerIconColumn = 20.dp
internal val DrawerIconGap = DrawerTextLine - DrawerEdge - DrawerIconColumn
// A row of light gray is 12 from the sidebar edge, with another 12 left inside, and the content falls exactly at 24
internal val DrawerRowOuter = 12.dp
internal val DrawerRowInner = DrawerEdge - DrawerRowOuter
// The space within the line should be noticeably smaller than between paragraphs, so that a paragraph is read as a block
internal val DrawerRowHeight = 36.dp
// The functional area is more compact than the dialogue row: tight at the top and loose at the bottom, easily separated at a glance
internal val DrawerNavRowHeight = 32.dp
internal val DrawerSectionTop = 24.dp
internal val DrawerBottomHeight = 48.dp
/** The dialogue within the project is pushed so far to the right that the title aligns exactly with the project name; "No dialogue yet" aligns with this line. */
internal val ProjectRowIndent = DrawerTextLine - DrawerEdge
internal val ProjectContentStart = DrawerTextLine
internal val SectionText = UltronProType.Hint.copy(fontWeight = FontWeight.Medium)
// Use standard weight for titles, so one column doesn't look dark; Only the current conversation is bold
internal val ConversationTitle = UltronProType.Body.copy(fontSize = 15.sp, letterSpacing = 0.1.sp)
internal val ConversationTitleCurrent = ConversationTitle.copy(fontWeight = FontWeight.Medium)
internal val ConversationTime = UltronProType.Hint
internal val ConversationTag = UltronProType.Micro.copy(fontWeight = FontWeight.Medium)
