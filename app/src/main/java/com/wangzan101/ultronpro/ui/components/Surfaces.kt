package com.wangzan101.ultronpro.ui.components

import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.graphics.takeOrElse
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.wangzan101.ultronpro.ui.theme.UltronProColors
import com.wangzan101.ultronpro.ui.theme.UltronProIcons
import com.wangzan101.ultronpro.ui.theme.UltronProShapes
import com.wangzan101.ultronpro.ui.theme.UltronProSize
import com.wangzan101.ultronpro.ui.theme.UltronProTheme
import com.wangzan101.ultronpro.ui.theme.UltronProType
import com.wangzan101.ultronpro.ui.theme.LocalSkinBackdrop
import com.wangzan101.ultronpro.ui.theme.SkinBackdrop
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeSource
import com.wangzan101.ultronpro.ui.theme.rememberSkinBackdrop
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.composed
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy

/**
 * Bottom of the page: clean near white (near black under dark colors), no gradient.
 * When setting a background image, cover it with the image and then cover it with a mask of the same color (see [SkinBackdrop]). The card and text will remain the same.
 */
@Composable
fun PageBackground(modifier: Modifier = Modifier, content: @Composable BoxScope.() -> Unit) {
    val backdrop = rememberSkinBackdrop()
    val haze = LocalGlassHaze.current
    val glassBackdrop = rememberGlassBackdrop()
    val c = UltronProTheme.colors
    // Top-level environmental light: a light of pure black and white, a little bit of light and darkness to the net colour; a wallpaper painted on the pure colour
    // The wallpaper is covered with a light and does not affect the wallpaper perception.
    val glow = if (c.isDark) Color(0xFF1F1F26) else Color(0xFFE6E6EC)
    // Is there a single structure: a map that is a different step, a change of structure that will allow the page to be rebuilt and thrown out of its condition?
    // The background is painted below the contents and is written as a blur of glass: the top bars of the card / close to it, and the rolling contents follow the same lines as the hazeSource.
    // The same layer is also recorded as glassBackdrop, hero face, which is used to make a real reflection.
    Box(modifier.fillMaxSize()) {
        Box(
            Modifier.matchParentSize().background(c.bg)
                .drawBehind {
                    drawRect(
                        Brush.radialGradient(
                            0f to glow.copy(alpha = if (c.isDark) 0.5f else 0.4f),
                            0.6f to Color.Transparent,
                            center = Offset(size.width * 0.5f, -size.height * 0.12f),
                            radius = size.width * 1.05f,
                        ),
                    )
                }
                .then(
                    if (backdrop == null) Modifier else Modifier
                        .onGloballyPositioned { backdrop.pageOrigin = it.positionInRoot(); backdrop.pageSize = it.size }
                        .drawBehind { backdrop.draw(this, backdrop.pageOrigin) },
                )
                .then(if (haze != null) Modifier.hazeSource(haze) else Modifier)
                .then(if (glassBackdrop != null) Modifier.glassSource(glassBackdrop) else Modifier),
        )
        CompositionLocalProvider(
            LocalSkinBackdrop provides backdrop,
            LocalGlassBackdrop provides glassBackdrop,
        ) { content() }
    }
}

/**
 * Page background color: Use it in places where the top bar and the fade under the input field need to block the scrolling content.
 * When there is a background image and [color] is the background color of the page, draw a piece of page background according to the same position and connect it with the bottom of the page;
 * [fade] is the gradient from transparent to page background, used as a transparency mask when there is a background image.
 */
fun Modifier.pageBackground(color: Color, fade: Brush? = null): Modifier = composed {
    val backdrop = LocalSkinBackdrop.current
    if (backdrop == null || color != UltronProTheme.colors.bg) return@composed if (fade != null) background(fade) else background(color)
    var origin by remember { mutableStateOf(Offset.Zero) }
    val placed = onGloballyPositioned { origin = it.positionInRoot() }
    if (fade == null) {
        placed.drawBehind { backdrop.draw(this, origin) }
    } else {
        // I'll draw the background and then make it a gradual transparency: it's transparent, it's a real thing
        placed.graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
            .drawBehind {
                backdrop.draw(this, origin)
                drawRect(fade, blendMode = BlendMode.DstIn)
            }
    }
}

