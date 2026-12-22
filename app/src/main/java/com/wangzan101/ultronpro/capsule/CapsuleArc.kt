package com.wangzan101.ultronpro.capsule

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.node.RootForTest
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityManager
import android.view.View
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import com.wangzan101.ultronpro.capsule.region.pressOrHold
import com.wangzan101.ultronpro.capsule.region.RegionCopy
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.traversalIndex
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.wangzan101.ultronpro.R
import com.wangzan101.ultronpro.i18n.tr
import com.wangzan101.ultronpro.ui.theme.UltronProIcons
import com.wangzan101.ultronpro.ui.theme.UltronProMotion
import com.wangzan101.ultronpro.ui.theme.UltronProShapes
import com.wangzan101.ultronpro.ui.theme.UltronProTheme
import com.wangzan101.ultronpro.ui.theme.animationsOff
import kotlin.math.ceil

// Capsule: the interface for the sector entrance
/**
 * In the sector-shaped window: when the sector is open, it is a circle of entrances. When it is closed, the button retracts the capsule. After it is closed, there is nothing (the window is explicitly hidden at the same time, see [syncWindowVisibility]).
 */
@Composable
internal fun CapsuleController.ArcOverlay() {
    if (!arcOpen) return
    val frame = arcFrame ?: return
    val view = LocalView.current
    UltronProTheme(reduceMotion = animationsOff(context)) {
        ArcContent(
            arcItems, frame, closing = arcClosing, onItem = ::onArcItem, onItemLong = ::onArcItemLong,
            onClose = { closeArc() }, onClosed = ::arcClosed, onShown = { focusFirstArcEntry(view) },
        )
    }
}

/**
 * Fan-shaped appearance (without touching the controller): [items] From top to bottom, the center of the i-th button is at the i-th position of [frame], and the label is on the side of the button close to the screen, separated by 8dp.
 * The state entry is based on the theme base (green bottom is done), the "Query this screen" is the brightest theme colour, hidden from the bottom; the button has its own background and can see in the dark and light.
 * Click on an entrance (button or its label) and hand it to [onItem]; click on other places in this block (including the block left after the capsule gets out of the way, see [ArcFrame.cover]) and hand it to [onClose],
 * This time it is caught by the window and will not be passed to the following App.
 * Each entry under the read screen is a button, reading the full label (with the status entry task name) in the order from top to bottom; each top is also given a " close-up " operation.
 * When expanded, the buttons grow out from the center of the capsule ([ArcFrame.from]), and then adjust [onShown] after they are in place (the screen reading focus is placed on the first entry, see [focusFirstArcEntry]);
 * When [closing] is in progress, retract it backwards, and then hand it over to [onClosed]. Clicking the button at this time does not count.
 * When reducing dynamic effects, appear directly and collapse directly.
 */
