package com.wangzan101.ultronpro.chat.ui


import com.wangzan101.ultronpro.R
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.draw.rotate
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.foundation.ExperimentalFoundationApi
import com.wangzan101.ultronpro.ui.components.UltronProDialog
import androidx.compose.material3.TextButton
import androidx.compose.runtime.mutableStateOf
import com.wangzan101.ultronpro.chat.Project
import com.wangzan101.ultronpro.chat.ProjectDeleteImpact
import com.wangzan101.ultronpro.chat.ProjectEnvStore
import com.wangzan101.ultronpro.chat.ProjectStore
import com.wangzan101.ultronpro.i18n.trPlural
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon

import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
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
import com.wangzan101.ultronpro.ui.theme.UltronProType

/** The sidebar header "Project" (only appears when there is a project) and the "New" section to its right. */
@Composable
internal fun ProjectsHeader(onNewProject: () -> Unit) {
    val c = UltronProTheme.colors
    Row(Modifier.fillMaxWidth().padding(end = SectionActionEnd), verticalAlignment = Alignment.Bottom) {
        Box(Modifier.weight(1f)) { SectionLabel(stringResource(R.string.drawer_projects)) }
        Row(
            Modifier.clip(NavShape).clickable(role = Role.Button, onClick = onNewProject)
                .padding(start = 10.dp, end = SectionActionInner, top = 8.dp, bottom = 4.dp).testTag("drawer-projects-new"),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Icon(UltronProIcons.Plus, null, Modifier.size(12.dp), tint = c.ink2)
            Text(stringResource(R.string.drawer_project_new_short), style = UltronProType.Hint, color = c.ink2)
        }
    }
}

