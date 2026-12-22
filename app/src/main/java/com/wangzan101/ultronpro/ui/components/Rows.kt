package com.wangzan101.ultronpro.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.Placeable
import androidx.compose.ui.layout.layout
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.takeOrElse
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.wangzan101.ultronpro.R
import com.wangzan101.ultronpro.i18n.tr
import com.wangzan101.ultronpro.ui.theme.UltronProColors
import com.wangzan101.ultronpro.ui.theme.UltronProIcons
import com.wangzan101.ultronpro.ui.theme.UltronProMotion
import com.wangzan101.ultronpro.ui.theme.UltronProShapes
import com.wangzan101.ultronpro.ui.theme.UltronProSize
import com.wangzan101.ultronpro.ui.theme.UltronProTheme
import com.wangzan101.ultronpro.ui.theme.UltronProType
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/** Group subtitle: 13 / 500, auxiliary text color. Shrink it inward by 16, and align it with the starting point of the icon and text in the card (do not stop at the outer edge of the card). */
@Composable
fun GroupLabel(text: String, modifier: Modifier = Modifier) {
    Text(text, modifier.padding(start = 16.dp, top = 6.dp, bottom = 8.dp), style = UltronProType.Label, color = UltronProTheme.colors.ink3)
}

/** The description below the group is aligned with the text in the card. */
@Composable
fun FooterNote(text: String, modifier: Modifier = Modifier, color: Color = Color.Unspecified) {
    Text(
        text, modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 12.dp),
        style = UltronProType.Hint, color = color.takeOrElse { UltronProTheme.colors.ink3 },
    )
}

