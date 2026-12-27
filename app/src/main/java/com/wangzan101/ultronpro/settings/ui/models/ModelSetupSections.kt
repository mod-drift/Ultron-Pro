package com.wangzan101.ultronpro.settings.ui.models

import com.wangzan101.ultronpro.R
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.wangzan101.ultronpro.core.model.ModelRole
import com.wangzan101.ultronpro.settings.ModelContextSettings
import com.wangzan101.ultronpro.settings.RoleChoice
import com.wangzan101.ultronpro.settings.VoiceChoice
import com.wangzan101.ultronpro.ui.components.FooterNote
import com.wangzan101.ultronpro.ui.components.GroupCard
import com.wangzan101.ultronpro.ui.components.Hairline
import com.wangzan101.ultronpro.ui.components.GroupLabel
import com.wangzan101.ultronpro.ui.components.ListRow
import com.wangzan101.ultronpro.ui.components.RowChevron
import com.wangzan101.ultronpro.ui.components.RowValue
import com.wangzan101.ultronpro.ui.components.TileTone
import com.wangzan101.ultronpro.ui.theme.UltronProIcons
import com.wangzan101.ultronpro.ui.theme.UltronProTheme
import com.wangzan101.ultronpro.ui.theme.UltronProType

/**
 * A set of service providers when getting started. No service providers yet: the "Add Service Provider" directory is directly here, click on one to enter their Key page;
 * After connecting: one line per company (specify what purpose the service is being done), add "Add Service Provider" (open the directory).
 */
@Composable
internal fun ProvidersSection(ui: ModelSetupUi, actions: ModelSetupActions) {
    val c = UltronProTheme.colors
    if (ui.providers.isEmpty()) {
        actions.directory?.let { VendorDirectoryContent(AddedVendors(ui.providers, null, null), VendorFilter.All, it) }
        return
    }
    GroupCard {
        ui.providers.forEachIndexed { i, p ->
            val line = if (ui.signedOut(p)) ModelsCopy.CHATGPT_SIGNED_OUT else ModelsCopy.providerLine(p, ui)
            // Models that are in use but failed, or skipped tests saved and are already in use: this line will prompt you as "Test not passed."
            val warning = ModelsCopy.UNVERIFIED.takeIf {
                ui.unverified(p).isNotEmpty() || (ui.untested(p) && ui.rolesOf(p).isNotEmpty())
            }
            ProviderRow(p, line, first = i == 0, warning = warning) { actions.openProvider(p.id) }
        }
        ListRow(
            UltronProIcons.Plus, ModelsCopy.ADD_PROVIDER, titleColor = c.ink, tone = TileTone.Accent,
            onClick = { actions.openDirectory(VendorFilter.Chat) }, modifier = Modifier.testTag("vendor-add"),
        )
    }
    ProbeNote(ui, actions)
    FooterNote(ModelsCopy.KEY_NOTE)
}

/** Instructions when saving service providers; If the recommended model fails and there is no master model, "select the main model" (try calling it first when selecting). */
@Composable
internal fun ProbeNote(ui: ModelSetupUi, actions: ModelSetupActions) {
    val c = UltronProTheme.colors
    // First time getting started: Once the service provider saves it, the spread form is put away, and the recommended model is still being test-called. Let me continue to mention it here
    if (ui.form.test == ListState.Running && !ui.formOpen && ui.providers.isNotEmpty()) {
        FooterNote(ModelSetupCopy.TESTING, Modifier.testTag("setup-probe-running"))
    }
    ui.probeNote?.let { FooterNote(it, Modifier.testTag("setup-probe-note"), color = c.warn) }
    // The model I just saved didn't pass at all: just select the main model (try calling it before choosing).
    if (ui.pickToProbe != null && !ui.roles.hasMain) {
        Text(
            ModelSetupCopy.PICK_MAIN,
            Modifier.padding(start = 16.dp, bottom = 12.dp).clickable { actions.pickRole(ModelRole.Main) }.testTag("setup-pick-main").padding(vertical = 4.dp),
            style = UltronProType.Label, color = c.ink,
        )
    }
}

/** Uses listed on the model page: master model, viewing model. The lightweight model works as usual without setting it (with the main model), and is stored in the "Advanced Settings." */
internal val PAGE_ROLES = listOf(ModelRole.Main, ModelRole.Vision)

/** Dialogue and sound models share a set of usage cards. Thinking intensity and context are adjusted in the "Advanced Settings" ([AdvancedModelsContent]). */
@Composable
internal fun RolesSection(ui: ModelSetupUi, onPick: (ModelRole) -> Unit,
    onVoice: (() -> Unit)? = null, voiceChoice: VoiceChoice? = null,
) {
    GroupCard {
        PAGE_ROLES.forEachIndexed { i, role ->
            RoleCard(ModelsCopy.roleIcon(role), ModelsCopy.roleLabel(role), ModelsCopy.roleLine(ui, role), first = i == 0, tag = "role-${role.name.lowercase()}") {
                onPick(role)
            }
        }
        if (onVoice != null) {
            RoleCard(
                ModelsCopy.VOICE_ICON, stringResource(R.string.role_voice), ModelsCopy.voiceLine(ui.providers, voiceChoice),
                tag = "role-voice", onClick = onVoice,
            )
        }
    }
}

/**
 * Model › Advanced Settings: All the fine-tuning methods you can use without setup are here—lightweight models, thinking intensity and context for each purpose, who to switch to when errors occur, and model decision-making.
 * Each item is still accessed on the same page or dialog box.
 */
