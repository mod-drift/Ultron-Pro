package com.wangzan101.ultronpro.chat.ui

import com.wangzan101.ultronpro.core.agent.GoalChecklist
import com.wangzan101.ultronpro.core.agent.QuoteMessage
import com.wangzan101.ultronpro.core.agent.AttachedPage
import com.wangzan101.ultronpro.ui.components.DirectionalIcon
import android.widget.Toast
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.selection.LocalTextSelectionColors
import androidx.compose.foundation.text.selection.TextSelectionColors
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.wangzan101.ultronpro.R
import com.wangzan101.ultronpro.cap.web.KeptPage
import com.wangzan101.ultronpro.takeover.Takeover
import com.wangzan101.ultronpro.task.SteerNote
import com.wangzan101.ultronpro.task.SteerState
import com.wangzan101.ultronpro.task.unconsumed
import com.wangzan101.ultronpro.ui.components.floatShadow
import com.wangzan101.ultronpro.ui.theme.UltronProIcons
import com.wangzan101.ultronpro.ui.theme.UltronProShapes
import com.wangzan101.ultronpro.ui.theme.UltronProTheme
import com.wangzan101.ultronpro.ui.theme.UltronProType
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import com.wangzan101.ultronpro.browser.ui.SentPage
import com.wangzan101.ultronpro.settings.ui.StatusCopy
import com.wangzan101.ultronpro.ui.MarkdownModel
import com.wangzan101.ultronpro.ui.MarkdownText

/** Brief highlight of the jump target row: a full-width light background, which fades out after about 1.8 seconds. */
@Composable
internal fun JumpHighlight(active: Boolean, reduceMotion: Boolean, content: @Composable () -> Unit) {
    val c = UltronProTheme.colors
    val alpha by animateFloatAsState(if (active) 1f else 0f, if (reduceMotion) snap() else tween(260), label = "jump-highlight")
    Box(
        Modifier.fillMaxWidth()
            .background(c.accent.copy(alpha = 0.12f * alpha), UltronProShapes.Card),
    ) { content() }
}

internal fun LazyListScope.exchange(
    index: Int, ex: Exchange, conversationId: String?, stage: Takeover.Stage, vm: ChatViewModel, reduceMotion: Boolean,
    openRun: (String) -> Unit,
    kept: KeptPage? = null,
    /** The line key to highlight when skipping from a search or file library. */
    highlightKey: String? = null,
    /** The extra distance left above if the front desk returns this round (see [turnGapAbove]). */
    gapAbove: androidx.compose.ui.unit.Dp = 0.dp,
    /** The front desk sent a few things to draw the cards and "see the process" on the cards. */
    deskCards: List<com.wangzan101.ultronpro.core.frontdesk.DeskTaskView> = emptyList(),
    onTaskDetail: (String) -> Unit = {},
    /** The name on the task card for this round that starts directly without going to the front desk (see [directTitle]). */
    taskTitle: String = "",
    /** The user will write the name of the AI in the bubble (see [viaShown]); not as null. */
    via: String? = null,
) {
    // Round of front desk: user, front desk, every card sent
    if (ex.deskReply != null) {
        deskExchange(index, ex, conversationId, reduceMotion, highlightKey, gapAbove, vm, deskCards, onTaskDetail, via)
        return
    }
    // Round without front desk running: same as the front desk thing
    directTurnHead(index, ex, conversationId, taskTitle.ifBlank { ChatCopy.plainTitle(ex.goal) }, vm, stage, reduceMotion, highlightKey, openRun)
    ex.draft?.takeIf(String::isNotBlank)?.let { draft -> item("d$index") { DraftText(draft, ex.waitingForModel) } }
    item("r$index") {
        JumpHighlight(highlightKey == "r$index", reduceMotion) {
            TurnReply(ex.status, "r$index", conversationId = conversationId)
        }
    }
    // The page that runs backstage after this round is closed: it's also on the green line, and it's off for one reason
    keptPageRow(index, ex, kept, vm::closeKeptPage)
    if (ex.audios.isNotEmpty()) item("au$index") { GeneratedAudioCards(ex.audios, vm) }
    if (ex.photos.isNotEmpty()) item("p$index") {
        Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) { GeneratedPhotos(ex.photos, conversationId, 292.dp) }
    }
    if (ex.videos.isNotEmpty()) item("vi$index") { GeneratedVideoCards(ex.videos, vm) }
    if (ex.miniapps.isNotEmpty()) item("ma$index") { com.wangzan101.ultronpro.miniapp.ui.MiniAppCards(ex.miniapps) }
    if (ex.files.isNotEmpty()) item("f$index") {
        JumpHighlight(highlightKey == "f$index", reduceMotion) { FileCards(ex.files) }
    }
    learningNotes(index, ex, vm)
}

