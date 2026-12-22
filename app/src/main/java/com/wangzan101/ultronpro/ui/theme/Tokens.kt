package com.wangzan101.ultronpro.ui.theme

import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** The word "ULTRON-PRO" is used to weigh this word: it is a bit less than the title, and the top, side, and answer head looks the same. */
val WordmarkWeight = FontWeight.Medium

/** Font size and weight. Only the size, font weight, and line height are determined, and the color is determined by where it is used. */
object UltronProType {
    /** Big title: Empty status, welcome page. */
    val LargeTitle = TextStyle(fontSize = 28.sp, lineHeight = 35.sp, fontWeight = FontWeight.Bold)
    /** Page title: Top bar. */
    val Title = TextStyle(fontSize = 17.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold)
    /** Text, row title. */
    val Body = TextStyle(fontSize = 15.5.sp, lineHeight = 22.sp, fontWeight = FontWeight.Normal)
    /** Card title and other text that need to be emphasized. */
    val BodyStrong = TextStyle(fontSize = 15.5.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold)
    /** Description text. */
    val Caption = TextStyle(fontSize = 13.sp, lineHeight = 18.sp, fontWeight = FontWeight.Normal)
    /** Group subtitles. */
    val Label = TextStyle(fontSize = 13.sp, lineHeight = 18.sp, fontWeight = FontWeight.Medium)
    /** Prompt, footer. */
    val Hint = TextStyle(fontSize = 12.sp, lineHeight = 17.sp, fontWeight = FontWeight.Normal)
    /** The value at the end of the line. */
    val Value = TextStyle(fontSize = 15.sp, lineHeight = 20.sp, fontWeight = FontWeight.Normal)
    /** Logo, label, minimal count. */
    val Micro = TextStyle(fontSize = 11.sp, lineHeight = 14.sp, fontWeight = FontWeight.Normal)
    /** Super large numbers: Use large numbers for display of total amount, verification code, etc. */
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

/** The sizes of various elements. */
object UltronProSize {
    val TopBar = 56.dp
    val IconButton = 40.dp
    val RowMin = 52.dp
    val Button = 52.dp
    val Composer = 52.dp
    val Icon = 22.dp
    /** The icon block on the left side of the list line, the graphic inside is [TileIcon]. */
    val Tile = 30.dp
    val TileIcon = 18.dp
    /** Small icons such as end-of-line arrows. */
    val SmallIcon = 16.dp
    const val IconStroke = 1.7f
}

/** Rounded corners. */
object UltronProRadius {
    /** Minimal: logo, dots. */
    val Micro = 4.dp
    val BubbleTail = 6.dp
    val Tile = 9.dp
    /** Small cards, pictures, chips. */
    val Chip = 12.dp
    val Button = 14.dp
    val Card = 16.dp
    val Bubble = 20.dp
    /** The rounded corners of the user and answer bubbles in the chat. */
    val ChatBubble = 16.dp
    /** Large card, dialog box, bottom pop-up window. */
    val Sheet = 24.dp
}

/** Commonly used shapes; top-level constants, not created during reorganization. */
object UltronProShapes {
    val Micro = RoundedCornerShape(UltronProRadius.Micro)
    val Card = RoundedCornerShape(UltronProRadius.Card)
    val Chip = RoundedCornerShape(UltronProRadius.Chip)
    val Sheet = RoundedCornerShape(UltronProRadius.Sheet)
    /** Bottom pop-up window: the upper two corners are rounded and the lower right angles. */
    val SheetTop = RoundedCornerShape(topStart = UltronProRadius.Bubble, topEnd = UltronProRadius.Bubble)
    /** User message bubble: The four corners are the same, with the same rounded corners as the card; who said it depends on the color and left and right division. */
    val UserBubble = RoundedCornerShape(UltronProRadius.ChatBubble)
    /** ULTRON-PRO reply: The four-pointer is the same as the user bubble, the following task card, the file card. */
    val AnswerBubble = RoundedCornerShape(UltronProRadius.ChatBubble)
    val Button = RoundedCornerShape(UltronProRadius.Button)
    val Tile = RoundedCornerShape(UltronProRadius.Tile)
    /** Input field shell: Fixed rounded corners, the rounded corners remain unchanged when there are multiple lines (unlike [Pill] which becomes rounded with height). */
    val Composer = RoundedCornerShape(UltronProRadius.Sheet)
    val Pill = CircleShape
}
