package com.wangzan101.ultronpro.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.takeOrElse
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.wangzan101.ultronpro.ui.theme.UltronProMotion
import com.wangzan101.ultronpro.ui.theme.UltronProIcons
import com.wangzan101.ultronpro.ui.theme.UltronProShapes
import com.wangzan101.ultronpro.ui.theme.UltronProSize
import com.wangzan101.ultronpro.ui.theme.UltronProTheme
import com.wangzan101.ultronpro.ui.theme.UltronProType
import com.wangzan101.ultronpro.ui.theme.UltronProRadius
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember

/** Subtle tactile press scale for interactive controls, automatically disabled when reduceMotion is active. */
fun Modifier.pressScale(
    enabled: Boolean = true,
    interactionSource: MutableInteractionSource? = null,
    targetScale: Float = 0.97f,
): Modifier = composed {
    val source = interactionSource ?: remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val reduce = UltronProTheme.reduceMotion
    val scale by animateFloatAsState(
        targetValue = if (pressed && enabled && !reduce) targetScale else 1f,
        animationSpec = if (reduce) snap() else spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = 650f),
        label = "press-scale",
    )
    graphicsLayer {
        scaleX = scale
        scaleY = scale
    }
}

// ---------- Switch ----------

/**
 * Switch: 44×26, blue accentuated when opened. Animation slows to 200ms, and when the system turns off animation, it goes straight to the target.
 * [onCheckedChange] is displayed only when empty (used when the entire line can be clicked).
 */
@Composable
fun UltronProSwitch(
    checked: Boolean,
    onCheckedChange: ((Boolean) -> Unit)?,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val c = UltronProTheme.colors
    val reduce = UltronProTheme.reduceMotion
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val position by animateFloatAsState(
        targetValue = if (checked) 1f else 0f,
        animationSpec = if (reduce) snap() else spring(dampingRatio = 0.86f, stiffness = 500f),
        label = "switch",
    )
    val thumbStretch by animateFloatAsState(
        targetValue = if (pressed && enabled && !reduce) 1.22f else 1f,
        animationSpec = if (reduce) snap() else spring(dampingRatio = 0.8f, stiffness = 600f),
        label = "switch-stretch",
    )
    // In the minimalist list, open it in black (reverse for dark colors: light background, dark round knobs), no accent color
    val plain = LocalPlainList.current
    val on = if (plain) c.ink else c.accent
    // When closed, the background color is twice as dark as a typical light gray block: the white round knob on the white card also shows it is a closed switch
    val off = c.greySoft.copy(alpha = c.greySoft.alpha * 2f)
    val track by animateColorAsState(if (checked) on else off, UltronProMotion.switch(reduce), label = "switch-track")
    val thumb = if (plain && c.isDark && checked) c.surface else c.thumb
    val ring = c.floatShadow.copy(alpha = 0.12f)
    Box(
        modifier
            .then(
                if (onCheckedChange != null) Modifier.minimumInteractiveComponentSize()
                    .toggleable(checked, enabled = enabled, role = Role.Switch, interactionSource = interactionSource, indication = null, onValueChange = onCheckedChange)
                else Modifier,
            )
            .size(44.dp, 26.dp)
            .alpha(if (enabled) 1f else 0.4f)
            .drawBehind {
                drawRoundRect(track, cornerRadius = CornerRadius(size.height / 2))
                val r = 11.dp.toPx()
                val inset = 2.dp.toPx()
                val cx = inset + r + (size.width - 2 * (inset + r)) * position
                val center = Offset(cx, size.height / 2)
                val w = r * 2 * thumbStretch
                val h = r * 2
                val thumbLeft = (center.x - w / 2).coerceIn(inset, size.width - inset - w)
                // Below the round knob is a very light shadow that floats on the base color
                drawRoundRect(
                    color = c.floatShadow.copy(alpha = 0.10f),
                    topLeft = Offset(thumbLeft - 0.5.dp.toPx(), center.y - h / 2 + 0.8.dp.toPx()),
                    size = Size(w + 1.dp.toPx(), h + 1.dp.toPx()),
                    cornerRadius = CornerRadius(h / 2),
                )
                drawRoundRect(
                    color = ring,
                    topLeft = Offset(thumbLeft - 0.6.dp.toPx(), center.y - h / 2 - 0.1.dp.toPx()),
                    size = Size(w + 1.2.dp.toPx(), h + 1.2.dp.toPx()),
                    cornerRadius = CornerRadius(h / 2),
                )
                drawRoundRect(
                    color = thumb,
                    topLeft = Offset(thumbLeft, center.y - h / 2),
                    size = Size(w, h),
                    cornerRadius = CornerRadius(h / 2),
                )
            },
    )
}