/**
 * The interjection is divided into two paragraphs: the one before the first sentence that has not been handed over to the model ([SteerState.unconsumed]), and the one after it.
 * The answer that is growing is in the middle of the two paragraphs.
 */
internal fun steersAroundDraft(steers: List<SteerNote>): Pair<List<SteerNote>, List<SteerNote>> {
    val visible = steers.filterNot { it.state == SteerState.Withdrawn }
    val first = visible.indexOfFirst { it.state.unconsumed }.let { if (it < 0) visible.size else it }
    return visible.take(first) to visible.drop(first)
}

/**
 * The long-pressed [key] is given when the mobile phone that has not been taken away from the model interrupts during the ongoing Q&A, and the menu provides withdrawal and editing accordingly (see [editableSteer] for editing).
 * The ones added by the computer ([SteerNote.remote]) will not be given: the editor will turn the words that are only related to the current task into mobile phone interruptions, and may be converted into the next thing; whether to withdraw or not is decided by the computer.
 */
internal fun withdrawableSteer(exchanges: List<Exchange>, key: String): SteerNote? = exchanges.mapIndexedNotNull { i, ex ->
    if (ex.status.isActive()) ex.steers.firstOrNull { key == "m$i-${it.id}" && it.state.unconsumed && !it.remote } else null
}.firstOrNull()

internal fun ExchangeStatus.isActive() =
    this !is ExchangeStatus.Done && this !is ExchangeStatus.Failed && this !is ExchangeStatus.Cancelled

/**
 * User: Light blue-bottom bubble (deep), like a four-angle corner ([UltronProShapes.UserBubble]), 80% wide. [note] is the direction of the plug.
 * The screen with the user at the moment is accompanied by a screenshot of the screen and "Your screen at the moment, App, the moment" with the following in the bubble (see [UserMessage]).
 * When attaching attachments, there are photo grids and file cards on top (see [SentAttachments]). Click on the view page in the App to view them; when writing, a new bubble will appear below, and the lines of the path will not be displayed.
 * When quoting the previous message, the top one is quoted (see [SentQuote]). Long press the bubble to pop up the copy/quote/select text ([key] identifies which one, see [MessageArea]).
 * The page on the browser page is asked about a page, the most important of which is the word "web site" and the word selected (see [SentPage]), which indicates that the lines are not shown.
 */
