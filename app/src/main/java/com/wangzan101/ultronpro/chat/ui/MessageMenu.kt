@file:Suppress("INVISIBLE_MEMBER", "INVISIBLE_REFERENCE")

package com.wangzan101.ultronpro.chat.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.LocalSelectionRegistrar
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.text.selection.SelectionRegistrar
import androidx.compose.foundation.text.selection.SelectionRegistrarImpl
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import com.wangzan101.ultronpro.R
import com.wangzan101.ultronpro.core.agent.QuoteMessage
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.clearAndSetSemantics
import com.wangzan101.ultronpro.ui.components.GlassBlurSupported
import com.wangzan101.ultronpro.ui.components.UltronProTextField
import com.wangzan101.ultronpro.ui.components.cardSurface
import com.wangzan101.ultronpro.ui.theme.UltronProIcons
import com.wangzan101.ultronpro.ui.theme.UltronProTheme
import com.wangzan101.ultronpro.ui.theme.UltronProType
import com.wangzan101.ultronpro.ui.theme.UltronProRadius
import com.wangzan101.ultronpro.ui.theme.UltronProShapes
import com.wangzan101.ultronpro.settings.ui.models.edit
import com.wangzan101.ultronpro.ui.Route

/**
 * A message long-pressed on the chat page: [key] to identify which one (the "Select Text" is it), [from] who said it, [text] is plain text for copying or quoting
 * (The answer removes the Markdown symbol; for the user, the attachments, screens, and references are removed). [bounds] is its position and size in the window, and [lifted] is the image that is raised.
 */
internal class MessageTarget(
    val key: String,
    val from: QuoteMessage.From,
    val text: String,
    val bounds: Rect,
    val lifted: @Composable () -> Unit,
)

/** Long-press menu for messages on the chat page: [selecting] is the item currently in the "Select Text" section. [open] pops up the menu, and [quoteSelection] adds the selected text to the pending reference. */
internal class MessageMenuHost(
    val selecting: String?,
    val quote: (QuoteMessage.From, String) -> Unit,
    val open: (MessageTarget) -> Unit,
    val quoteSelection: (QuoteMessage.From, String) -> Unit = { _, _ -> },
)

/** If none exists (testing a component individually), the message will continue to be long-pressed to select the text. */
internal val LocalMessageMenu = compositionLocalOf<MessageMenuHost?> { null }

/** Callback when the user taps the Resend action under an edited user message bubble. */
internal val LocalResendEditedTurn = compositionLocalOf<((Int) -> Unit)?> { null }

/** Cut text from the selection range: no range, range overlap, or all blank → null (equal to no selection). */
internal fun sliceSelection(text: String, range: TextRange?): String? =
    range?.let { text.substring(it.min, it.max) }?.trim()?.takeIf { it.isNotEmpty() }

/** Segments selected across multiple text blocks are assembled into a paragraph in reading order (top to bottom, left to right by the same group); Empty lists or spelled out are empty → null. */
internal fun readingOrderText(parts: List<Pair<Offset, String>>): String? =
    parts.sortedWith(compareBy({ it.first.y }, { it.first.x }))
        .joinToString("\n") { it.second }
        .takeIf { it.isNotEmpty() }

/** Non-empty selection text in the current registrar (when crossing blocks, it is written in reading order); No selection or registrar is not a standard implementation → null. In Compose 1.7, Selection / SelectionRegistrarImpl are both internal, and here, just like Compose itself, it suppresses visibility to read. */
@Suppress("INVISIBLE_MEMBER", "INVISIBLE_REFERENCE")
private fun SelectionRegistrar?.currentSelectedText(): String? {
    val impl = this as? SelectionRegistrarImpl ?: return null
    val parts = mutableListOf<Pair<Offset, String>>()
    impl.subselections.forEach { id, sel ->
        val selectable = impl.selectableMap[id] ?: return@forEach
        val text = selectable.getText().text
        val lo = minOf(sel.start.offset, sel.end.offset).coerceAtLeast(0)
        val hi = maxOf(sel.start.offset, sel.end.offset).coerceAtMost(text.length)
        if (lo >= hi) return@forEach
        val frag = sliceSelection(text, TextRange(lo, hi)) ?: return@forEach
        parts += (selectable.getLayoutCoordinates()?.positionInRoot() ?: Offset.Zero) to frag
    }
    return readingOrderText(parts)
}

