package com.wangzan101.ultronpro.capsule




import com.wangzan101.ultronpro.R
import com.wangzan101.ultronpro.i18n.tr
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.collapse
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.expand
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.wangzan101.ultronpro.ui.MarkdownText
import com.wangzan101.ultronpro.chat.ui.ScreenCopy
import com.wangzan101.ultronpro.chat.ui.UserMessage
import com.wangzan101.ultronpro.task.jumpTarget
import com.wangzan101.ultronpro.ui.components.ScrollToBottomButton
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeSource
import com.wangzan101.ultronpro.ui.components.scrollListToBottom
import com.wangzan101.ultronpro.ui.theme.UltronProIcons
import com.wangzan101.ultronpro.ui.theme.UltronProShapes
import com.wangzan101.ultronpro.ui.theme.UltronProTheme
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * Dialogue card: The dialogue back and forth scrolls in the middle; when you are asked to answer or agree, the button is fixed below the back and forth, and below that is the input box and "Return to ULTRON-PRO".
 * When there is no task, it is an idle card (the title bar can open a new conversation). When idle, "Teach ULTRON-PRO" is hidden in the arrow above the input field and is not expanded by default.
 */
@Composable
internal fun ChatCard(
    card: CardView.Chat, thread: ChatThread?, actions: CardActions, elapsed: @Composable (Long?) -> String?,
    height: Dp, handle: Modifier, input: @Composable () -> Unit, queuedCount: Int = 0, onQueued: (() -> Unit)? = null,
) {
    val r = card.run
    CardFrame(height) {
        if (r == null) IdleHeader(card, actions, handle)
        else Header(
            ScreenCopy.plain(thread?.title ?: r.run.goal).ifBlank { "ULTRON-PRO" },
            listOfNotNull(CapsuleCards.status(r.kind), elapsed(r.startedAt)).joinToString(" · "),
            actions, handle,
        )
        Box(Modifier.padding(top = 8.dp).weight(1f).fillMaxWidth()) {
            // When the conversation is changed (the idle card switches to a new conversation), read again from the latest question of that conversation.
            if (thread != null) key(card.target) { ThreadList(thread, card.conversationId, actions) }
        }
        if (r != null) Pinned(card.content, r.run.key, actions)
        QueuedLine(queuedCount, onQueued)
        if (r == null) TeachShelf(actions::teach, actions::voiceChat)
        input()
        // That thing that returns to the conversation that occupied the phone while waiting for the phone seat
        FooterLinks(actions, card.target?.let { id -> CardCopy.BACK_TO_ULTRONPRO to { actions.openUltronPro(r?.run?.state?.jumpTarget(id) ?: id) } })
    }
}

/**
 * "Teaching ULTRON-PRO" directly above the free card input field: By default, only one arrow is left. Click to open the entrance, and then click to close.
 * The arrow points upward when folded and downward when unfolded. The floating layer in learning does not go here.
 */
@Composable
private fun TeachShelf(onTeach: () -> Unit, onVoiceChat: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    val name = tr(R.string.teach_menu)
    val expandLabel = tr(R.string.teach_shelf_expand)
    val collapseLabel = tr(R.string.teach_shelf_collapse)
    val action = if (open) collapseLabel else expandLabel
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        if (open) Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
            TextLink(name, onClick = onTeach)
            TextLink(tr(R.string.voicecall_menu), onClick = onVoiceChat)
        }
        Box(
            Modifier.testTag("capsule-teach-shelf").widthIn(min = 48.dp).height(28.dp).clip(UltronProShapes.Pill)
                .clickable(role = Role.Button, onClickLabel = action) { open = !open }
                .semantics {
                    contentDescription = name
                    stateDescription = action
                    if (open) collapse(collapseLabel) { open = false; true } else expand(expandLabel) { open = true; true }
                },
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                UltronProIcons.Chevron, null,
                Modifier.size(16.dp).graphicsLayer { rotationZ = if (open) 90f else -90f },
                tint = UltronProTheme.colors.ink3,
            )
        }
    }
}

/**
 * The bottom line of the card: [primary] ("View Process" "Return to ULTRON-PRO"; there is no idle card when there is no dialogue) and the gray "Close Suspension Capsule".
 * The × in the upper right corner is just for hiding; those who want to stop the capsule from appearing can close it here without having to go to the settings.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun FooterLinks(actions: CardActions, primary: Pair<String, () -> Unit>?) {
    FlowRow(
        Modifier.fillMaxWidth().padding(top = 6.dp),
        horizontalArrangement = Arrangement.Center,
    ) {
        primary?.let { (text, onClick) ->
            Row(Modifier.align(Alignment.CenterVertically), verticalAlignment = Alignment.CenterVertically) {
                TextLink(text, onClick = onClick)
                Text("·", style = Sub, color = UltronProTheme.colors.ink3)
            }
        }
        Box(Modifier.align(Alignment.CenterVertically)) {
            TextLink(CardCopy.HIDE_CAPSULE, UltronProTheme.colors.ink3, actions::hideCapsule)
        }
    }
}

/**
 * The back-and-forth of the conversation (oldest on top): When opening, the latest sentence you said will stop at the top; scroll to the top and load a few more rounds, and the list will stop at the same place according to the key of each item;
 * Words that are longer will only follow you down when you are already at the bottom (same as the conversation page); scroll to it when a new question comes. [footer] comes after the last one.
 */
