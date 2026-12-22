package com.wangzan101.ultronpro.chat.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.wangzan101.ultronpro.R
import com.wangzan101.ultronpro.ui.theme.UltronProTheme
import com.wangzan101.ultronpro.ui.theme.UltronProType
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.HazeStyle
import dev.chrisbanes.haze.HazeTint
import dev.chrisbanes.haze.hazeEffect

private val PillShape = RoundedCornerShape(percent = 50)

/**
 * The bottom bar of the sidebar: the search box and the new conversation are two pieces of glass, hanging above the conversation list. The conversation is blurred through the glass when it rolls down.
 * The keyboard is below when searching ([searching]), the right is replaced by the "set" instead of "cancelled" and the search box is the same glass, not the grey bottom.
 * When there is no search index ([canSearch] is false), only new conversations are left, right.
 */
@Composable
internal fun DrawerBottomBar(
    haze: HazeState,
    searching: Boolean,
    canSearch: Boolean,
    query: String,
    onQueryChange: (String) -> Unit,
    onFocusChange: (Boolean) -> Unit,
    onCancel: () -> Unit,
    settingsDot: Boolean,
    onSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier.fillMaxWidth()
            // Search box and settings are as wide as the current grey base for dialogue
            .padding(start = DrawerRowOuter, end = DrawerRowOuter, top = 8.dp, bottom = 12.dp)
            .testTag("drawer-bottom"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
    ) {
        if (canSearch) {
            val source = remember { MutableInteractionSource() }
            DrawerSearchField(
                query, onQueryChange,
                Modifier.weight(1f).glass(haze, PillShape, source),
                onFocusChange = onFocusChange,
                interactionSource = source,
            )
        }
        if (searching) {
            DrawerSearchCancel(haze, onCancel)
        } else {
            // Set it at the bottom right: the least used, but used to look at it at the bottom
            SettingsButton(haze, dot = settingsDot, onClick = onSettings)
        }
    }
}

/** Searching for "Closed" on the right: glass capsules with the same material as the search box, with words in it, and a click exiting search. */
@Composable
private fun DrawerSearchCancel(haze: HazeState, onClick: () -> Unit) {
    val c = UltronProTheme.colors
    val label = stringResource(R.string.cancel)
    val source = remember { MutableInteractionSource() }
    Box(
        Modifier.height(DrawerBottomHeight).glass(haze, PillShape, source)
            .clickable(source, indication = null, role = Role.Button, onClickLabel = label, onClick = onClick)
            .padding(horizontal = 18.dp)
            .testTag("drawer-search-cancel"),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, style = UltronProType.Body.copy(fontWeight = FontWeight.Medium), color = c.ink, maxLines = 1)
    }
}

/**
 * A piece of glass: the content behind is blurred and brightened (from Android 12; earlier systems do not have this blur and fall back to an almost opaque bottom).
 * When the color is light, the glass has a bit of gray, otherwise the white glass will not be able to distinguish the edges on a white background; there is a white highlight on the top, a very thin dark edge on the bottom, and a shadow on the bottom to make it float.
 * Press to shrink a little and release to rebound.
 */
@Composable
internal fun Modifier.glass(haze: HazeState, shape: Shape, interaction: InteractionSource): Modifier {
    val c = UltronProTheme.colors
    val dark = c.bg.luminance() < 0.5f
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) 0.955f else 1f, spring(dampingRatio = 0.5f, stiffness = 600f), label = "glass-press")
    val style = remember(c.bg, c.surface, dark) {
        HazeStyle(
            backgroundColor = c.bg,
            // Light is white glass: no ash, and white bottoms are separated by a line and two layers; a little bit more blurry, and the words rolling back are only a soft color
            tints = listOf(HazeTint(if (dark) c.surface.copy(alpha = 0.55f) else Color.White.copy(alpha = 0.78f))),
            blurRadius = 22.dp,
            noiseFactor = 0f,
            fallbackTint = HazeTint(if (dark) c.surface.copy(alpha = 0.94f) else Color.White.copy(alpha = 0.96f)),
        )
    }
    val glow = Color.White.copy(alpha = if (dark) 0.10f else 0.35f)
    return this
        .graphicsLayer {
            scaleX = scale
            scaleY = scale
        }
        .then(
            if (dark) {
                Modifier.shadow(14.dp, shape, ambientColor = Color.Black.copy(alpha = 0.5f), spotColor = Color.Black.copy(alpha = 0.6f))
            } else {
                // A layer of large, light shadow gives the air a sense of air, and a layer of small, close-fitting shadow makes it float; both are light, and the bottom is not weighed down.
                Modifier
                    .shadow(14.dp, shape, ambientColor = Color.Black.copy(alpha = 0.03f), spotColor = Color.Black.copy(alpha = 0.10f))
                    .shadow(2.dp, shape, ambientColor = Color.Black.copy(alpha = 0.05f), spotColor = Color.Black.copy(alpha = 0.10f))
            },
        )
        .clip(shape)
        .hazeEffect(haze, style)
        .drawBehind {
            drawRect(
                Brush.radialGradient(
                    listOf(glow, Color.Transparent),
                    center = Offset(size.width * 0.28f, -size.height * 0.1f),
                    radius = maxOf(size.width * 0.6f, size.height),
                ),
            )
        }
        .then(
            if (dark) {
                Modifier.border(
                    1.dp,
                    Brush.linearGradient(0f to Color.White.copy(alpha = 0.32f), 0.4f to Color.White.copy(alpha = 0.06f), 0.65f to Color.White.copy(alpha = 0.02f), 1f to Color.White.copy(alpha = 0.22f)),
                    shape,
                )
            } else {
                // A uniform circle of thin gray lines on a white background; consistent with the light-colored glass strokes of Glass.kt
                Modifier.border(0.5.dp, Color.Black.copy(alpha = 0.12f), shape)
            },
        )
}
