package com.wangzan101.ultronpro.capsule

import kotlinx.coroutines.delay

import androidx.compose.runtime.produceState

import com.wangzan101.ultronpro.chat.ui.KeptPageCopy

import com.wangzan101.ultronpro.R
import com.wangzan101.ultronpro.i18n.tr
import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.collapse
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.wangzan101.ultronpro.task.ConfirmationCopy
import com.wangzan101.ultronpro.task.jumpTarget
import com.wangzan101.ultronpro.chat.ui.ScreenCopy
import com.wangzan101.ultronpro.settings.RecommendedTask
import com.wangzan101.ultronpro.core.model.takeWhole
import com.wangzan101.ultronpro.settings.TaskTemplate
import com.wangzan101.ultronpro.ui.components.ButtonSize
import com.wangzan101.ultronpro.ui.components.UltronProButton
import com.wangzan101.ultronpro.ui.components.UltronProTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import com.wangzan101.ultronpro.ui.components.ButtonKind
import com.wangzan101.ultronpro.ui.components.UltronProLogo
import com.wangzan101.ultronpro.ui.theme.UltronProIcons
import com.wangzan101.ultronpro.ui.theme.UltronProShapes
import com.wangzan101.ultronpro.ui.theme.UltronProTheme

/** When the bottom of the card is [fixed], it is [height] (dialogue card), otherwise it is based on the height of the content, up to [height] (task card). */
@Composable
internal fun CardFrame(height: Dp, fixed: Boolean = true, content: @Composable ColumnScope.() -> Unit) {
    val c = UltronProTheme.colors
    Column(
        Modifier.testTag("capsule-card").width(cardWidth()).then(if (fixed) Modifier.height(height) else Modifier.heightIn(max = height))
            .glass(c, CardShape, need = false).padding(12.dp),
        content = content,
    )
}

