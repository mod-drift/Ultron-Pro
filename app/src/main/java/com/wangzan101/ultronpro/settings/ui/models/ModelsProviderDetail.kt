package com.wangzan101.ultronpro.settings.ui.models

import com.wangzan101.ultronpro.R
import com.wangzan101.ultronpro.i18n.tr
import androidx.compose.ui.res.stringResource
import com.wangzan101.ultronpro.ui.components.keepsKeyboard
import com.wangzan101.ultronpro.ui.components.KeyboardDismissArea
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import com.wangzan101.ultronpro.ui.components.UltronProDialog
import com.wangzan101.ultronpro.ui.components.UltronProTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.wangzan101.ultronpro.core.model.ApiKeyText
import com.wangzan101.ultronpro.core.model.ModelRole
import com.wangzan101.ultronpro.core.model.OpenAiServiceTier
import com.wangzan101.ultronpro.core.net.LocalHosts
import com.wangzan101.ultronpro.settings.BaseUrlUpdate
import com.wangzan101.ultronpro.settings.Provider
import com.wangzan101.ultronpro.settings.ProviderConfig
import com.wangzan101.ultronpro.settings.ProviderStore
import com.wangzan101.ultronpro.settings.canEditBaseUrl
import com.wangzan101.ultronpro.ui.components.BarIconButton
import com.wangzan101.ultronpro.ui.components.ButtonKind
import com.wangzan101.ultronpro.ui.components.ButtonSize
import com.wangzan101.ultronpro.ui.components.UltronProButton
import com.wangzan101.ultronpro.ui.components.FieldClearButton
import com.wangzan101.ultronpro.ui.components.FooterNote
import com.wangzan101.ultronpro.ui.components.GroupCard
import com.wangzan101.ultronpro.ui.components.GroupLabel
import com.wangzan101.ultronpro.ui.components.ListRow
import com.wangzan101.ultronpro.ui.components.RowChevron
import com.wangzan101.ultronpro.ui.components.RowValue
import com.wangzan101.ultronpro.ui.components.TileTone
import com.wangzan101.ultronpro.ui.components.ValueTone
import com.wangzan101.ultronpro.ui.theme.UltronProIcons
import com.wangzan101.ultronpro.ui.theme.UltronProShapes
import com.wangzan101.ultronpro.ui.theme.UltronProTheme
import com.wangzan101.ultronpro.ui.theme.UltronProType
import com.wangzan101.ultronpro.voice.model.VoiceModelRef

class ProviderDetailActions(
    val refresh: () -> Unit = {},
    val changeKey: (String) -> Unit = {},
    val addKey: (String) -> Unit = {},
    val removeKey: (String) -> Unit = {},
    /** This key company, which had been rejected by upstream, was re-entered into rotation. */
    val reactivateKeys: () -> Unit = {},
    val remove: () -> Unit = {},
    /**
     * Use one of the models from this house for a specific purpose (the one clicked in the "Use" panel), save it, and adjust the last parameter. The main model first tries calling it,
     * Progress and reasons are at [ModelSetupUi.manualPick].
     */
    val use: (ModelRole, String, () -> Unit) -> Unit = { _, _, _ -> },
    /** Clear the results of the last saved or trial call (when the "Use" panel is open). */
    val clearPick: () -> Unit = {},
    /** Users ask whether one of their models can be viewed ('used' as a switch in the panel). */
    val setVision: (String, Boolean) -> Unit = { _, _ -> },
    val setServiceTier: (String, OpenAiServiceTier?) -> Boolean = { _, _ -> false },
    val showAll: () -> Unit = {},
    /** Test the user-confirmed model. */
    val retestModel: (String) -> Unit = {},
    /** Reference to the voice model capability under this provider's name; Preview which voice models will be deleted before deletion. */
    val voiceUsage: (String) -> List<VoiceModelRef> = { emptyList() },
    /** Log in with your account with the service provider (ChatGPT, xAI, OpenRouter): log in again, log out, or open the other party's usage or account page. */
    val signIn: () -> Unit = {},
    val signOut: () -> Unit = {},
    val manageUsage: () -> Unit = {},
    /** Set this default model as the main model (the line in the account login details). */
    val useAsMain: () -> Unit = {},
    /** Change the note for this house; null means removing the note. */
    val rename: (String?) -> Unit = {},
    /** Change the interface address of this company on the spot. */
    val updateBaseUrl: (String) -> BaseUrlUpdate = { BaseUrlUpdate.Unchanged },
)

