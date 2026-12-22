package com.wangzan101.ultronpro.settings.ui.models

import com.wangzan101.ultronpro.R
import com.wangzan101.ultronpro.core.model.ApiKeyText
import com.wangzan101.ultronpro.core.model.Capabilities
import com.wangzan101.ultronpro.core.model.KeyPoolManager
import com.wangzan101.ultronpro.core.model.ListFailure
import com.wangzan101.ultronpro.core.model.ModelEndpoint
import com.wangzan101.ultronpro.core.model.ModelError
import com.wangzan101.ultronpro.core.model.ModelListResult
import com.wangzan101.ultronpro.core.model.ModelRole
import com.wangzan101.ultronpro.i18n.tr
import com.wangzan101.ultronpro.settings.ModelOptions
import com.wangzan101.ultronpro.settings.ProbeResult
import com.wangzan101.ultronpro.settings.Provider
import com.wangzan101.ultronpro.settings.ProviderConfig
import com.wangzan101.ultronpro.settings.ProviderPresets
import com.wangzan101.ultronpro.settings.connect
import com.wangzan101.ultronpro.settings.isMainModel
import com.wangzan101.ultronpro.settings.listModels
import com.wangzan101.ultronpro.settings.markTyped
import com.wangzan101.ultronpro.settings.markVerified
import com.wangzan101.ultronpro.settings.probe
import com.wangzan101.ultronpro.settings.providerKeys
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import com.wangzan101.ultronpro.settings.ui.models.ModelSetupViewModel.ProbeOutcome
import com.wangzan101.ultronpro.settings.ui.models.ModelSetupViewModel.Companion.PROBE_TIMEOUT_MS
import com.wangzan101.ultronpro.settings.ui.models.ModelSetupViewModel.Companion.MAX_NAME

// Model settings: Add service provider forms, test retention and model detection
fun ModelSetupViewModel.openForm() = _state.update { it.copy(formOpen = true) }

fun ModelSetupViewModel.closeForm() {
    testJob?.cancel()
    _state.update { it.copy(formOpen = false, saved = null, form = AddForm.of(ProviderPresets.all.first())) }
}

/** "Custom address": or this one, with the current address changed (transit, agent). */
fun ModelSetupViewModel.useCustomUrl() = edit { it.copy(customUrl = true, noList = false) }

fun ModelSetupViewModel.selectPreset(label: String) {
    val p = AddForm.presetFor(label)
    if (p.label == _state.value.form.preset && !_state.value.form.customUrl) return
    val form = _state.value.form
    edit { AddForm.of(p).copy(apiKey = form.apiKey, keyNotice = form.keyNotice) }
}

// Changed interface type or address, last time no model was listed, renumbered
fun ModelSetupViewModel.setKind(kind: ProviderConfig.Kind) = edit { it.copy(kind = kind, noList = false) }

fun ModelSetupViewModel.setBaseUrl(url: String) = edit { it.copy(baseUrl = url, noList = false) }

fun ModelSetupViewModel.setAccountId(input: String) {
    val trimmed = input.trim()
    val accountId = when {
        trimmed.contains("/accounts/") -> trimmed.substringAfter("/accounts/").substringBefore("/").trim()
        trimmed.contains("dash.cloudflare.com/") -> trimmed.substringAfter("dash.cloudflare.com/").substringBefore("/").trim()
        else -> trimmed
    }
    val newUrl = if (accountId.isBlank()) {
        "https://api.cloudflare.com/client/v4/accounts/{account_id}/ai/v1"
    } else {
        "https://api.cloudflare.com/client/v4/accounts/$accountId/ai/v1"
    }
    setBaseUrl(newUrl)
}

/** Paste or change word by word Key: remove zero-width; newline and other characters that cannot fit into the request header, leave them as they are and mark them immediately. */
fun ModelSetupViewModel.setApiKey(key: String) {
    val accepted = ApiKeyText.accept(key)
    edit { it.copy(apiKey = accepted.text, keyNotice = accepted.notice) }
}

fun ModelSetupViewModel.setModel(model: String) = edit { it.copy(model = model) }

