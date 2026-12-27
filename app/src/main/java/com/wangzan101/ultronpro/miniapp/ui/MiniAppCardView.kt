package com.wangzan101.ultronpro.miniapp.ui

import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.wangzan101.ultronpro.R
import com.wangzan101.ultronpro.core.miniapp.ActionResult
import com.wangzan101.ultronpro.core.miniapp.MiniAppMark
import com.wangzan101.ultronpro.miniapp.MiniAppActivity
import com.wangzan101.ultronpro.miniapp.MiniApps
import com.wangzan101.ultronpro.ui.components.DirectionalIcon
import com.wangzan101.ultronpro.ui.components.cardSurface
import com.wangzan101.ultronpro.ui.theme.UltronProIcons
import com.wangzan101.ultronpro.ui.theme.UltronProShapes
import com.wangzan101.ultronpro.ui.theme.UltronProTheme
import com.wangzan101.ultronpro.ui.theme.UltronProType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Draw the following item in the conversation: save a small application on a card, and write in batches one by one. */
internal sealed interface MiniAppChatItem {
    val id: String
    val name: String

    data class Card(override val id: String, override val name: String) : MiniAppChatItem
    data class Wrote(override val id: String, override val name: String, val batch: Long) : MiniAppChatItem
}

/**
 * Several things written down in one round ([MiniAppMark]) are combined into several items to be drawn, in order of first appearance: the same small application has been saved several times and only draws one card.
 * (The name is the last one saved). Each batch is written in one line, and the same batch is not repeated.
 */
internal fun miniAppChatItems(marks: List<MiniAppMark>): List<MiniAppChatItem> {
    val lastName = marks.filter { it.batch == null }.associate { it.id to it.name }
    val seen = HashSet<Pair<String, Long?>>()
    return marks.mapNotNull { m ->
        val batch = m.batch
        if (!seen.add(m.id to batch)) null
        else if (batch == null) MiniAppChatItem.Card(m.id, lastName.getValue(m.id))
        else MiniAppChatItem.Wrote(m.id, m.name, batch)
    }
}

/**
 * Answer the following small application card (design draft §8.4): `miniapp_save` The saved drawing is turned into a card (icon, name, click to open); `miniapp_run` is written in
 * Draw the line "Already recorded in <name> · Undo", click the name to open it, and click Undo to remove the batch in the background. After removal, it will be replaced by "Undo", and it cannot be clicked again.
 */
@Composable
fun MiniAppCards(marks: List<MiniAppMark>) {
    val context = LocalContext.current
    val items = remember(marks) { miniAppChatItems(marks) }
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 2.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        items.forEach { item ->
            when (item) {
                is MiniAppChatItem.Card -> AppCard(item) { MiniAppActivity.open(context, item.id) }
                is MiniAppChatItem.Wrote -> WroteLine(item)
            }
        }
    }
}

@Composable
private fun AppCard(item: MiniAppChatItem.Card, onOpen: () -> Unit) {
    val c = UltronProTheme.colors
    Row(
        Modifier.fillMaxWidth().cardSurface(c, UltronProShapes.Card).clip(UltronProShapes.Card)
            .clickable(onClickLabel = stringResource(R.string.miniapp_chat_open, item.name), role = Role.Button, onClick = onOpen)
            .testTag("chat-miniapp-${item.id}")
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        MiniAppIcon(item.id, item.name, version = 0, size = 36.dp)
        Column(Modifier.weight(1f)) {
            Text(item.name, style = UltronProType.Body, color = c.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(stringResource(R.string.miniapp_flag_title), style = UltronProType.Hint, color = c.ink3, maxLines = 1)
        }
        DirectionalIcon(UltronProIcons.Chevron, null, Modifier.size(16.dp), tint = c.ink3)
    }
}

@Composable
private fun WroteLine(item: MiniAppChatItem.Wrote) {
    val c = UltronProTheme.colors
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val text = stringResource(R.string.miniapp_chat_wrote, item.name)
    // Once you cancel it (you clicked it when opening the conversation this time), it will no longer be undoed; click it again after reopening the conversation, and when the port returns "Already Cancelled", it will also be replaced by "Cancelled".
    var undone by rememberSaveable(item.id, item.batch) { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().testTag("chat-miniapp-wrote-${item.id}-${item.batch}"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(
            text, style = UltronProType.Hint, color = c.ink2, maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false).clip(UltronProShapes.Micro)
                .clickable(onClickLabel = stringResource(R.string.miniapp_chat_open, item.name), role = Role.Button) {
                    MiniAppActivity.open(context, item.id)
                },
        )
        Text("·", style = UltronProType.Hint, color = c.ink3)
        if (undone) {
            Text(stringResource(R.string.miniapp_ui_undone), style = UltronProType.Hint, color = c.ink3, modifier = Modifier.testTag("chat-miniapp-undone"))
        } else {
            Text(
                stringResource(R.string.miniapp_chat_undo), style = UltronProType.Hint, color = c.accent,
                modifier = Modifier.clip(UltronProShapes.Micro).clickable(enabled = !busy, role = Role.Button) {
                    busy = true
                    scope.launch {
                        val r = withContext(Dispatchers.IO) {
                            runCatching { MiniApps.get(context).port.undo(item.id, item.batch, "user") }.getOrNull()
                        }
                        busy = false
                        if (undoneBy(r)) undone = true
                        else Toast.makeText(context, R.string.miniapp_chat_undo_failed, Toast.LENGTH_SHORT).show()
                    }
                }.testTag("chat-miniapp-undo").padding(horizontal = 2.dp),
            )
        }
    }
}

/** The result of the revocation is not counted as "revoked": it has been withdrawn, or it has been withdrawn before (withdrawn elsewhere, or clicked again after reopening the conversation). */
internal fun undoneBy(r: ActionResult?): Boolean =
    r is ActionResult.Wrote || (r is ActionResult.Rejected && r.code == "already_undone")