/** The bottom of the card: frosted glass when there is a glass source and is not a simple list, otherwise white background + black 5% stroke + very light shadow (only stroke in dark colors). */
fun Modifier.cardSurface(colors: UltronProColors, shape: Shape = UltronProShapes.Card): Modifier = composed {
    val haze = LocalGlassHaze.current
    if (haze != null && !LocalPlainList.current) {
        (if (colors.cardShadow.alpha > 0f) {
            Modifier.shadow(6.dp, shape, clip = false, ambientColor = colors.cardShadow.copy(alpha = 0.45f), spotColor = colors.cardShadow.copy(alpha = 0.16f))
        } else Modifier)
            .glassSurface(haze, colors, GlassPanelMaterial, shape)
    } else {
        this
            .shadow(6.dp, shape, clip = false, ambientColor = colors.cardShadow.copy(alpha = 0.45f), spotColor = colors.cardShadow.copy(alpha = 0.16f))
            .background(colors.surface, shape)
            .border(0.5.dp, colors.edge, shape)
    }
}

/** Shadow of suspended elements (input fields, buttons floating on content). */
fun Modifier.floatShadow(colors: UltronProColors, shape: Shape): Modifier =
    shadow(14.dp, shape, clip = false, ambientColor = colors.floatShadow.copy(alpha = 0.3f), spotColor = colors.floatShadow.copy(alpha = 0.35f))

/** A card, the content is cut in the rounded corners (the row press effect does not leave the corners). Vitrification is determined by [cardSurface]. */
@Composable
fun UltronProCard(modifier: Modifier = Modifier, shape: Shape = if (LocalPlainList.current) PlainCardShape else UltronProShapes.Card, content: @Composable ColumnScope.() -> Unit) {
    Column(modifier.fillMaxWidth().cardSurface(UltronProTheme.colors, shape).clip(shape), content = content)
}

/**
 * Grouped cards: a group of [ListRow]. The following comes with 8dp spacing, combined with the [GroupLabel] of the next group (upper 6, font height 18, lower 8), the distance between the two cards is 40.
 * The dividing line between lines is drawn by the line itself, starting from the text.
 * [note] When it is not empty, a note strip is embedded at the bottom of the card, integrating it with the rounded corners and strokes of the card.
 */
@Composable
fun GroupCard(
    modifier: Modifier = Modifier,
    note: String? = null,
    noteColor: Color = Color.Unspecified,
    content: @Composable ColumnScope.() -> Unit,
) {
    if (!LocalPlainList.current) {
        UltronProCard(modifier.padding(bottom = 8.dp)) {
            content()
            if (!note.isNullOrBlank()) AttachedCardNote(note, noteColor)
        }
        return
    }
    // Brief list:Lines(ListRow / RadioRow)"and the instructions are received. CardNotes,and GroupCard Your own. note We'll paint together at the bottom of the card.
    // The lines are delivered in the SideEffect, and the frame was not here when it was put together: the footnotes were put together when the measurements were made, the first frame was in, and the card was not going to grow any higher.
    val notes = remember { CardNotes() }
    UltronProCard(modifier.padding(bottom = 8.dp)) {
        CompositionLocalProvider(LocalCardNotes provides notes) {
            content()
        }
        ComposedAfterRows {
            val rowNote = notes.footnote()?.takeIf { it.isNotBlank() }
            val cardNote = note?.takeIf { it.isNotBlank() }
            when {
                rowNote != null && cardNote != null && rowNote != cardNote -> {
                    AttachedCardNote(rowNote)
                    AttachedCardNote(cardNote, noteColor)
                }
                cardNote != null -> AttachedCardNote(cardNote, noteColor)
                rowNote != null -> AttachedCardNote(rowNote)
            }
        }
    }
}

/**
 * Combine [content] only when measuring: At this time, all the things handed to [CardNotes] in SideEffect in the previous rows of the same frame have arrived.
 * The content of the card determined by what is handed in from each row is combined here. The first frame is what it will look like.
 */
@Composable
private fun ComposedAfterRows(content: @Composable ColumnScope.() -> Unit) {
    androidx.compose.ui.layout.SubcomposeLayout(Modifier.fillMaxWidth()) { constraints ->
        val p = subcompose(Unit) { Column(Modifier.fillMaxWidth(), content = content) }.single().measure(constraints)
        layout(p.width, p.height) { p.place(0, 0) }
    }
}

@Composable
private fun AttachedCardNote(note: String, color: Color = Color.Unspecified) {
    val c = UltronProTheme.colors
    Box(Modifier.fillMaxWidth().height(0.5.dp).background(c.hair))
    Box(
        Modifier.fillMaxWidth()
            .background(c.fill)
            .padding(horizontal = 16.dp, vertical = 10.dp),
    ) {
        Text(note, style = UltronProType.Hint, color = color.takeOrElse { c.ink3 })
    }
}

/**
 * Instructions and icons handed in for each row in a card. The lines are intersected in SideEffect, but they are not yet complete when combined in the same frame:
 * The things defined by them (footnotes and the entire set of icons) are only read when measuring and drawing (see [ComposedAfterRows] for footnotes and [rememberCardIcon] for icons),
 * Do not read in combination, otherwise the first frame will be the same as when it is not connected, and it will change in the next frame (the icon flashes, the card suddenly grows taller).
 */