@Composable
internal fun UserBubble(
    text: String,
    conversationId: String?,
    note: String? = null,
    key: String = "",
    edited: Boolean = false,
    editHistory: List<String> = emptyList(),
    turnIndex: Int = -1,
    /** The line at the end of the text in the bubble is a small text ( "Currently by Claude"...); this page is marked with null. */
    source: String? = null,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val paged = remember(text) { AttachedPage.parse(text) }
    val quoted = remember(text) { QuoteMessage.parseQuotes(paged.words) }
    val attached = remember(text) { AttachmentMessage.parse(quoted.words) }
    var showEdits by remember(key, editHistory.size) { mutableStateOf(false) }
    val maxHistoryHeight = androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp.dp * 0.28f
    BoxWithConstraints(Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 14.dp), contentAlignment = Alignment.CenterEnd) {
        val max = maxWidth * 0.8f
        Column(horizontalAlignment = Alignment.End) {
            // Changed (not re-issued or reissued and kept the previous version) to mark "edited" and read it up a little later
            val hasHistory = editHistory.isNotEmpty()
            if (edited || hasHistory) {
                Text(
                    stringResource(if (showEdits && hasHistory) R.string.chat_hide_edits else R.string.chat_edited_badge),
                    Modifier
                        .padding(bottom = 3.dp, end = 4.dp)
                        .then(
                            if (hasHistory) {
                                Modifier.clickable { showEdits = !showEdits }.testTag("user-edited-history-$turnIndex")
                            } else Modifier,
                        ),
                    style = UltronProType.Hint,
                    color = if (hasHistory) UltronProTheme.colors.accent else UltronProTheme.colors.ink3,
                )
                if (showEdits && hasHistory) {
                    val colors = UltronProTheme.colors
                    Column(
                        Modifier
                            .padding(bottom = 4.dp)
                            .widthIn(max = max)
                            .heightIn(max = maxHistoryHeight)
                            .verticalScroll(rememberScrollState()),
                        horizontalAlignment = Alignment.End,
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        editHistory.forEachIndexed { idx, rawPrev ->
                            val age = editHistory.size - idx
                            val alpha = (0.72f - (age - 1) * 0.08f).coerceAtLeast(0.42f)
                            val words = EditableMessageParts.parse(rawPrev).words.ifBlank { rawPrev }
                            Box(
                                Modifier
                                    .widthIn(max = max)
                                    .background(colors.userBubble.copy(alpha = alpha), UltronProShapes.UserBubble)
                                    .clip(UltronProShapes.UserBubble)
                                    .clickable { copyMessage(context, words) },
                            ) {
                                Text(
                                    words,
                                    Modifier.padding(horizontal = 13.dp, vertical = 8.dp),
                                    style = BubbleText,
                                    color = colors.ink.copy(alpha = alpha),
                                )
                            }
                        }
                    }
                }
            }
            paged.page?.let { SentPage(it, max) }
            quoted.quotes?.let { SentQuote(it, max) }
            if (attached.hasAttachments) {
                SentAttachments(attached, conversationId, max) { item ->
                    val id = conversationId ?: return@SentAttachments
                    scope.launch { if (!AttachFiles.openSent(context, id, item.path)) Toast.makeText(context, AttachCopy.GONE, Toast.LENGTH_SHORT).show() }
                }
            }
            if (attached.hasAttachments && attached.words.isNotEmpty()) Spacer(Modifier.size(6.dp))
            if ((!attached.hasAttachments || attached.words.isNotEmpty()) && (paged.page == null || quoted.words.isNotEmpty())) UserMessage(conversationId, attached.words.takeIf { attached.hasAttachments } ?: quoted.words, ChatThumbWidth) { words ->
                // User bubble is light color emphasis + deep word: the selected background colour is slightly thicker, and the handle is still color emphasis (painted outside the bubble)
                val colors = UltronProTheme.colors
                val bubble = colors.userBubble
                CompositionLocalProvider(LocalTextSelectionColors provides TextSelectionColors(colors.accent, colors.accent.copy(alpha = 0.3f))) {
                    MessageArea(
                        key, QuoteMessage.From.You, words, "selectable-user",
                        Modifier.widthIn(max = max).background(bubble, UltronProShapes.UserBubble),
                        lifted = { LiftedMessage(UltronProShapes.UserBubble, bubble) { UserBubbleText(words, source) } },
                    ) { UserBubbleText(words, source) }
                }
            }
            note?.let { Text(it, Modifier.padding(top = 3.dp, end = 4.dp), style = UltronProType.Hint, color = UltronProTheme.colors.ink3) }
            if (edited) {
                val c = UltronProTheme.colors
                val onResend = LocalResendEditedTurn.current
                if (onResend != null && turnIndex >= 0) {
                    Row(
                        Modifier
                            .padding(top = 4.dp, end = 4.dp)
                            .clickable { onResend(turnIndex) }
                            .testTag("user-edited-resend-$turnIndex"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Icon(UltronProIcons.Refresh, null, Modifier.size(12.dp), tint = c.accent)
                        Text(stringResource(R.string.chat_edited_resend), style = UltronProType.Hint, color = c.accent)
                    }
                }
            }
        }
    }
}