@Composable
internal fun ArcContent(
    items: List<ArcItem>, frame: ArcFrame, onItem: (ArcItem) -> Unit, onClose: () -> Unit,
    closing: Boolean = false, onClosed: () -> Unit = {}, onShown: () -> Unit = {},
    onItemLong: ((ArcItem) -> Unit)? = null,
) {
    if (items.isEmpty() || items.size != frame.spots.size) return
    val still = UltronProTheme.reduceMotion
    val shown = remember { Animatable(if (still) 1f else 0f) }
    val total = ARC_IN_MS + ARC_STAGGER_MS * (items.size - 1).coerceAtLeast(0)
    val pick by rememberUpdatedState(onItem)
    val longPick by rememberUpdatedState(onItemLong)
    val done by rememberUpdatedState(onClosed)
    val shut by rememberUpdatedState(closing)
    val dismiss by rememberUpdatedState(onClose)
    val ready by rememberUpdatedState(onShown)
    LaunchedEffect(closing) {
        if (!closing) {
            // Half the time, the time is running: the time is going to be longer and the rest of the road is going proportionally
            runOverlayOpen(still) { shown.animateTo(1f, tween((total * (1f - shown.value)).toInt(), easing = LinearEasing)) }
            // When the frame stops, it can't go up: it's in place, without a button that can't be seen
            shown.snapTo(1f)
            // This frame in place, the tree over the reading screen follows and the focus of the reading screens is moved
            withFrameNanos { }
            ready()
        } else {
            runOverlayClose(still) {
                shown.animateTo(0f, tween((ARC_OUT_MS * shown.value).toInt(), easing = LinearEasing))
                // The completely invisible frame is drawn first, then hidden in the window without a half-transparent button
                withFrameNanos { }
            }
            // The frame stopped and the middle frame was not left on the screen
            shown.snapTo(0f)
            done()
        }
    }
    val tap = { item: ArcItem -> if (!shut) pick(item) }
    val density = LocalDensity.current.density
    // Same button radius as [ArcLayout.spots]
    val half = ceil(ArcLayout.BUTTON_DP * density / 2).toInt()
    val pad = with(LocalDensity.current) { CapsuleShadowRoom.roundToPx() }
    val right = frame.side == DockSide.Right
    val close = CustomAccessibilityAction(CardCopy.COLLAPSE) { dismiss(); true }
    // The positions are calculated according to the screen ([ArcFrame.spots], which side is on the screen): it will not be mirrored in languages from right to left, otherwise the buttons and labels will be swapped in one line.
    // Buttons leave the good position, the label goes to the side of the screen. The word itself is always lined from right to left by content
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Layout(
            content = {
                items.forEachIndexed { i, item ->
                    val spot = frame.spots[i]
                    ArcEntry(
                        item, labelFirst = right, order = i, close = close, onClick = { tap(item) },
                        onRegion = longPick?.takeIf { item.isAskScreen() }?.let { handler ->
                            { if (!shut) handler(item) }
                        },
                        modifier = Modifier.graphicsLayer {
                            val p = UltronProMotion.Decelerate.transform(((shown.value * total - i * ARC_STAGGER_MS) / ARC_IN_MS).coerceIn(0f, 1f))
                            // Move from the center of the capsule to your own position, while zooming in and fading in; zooming is centered on the button
                            translationX = (if (right) spot.x - frame.from.x else frame.from.x - spot.x) * (1f - p)
                            translationY = (frame.from.y - spot.y) * (1f - p)
                            val scale = ARC_FROM_SCALE + (1f - ARC_FROM_SCALE) * p
                            scaleX = scale
                            scaleY = scale
                            alpha = (p * 2f).coerceAtMost(1f)
                            val ox = if (size.width > 0f) half / size.width else 0.5f
                            transformOrigin = TransformOrigin(if (right) 1f - ox else ox, 0.5f)
                        },
                    )
                }
            },
            modifier = Modifier.testTag("capsule-arc")
                .semantics { isTraversalGroup = true }
                .pointerInput(Unit) { detectTapGestures { dismiss() } },
        ) { measurables, _ ->
            // Each entry (button-link tab) lines in the middle from the side of the screen by the button, with the widest possible to [ArcFrame.reach]
            val rows = measurables.mapIndexed { i, m ->
                val edge = frame.spots[i].x - half
                m.measure(Constraints(maxWidth = (frame.reach - edge).coerceAtLeast(2 * half)))
            }
            // The one left behind after the capsule was removed is in the window
            val width = maxOf(rows.indices.maxOf { frame.spots[it].x - half + rows[it].width } + pad, frame.cover.x)
            val height = maxOf(rows.indices.maxOf { frame.spots[it].y + rows[it].height / 2 } + pad, frame.cover.y)
            layout(width, height) {
                rows.forEachIndexed { i, r ->
                    val s = frame.spots[i]
                    val edge = s.x - half
                    r.place(if (right) width - edge - r.width else edge, s.y - r.height / 2)
                }
            }
        }
    }
}

/** An entrance: The button and its label together are a button (anywhere clicked counts), and the full text of the label can be read by reading the screen.
 * The "Question this Screen" is also long: the whole line can be long, then the box will be opened immediately (like a camera button), and then the release will not be short, and the window will not be closed outside. */
@Composable
private fun ArcEntry(
    item: ArcItem, labelFirst: Boolean, order: Int, close: CustomAccessibilityAction,
    onClick: () -> Unit, onRegion: (() -> Unit)?, modifier: Modifier,
) {
    val text = arcLabel(item)
    val tone = ArcTone.of(item)
    val click = rememberUpdatedState(onClick)
    val longClick = rememberUpdatedState(onRegion)
    val view = LocalView.current
    Row(
        modifier
            .clearAndSetSemantics {
                contentDescription = text
                role = Role.Button
                onClick { click.value(); true }
                if (onRegion != null) onLongClick(label = RegionCopy.action) { longClick.value?.invoke(); true }
                customActions = listOf(close)
                traversalIndex = order.toFloat()
            }
            .then(
                if (onRegion != null) Modifier.pressOrHold(view, onClick = { click.value() }, onLongPress = { longClick.value?.invoke() })
                else Modifier.clickable(remember { MutableInteractionSource() }, indication = null, onClick = { click.value() })
            ),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(LABEL_GAP),
    ) {
        if (labelFirst) ArcLabel(text, tone, Modifier.weight(1f, fill = false))
        ArcButton(arcIcon(item), tone)
        if (!labelFirst) ArcLabel(text, tone, Modifier.weight(1f, fill = false))
    }
}

@Composable
private fun ArcButton(icon: ImageVector, tone: ArcTone) {
    val c = UltronProTheme.colors
    val (tint, fg) = when (tone) {
        ArcTone.Primary -> c.accent to c.onAccent
        ArcTone.Status -> c.accentSoft to c.accent
        ArcTone.Done -> c.okSoft to c.ok
        ArcTone.Plain -> null to c.ink
        ArcTone.Quiet -> null to c.ink3
    }
    Box(
        Modifier.size(ArcLayout.BUTTON_DP.dp).glass(c, CircleShape, need = false)
            .then(if (tint != null) Modifier.background(tint) else Modifier),
        contentAlignment = Alignment.Center,
    ) { Icon(icon, null, Modifier.size(22.dp), tint = fg) }
}