/** "Manually fill in model name": display the model name column when opening; clean it when closing (the column has been there since the model was not listed). */
fun ModelSetupViewModel.setManual(on: Boolean) = edit { it.copy(manual = on, model = if (on || it.noList) it.model else "") }

// Intersect by character (code points), not by emoji in half
fun ModelSetupViewModel.setName(name: String) = edit {
    val n = name.codePointCount(0, name.length)
    it.copy(name = if (n <= MAX_NAME) name else name.substring(0, name.offsetByCodePoints(0, MAX_NAME)))
}

fun ModelSetupViewModel.setNickname(nickname: String) = edit { it.copy(nickname = nicknameInput(nickname)) }

/** When entering comments, truncate them by characters (code points) to [Provider.MAX_NICKNAME]; only use them when the beginning and end are blank (see [Provider.cleanNickname]). */
internal fun nicknameInput(text: String): String {
    val n = text.codePointCount(0, text.length)
    return if (n <= Provider.MAX_NICKNAME) text else text.substring(0, text.offsetByCodePoints(0, Provider.MAX_NICKNAME))
}

/** The connection information has changed: the ongoing test and the last failure reason are invalid. */
internal fun ModelSetupViewModel.edit(change: (AddForm) -> AddForm) {
    testJob?.cancel()
    _state.update { it.copy(form = change(it.form).copy(test = ListState.Idle)) }
}

/**
 * Test and save: Save the service provider and list after the model is listed. When the list cannot be listed (no list is provided, the list interface reports an error, the list is empty):
 * If the model name is not filled in, please fill it in by hand; if it is filled in by hand, try to call the filled one. If it passes, it will still be saved (if it fails, tell the reason and it will not be saved). You can also [saveWithoutTest] to save it first.
 * When there is already a main model, only the model will be listed and no dialogue request will be sent. When there is no main model yet (first time starting, first company), pick a candidate: use it if you fill in the model name by hand.
 * Otherwise, press [ModelOptions.defaultMain], and you will no longer be able to use the first dialogue model (the one marked TTS does not count); let it call the tool once (see [verifyMain]),
 * The master model was adopted; the variable master model was not stored by the service provider, explaining the reasons and giving the portal to the "select master model" ([ModelSetupUi.pickToProbe]).
 */