@Composable
internal fun ThreadList(thread: ChatThread, conversationId: String?, actions: CardActions, footer: (@Composable () -> Unit)? = null) {
    val c = UltronProTheme.colors
    val haze = remember { HazeState() }
    val density = LocalDensity.current
    val reduceMotion = UltronProTheme.reduceMotion
    val scope = rememberCoroutineScope()
    val state = rememberLazyListState(initialFirstVisibleItemIndex = thread.anchor)
    var following by remember { mutableStateOf(false) }
    var settled by remember { mutableStateOf(false) }
    var scrollingToBottom by remember { mutableStateOf(false) }
    var scrollToBottomJob by remember { mutableStateOf<Job?>(null) }
    LaunchedEffect(state) {
        snapshotFlow { state.layoutInfo.totalItemsCount }.first { it > 0 }
        following = !state.canScrollForward
        settled = true
        var wasScrolling = false
        snapshotFlow { state.isScrollInProgress to !state.canScrollForward }.collect { (scrolling, atEnd) ->
            if (!scrollingToBottom && (scrolling || wasScrolling)) following = atEnd
            wasScrolling = scrolling
        }
    }
    val canScrollForward by remember { derivedStateOf { state.canScrollForward } }
    val showScrollToBottom = settled && thread.items.isNotEmpty() && !following && canScrollForward
    val anchorKey = thread.items.getOrNull(thread.anchor)?.key
    var lastAnchor by remember { mutableStateOf(anchorKey) }
    LaunchedEffect(anchorKey) {
        if (anchorKey == lastAnchor) return@LaunchedEffect
        lastAnchor = anchorKey
        scrollToBottomJob?.cancel()
        state.scrollToItem(thread.anchor)
        following = !state.canScrollForward
    }
    // Answers are typeset in Markdown (parsed in the background during streaming), and the height changes only after they are arranged: sorted by the number of items and the height of the last item, not by word count.
    LaunchedEffect(state) {
        snapshotFlow {
            val info = state.layoutInfo
            info.totalItemsCount to info.visibleItemsInfo.lastOrNull()?.takeIf { it.index == info.totalItemsCount - 1 }?.size
        }.collect { (n, _) ->
            if (following && !state.isScrollInProgress && n > 0) state.scrollToItem(n - 1, END_OFFSET)
        }
    }
    if (thread.hasEarlier) LaunchedEffect(thread.items.size) {
        snapshotFlow { state.firstVisibleItemIndex == 0 }.first { it }
        actions.loadEarlier()
    }
    Box(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.testTag("capsule-thread").fillMaxSize().hazeSource(haze), state = state) {
            items(thread.items, key = { it.key }) { item ->
                when (item) {
                    // The sentence with the screen: thumbnail and "Your screen at the moment · App · Moment", add another bubble with the postscript
                    is ThreadItem.User -> BoxWithConstraints(Modifier.fillMaxWidth().padding(top = 6.dp, bottom = 8.dp), contentAlignment = Alignment.CenterEnd) {
                        val maxWidth = maxWidth
                        Column(horizontalAlignment = Alignment.End) {
                            UserMessage(conversationId, item.text, ThreadThumbWidth) { text ->
                                Text(
                                    text,
                                    Modifier.widthIn(max = maxWidth * 0.8f).background(c.accent, BubbleShape).padding(horizontal = 11.dp, vertical = 7.dp),
                                    style = Body, color = c.onAccent,
                                )
                            }
                            // The destination of the inserted words (received, added, next thing)
                            item.note?.let { Text(it, Modifier.padding(top = 2.dp, end = 4.dp), style = Sub, color = c.ink3) }
                        }
                    }
                    is ThreadItem.Note -> Text(
                        item.text, Modifier.padding(bottom = 4.dp), style = Sub,
                        color = if (item.kind.needsYou) c.warn else c.ink3, maxLines = 2, overflow = TextOverflow.Ellipsis,
                    )
                    // Tables and code blocks can be slid left and right in their own area without stretching the card; links can be opened in separate tasks and can also be clicked in the floating layer.
                    is ThreadItem.Answer -> if (!item.cut) {
                        MarkdownText(item.text, Body.copy(color = c.ink), Modifier.fillMaxWidth().padding(bottom = 8.dp), streaming = item.streaming)
                    } else Column(Modifier.fillMaxWidth().padding(bottom = 8.dp)) {
                        // The paragraph interrupted by the interruption: light color, a line of small words below (same sentence as the conversation page)
                        MarkdownText(item.text, Body.copy(color = c.ink2), Modifier.fillMaxWidth(), streaming = false)
                        Text(tr(R.string.steer_interrupted_reply), Modifier.padding(top = 2.dp), style = Sub, color = c.ink3)
                    }
                }
            }
            // The paragraph following the round trip (the current steps in the browser page panel): follow the last one, and go down together when you reach the bottom.
            footer?.let { f -> item(FOOTER_KEY) { f() } }
        }
        ScrollToBottomButton(
            visible = showScrollToBottom,
            onClick = {
                scrollToBottomJob?.cancel()
                following = true
                scrollToBottomJob = scope.launch {
                    scrollingToBottom = true
                    try {
                        scrollListToBottom(state, density, reduceMotion)
                        following = !state.canScrollForward
                    } finally {
                        scrollingToBottom = false
                    }
                }
            },
            modifier = Modifier.align(Alignment.BottomEnd).padding(end = 4.dp, bottom = 6.dp),
            haze = haze,
            reduceMotion = reduceMotion,
            buttonSize = KeySize,
            iconSize = 18.dp,
            tag = "capsule-scroll-to-bottom",
        )
    }
}

private const val FOOTER_KEY = "thread-footer"

/** The width of the screenshot thumbnail in the card. */
private val ThreadThumbWidth = 78.dp

/** When you reach the bottom, scroll to the last item and then go down so many pixels to get to the real bottom from the list. */
private const val END_OFFSET = 1_000_000
