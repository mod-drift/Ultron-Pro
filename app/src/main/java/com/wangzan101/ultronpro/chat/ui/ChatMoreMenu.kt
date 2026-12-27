package com.wangzan101.ultronpro.chat.ui

import androidx.compose.foundation.clickable
import com.wangzan101.ultronpro.ui.components.UltronProSheet
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.wangzan101.ultronpro.R
import com.wangzan101.ultronpro.core.frontdesk.DeskTaskView
import dev.chrisbanes.haze.HazeState
import com.wangzan101.ultronpro.ui.components.GlassSurface
import com.wangzan101.ultronpro.ui.components.ListRow
import com.wangzan101.ultronpro.ui.theme.UltronProIcons
import com.wangzan101.ultronpro.ui.theme.UltronProShapes
import com.wangzan101.ultronpro.ui.theme.UltronProSize
import com.wangzan101.ultronpro.ui.theme.UltronProTheme
import com.wangzan101.ultronpro.ui.theme.UltronProType

/** Top right corner of the chat page ...: Call history, events in this conversation, call settings, export conversation (only available when messages are in the conversation). New dialogues are in the pen and sidebar at the top bar, so they won't be repeated here. */
@Composable
internal fun ChatMoreMenu(
    haze: HazeState?,
    onRecords: () -> Unit,
    onTasks: () -> Unit,
    onCallSettings: () -> Unit,
    onExport: (() -> Unit)? = null,
    /** Placed in the shared glass block of the top bar: only the icon is drawn, no background included. */
    bare: Boolean = false,
    showAutoRead: Boolean = false,
    autoRead: Boolean = false,
    onAutoRead: (() -> Unit)? = null,
) {
    val c = UltronProTheme.colors
    var open by remember { mutableStateOf(false) }
    val label = stringResource(R.string.more)
    Box {
        if (bare) {
            TopBarIcon(UltronProIcons.More, label, "chat-more") { open = true }
        } else GlassSurface(modifier = Modifier.size(UltronProSize.IconButton), haze = haze, shape = CircleShape) {
            Box(
                Modifier.fillMaxSize().clip(CircleShape).clickable(onClickLabel = label) { open = true }.testTag("chat-more"),
                contentAlignment = Alignment.Center,
            ) {
                Icon(UltronProIcons.More, label, Modifier.size(UltronProSize.Icon), tint = c.ink)
            }
        }
        // Rounded corners follow the buttons on the top bar (TopBarShape, 14dp), no longer using the card's 16dp mode
        DropdownMenu(open, { open = false }, shape = TopBarShape) {
            MenuRow(R.string.voicecall_records, UltronProIcons.Clock, "chat-menu-records") { open = false; onRecords() }
            MenuRow(R.string.chat_menu_tasks, UltronProIcons.ListChecks, "chat-menu-tasks") { open = false; onTasks() }
            MenuRow(R.string.voicecall_settings, UltronProIcons.Wave, "chat-menu-call-settings") { open = false; onCallSettings() }
            if (showAutoRead && onAutoRead != null) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.voice_auto_read)) },
                    leadingIcon = { Icon(if (autoRead) UltronProIcons.Sound else UltronProIcons.Mute, null, Modifier.size(18.dp)) },
                    trailingIcon = if (autoRead) ({ Icon(UltronProIcons.Check, null, Modifier.size(16.dp)) }) else null,
                    onClick = { open = false; onAutoRead() },
                    modifier = Modifier.testTag("chat-menu-auto-read"),
                )
            }
            onExport?.let { export -> MenuRow(R.string.export_conversation, UltronProIcons.Share, "chat-menu-export") { open = false; export() } }
        }
    }
}

/** The top rail has three glass panels: round the corners slightly and tighten them slightly, so they don't make capsules. */
internal val TopBarShape = androidx.compose.foundation.shape.RoundedCornerShape(14.dp)

