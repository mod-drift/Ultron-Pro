package com.wangzan101.ultronpro.chat.ui


import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.runtime.remember
import dev.chrisbanes.haze.HazeState
import com.wangzan101.ultronpro.R
import com.wangzan101.ultronpro.i18n.tr
import com.wangzan101.ultronpro.ui.components.DirectionalIcon
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.draw.drawBehind
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.material3.TextButton
import com.wangzan101.ultronpro.chat.DeleteBatch
import com.wangzan101.ultronpro.i18n.trPlural
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.wangzan101.ultronpro.ui.theme.UltronProIcons
import com.wangzan101.ultronpro.ui.theme.UltronProSize
import com.wangzan101.ultronpro.ui.theme.UltronProTheme
import com.wangzan101.ultronpro.ui.theme.UltronProType
import com.wangzan101.ultronpro.about.ui.UpdateDot

/** The small buttons on the top of the sidebar: the usual "multi-select" and multiple-selected "cancell" */
@Composable
internal fun HeaderAction(text: String, tag: String, color: Color, onClick: () -> Unit) {
    TextButton(onClick = onClick, modifier = Modifier.testTag(tag), contentPadding = PaddingValues(horizontal = 10.dp)) {
        Text(text, style = UltronProType.Label, color = color)
    }
}

/** The row at the top of the archive view: Return to the normal sidebar, with a few items that have been collected on the right. */
@Composable
internal fun ArchiveHeader(count: Int, onBack: () -> Unit) {
    val c = UltronProTheme.colors
    Row(
        Modifier.fillMaxWidth().clip(NavShape).clickable(role = Role.Button, onClick = onBack)
            .padding(start = 12.dp, end = 20.dp, top = 8.dp, bottom = 4.dp)
            .testTag("drawer-archive-back"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Icon(UltronProIcons.Back, null, Modifier.size(16.dp), tint = c.ink2)
        Text(stringResource(R.string.drawer_archived), Modifier.weight(1f), style = SectionText, color = c.ink3)
        if (count > 0) {
            Text(stringResource(R.string.drawer_archived_count, count), style = UltronProType.Hint, color = c.ink3, maxLines = 1, softWrap = false)
        }
    }
}

/** There is no entry in the archive view. */
@Composable
internal fun ArchiveEmpty() {
    Text(
        stringResource(R.string.drawer_archive_empty),
        Modifier.fillMaxWidth().padding(start = 24.dp, end = 24.dp, top = 22.dp, bottom = 16.dp),
        style = UltronProType.Body, color = UltronProTheme.colors.ink3, textAlign = TextAlign.Center,
    )
}

/** The "archived" entrance to the bottom of the sidebar: go inside and watch the conversations that are being held. */
@Composable
internal fun ArchiveEntry(count: Int, onClick: () -> Unit) {
    val c = UltronProTheme.colors
    Row(
        Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 6.dp)
            .clip(NavShape).clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp)
            .testTag("drawer-archive"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(UltronProIcons.Archive, null, Modifier.size(16.dp), tint = c.ink3)
        Text(stringResource(R.string.drawer_archived), Modifier.weight(1f), style = UltronProType.Body, color = c.ink2, maxLines = 1)
        Text("$count", Modifier.testTag("drawer-archive-count"), style = UltronProType.Hint, color = c.ink3, maxLines = 1, softWrap = false)
        DirectionalIcon(UltronProIcons.Chevron, null, Modifier.size(10.dp), tint = c.ink3)
    }
}

