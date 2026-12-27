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
 * Bottom of page: Clean near white (dark below nearly black), no gradient.
 * When a background image is set, the image is covered with a matching color mask (see [SkinBackdrop]), and the card and text remain unchanged.
 */
@Composable
fun PageBackground(modifier: Modifier = Modifier, content: @Composable BoxScope.() -> Unit) {
    val backdrop = rememberSkinBackdrop()
    val haze = LocalGlassHaze.current
    val glassBackdrop = rememberGlassBackdrop()
    val c = UltronProTheme.colors
    // Ambient light at the top: pure black and white extremely faint glow, adding a layer of light and dark to the solid color background; When no wallpaper is available, the painting is done on a solid color background,
    // When wallpaper is present, it covers the light spot without affecting the wallpaper's appearance.
    val glow = if (c.isDark) Color(0xFF1F1F26) else Color(0xFFE6E6EC)
    // Whether or not the image is the same structure: the image is read asynchronously, and changing the structure causes the entire page inside to rebuild or lose its state.
    // Draw a separate background layer below the content and record it as the haze source for the glass: the card/top bar is nearby to be pasted, and the subsequent content continues to follow its own haze source.
    // The same layer also records glassBackdrop, and the hero plane uses it for true refraction.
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
 * Page background color: Use this in the top bar, fade below the input bar, and other places that block scrolling.
 * If there is a background image and [color] is the page background color, draw a page background at the same spot to connect with the bottom of the page;
 * [fade] is a gradient from transparency to the page's background color, used as a transparency mask when there is a background image.
 */
fun Modifier.pageBackground(color: Color, fade: Brush? = null): Modifier = composed {
    val backdrop = LocalSkinBackdrop.current
    if (backdrop == null || color != UltronProTheme.colors.bg) return@composed if (fade != null) background(fade) else background(color)
    var origin by remember { mutableStateOf(Offset.Zero) }
    val placed = onGloballyPositioned { origin = it.positionInRoot() }
    if (fade == null) {
        placed.drawBehind { backdrop.draw(this, origin) }
    } else {
        // First, draw the background, then crop it with the gradient transparency: transparent top, solid bottom
        placed.graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
            .drawBehind {
                backdrop.draw(this, origin)
                drawRect(fade, blendMode = BlendMode.DstIn)
            }
    }
}

/** Card Background: If there is a glass source and the list is not minimalist, frosted glass is used; otherwise, white background + black 5% stroke + very light shadows (only strokes under dark colors). */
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

/** Shadows of floating elements (input bar, buttons floating over content). */
fun Modifier.floatShadow(colors: UltronProColors, shape: Shape): Modifier =
    shadow(14.dp, shape, clip = false, ambientColor = colors.floatShadow.copy(alpha = 0.3f), spotColor = colors.floatShadow.copy(alpha = 0.35f))

/** A card with content cut into rounded corners (the pressing effect of rows does not reveal corners). Vitrification is determined by [cardSurface]. */
@Composable
fun UltronProCard(modifier: Modifier = Modifier, shape: Shape = if (LocalPlainList.current) PlainCardShape else UltronProShapes.Card, content: @Composable ColumnScope.() -> Unit) {
    Column(modifier.fillMaxWidth().cardSurface(UltronProTheme.colors, shape).clip(shape), content = content)
}

/**
 * Grouping cards: one set [ListRow]. Below comes the 8dp spacing, which is combined with the next set of [GroupLabel] (top 6, font height 18, bottom 8), so the distance between the two cards is 40.
 * The line separator is drawn by the line itself, starting from the text.
 * [note] When not empty, an instruction strip is embedded at the bottom of the card, integrating with the card's rounded corners and strokes.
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
    // Minimalist list: The descriptions of each row (ListRow / RadioRow) are stored in CardNotes, and together with GroupCard's own notes, they are drawn at the bottom of the card.
    // Rows are passed in SideEffect. When combined, the frame hasn't arrived yet: the footnote is placed during measurement and then combined. The first frame is there, and the card won't grow taller in the next frame.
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
 * Combine [content] during measurement: at this point, all the items assigned to [CardNotes] in the SideEffect before the same frame have arrived.
 * The card content assigned according to the items submitted by each row is combined here; the first frame shows the finalized form.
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
 * Instructions and icons submitted from each line on a single card. All rows are intersected in SideEffect, but when the same frame is combined, they are not yet complete:
 * Items determined by them (footnotes, entire sets of icons to be kept or removed) are only read during measurement and drawing (footnotes see [ComposedAfterRows], icons see [[rememberCardIcon]),
 * Don't read it in the group; otherwise, the first frame will look like it if the card wasn't fully assembled, and the next frame will change (icon flashing once, card suddenly growing taller).
 */
class CardNotes {
    internal class Note(val title: String, val text: String, val selected: Boolean?)
    internal val items = androidx.compose.runtime.mutableStateMapOf<Any, Note>()
    /** Icons for each row (no null icon mark). */
    internal val icons = androidx.compose.runtime.mutableStateMapOf<Any, Any?>()

    /** The same icon appears more than three times in the same group, or some rows have icons and some don't. The whole group doesn't include icons: icons only appear when they help you distinguish them. */
    internal val hideIcons: Boolean
        get() {
            val all = icons.values.toList()
            if (all.size < 2) return false
            val shown = all.filterNotNull()
            return shown.isNotEmpty() && (shown.size < all.size || shown.groupingBy { it }.eachCount().values.any { it >= 3 })
        }

    /** Single choice group only says the selected item; If there's only one thing, just say it directly; Multiple items are listed line by line under "Title: Description." */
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

/** Give the description of this line to the card you are on; Returns false when not in a card in the simplified list, displayed by the row itself. */
@Composable
internal fun rememberCardNote(title: String, note: String?, selected: Boolean? = null): Boolean {
    val sink = LocalCardNotes.current ?: return false
    if (note.isNullOrEmpty()) return true
    val key = remember { Any() }
    androidx.compose.runtime.DisposableEffect(sink, key) { onDispose { sink.items.remove(key) } }
    androidx.compose.runtime.SideEffect { sink.items[key] = CardNotes.Note(title, note, selected) }
    return true
}

/** Status card: circular icon on the left, title and description on the right. Used for the overall state at the top of the page; Use hero to refract glass when not a minimalist list. */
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
                // Minimalist list: no rounded background; Normally, use body color; only the ones you need to handle will be colored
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

/** Instructions at the top of the page: a line of gray text, identical to the footer description, without adding background colors, icons, or vertical bars. */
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
 * Status banner: light background + icon + a piece of text, default to red background error prompts (save failed, load failed).
 * Replacing [tone] with [TileTone.Warn] / [TileTone.Ok] means reminder and completion. Text can be multi-line, with icons aligned to the first line.
 * When it appears, the screen reader will read it aloud. No built-in margins; when placed on a page, the caller adds it (usually `padding(bottom = 12.dp)`).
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

// ---------- Floating Glass ----------

/** Can create background blur (RenderEffect available on Android 12); If not, the glass will return to the opaque bottom of the card. */
val GlassBlurSupported: Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

/** The image of the content behind the glass: the content is drawn in with [glassSource], then [[[1] is blurred and placed under yourself. */
@Stable
class GlassBackdrop internal constructor(internal val layer: GraphicsLayer) {
    internal var origin by mutableStateOf(Offset.Zero)
}

/** If blur is not supported, it is null; [GlassBar] uses an opaque background. */
@Composable
fun rememberGlassBackdrop(): GlassBackdrop? {
    if (!GlassBlurSupported) return null
    val layer = rememberGraphicsLayer()
    return remember(layer) { GlassBackdrop(layer) }
}

/** Mark this piece as the glass background. The glass itself cannot be included in this section. */
fun Modifier.glassSource(backdrop: GlassBackdrop?): Modifier =
    if (backdrop == null) this
    else onGloballyPositioned { backdrop.origin = it.positionInRoot() }
        .drawWithContent {
            backdrop.layer.record { this@drawWithContent.drawContent() }
            drawLayer(backdrop.layer)
        }

/**
 * Glass input bar shell: Haze background blur + mirror highlight edge + floating shadow, height at least 52.
 * [haze] is null (no glass source or system < Android 12) when the background is opaque.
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
 * A small piece of floating frosted glass: background blur + mirror highlight + floating shadow, size depending on the content (for menu/title/new button in the top bar).
 * [haze] is null (no glass source or system < Android 12) when the background is opaque.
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

/** Minimalist list style is on: grouping is large rounded pure white cards, icons are not underneath, and status capsules are written in gray. */
val LocalPlainList = androidx.compose.runtime.staticCompositionLocalOf { false }

/** Rounded corners of grouped cards in the simplified list. */
val PlainCardShape = androidx.compose.foundation.shape.RoundedCornerShape(22.dp)

/** Settings and AI phone list pages: switch to a minimalist list with color schemes and styles. */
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
 * Submit the icon for this row, and it returns 'Whether the group allows drawing icons' or not. The group's choices ([CardNotes.hideIcons]) must wait until all rows have submitted their submissions,
 * The returned function is only called during measurement and plotting; When called in a group, it will be drawn first, then the whole set will be folded in the next frame.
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
