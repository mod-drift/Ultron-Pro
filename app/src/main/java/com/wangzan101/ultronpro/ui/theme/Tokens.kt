package com.wangzan101.ultronpro.ui.theme

import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** The term "ULTRON-PRO" uniformly uses this weight: one level lighter than the title, and the top, side, and answer headers appear to be the same name. */
val WordmarkWeight = FontWeight.Medium

/** The character number overlaps with the character code. Only the size, font weight, and line height are fixed, and the color is given wherever it is used. */
object UltronProType {
    /** Main title: Empty Status, Welcome Page. */
    val LargeTitle = TextStyle(fontSize = 28.sp, lineHeight = 35.sp, fontWeight = FontWeight.Bold)
    /** Page title: Top bar. */
    val Title = TextStyle(fontSize = 17.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold)
    /** Body text, line title. */
    val Body = TextStyle(fontSize = 15.5.sp, lineHeight = 22.sp, fontWeight = FontWeight.Normal)
    /** The main text that needs to be emphasized such as card titles. */
    val BodyStrong = TextStyle(fontSize = 15.5.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold)
    /** Description text. */
    val Caption = TextStyle(fontSize = 13.sp, lineHeight = 18.sp, fontWeight = FontWeight.Normal)
    /** Group subheadings. */
    val Label = TextStyle(fontSize = 13.sp, lineHeight = 18.sp, fontWeight = FontWeight.Medium)
    /** Tip, footer. */
    val Hint = TextStyle(fontSize = 12.sp, lineHeight = 17.sp, fontWeight = FontWeight.Normal)
    /** Value at the end of the line. */
    val Value = TextStyle(fontSize = 15.sp, lineHeight = 20.sp, fontWeight = FontWeight.Normal)
    /** Logos, labels, and very small counts. */
    val Micro = TextStyle(fontSize = 11.sp, lineHeight = 14.sp, fontWeight = FontWeight.Normal)
    /** Extra-large numbers: Large numbers used for displaying total quantities, verification codes, etc. */
    val Display = TextStyle(fontSize = 34.sp, lineHeight = 40.sp, fontWeight = FontWeight.Bold)
}

/** Spacing. Leave [Page] on the left and right sides of the page. */
object UltronProSpace {
    val S4 = 4.dp
    val S8 = 8.dp
    val S12 = 12.dp
    val S16 = 16.dp
    val S20 = 20.dp
    val S24 = 24.dp
    val Page = 16.dp
}

/** Dimensions of various elements. */
object UltronProSize {
    val TopBar = 56.dp
    val IconButton = 40.dp
    val RowMin = 52.dp
    val Button = 52.dp
    val Composer = 52.dp
    val Icon = 22.dp
    /** The icon block to the left of the list row contains the graphic [TileIcon]. */
    val Tile = 30.dp
    val TileIcon = 18.dp
    /** Small icons such as row end arrows. */
    val SmallIcon = 16.dp
    const val IconStroke = 1.7f
}

/** Rounded corners. */
object UltronProRadius {
    /** Extremely small: logo, dots. */
    val Micro = 4.dp
    val BubbleTail = 6.dp
    val Tile = 9.dp
    /** Small cards, pictures, chips. */
    val Chip = 12.dp
    val Button = 14.dp
    val Card = 16.dp
    val Bubble = 20.dp
    /** Rounded corners of the user and answer bubbles in chat. */
    val ChatBubble = 16.dp
    /** Large cards, dialog boxes, bottom pop-ups. */
    val Sheet = 24.dp
}

/** Common shapes; Top-level constants are not newly created during restructuring. */
object UltronProShapes {
    val Micro = RoundedCornerShape(UltronProRadius.Micro)
    val Card = RoundedCornerShape(UltronProRadius.Card)
    val Chip = RoundedCornerShape(UltronProRadius.Chip)
    val Sheet = RoundedCornerShape(UltronProRadius.Sheet)
    /** Bottom pop-up: the top two corners are rounded, the bottom is a right angle. */
    val SheetTop = RoundedCornerShape(topStart = UltronProRadius.Bubble, topEnd = UltronProRadius.Bubble)
    /** User message bubble: all four corners are the same, with the same rounded corners as the card; Who said it depends on color and left and right? */
    val UserBubble = RoundedCornerShape(UltronProRadius.ChatBubble)
    /** ULTRON-PRO's answer: The four corners are the same, matching the user bubble, the task card below, and the file card. */
    val AnswerBubble = RoundedCornerShape(UltronProRadius.ChatBubble)
    val Button = RoundedCornerShape(UltronProRadius.Button)
    val Tile = RoundedCornerShape(UltronProRadius.Tile)
    /** Input bar shell: Fixed fillets; fillets remain unchanged for multiple rows (unlike [Pill], which rounds with height). */
    val Composer = RoundedCornerShape(UltronProRadius.Sheet)
    val Pill = CircleShape
}