@Composable
private fun ArcLabel(text: String, tone: ArcTone, modifier: Modifier) {
    val c = UltronProTheme.colors
    Text(
        text, modifier.glass(c, UltronProShapes.Pill, need = false).padding(horizontal = 10.dp, vertical = 5.dp),
        style = ArcText, color = if (tone == ArcTone.Quiet) c.ink2 else c.ink, maxLines = 1, overflow = TextOverflow.Ellipsis,
    )
}

/** The bottom colour of the button: "Question this screen" is the most prominent, the state entry is the subject colour (green is done) and the least visible, the rest being the average glass bottom. */
private enum class ArcTone {
    Primary, Status, Done, Plain, Quiet;

    companion object {
        fun of(item: ArcItem): ArcTone = when (item) {
            is ArcItem.Status -> if (item.kind == CapsuleKind.Done) Done else Status
            is ArcItem.Result -> of(item.status)
            is ArcItem.Slot -> if (item.slot.entry == LaunchEntry.AskScreen) Primary else Plain
            ArcItem.Hide -> Quiet
        }
    }
}

/** The word next to the entrance (screen readers also read it). */
internal fun arcLabel(item: ArcItem): String = when (item) {
    is ArcItem.Status -> CapsuleLauncher.statusLabel(item)
    is ArcItem.Result -> CapsuleLauncher.statusLabel(item.status)
    is ArcItem.Slot -> item.label
    ArcItem.Hide -> tr(R.string.capsule_arc_hide)
}

private fun arcIcon(item: ArcItem): ImageVector = when (item) {
    is ArcItem.Status -> when (item.kind) {
        CapsuleKind.Done -> UltronProIcons.Check
        CapsuleKind.Failed -> UltronProIcons.Exclaim
        CapsuleKind.Cancelled -> UltronProIcons.Stop
        CapsuleKind.KeptPage -> UltronProIcons.Globe
        CapsuleKind.Notice -> UltronProIcons.Bell
        else -> UltronProIcons.Spark
    }
    is ArcItem.Result -> arcIcon(item.status)
    is ArcItem.Slot -> launchIcon(item.slot.entry)
    ArcItem.Hide -> UltronProIcons.EyeOff
}

/** Fixed the icon of an entrance in four grids (common to sectors and settings pages). */
internal fun launchIcon(entry: LaunchEntry): ImageVector = when (entry) {
    LaunchEntry.AskScreen -> UltronProIcons.Camera
    LaunchEntry.Talk -> UltronProIcons.Mic
    LaunchEntry.Type -> UltronProIcons.Keyboard
    LaunchEntry.Favorites -> UltronProIcons.Star
    LaunchEntry.NewChat -> UltronProIcons.New
    LaunchEntry.VoiceCall -> UltronProIcons.Wave
    LaunchEntry.Teach -> UltronProIcons.Hand
    LaunchEntry.OpenUltronPro -> UltronProIcons.External
    LaunchEntry.Saved -> UltronProIcons.Bookmark
    LaunchEntry.MiniApp -> UltronProIcons.Apps
}

private val ArcText = TextStyle(fontSize = 12.5.sp, lineHeight = 16.sp, fontWeight = FontWeight.SemiBold)
private val LABEL_GAP = 8.dp
/** How long does it take for each button to grow out, how long does it take to grow one after another, and how long does it start from? How long does it take for the whole circle to shrink back (faster than expanding). */
private const val ARC_IN_MS = 260
private const val ARC_OUT_MS = 180
private const val ARC_STAGGER_MS = 26
private const val ARC_FROM_SCALE = 0.3f

/**
 * When the screen reading is on, the fan shape is expanded, and the screen reading focus is placed on the top entry (the first in the screen reading order), and does not stay on the capsule or the app below.
 * The user does not need to touch the whole screen to touch the circle of buttons that just appeared; then swipe left and right to enter each entry from top to bottom. If the screen reader is not open and the entry cannot be found, it will do nothing and return false.
 * [view] is the Compose view (LocalView) in the sector window.
 */
internal fun focusFirstArcEntry(view: View): Boolean {
    val a11y = view.context.getSystemService(AccessibilityManager::class.java) ?: return false
    if (!a11y.isEnabled || !a11y.isTouchExplorationEnabled) return false
    val first = firstArcEntry(view) ?: return false
    // Compose gives the virtual node number for screen reading the number of the semantic node.
    return view.accessibilityNodeProvider?.performAction(first.id, AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null) == true
}

/** The first entry in the screen reading sequence in the sector (the one where the button and [traversalIndex] are 0); it is null when it is not the Compose view and has not been arranged yet. */
internal fun firstArcEntry(view: View): SemanticsNode? {
    fun find(node: SemanticsNode): SemanticsNode? {
        val c = node.config
        if (c.getOrNull(SemanticsProperties.Role) == Role.Button && c.getOrNull(SemanticsProperties.TraversalIndex) == 0f) return node
        return node.children.firstNotNullOfOrNull(::find)
    }
    return (view as? RootForTest)?.semanticsOwner?.unmergedRootSemanticsNode?.let(::find)
}