/** A row summary + expanded 'details ': the default is only to show LD0KL, and do 'details 'fortify the full [detail]. The spacing is given by the caller [modifier]. */
@Composable
fun DetailNote(summary: String, detail: String, modifier: Modifier = Modifier) {
    var open by rememberSaveable { mutableStateOf(false) }
    val reduce = UltronProTheme.reduceMotion
    val chevronAngle by animateFloatAsState(if (open) 90f else 0f, UltronProMotion.switch(reduce), label = "detail-chevron")
    Column(modifier) {
        if (summary.isNotBlank()) Text(summary, style = UltronProType.Hint, color = UltronProTheme.colors.ink3)
        if (detail.isNotBlank()) {
            Row(
                Modifier.clickable { open = !open }.padding(top = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                DirectionalIcon(
                    UltronProIcons.Chevron, null,
                    Modifier.size(UltronProSize.SmallIcon).rotate(chevronAngle),
                    tint = UltronProTheme.colors.ink2,
                )
                Text(
                    tr(R.string.details), Modifier.padding(start = 2.dp),
                    style = UltronProType.Hint.copy(fontWeight = FontWeight.SemiBold), color = UltronProTheme.colors.ink2,
                )
            }
            AnimatedVisibility(
                visible = open,
                enter = if (reduce) EnterTransition.None else expandVertically(tween(UltronProMotion.PAGE_MS, easing = UltronProMotion.Decelerate)) + fadeIn(tween(UltronProMotion.SWITCH_MS, easing = UltronProMotion.Decelerate)),
                exit = if (reduce) ExitTransition.None else shrinkVertically(tween(UltronProMotion.PAGE_MS, easing = UltronProMotion.Decelerate)) + fadeOut(tween(UltronProMotion.SWITCH_MS, easing = UltronProMotion.Decelerate)),
            ) {
                Text(detail, Modifier.padding(top = 6.dp), style = UltronProType.Hint, color = UltronProTheme.colors.ink2)
            }
        }
    }
}

/**
 * Shared helper to bring an expanded element into view with bottom breathing space.
 * Called only upon explicit user tap, preventing auto-scroll jumps on screen restoration.
 */
@OptIn(ExperimentalFoundationApi::class)
internal suspend fun BringIntoViewRequester.bringExpandedIntoView(
    sizeProvider: () -> IntSize,
    density: Density,
    reduceMotion: Boolean,
    extraBottom: Dp = 28.dp,
) {
    val extraBottomPx = with(density) { extraBottom.toPx() }
    fun currentRect(): Rect? {
        val size = sizeProvider()
        return if (size.width > 0 && size.height > 0) {
            Rect(0f, 0f, size.width.toFloat(), size.height.toFloat() + extraBottomPx)
        } else null
    }
    withFrameNanos { }
    withFrameNanos { }
    bringIntoView(currentRect())
    if (!reduceMotion) {
        delay(UltronProMotion.PAGE_MS.toLong() + 32L)
        bringIntoView(currentRect())
    }
}

/**
 * Shared expandable row with smooth expand/collapse, rotating chevron pill, right-aligned trailing text
 * (never fighting the title for weight), and bring-into-view triggered only on user interaction.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun FoldRow(
    title: String,
    expanded: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    tone: TileTone = TileTone.Neutral,
    subtitle: String? = null,
    trailingText: String? = null,
    trailingTone: ValueTone = ValueTone.Plain,
    first: Boolean = false,
    enabled: Boolean = true,
    bottomBreathingSpace: Dp = 28.dp,
    headerModifier: Modifier = Modifier,
    stateLabel: String? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val c = UltronProTheme.colors
    val reduce = UltronProTheme.reduceMotion
    val requester = remember { BringIntoViewRequester() }
    var boxSize by remember { mutableStateOf(IntSize.Zero) }
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    Column(
        modifier
            .fillMaxWidth()
            .onSizeChanged { boxSize = it }
            .bringIntoViewRequester(requester),
    ) {
        Row(
            headerModifier
                .fillMaxWidth()
                .topHairline(first, if (icon != null) TextStartWithIcon else TextStartPlain, c.hair)
                .clickable(
                    enabled = enabled,
                    role = Role.Button,
                    onClick = {
                        val willOpen = !expanded
                        onToggle()
                        if (willOpen) {
                            scope.launch {
                                requester.bringExpandedIntoView({ boxSize }, density, reduce, bottomBreathingSpace)
                            }
                        }
                    },
                )
                .then(if (stateLabel != null) Modifier.semantics { stateDescription = stateLabel } else Modifier)
                .heightIn(min = UltronProSize.RowMin)
                .padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (icon != null) {
                IconTile(icon, tone)
                Spacer(Modifier.width(RowGap))
            }
            Column(Modifier.weight(1f).padding(vertical = 11.dp)) {
                Text(title, style = UltronProType.Body, color = if (enabled) c.ink else c.ink3)
                if (!subtitle.isNullOrEmpty()) {
                    Text(subtitle, Modifier.padding(top = 2.dp), style = UltronProType.Caption, color = c.ink3)
                }
            }
            Row(
                Modifier.padding(start = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (!trailingText.isNullOrEmpty()) {
                    val valColor = when (trailingTone) {
                        ValueTone.Plain -> c.ink3
                        ValueTone.Ok -> if (LocalPlainList.current) c.ink3 else c.ok
                        ValueTone.Warn -> c.warn
                        ValueTone.Bad -> c.bad
                        ValueTone.Link -> c.ink
                    }
                    Text(
                        trailingText,
                        Modifier.widthIn(max = 160.dp),
                        style = UltronProType.Value,
                        fontWeight = if (trailingTone == ValueTone.Link) FontWeight.Medium else FontWeight.Normal,
                        color = valColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                FoldExpandPill(expanded, reduce)
            }
        }
        AnimatedVisibility(
            visible = expanded,
            enter = if (reduce) EnterTransition.None else expandVertically(tween(UltronProMotion.PAGE_MS, easing = UltronProMotion.Decelerate)) + fadeIn(tween(UltronProMotion.SWITCH_MS, easing = UltronProMotion.Decelerate)),
            exit = if (reduce) ExitTransition.None else shrinkVertically(tween(UltronProMotion.PAGE_MS, easing = UltronProMotion.Decelerate)) + fadeOut(tween(UltronProMotion.SWITCH_MS, easing = UltronProMotion.Decelerate)),
        ) {
            Column(Modifier.fillMaxWidth(), content = content)
        }
    }
}

@Composable
private fun FoldExpandPill(expanded: Boolean, reduceMotion: Boolean) {
    val c = UltronProTheme.colors
    val angle by animateFloatAsState(if (expanded) -90f else 90f, UltronProMotion.switch(reduceMotion), label = "fold-chevron")
    val bg by animateColorAsState(if (expanded) c.accentSoft else c.fill, UltronProMotion.switch(reduceMotion), label = "fold-pill-bg")
    val tint by animateColorAsState(if (expanded) c.accent else c.ink3, UltronProMotion.switch(reduceMotion), label = "fold-pill-fg")
    Box(
        Modifier.size(26.dp)
            .background(bg, CircleShape)
            .border(0.5.dp, c.edge, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Icon(UltronProIcons.Chevron, null, Modifier.size(13.dp).rotate(angle), tint = tint)
    }
}

/** icon. The default neutral; only state colours are displayed. [Accent] is an action line like " Add " , which is also black and white, without emphasis on colour. */
enum class TileTone {
    Neutral, Accent, Ok, Warn, Bad;

    fun colors(c: UltronProColors): Pair<Color, Color> = when (this) {
        Neutral -> c.neutralSoft to c.ink
        Accent -> c.neutralSoft to c.ink
        Ok -> c.okSoft to c.ok
        Warn -> c.warnSoft to c.warn
        Bad -> c.badSoft to c.bad
    }
}

/**
 * Icon block on the left side of the row: 30dp, rounded corners 9, inner graphics 18dp.
 * [brandTile] is a self-colored brand logo when it is not empty: use it as the background color (the same in both modes), and the graphics retains its own color.
 */
@Composable
fun IconTile(icon: ImageVector, tone: TileTone = TileTone.Neutral, brandTile: Color? = null) {
    val (bg, fg) = if (brandTile != null) (brandTile to Color.Unspecified) else tone.colors(UltronProTheme.colors)
    // Brief list: icons draw straight and without mating; no position width and partition lines and text remain aligned
    if (brandTile == null && LocalPlainList.current) {
        Box(Modifier.size(UltronProSize.Tile), contentAlignment = Alignment.Center) {
            // Icon is lighter than title: First read words, icons are just helpful
            Icon(icon, null, Modifier.size(22.dp), tint = if (tone == TileTone.Neutral || tone == TileTone.Ok) UltronProTheme.colors.ink2 else fg)
        }
        return
    }
    Box(Modifier.size(UltronProSize.Tile).background(bg, UltronProShapes.Tile), contentAlignment = Alignment.Center) {
        Icon(icon, null, Modifier.size(UltronProSize.TileIcon), tint = fg)
    }
}

/** The dividing line between rows is drawn from [start] to the right; the first row of the group ([first]) is not drawn. */
private fun Modifier.topHairline(first: Boolean, start: Dp, color: Color): Modifier = topHairline(first, color) { start }

/** The starting point is the dividing line that is determined when drawing (the starting point follows the icon that is determined after the group is measured). */
private fun Modifier.topHairline(first: Boolean, color: Color, start: () -> Dp): Modifier =
    if (first) this
    else drawBehind {
        val y = 0.25.dp.toPx()
        drawLine(color, Offset(start().toPx(), y), Offset(size.width, y), strokeWidth = 0.5.dp.toPx())
    }

/** When [shown] is false, this area does not occupy space and is not drawn. When reading during measurement, the results determined by each row of the group will take effect in the first frame. */
private fun Modifier.collapsedUnless(shown: () -> Boolean): Modifier = layout { measurable, constraints ->
    if (!shown()) layout(0, 0) {}
    else {
        val p = measurable.measure(constraints)
        layout(p.width, p.height) { p.placeRelative(0, 0) }
    }
}

/** When there is an icon block, the text starts here: left margin 16 + icon block 30 + spacing 14. */
private val TextStartWithIcon = 60.dp
private val TextStartPlain = 16.dp

/**
 * List row: Optional icon block on the left, title and description in the middle, [trailing] (value, capsule, switch, arrow) on the right.
 * [detail] is a small word (e. g. "result") for the next line, the colour is determined by [detailColor].
 * When [first] is the first row of the group, no dividing line is drawn; when [onClick] is empty, the entire row cannot be clicked.
 */
@Composable
fun ListRow(
    icon: ImageVector?,
    title: String,
    subtitle: String? = null,
    first: Boolean = false,
    titleColor: Color = Color.Unspecified,
    tone: TileTone = TileTone.Neutral,
    brandTile: Color? = null,
    detail: String? = null,
    detailColor: Color = Color.Unspecified,
    onClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
    /** The maximum number of lines of the title, if any, it is omitted (use 1 for long titles in the list). */
    titleMaxLines: Int = Int.MAX_VALUE,
    /** Explanation of what this line is: in the simple list, the card received is used as a footnote, and elsewhere it is still displayed under the title. */
    note: String? = null,
    /** The label behind the title (e.g. "Language" "USB" access); the title is long and omitted and the label is kept. */
    titleTag: String? = null,
    trailing: @Composable RowScope.() -> Unit = {},
) {
    val c = UltronProTheme.colors
    val noteInCard = rememberCardNote(title, note)
    // The group allows the painting icon to be measured (see rememberCardIcon)
    val iconShown = if (brandTile != null) AlwaysShowIcon else rememberCardIcon(icon)
    val sub = listOfNotNull(subtitle?.takeIf { it.isNotEmpty() }, note?.takeIf { !noteInCard && it.isNotEmpty() }).joinToString("\n").ifEmpty { null }
    RowSlots(
        modifier.fillMaxWidth()
            .topHairline(first, c.hair) { if (icon != null && iconShown()) TextStartWithIcon else TextStartPlain }
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .heightIn(min = UltronProSize.RowMin)
            .padding(horizontal = 16.dp),
        icon = {
            if (icon != null) {
                Row(Modifier.collapsedUnless(iconShown), verticalAlignment = Alignment.CenterVertically) {
                    IconTile(icon, tone, brandTile)
                    Spacer(Modifier.width(RowGap))
                }
            }
        },
        title = {
            Column(Modifier.padding(vertical = 11.dp)) {
                if (titleTag == null) Text(title, style = UltronProType.Body, color = titleColor.takeOrElse { c.ink },
                    maxLines = titleMaxLines, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                else Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(title, Modifier.weight(1f, fill = false), style = UltronProType.Body, color = titleColor.takeOrElse { c.ink },
                        maxLines = titleMaxLines, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                    Text(titleTag, Modifier.padding(start = 8.dp).background(c.fill, RoundedCornerShape(5.dp)).padding(horizontal = 6.dp, vertical = 1.dp),
                        style = UltronProType.Caption, color = c.ink2, maxLines = 1)
                }
                if (!sub.isNullOrEmpty()) Text(sub, Modifier.padding(top = 2.dp), style = UltronProType.Caption, color = c.ink3)
                if (!detail.isNullOrEmpty()) Text(detail, Modifier.padding(top = 2.dp), style = UltronProType.Hint, color = detailColor.takeOrElse { c.ink3 })
            }
        },
        trailing = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(RowGap),
                content = trailing,
            )
        },
    )
}