@Composable
private fun UserBubbleText(words: String, source: String? = null) {
    val padding = Modifier.padding(horizontal = 13.dp, vertical = 9.dp)
    if (source == null) {
        Text(words, padding, style = BubbleText, color = UltronProTheme.colors.ink)
        return
    }
    // Source pasted in the bottom right of the last line of text (like time in chat software): Right-to-right line can be aligned with the last line, and no other line can be set to the right
    val lastLine = remember { IntArray(1) }
    androidx.compose.ui.layout.Layout(
        content = {
            Text(words, style = BubbleText, color = UltronProTheme.colors.ink, onTextLayout = { r ->
                lastLine[0] = if (r.lineCount == 0) 0 else kotlin.math.ceil(r.getLineRight(r.lineCount - 1)).toInt()
            })
            Text(source, style = UltronProType.Micro, color = UltronProTheme.colors.ink3, maxLines = 1)
        },
        modifier = padding,
    ) { measurables, constraints ->
        val text = measurables[0].measure(constraints.copy(minWidth = 0))
        val tag = measurables[1].measure(androidx.compose.ui.unit.Constraints())
        val gap = 8.dp.roundToPx()
        val tail = lastLine[0] + gap + tag.width
        val inline = !constraints.hasBoundedWidth || tail <= constraints.maxWidth
        val width = maxOf(text.width, if (inline) tail else tag.width).coerceAtMost(if (constraints.hasBoundedWidth) constraints.maxWidth else Int.MAX_VALUE)
        val textBase = text[androidx.compose.ui.layout.LastBaseline]
        val tagBase = tag[androidx.compose.ui.layout.FirstBaseline]
        val tagY = if (inline && textBase != androidx.compose.ui.layout.AlignmentLine.Unspecified && tagBase != androidx.compose.ui.layout.AlignmentLine.Unspecified) {
            textBase - tagBase
        } else if (inline) text.height - tag.height else text.height + 2.dp.roundToPx()
        val height = maxOf(text.height, tagY + tag.height)
        layout(width, height) {
            text.placeRelative(0, 0)
            tag.placeRelative(width - tag.width, tagY)
        }
    }
}

/** The message raised by long pressing: [color] bottom, with shadow; when it is too long (up to half screen), only the beginning is exposed, and the bottom is cropped. */
@Composable
private fun LiftedMessage(shape: Shape, color: Color, content: @Composable () -> Unit) {
    Box(
        Modifier.floatShadow(UltronProTheme.colors, shape).background(color, shape).clip(shape)
            .wrapContentHeight(Alignment.Top, unbounded = true),
    ) { content() }
}

/** The width of the screenshot thumbnail in the conversation page. */
private val ChatThumbWidth = 110.dp

/** The answer being generated: placed on the same light gray background as the completed answer. */
@Composable
private fun DraftText(text: String, generating: Boolean) {
    MarkdownText(
        text, AnswerText.copy(color = UltronProTheme.colors.ink),
        Modifier.padding(bottom = ReplyGap).answerSurface(), streaming = generating,
    )
}

/** The weakened small print produced by the interjection after the end: right-aligned, a little lighter than the main text, immediately below the user message, and distinguishing the master from the main answer. */
@Composable
internal fun SteerSupplement(text: String) {
    Box(
        Modifier.fillMaxWidth().padding(top = 2.dp, bottom = 6.dp),
        contentAlignment = Alignment.CenterEnd,
    ) {
        Text(text, Modifier.padding(horizontal = 4.dp), style = SupplementText, color = UltronProTheme.colors.inkSoft)
    }
}