/**
 * Key area of the key pool: The title speaks according to the number of keys in the pool, with one line per key (if multiple, it can be removed individually), and the end is always marked "Add."
 * [keys] is the original key text in the pool, and [showKeys] is displayed in plaintext only when true.
 * [rejected] refers to Key: line suffixes that were rejected by upstream (401/403) and no longer participate in rotation this run, with the header line set to "Re-enabled."
 * The service provider details and decision model settings page (a few keys you fill in) are shared with it; When [onRemove], [[onAdd] is null, only the state is considered; add/delete cannot be added or deleted here
 * (Change the Key of the decision model in the input box above.)
 */
@Composable
internal fun KeyPoolSection(
    keys: List<String>, showKeys: Boolean,
    onToggleShow: () -> Unit, onRemove: ((String) -> Unit)?, onAdd: (() -> Unit)?,
    rejected: Set<String> = emptySet(), onReactivate: () -> Unit = {},
) {
    val c = UltronProTheme.colors
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        GroupLabel(KeyPoolCopy.sectionTitle(keys.size), Modifier.weight(1f))
        if (keys.isNotEmpty()) {
            Text(
                stringResource(if (showKeys) R.string.model_keys_hide else R.string.model_keys_show),
                color = c.ink,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier
                    .clickable(onClick = onToggleShow)
                    .padding(end = 4.dp, top = 8.dp, bottom = 4.dp)
                    .testTag("toggle-show-keys"),
            )
        }
        if (rejected.isNotEmpty()) {
            Text(
                stringResource(R.string.model_key_reactivate),
                color = c.ink,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier
                    .clickable(onClick = onReactivate)
                    .padding(end = 4.dp, top = 8.dp, bottom = 4.dp)
                    .testTag("reactivate-keys"),
            )
        }
    }
    GroupCard(note = KeyPoolCopy.footerNote(keys.size)) {
        if (keys.isEmpty()) {
            ListRow(
                null, stringResource(R.string.model_key_not_configured),
                subtitle = stringResource(R.string.model_key_not_configured_hint), first = true,
            ) { RowValue(stringResource(R.string.model_key_required), ValueTone.Bad) }
        } else {
            keys.forEachIndexed { i, k ->
                val displayKey = if (showKeys) k else when {
                    k.length > 14 -> "${k.take(8)}…${k.takeLast(4)}"
                    k.length > 8  -> "${k.take(4)}…${k.takeLast(4)}"
                    else          -> "••••••••"
                }
                ListRow(null, stringResource(R.string.model_key_number, i + 1), subtitle = displayKey, first = i == 0) {
                    if (k in rejected) RowValue(stringResource(R.string.model_key_rejected), ValueTone.Bad)
                    else RowValue(stringResource(R.string.model_key_active), ValueTone.Ok)
                    if (keys.size > 1 && onRemove != null) {
                        Text(
                            stringResource(R.string.model_key_remove),
                            color = c.bad,
                            style = UltronProType.Caption,
                            modifier = Modifier
                                .clickable { onRemove(k) }
                                .padding(start = 12.dp, top = 2.dp, bottom = 2.dp)
                                .testTag("remove-key-$i"),
                        )
                    }
                }
            }
        }
        if (onAdd != null) ListRow(
            icon = UltronProIcons.Plus,
            title = stringResource(R.string.model_key_add),
            subtitle = stringResource(if (keys.isEmpty()) R.string.model_key_add_first_hint else R.string.model_key_add_another_hint),
            first = keys.isEmpty(),
            onClick = onAdd,
        ) { RowChevron() }
    }
}

/**
 * One service provider: connections (status, interface, address, key can be replaced), several models (active ones first, up to [MODEL_PREVIEW] at most, others click "View All"), delete.
 * Click a model that pops up from the bottom as "Used." Page length is basically fixed, and no matter how many models there are, deletions won't be pushed too far.
 */