/** The spacing between icon blocks, titles, and end of lines in the row. */
private val RowGap = 14.dp

/** When both sides cannot fit, the end of the line (the trailing of [ListRow]) occupies at most the proportion of the width outside the icon block. */
private const val TrailingMaxFraction = 0.52f

/**
 * How to divide the width of the icon, title, and line end in a line: the title and line end each occupy the width they want, and they are not omitted if they can be accommodated.
 * (Long values next to short headings, such as "0.1.62 can be updated" and no longer cut by a one-size-fits-all ratio);
 * When both sides cannot be added together, the end of the line will occupy up to [TrailingMaxFraction], and the title will take the rest - the value omitted is the value at the end of the line, and the title will not be squeezed out.
 * When there is no content at the end of the line, the whole block does not occupy space, and the title is arranged until the end of the line. Each piece is centered lengthwise and measured at one time, without sub-assemblies.
 */
@Composable
private fun RowSlots(
    modifier: Modifier,
    icon: @Composable () -> Unit,
    title: @Composable () -> Unit,
    trailing: @Composable () -> Unit,
) {
    Layout(contents = listOf(icon, title, trailing), modifier = modifier) { (iconM, titleM, trailM), constraints ->
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        val gapPx = RowGap.roundToPx()
        val iconP = iconM.firstOrNull()?.measure(loose)
        val iconW = iconP?.width ?: 0
        val titleItem = titleM.first()
        val trailItem = trailM.firstOrNull()
        val trailP: Placeable?
        val titleP: Placeable
        if (constraints.hasBoundedWidth) {
            val avail = (constraints.maxWidth - iconW).coerceAtLeast(0)
            val trailNeed = trailItem?.maxIntrinsicWidth(Constraints.Infinity) ?: 0
            val gapW = if (trailNeed > 0) gapPx else 0
            val titleNeed = titleItem.maxIntrinsicWidth(Constraints.Infinity)
            // If you can do so, you can do it as you want; if you can't, you can do it with the title, and you can do it with the rest of the line, or you can do it with the bottom up
            val cap = ((avail * TrailingMaxFraction).roundToInt() - gapW).coerceAtLeast(0)
            val spare = (avail - gapW - titleNeed).coerceAtLeast(0)
            trailP = trailItem?.measure(loose.copy(maxWidth = trailNeed.coerceAtMost(maxOf(cap, spare))))
            val used = (trailP?.width ?: 0).let { if (it > 0) it + gapPx else 0 }
            val titleW = (avail - used).coerceAtLeast(0)
            titleP = titleItem.measure(loose.copy(minWidth = titleW, maxWidth = titleW))
        } else {
            trailP = trailItem?.measure(loose)
            titleP = titleItem.measure(loose)
        }
        val trailW = trailP?.width ?: 0
        val w = if (constraints.hasBoundedWidth) constraints.maxWidth
        else iconW + titleP.width + if (trailW > 0) trailW + gapPx else 0
        val h = maxOf(iconP?.height ?: 0, titleP.height, trailP?.height ?: 0)
            .coerceIn(constraints.minHeight, constraints.maxHeight)
        layout(w, h) {
            fun place(p: Placeable?, x: Int) = p?.placeRelative(x, (h - p.height) / 2)
            place(iconP, 0)
            place(titleP, iconW)
            place(trailP, w - trailW)
        }
    }
}