// ---------- Capsules ----------

enum class PillTone { Ok, Warn, Neutral, Accent }

/** Status capsules: available, need you, discontinued; Highlight colors indicate "in use" (for example, what purpose the model is working for). */
@Composable
fun StatusPill(text: String, tone: PillTone = PillTone.Neutral, modifier: Modifier = Modifier) {
    val c = UltronProTheme.colors
    // Simplify list: Status is written in gray, only those you need to handle are in orange
    if (LocalPlainList.current) {
        Text(text, modifier, style = UltronProType.Value, color = if (tone == PillTone.Warn) c.warn else c.ink3, maxLines = 1)
        return
    }
    val (bg, fg) = when (tone) {
        PillTone.Ok -> c.okSoft to c.ok
        PillTone.Warn -> c.warnSoft to c.warn
        PillTone.Accent -> c.accentSoft to c.accent
        PillTone.Neutral -> c.greySoft to c.ink2
    }
    Text(
        text, modifier.background(bg, UltronProShapes.Pill).padding(horizontal = 9.dp, vertical = 3.dp),
        style = PillText, color = fg, maxLines = 1,
    )
}

private val PillText = UltronProType.Hint.copy(fontWeight = FontWeight.SemiBold)

// ---------- Button ----------

/** Main button (emphasized solid blue background), light secondary button (white background with blue text), light fill button, text button. */
enum class ButtonKind { Primary, Secondary, Tonal, Text }

/** Large: 52 at the bottom of the page; Medium: 42 side by side on the card; Small: 32 capsules in the industry. */
enum class ButtonSize(val height: Dp, val shape: RoundedCornerShape, val text: TextStyle, val padding: Dp) {
    Large(UltronProSize.Button, UltronProShapes.Button, UltronProType.BodyStrong, 20.dp),
    Medium(42.dp, UltronProShapes.Chip, UltronProType.Body.copy(fontWeight = FontWeight.SemiBold), 14.dp),
    Small(32.dp, UltronProShapes.Card, UltronProType.Caption.copy(fontWeight = FontWeight.SemiBold), 14.dp),
}

/** Button. Width is set by [modifier] (filling, weighted, or enclosing text). */
@Composable
fun UltronProButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    kind: ButtonKind = ButtonKind.Primary,
    size: ButtonSize = ButtonSize.Large,
    enabled: Boolean = true,
    maxLines: Int = 1,
) {
    val c = UltronProTheme.colors
    val reduce = UltronProTheme.reduceMotion
    val shape = size.shape
    val interactionSource = remember { MutableInteractionSource() }
    val (targetBg, targetFg) = when (kind) {
        // All buttons are black and white: main buttons have black background with white text (reverse in dark mode), and the accent color is reserved only for sending, selecting, and progressing in conversations
        ButtonKind.Primary -> c.ink to c.surface
        ButtonKind.Secondary -> c.surface to c.ink
        ButtonKind.Tonal -> c.fill to c.ink
        ButtonKind.Text -> Color.Transparent to c.ink
    }
    val bg by animateColorAsState(targetBg, UltronProMotion.switch(reduce), label = "btn-bg")
    val fg by animateColorAsState(targetFg, UltronProMotion.switch(reduce), label = "btn-fg")
    Box(
        modifier
            .pressScale(enabled = enabled, interactionSource = interactionSource)
            .then(if (kind == ButtonKind.Secondary) Modifier.cardSurface(c, shape) else Modifier.background(bg, shape))
            .clip(shape)
            .clickable(interactionSource = interactionSource, indication = LocalIndication.current, enabled = enabled, role = Role.Button, onClick = onClick)
            .alpha(if (enabled) 1f else 0.45f)
            .then(
                if (maxLines == 1) Modifier.height(size.height).padding(horizontal = size.padding)
                else Modifier.heightIn(min = size.height).padding(horizontal = size.padding, vertical = 4.dp),
            ),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, style = size.text, color = fg, textAlign = TextAlign.Center, maxLines = maxLines, overflow = TextOverflow.Ellipsis)
    }
}

// ---------- Segmented Controls ----------

