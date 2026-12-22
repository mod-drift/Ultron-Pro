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

/** A function in the sidebar: [key], icon, name, test label and what was clicked to save the sequence. */
internal data class DrawerEntry(val key: String, val icon: ImageVector, val label: String, val tag: String, val onClick: () -> Unit)

/** The line in the sequence (the line "more"): it shows the function above the sidebar, and the bottom is in the "more". */
internal const val NAV_DIVIDER = "|"

/**
 * When it first opened: AI to line up with ULTRON-PRO, the channel of information, the browser (seeing the two most different things and the most common tools outside the phone)
 * The usual, timed tasks follow; the documents and the rest are "more" in the list.
 */
internal val DefaultNavOrder = listOf("connect", "channels", "browser", "saved", "plans", NAV_DIVIDER, "files", "mini", "calls", "teach")

/** The first few in the side column were added later: the person who had saved the order before was moved to the top when he saw it for the first time, and then dragged by him as usual. */
private val RaisedNav = listOf("connect", "channels", "browser")

/**
 * The sequence of storage is aligned with the functions that are present: the missing ones are thrown away; the new ones are added to the last, which is to be placed in "more" .
 * There is no "AI" in the order of storage (and then it was not in the sidebar) to move [RaisedNav] to the top; drag it down once and bring it along, and it won't move again.
 */
internal fun normalizeNavOrder(saved: List<String>?, keys: List<String>): List<String> {
    val base = saved?.takeIf { NAV_DIVIDER in it }?.let { s -> if ("connect" in s) s else RaisedNav + (s - RaisedNav.toSet()) } ?: DefaultNavOrder
    val kept = base.filter { it == NAV_DIVIDER || it in keys }.distinct()
    return kept + keys.filter { it !in kept }
}

/** Move [key] to position [to]; crossing the dividing line means putting or taking out the sidebar. */
internal fun moveNav(order: List<String>, key: String, to: Int): List<String> {
    val rest = order - key
    return rest.toMutableList().apply { add(to.coerceIn(0, rest.size), key) }
}

/** Put it in the side column: Move it directly above the dividing line (the last one in the side column). */
internal fun pinNav(order: List<String>, key: String): List<String> = moveNav(order, key, (order - key).indexOf(NAV_DIVIDER))

/** Move from the sidebar: Move to the top of the line (the first of the " More " ). */
internal fun unpinNav(order: List<String>, key: String): List<String> = moveNav(order, key, (order - key).indexOf(NAV_DIVIDER) + 1)

/** Whether the sequence of sidebar functions and "more" are being expanded and there is an in-house machine. */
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
 * The list of functions of the sidebar: a line with a function, the "more " line is a line of dividing lines, with the above shown in the sidebar, the bottom sidebar, and the point where it is spread or closed.
 * The "more" is a light bottom with several cushions, like a drawer that is pulled open; the "more" line says to the right, can be dragged long.
 * Press and hold a line for about 0.4 seconds (vibrate it) and it will float, drag it to sort; drag the dividing line to put it in or take out the side column, and when dragging the dividing line, write clearly what is above and below.
 * If you press and hold it when it is closed, it will expand first, and it will return to its original appearance after you put it down. In accessibility, each row can be moved up, moved down, placed in the sidebar/removed from the sidebar.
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
    // Only once. The order and the return are the latest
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
                    // If you let go within 0.4 seconds, it will be a click; if you slide out first (list scrolling), it will not count; if you press it all, it will be a long press.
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
                                // Read the displacement first and then mark the consumption: the consumed displacement is read as zero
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
        // Light bottom: spread from line to end of line, height follows animation; drops when closing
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
                        // Arrow closely follows text (like the grouping): spread in place, not "point in and one page."
                        val turn by animateFloatAsState(if (open) 90f else 0f, tween(250), label = "nav-chevron")
                        Icon(UltronProIcons.Apps, null, Modifier.size(DrawerIconColumn), tint = c.ink)
                        Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(stringResource(R.string.drawer_all_features), style = NavText, color = c.ink, maxLines = 1)
                            DirectionalIcon(UltronProIcons.Chevron, null, Modifier.size(12.dp).rotate(turn), tint = c.ink3)
                        }
                        // Write on the line of division when expanding: Drag through this line is put in / and take out the sidebar
                        if (open) Text(stringResource(R.string.drawer_nav_drag_hint), style = UltronProType.Hint, color = c.ink3, maxLines = 1)
                    } else {
                        // What's the line of separation on the drag?
                        Text("↑ " + stringResource(R.string.drawer_nav_pinned_hint), style = UltronProType.Hint, color = c.ink3, maxLines = 1)
                        Box(Modifier.weight(1f).height(1.dp).background(c.hair))
                        Text(stringResource(R.string.drawer_nav_more_hint) + " ↓", style = UltronProType.Hint, color = c.ink3, maxLines = 1)
                    }
                }
            }
        }
    }
}

// Navigation and Dialogue Same-System, by Icon
private val NavText = ConversationTitle
