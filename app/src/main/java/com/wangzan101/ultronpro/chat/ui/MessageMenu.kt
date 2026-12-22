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
 * A message long on the dialogue page: [key], which one of them is it? [from], who says [text] is a copy, quote, pure text?
 * (The answer is the Markdown symbol, the user's message is the attachment, screen, quote line), the one where it is in the window and the size, the [lifted] painting lifts.
 */
internal class MessageTarget(
    val key: String,
    val from: QuoteMessage.From,
    val text: String,
    val bounds: Rect,
    val lifted: @Composable () -> Unit,
)

/** The long menu of the dialogue page to which the message is given: [selecting] is the one in the "Selection Text" at this time, [open] popup menu, [quoteSelection] adds the selected text to the list for comment. */
internal class MessageMenuHost(
    val selecting: String?,
    val quote: (QuoteMessage.From, String) -> Unit,
    val open: (MessageTarget) -> Unit,
    val quoteSelection: (QuoteMessage.From, String) -> Unit = { _, _ -> },
)

/** When there is no message (testing a component alone), the text is still selected by long pressing. */
internal val LocalMessageMenu = compositionLocalOf<MessageMenuHost?> { null }

/** Callback when the user taps the Resend action under an edited user message bubble. */
internal val LocalResendEditedTurn = compositionLocalOf<((Int) -> Unit)?> { null }

/** Cut text from the selection range: there is no range, the ranges overlap, or all the text is blank → null (equal to not selected). */
internal fun sliceSelection(text: String, range: TextRange?): String? =
    range?.let { text.substring(it.min, it.max) }?.trim()?.takeIf { it.isNotEmpty() }

/** Spell the selected fragments across multiple text blocks into one paragraph in reading order (top to bottom, left to right in the same row); an empty list or spelling out is empty → null. */
internal fun readingOrderText(parts: List<Pair<Offset, String>>): String? =
    parts.sortedWith(compareBy({ it.first.y }, { it.first.x }))
        .joinToString("\n") { it.second }
        .takeIf { it.isNotEmpty() }

/** The text in the non-empty selection in the current registrar (spelled in reading order when crossing blocks); there is no selection or the registrar is not a standard implementation → null. In Compose 1.7, Selection / SelectionRegistrarImpl are all internal, and the visibility is suppressed to read like Compose itself. */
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

/** The Quote and Comment button that floats on the message when the selected text is selected: Click to add the selected text to the list to be sent and exit the selection. */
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

/** The currently selected text in this SelectionContainer; it is not selected or all selected are blank → null. LocalSelectionRegistrar is internal in Compose 1.7, and here suppresses visibility for reading just like Compose itself. */
@Suppress("INVISIBLE_MEMBER", "INVISIBLE_REFERENCE")
@Composable
private fun rememberSelectedQuote(): String? {
    val registrar = LocalSelectionRegistrar.current
    val state = remember(registrar) { derivedStateOf { registrar.currentSelectedText() } }
    return state.value
}

/**
 * Text part of a message: Long click (push) to copy the text menu of the / reference to /; the long click on the "Select Text" system for the change back ([selectTag] is marked on the electoral constituency).
 * Text links are open to the same point (click to process the text first). File cards, " View process " are not included. [text] does not play menus when there is no time.
 * [modifier] is the bottom (background, width, padding) of this message. The raised one is placed according to its position and size; the margins are placed outside.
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
    // Position and size in windows (without loss of part of the roll-out list); read only in the backhand and not cause reorganization
    val bounds = remember { mutableStateOf(Rect.Zero) }
    // The gestures are always the latest, not the recombinant, drop to half the length
    val open by rememberUpdatedState({ host.open(MessageTarget(key, from, text, bounds.value, lifted)) })
    Box(
        Modifier
            .onGloballyPositioned { bounds.value = Rect(it.positionInWindow(), it.size.toSize()) }
            .swipeToQuote(host, key, bounds) { host.quote(from, text) }
            .then(modifier)
            .pointerInput(Unit) {
                detectTapGestures(onLongPress = {
                    // Just like the system
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    open()
                })
            }
            .semantics { onLongClick(label) { open(); true } }
            .testTag("message-$key"),
    ) { content() }
}

/**
 * The menu after long-pressing a message (the same as the long-press dialogue in the sidebar, see [LongPressMenu]): the message is lifted, and below is the copy, quote, and text selection;
 * The answer is "from here" and "from here" (see [onBranch], [onBranchRetry]) for the user. The user is right, and the menu is right.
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
) {
    LongPressMenu(
        target.bounds, progress, pane = stringResource(R.string.chat_message_actions), tag = "message-menu",
        entries = buildList {
            add(MenuEntry(stringResource(R.string.chat_copy), UltronProIcons.Copy, "message-menu-copy", onClick = onCopy))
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

/** The layer behind when the menu is open: starting from Android 12, the progress blur ([MenuBlur]) appears, and the menu is accessible and read-only. Nothing is added when the menu is not open. */
internal fun Modifier.behindMenu(open: Boolean, progress: () -> Float): Modifier =
    if (!open) this else this
        .then(
            if (GlassBlurSupported) Modifier.graphicsLayer {
                val r = MenuBlur.toPx() * progress()
                renderEffect = if (r >= 0.5f) BlurEffect(r, r, TileMode.Clamp) else null
            } else Modifier,
        )
        .clearAndSetSemantics {}

/** Puts the message in the clipboard in plain text, suggesting "replicated". */
internal fun copyMessage(context: Context, text: String) {
    context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("ULTRON-PRO", text))
    Toast.makeText(context, context.getString(R.string.chat_copied), Toast.LENGTH_SHORT).show()
}

/** The quote reads "Quote ULTRON-PRO:..." and "Repeat your words:..." */
@Composable
private fun quoteDescription(q: QuoteMessage.Quote): String =
    stringResource(if (q.from == QuoteMessage.From.UltronPro) R.string.chat_quoting_ultronpro else R.string.chat_quoting_you, q.text)

/** List of citations to be sent above the input box: each vertical line, citation summary (up to two lines), single-line comment input box, × on the right to delete. */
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

/** The one quoted in the user's words: a small lighted piece above the bubble; many periods are listed by article, and a small line is followed when comments are made. */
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