@Composable
internal fun AdvancedModelsContent(ui: ModelSetupUi, actions: ModelSetupActions) {
    GroupLabel(stringResource(R.string.models_advanced_run))
    GroupCard {
        val light = ModelRole.Light
        RoleCard(ModelsCopy.roleIcon(light), ModelsCopy.roleLabel(light), ModelsCopy.roleLine(ui, light), first = true, tag = "role-light") {
            actions.pickRole(light)
        }
        for (role in ModelRole.entries) ReasoningRow(ui, role, first = false) { actions.setReasoningEffort(role, it) }
        for (role in ModelRole.entries) ModelContextRow(ui, role, first = false, actions.setModelContext)
    }
    GroupLabel(stringResource(R.string.models_advanced_failover))
    GroupCard {
        val anyFallback = ModelRole.entries.any { ui.roles.fallbacks(it).isNotEmpty() }
        ListRow(ModelsCopy.FALLBACK_ICON, stringResource(R.string.models_fallbacks), first = true, onClick = actions.openFallbacks,
            modifier = Modifier.testTag("models-fallbacks")) {
            RowValue(if (anyFallback) stringResource(R.string.state_on) else ModelsCopy.UNSET)
            RowChevron()
        }
        ListRow(UltronProIcons.Copy, ModelsCopy.GROUPS, onClick = actions.openGroups) { RowChevron() }
    }
    actions.openDecision?.let { openDecision ->
        GroupLabel(stringResource(R.string.settings_advanced_other))
        GroupCard {
            val context = androidx.compose.ui.platform.LocalContext.current
            val decision by remember { com.wangzan101.ultronpro.settings.DecisionSettings.get(context) }.state.collectAsState()
            ListRow(UltronProIcons.Route, stringResource(R.string.models_decision), first = true, onClick = openDecision,
                modifier = Modifier.testTag("models-decision")) {
                RowValue(stringResource(if (decision.enabled) R.string.state_on else R.string.state_turned_off))
                RowChevron()
            }
        }
    }
    FooterNote(stringResource(R.string.models_advanced_note))
}

/** On the model page, the "Web Search" line: on the right, write whether it is open or which company is used; The page itself is in the settings ([com.wangzan101.ultronpro.settings.ui.SettingsPage.WebSearch]). */
@Composable
internal fun WebSearchSection(onOpen: (() -> Unit)?) {
    if (onOpen == null) return
    val context = androidx.compose.ui.platform.LocalContext.current
    val config by androidx.compose.runtime.produceState<com.wangzan101.ultronpro.settings.WebSearchConfig?>(null) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            com.wangzan101.ultronpro.settings.WebSearchSettings.get(context).get()
        }
    }
    GroupLabel(stringResource(R.string.models_group_web))
    GroupCard {
        ListRow(UltronProIcons.Search, stringResource(R.string.web_search_title), first = true, onClick = onOpen,
            modifier = Modifier.testTag("models-web-search")) {
            config?.let { RowValue(com.wangzan101.ultronpro.settings.ui.WebSearchCopy.value(it)) }
            RowChevron()
        }
    }
}

/** Voice-to-text is set independently. */
@Composable
internal fun SpeechSection(ui: ModelSetupUi, onSpeech: (() -> Unit)?) {
    if (onSpeech == null) return
    GroupCard {
        ListRow(ModelsCopy.SPEECH_ICON, stringResource(R.string.role_speech), first = true, onClick = onSpeech) {
            RowValue(ModelsCopy.speechLine(ui).title)
            RowChevron()
        }
    }
}

/** "Generate" a set: one row each for image models and video models, with the right side showing which model is used; If not selected, it is "not set"; if selected but closed, it is "Closed." */
@Composable
internal fun GenerateSection(onImage: (() -> Unit)?, onVideo: (() -> Unit)?) {
    if (onImage == null && onVideo == null) return
    val context = androidx.compose.ui.platform.LocalContext.current
    GroupLabel(stringResource(R.string.models_group_generate))
    GroupCard {
        if (onImage != null) {
            val state by remember { com.wangzan101.ultronpro.settings.ImageModelSettings.get(context) }.state.collectAsState()
            ListRow(ModelsCopy.IMAGE_ICON, stringResource(R.string.role_image), first = true, onClick = onImage) {
                RowValue(ModelsCopy.mediaModelValue(state.choice?.model))
                RowChevron()
            }
        }
        if (onVideo != null) {
            val state by remember { com.wangzan101.ultronpro.settings.VideoSettings.get(context) }.state.collectAsState()
            ListRow(ModelsCopy.VIDEO_ICON, stringResource(R.string.role_video), first = onImage == null, onClick = onVideo) {
                RowValue(ModelsCopy.mediaModelValue(state.choice?.model))
                RowChevron()
            }
        }
    }
}

/** Unified Speech Model Directory Entry: Capabilities and protocols are declared here; The voice input, reading aloud, and call pages are only responsible for selecting and using preferences. */
@Composable
internal fun VoiceCatalogSection(onOpenVoiceCatalog: (() -> Unit)?) {
    if (onOpenVoiceCatalog == null) return
    GroupCard {
        ListRow(
            ModelsCopy.VOICE_ICON, stringResource(R.string.models_voice_catalog),
            first = true, onClick = onOpenVoiceCatalog,
        ) { RowChevron() }
    }
}
