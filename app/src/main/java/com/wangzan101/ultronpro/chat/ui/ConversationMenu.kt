package com.wangzan101.ultronpro.chat.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.dismiss
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.popup
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import com.wangzan101.ultronpro.R
import com.wangzan101.ultronpro.chat.Project
import com.wangzan101.ultronpro.ui.components.GlassBlurSupported
import com.wangzan101.ultronpro.ui.components.floatShadow
import com.wangzan101.ultronpro.ui.theme.UltronProIcons
import com.wangzan101.ultronpro.ui.theme.UltronProShapes
import com.wangzan101.ultronpro.ui.theme.UltronProSize
import com.wangzan101.ultronpro.ui.theme.UltronProTheme
import com.wangzan101.ultronpro.ui.theme.UltronProType
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Long press where the menu is placed: the top edge of the row you lift (possibly moved to lower the menu), the top edge of the menu, and whether the menu is on which line. */
internal data class MenuPlacement(val rowTop: Float, val menuTop: Float, val above: Boolean)

/**
 * Long press the menu location. [top], [[bottom] are the top and bottom edges where you can place items (remove the status bar, navigation bar, and keyboard).
 * That line moves into this range first; If the menu can fit at the bottom, put it at the bottom; otherwise, if it can fit on top, put it on top; When neither side fits (the keyboard takes up most of the screen), move that line upward,
 * The menu is placed below it, and if that's not enough, just push that line to the top.
 */
internal fun placeMenu(rowTop: Float, rowHeight: Float, menuHeight: Float, gap: Float, top: Float, bottom: Float): MenuPlacement {
    val row = rowTop.coerceIn(top, max(top, bottom - rowHeight))
    if (row + rowHeight + gap + menuHeight <= bottom) return MenuPlacement(row, row + rowHeight + gap, above = false)
    if (row - gap - menuHeight >= top) return MenuPlacement(row, row - gap - menuHeight, above = true)
    val moved = max(top, bottom - menuHeight - gap - rowHeight)
    return MenuPlacement(moved, moved + rowHeight + gap, above = false)
}

/**
 * In the sidebar, long-press a dialogue menu (see [LongPressMenu]): that line will be raised to a white card, and the menu will be pinned / unpinned from the top.
 * Archive / Unarchive, Rename, Red Text Deletion. Archived conversations are not in the main list and have no pinned conversations; Drafts that haven't been saved yet and those currently running quests cannot be archived.
 * [bounds] is the position and size of that row in the window.
 */
@Composable
internal fun ConversationMenu(
    item: DrawerConversation,
    bounds: Rect,
    progress: () -> Float,
    onPin: () -> Unit,
    onArchive: () -> Unit,
    onUnarchive: () -> Unit,
    onRename: () -> Unit,
    onTerminal: () -> Unit,
    onExport: () -> Unit,
    onDelete: () -> Unit,
    onSelect: () -> Unit,
    onDismiss: () -> Unit,
) {
    val c = UltronProTheme.colors
    LongPressMenu(
        bounds, progress, pane = stringResource(R.string.drawer_actions), tag = "drawer-menu",
        entries = listOfNotNull(
            MenuEntry(stringResource(R.string.drawer_select), UltronProIcons.ListChecks, "drawer-menu-select", onClick = onSelect),
            if (item.archived) null else MenuEntry(stringResource(if (item.pinned) R.string.unpin else R.string.pin), UltronProIcons.Pin, "drawer-menu-pin", onClick = onPin),
            when {
                item.archived -> MenuEntry(stringResource(R.string.drawer_unarchive), UltronProIcons.Archive, "drawer-menu-unarchive", onClick = onUnarchive)
                item.saved && !item.running -> MenuEntry(stringResource(R.string.drawer_archive), UltronProIcons.Archive, "drawer-menu-archive", onClick = onArchive)
                else -> null
            },
            MenuEntry(stringResource(R.string.drawer_rename), UltronProIcons.Edit, "drawer-menu-rename", onClick = onRename),
            MenuEntry(stringResource(R.string.terminal_open), UltronProIcons.Terminal, "drawer-menu-terminal", onClick = onTerminal),
            MenuEntry(stringResource(R.string.export_conversation), UltronProIcons.Share, "drawer-menu-export", onClick = onExport),
            MenuEntry(stringResource(R.string.confirm_delete), UltronProIcons.Trash, "drawer-menu-delete", c.bad, onDelete),
        ),
        onDismiss = onDismiss,
    ) { LiftedRow(item) }
}