fun ModelSetupViewModel.testAndSave(stay: Boolean = false) {
    val f = _state.value.form
    if (!f.canTest) return
    val key = headerKey(f.apiKey) ?: return rejectKey()
    testJob?.cancel()
    _state.update { it.copy(form = it.form.copy(test = ListState.Running, progress = null), probeNote = null, pickToProbe = null) }
    testJob = scope.launch {
        val baseUrl = Provider.cleanBaseUrl(f.baseUrl) ?: f.baseUrl.trim()
        val typed = f.typedModel
        val listed = listSafely { store.listModels(f.kind, baseUrl, key.ifEmpty { null }, f.sessionHeader) }
        val models = (listed as? ModelListResult.Ok)?.models.orEmpty()
        val fromCatalog = (listed as? ModelListResult.Ok)?.fromCatalog == true
        if (models.isNotEmpty()) progress { TestProgress(listed = models.size, fromCatalog = fromCatalog) }
        // No models are available: lists, list interfaces are not available, lists are empty, and they are empty. The names are not entered on the list
        // This one is stored as it is (any server column model can be added manually if it fails); unfilled is stopped here for user to fill it in hand
        var typedProbe: ProbeOutcome? = null
        if (models.isEmpty()) {
            if (typed.isEmpty()) {
                _state.update {
                    it.copy(form = if (listed is ModelListResult.Failed && listed.reason != ListFailure.NotSupported) {
                        it.form.copy(test = ListState.Failed(listMessage(listed)), manual = true)
                    } else it.form.copy(test = ListState.Idle, noList = true))
                }
                return@launch
            }
            val caps = ProviderPresets.forBaseUrl(baseUrl)?.capabilities ?: AddForm.presetFor(f.preset).capabilities
            val outcome = probeModel(f.kind, baseUrl, key.ifEmpty { null }, f.sessionHeader, typed, null, caps, f.exampleKind)
            if (outcome is ProbeOutcome.Failed) {
                _state.update { it.copy(form = it.form.copy(test = ListState.Failed(outcome.message))) }
                return@launch
            }
            typedProbe = outcome
        }
        val saved = try {
            withContext(io) {
                store.connect(
                    f.providerName, f.kind, baseUrl, key, models, f.sessionHeader,
                    verified = setOfNotNull(typed.takeIf { typedProbe != null }),
                    typed = setOfNotNull(typed.takeIf { it.isNotEmpty() && models.none { model -> model.id == it } }),
                    nickname = f.nickname,
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            _state.update { it.copy(form = it.form.copy(test = ListState.Failed(listFailureText(e)))) }
            return@launch
        }
        var note: String? = null
        if (!store.roles.value.hasMain && typedProbe != null) {
            // The one that was filled in when the model was not available: the one that was called was the main model, not the second
            if (typedProbe == ProbeOutcome.Passed) {
                val options = ModelOptions.ofProvider(saved, store.list())
                withContext(io) { store.provider(saved.id)?.let { use(ModelRole.Main, it, typed, options) } }
            } else {
                note = tr(R.string.model_saved_no_main, tr(R.string.model_probe_no_tools_pick, typed))
            }
        } else if (!store.roles.value.hasMain) {
            val options = ModelOptions.ofProvider(saved, store.list())
            // Hand-written list of ULTRON-PROs that cannot be transferred without it
            val candidate = typed.takeIf { t -> t.isNotBlank() && (models.none { it.id == t } || options.any { it.id == t }) }
                ?: ModelOptions.defaultMain(options, f.familyTokens) ?: options.firstOrNull()?.id
            if (candidate != null) {
                progress { it?.copy(trying = candidate) ?: TestProgress(trying = candidate) }
                val problem = verifyMain(saved, candidate)
                if (problem == null) {
                    withContext(io) { store.provider(saved.id)?.let { use(ModelRole.Main, it, candidate, options) } }
                } else {
                    note = tr(R.string.model_saved_no_main, problem)
                }
            }
        }
        _state.update {
            snapshot(it.copy(
                // Filling in the Key page to see which models are stored; other forms are collected as they were
                form = if (stay) it.form.copy(test = ListState.Idle, progress = null) else AddForm.of(ProviderPresets.all.first()),
                formOpen = stay, saved = if (stay) SavedProvider(saved.id, fromCatalog) else null,
                probeNote = note, pickToProbe = saved.id.takeIf { note != null },
            ))
        }
    }
}

private fun ModelSetupViewModel.progress(change: (TestProgress?) -> TestProgress) =
    _state.update { it.copy(form = it.form.copy(progress = change(it.form.progress))) }

/**
 * Do not test, save directly: only save the service provider according to the filled interface type, address and Key, do not list the model, do not try to call (see [AddForm.canSaveUntested]).
 * The one saved has [Provider.savedUntested], and the service provider page provides an entrance to refresh the directory.
 *
 * When the model name ([AddForm.typedModel]) is filled in by hand, it will only be recorded as hand-filled - it will not be lost if it is not in the list, or the model cannot be listed here, and the list will be refreshed.
 *
 * List parameters give an empty list ( "listed but none") instead of the "no model" thing like null: and [Provider.savedUntested]
 * Let’s distinguish the two situations clearly - there is really no list, or I didn’t list it this time.
 */
fun ModelSetupViewModel.saveWithoutTest() {
    val f = _state.value.form
    if (!f.canSaveUntested) return
    val key = headerKey(f.apiKey) ?: return rejectKey()
    testJob?.cancel()
    _state.update { it.copy(form = it.form.copy(test = ListState.Running, progress = null), probeNote = null, pickToProbe = null) }
    testJob = scope.launch {
        val baseUrl = Provider.cleanBaseUrl(f.baseUrl) ?: f.baseUrl.trim()
        val typed = f.typedModel
        try {
            withContext(io) {
                store.connect(
                    f.providerName, f.kind, baseUrl, key.ifEmpty { null }, emptyList(), f.sessionHeader, untested = true,
                    nickname = f.nickname,
                ).also { p -> if (typed.isNotEmpty()) store.markTyped(p.id, typed) }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            _state.update { it.copy(form = it.form.copy(test = ListState.Failed(listFailureText(e)))) }
            return@launch
        }
        _state.update {
            snapshot(it.copy(
                form = AddForm.of(ProviderPresets.all.first()), formOpen = false,
                probeNote = tr(R.string.model_saved_untested, f.providerName),
            ))
        }
    }
}

/**
 * Take the Key and put it into the request header: collect it again (remove the zero width), and remove the leading and trailing blanks. The line break does not fit into the header.
 * If it also contains characters that cannot be placed in the header, it is null, and the caller cannot send a request or save it.
 */
internal fun ModelSetupViewModel.headerKey(raw: String): String? {
    val accepted = ApiKeyText.accept(raw)
    if (accepted.notice == ApiKeyText.Notice.IllegalCharacters) return null
    val key = accepted.text.trim()
    if (key.isEmpty()) return ""
    val parsed = KeyPoolManager.shared.parseKeys(key)
    return if (parsed.isNotEmpty() && parsed.all { ApiKeyText.isHeaderLegal(it) }) key else null
}

/** The Key on the form cannot be put into the request header: marked red, stopped on the form, and no request is sent. */
internal fun ModelSetupViewModel.rejectKey() {
    _state.update { it.copy(form = it.form.copy(keyNotice = ApiKeyText.Notice.IllegalCharacters, test = ListState.Idle)) }
}

/** Column model. The header value still allows OkHttp to receive a failure result when it is thrown, and prevents exceptions from escaping from the coroutine and killing the process. The original text without the header in the message. */
internal suspend fun ModelSetupViewModel.listSafely(block: suspend () -> ModelListResult): ModelListResult = try {
    withContext(io) { block() }
} catch (e: CancellationException) {
    throw e
} catch (e: Exception) {
    listFailure(e)
}

internal fun ModelSetupViewModel.listFailure(e: Exception): ModelListResult.Failed = when (e) {
    is ModelError.IllegalHeader, is IllegalArgumentException -> ModelListResult.Failed(ListFailure.IllegalKey)
    else -> ModelListResult.Failed(ListFailure.of(e), e.message.orEmpty())
}

internal fun ModelSetupViewModel.listMessage(r: ModelListResult.Failed): String = ModelsCopy.listFailure(r)

/** A sentence to be read when failure occurs outside the column model. When the header value is illegal, the original exception text (which may include the Key) will not be exposed. */
internal fun ModelSetupViewModel.listFailureText(e: Exception): String = when (e) {
    is ModelError.IllegalHeader, is IllegalArgumentException -> tr(R.string.model_key_illegal_chars)
    else -> e.message.orEmpty()
}

/**
 * Let [model] call the tool once and follow the same model building path as the real task (the request header and session number are the same): the Key is wrong, the request header required by the service provider is missing,
 * The model name is wrong and the model does not call the tool. It is exposed here without waiting for the first task. If it exceeds [PROBE_TIMEOUT_MS], it will not be counted as a failure, and the error report from the server will be left as it is;
 * If the model cannot be found, explain which one it is, and an example of the model name for this type of interface [exampleKind].
 */
internal suspend fun ModelSetupViewModel.probeModel(
    kind: ProviderConfig.Kind, baseUrl: String, key: String?, sessionHeader: String?,
    model: String, endpoint: ModelEndpoint?, caps: Capabilities, exampleKind: ProviderConfig.Kind,
    providerId: String = "",
): ProbeOutcome {
    val result = try {
        withContext(io) {
            withTimeout(PROBE_TIMEOUT_MS) {
                store.probe(kind, baseUrl, key, sessionHeader, model, endpoint, caps, providerId)
            }
        }
    } catch (e: TimeoutCancellationException) {
        return ProbeOutcome.Failed(tr(R.string.model_probe_timeout, model, (PROBE_TIMEOUT_MS / 1000).toInt()))
    }
    return when (result) {
        ProbeResult.ToolCalled -> ProbeOutcome.Passed
        ProbeResult.NoToolCall -> ProbeOutcome.NoToolCall(model)
        is ProbeResult.Failed -> when (val e = result.error) {
            is ModelError.ModelNotAvailable -> {
                val detail = e.detail.ifEmpty { e.message.orEmpty() }
                ProbeOutcome.Failed(tr(R.string.model_probe_not_available, model, detail))
            }
            is ModelError.ToolsUnsupported -> ProbeOutcome.Failed(tr(R.string.model_probe_no_tools_pick, model))
            is ModelError.ModelNotFound -> ProbeOutcome.Failed(
                tr(R.string.model_probe_not_found, model, ModelSetupCopy.modelExample(exampleKind)),
            )
            // The problem with the agency part: It’s impossible to say it’s an agent, not a model or a service provider.
            is ModelError.Proxy -> ProbeOutcome.Failed(tr(R.string.model_probe_failed, model, proxyReason(e)))
            is ModelError.IllegalHeader -> ProbeOutcome.Failed(tr(R.string.model_key_illegal_chars))
            else -> ProbeOutcome.Failed(tr(R.string.model_probe_failed, model, e.message.orEmpty()))
        }
    }
}

/**
 * Try calling [model] in the connected service provider: use the saved Key and request header, and can be based on the existing configuration or default.
 */
internal suspend fun ModelSetupViewModel.probeSaved(p: Provider, model: String): ProbeOutcome {
    val stored = store.provider(p.id)
        ?: return ProbeOutcome.Failed(tr(R.string.model_probe_not_found, model, ModelSetupCopy.modelExample(p.kind)))
    val options = ModelOptions.ofProvider(stored, store.list())
    val caps = options.firstOrNull { it.id == model }?.capabilities ?: ModelOptions.baseOf(stored)
    val listed = stored.models?.firstOrNull { it.id == model }
    val example = ProviderPresets.forHost(stored.baseUrl)?.kind ?: stored.kind
    return probeModel(
        stored.kind, stored.baseUrl, store.providerKeys(p.id).firstOrNull(), stored.sessionHeader, model, listed?.endpoint, caps, example,
        providerId = stored.id,
    )
}

/**
 * Check before setting up the main model: let [model] call the tool once. If it only responds and does not call the tool, it will not pass (the main model must be able to call the tool).
 * [Provider.verifiedModels] only indicates that it has been responded to, and is not used as a basis for skipping; it is already the main model and will no longer be tested.
 * Recorded as verified when passed. Returns the reason for failure, if passed is null.
 */
internal suspend fun ModelSetupViewModel.verifyMain(p: Provider, model: String): String? {
    // verifiedModels only shows that the reply has been made (transliteration and reply without tool are also counted), but cannot prove that the tool will be called; only the main model will not be tested anymore
    if (store.isMainModel(p.id, model)) return null
    return when (val outcome = probeSaved(p, model)) {
        ProbeOutcome.Passed -> {
            withContext(io) { store.markVerified(p.id, model) }
            null
        }
        is ProbeOutcome.NoToolCall -> tr(R.string.model_probe_no_tools_pick, model)
        is ProbeOutcome.Failed -> outcome.message
    }
}

/**
 * Select the model name filled in by hand on the page, and try to call this one first when viewing pictures, lightweight and backup (go to [verifyMain] for the main model): If you fill it in manually, it will be exposed here, without waiting for the task to fail.
 * Only talking back and not using tools will be considered as a failure, except for looking at pictures (you don’t rely on tools for looking at pictures). It will be counted as verified if it passes (including those who only reply and look at pictures). Returns the reason for failure, if passed is null.
 */
internal suspend fun ModelSetupViewModel.verifyTyped(p: Provider, model: String, role: ModelRole): String? =
    when (val outcome = probeSaved(p, model)) {
        ProbeOutcome.Passed -> {
            withContext(io) { store.markVerified(p.id, model) }
            null
        }
        is ProbeOutcome.NoToolCall -> if (role == ModelRole.Vision) {
            withContext(io) { store.markVerified(p.id, model) }
            null
        } else tr(R.string.model_probe_no_tools_pick, model)
        is ProbeOutcome.Failed -> outcome.message
    }
