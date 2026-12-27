package com.wangzan101.ultronpro.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.wangzan101.ultronpro.R
import com.wangzan101.ultronpro.ui.theme.UltronProIcons
import com.wangzan101.ultronpro.ui.theme.UltronProMotion
import com.wangzan101.ultronpro.ui.theme.UltronProShapes
import com.wangzan101.ultronpro.ui.theme.UltronProTheme
import com.wangzan101.ultronpro.ui.theme.UltronProType
import kotlinx.coroutines.launch

/** An item in the backup chain: [name] is the model name (displayed in equal width), [detail] is which company/service it belongs to; [missing] fades when set to true. */
data class FallbackChainItem(val name: String, val detail: String = "", val missing: Boolean = false)

/**
 * "Main Model ➔ Redundancy 1 ➔ Redundancy 2 ..." This collapsible card: the redundancy chain for the dialogue model is shared with the voice redundant chain.
 * Click a line to change the model, move the right side up/down/remove (tap and press area 48dp). When reading the screen on the row, these three actions are available; Confirm removal first.
 * The test tags are '[tagPrefix]-<Position>', ['-up', '-down', '-remove'], and the final "add" is '[tagPrefix]-<Chain length>'.
 *
 * @param title Card title (usually `model_fallback_chain_title` overlaid with the character's name).
 * @param removeBody confirms the body to be removed, with the parameter being the name of the model to be removed.
 * @param Footer expands with instructions below the card when redundant is available.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun FallbackChainCard(
    title: String,
    primary: FallbackChainItem?,
    fallbacks: List<FallbackChainItem>,
    max: Int,
    tagPrefix: String,
    icon: ImageVector,
    removeBody: @Composable (model: String) -> String,
    footer: String,
    onPick: (slot: Int) -> Unit,
    onRemove: (slot: Int) -> Unit,
    onMove: (from: Int, to: Int) -> Unit,
) {
    val hasAny = fallbacks.isNotEmpty()
    var expanded by rememberSaveable(tagPrefix) { mutableStateOf(false) }
    var removingSlot by rememberSaveable(tagPrefix) { mutableStateOf<Int?>(null) }
    val c = UltronProTheme.colors
    val reduce = UltronProTheme.reduceMotion
    val requester = remember { BringIntoViewRequester() }
    var cardSize by remember { mutableStateOf(IntSize.Zero) }
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()

    GroupCard(
        Modifier
            .onSizeChanged { cardSize = it }
            .bringIntoViewRequester(requester),
        note = if (hasAny && expanded) footer else null,
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .clickable(
                    role = Role.Button,
                    onClick = {
                        val willExpand = !expanded
                        expanded = willExpand
                        if (willExpand) {
                            scope.launch {
                                requester.bringExpandedIntoView({ cardSize }, density, reduce)
                            }
                        }
                    },
                )
                .testTag("$tagPrefix-header")
                .padding(horizontal = 16.dp, vertical = 13.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Box(
                Modifier
                    .size(36.dp)
                    .background(if (hasAny) c.accent.copy(alpha = 0.12f) else c.neutralSoft, UltronProShapes.Tile),
                contentAlignment = Alignment.Center,
            ) {
                Icon(icon, contentDescription = null, tint = if (hasAny) c.accent else c.ink3, modifier = Modifier.size(18.dp))
            }
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        title,
                        style = UltronProType.BodyStrong,
                        color = c.ink,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (hasAny) {
                        Box(
                            Modifier
                                .background(c.accent.copy(alpha = 0.12f), UltronProShapes.Pill)
                                .padding(horizontal = 7.dp, vertical = 2.dp),
                        ) {
                            Text(
                                stringResource(R.string.model_fallback_active_count, fallbacks.size),
                                style = UltronProType.Micro.copy(fontWeight = FontWeight.SemiBold),
                                color = c.accent,
                                maxLines = 1,
                            )
                        }
                    }
                }
                val previewText = when {
                    expanded -> stringResource(R.string.model_fallback_collapse_hint)
                    hasAny -> {
                        val head = primary?.name?.substringAfterLast('/') ?: stringResource(R.string.model_fallback_primary_badge)
                        (listOf(head) + fallbacks.map { it.name.substringAfterLast('/') }).joinToString(" ➔ ")
                    }
                    else -> stringResource(R.string.model_fallback_empty_preview)
                }
                Text(
                    previewText,
                    Modifier.padding(top = 2.dp),
                    style = UltronProType.Caption,
                    color = c.ink3,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            val chevronAngle by animateFloatAsState(if (expanded) -90f else 90f, UltronProMotion.switch(reduce), label = "fallback-chevron")
            val pillBg by animateColorAsState(if (expanded) c.accentSoft else c.fill, UltronProMotion.switch(reduce), label = "fallback-pill-bg")
            val pillTint by animateColorAsState(if (expanded) c.accent else c.ink3, UltronProMotion.switch(reduce), label = "fallback-pill-fg")
            Box(
                Modifier
                    .size(26.dp)
                    .background(pillBg, CircleShape)
                    .border(0.5.dp, c.edge, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    UltronProIcons.Chevron,
                    contentDescription = stringResource(if (expanded) R.string.collapse else R.string.expand),
                    tint = pillTint,
                    modifier = Modifier
                        .size(13.dp)
                        .rotate(chevronAngle),
                )
            }
        }

        AnimatedVisibility(
            visible = expanded,
            enter = if (reduce) EnterTransition.None else expandVertically(tween(UltronProMotion.PAGE_MS, easing = UltronProMotion.Decelerate)) + fadeIn(tween(UltronProMotion.SWITCH_MS, easing = UltronProMotion.Decelerate)),
            exit = if (reduce) ExitTransition.None else shrinkVertically(tween(UltronProMotion.PAGE_MS, easing = UltronProMotion.Decelerate)) + fadeOut(tween(UltronProMotion.SWITCH_MS, easing = UltronProMotion.Decelerate)),
        ) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp)
                    .padding(bottom = 12.dp)
                    .background(c.fill, UltronProShapes.Card)
                    .border(0.5.dp, c.edge, UltronProShapes.Card)
                    .clip(UltronProShapes.Card),
            ) {
                if (primary != null) {
                    ChainRow(
                        number = 1,
                        badge = stringResource(R.string.model_fallback_primary_badge),
                        badgeAccent = true,
                        item = primary,
                        Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 11.dp),
                    )
                }

                fallbacks.forEachIndexed { slot, item ->
                    Hairline(start = 14.dp)
                    val canUp = slot > 0
                    val canDown = slot < fallbacks.lastIndex
                    val moveUp = stringResource(R.string.model_fallback_move_up)
                    val moveDown = stringResource(R.string.model_fallback_move_down)
                    val remove = stringResource(R.string.model_fallback_remove_desc)
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clickable { onPick(slot) }
                            // Screen Reading: On this line, you can move up, down, or remove without having to find the small buttons on the right one by one
                            .semantics {
                                customActions = listOfNotNull(
                                    CustomAccessibilityAction(moveUp) { onMove(slot, slot - 1); true }.takeIf { canUp },
                                    CustomAccessibilityAction(moveDown) { onMove(slot, slot + 1); true }.takeIf { canDown },
                                    CustomAccessibilityAction(remove) { removingSlot = slot; true },
                                )
                            }
                            .testTag("$tagPrefix-$slot")
                            .padding(start = 14.dp, end = 2.dp, top = 4.dp, bottom = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        ChainRow(
                            number = slot + 2,
                            badge = stringResource(R.string.model_fallback_backup_badge, slot + 1),
                            badgeAccent = false,
                            item = item,
                            Modifier.weight(1f).padding(vertical = 7.dp),
                        )
                        Row {
                            // With only one backup option, there is nowhere to move, so it doesn't take up space
                            if (fallbacks.size > 1) {
                                ChainIconButton(
                                    UltronProIcons.Up, stringResource(R.string.model_fallback_move_up_desc, slot + 1), canUp,
                                    Modifier.testTag("$tagPrefix-$slot-up"),
                                ) { onMove(slot, slot - 1) }
                                ChainIconButton(
                                    UltronProIcons.Down, stringResource(R.string.model_fallback_move_down_desc, slot + 1), canDown,
                                    Modifier.testTag("$tagPrefix-$slot-down"),
                                ) { onMove(slot, slot + 1) }
                            }
                            ChainIconButton(UltronProIcons.Close, remove, true, Modifier.testTag("$tagPrefix-$slot-remove")) {
                                removingSlot = slot
                            }
                        }
                    }
                }

                if (fallbacks.size < max) {
                    Hairline(start = 14.dp)
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clickable { onPick(fallbacks.size) }
                            .testTag("$tagPrefix-${fallbacks.size}")
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Box(
                            Modifier
                                .size(28.dp)
                                .background(c.accent.copy(alpha = 0.08f), UltronProShapes.Tile),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(UltronProIcons.Plus, contentDescription = null, tint = c.accent, modifier = Modifier.size(15.dp))
                        }
                        Text(
                            if (fallbacks.isEmpty()) stringResource(R.string.model_fallback_add_first)
                            else stringResource(R.string.model_fallback_add_another, fallbacks.size + 1, max),
                            style = UltronProType.BodyStrong,
                            color = c.accent,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }

    val pendingRemoveSlot = removingSlot
    if (pendingRemoveSlot != null && pendingRemoveSlot in fallbacks.indices) {
        UltronProDialog(
            onDismissRequest = { removingSlot = null },
            title = { Text(stringResource(R.string.model_fallback_remove_title)) },
            text = { Text(removeBody(fallbacks[pendingRemoveSlot].name)) },
            confirmButton = {
                TextButton(onClick = {
                    removingSlot = null
                    onRemove(pendingRemoveSlot)
                }) {
                    Text(stringResource(R.string.model_fallback_remove_confirm), color = c.bad)
                }
            },
            dismissButton = {
                TextButton(onClick = { removingSlot = null }) { Text(stringResource(R.string.cancel)) }
            },
        )
    }
}

/** Left half of a line: serial number block + "Master/Backup #n" + model name + source. */
@Composable
private fun ChainRow(number: Int, badge: String, badgeAccent: Boolean, item: FallbackChainItem, modifier: Modifier) {
    val c = UltronProTheme.colors
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(
            Modifier
                .size(28.dp)
                .background(if (badgeAccent) c.accent.copy(alpha = 0.14f) else c.surface, UltronProShapes.Tile),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                "$number",
                style = UltronProType.Caption.copy(fontWeight = FontWeight.Bold),
                color = if (badgeAccent) c.accent else c.ink2,
            )
        }
        Column(Modifier.weight(1f)) {
            Text(badge, style = UltronProType.Hint, color = if (badgeAccent) c.accent else c.ink3, maxLines = 1)
            Text(
                item.name,
                Modifier.padding(top = 1.dp),
                style = UltronProType.BodyStrong,
                fontFamily = FontFamily.Monospace,
                color = if (item.missing) c.ink3 else c.ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (item.detail.isNotEmpty()) {
                Text(
                    item.detail,
                    Modifier.padding(top = 1.dp),
                    style = UltronProType.Caption,
                    color = c.ink2,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/** Icon button on the right side of the backup line: Tap area 48dp, icon 16dp; When not in use, it fades and cannot be tapped. */
@Composable
private fun ChainIconButton(
    icon: ImageVector,
    description: String,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val c = UltronProTheme.colors
    Box(
        modifier
            .size(48.dp)
            .clip(UltronProShapes.Pill)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            icon,
            contentDescription = description,
            tint = if (enabled) c.ink3 else c.ink3.copy(alpha = 0.35f),
            modifier = Modifier.size(16.dp),
        )
    }
}
