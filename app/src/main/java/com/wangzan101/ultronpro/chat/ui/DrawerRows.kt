package com.wangzan101.ultronpro.chat.ui


import com.wangzan101.ultronpro.R
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.foundation.ExperimentalFoundationApi
import com.wangzan101.ultronpro.ui.components.UltronProDialog
import androidx.compose.material3.TextButton
import androidx.compose.runtime.mutableStateOf
import com.wangzan101.ultronpro.chat.DeleteImpact
import com.wangzan101.ultronpro.i18n.trPlural
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon

import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.wangzan101.ultronpro.ui.components.KeyboardDismissArea
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.unit.toSize
import com.wangzan101.ultronpro.ui.components.keepsKeyboard
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import com.wangzan101.ultronpro.ui.components.UltronProTextField
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import com.wangzan101.ultronpro.ui.theme.UltronProIcons
import com.wangzan101.ultronpro.ui.theme.UltronProTheme
import com.wangzan101.ultronpro.ui.theme.UltronProRadius
import com.wangzan101.ultronpro.browser.ui.PageAskCopy
import com.wangzan101.ultronpro.ui.Route

/**
 * A conversation: click on it; long press (with a vibration) to pop up its operation menu (pin to top, rename, delete). When the conversation cannot be changed (the task is in progress and parallelism is not enabled), the click cannot be opened, but it still works if you press and hold it.
 * There is nothing that can be changed for those that have not been saved in the conversation list (no number) and will not respond to long presses. There is a small thumbtack in front of the pinned title.
 * In multi-selection mode ([selecting]), click on a line to check/cancel, and a check box will appear on the left; unsaved drafts will not participate.
 */
@OptIn(ExperimentalFoundationApi::class, ExperimentalMaterial3Api::class)
@Composable
internal fun ConversationEntry(
    item: DrawerConversation,
    onOpen: (DrawerConversation) -> Unit,
    onActions: (DrawerConversation, Rect) -> Unit,
    /** Highlighted keywords in search results; normal list is empty. */
    terms: List<String> = emptyList(),
    selecting: Boolean = false,
    selected: Boolean = false,
    onToggleSelect: (DrawerConversation) -> Unit = {},
    /** Do not display the small archive icon in front of the title; every row in the archive view is archived and does not need to be marked. */
    showArchivedMark: Boolean = true,
    /** In the non-project grouping list (in progress/search/archive), mark the belonging projects in small folders. */
    showProjectMark: Boolean = false,
    /** The entire line is indented to the right; the dialogue in the project group uses [ProjectRowIndent] to align with the project name. The light gray background and the check circle shrink together. */
    indent: Dp = 0.dp,
) {
    val c = UltronProTheme.colors
    val deletable = item.id != null
    val selectable = selecting && deletable
    val haptic = LocalHapticFeedback.current
    // The position and size of this line in the window (without removing the part of the roll-out list), the menu is displayed in the line that it lifts; read only in the back and not cause reorganization
    val bounds = remember { mutableStateOf(Rect.Zero) }
    val row: @Composable () -> Unit = {
        Column(
            Modifier.padding(start = DrawerRowOuter + indent, end = DrawerRowOuter).fillMaxWidth()
                .onGloballyPositioned { bounds.value = Rect(it.positionInWindow(), it.size.toSize()) }
                // When sliding sideways, the foreground must cover the bottom layer of the archive, and the button cannot penetrate the title and time.
                .background(c.bg, NavShape)
                // The current conversation is a gray one, without a shadow card
                .then(if (item.current) Modifier.background(c.fill, NavShape) else Modifier)
                .clip(NavShape)
                .then(
                    when {
                        selectable -> Modifier.toggleable(value = selected, role = Role.Checkbox, onValueChange = { onToggleSelect(item) })
                        // The drafts that are not stored in multiple mode do not respond, so that the sidebar does not get out
                        selecting -> Modifier
                        deletable -> Modifier.combinedClickable(
                            onClickLabel = null,
                            onLongClickLabel = stringResource(R.string.drawer_actions),
                            // Just like the system
                            onLongClick = { haptic.performHapticFeedback(HapticFeedbackType.LongPress); onActions(item, bounds.value) },
                            onClick = { if (item.enabled) onOpen(item) },
                        )
                        else -> Modifier.clickable(enabled = item.enabled, onClick = { onOpen(item) })
                    },
                )
                .testTag("conversation-row")
                .alpha(if (item.enabled || selectable) 1f else 0.45f)
                // Single Lines Perfect [DrawerRowHeight]: Headings High 22, Top-Down 7
                .padding(horizontal = DrawerRowInner, vertical = (DrawerRowHeight - 22.dp) / 2),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (selectable) SelectMark(selected)
                Box(Modifier.weight(1f)) { ConversationRowContent(item, terms, showArchivedMark, showProjectMark) }
            }
        }
    }
    row()
}