@Composable
fun ProviderDetailContent(ui: ModelSetupUi, p: Provider, actions: ProviderDetailActions, onBack: () -> Unit) {
    val c = UltronProTheme.colors
    var changingKey by remember { mutableStateOf(false) }
    var addingKey by remember { mutableStateOf(false) }
    var showKeys by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var confirmRetest by remember(p.id) { mutableStateOf<String?>(null) }
    var renaming by remember { mutableStateOf(false) }
    var editingUrl by remember(p.id) { mutableStateOf(false) }
    var using by remember { mutableStateOf<String?>(null) }
    val state = ui.listing[p.id]
    val list = ui.sortedOptions(p)
    Page(ModelsCopy.providerName(p), onBack) {
        // ── Connection status ──────────────────────────────────────────────
        if (p.kind == ProviderConfig.Kind.ChatGpt) {
            GroupLabel(ModelsCopy.CONNECTION)
            ChatGptConnection(ui, state, actions)
        } else if (p.kind == ProviderConfig.Kind.Xai || p.signIn == ProviderStore.OPENROUTER_SIGN_IN) {
            GroupLabel(ModelsCopy.CONNECTION)
            AccountConnection(ui, p, state, actions)
        } else {
            // Status pill + endpoint at a glance
            GroupLabel(ModelsCopy.CONNECTION)
            GroupCard {
                ListRow(null, ModelsCopy.STATUS, first = true) {
                    when (state) {
                        ListState.Running -> RowValue(ModelsCopy.LISTING)
                        is ListState.Failed -> RowValue(ModelsCopy.LIST_FAILED, ValueTone.Bad)
                        else -> RowValue(ModelsCopy.CONNECTED, ValueTone.Ok)
                    }
                }
                ListRow(
                    null, ModelsCopy.BASE_URL, onClick = if (p.canEditBaseUrl) ({ editingUrl = true }) else null,
                    modifier = Modifier.testTag("provider-base-url"),
                ) {
                    RowValue(ModelsCopy.shortUrl(p.baseUrl))
                    if (p.canEditBaseUrl) RowChevron()
                }
                ListRow(
                    null, stringResource(R.string.provider_nickname_label), onClick = { renaming = true },
                    modifier = Modifier.testTag("provider-nickname"),
                ) {
                    RowValue(p.nickname ?: ModelsCopy.UNSET)
                    RowChevron()
                }
            }
            if (editingUrl) {
                ProviderBaseUrlDialog(
                    current = p.baseUrl,
                    onDismiss = { editingUrl = false },
                    onSave = actions.updateBaseUrl,
                )
            }
            if (renaming) {
                ProviderRenameDialog(
                    current = p.nickname,
                    onDismiss = { renaming = false },
                    onConfirm = { nickname -> actions.rename(nickname); renaming = false },
                )
            }
            (state as? ListState.Failed)?.let { FooterNote(ModelSetupCopy.failed(it.message), color = c.bad) }

            KeyPoolSection(
                ui.providerKeyMap[p.id].orEmpty(), showKeys,
                onToggleShow = { showKeys = !showKeys },
                onRemove = actions.removeKey,
                onAdd = { addingKey = true },
                rejected = ui.rejectedProviderKeys[p.id].orEmpty(),
                onReactivate = actions.reactivateKeys,
            )
        }

        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            GroupLabel(ModelsCopy.MODELS, Modifier.weight(1f))
            BarIconButton(UltronProIcons.Refresh, ModelsCopy.REFRESH, actions.refresh, enabled = state != ListState.Running)
        }
        GroupCard(note = if (list.isNotEmpty()) ModelsCopy.MODELS_NOTE else null) {
            list.take(MODEL_PREVIEW).forEachIndexed { i, o ->
                ModelListRow(o, ui, p.id, first = i == 0) { using = o.id }
            }
            if (list.size > MODEL_PREVIEW) {
                ListRow(null, ModelsCopy.viewAll(list.size), titleColor = c.ink, onClick = actions.showAll) { RowChevron() }
            }
            ManualModel(p, state = null, first = list.isEmpty()) { using = it }
        }
        // Skip the test and save it directly: clearly state it hasn't been tested yet, don't say "this company doesn't provide a model list"—that statement doesn't hold up for it
        val untested = ui.untested(p)
        val unverified = ui.unverified(p)
        if (untested) {
            FooterNote(ModelsCopy.UNTESTED_NOTE, Modifier.testTag("provider-untested"), color = c.warn)
        } else if (unverified.isNotEmpty()) {
            FooterNote(ModelsCopy.unverifiedNote(unverified), Modifier.testTag("provider-unverified"), color = c.warn)
        }
        ui.usedChatModels(p).forEach { model ->
            val retest = ui.retest[p.id to model]
            UltronProButton(
                if (retest == ListState.Running) ModelSetupCopy.TESTING else tr(R.string.models_retest_model, model),
                { confirmRetest = model },
                Modifier.fillMaxWidth().padding(bottom = 8.dp).testTag("provider-retest-${model}"),
                kind = ButtonKind.Secondary, size = ButtonSize.Medium, enabled = retest != ListState.Running,
            )
            (retest as? ListState.Failed)?.let { FooterNote(it.message, Modifier.testTag("provider-retest-failed"), color = c.bad) }
        }
        when {
            // Skipping the test saved time without listing the model can't be used as evidence that "this company does not provide a list."
            p.models?.isEmpty() == true && !untested -> FooterNote(ModelsCopy.NO_LIST_NOTE)
            p.models == null && list.isEmpty() && state != ListState.Running -> FooterNote(ModelsCopy.NOT_LISTED)
        }

        GroupCard(Modifier.padding(top = 8.dp)) {
            ListRow(UltronProIcons.Trash, ModelsCopy.DELETE, titleColor = c.bad, tone = TileTone.Bad, first = true, onClick = { confirmDelete = true })
        }
    }

    confirmRetest?.let { model ->
        UltronProDialog(
            onDismissRequest = { confirmRetest = null },
            title = { Text(tr(R.string.models_retest_confirm_title)) },
            text = { Text(tr(R.string.models_retest_confirm_body, model, ModelsCopy.providerName(p))) },
            confirmButton = {
                TextButton(
                    { confirmRetest = null; actions.retestModel(model) },
                    modifier = Modifier.testTag("provider-confirm-retest"),
                ) { Text(ModelsCopy.RETEST) }
            },
            dismissButton = { TextButton({ confirmRetest = null }) { Text(ModelSetupCopy.CANCEL) } },
        )
    }

    using?.let { model -> UseAsSheet(ui, p, model, actions, onDismiss = { using = null }) }
    if (changingKey) {
        var key by remember { mutableStateOf("") }
        var notice by remember { mutableStateOf(ApiKeyText.Notice.None) }
        val blocked = notice == ApiKeyText.Notice.IllegalCharacters
        val parsedKeys = remember(key) { com.wangzan101.ultronpro.core.model.KeyPoolManager.shared.parseKeys(key) }
        UltronProDialog(
            onDismissRequest = { changingKey = false },
            title = { Text(ModelsCopy.CHANGE_KEY) },
            text = {
                KeyboardDismissArea {
                    Column(Modifier.fillMaxWidth()) {
                        Row(
                            Modifier.fillMaxWidth().keepsKeyboard().background(c.fill, UltronProShapes.Button)
                                .padding(start = 12.dp, end = 4.dp, top = 12.dp, bottom = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(Modifier.weight(1f)) {
                                if (key.isEmpty()) Text(ModelSetupCopy.KEY_POOL_HINT, style = UltronProType.Body, color = c.ink3)
                                BasicTextField(
                                    key,
                                    { raw ->
                                        val accepted = ApiKeyText.accept(raw)
                                        key = accepted.text
                                        notice = accepted.notice
                                    },
                                    Modifier.fillMaxWidth().testTag("new-key"), singleLine = false, maxLines = 4,
                                    textStyle = UltronProType.Body.copy(color = c.ink), cursorBrush = SolidColor(c.accent),
                                    visualTransformation = PasswordVisualTransformation(),
                                )
                            }
                            if (key.isNotEmpty()) {
                                FieldClearButton(
                                    stringResource(R.string.model_key_clear),
                                    {
                                        val cleared = ApiKeyText.accept("")
                                        key = cleared.text
                                        notice = cleared.notice
                                    },
                                    Modifier.testTag("new-key-clear"),
                                )
                            }
                        }
                        if (parsedKeys.size > 1) {
                            Text(
                                KeyPoolCopy.detectedChange(parsedKeys.size),
                                style = UltronProType.Caption,
                                color = c.ok,
                                modifier = Modifier.padding(top = 6.dp),
                            )
                        } else {
                            ApiKeyNoticeNote(notice, tag = "new-key-notice")
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val parsed = com.wangzan101.ultronpro.core.model.KeyPoolManager.shared.parseKeys(key.trim())
                        if (blocked || parsed.isEmpty() || !parsed.all { ApiKeyText.isHeaderLegal(it) }) return@TextButton
                        changingKey = false
                        actions.changeKey(key)
                    },
                    enabled = key.isNotBlank() && !blocked,
                ) { Text(ModelsCopy.SAVE) }
            },
            dismissButton = { TextButton({ changingKey = false }) { Text(ModelSetupCopy.CANCEL) } },
        )
    }
    if (addingKey) {
        var newKeyText by remember { mutableStateOf("") }
        var showAddKey by remember { mutableStateOf(false) }
        var notice by remember { mutableStateOf(ApiKeyText.Notice.None) }
        val blocked = notice == ApiKeyText.Notice.IllegalCharacters
        val parsedAdding = remember(newKeyText) { com.wangzan101.ultronpro.core.model.KeyPoolManager.shared.parseKeys(newKeyText) }
        UltronProDialog(
            onDismissRequest = { addingKey = false },
            title = {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.model_key_add), Modifier.weight(1f))
                    if (newKeyText.isNotEmpty()) {
                        Text(
                            stringResource(if (showAddKey) R.string.hide else R.string.show),
                            color = c.ink,
                            fontSize = 13.sp,
                            modifier = Modifier
                                .clickable { showAddKey = !showAddKey }
                                .padding(horizontal = 4.dp, vertical = 2.dp),
                        )
                    }
                }
            },
            text = {
                KeyboardDismissArea {
                    Column(Modifier.fillMaxWidth()) {
                        Text(
                            stringResource(R.string.model_key_add_note),
                            style = UltronProType.Caption, color = c.ink2,
                            modifier = Modifier.padding(bottom = 10.dp),
                        )
                        Box(
                            Modifier.fillMaxWidth().keepsKeyboard()
                                .background(c.fill, UltronProShapes.Button)
                                .padding(horizontal = 12.dp, vertical = 10.dp)
                        ) {
                            if (newKeyText.isEmpty()) {
                                Text(
                                    stringResource(R.string.model_key_hint),
                                    style = UltronProType.Body, color = c.ink3,
                                )
                            }
                            BasicTextField(
                                newKeyText,
                                { raw ->
                                    val accepted = ApiKeyText.accept(raw)
                                    newKeyText = accepted.text
                                    notice = accepted.notice
                                },
                                Modifier.fillMaxWidth().testTag("add-key-input"),
                                singleLine = false,
                                maxLines = 5,
                                textStyle = UltronProType.Body.copy(
                                    color = c.ink,
                                    fontFamily = if (showAddKey) FontFamily.Monospace else null,
                                ),
                                cursorBrush = SolidColor(c.accent),
                                visualTransformation = if (showAddKey) androidx.compose.ui.text.input.VisualTransformation.None else PasswordVisualTransformation(),
                            )
                        }
                        // Live feedback
                        when {
                            parsedAdding.size > 1 -> Text(
                                KeyPoolCopy.detectedAdd(parsedAdding.size),
                                style = UltronProType.Caption, color = c.ok,
                                modifier = Modifier.padding(top = 6.dp),
                            )
                            newKeyText.isNotBlank() && !blocked -> Text(
                                stringResource(R.string.model_key_one_ready),
                                style = UltronProType.Caption, color = c.ok,
                                modifier = Modifier.padding(top = 6.dp),
                            )
                            else -> ApiKeyNoticeNote(notice, tag = "add-key-notice")
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val parsed = com.wangzan101.ultronpro.core.model.KeyPoolManager.shared.parseKeys(newKeyText.trim())
                        if (blocked || parsed.isEmpty() || !parsed.all { ApiKeyText.isHeaderLegal(it) }) return@TextButton
                        addingKey = false
                        actions.addKey(newKeyText.trim())
                    },
                    enabled = newKeyText.isNotBlank() && !blocked,
                ) { Text(KeyPoolCopy.addConfirm(parsedAdding.size, ModelsCopy.SAVE)) }
            },
            dismissButton = { TextButton({ addingKey = false }) { Text(ModelSetupCopy.CANCEL) } },
        )
    }
    if (confirmDelete) {
        UltronProDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text(ModelsCopy.deleteTitle(ModelsCopy.providerName(p))) },
            text = { Text(ModelsCopy.deleteBody(ui.rolesOf(p), actions.voiceUsage(p.id), ui.usedForThink(p.id))) },
            confirmButton = {
                TextButton({
                    confirmDelete = false
                    actions.remove()
                }, Modifier.testTag("confirm-delete")) { Text(ModelsCopy.DELETE_CONFIRM, color = c.bad) }
            },
            dismissButton = { TextButton({ confirmDelete = false }) { Text(ModelSetupCopy.CANCEL) } },
        )
    }
}