/** Long-press the menu after the sidebar item grouping header: New dialog in project, rename, environment variables, open terminal, delete project. */
@Composable
internal fun ProjectMenu(
    project: Project,
    bounds: Rect,
    progress: () -> Float,
    onNewChat: () -> Unit,
    onRename: () -> Unit,
    onEnv: () -> Unit,
    onTerminal: () -> Unit,
    onDelete: () -> Unit,
    onDismiss: () -> Unit,
) {
    val c = UltronProTheme.colors
    LongPressMenu(
        bounds, progress, pane = stringResource(R.string.drawer_project_actions), tag = "drawer-project-menu",
        entries = listOf(
            MenuEntry(stringResource(R.string.drawer_project_new_chat), UltronProIcons.New, "project-menu-new-chat", onClick = onNewChat),
            MenuEntry(stringResource(R.string.drawer_project_rename_title), UltronProIcons.Edit, "project-menu-rename", onClick = onRename),
            MenuEntry(stringResource(R.string.drawer_project_env), UltronProIcons.Key, "project-menu-env", onClick = onEnv),
            MenuEntry(stringResource(R.string.terminal_open), UltronProIcons.Terminal, "project-menu-terminal", onClick = onTerminal),
            MenuEntry(stringResource(R.string.confirm_delete), UltronProIcons.Trash, "project-menu-delete", c.bad, onDelete),
        ),
        onDismiss = onDismiss,
    ) {
        Box(
            Modifier
                .floatShadow(c, NavShape)
                .background(c.surface, NavShape)
                .clip(NavShape)
                .padding(horizontal = 14.dp, vertical = 10.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp)) {
                Icon(UltronProIcons.Folder, null, Modifier.size(16.dp), tint = c.ink2)
                Text(project.name, style = UltronProType.Body, color = c.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

/** Long press an item in the menu: text, icon on the right, test label, color (null is the body color). */
internal class MenuEntry(val text: String, val icon: ImageVector, val tag: String, val color: Color? = null, val onClick: () -> Unit)

/**
 * After long-pressing something, the menu pops up in place (shared dialogues in the sidebar and messages on the chat page): the entire screen darkens later (from Android 12 onwards it remains blurry, with external content added to the content, see [MenuBlur]),
 * That thing is "lifted" on the spot ([lifted], painted as a white card, slightly enlarged), and below (or on top, if it can't fit), a narrower white card is listed [entries], text on the left, icons on the right.
 * Tap Outside or press Back to collapse. [progress] indicates the progress (from 0 to 1), and the animation on the outside is controlled by the 'Level' animation to decide whether to move forward or just arrive directly;
 * It only reads during drawing and placement, and does not reorganize during animation. [bounds] is the position and size of such things in the window: the raised one is as wide as it is and the height matches its content,
 * Maximum half-screen (long answers only raise the opening part, which [lifted] cuts it off). [alignEnd] The menu is aligned to its right (if the user is on the right),
 */
@Composable
internal fun LongPressMenu(
    bounds: Rect,
    progress: () -> Float,
    pane: String,
    tag: String,
    entries: List<MenuEntry>,
    onDismiss: () -> Unit,
    alignEnd: Boolean = false,
    lifted: @Composable () -> Unit,
) {
    val c = UltronProTheme.colors
    val insets = WindowInsets.safeDrawing
    val view = LocalView.current
    val close = stringResource(R.string.collapse)
    // If blurred, the back is already blurred; a bit darker is enough; If blurring is not possible, just dim the back and press down
    val dim = c.floatShadow.copy(alpha = if (GlassBlurSupported) 0.16f else 0.32f)
    BackHandler(onBack = onDismiss)
    Layout(
        content = {
            lifted()
            MenuCard {
                entries.forEachIndexed { i, e ->
                    if (i > 0) MenuDivider(c.hair)
                    MenuItem(e.text, e.icon, e.tag, e.color ?: c.ink, e.onClick)
                }
            }
        },
        modifier = Modifier.fillMaxSize()
            .drawBehind { drawRect(dim.copy(alpha = dim.alpha * progress())) }
            .pointerInput(Unit) { detectTapGestures { onDismiss() } }
            .semantics {
                paneTitle = pane
                isTraversalGroup = true
                dismiss(close) { onDismiss(); true }
            }
            .testTag(tag),
    ) { measurables, constraints ->
        val w = constraints.maxWidth
        val h = constraints.maxHeight
        val rowW = bounds.width.roundToInt().coerceIn(0, w)
        val lifted = measurables[0].measure(Constraints(minWidth = rowW, maxWidth = rowW, maxHeight = (h / 2).coerceAtLeast(0)))
        val menuW = min(MenuWidth.roundToPx(), w).coerceAtLeast(0)
        val menu = measurables[1].measure(Constraints(minWidth = menuW, maxWidth = menuW, maxHeight = h))
        layout(w, h) {
            // The position of that row is the window coordinate; This layer does not necessarily start from the top left corner of the window (if it does not extend under the system bar).
            val origin = coordinates?.positionInWindow() ?: Offset.Zero
            val top = max(0f, insets.getTop(this@Layout) - origin.y)
            val bottom = min(h.toFloat(), view.rootView.height - insets.getBottom(this@Layout) - origin.y)
            val at = placeMenu(bounds.top - origin.y, lifted.height.toFloat(), menu.height.toFloat(), MenuGap.toPx(), top, bottom)
            val x = (bounds.left - origin.x).roundToInt()
            val menuX = (if (alignEnd) x + rowW - menuW else x).coerceIn(0, max(0, w - menuW))
            lifted.placeWithLayer(x, at.rowTop.roundToInt()) {
                scaleX = 1f + LiftScale * progress()
                scaleY = scaleX
            }
            menu.placeWithLayer(menuX, at.menuTop.roundToInt()) {
                val p = progress()
                alpha = p
                scaleX = 0.92f + 0.08f * p
                scaleY = scaleX
                transformOrigin = TransformOrigin(if (alignEnd) 1f else 0f, if (at.above) 1f else 0f)
            }
        }
    }
}

/** The raised row: the same content as the one in the sidebar, replaced with white background with rounded corners and shadows. */
@Composable
private fun LiftedRow(item: DrawerConversation) {
    val c = UltronProTheme.colors
    Box(
        Modifier
            .floatShadow(c, NavShape)
            .background(c.surface, NavShape)
            .clip(NavShape)
            .padding(horizontal = 12.dp, vertical = 9.dp),
    ) {
        ConversationRowContent(item)
    }
}

@Composable
private fun MenuCard(content: @Composable () -> Unit) {
    val c = UltronProTheme.colors
    Column(
        Modifier.floatShadow(c, UltronProShapes.Card).clip(UltronProShapes.Card)
            .background(c.surface)
            .border(0.5.dp, c.edge, UltronProShapes.Card)
            .semantics { popup() },
    ) { content() }
}

@Composable
private fun MenuItem(text: String, icon: ImageVector, tag: String, color: Color, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp)
            .clickable(role = Role.Button, onClick = onClick)
            .testTag(tag)
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text, Modifier.weight(1f), style = UltronProType.Body, color = color, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Icon(icon, null, Modifier.padding(start = 12.dp).size(UltronProSize.Icon), tint = color)
    }
}

@Composable
private fun MenuDivider(color: Color) {
    Box(Modifier.fillMaxWidth().height(0.5.dp).background(color))
}

/** How much the content behind the menu appears is blurry (from Android 12 onwards). */
internal val MenuBlur = 14.dp
private val MenuWidth = 220.dp
private val MenuGap = 8.dp
private const val LiftScale = 0.03f