class CardNotes {
    internal class Note(val title: String, val text: String, val selected: Boolean?)
    internal val items = androidx.compose.runtime.mutableStateMapOf<Any, Note>()
    /** The icon for each row (no icon mark null). */
    internal val icons = androidx.compose.runtime.mutableStateMapOf<Any, Any?>()

    /** The same icon appears more than three times in the same group, or there are lines with or without icons, and the entire group does not show icons: icons only appear when they help you distinguish between them. */
    internal val hideIcons: Boolean
        get() {
            val all = icons.values.toList()
            if (all.size < 2) return false
            val shown = all.filterNotNull()
            return shown.isNotEmpty() && (shown.size < all.size || shown.groupingBy { it }.eachCount().values.any { it >= 3 })
        }

    /** The single group will say only the selected item; only one will say so; and many are listed by row under the heading: description. */
    internal fun footnote(): String? {
        val all = items.values.toList()
        if (all.isEmpty()) return null
        all.firstOrNull { it.selected == true }?.let { return it.text }
        if (all.any { it.selected != null }) return null
        if (all.size == 1) return all[0].text
        return all.joinToString("\n") { "${it.title}:${it.text}" }
    }
}

val LocalCardNotes = androidx.compose.runtime.staticCompositionLocalOf<CardNotes?> { null }

/** Pass the description of this row to the card where it is located; if it is not in the card of the simple list, it returns false and the row itself displays it. */
@Composable
internal fun rememberCardNote(title: String, note: String?, selected: Boolean? = null): Boolean {
    val sink = LocalCardNotes.current ?: return false
    if (note.isNullOrEmpty()) return true
    val key = remember { Any() }
    androidx.compose.runtime.DisposableEffect(sink, key) { onDispose { sink.items.remove(key) } }
    androidx.compose.runtime.SideEffect { sink.items[key] = CardNotes.Note(title, note, selected) }
    return true
}

/** Status card: circular icon on the left, title and description on the right. Used for the overall status at the top of the page; use hero refraction glass for non-minimalist lists. */
@Composable
fun StateCard(
    icon: ImageVector,
    title: String,
    subtitle: String? = null,
    tone: TileTone = TileTone.Neutral,
    modifier: Modifier = Modifier,
    trailing: @Composable RowScope.() -> Unit = {},
) {
    val c = UltronProTheme.colors
    val plain = LocalPlainList.current
    val shape = if (plain) PlainCardShape else UltronProShapes.Card
    val content: @Composable ColumnScope.() -> Unit = {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            val (bg, fg) = tone.colors(c)
            if (plain) {
                // Short list: no background; normal state is in the body colour, only colour is in the colour you have to handle
                val tint = if (tone == TileTone.Neutral || tone == TileTone.Ok) c.ink else fg
                Icon(icon, null, Modifier.size(22.dp), tint = tint)
            } else Box(Modifier.size(36.dp).background(bg, CircleShape), contentAlignment = Alignment.Center) {
                Icon(icon, null, Modifier.size(20.dp), tint = fg)
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(title, style = UltronProType.BodyStrong, color = c.ink)
                if (!subtitle.isNullOrEmpty()) Text(subtitle, style = UltronProType.Caption, color = c.ink3)
            }
            trailing()
        }
    }
    if (plain) {
        UltronProCard(modifier.padding(bottom = 12.dp), shape = shape, content = content)
    } else {
        UltronProGlass(
            shape = shape,
            material = GlassHeroMaterial,
            modifier = modifier.padding(bottom = 12.dp).fillMaxWidth(),
        ) {
            Column(Modifier.fillMaxWidth(), content = content)
        }
    }
}

/** Description at the top of the page: a line of gray text, the same as the footer description, without additional background colors, icons, and vertical bars. */
@Composable
fun PageIntro(
    text: String,
    modifier: Modifier = Modifier,
) {
    Text(
        text,
        modifier.fillMaxWidth().padding(start = 4.dp, end = 4.dp, bottom = 12.dp),
        style = UltronProType.Caption,
        color = UltronProTheme.colors.ink3,
    )
}

/**
 * Status banner: light background + icon + a paragraph of text, the default is a red background error message (save failure, load failure).
 * Replace [tone] with [TileTone.Warn] / [TileTone.Ok] to remind and complete. The text can be in multiple lines, and the icon is aligned with the first line.
 * Screen Reader will read it when it appears. It does not have its own margins, and is added by the caller when placed on the page (usually `padding(bottom = 12.dp)`).
 */