/** When selecting text, the "Quote and Comment" button floating on the message: click to add the selected text to the to-send list and exit the selection state. */
@Composable
private fun SelectQuoteButton(onClick: () -> Unit, modifier: Modifier = Modifier) {
    val c = UltronProTheme.colors
    val label = stringResource(R.string.chat_quote_select)
    Row(
        modifier
            .cardSurface(c, QuoteShape)
            .clickable(role = Role.Button, onClickLabel = label, onClick = onClick)
            .testTag("quote-select-button")
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(UltronProIcons.Quote, null, Modifier.size(14.dp), tint = c.accent)
        Text(label, Modifier.padding(start = 6.dp), style = UltronProType.Caption, color = c.accent, maxLines = 1)
    }
}

/** The text currently selected in this SelectionContainer; Not selected or all selected blanks → null. LocalSelectionRegistrar in Compose 1.7 is internal, and like Compose itself, it suppresses visibility when reading. */
@Suppress("INVISIBLE_MEMBER", "INVISIBLE_REFERENCE")
@Composable
private fun rememberSelectedQuote(): String? {
    val registrar = LocalSelectionRegistrar.current
    val state = remember(registrar) { derivedStateOf { registrar.currentSelectedText() } }
    return state.value
}

/**
 * The text part of a message: long press (shake) to open the Copy/Quote/Select Text menu; Select the "Select Text" bar and return to the system by long-pressing to select it ([selectTag] is marked on the selection area).
 * Continue clicking the link in the text (click to process the text inside). Document cards and the "viewing process" are not included. [text] does not pop up when empty.
 * [modifier] is the base of the message itself (background, width, plying), and the raised one is positioned and sized accordingly; Outer margins are placed outside.
 */
@Composable
internal fun MessageArea(
    key: String,
    from: QuoteMessage.From,
    text: String,
    selectTag: String,
    modifier: Modifier = Modifier,
    lifted: @Composable () -> Unit,
    content: @Composable () -> Unit,
) {
    val host = LocalMessageMenu.current
    if (host == null || text.isBlank()) {
        SelectionContainer(modifier.testTag(selectTag)) { content() }
        return
    }
    if (host.selecting == key) {
        SelectionContainer(Modifier.testTag(selectTag).then(modifier)) {
            val selected = rememberSelectedQuote()
            Box {
                content()
                if (selected != null) {
                    SelectQuoteButton(
                        onClick = { host.quoteSelection(from, selected) },
                        modifier = Modifier
                            .align(if (from == QuoteMessage.From.You) Alignment.BottomEnd else Alignment.BottomStart)
                            .padding(8.dp),
                    )
                }
            }
        }
        return
    }
    val haptic = LocalHapticFeedback.current
    val label = stringResource(R.string.chat_message_actions)
    // Position and size within the window (do not crop out parts of the rollout list); It only reads in callbacks and does not cause reorganization
    val bounds = remember { mutableStateOf(Rect.Zero) }
    // Always use the latest gesture (the stream response will keep recombining), without restarting or dropping the long press halfway through
    val open by rememberUpdatedState({ host.open(MessageTarget(key, from, text, bounds.value, lifted)) })
    Box(
        Modifier
            .onGloballyPositioned { bounds.value = Rect(it.positionInWindow(), it.size.toSize()) }
            .swipeToQuote(host, key, bounds) { host.quote(from, text) }
            .then(modifier)
            .pointerInput(Unit) {
                detectTapGestures(onLongPress = {
                    // Just like holding down in the system, shake once
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    open()
                })
            }
            .semantics { onLongClick(label) { open(); true } }
            .testTag("message-$key"),
    ) { content() }
}

/**
 * After long-pressing a message, the menu (which looks the same as long-pressing a conversation in the sidebar, see [LongPressMenu]): The message is raised, below which are copy, reference, and select text;
 * A completed answer can be "branched from here," and the user's own words can be "asked again from here" (see [onBranch], [[onBranchRetry]). The user's own words are aligned to the right, and the menu is aligned to the right.
 */