/** An icon inside the glass block on the top bar: no bottom of its own, pressing it only produces water ripples. */
@Composable
internal fun TopBarIcon(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    tag: String,
    badge: Boolean = false,
    onClick: () -> Unit,
) {
    val c = UltronProTheme.colors
    Box(
        Modifier.size(width = 44.dp, height = UltronProSize.IconButton + 4.dp).clip(TopBarShape)
            .clickable(role = androidx.compose.ui.semantics.Role.Button, onClickLabel = label, onClick = onClick)
            .testTag(tag),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, label, Modifier.size(UltronProSize.Icon), tint = c.ink)
        if (badge) {
            Box(
                Modifier.align(Alignment.TopEnd).padding(top = 9.dp, end = 9.dp).size(8.dp)
                    .background(c.bg, CircleShape).padding(1.dp).background(c.accent, CircleShape),
            )
        }
    }
}

@Composable
private fun MenuRow(text: Int, icon: androidx.compose.ui.graphics.vector.ImageVector, tag: String, onClick: () -> Unit) {
    DropdownMenuItem(
        text = { Text(stringResource(text)) },
        leadingIcon = { Icon(icon, null, Modifier.size(18.dp)) },
        onClick = onClick,
        modifier = Modifier.testTag(tag),
    )
}

/** One thing the front desk assigned in this conversation: [goal] is the exact words passed to the backend, [view] is what it looks like when it is still on the front desk list. */
internal data class DeskTaskItem(val taskId: String, val goal: String, val view: DeskTaskView?)

/**
 * In this conversation, every task the front desk has assigned is the new one. Dispatch orders are recorded in each round's [Exchange.deskTasks].
 * (The first report of that round was the one being reported, not considered new); Still adding to the front desk list what it looks like at this moment.
 */
internal fun deskTaskItems(exchanges: List<Exchange>, active: List<DeskTaskView>): List<DeskTaskItem> {
    val goals = LinkedHashMap<String, String>()
    exchanges.forEach { ex -> ex.deskCards.forEach { goals.putIfAbsent(it, ex.goal) } }
    active.forEach { goals.putIfAbsent(it.taskId, it.goal.orEmpty()) }
    val views = active.associateBy { it.taskId }
    return goals.map { (id, goal) ->
        val view = views[id]
        DeskTaskItem(id, view?.goal?.takeIf(String::isNotBlank) ?: goal, view)
    }.asReversed()
}

/** "Matters in this conversation": one line for each item (name, original words, and the ongoing bidding stage); Click one line to go to its runtime. [titles] is the title of each session. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DeskTasksSheet(items: List<DeskTaskItem>, titles: Map<String, String>, onPick: (DeskTaskItem) -> Unit, onDismiss: () -> Unit) {
    val c = UltronProTheme.colors
    UltronProSheet(
        onDismissRequest = onDismiss,
    ) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(bottom = 8.dp).testTag("desk-tasks-sheet")) {
            Text(stringResource(R.string.chat_menu_tasks), Modifier.padding(horizontal = 16.dp), style = UltronProType.BodyStrong, color = c.ink)
            if (items.isEmpty()) {
                Text(
                    stringResource(R.string.desk_tasks_empty),
                    Modifier.padding(horizontal = 16.dp, vertical = 4.dp), style = UltronProType.Caption, color = c.ink3,
                )
            }
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 460.dp)) {
                itemsIndexed(items, key = { _, it -> it.taskId }) { i, item ->
                    val title = item.view?.title?.takeIf(String::isNotBlank) ?: titles[item.taskId] ?: item.goal
                    val phase = item.view?.let { deskPhaseStyle(it) }
                    ListRow(
                        UltronProIcons.ListChecks, title,
                        subtitle = item.goal.takeIf { it.isNotBlank() && it != title },
                        first = i == 0,
                        detail = phase?.label,
                        detailColor = phase?.fg ?: c.ink3,
                        onClick = { onPick(item) },
                        modifier = Modifier.testTag("desk-task-item"),
                    )
                }
            }
        }
    }
}