@Composable
fun NoticeBanner(
    text: String,
    modifier: Modifier = Modifier,
    tone: TileTone = TileTone.Bad,
    icon: ImageVector = if (tone == TileTone.Ok) UltronProIcons.Check else UltronProIcons.Exclaim,
) {
    val (bg, fg) = tone.colors(UltronProTheme.colors)
    val shape = if (LocalPlainList.current) PlainCardShape else UltronProShapes.Card
    Row(
        modifier
            .fillMaxWidth()
            .clip(shape)
            .background(bg, shape)
            .padding(horizontal = 14.dp, vertical = 12.dp)
            .semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(icon, null, Modifier.padding(top = 1.dp).size(16.dp), tint = fg)
        Text(text, Modifier.weight(1f), style = UltronProType.Caption, color = fg)
    }
}

// ---------- Suspended Glass ----------

/** Can do background blur (RenderEffect is available since Android 12); when it cannot, the glass will return to the opaque card bottom. */
val GlassBlurSupported: Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

/** The picture of the layer of content behind the glass: the content is drawn in with [glassSource], and [GlassBar] blurs it and puts it under itself. */
@Stable
class GlassBackdrop internal constructor(internal val layer: GraphicsLayer) {
    internal var origin by mutableStateOf(Offset.Zero)
}

/** If blur is not supported, it is null, and [GlassBar] uses an opaque background. */
@Composable
fun rememberGlassBackdrop(): GlassBackdrop? {
    if (!GlassBlurSupported) return null
    val layer = rememberGraphicsLayer()
    return remember(layer) { GlassBackdrop(layer) }
}

/** Mark this content as the background of the glass. The glass itself cannot be inside this content. */
fun Modifier.glassSource(backdrop: GlassBackdrop?): Modifier =
    if (backdrop == null) this
    else onGloballyPositioned { backdrop.origin = it.positionInRoot() }
        .drawWithContent {
            backdrop.layer.record { this@drawWithContent.drawContent() }
            drawLayer(backdrop.layer)
        }

/**
 * Glass input field shell: Haze background blur + specular highlight edge + floating shadow, height at least 52.
 * Return to opaque bottom when [haze] is null (no glass source, or system < Android 12).
 */
@Composable
fun GlassBar(
    modifier: Modifier = Modifier,
    haze: HazeState? = null,
    shape: Shape = UltronProShapes.Composer,
    content: @Composable RowScope.() -> Unit,
) {
    UltronProGlass(shape = shape, material = GlassBarMaterial, modifier = modifier, haze = haze) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = UltronProSize.Composer).padding(6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            content = content,
        )
    }
}

/**
 * A small piece of suspended frosted glass: background blur + specular highlight edge + floating shadow, the size depends on the content (for the menu/title/new button on the top bar).
 * Return to opaque bottom when [haze] is null (no glass source, or system < Android 12).
 */
@Composable
fun GlassSurface(
    modifier: Modifier = Modifier,
    haze: HazeState? = null,
    shape: Shape = UltronProShapes.Pill,
    content: @Composable BoxScope.() -> Unit,
) {
    UltronProGlass(shape = shape, material = GlassSurfaceMaterial, modifier = modifier, haze = haze, content = content)
}

/** The simple list style is on: the groups are pure white cards with large rounded corners, the icons are not placed at the bottom, and the status capsule is written in gray. */
val LocalPlainList = androidx.compose.runtime.staticCompositionLocalOf { false }

/** Rounded corners for grouped cards in a simple list. */
val PlainCardShape = androidx.compose.foundation.shape.RoundedCornerShape(22.dp)

/** List pages such as Settings and AI Phone: Change to simple list colors and styles. */
@Composable
fun PlainListTheme(content: @Composable () -> Unit) {
    val base = UltronProTheme.colors
    val colors = androidx.compose.runtime.remember(base) { base.forPlainList() }
    androidx.compose.runtime.CompositionLocalProvider(
        com.wangzan101.ultronpro.ui.theme.LocalUltronProColors provides colors,
        LocalPlainList provides true,
        content = content,
    )
}

/**
 * Turning over the icon for this line, returns the "in the group to keep the icon." The group has to wait for the rows to be handed over
 * The returned function is only called when measuring and drawing; when called in a combination, it will be drawn first, and then the whole group will be collapsed in the next frame.
 */
@Composable
internal fun rememberCardIcon(icon: androidx.compose.ui.graphics.vector.ImageVector?): () -> Boolean {
    val sink = LocalCardNotes.current ?: return AlwaysShowIcon
    val key = remember { Any() }
    androidx.compose.runtime.DisposableEffect(sink, key) { onDispose { sink.icons.remove(key) } }
    androidx.compose.runtime.SideEffect { sink.icons[key] = icon }
    return remember(sink) { { !sink.hideIcons } }
}

internal val AlwaysShowIcon: () -> Boolean = { true }