@Composable
internal fun MessageMenu(
    target: MessageTarget,
    progress: () -> Float,
    onCopy: () -> Unit,
    onQuote: () -> Unit,
    onSelect: () -> Unit,
    onDismiss: () -> Unit,
    onEdit: (() -> Unit)? = null,
    onWithdraw: (() -> Unit)? = null,
    onBranch: (() -> Unit)? = null,
    onBranchRetry: (() -> Unit)? = null,
    onSaveTask: (() -> Unit)? = null,
    onRead: (() -> Unit)? = null,
) {
    LongPressMenu(
        target.bounds, progress, pane = stringResource(R.string.chat_message_actions), tag = "message-menu",
        entries = buildList {
            add(MenuEntry(stringResource(R.string.chat_copy), UltronProIcons.Copy, "message-menu-copy", onClick = onCopy))
            onRead?.let { add(MenuEntry(stringResource(R.string.chat_read_aloud), UltronProIcons.Sound, "message-menu-read", onClick = it)) }
            add(MenuEntry(stringResource(R.string.chat_quote), UltronProIcons.Quote, "message-menu-quote", onClick = onQuote))
            add(MenuEntry(stringResource(R.string.chat_select_text), UltronProIcons.SelectText, "message-menu-select", onClick = onSelect))
            onSaveTask?.let { add(MenuEntry(stringResource(R.string.saved_task_save), UltronProIcons.Star, "message-menu-save-task", onClick = it)) }
            onBranch?.let { add(MenuEntry(stringResource(R.string.chat_branch), UltronProIcons.Route, "message-menu-branch", onClick = it)) }
            onBranchRetry?.let { add(MenuEntry(stringResource(R.string.chat_branch_retry), UltronProIcons.Route, "message-menu-branch-retry", onClick = it)) }
            onEdit?.let { add(MenuEntry(stringResource(R.string.chat_edit_message), UltronProIcons.Edit, "message-menu-edit", onClick = it)) }
            onWithdraw?.let { add(MenuEntry(stringResource(R.string.chat_withdraw_message), UltronProIcons.Close, "message-menu-withdraw", onClick = it)) }
        },
        onDismiss = onDismiss,
        alignEnd = target.from == QuoteMessage.From.You,
        lifted = target.lifted,
    )
}

/** When the menu is open, the layer behind it: starting from Android 12, the progress by clicking is blurred ([MenuBlur]), and the menu reads only without obstacles. When the menu isn't open, nothing is added. */
internal fun Modifier.behindMenu(open: Boolean, progress: () -> Float): Modifier =
    if (!open) this else this
        .then(
            if (GlassBlurSupported) Modifier.graphicsLayer {
                val r = MenuBlur.toPx() * progress()
                renderEffect = if (r >= 0.5f) BlurEffect(r, r, TileMode.Clamp) else null
            } else Modifier,
        )
        .clearAndSetSemantics {}

/** Place the plain text of the message into the clipboard and prompt "Copied." */
internal fun copyMessage(context: Context, text: String) {
    context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("ULTRON-PRO", text))
    Toast.makeText(context, context.getString(R.string.chat_copied), Toast.LENGTH_SHORT).show()
}

/** How to pronounce quotes for screen readers: "Quote ULTRON-PRO: ......" "Quote your words: ......." */
@Composable
private fun quoteDescription(q: QuoteMessage.Quote): String =
    stringResource(if (q.from == QuoteMessage.From.UltronPro) R.string.chat_quoting_ultronpro else R.string.chat_quoting_you, q.text)

/** List of citations to be posted above the input box: one vertical line per line, citation summary (up to two lines), single-line comment input box, right × delete. */
@Composable
internal fun QuoteList(
    quotes: QuoteMessage.Quotes,
    onRemove: (Int) -> Unit,
    onNote: (Int, String) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier.fillMaxWidth().testTag("quote-list"), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        quotes.items.forEachIndexed { index, item ->
            QuoteRow(quotes.from, item, index, onRemove, onNote)
        }
    }
}