/** In the sidebar, the collapsible grouping header for a project: tap Expand/Collapse, add a plus sign on the right to create a new project dialogue, and long press to open the project operation menu. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun ProjectGroupHeader(
    project: Project,
    count: Int,
    collapsed: Boolean,
    onToggle: () -> Unit,
    onNewChat: () -> Unit,
    onActions: (Rect) -> Unit,
) {
    val c = UltronProTheme.colors
    val haptic = LocalHapticFeedback.current
    val bounds = remember { mutableStateOf(Rect.Zero) }
    Row(
        Modifier.padding(horizontal = DrawerRowOuter).fillMaxWidth()
            .onGloballyPositioned { bounds.value = Rect(it.positionInWindow(), it.size.toSize()) }
            .clip(NavShape)
            .combinedClickable(
                onLongClickLabel = stringResource(R.string.drawer_project_actions),
                onLongClick = { haptic.performHapticFeedback(HapticFeedbackType.LongPress); onActions(bounds.value) },
                onClick = onToggle,
            )
            .height(DrawerRowHeight)
            // Leave 4 on the right: plus sign tap area 32, icon 16, the icon right falls exactly on the right line
            .padding(start = DrawerRowInner, end = DrawerRowInner - (ProjectAddTarget - 16.dp) / 2)
            .testTag("project-header"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // Folders are placed in the icon column, and the project name appears on the second line, slightly heavier than the dialog below, like a group title
        Box(Modifier.size(DrawerIconColumn), contentAlignment = Alignment.Center) {
            Icon(UltronProIcons.Folder, null, Modifier.size(16.dp), tint = c.ink)
        }
        Spacer(Modifier.width(DrawerIconGap))
        Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(project.name, Modifier.weight(1f, fill = false).testTag("project-name"), style = ConversationTitleCurrent, color = c.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Icon(UltronProIcons.Chevron, null, Modifier.size(12.dp).rotate(if (collapsed) 0f else 90f), tint = c.ink3)
            // When unfolded, you can count them at a glance below, but only when you put them away, you can write a few entries
            if (collapsed && count > 0) Text("$count", style = UltronProType.Hint, color = c.ink3, maxLines = 1, softWrap = false)
        }
        Box(
            Modifier.size(ProjectAddTarget).clip(CircleShape)
                .clickable(role = Role.Button, onClickLabel = stringResource(R.string.drawer_project_new_chat), onClick = onNewChat)
                .testTag("project-new-chat"),
            contentAlignment = Alignment.Center,
        ) {
            Icon(UltronProIcons.Plus, stringResource(R.string.drawer_project_new_chat), Modifier.size(16.dp), tint = c.ink2)
        }
    }
}

private val ProjectAddTarget = 32.dp

/** Input popup for the new / rename project. */
@Composable
internal fun ProjectNameDialog(
    title: String,
    initial: String,
    confirmTag: String,
    onSave: (String) -> Unit,
    onDismiss: () -> Unit,
    /** When creating a new one, say in the input box what the project is for; but when changing the name, it was not used. */
    description: String? = null,
    placeholder: String = stringResource(R.string.drawer_project_name_hint),
) {
    var value by remember(initial) { mutableStateOf(TextFieldValue(initial, TextRange(0, initial.length))) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    val trimmed = value.text.trim()
    // Extra-long names cannot be saved (ProjectStore will reject them). Please explain this in advance and disable saving to prevent nothing from happening after closing the pop-up.
    val tooLong = trimmed.length > ProjectStore.MAX_NAME
    val ok = trimmed.isNotEmpty() && !tooLong
    UltronProDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            KeyboardDismissArea {
                Column {
                description?.let { Text(it, Modifier.padding(bottom = 14.dp), style = UltronProType.Body, color = UltronProTheme.colors.ink2) }
                UltronProTextField(
                    value, { value = it },
                    Modifier.fillMaxWidth().focusRequester(focus).keepsKeyboard().testTag("project-name-field"),
                    placeholder = { Text(placeholder) },
                    singleLine = true,
                    isError = tooLong,
                    supportingText = if (tooLong) ({ Text(stringResource(R.string.drawer_project_name_too_long, ProjectStore.MAX_NAME)) }) else null,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { if (ok) onSave(value.text.trim()) }),
                )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(value.text.trim()) }, Modifier.testTag(confirmTag), enabled = ok) {
                Text(stringResource(R.string.save))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

/**
 * Project environment variables: one 'name=value' per line; dialogues within the project, their assigned tasks, and subtasks are all included when running commands in the sandbox.
 * If a line is incorrectly written, it is omitted, and the line is indicated which one it is.
 */
@Composable
internal fun ProjectEnvDialog(project: Project, store: ProjectEnvStore, onDismiss: () -> Unit) {
    var value by remember(project.id) { mutableStateOf(TextFieldValue(ProjectEnvStore.format(store.get(project.id)))) }
    var badLine by remember(project.id) { mutableStateOf<String?>(null) }
    UltronProDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.drawer_project_env_title, project.name)) },
        text = {
            KeyboardDismissArea {
                UltronProTextField(
                    value, { value = it; badLine = null },
                    Modifier.fillMaxWidth().keepsKeyboard().testTag("project-env-field"),
                    placeholder = { Text("API_KEY=...") },
                    minLines = 4,
                    maxLines = 10,
                    isError = badLine != null,
                    supportingText = {
                        Text(badLine?.let { stringResource(R.string.drawer_project_env_invalid, it) } ?: stringResource(R.string.drawer_project_env_hint))
                    },
                )
            }
        },
        confirmButton = {
            TextButton(onClick = {
                ProjectEnvStore.parse(value.text)
                    .onFailure { badLine = it.message.orEmpty() }
                    .onSuccess { vars -> store.set(project.id, vars).onSuccess { onDismiss() }.onFailure { badLine = it.message.orEmpty() } }
            }, Modifier.testTag("confirm-project-env")) {
                Text(stringResource(R.string.save))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

/** Delete item confirmation popup: Specify that all conversations and shared workspace files within the project will be deleted. */
@Composable
internal fun DeleteProjectDialog(
    project: Project,
    impact: ProjectDeleteImpact,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val body = listOfNotNull(
        stringResource(R.string.drawer_project_delete_body, project.name),
        if (impact.runningTasks > 0) trPlural(R.plurals.drawer_delete_many_running, impact.runningTasks, impact.runningTasks) else null,
        if (impact.schedules > 0) trPlural(R.plurals.drawer_delete_many_schedules, impact.schedules, impact.schedules) else null,
        if (impact.keptChildren > 0) trPlural(R.plurals.drawer_delete_many_children, impact.keptChildren, impact.keptChildren) else null,
    ).joinToString("\n")
    UltronProDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.drawer_project_delete_title)) },
        text = { Text(body, Modifier.testTag("delete-project-body")) },
        confirmButton = {
            TextButton(onClick = onConfirm, Modifier.testTag("confirm-delete-project")) {
                Text(stringResource(R.string.confirm_delete), color = UltronProTheme.colors.bad)
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}
