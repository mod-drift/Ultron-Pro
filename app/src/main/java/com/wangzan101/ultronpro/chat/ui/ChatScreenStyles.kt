package com.wangzan101.ultronpro.chat.ui

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.wangzan101.ultronpro.ui.theme.UltronProShapes
import com.wangzan101.ultronpro.ui.theme.UltronProType

/** How long the jump target line remains highlighted (in milliseconds). */
internal const val JUMP_HIGHLIGHT_MS = 1_800L

/** Left and right blanks of the input bar shell. */
internal val ComposerInset = 12.dp

internal val FileTileShape = UltronProShapes.Tile
/** Greetings for empty conversations: one level lighter (medium bold) than the main headline, with slightly reduced spacing. */
internal val EmptyGreeting = UltronProType.LargeTitle.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold, letterSpacing = (-0.3).sp)
/** Empty conversation greetings below example: one step smaller than the main text. */
internal val EmptyIdeaText = TextStyle(fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.Normal)
internal val BubbleText = UltronProType.Body.copy(fontSize = 15.sp)
/** Answer: Body text number, align both ends (Chinese paragraphs should be tidy at the end of the line, except the last line). */
/** Main text of ULTRON-PRO's answer: Left-aligned (aligning both ends will spread the text apart), line height about 1.55 times (compact within paragraphs, with paragraphs spaced apart), slightly loose letter spacing. */
internal val AnswerText = UltronProType.Body.copy(fontSize = 15.sp, lineHeight = 23.5.sp, letterSpacing = 0.2.sp, textAlign = TextAlign.Start)
internal val ClockText = UltronProType.Hint.copy(fontFeatureSettings = "tnum")
/** Interjection: Harvest's small print is 14sp, slightly lighter than the main text. */
internal val SupplementText = TextStyle(fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.Normal)
internal val NeedTitle = UltronProType.Value.copy(fontWeight = FontWeight.SemiBold)
internal val CardBody = UltronProType.Body
private val PillText = UltronProType.Caption
private val ChipText = UltronProType.Hint.copy(fontWeight = FontWeight.Medium)
internal val FileName = UltronProType.Body.copy(fontWeight = FontWeight.Medium)
internal val FileMeta = UltronProType.Hint

/**
 * Markdown formatting for chat answers: main text is dark gray, bold pure black, paragraph spacing 14 (about half a line longer than line spacing), titles are not enlarged, lists are lightly tapped,
 * Citations and inline codes are lighter than the answer bubble and one level deeper.
 */
internal fun chatMarkdownLook(c: com.wangzan101.ultronpro.ui.theme.UltronProColors): com.wangzan101.ultronpro.ui.MarkdownLook {
    val deeper = if (c.isDark) androidx.compose.ui.graphics.Color(0x14FFFFFF) else androidx.compose.ui.graphics.Color(0xFFE9EBEF)
    return com.wangzan101.ultronpro.ui.MarkdownLook(
        gap = 14,
        flatHeadings = true,
        bodyInk = if (c.isDark) androidx.compose.ui.graphics.Color(0xFFE2E2E6) else androidx.compose.ui.graphics.Color(0xFF2B2E34),
        strongInk = c.ink,
        markerInk = c.ink3,
        quoteFill = deeper,
        codeFill = deeper,
    )
}
