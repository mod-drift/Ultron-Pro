package com.wangzan101.ultronpro.chat.ui

import android.content.Context
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.wangzan101.ultronpro.R
import com.wangzan101.ultronpro.ui.components.DirectionalIcon
import com.wangzan101.ultronpro.ui.theme.UltronProIcons
import com.wangzan101.ultronpro.ui.theme.UltronProTheme
import com.wangzan101.ultronpro.ui.theme.UltronProType
import kotlin.math.roundToInt

/** A feature in the sidebar: [key] for saving order, icons, names, test tags, and what to do when clicked. */
internal data class DrawerEntry(val key: String, val icon: ImageVector, val label: String, val tag: String, val onClick: () -> Unit)

/** The dividing line in the order (the "More" line): the functions above are displayed in the sidebar, and the ones below are in "More." */
internal const val NAV_DIVIDER = "|"

/**
 * When opening for the first time: let AI use ULTRON-PRO, messaging channels, and browser at the top (look for ULTRON-PRO, ULTRON-PRO's two most distinct things, and most commonly used tools outside the phone).
 * Frequently used tasks and scheduled tasks follow; Documents and the rest are stored under "More."
 */
internal val DefaultNavOrder = listOf("connect", "channels", "browser", "saved", "plans", NAV_DIVIDER, "files", "mini", "calls", "teach")

/** The first few in the sidebar were added later: those who had saved the order before moved to the top the first time they saw it, and then dragged it as usual. */
private val RaisedNav = listOf("connect", "channels", "browser")

/**
 * The order of storage aligns with the functions available at the moment: discard what you don't recognize; The newly added features are added at the end, which is under "More."
 * The save order didn't yet include "Let AI use ULTRON-PRO" (at that time, it wasn't in the sidebar yet), so move [RaisedNav] to the top; After dragging it once, I saved it and brought it on; it won't be moved again.
 */
internal fun normalizeNavOrder(saved: List<String>?, keys: List<String>): List<String> {
    val base = saved?.takeIf { NAV_DIVIDER in it }?.let { s -> if ("connect" in s) s else RaisedNav + (s - RaisedNav.toSet()) } ?: DefaultNavOrder
    val kept = base.filter { it == NAV_DIVIDER || it in keys }.distinct()
    return kept + keys.filter { it !in kept }
}

/** Move [key] to the [to] position; Crossing the boundary line means putting in or removing the sidebar. */
internal fun moveNav(order: List<String>, key: String, to: Int): List<String> {
    val rest = order - key
    return rest.toMutableList().apply { add(to.coerceIn(0, rest.size), key) }
}

/** Place on the sidebar: move it directly above the dividing line (the last one in the sidebar). */
internal fun pinNav(order: List<String>, key: String): List<String> = moveNav(order, key, (order - key).indexOf(NAV_DIVIDER))

/** Move from the sidebar: move directly below the dividing line (the first in "More"). */
internal fun unpinNav(order: List<String>, key: String): List<String> = moveNav(order, key, (order - key).indexOf(NAV_DIVIDER) + 1)

/** The order of sidebar functions and whether "More" is expanded exists locally. */
internal object DrawerNavPrefs {
    private const val PREFS = "drawer_nav"
    private const val ORDER = "order"
    private const val OPEN = "open"
    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    fun order(context: Context): List<String>? = prefs(context).getString(ORDER, null)?.split(',')
    fun setOrder(context: Context, order: List<String>) = prefs(context).edit().putString(ORDER, order.joinToString(",")).apply()
    fun open(context: Context): Boolean = prefs(context).getBoolean(OPEN, false)
    fun setOpen(context: Context, open: Boolean) = prefs(context).edit().putBoolean(OPEN, open).apply()
}

private val NavRowHeight = DrawerNavRowHeight
private val NavRowShape = RoundedCornerShape(24.dp)
private val NavBlockShape = RoundedCornerShape(16.dp)
private const val TAP = 1
private const val CANCEL = 2
private const val LONG = 3