@Composable
private fun QuoteRow(
    from: QuoteMessage.From,
    item: QuoteMessage.AnnotatedQuote,
    index: Int,
    onRemove: (Int) -> Unit,
    onNote: (Int, String) -> Unit,
) {
    val c = UltronProTheme.colors
    val remove = stringResource(R.string.chat_quote_remove)
    val said = quoteDescription(QuoteMessage.Quote(from, item.text))
    Column(
        Modifier.fillMaxWidth().testTag("quote-item-$index").cardSurface(c, QuoteShape).padding(start = 12.dp, top = 6.dp, bottom = 6.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.width(3.dp).height(30.dp).background(c.accent, CircleShape))
            Text(
                item.text, Modifier.weight(1f).padding(start = 10.dp).semantics { contentDescription = said },
                style = UltronProType.Caption, color = c.ink2, maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
            Box(
                Modifier.size(40.dp).clip(CircleShape)
                    .clickable(role = Role.Button, onClickLabel = remove, onClick = { onRemove(index) })
                    .semantics { contentDescription = remove }
                    .testTag("quote-remove-$index"),
                contentAlignment = Alignment.Center,
            ) {
                Icon(UltronProIcons.Close, null, Modifier.size(14.dp), tint = c.ink3)
            }
        }
        UltronProTextField(
            value = item.note,
            onValueChange = { onNote(index, it) },
            modifier = Modifier.fillMaxWidth().padding(top = 4.dp).testTag("quote-note-$index"),
            textStyle = UltronProType.Caption,
            placeholder = { Text(stringResource(R.string.chat_quote_note_hint), style = UltronProType.Caption, color = c.ink3, maxLines = 1) },
            singleLine = true,
        )
    }
}

/** The one mentioned by the user was: a small patch of light color above the bubble; For multiple paragraphs, list each item one by one; if there are annotations, a small line of text below. */
@Composable
internal fun SentQuote(quotes: QuoteMessage.Quotes, maxWidth: Dp) {
    val c = UltronProTheme.colors
    val said = quoteDescription(QuoteMessage.Quote(quotes.from, quotes.items.joinToString("；") { it.text }))
    Column(
        Modifier.padding(bottom = 4.dp).widthIn(max = maxWidth).background(c.ink.copy(alpha = 0.05f), QuoteShape)
            .padding(horizontal = 10.dp, vertical = 6.dp)
            .semantics(mergeDescendants = true) { contentDescription = said }
            .testTag("sent-quote"),
    ) {
        quotes.items.forEachIndexed { index, item ->
            if (index > 0) Spacer(Modifier.height(4.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.width(2.dp).height(16.dp).background(c.ink3, CircleShape))
                Text(item.text, Modifier.padding(start = 8.dp), style = UltronProType.Caption, color = c.ink2, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            if (item.note.isNotBlank()) {
                Text(item.note, Modifier.padding(start = 10.dp, top = 2.dp), style = UltronProType.Hint, color = c.ink3, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
internal fun EditMessageBanner(editing: EditingMessage, onCancel: () -> Unit, modifier: Modifier = Modifier) {
    val c = UltronProTheme.colors
    val cancelLabel = stringResource(R.string.chat_edit_cancel)
    val title = stringResource(R.string.chat_editing_message)
    Row(
        modifier.fillMaxWidth().testTag("composer-edit-banner").cardSurface(c, QuoteShape).padding(start = 12.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.width(3.dp).height(30.dp).background(c.accent, CircleShape))
        Icon(UltronProIcons.Edit, null, Modifier.padding(start = 10.dp).size(15.dp), tint = c.accent)
        androidx.compose.foundation.layout.Column(Modifier.weight(1f).padding(start = 8.dp)) {
            Text(title, style = UltronProType.Caption, color = c.accent, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (editing.previewText.isNotEmpty()) {
                Text(editing.previewText, style = UltronProType.Hint, color = c.ink3, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        Box(
            Modifier.size(40.dp).clip(CircleShape)
                .clickable(role = Role.Button, onClickLabel = cancelLabel, onClick = onCancel)
                .semantics { contentDescription = cancelLabel }
                .testTag("composer-edit-cancel"),
            contentAlignment = Alignment.Center,
        ) {
            Icon(UltronProIcons.Close, null, Modifier.size(14.dp), tint = c.ink3)
        }
    }
}

private val QuoteShape = UltronProShapes.Chip
