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

/** Brief highlight of the jump target line: a full-width light background that fades after about 1.8 seconds. */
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
    /** Row key to highlight when jumping from a search or file library. */
    highlightKey: String? = null,
    /** This round of front-office return leaves extra space above (see [turnGapAbove]). */
    gapAbove: androidx.compose.ui.unit.Dp = 0.dp,
    /** The receptionist assigned several tasks to draw cards and the "review process" on the cards. */
    deskCards: List<com.wangzan101.ultronpro.core.frontdesk.DeskTaskView> = emptyList(),
    onTaskDetail: (String) -> Unit = {},
    /** The name on the mission card for this round started without going through the front desk (see [directTitle]). */
    taskTitle: String = "",
    /** For users, they should write the name of the AI when "jing..." in the bubble (see [viaShown]); Do not write as null. */
    via: String? = null,
) {
    // Front desk round: user messages, front desk replies and each dispatched task has a card
    if (ex.deskReply != null) {
        deskExchange(index, ex, conversationId, reduceMotion, highlightKey, gapAbove, vm, deskCards, onTaskDetail, via)
        return
    }
    // A round that started without going through the front desk: the same thing as the front desk (bubbles, task cards, replies)
    directTurnHead(index, ex, conversationId, taskTitle.ifBlank { ChatCopy.plainTitle(ex.goal) }, vm, stage, reduceMotion, highlightKey, openRun)
    ex.draft?.takeIf(String::isNotBlank)?.let { draft -> item("d$index") { DraftText(draft, ex.waitingForModel) } }
    item("r$index") {
        JumpHighlight(highlightKey == "r$index", reduceMotion) {
            TurnReply(ex.status, "r$index", conversationId = conversationId)
        }
    }
    // The page left running in the backend after this round ends: still open with a green line (can be closed), and closing it is a reason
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
 * The interjection is divided into two parts: the first sentence before ([SteerState.unconsumed]) before the model, and the one that follows it.
 * The answer that is growing is placed between the two paragraphs.
 */
internal fun steersAroundDraft(steers: List<SteerNote>): Pair<List<SteerNote>, List<SteerNote>> {
    val visible = steers.filterNot { it.state == SteerState.Withdrawn }
    val first = visible.indexOfFirst { it.state.unconsumed }.let { if (it < 0) visible.size else it }
    return visible.take(first) to visible.drop(first)
}

/**
 * Long-pressing [key] is given when the phone that the model has not yet removed is interrupted during the ongoing Q&A; the menu provides undo and editing (see [editableSteer]) for editing).
 * Computer additions ([SteerNote.remote]) not given: Editors will turn only current tasks into phone calls, possibly to the next task; Whether to withdraw or not is determined by computer.
 */
internal fun withdrawableSteer(exchanges: List<Exchange>, key: String): SteerNote? = exchanges.mapIndexedNotNull { i, ex ->
    if (ex.status.isActive()) ex.steers.firstOrNull { key == "m$i-${it.id}" && it.state.unconsumed && !it.remote } else null
}.firstOrNull()

internal fun ExchangeStatus.isActive() =
    this !is ExchangeStatus.Done && this !is ExchangeStatus.Failed && this !is ExchangeStatus.Cancelled

/**
 * User comment: Light blue background bubbles (deep text), rounded corners the same ([UltronProShapes.UserBubble]), maximum width 80%. [note] is where the interjection goes.
 * When holding the user's current screen, the screenshot thumbnail and the "Your current screen · App · The moment," with the postscript in the bubble below (see [UserMessage]).
 * When attached to the attachment, the top shows photo slots and file cards (see [SentAttachments]), open the view page in the app; If you write something, create a new bubble below, and the path lines won't be displayed.
 * When citing the previous message, the top is the citation (see [SentQuote]). Long press the bubble to pop up copy / quote / select text ([key] identify which item it is, see [MessageArea]).
 * When asking a page on a browser page, the top is 'Web · The selected words (see [SentPage]), and the page description does not display those lines.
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
    /** The small source text at the end of the bubble ('via Claude', 'Computer Delivery'...); This page is marked as null. */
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
            // If you have edited (haven't reposted yet, or keep the pre-revision version after reposting), mark it as 'edited'. If there's an earlier version, click to view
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
                // User bubbles are solid color with light accents + dark text: the selected background color uses a slightly darker accent, and the handles remain accent colors (painted outside the bubbles).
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
    // Source paste at the bottom right corner of the last line of text (like time in chat apps): If you can place it, it's on the same line as the last line, aligned with the underline; if not, start on the next line and move to the right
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

/** Long press the message to lift: [color] Bottom, with shadow; If it's too long (at most half a screen), only the beginning is shown, cropped from below. */
@Composable
private fun LiftedMessage(shape: Shape, color: Color, content: @Composable () -> Unit) {
    Box(
        Modifier.floatShadow(UltronProTheme.colors, shape).background(color, shape).clip(shape)
            .wrapContentHeight(Alignment.Top, unbounded = true),
    ) { content() }
}

/** Width of the screenshot thumbnail on the dialog page. */
private val ChatThumbWidth = 110.dp

/** Generating answers: placed on a light gray background like the completed answers. */
@Composable
private fun DraftText(text: String, generating: Boolean) {
    MarkdownText(
        text, AnswerText.copy(color = UltronProTheme.colors.ink),
        Modifier.padding(bottom = ReplyGap).answerSurface(), streaming = generating,
    )
}

/** After the end, the small text for the interjection is weakened: right-aligned, slightly lighter than the main text, closely following the user's message, distinguishing between main and secondary responses. */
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
 * A response from ULTRON-PRO: Long press to pop up copy / quote / select text (see [MessageArea]), copying or quoting is plain text without Markdown symbols;
 * [modifier] is the bottom of the answer; the one you lift is the same text placed on the white card. When selecting text, the handle for the selection is in a separate pop-up window; the drag handle does not bring it out of the sidebar.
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
 * ULTRON-PRO's answer is base: light colors are light gray solid colors, dark colors are brighter solid colors; No overlapping transparency, no added shadows. The four corners are rounded alike.
 * Short ones stick to the width of the text, long ones are covered in width; Front desk recalls, reports, and old-fashioned answers all use this method.
 */
@Composable
internal fun Modifier.answerSurface(): Modifier =
    background(UltronProTheme.colors.answer, UltronProShapes.AnswerBubble)
        .padding(horizontal = 13.dp, vertical = 10.dp)

/** ULTRON-PRO The distance between two speakers (two different wheels); The number of pieces in the same round is [ReplyGap]. */
internal val TurnGap = 12.dp

/**
 * If the front desk replies on the [[i] round, leave extra distance above: if there are no users this round (report and ULTRON-PRO continue), and if there is another turn above,
 * Adding [TurnGap], it was clear that ULTRON-PRO was speaking again; If there are users, don't leave them apart or during the first round.
 */
internal fun turnGapAbove(exchanges: List<Exchange>, i: Int): androidx.compose.ui.unit.Dp {
    val ex = exchanges.getOrNull(i) ?: return 0.dp
    return if (i > 0 && ex.deskReply != null && ex.goal.isEmpty()) TurnGap - ReplyGap else 0.dp
}

/**
 * For users in the [[i] round, write the name of the AI when "jing..." in the bubble: write every sentence that brings the source,
 * It makes it instantly clear who wrote this sentence (computers or other AI send several sentences in a row but mark every sentence). No source (typed in ULTRON-PRO) is null.
 */
internal fun viaShown(exchanges: List<Exchange>, i: Int): String? {
    val ex = exchanges.getOrNull(i) ?: return null
    return ex.via?.takeIf { it.isNotBlank() && ex.goal.isNotEmpty() }
}

/** Circle: Light-colored ring, with a solid color section on top. [spinning] When fake (with animation off, stop waiting for you), it stays in place. */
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
