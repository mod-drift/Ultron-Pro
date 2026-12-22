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

/** How long to highlight the jump target row (milliseconds). */
internal const val JUMP_HIGHLIGHT_MS = 1_800L

/** Leave the left and right sides of the input field shell blank. */
internal val ComposerInset = 12.dp

internal val FileTileShape = UltronProShapes.Tile
/** Greetings for empty conversations: one step lighter than the headline (medium bold), with slightly closer spacing. */
internal val EmptyGreeting = UltronProType.LargeTitle.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold, letterSpacing = (-0.3).sp)
/** The following example of empty dialogue greeting: one file smaller than the main text. */
internal val EmptyIdeaText = TextStyle(fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.Normal)
internal val BubbleText = UltronProType.Body.copy(fontSize = 15.sp)
/** Answer: Text size, aligned at both ends (the entire Chinese paragraph has neat line endings, except the last line). */
/** Text of the ULTRON-PRO response: Left alignment (both ends of alignment will open the word), lines high on 1.55 (hard within, and segments away from the section), slightly loose. */
internal val AnswerText = UltronProType.Body.copy(fontSize = 15.sp, lineHeight = 23.5.sp, letterSpacing = 0.2.sp, textAlign = TextAlign.Start)
internal val ClockText = UltronProType.Hint.copy(fontFeatureSettings = "tnum")
/** The small print of the interjection: 14sp, a little lighter than the main text. */
internal val SupplementText = TextStyle(fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.Normal)
internal val NeedTitle = UltronProType.Value.copy(fontWeight = FontWeight.SemiBold)
internal val CardBody = UltronProType.Body
private val PillText = UltronProType.Caption
private val ChipText = UltronProType.Hint.copy(fontWeight = FontWeight.Medium)
internal val FileName = UltronProType.Body.copy(fontWeight = FontWeight.Medium)
internal val FileMeta = UltronProType.Hint

/**
 * Markdown layout of chat answers: dark gray text, bold black, paragraph spacing 14 (about half a line more than line spacing), titles not enlarged, list dots light,
 * Quotes and inline code are one shade darker than the answer bubbles.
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