/** Change account notes: Save blank to remove notes. Word counts are cut by pressing [Provider.MAX_NICKNAME] when entering. */
@Composable
internal fun ProviderRenameDialog(current: String?, onDismiss: () -> Unit, onConfirm: (String?) -> Unit) {
    var text by remember { mutableStateOf(current.orEmpty()) }
    UltronProDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.provider_rename_title)) },
        text = {
            UltronProTextField(
                value = text,
                onValueChange = { text = nicknameInput(it) },
                modifier = Modifier.fillMaxWidth().testTag("provider-rename-input"),
                singleLine = true,
                label = { Text(stringResource(R.string.provider_nickname_label)) },
                placeholder = { Text(stringResource(R.string.provider_nickname_hint)) },
            )
        },
        confirmButton = {
            TextButton({ onConfirm(Provider.cleanNickname(text)) }, modifier = Modifier.testTag("provider-rename-save")) {
                Text(ModelsCopy.SAVE)
            }
        },
        dismissButton = { TextButton(onDismiss) { Text(ModelSetupCopy.CANCEL) } },
    )
}

/** Change the interface address of the saved service provider locally; First, perform local verification, and only close the pop-up after saving successfully. */
@Composable
internal fun ProviderBaseUrlDialog(current: String, onDismiss: () -> Unit, onSave: (String) -> BaseUrlUpdate) {
    val c = UltronProTheme.colors
    var text by remember { mutableStateOf(current) }
    var saveError by remember { mutableStateOf<BaseUrlUpdate?>(null) }
    val problem = baseUrlProblem(text)
    val errorText = when {
        problem != null && text.isNotBlank() -> problem
        saveError == BaseUrlUpdate.Duplicate -> stringResource(R.string.provider_url_duplicate)
        saveError == BaseUrlUpdate.SaveFailed || saveError == BaseUrlUpdate.Unsupported -> stringResource(R.string.provider_url_save_failed)
        saveError == BaseUrlUpdate.Invalid -> stringResource(R.string.provider_url_invalid)
        else -> null
    }
    val warnUnencrypted = problem == null && LocalHosts.unencryptedRemote(text)
    UltronProDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.provider_edit_url_title)) },
        text = {
            KeyboardDismissArea {
                Column(Modifier.fillMaxWidth()) {
                    UltronProTextField(
                        value = text,
                        onValueChange = {
                            text = it
                            saveError = null
                        },
                        modifier = Modifier.fillMaxWidth().keepsKeyboard().testTag("provider-url-input"),
                        singleLine = true,
                        isError = errorText != null,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, autoCorrectEnabled = false),
                        label = { Text(ModelsCopy.BASE_URL) },
                        placeholder = { Text(stringResource(R.string.provider_url_edit_hint)) },
                        trailingIcon = {
                            if (text.isNotEmpty()) {
                                FieldClearButton(stringResource(R.string.clear), { text = ""; saveError = null })
                            }
                        },
                        supportingText = errorText?.let { msg -> { Text(msg) } }
                            ?: if (warnUnencrypted) {
                                { Text(stringResource(R.string.model_url_unencrypted), color = c.warn) }
                            } else {
                                null
                            },
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val result = onSave(text)
                    if (result == BaseUrlUpdate.Updated || result == BaseUrlUpdate.Unchanged) {
                        onDismiss()
                    } else {
                        saveError = result
                    }
                },
                enabled = problem == null,
                modifier = Modifier.testTag("provider-url-save"),
            ) {
                Text(ModelsCopy.SAVE)
            }
        },
        dismissButton = { TextButton(onDismiss) { Text(ModelSetupCopy.CANCEL) } },
    )
}