/** The check box on the left side of each row in multi-select mode: if it is not selected, it will be a hollow circle, if it is selected, it will be a solid circle with a white check. */
@Composable
private fun SelectMark(selected: Boolean) {
    val c = UltronProTheme.colors
    Box(
        Modifier.size(20.dp).clip(CircleShape)
            .then(if (selected) Modifier.background(c.accent) else Modifier)
            .border(1.5.dp, if (selected) c.accent else c.edge, CircleShape)
            .testTag("conversation-check"),
        contentAlignment = Alignment.Center,
    ) {
        if (selected) Icon(UltronProIcons.Check, null, Modifier.size(13.dp), tint = c.onAccent)
    }
}

/** Things in a conversation: ongoing dots, thumbtacks, title, time, and the line below when there is a subtitle. Use it for both the row in the sidebar and the one raised by long pressing. */
@Composable
internal fun ConversationRowContent(
    item: DrawerConversation,
    terms: List<String> = emptyList(),
    showArchivedMark: Boolean = true,
    showProjectMark: Boolean = false,
) {
    val c = UltronProTheme.colors
    val title = remember(item.title, terms, c.accent) { highlighted(item.title, terms, c.accent) }
    val showProjectName = showProjectMark && !item.projectName.isNullOrBlank()
    Column {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
            if (item.running) Box(Modifier.size(7.dp).background(c.accent, CircleShape))
            if (item.pinned) Icon(UltronProIcons.Pin, stringResource(R.string.drawer_pinned_mark), Modifier.size(14.dp).testTag("conversation-pin"), tint = c.ink3)
            if (showProjectMark && item.projectId != null && !showProjectName) Icon(UltronProIcons.Folder, stringResource(R.string.chat_project_shared), Modifier.size(14.dp).testTag("conversation-project"), tint = c.ink3)
            if (item.branch) Icon(UltronProIcons.Route, stringResource(R.string.chat_branch_origin), Modifier.size(14.dp).testTag("conversation-branch"), tint = c.ink3)
            if (item.archived && showArchivedMark) Icon(UltronProIcons.Archive, stringResource(R.string.drawer_archived), Modifier.size(14.dp).testTag("conversation-archived"), tint = c.ink3)
            Text(title, Modifier.weight(1f, fill = item.site == null), style = if (item.current) ConversationTitleCurrent else ConversationTitle, color = c.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (item.site != null) {
                Text(
                    PageAskCopy.WEB, Modifier.background(c.accentSoft, RoundedCornerShape(UltronProRadius.BubbleTail)).padding(horizontal = 6.dp).testTag("conversation-web"),
                    style = ConversationTag, color = c.accent, maxLines = 1,
                )
                Box(Modifier.weight(1f))
            }
            if (item.time.isNotEmpty()) {
                Text(item.time, Modifier.padding(start = 5.dp).testTag("conversation-time"), style = ConversationTime, color = c.ink3, maxLines = 1, softWrap = false)
            }
        }
        val sub = item.subtitle.ifEmpty { item.site.orEmpty() }
        if (showProjectName || sub.isNotEmpty()) {
            Row(
                Modifier.padding(top = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                if (showProjectName) {
                    Icon(UltronProIcons.Folder, stringResource(R.string.chat_project_shared), Modifier.size(12.dp).testTag("conversation-project"), tint = c.ink2)
                    Text(
                        item.projectName!!,
                        Modifier.weight(1f, fill = false),
                        style = ConversationTime, color = c.ink2, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                    if (sub.isNotEmpty()) Text("·", style = ConversationTime, color = c.ink3)
                }
                if (sub.isNotEmpty()) {
                    val styled = remember(sub, terms, c.accent) { highlighted(sub, terms, c.accent) }
                    Text(styled, Modifier.weight(1f, fill = !showProjectName), style = ConversationTime, color = c.ink3, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

/** Rename the dialogue: the current title is in the input box (select the entire paragraph and replace it by typing directly); the empty one cannot be saved, and the blanks at both ends are removed. */
@Composable
internal fun RenameConversationDialog(title: String, onSave: (String) -> Unit, onDismiss: () -> Unit) {
    var value by remember(title) { mutableStateOf(TextFieldValue(title, TextRange(0, title.length))) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    val ok = value.text.isNotBlank()
    UltronProDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.drawer_rename_title)) },
        text = {
            KeyboardDismissArea {
                UltronProTextField(
                    value, { value = it }, Modifier.fillMaxWidth().focusRequester(focus).keepsKeyboard().testTag("rename-conversation-field"),
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { if (ok) onSave(value.text.trim()) }),
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(value.text.trim()) }, Modifier.testTag("confirm-rename-conversation"), enabled = ok) {
                Text(stringResource(R.string.save))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

/**
 * Confirmation before deleting a conversation: indicate which dialogue is to be deleted; if there are tasks running, it will be stopped; if it is tied to a scheduled task, it will be stated that the plan will be retained; if a task is assigned to open a sub-dialogue, it will be stated that they will be retained.
 * As with the confirmation of deletions elsewhere: "Delete" on the right and "Celebrate" on the left.
 */
@Composable
internal fun DeleteConversationDialog(title: String, impact: DeleteImpact, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    val body = listOfNotNull(
        stringResource(R.string.drawer_delete_body, title),
        if (impact.runningTask) stringResource(R.string.drawer_delete_running) else null,
        if (impact.schedules > 0) trPlural(R.plurals.drawer_delete_schedules, impact.schedules) else null,
        if (impact.keptChildren > 0) trPlural(R.plurals.drawer_delete_children, impact.keptChildren, impact.keptChildren) else null,
    ).joinToString("\n")
    UltronProDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.drawer_delete_title)) },
        text = { Text(body, Modifier.testTag("delete-conversation-body")) },
        confirmButton = {
            TextButton(onClick = onConfirm, Modifier.testTag("confirm-delete-conversation")) {
                Text(stringResource(R.string.confirm_delete), color = UltronProTheme.colors.bad)
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

/**
 * Confirmation before batch deletion of conversations: indicate that several conversations will be deleted; those that have tasks running will be stopped, and the stated plans that are bound to scheduled tasks will be retained.
 * As with the confirmation of the deletion of the single entry: the right word "delete" and the left word "cancelled".
 */
@Composable
internal fun DeleteManyConversationsDialog(
    count: Int, runningTasks: Int, schedules: Int,
    onConfirm: () -> Unit, onDismiss: () -> Unit,
    keptChildren: Int = 0,
) {
    val body = listOfNotNull(
        trPlural(R.plurals.drawer_delete_many_body, count, count),
        if (runningTasks > 0) trPlural(R.plurals.drawer_delete_many_running, runningTasks, runningTasks) else null,
        if (schedules > 0) trPlural(R.plurals.drawer_delete_many_schedules, schedules, schedules) else null,
        if (keptChildren > 0) trPlural(R.plurals.drawer_delete_many_children, keptChildren, keptChildren) else null,
    ).joinToString("\n")
    UltronProDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.drawer_delete_many_title)) },
        text = { Text(body, Modifier.testTag("delete-many-conversation-body")) },
        confirmButton = {
            TextButton(onClick = onConfirm, Modifier.testTag("confirm-delete-many-conversation")) {
                Text(stringResource(R.string.confirm_delete), color = UltronProTheme.colors.bad)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, Modifier.testTag("dismiss-delete-many-conversation")) {
                Text(stringResource(R.string.cancel))
            }
        },
    )
}
