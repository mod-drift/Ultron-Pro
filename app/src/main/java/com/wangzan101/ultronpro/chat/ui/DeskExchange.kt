package com.wangzan101.ultronpro.chat.ui

import android.widget.Toast
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.StartOffset
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import com.wangzan101.ultronpro.R
import com.wangzan101.ultronpro.ui.MarkdownText
import com.wangzan101.ultronpro.ui.theme.UltronProShapes
import com.wangzan101.ultronpro.ui.theme.UltronProTheme
import com.wangzan101.ultronpro.ui.theme.UltronProType
import kotlinx.coroutines.launch

/**
 * The front desk round is in the line of the dialogue (in prototype form): the user ' s words (the reporting round is not), the front desk ' s words (the same as the other answers, with a tool label on top).
 * Each task dispatched by the front desk in this round has a task card ([deskTaskCards]) under the reply. The progress and tasks you need to handle are all in the card; when reporting files exported with tasks, there is a row of file cards below.
 * Row key is consistent with [chatItemKeys].
 */
internal fun LazyListScope.deskExchange(
    index: Int, ex: Exchange, conversationId: String?, reduceMotion: Boolean, highlightKey: String?,
    gapAbove: androidx.compose.ui.unit.Dp, vm: ChatViewModel,
    cards: List<com.wangzan101.ultronpro.core.frontdesk.DeskTaskView> = emptyList(), onTaskDetail: (String) -> Unit = {},
    via: String? = null,
) {
    if (ex.goal.isNotEmpty()) item("u$index") {
        JumpHighlight(highlightKey == "u$index", reduceMotion) {
            UserBubble(ex.goal, conversationId, key = "u$index", edited = ex.edited, editHistory = ex.editHistory, turnIndex = index,
                source = via?.let { stringResource(R.string.chat_source_via, it) })
        }
    }
    item("r$index") {
        JumpHighlight(highlightKey == "r$index", reduceMotion) { DeskReply(ex, "r$index", conversationId, reduceMotion, gapAbove) }
    }
    deskTaskCards(cards, highlightKey, reduceMotion, vm, onTaskDetail)
    // Report the files from the line with the backstage mission.(Save to Download/UltronPro* And I'm not gonna let you go *),Same file card as under the mission card.
    // The line of reporting is a small, written application with a back-office mission: a small application card and "Recorded..."
    // The charts and audio videos in the report are read from the working area of the task session. The images and videos cited in the text are not painted again.
    val owner = ex.deskRef ?: conversationId
    if (ex.audios.isNotEmpty()) item("au$index") { GeneratedAudioCards(ex.audios, vm, owner) }
    val photos = ex.deskPhotos
    val videos = ex.deskVideos
    if (photos.isNotEmpty()) item("p$index") {
        Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) { GeneratedPhotos(photos, owner, 292.dp) }
    }
    if (videos.isNotEmpty()) item("vi$index") { GeneratedVideoCards(videos, vm, owner) }
    if (ex.miniapps.isNotEmpty()) item("ma$index") { com.wangzan101.ultronpro.miniapp.ui.MiniAppCards(ex.miniapps) }
    if (ex.files.isNotEmpty()) item("f$index") {
        JumpHighlight(highlightKey == "f$index", reduceMotion) { FileCards(ex.files) }
    }
}

/**
 * (b) Backstage: light gray, short typed, long covered; three points in the block, " Thinking" and long (endlined);
 * After finishing speaking, the `/workspace/...` pictures and files (drawn pictures and tables made) quoted in the reply are arranged under the block, which is the same as the answer on the task card;
 * The report of that round (if there is no user) is the original result of the background task. The file is in the workspace of the sub-session of that task. Click it to read.
 * In the round that ends without saying anything (only orders are sent), the entire line is not drawn.
 */