enum class ValueTone { Plain, Ok, Warn, Bad, Link }

/** The value at the end of the line. If it cannot be placed, omit it and give the position to the switches and arrows at the end of the same row. */
@Composable
fun RowScope.RowValue(text: String, tone: ValueTone = ValueTone.Plain, modifier: Modifier = Modifier) {
    val c = UltronProTheme.colors
    Text(
        text, modifier.weight(1f, fill = false), style = UltronProType.Value,
        fontWeight = if (tone == ValueTone.Link) FontWeight.Medium else FontWeight.Normal,
        color = when (tone) {
            ValueTone.Plain -> c.ink3
            // The "normal" list is not colorful. Only if you have to handle it
            ValueTone.Ok -> if (LocalPlainList.current) c.ink3 else c.ok
            ValueTone.Warn -> c.warn
            ValueTone.Bad -> c.bad
            ValueTone.Link -> c.ink
        },
        maxLines = 1,
        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
    )
}

/**
 * The small arrow at the end of the line: Click to enter and there will be another page. One level lighter than the value at the end of the line, dozens of arrows on a page will not be eye-catching.
 * The graphic only occupies a small strip in the middle of the 16dp icon, and the left side is originally empty: move to the left to make way for [ChevronTuck], and there is no longer a large empty space between the value and the arrow.
 * The arrows do not move their own position.
 */