/**
 * Sidebar function list: one function per line. The "More" row is the dividing line. The top one is shown in the sidebar, the bottom one collapses, then click to expand or collapse in place.
 * When unfolded, "More" and the items stored are placed on a pale base, like an open drawer; To the right of the "More" line is written that you can long-press and drag.
 * Press and hold a row for about 0.4 seconds (vibrate once) to float it up, drag to sort; Drag past the divider line, then insert or remove the sidebar. When dragging, clearly indicate what the top and bottom are.
 * Holding the time to hold will unfold first, and after lowering, it returns to its original state. In Accessibility, each row can be moved up, down, placed to sidebar, or removed from sidebar.
 */
@Composable
internal fun DrawerNavList(entries: List<DrawerEntry>, modifier: Modifier = Modifier) {
    val c = UltronProTheme.colors
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val keys = entries.map { it.key }
    var saved by remember { mutableStateOf(DrawerNavPrefs.order(context)) }
    val order = remember(saved, keys) { normalizeNavOrder(saved, keys) }
    var open by remember { mutableStateOf(DrawerNavPrefs.open(context)) }
    var dragKey by remember { mutableStateOf<String?>(null) }
    var dragY by remember { mutableFloatStateOf(0f) }
    var pressed by remember { mutableStateOf<String?>(null) }
    val divider = order.indexOf(NAV_DIVIDER)
    val expanded = open || dragKey != null
    val height by animateDpAsState(NavRowHeight * (if (expanded) order.size else divider + 1), tween(280, easing = FastOutSlowInEasing), label = "nav-height")
    val rowPx = with(LocalDensity.current) { NavRowHeight.toPx() }
    val byKey = entries.associateBy { it.key }
    // Gestures should only be installed once, and the reading order and callback inside must be up to date
    val latestOrder by rememberUpdatedState(order)
    val latestEntries by rememberUpdatedState(byKey)
    fun setOrder(o: List<String>) {
        saved = o
        DrawerNavPrefs.setOrder(context, o)
    }
    fun toggleOpen() {
        open = !open
        DrawerNavPrefs.setOpen(context, open)
    }
    val upLabel = stringResource(R.string.drawer_nav_move_up)
    val downLabel = stringResource(R.string.drawer_nav_move_down)
    val pinLabel = stringResource(R.string.drawer_nav_pin)
    val unpinLabel = stringResource(R.string.drawer_nav_unpin)
    Box(
        modifier.fillMaxWidth().height(height).clipToBounds().testTag("drawer-nav")
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val start = (down.position.y / rowPx).toInt()
                    val k = latestOrder.getOrNull(start) ?: return@awaitEachGesture
                    pressed = k
                    // Release within 0.4 seconds means tapping; Swipe out first (scroll through the list) and it doesn't count; Press and hold to the fullest
                    val outcome = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                        var r = 0
                        while (r == 0) {
                            val ch = awaitPointerEvent().changes.firstOrNull { it.id == down.id }
                            r = when {
                                ch == null -> CANCEL
                                ch.changedToUpIgnoreConsumed() -> if (ch.isConsumed) CANCEL else TAP
                                ch.isConsumed || (ch.position - down.position).getDistance() > viewConfiguration.touchSlop -> CANCEL
                                else -> 0
                            }
                        }
                        r
                    } ?: LONG
                    pressed = null
                    when {
                        outcome == TAP && k == NAV_DIVIDER -> toggleOpen()
                        outcome == TAP -> latestEntries[k]?.onClick?.invoke()
                        outcome == LONG && k != NAV_DIVIDER -> {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            dragY = start * rowPx
                            dragKey = k
                            drag(down.id) { ch ->
                                // Read displacement first, then mark consumption: the consumed displacement reads as zero
                                val dy = ch.positionChange().y
                                ch.consume()
                                val o = latestOrder
                                dragY = (dragY + dy).coerceIn(0f, (o.size - 1) * rowPx)
                                val to = (dragY / rowPx).roundToInt().coerceIn(0, o.size - 1)
                                if (o.indexOf(k) != to) setOrder(moveNav(o, k, to))
                            }
                            dragKey = null
                        }
                    }
                }
            },
    ) {
        // Light Base: Spread from the line at the boundary line to the end, with the height following the unfolding animation; Fade out when stored
        val blockAlpha by animateFloatAsState(if (expanded) 1f else 0f, tween(220), label = "nav-block")
        if (blockAlpha > 0f) {
            val top = NavRowHeight * divider
            Box(
                Modifier.offset(y = top).fillMaxWidth().height((height - top).coerceAtLeast(NavRowHeight))
                    .padding(horizontal = DrawerRowOuter).graphicsLayer { alpha = blockAlpha }
                    .background(c.fill, NavBlockShape),
            )
        }
        order.forEachIndexed { i, k ->
            key(k) {
                val hidden = !expanded && i > divider
                val lifted = k == dragKey
                val slot by animateDpAsState(NavRowHeight * i, tween(200, easing = FastOutSlowInEasing), label = "nav-slot")
                val lift by animateFloatAsState(if (lifted) 1f else 0f, tween(180), label = "nav-lift")
                val entry = byKey[k]
                val a11y = if (hidden) Modifier.clearAndSetSemantics {} else if (entry == null) {
                    Modifier.semantics(mergeDescendants = true) {
                        role = Role.Button
                        onClick { toggleOpen(); true }
                    }
                } else {
                    Modifier.semantics(mergeDescendants = true) {
                        role = Role.Button
                        onClick { entry.onClick(); true }
                        customActions = buildList {
                            if (i > 0) add(CustomAccessibilityAction(upLabel) { setOrder(moveNav(order, k, i - 1)); true })
                            if (i < order.size - 1) add(CustomAccessibilityAction(downLabel) { setOrder(moveNav(order, k, i + 1)); true })
                            if (i > divider) add(CustomAccessibilityAction(pinLabel) { setOrder(pinNav(order, k)); true })
                            else add(CustomAccessibilityAction(unpinLabel) { setOrder(unpinNav(order, k)); true })
                        }
                    }
                }
                Row(
                    Modifier.fillMaxWidth().height(NavRowHeight)
                        .offset { IntOffset(0, if (lifted) dragY.roundToInt() else slot.roundToPx()) }
                        .zIndex(if (lifted) 1f else 0f)
                        .padding(horizontal = DrawerRowOuter)
                        .graphicsLayer {
                            val s = 1f + 0.035f * lift
                            scaleX = s
                            scaleY = s
                            shadowElevation = 10.dp.toPx() * lift
                            shape = NavRowShape
                            clip = true
                        }
                        .background(
                            when {
                                lifted -> c.bg
                                pressed == k && dragKey == null -> c.fill
                                else -> androidx.compose.ui.graphics.Color.Transparent
                            },
                        )
                        .then(a11y)
                        .then(if (entry != null) Modifier.testTag(entry.tag) else Modifier.testTag("drawer-all-features"))
                        .padding(horizontal = DrawerRowInner),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(DrawerIconGap),
                ) {
                    if (entry != null) {
                        Icon(entry.icon, null, Modifier.size(DrawerIconColumn), tint = c.ink)
                        Text(entry.label, Modifier.weight(1f), style = NavText, color = c.ink, maxLines = 1)
                        if (dragKey != null) Icon(UltronProIcons.Grip, null, Modifier.size(20.dp), tint = c.ink3)
                    } else if (dragKey == null) {
                        // Arrows follow the text (same as item grouping): Expand in place, not "Click and there's still a page"
                        val turn by animateFloatAsState(if (open) 90f else 0f, tween(250), label = "nav-chevron")
                        Icon(UltronProIcons.Apps, null, Modifier.size(DrawerIconColumn), tint = c.ink)
                        Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(stringResource(R.string.drawer_all_features), style = NavText, color = c.ink, maxLines = 1)
                            DirectionalIcon(UltronProIcons.Chevron, null, Modifier.size(12.dp).rotate(turn), tint = c.ink3)
                        }
                        // When expanding, write on the dividing line: drag this line to insert/remove the sidebar
                        if (open) Text(stringResource(R.string.drawer_nav_drag_hint), style = UltronProType.Hint, color = c.ink3, maxLines = 1)
                    } else {
                        // When dragging, the dividing line clearly indicates what the top and bottom are
                        Text("↑ " + stringResource(R.string.drawer_nav_pinned_hint), style = UltronProType.Hint, color = c.ink3, maxLines = 1)
                        Box(Modifier.weight(1f).height(1.dp).background(c.hair))
                        Text(stringResource(R.string.drawer_nav_more_hint) + " ↓", style = UltronProType.Hint, color = c.ink3, maxLines = 1)
                    }
                }
            }
        }
    }
}

// Navigation and conversation share the same font, distinguished by icons
private val NavText = ConversationTitle