/** Segment control: shallow fill bottom, selected segment is white floating. [tags] is the test label for each segment. */
@Composable
fun SegmentedControl(
    options: List<String>,
    selected: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    tags: List<String>? = null,
) {
    val c = UltronProTheme.colors
    val reduce = UltronProTheme.reduceMotion
    Row(modifier.fillMaxWidth().background(c.fill, SegmentOuter).padding(2.dp)) {
        options.forEachIndexed { i, label ->
            val on = i == selected
            val interactionSource = remember { MutableInteractionSource() }
            val pillBg by animateColorAsState(if (on) c.surface else Color.Transparent, UltronProMotion.switch(reduce), label = "seg-bg")
            val labelColor by animateColorAsState(if (on) c.ink else c.ink2, UltronProMotion.switch(reduce), label = "seg-fg")
            Box(
                Modifier.weight(1f).height(32.dp)
                    .pressScale(interactionSource = interactionSource, targetScale = 0.98f)
                    .then(
                        if (on) Modifier.shadow(1.dp, SegmentInner, clip = false, ambientColor = c.cardShadow, spotColor = c.cardShadow)
                        else Modifier,
                    )
                    .background(pillBg, SegmentInner)
                    .clip(SegmentInner)
                    .selectable(on, interactionSource = interactionSource, indication = LocalIndication.current, role = Role.Tab) { onSelect(i) }
                    .padding(horizontal = 4.dp)
                    .then(if (tags != null) Modifier.testTag(tags[i]) else Modifier),
                contentAlignment = Alignment.Center,
            ) {
                Text(label, style = SegmentText, color = labelColor, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

private val SegmentOuter = UltronProShapes.Tile
private val SegmentInner = UltronProShapes.Tile
private val SegmentText = UltronProType.Caption.copy(fontWeight = FontWeight.Medium)

/** Mirrors horizontal navigation symbols in RTL while leaving non-directional artwork unchanged. */
@Composable
fun DirectionalIcon(icon: ImageVector, contentDescription: String?, modifier: Modifier = Modifier, tint: Color) {
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val mirror = rtl && (icon == UltronProIcons.Back || icon == UltronProIcons.Forward || icon == UltronProIcons.Chevron)
    Icon(icon, contentDescription, modifier.graphicsLayer { if (mirror) scaleX = -1f }, tint = tint)
}

// ---------- Top Bar ----------

/**
 * Circular icon buttons, 40dp, top bar, and the end of list rows all use it. [glass] is a white glass circle floating over the content.
 * [badge] When true, a small accent dot in the upper right corner (something else is happening); [enabled] is faded and cannot be counted when false.
 * Small inline operations (edit, delete, move up) set [iconSize] to [UltronProSize.TileIcon] or [UltronProSize.SmallIcon];
 * [tint] Default body color: dangerous operations `c.bad`, secondary operations [`c.ink3`.
 */
@Composable
fun BarIconButton(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    glass: Boolean = false,
    enabled: Boolean = true,
    badge: Boolean = false,
    modifier: Modifier = Modifier,
    tint: Color = Color.Unspecified,
    iconSize: Dp = UltronProSize.Icon,
) {
    val c = UltronProTheme.colors
    Box(
        modifier.size(UltronProSize.IconButton)
            .then(if (glass) Modifier.floatShadow(c, CircleShape).background(c.surface, CircleShape) else Modifier)
            .clip(CircleShape)
            .clickable(enabled = enabled, onClickLabel = label, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        DirectionalIcon(icon, label, Modifier.size(iconSize).alpha(if (enabled) 1f else 0.35f), tint = tint.takeOrElse { c.ink })
        if (badge) {
            Box(
                Modifier.align(Alignment.TopEnd).padding(top = 8.dp, end = 7.dp).size(8.dp)
                    .background(c.bg, CircleShape).padding(1.dp).background(c.accent, CircleShape),
            )
        }
    }
}

/**
 * Top bar: 56 cm high, one icon button on each side, heading centered, can include a single subheading.
 * The default background color is the page background; when scrolling under it, the text is not transparent.
 */
@Composable
fun TopBar(
    title: String,
    left: ImageVector? = null,
    onLeft: () -> Unit = {},
    leftLabel: String = "",
    /** The small dot on the left button, see [BarIconButton]. */
    leftBadge: Boolean = false,
    right: (@Composable RowScope.() -> Unit)? = null,
    subtitle: String? = null,
    subtitleColor: Color = Color.Unspecified,
    background: Color = UltronProTheme.colors.bg,
    titleModifier: Modifier = Modifier,
) {
    val c = UltronProTheme.colors
    Box(Modifier.fillMaxWidth().pageBackground(background).windowInsetsPadding(WindowInsets.statusBars)) {
        Row(
            Modifier.fillMaxWidth().height(UltronProSize.TopBar).padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            if (left != null) BarIconButton(left, leftLabel, onLeft, badge = leftBadge) else Spacer(Modifier.size(UltronProSize.IconButton))
            Column(Modifier.weight(1f).padding(horizontal = 4.dp).then(titleModifier), horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center) {
                Text(title, style = UltronProType.Title, color = c.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (!subtitle.isNullOrEmpty()) {
                    Text(
                        subtitle, style = UltronProType.Hint, fontWeight = FontWeight.Medium,
                        color = if (subtitleColor == Color.Unspecified) c.ink3 else subtitleColor, maxLines = 1,
                    )
                }
            }
            if (right != null) Row(verticalAlignment = Alignment.CenterVertically, content = right)
            else Spacer(Modifier.size(UltronProSize.IconButton))
        }
    }
}

// ---------- Choosing a Capsule ----------

/** Optional capsules (service provider, interface type): 34 high, white card bottom; When selected, dark solid background and inverted text. [small] is a secondary account in the line. */
@Composable
fun SelectChip(
    text: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    small: Boolean = false,
    enabled: Boolean = true,
) {
    val c = UltronProTheme.colors
    val reduce = UltronProTheme.reduceMotion
    val shape = if (small) SmallChipShape else UltronProShapes.Pill
    val interactionSource = remember { MutableInteractionSource() }
    val targetBg = when {
        selected && !enabled -> c.ink.copy(alpha = 0.38f)
        selected -> c.ink
        small -> c.fill
        else -> c.surface
    }
    val targetFg = when {
        selected -> c.bg
        !enabled -> c.ink.copy(alpha = 0.38f)
        else -> c.ink
    }
    val bg by animateColorAsState(targetBg, UltronProMotion.switch(reduce), label = "chip-bg")
    val fg by animateColorAsState(targetFg, UltronProMotion.switch(reduce), label = "chip-fg")
    Box(
        modifier
            .pressScale(enabled = enabled, interactionSource = interactionSource)
            .then(
                when {
                    selected && !enabled -> Modifier.background(bg, shape)
                    selected -> Modifier.background(bg, shape)
                    small -> Modifier.background(bg, shape)
                    else -> Modifier.cardSurface(c, shape)
                },
            )
            .clip(shape)
            .selectable(selected, interactionSource = interactionSource, indication = LocalIndication.current, enabled = enabled, role = Role.RadioButton, onClick = onClick)
            .height(if (small) 28.dp else 34.dp)
            .padding(horizontal = if (small) 10.dp else 14.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text, style = if (small) SmallChipText else ChipText, maxLines = 1, softWrap = false,
            color = fg,
        )
    }
}

private val SmallChipShape = UltronProShapes.Tile
private val ChipText = UltronProType.Body.copy(fontWeight = FontWeight.Medium)
private val SmallChipText = UltronProType.Hint.copy(fontWeight = FontWeight.Medium)

// ---------- Small tags ----------

enum class TagTone { Neutral, Accent }

/** Ability small tags (tool calls, image viewing, 64K): 11 / 600, rounded corners 7. */
@Composable
fun CapabilityTag(text: String, tone: TagTone = TagTone.Neutral) {
    val c = UltronProTheme.colors
    val (bg, fg) = if (tone == TagTone.Accent) c.accentSoft to c.accent else c.greySoft to c.ink2
    Text(text, Modifier.background(bg, TagShape).padding(horizontal = 7.dp, vertical = 2.dp), style = TagText, color = fg, maxLines = 1)
}

private val TagShape = UltronProShapes.Tile
private val TagText = UltronProType.Micro.copy(fontWeight = FontWeight.SemiBold)

// ---------- Tab Point ----------

/** At the bottom of the walkthrough, the pagination point: the current step is an 18-width accent color strip, and the rest are 6-point gray dots. */
@Composable
fun ProgressDots(count: Int, current: Int, modifier: Modifier = Modifier) {
    val c = UltronProTheme.colors
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally)) {
        repeat(count) { i ->
            Box(Modifier.size(if (i == current) 18.dp else 6.dp, 6.dp).background(if (i == current) c.accent else c.hair, CircleShape))
        }
    }
}