/** Title bar (press it to drag the card, see onHandle of [CapsuleCard]): ULTRON-PRO icon on the left, title and status in the middle, and collapse on the right. */
@Composable
internal fun Header(title: String, sub: String, actions: CardActions, handle: Modifier) {
    val c = UltronProTheme.colors
    Row(handle.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        UltronProLogo(28.dp, corner = 14.dp)
        Column(Modifier.weight(1f).semantics(mergeDescendants = true) {}) {
            Text(title, style = Title, color = c.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(sub, style = Sub, color = c.ink3, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        IconButton(UltronProIcons.Close, CardCopy.COLLAPSE, actions::collapse)
    }
}

/** The words used as the title in the title bar: remove quotes, web page descriptions, etc. If it is too long, cut it to [TITLE_MAX] units, and do not cut a character in half. */
internal fun cardTitle(raw: String?): String = ScreenCopy.plain(raw.orEmpty()).let { if (it.length > TITLE_MAX) it.takeWhole(TITLE_MAX) + "…" else it }

/** The title line of the free card: "Continue to talk about... new conversation" or "new conversation" and then last talk"; when there is no dialogue, there is only "new conversation". */
@Composable
internal fun IdleHeader(card: CardView.Chat, actions: CardActions, handle: Modifier) {
    val c = UltronProTheme.colors
    val continuing = !card.fresh && card.conversationId != null
    Row(handle.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        UltronProLogo(28.dp, corner = 14.dp)
        Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
            Text(
                if (continuing) tr(R.string.card_continuing, cardTitle(card.title)) else CardCopy.NEW_CHAT,
                Modifier.weight(1f, fill = false), style = Title, color = c.ink, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            if (card.conversationId != null) {
                Text(" · ", style = Sub, color = c.ink3)
                TextLink(if (continuing) CardCopy.NEW_CHAT else CardCopy.CONTINUE_LAST) { actions.freshChat(continuing) }
            }
        }
        IconButton(UltronProIcons.Close, CardCopy.COLLAPSE, actions::collapse)
    }
}

@Composable
private fun IconButton(icon: ImageVector, label: String, onClick: () -> Unit) {
    Box(
        Modifier.size(32.dp).clip(UltronProShapes.Pill).clickable(role = Role.Button, onClickLabel = label, onClick = onClick)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, null, Modifier.size(18.dp), tint = UltronProTheme.colors.ink3)
    }
}

/**
 * A small list of commonly used tasks (the "common tasks" are clicked in the fan): replace the contents of the cards, click on the top and top of the [height], and roll on the list if you cannot drop it.
 * Each line is the mission title, and what happens when you write a little bit on the right ( "Direct" or "Filter" first, see [CapsuleLauncher.savedAction]), and then you give it to [onPick] in one line;
 * If there is no one, please give me an entry ([onManage]) to add in ULTRON-PRO. Under each line of the reading screen is a button that reads the title and the sentence on the right.
 */
@Composable
internal fun SavedCard(
    tasks: List<RecommendedTask>, onPick: (RecommendedTask) -> Unit, onManage: () -> Unit, onClose: () -> Unit, height: Dp = Dp.Unspecified,
) {
    val c = UltronProTheme.colors
    CardFrame(height, fixed = false) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            UltronProLogo(28.dp, corner = 14.dp)
            Text(tr(R.string.recommendations_title), Modifier.weight(1f), style = Title, color = c.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
            IconButton(UltronProIcons.Close, CardCopy.COLLAPSE, onClose)
        }
        if (tasks.isEmpty()) {
            Text(tr(R.string.capsule_arc_saved_empty), Modifier.padding(top = 10.dp), style = Body, color = c.ink2)
            Box(Modifier.padding(top = 12.dp).testTag("capsule-saved-add")) { Action(tr(R.string.capsule_arc_saved_add), ButtonKind.Tonal, onManage) }
        } else Column(Modifier.testTag("capsule-saved").padding(top = 6.dp).weight(1f, fill = false).verticalScroll(rememberScrollState())) {
            tasks.forEachIndexed { i, task ->
                if (i > 0) Box(Modifier.fillMaxWidth().height(1.dp).background(c.hair))
                val fill = CapsuleLauncher.savedAction(task) == SavedAction.Fill
                Row(
                    // clickable combines a line of words into a button
                    Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(UltronProShapes.Chip).clickable(role = Role.Button) { onPick(task) }
                        .padding(horizontal = 4.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(task.title, Modifier.weight(1f), style = Body, color = c.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        tr(if (fill) R.string.capsule_arc_saved_fill else R.string.capsule_arc_saved_send),
                        style = Sub, color = if (fill) c.accent else c.ink3, maxLines = 1,
                    )
                }
            }
        }
    }
}

/**
 * Fill in a blank for a common task (the list contains a line "To fill first" or a four-barted one): replace the card content with [SavedCard].
 * Each to-be-filled item has an input box with a name. The rules are the same as the filling box on the dialog page ([SavedFill]): each item must be filled in before the send button can be clicked, and the filled-in prompt word will be sent out.
 * [focusable] means that the card window can take focus at the moment (see [CapsuleController.openInput]): when it can take it, the first box gets the focus and the keyboard pops up;
 * When a certain frame gets focus, [onFocus] allows the window to get focus.
 */
@Composable
internal fun FillCard(
    fill: SavedFill, focusable: Boolean, onValue: (Int, String) -> Unit, onFocus: () -> Unit, onSend: () -> Unit, onClose: () -> Unit,
    height: Dp = Dp.Unspecified,
) {
    val c = UltronProTheme.colors
    val first = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    CardFrame(height, fixed = false) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            UltronProLogo(28.dp, corner = 14.dp)
            Text(fill.task.title, Modifier.weight(1f), style = Title, color = c.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
            IconButton(UltronProIcons.Close, CardCopy.COLLAPSE, onClose)
        }
        Column(Modifier.testTag("capsule-fill").padding(top = 8.dp).weight(1f, fill = false).verticalScroll(rememberScrollState())) {
            val last = fill.fields.lastIndex
            fill.fields.forEachIndexed { i, field ->
                UltronProTextField(
                    fill.values[i], { onValue(i, it) },
                    Modifier.fillMaxWidth().padding(top = if (i == 0) 0.dp else 8.dp).testTag("capsule-fill-$i")
                        .then(if (i == 0) Modifier.focusRequester(first) else Modifier)
                        .onFocusChanged { if (it.isFocused) onFocus() },
                    label = { Text(field) }, maxLines = 4,
                    keyboardOptions = KeyboardOptions(imeAction = if (i == last) ImeAction.Send else ImeAction.Next),
                    keyboardActions = KeyboardActions(onSend = { if (fill.text != null) onSend() }),
                )
            }
            if (fill.tooMany) Text(
                tr(R.string.task_fields_too_many, TaskTemplate.MAX_FIELDS), Modifier.padding(top = 8.dp), style = Sub, color = c.bad,
            )
        }
        UltronProButton(
            CardCopy.SEND, onSend, Modifier.padding(top = 12.dp).fillMaxWidth().testTag("capsule-fill-send"),
            kind = ButtonKind.Primary, size = ButtonSize.Medium, enabled = fill.text != null,
        )
    }
    LaunchedEffect(focusable) {
        if (focusable && fill.fields.isNotEmpty()) {
            first.requestFocus()
            keyboard?.show()
        }
    }
}

/** Task card: What you are operating on the app or web page at the moment; according to the height of the content, the middle section takes the one with the height of the small screen on the left and the text on the right (the step is at most as high as the small screen). */
@Composable
internal fun Detail(
    card: CardView.Detail, preview: Bitmap?, actions: CardActions, elapsed: @Composable (Long?) -> String?,
    height: Dp, handle: Modifier, input: @Composable () -> Unit, queuedCount: Int = 0, onQueued: (() -> Unit)? = null,
) {
    val c = UltronProTheme.colors
    val r = card.run
    val sub = listOfNotNull(CapsuleCards.status(r.kind), elapsed(r.startedAt)).joinToString(" · ")
    CardFrame(height, fixed = false) {
        Header(ScreenCopy.plain(r.run.goal).ifBlank { "ULTRON-PRO" }, sub, actions, handle)
        val screen = preview?.takeIf { CapsuleCards.showsScreen(card.content) }
        // The height limit of the step = high of the small image; equal of the width of the main screen when it is not available
        val config = LocalConfiguration.current
        val stepsMax = ScreenWidth / (screen?.let(::ratio) ?: ratio(config.screenWidthDp, config.screenHeightDp))
        Row(Modifier.padding(top = 10.dp).weight(1f, fill = false).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            if (screen != null) MiniScreen(screen) { actions.zoom(true) }
            Column(Modifier.weight(1f)) {
                val content = card.content
                // The steps in the work are lined up alone (rolling on your own, up to the size of a small picture), without the buttons you're going to order
                if (content is CardContent.Working) Steps(content.steps, stepsMax) else {
                    // Words rolling in this section; buttons you order are below, not following
                    Column(
                        Modifier.testTag("capsule-scroll").weight(1f, fill = false).verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        when (content) {
                            // I'm gonna line up on the job
                            is CardContent.Working -> Unit
                            is CardContent.Takeover -> {
                                Text(content.need, style = Strong, color = c.warn)
                                if (content.body.isNotEmpty()) Text(content.body, style = Body, color = c.ink2)
                                content.queueLine?.let { Text(it, style = Sub, color = c.ink3) }
                            }
                            is CardContent.Confirm -> {
                                Text(content.title, style = Strong, color = c.warn)
                                Text(content.body, style = Body, color = c.ink2)
                                Text(ConfirmationCopy.NOTE, style = Sub, color = c.ink3)
                            }
                            is CardContent.Question -> Text(content.prompt, style = Body, color = c.ink)
                            is CardContent.Held -> Text(content.why, style = Body, color = c.ink2)
                            // It's over with the conversation card, not here
                            is CardContent.Result -> Unit
                        }
                    }
                    Pinned(content, r.run.key, actions)
                }
            }
        }
        QueuedLine(queuedCount, onQueued)
        input()
        FooterLinks(actions, CardCopy.SEE_PROCESS to { actions.openUltronPro(r.run.state.jumpTarget(r.run.conversationId)) })
    }
}

/**
 * The card that was left on the backstage: the title "Rearline Web Pages . Still 1 Hours 52 Minutes" in real time (the latest frame that it shows, click on to zoom in)
 * The site and the conversation from which it comes, "Open the conversation" and "Close the web". High by content.
 */
@Composable
internal fun KeptCard(card: CardView.Kept, preview: Bitmap?, actions: CardActions, height: Dp, handle: Modifier) {
    val c = UltronProTheme.colors
    val p = card.page
    val now by produceState(System.currentTimeMillis(), p.id) {
        while (true) {
            delay(KEPT_TICK_MS)
            value = System.currentTimeMillis()
        }
    }
    CardFrame(height, fixed = false) {
        Header(tr(R.string.kept_card_title), tr(R.string.kept_card_left, KeptPageCopy.duration(p.closesAt - now)), actions, handle)
        Column(Modifier.padding(top = 10.dp).weight(1f, fill = false).fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (preview != null) {
                val image = remember(preview) { preview.asImageBitmap() }
                Box(
                    Modifier.testTag("kept-live").fillMaxWidth().aspectRatio(ratio(preview)).clip(ScreenShape)
                        .border(1.dp, c.glassEdge, ScreenShape).background(Color.Black)
                        .clickable(role = Role.Image, onClickLabel = CardCopy.SCREEN) { actions.zoom(true) }
                        .semantics { contentDescription = tr(R.string.kept_card_live) },
                ) {
                    Image(image, null, Modifier.fillMaxWidth(), contentScale = ContentScale.FillWidth)
                }
            }
            Text(p.host, style = Strong, color = c.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                listOf(tr(R.string.kept_card_from, cardTitle(p.goal)), tr(R.string.kept_card_live))
                    .joinToString(" · "),
                style = Sub, color = c.ink2, maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
        }
        Row(Modifier.padding(top = 12.dp).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(Modifier.weight(1f).testTag("kept-open")) { Action(tr(R.string.kept_open_chat), ButtonKind.Tonal) { actions.openUltronPro(p.conversationId) } }
            // Closes a light red button in red, separated from another button
            Box(
                Modifier.weight(1f).height(40.dp).testTag("kept-close").clip(UltronProShapes.Pill).background(c.badSoft)
                    .clickable(role = Role.Button, onClick = actions::closeKeptPage),
                contentAlignment = Alignment.Center,
            ) { Text(tr(R.string.kept_close), style = Strong, color = c.bad) }
        }
    }
}

private const val KEPT_TICK_MS = 30_000L

/** The buttons you want to click (Accept, Agree, Options, Continue) are fixed under the middle section of the card and do not scroll with it. */
@Composable
internal fun Pinned(content: CardContent?, key: String, actions: CardActions) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        when (content) {
            is CardContent.Takeover -> {
                Spacer(Modifier.height(0.dp))
                if (content.canTakeOver) Action(CardCopy.TAKE_OVER, ButtonKind.Primary) { actions.takeOver(key) }
                Action(CardCopy.STOP, ButtonKind.Tonal) { actions.stop(key) }
            }
            is CardContent.Confirm -> {
                Spacer(Modifier.height(0.dp))
                Action(CardCopy.APPROVE_ONCE_ONLY, ButtonKind.Primary) { actions.approve(key, content.key) }
                if (content.taskWide) Action(CardCopy.APPROVE_FOR_TASK, ButtonKind.Tonal) { actions.approveForTask(key, content.key) }
                Action(CardCopy.DECLINE, ButtonKind.Tonal) { actions.decline(key, content.key) }
            }
            is CardContent.Question -> if (content.options.isNotEmpty()) {
                Spacer(Modifier.height(0.dp))
                content.options.forEach { o -> Action(o, ButtonKind.Tonal) { actions.answer(key, o) } }
            }
            is CardContent.Held -> if (content.resumable) {
                Spacer(Modifier.height(0.dp))
                Action(CardCopy.RESUME, ButtonKind.Primary) { actions.resume(key) }
            }
            else -> Unit
        }
    }
}