@Composable
fun RowChevron() {
    DirectionalIcon(
        UltronProIcons.Chevron, null,
        Modifier.layout { m, c ->
            val p = m.measure(c)
            val tuck = ChevronTuck.roundToPx().coerceAtMost(p.width)
            layout(p.width - tuck, p.height) { p.placeRelative(-tuck, 0) }
        }.size(UltronProSize.SmallIcon),
        tint = UltronProTheme.colors.ink3.copy(alpha = 0.6f),
    )
}

private val ChevronTuck = 8.dp

/** Single selection row: circle on the left, solid accent color when selected. The separator line starts at the text. */
@Composable
fun RadioRow(
    title: String,
    selected: Boolean,
    onClick: () -> Unit,
    subtitle: String? = null,
    first: Boolean = false,
    enabled: Boolean = true,
    titleStyle: TextStyle = UltronProType.Body,
    /** Additional content below the title (such as a small ability label). */
    below: (@Composable () -> Unit)? = null,
    modifier: Modifier = Modifier,
    /** Description of this item: In the simple list, it is only displayed under the card when selected, and is displayed under the title elsewhere. */
    note: String? = null,
    trailing: @Composable RowScope.() -> Unit = {},
) {
    val c = UltronProTheme.colors
    val noteInCard = rememberCardNote(title, note, selected)
    val sub = listOfNotNull(subtitle?.takeIf { it.isNotEmpty() }, note?.takeIf { !noteInCard && it.isNotEmpty() }).joinToString("\n").ifEmpty { null }
    Row(
        modifier.fillMaxWidth()
            .topHairline(first, 50.dp, c.hair)
            .selectable(selected, enabled = enabled, role = Role.RadioButton, onClick = onClick)
            .heightIn(min = 56.dp)
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        RadioMark(selected, enabled)
        Column(Modifier.weight(1f).padding(vertical = 9.dp)) {
            Text(title, style = titleStyle, color = if (enabled) c.ink else c.ink3)
            if (!sub.isNullOrEmpty()) Text(sub, Modifier.padding(top = 2.dp), style = UltronProType.Caption, color = c.ink3)
            if (below != null) Box(Modifier.padding(top = 4.dp)) { below() }
        }
        trailing()
    }
}