/**
 * An answer from ULTRON-PRO: Press and hold to pop up copy/quote/select text (see [MessageArea]). What you copy and quote is plain text with the Markdown symbols removed;
 * [modifier] is the bottom of the answer, and the one raised is the same word placed on the white card. When selecting text, the selection handle is in a separate pop-up window, and dragging the handle will not bring out the sidebar.
 */
@Composable
internal fun AnswerArea(key: String, answer: String, modifier: Modifier, content: @Composable () -> Unit) {
    val plain = remember(answer) { MarkdownModel.toPlainText(answer) }
    MessageArea(
        key, QuoteMessage.From.UltronPro, plain, "selectable-answer", modifier,
        lifted = {
            LiftedMessage(UltronProShapes.AnswerBubble, UltronProTheme.colors.surface) {
                MarkdownText(answer, AnswerText.copy(color = UltronProTheme.colors.ink), Modifier.padding(horizontal = 14.dp, vertical = 12.dp), streaming = false)
            }
        },
    ) { content() }
}

/** The distance between several replies under the same sentence. */
internal val ReplyGap = 8.dp

/**
 * ULTRON-PRO answers at the bottom: light light is light gray, dark is bright colour; no transparency, no shadow. The four-angle angles are the same.
 * The short one is close to the word width, and the long one is full; use this type for front desk replies, reports, and traditional responses.
 */
@Composable
internal fun Modifier.answerSurface(): Modifier =
    background(UltronProTheme.colors.answer, UltronProShapes.AnswerBubble)
        .padding(horizontal = 13.dp, vertical = 10.dp)

/** ULTRON-PRO The distance between two utterances (different rounds); between blocks in the same round is [ReplyGap]. */
internal val TurnGap = 12.dp

/**
 * If the [i]th round returns to the front desk, extra distance should be left above: If there are no users in this round (report, ULTRON-PRO will continue), and there will be another round above,
 * Added to [TurnGap], so that it can be seen that it is ULTRON-PRO talking another time; if there are users, it will be separated or not left in the first round.
 */
internal fun turnGapAbove(exchanges: List<Exchange>, i: Int): androidx.compose.ui.unit.Dp {
    val ex = exchanges.getOrNull(i) ?: return 0.dp
    return if (i > 0 && ex.deskReply != null && ex.goal.isEmpty()) TurnGap - ReplyGap else 0.dp
}

/**
 * The name of the AI when the [i] user says "Straits" in the bubble: every word with the source, it's a "spoken" word
 * Let people know at a glance who sent this sentence (computers and other AIs will mark each sentence even if they send several sentences in a row). No source (typed in ULTRON-PRO) is null.
 */
internal fun viaShown(exchanges: List<Exchange>, i: Int): String? {
    val ex = exchanges.getOrNull(i) ?: return null
    return ex.via?.takeIf { it.isNotBlank() && ex.goal.isNotEmpty() }
}

/** Circle: light-colored ring with a solid color on top. When [spinning] is false (turn off animation, stop and wait for you), it will stop in place. */
@Composable
internal fun Spinner(modifier: Modifier, spinning: Boolean, track: Color, head: Color) {
    val turn = if (!spinning) 0f else rememberInfiniteTransition(label = "spin").animateFloat(
        0f, 360f, infiniteRepeatable(tween(900, easing = LinearEasing), RepeatMode.Restart), label = "spin",
    ).value
    Box(
        modifier.graphicsLayer { rotationZ = turn }
            .border(2.dp, track, CircleShape)
            .border(
                2.dp,
                Brush.sweepGradient(0f to Color.Transparent, 0.62f to Color.Transparent, 0.63f to head, 0.88f to head, 0.89f to Color.Transparent),
                CircleShape,
            ),
    )
}