@Composable
private fun DeskReply(ex: Exchange, key: String, conversationId: String?, reduceMotion: Boolean, gapAbove: androidx.compose.ui.unit.Dp) {
    if (!deskReplyShown(ex)) return
    val c = UltronProTheme.colors
    val text = ex.deskReply.orEmpty()
    val working = ex.status == ExchangeStatus.Working
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    Column(Modifier.fillMaxWidth().padding(top = gapAbove, bottom = ReplyGap).testTag("desk-reply")) {
        ex.deskTool?.let { tool ->
            Text(
                tool, Modifier.padding(bottom = 4.dp).background(c.fill, UltronProShapes.Chip).padding(horizontal = 8.dp, vertical = 1.dp),
                style = UltronProType.Micro, color = c.ink3, maxLines = 1,
            )
        }
        when {
            text.isNotBlank() && working -> MarkdownText(text, AnswerText.copy(color = c.ink), Modifier.answerSurface(), streaming = true)
            text.isNotBlank() -> AnswerArea(key, text, Modifier.answerSurface()) { MarkdownText(text, AnswerText.copy(color = c.ink)) }
            working -> Thinking(reduceMotion)
        }
        if (!working && remember(text) { outputRefsParsed(text).hasAttachments }) Box(Modifier.padding(top = 6.dp)) {
            val owner = ex.deskRef ?: conversationId
            OutputRefs(text, owner) { item ->
                val id = owner ?: return@OutputRefs
                scope.launch { if (!AttachFiles.openSent(context, id, item.path)) Toast.makeText(context, AttachCopy.GONE, Toast.LENGTH_SHORT).show() }
            }
        }
        if (ex.status is ExchangeStatus.Failed) {
            Text(stringResource(R.string.desk_reply_failed), Modifier.padding(top = 2.dp), style = UltronProType.Caption, color = c.ink3)
        }
    }
}

/** The following is a list of three points of the grey area that have been set up and "thinking." */
@Composable
private fun Thinking(reduceMotion: Boolean) {
    val c = UltronProTheme.colors
    Row(Modifier.answerSurface(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        ThinkingDots(reduceMotion)
        Text(stringResource(R.string.desk_thinking), style = UltronProType.Caption, color = c.ink3, maxLines = 1)
    }
}

/** The front desk is thinking: three small dots that rise and fall in sequence; they remain still when the animation is turned off. */
@Composable
private fun ThinkingDots(reduceMotion: Boolean) {
    val c = UltronProTheme.colors
    Row(
        Modifier.padding(vertical = 6.dp, horizontal = 2.dp).clearAndSetSemantics {},
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        repeat(3) { i ->
            val phase = if (reduceMotion) 1f else rememberInfiniteTransition(label = "desk-think").animateFloat(
                0f, 1f,
                infiniteRepeatable(tween(600, easing = FastOutSlowInEasing), RepeatMode.Reverse, StartOffset(i * 150)),
                label = "desk-think-$i",
            ).value
            Box(
                Modifier.size(6.dp).graphicsLayer {
                    alpha = 0.25f + 0.75f * phase
                    translationY = -3.dp.toPx() * phase
                }.background(c.ink3, CircleShape),
            )
        }
    }
}

/** Pictures and videos drawn under the front line: Remember this round, remove those already referenced with `/workspace/...` in the reply body (those have been drawn under the reply). */
internal val Exchange.deskPhotos: List<com.wangzan101.ultronpro.core.agent.GeneratedPhoto> get() = notInReply(photos, deskReply) { it.path }
internal val Exchange.deskVideos: List<com.wangzan101.ultronpro.core.agent.GeneratedVideo> get() = notInReply(videos, deskReply) { it.path }

private fun <T> notInReply(items: List<T>, reply: String?, path: (T) -> String): List<T> {
    if (items.isEmpty() || reply.isNullOrBlank()) return items
    val refs = com.wangzan101.ultronpro.ui.MarkdownModel.workspaceRefs(reply)
        .mapNotNull { com.wangzan101.ultronpro.core.workspace.SandboxPaths.normalize(it) }.toSet()
    if (refs.isEmpty()) return items
    return items.filterNot { (com.wangzan101.ultronpro.core.workspace.SandboxPaths.normalize(path(it)) ?: path(it)) in refs }
}