@Composable
private fun RadioMark(selected: Boolean, enabled: Boolean = true) {
    val c = UltronProTheme.colors
    val reduce = UltronProTheme.reduceMotion
    val active = selected && enabled
    val fillTarget = if (active) (if (LocalPlainList.current) c.ink else c.accent) else Color.Transparent
    val borderTarget = if (active) fillTarget else c.hair
    val fill by animateColorAsState(fillTarget, UltronProMotion.switch(reduce), label = "radio-fill")
    val borderColor by animateColorAsState(borderTarget, UltronProMotion.switch(reduce), label = "radio-border")
    val dotScale by animateFloatAsState(
        targetValue = if (active) 1f else 0f,
        animationSpec = if (reduce) snap() else spring(dampingRatio = 0.72f, stiffness = 580f),
        label = "radio-dot",
    )
    Box(
        Modifier.size(22.dp)
            .background(fill, CircleShape)
            .border(1.6.dp, borderColor, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        if (dotScale > 0.01f) {
            Box(
                Modifier.size(10.dp)
                    .graphicsLayer { scaleX = dotScale; scaleY = dotScale }
                    .background(if (LocalPlainList.current) c.surface else c.onAccent, CircleShape),
            )
        }
    }
}

/**
 * Input row in the card: Fixed-width title on the left, single-line input box on the right (displays [placeholder] when empty).
 * [secret] is displayed by password when it is true; [trailing] is placed to the right of the input box (e. g. " Show " ).
 * When [onClear] is not empty and there are words in the input box, put a clear button to the right of the text (the same set of crosses as the search box).
 */
@Composable
fun InputRow(
    label: String,
    value: String,
    onChange: (String) -> Unit,
    placeholder: String,
    first: Boolean = false,
    keyboard: KeyboardType = KeyboardType.Text,
    secret: Boolean = false,
    labelWidth: Dp = 84.dp,
    modifier: Modifier = Modifier,
    onClear: (() -> Unit)? = null,
    clearDescription: String = "",
    clearModifier: Modifier = Modifier,
    trailing: (@Composable () -> Unit)? = null,
) {
    val c = UltronProTheme.colors
    Row(
        Modifier.fillMaxWidth().topHairline(first, TextStartPlain, c.hair).keepsKeyboard()
            .heightIn(min = UltronProSize.RowMin).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, Modifier.width(labelWidth), style = UltronProType.Body, color = c.ink)
        Box(Modifier.weight(1f)) {
            if (value.isEmpty()) Text(placeholder, style = UltronProType.Body, color = c.ink3, maxLines = 1)
            BasicTextField(
                value, onChange, modifier.fillMaxWidth(), singleLine = true,
                textStyle = UltronProType.Body.copy(color = c.ink, textDirection = androidx.compose.ui.text.style.TextDirection.Content),
                cursorBrush = SolidColor(c.accent),
                keyboardOptions = KeyboardOptions(keyboardType = keyboard, autoCorrectEnabled = false),
                visualTransformation = if (secret) PasswordVisualTransformation() else VisualTransformation.None,
            )
        }
        if (onClear != null && value.isNotEmpty()) {
            FieldClearButton(clearDescription, onClear, clearModifier.padding(start = 4.dp))
        }
        if (trailing != null) Box(Modifier.padding(start = 8.dp)) { trailing() }
    }
}

/** The cross at the end of the input box: click to clear it. The same size and color as the clear button of the search box, and is only released by the caller when there is content. */
@Composable
fun FieldClearButton(description: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Box(
        modifier.size(30.dp).clip(CircleShape)
            .clickable(role = Role.Button, onClickLabel = description) { onClick() },
        contentAlignment = Alignment.Center,
    ) {
        Icon(UltronProIcons.Close, description, Modifier.size(14.dp), tint = UltronProTheme.colors.ink3)
    }
}

/** The dividing line between self-typed blocks in the card, drawn from [start] to the right. */
@Composable
fun Hairline(start: Dp = TextStartWithIcon) {
    Box(Modifier.fillMaxWidth().padding(start = start).height(0.5.dp).background(UltronProTheme.colors.hair))
}