/** Display count, select all and delete when selecting multiple items; when the archive status of the selected items is consistent, you can also archive or unarchive in batches. */
@Composable
internal fun SelectBar(
    selectedCount: Int, allSelected: Boolean, onSelectAll: () -> Unit,
    archived: Boolean?, onArchive: () -> Unit, onUnarchive: () -> Unit, onDelete: () -> Unit,
) {
    val c = UltronProTheme.colors
    Row(
        Modifier.fillMaxWidth().drawBehind { drawLine(c.hair, Offset(0f, 0f), Offset(size.width, 0f), 0.5.dp.toPx()) }
            .padding(start = 20.dp, end = 8.dp, top = 2.dp, bottom = 2.dp).testTag("drawer-select-bar"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(
            tr(R.string.drawer_selected_count, selectedCount), Modifier.weight(1f),
            style = UltronProType.Label, color = c.ink2, maxLines = 1, softWrap = false,
        )
        TextButton(onClick = onSelectAll, modifier = Modifier.testTag("drawer-select-all")) {
            Text(stringResource(if (allSelected) R.string.drawer_select_none else R.string.drawer_select_all), style = UltronProType.Label, color = c.accent)
        }
        if (archived == true) {
            TextButton(onClick = onUnarchive, enabled = selectedCount > 0, modifier = Modifier.testTag("drawer-unarchive-selected")) {
                Text(stringResource(R.string.drawer_unarchive), style = UltronProType.Label, color = if (selectedCount > 0) c.accent else c.ink3)
            }
        } else if (archived == false) {
            TextButton(onClick = onArchive, enabled = selectedCount > 0, modifier = Modifier.testTag("drawer-archive-selected")) {
                Text(stringResource(R.string.drawer_archive), style = UltronProType.Label, color = if (selectedCount > 0) c.accent else c.ink3)
            }
        }
        TextButton(onClick = onDelete, enabled = selectedCount > 0, modifier = Modifier.testTag("drawer-delete-selected")) {
            Text(stringResource(R.string.confirm_delete), style = UltronProType.Label, color = if (selectedCount > 0) c.bad else c.ink3)
        }
    }
}

/** Result of batch archiving: a few archived; some are not archived because they are running tasks or the current conversation is not active. To be honest, a few are not archived. */
@Composable
internal fun ArchiveStatusBar(batch: ArchiveBatch) {
    val c = UltronProTheme.colors
    val text = when {
        batch.archived <= 0 -> trPlural(R.plurals.drawer_archive_many_skipped, batch.skipped, batch.skipped)
        batch.skipped <= 0 -> trPlural(R.plurals.drawer_archive_many_done, batch.archived, batch.archived)
        else -> trPlural(R.plurals.drawer_archive_many_done, batch.archived, batch.archived) + " · " +
            trPlural(R.plurals.drawer_archive_many_skipped, batch.skipped, batch.skipped)
    }
    Row(
        Modifier.fillMaxWidth().drawBehind { drawLine(c.hair, Offset(0f, 0f), Offset(size.width, 0f), 0.5.dp.toPx()) }
            .padding(horizontal = 20.dp, vertical = 10.dp).testTag("drawer-archive-status"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(UltronProIcons.Archive, null, Modifier.size(14.dp), tint = if (batch.archived > 0) c.ok else c.ink3)
        Text(text, style = UltronProType.Hint, color = c.ink2, maxLines = 2)
    }
}

/** Just archived a message: Write clearly at the bottom which conversation has been closed. It can be undone within a few seconds. */
@Composable
internal fun ArchiveUndoBar(undo: ArchiveUndo, onUndo: () -> Unit) {
    val c = UltronProTheme.colors
    Row(
        Modifier.fillMaxWidth().drawBehind { drawLine(c.hair, Offset(0f, 0f), Offset(size.width, 0f), 0.5.dp.toPx()) }
            .padding(start = 20.dp, end = 8.dp, top = 2.dp, bottom = 2.dp).testTag("drawer-archive-undo"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(UltronProIcons.Archive, null, Modifier.size(14.dp), tint = c.ink3)
        Text(
            tr(R.string.drawer_archive_done, undo.title), Modifier.weight(1f),
            style = UltronProType.Hint, color = c.ink2, maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
        TextButton(onClick = onUndo, modifier = Modifier.testTag("drawer-archive-undo-action")) {
            Text(stringResource(R.string.undo), style = UltronProType.Label, color = c.accent)
        }
    }
}

/** Batch deletions of progress and results: the deletions are "Delete N conversations..." and the deletions are completed with several successful and failed articles. */
@Composable
internal fun DeleteStatusBar(batch: DeleteBatch) {
    val c = UltronProTheme.colors
    val deleted = batch.done - batch.failed
    val text = when {
        !batch.finished -> trPlural(R.plurals.drawer_delete_progress, batch.total, batch.total)
        batch.failed == 0 -> trPlural(R.plurals.drawer_delete_done, deleted, deleted)
        else -> trPlural(R.plurals.drawer_delete_partial, deleted, deleted, batch.failed)
    }
    Row(
        Modifier.fillMaxWidth().drawBehind { drawLine(c.hair, Offset(0f, 0f), Offset(size.width, 0f), 0.5.dp.toPx()) }
            .padding(horizontal = 20.dp, vertical = 10.dp).testTag("drawer-delete-status"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (batch.finished) {
            Icon(
                if (batch.failed == 0) UltronProIcons.Check else UltronProIcons.Exclaim, null, Modifier.size(14.dp),
                tint = if (batch.failed == 0) c.ok else c.bad,
            )
        }
        Text(text, style = UltronProType.Hint, color = c.ink2, maxLines = 2)
    }
}

@Composable
internal fun NavEntry(
    icon: ImageVector, text: String, modifier: Modifier = Modifier.fillMaxWidth(),
    enabled: Boolean = true, dot: Boolean = false, onClick: () -> Unit,
) {
    val c = UltronProTheme.colors
    Row(
        modifier.height(46.dp).clip(NavShape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .alpha(if (enabled) 1f else 0.4f)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Icon(icon, null, Modifier.size(UltronProSize.Icon), tint = c.ink2)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(text, style = UltronProType.Body, color = c.ink, maxLines = 1, softWrap = false)
            if (dot) UpdateDot()
        }
    }
}

/** The new version is on the left of the "New Dialogue" at the top of the sidebar: and the glass capsule that sets the same paragraph of the new / dialogue, with the word "update" written; the click is on the new version of the description and downloading of the / installation, which was always there before the new version was installed. */
@Composable
internal fun UpdateButton(haze: HazeState, onClick: () -> Unit) {
    val c = UltronProTheme.colors
    val label = stringResource(R.string.drawer_update)
    val source = remember { MutableInteractionSource() }
    Row(
        Modifier.height(36.dp).glass(haze, CircleShape, source)
            .clickable(source, indication = null, role = Role.Button, onClickLabel = label, onClick = onClick)
            .padding(start = 11.dp, end = 14.dp)
            .testTag("drawer-update"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Icon(UltronProIcons.Up, label, Modifier.size(16.dp), tint = c.ink)
        Text(stringResource(R.string.drawer_update), style = UltronProType.Body.copy(fontWeight = FontWeight.Medium), color = c.ink, maxLines = 1)
    }
}

/** Settings for the top right corner of the sidebar:Glass Circle Button,Same material as the bottom "new conversation" and the top-down alignment.;A little red dot on the top right corner when there's a problem to be addressed.(There's a new edition next to it. [UpdateButton])。 */
@Composable
internal fun SettingsButton(haze: HazeState, dot: Boolean, onClick: () -> Unit) {
    val c = UltronProTheme.colors
    val label = stringResource(R.string.settings_title)
    val source = remember { MutableInteractionSource() }
    Box(contentAlignment = Alignment.Center) {
        Box(
            Modifier.size(DrawerBottomHeight).glass(haze, CircleShape, source)
                .clickable(source, indication = null, role = Role.Button, onClickLabel = label, onClick = onClick)
                .testTag("drawer-settings"),
            contentAlignment = Alignment.Center,
        ) {
            Icon(UltronProIcons.Gear, label, Modifier.size(20.dp), tint = c.ink)
        }
        if (dot) {
            Box(
                Modifier.align(Alignment.TopEnd).padding(top = 4.dp, end = 4.dp).size(12.dp)
                    .background(c.bg, CircleShape).padding(2.dp)
                    .background(c.bad, CircleShape).testTag("drawer-settings-dot"),
            )
        }
    }
}

/** The new dialogue on the top right: at the same height as the new dialogue on the top bar of the dialogue page, and set the same material as the bottom. */
@Composable
internal fun NewChatButton(haze: HazeState, onClick: () -> Unit) {
    val c = UltronProTheme.colors
    val label = stringResource(R.string.chat_new)
    val source = remember { MutableInteractionSource() }
    Box(
        Modifier.size(DrawerBottomHeight).glass(haze, CircleShape, source)
            .clickable(source, indication = null, role = Role.Button, onClickLabel = label, onClick = onClick)
            .testTag("drawer-new"),
        contentAlignment = Alignment.Center,
    ) {
        Icon(UltronProIcons.New, label, Modifier.size(20.dp), tint = c.ink)
    }
}

// Small button to the right of the paragraph title (new): Press the light ash bottom to leave 6, right of the word on the right line
internal val SectionActionInner = 6.dp
internal val SectionActionEnd = DrawerEdge - SectionActionInner

@Composable
internal fun SectionLabel(text: String) {
    Text(
        text, Modifier.padding(start = DrawerEdge, end = DrawerEdge, top = DrawerSectionTop, bottom = 6.dp),
        style = SectionText, color = UltronProTheme.colors.ink3,
    )
}
