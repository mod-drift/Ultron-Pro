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
 * At the bottom of the sidebar, there are two panes of glass: the search box and the new conversation, suspended above the conversation list. When scrolling through dialogues from below, they become blurred through the glass.
 * When searching ([searching]), the keyboard is at the bottom, and on the right, switch from "Settings" to "Cancel." The search box remains the same glass panel, no gray background.
 * If there is no search index ([canSearch] is false), only new conversations are left, aligned to the right.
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
            // The search box and the outer edge of the settings are as wide as the light gray background of the current conversation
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
            // Set at the bottom right: used the least, but habitually find it at the bottom
            SettingsButton(haze, dot = settingsDot, onClick = onSettings)
        }
    }
}

/** On the right side of the search status, click "Cancel": a glass capsule made of the same material as the search box, containing text. Click once to exit the search. */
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
 * A piece of glass: the content behind is blurred and brightened (from Android 12; Earlier systems did not have this blur, reverting to an almost opaque bottom).
 * When light, the glass has a bit of gray; otherwise, white glass on a white background is indistinguishable; A white highlight above it, a very thin dark edge below, and a layer of shadow below that makes it float.
 * Press down a bit to retract, release the rebound band.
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
            // Light color is white glass: unstained gray, separated from the white base by a ring of fine lines and two layers of light shadow; If the blur is bigger, the characters at the end will only have a soft color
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
                // A large, faint shadow gives a sense of airiness, a close-fitting shadow makes it float; Very light, and the bottom is not crushed with dust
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
                // A uniform light gray fine line is used to mark the boundary on a white background; Consistent with Glass.kt's light-colored glass outlines
                Modifier.border(0.5.dp, Color.Black.copy(alpha = 0.12f), shape)
            },
        )
}
