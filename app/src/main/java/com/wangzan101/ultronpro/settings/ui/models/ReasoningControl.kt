package com.wangzan101.ultronpro.settings.ui.models

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.wangzan101.ultronpro.R
import com.wangzan101.ultronpro.core.model.ModelRole
import com.wangzan101.ultronpro.settings.ReasoningOptions
import com.wangzan101.ultronpro.settings.RoleChoice
import com.wangzan101.ultronpro.ui.components.ListRow
import com.wangzan101.ultronpro.ui.components.RowValue
import com.wangzan101.ultronpro.ui.theme.UltronProIcons
import com.wangzan101.ultronpro.ui.components.UltronProDialog
import com.wangzan101.ultronpro.ui.components.RowChevron
import com.wangzan101.ultronpro.ui.components.RadioRow
import com.wangzan101.ultronpro.ui.theme.UltronProShapes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.ui.draw.clip
import com.wangzan101.ultronpro.ui.theme.UltronProTheme
import com.wangzan101.ultronpro.ui.theme.UltronProType

/** In advanced settings, the line for the intensity of thinking for a specific purpose: on the right, type the current level, then click to select it. Models that follow the main model's purpose and have no selectable gear do not appear in this line (see [hasReasoningAction]). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ReasoningRow(ui: ModelSetupUi, role: ModelRole, first: Boolean, onSelect: (String?) -> Unit) {
    if (!hasReasoningAction(ui, role)) return
    val cfg = ui.configFor(role) ?: return
    val listed = ui.providerOf(cfg)?.models?.firstOrNull { it.id == cfg.model }
    val options = ReasoningOptions.of(cfg, listed) ?: return
    val selected = ui.roles.reasoningEffort(role)
    var open by remember(role, cfg.providerId, cfg.model) { mutableStateOf(false) }
    ListRow(
        UltronProIcons.Route, stringResource(R.string.models_advanced_reasoning), ModelsCopy.roleName(role), first = first,
        onClick = { open = true }, modifier = Modifier.testTag("reasoning-${role.name.lowercase()}"),
    ) {
        RowValue(reasoningLabel(selected))
        RowChevron()
    }
    if (open) UltronProDialog(
        onDismissRequest = { open = false },
        title = { Text(stringResource(R.string.model_reasoning_title, ModelsCopy.roleName(role))) },
        text = {
            val c = UltronProTheme.colors
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                // Gear is a single selection set placed in a shallow bottom block; The small characters below explain the harvest
                Column(Modifier.fillMaxWidth().clip(UltronProShapes.Button).background(c.fill)) {
                    (listOf<String?>(null) + options.levels).forEachIndexed { i, effort ->
                        RadioRow(reasoningLabel(effort), selected == effort, {
                            onSelect(effort)
                            open = false
                        }, first = i == 0, modifier = Modifier.testTag("reasoning-option-${effort ?: "default"}"))
                    }
                }
                val notes = listOfNotNull(
                    stringResource(R.string.model_reasoning_note),
                    if (!options.fromProvider) stringResource(R.string.model_reasoning_unknown) else null,
                )
                if (selected != null && selected !in options.levels) Text(stringResource(R.string.model_reasoning_unavailable), style = UltronProType.Hint, color = c.warn)
                Text(notes.joinToString("\n"), style = UltronProType.Hint, color = c.ink3)
            }
        },
        confirmButton = { TextButton(onClick = { open = false }) { Text(stringResource(R.string.cancel)) } },
    )
}

internal fun hasReasoningAction(ui: ModelSetupUi, role: ModelRole): Boolean {
    if (ui.roles[role] == RoleChoice.SameAsMain) return false
    val cfg = ui.configFor(role) ?: return false
    val listed = ui.providerOf(cfg)?.models?.firstOrNull { it.id == cfg.model }
    val options = ReasoningOptions.of(cfg, listed) ?: return false
    return options.levels.isNotEmpty() || ui.roles.reasoningEffort(role) != null
}

@Composable
internal fun reasoningLabel(effort: String?): String = when (effort) {
    null -> stringResource(R.string.model_reasoning_default)
    "none" -> stringResource(R.string.model_reasoning_none)
    "minimal" -> stringResource(R.string.model_reasoning_minimal)
    "low" -> stringResource(R.string.model_reasoning_low)
    "medium" -> stringResource(R.string.model_reasoning_medium)
    "high" -> stringResource(R.string.model_reasoning_high)
    "xhigh" -> stringResource(R.string.model_reasoning_xhigh)
    "max" -> stringResource(R.string.model_reasoning_max)
    else -> effort
}
