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

// Model Settings: Add provider forms, test save, and model detection
fun ModelSetupViewModel.openForm() = _state.update { it.copy(formOpen = true) }

fun ModelSetupViewModel.closeForm() {
    testJob?.cancel()
    _state.update { it.copy(formOpen = false, saved = null, form = AddForm.of(ProviderPresets.all.first())) }
}

/** "Custom Address": Still this one, starting from the current address (transit, proxy). */
fun ModelSetupViewModel.useCustomUrl() = edit { it.copy(customUrl = true, noList = false) }

fun ModelSetupViewModel.selectPreset(label: String) {
    val p = AddForm.presetFor(label)
    if (p.label == _state.value.form.preset && !_state.value.form.customUrl) return
    val form = _state.value.form
    edit { AddForm.of(p).copy(apiKey = form.apiKey, keyNotice = form.keyNotice) }
}

// If you change the interface type or address, the last instance of 'no model listed' doesn't count and needs to be relisted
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

/** Paste or change word by word Key: Remove zero width; Leave line breaks and other characters that cannot fit into the request header as they are and mark them immediately. */
fun ModelSetupViewModel.setApiKey(key: String) {
    val accepted = ApiKeyText.accept(key)
    edit { it.copy(apiKey = accepted.text, keyNotice = accepted.notice) }
}

fun ModelSetupViewModel.setModel(model: String) = edit { it.copy(model = model) }

/** "Manually fill in model name": When opened, displays a field for model name; When folding, clear out the filled items (the column remains when the model is not listed). */
fun ModelSetupViewModel.setManual(on: Boolean) = edit { it.copy(manual = on, model = if (on || it.noList) it.model else "") }

// Cut by character (code point), do not cut the emoji in half
fun ModelSetupViewModel.setName(name: String) = edit {
    val n = name.codePointCount(0, name.length)
    it.copy(name = if (n <= MAX_NAME) name else name.substring(0, name.offsetByCodePoints(0, MAX_NAME)))
}

fun ModelSetupViewModel.setNickname(nickname: String) = edit { it.copy(nickname = nicknameInput(nickname)) }

/** When entering remarks, crop them by characters (code points) to [Provider.MAX_NICKNAME]; Only go when the beginning and end are blank (see [Provider.cleanNickname]). */
internal fun nicknameInput(text: String): String {
    val n = text.codePointCount(0, text.length)
    return if (n <= Provider.MAX_NICKNAME) text else text.substring(0, text.offsetByCodePoints(0, Provider.MAX_NICKNAME))
}

/** Connection information has changed: ongoing tests and previous failure reasons are voided. */
internal fun ModelSetupViewModel.edit(change: (AddForm) -> AddForm) {
    testJob?.cancel()
    _state.update { it.copy(form = change(it.form).copy(test = ListState.Idle)) }
}

/**
 * Test and save: Once the column model is derived, save the service provider and the list. When the list does not appear (no list provided, list interface error, list is empty):
 * If you don't fill in the model name, ask the user to fill it in manually; If you fill it in manually, try calling the one you filled in. If it passes, save it as usual (if you don't get the reason, don't save), or you can save it first [saveWithoutTest].
 * When a master model already exists, only the model is listed without sending a conversation request. If you don't have a main model yet (first time using it, first company), pick a candidate: if you have filled in the model name, use it,
 * Otherwise, press [ModelOptions.defaultMain]; if that fails, use the first dialogue model (those marked as TTS do not count); Let it call the tool once (see [verifyMain]),
 * Passing through as the main model; If the service provider does not approve, the main model is still saved and undecided, explaining the reasons and providing an entry point for "selecting the main model" ([ModelSetupUi.pickToProbe]).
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
        // Model cannot be listed: No list provided, list interface error, list appears empty, everyone is treated equally. If you manually fill in the model name, it won't get stuck on the list,
        // Try calling the one you filled in directly; if successful, save it as usual (any service provider column model failure can be added manually); If you haven't filled it out, please fill it out here by hand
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
            // When the model cannot be listed, the manual one I just tried: if you can call the tool, treat it as the main model and don't try again
            if (typedProbe == ProbeOutcome.Passed) {
                val options = ModelOptions.ofProvider(saved, store.list())
                withContext(io) { store.provider(saved.id)?.let { use(ModelRole.Main, it, typed, options) } }
            } else {
                note = tr(R.string.model_saved_no_main, tr(R.string.model_probe_no_tools_pick, typed))
            }
        } else if (!store.roles.value.hasMain) {
            val options = ModelOptions.ofProvider(saved, store.list())
            // If the manual list states that ULTRON-PRO cannot be adjusted (not in options), I won't try it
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
                // Fill in the Key page and keep it to show which models have been saved; Put the form away as usual elsewhere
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
 * No testing, save directly: save the service provider only by the interface type, address, and key you entered, without listing the model or attempting to call it (see [AddForm.canSaveUntested]).
 * The saved store with [Provider.savedUntested], the service provider page provides an entry to refresh the directory.
 *
 * When you manually fill in the model name ([AddForm.typedModel]), only record it as manual filling—if it is not in the list or if this model cannot be listed, refreshing the list will not cause it to be lost.
 *
 * The list parameter gives an empty list ("listed, but none found") instead of null: so the "no model listed" is the same as [Provider.savedUntested]
 * Clearly distinguishing two scenarios together—whether there really is no list, or is it not listed this time?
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
 * Put the key into the request header: collect again (remove zero width), remove the trailing space. Line breaks don't fit in the head.
 * If there are also characters that cannot be placed in the header, it is null; the caller cannot make requests or save.
 */
internal fun ModelSetupViewModel.headerKey(raw: String): String? {
    val accepted = ApiKeyText.accept(raw)
    if (accepted.notice == ApiKeyText.Notice.IllegalCharacters) return null
    val key = accepted.text.trim()
    if (key.isEmpty()) return ""
    val parsed = KeyPoolManager.shared.parseKeys(key)
    return if (parsed.isNotEmpty() && parsed.all { ApiKeyText.isHeaderLegal(it) }) key else null
}

/** If the key on the form cannot fit into the request header, it will be marked in red, the request will remain on the form, and the request will not be sent. */
internal fun ModelSetupViewModel.rejectKey() {
    _state.update { it.copy(form = it.form.copy(keyNotice = ApiKeyText.Notice.IllegalCharacters, test = ListState.Idle)) }
}

/** Column model. The header still causes OkHttp to fail to harvest the result when throwing, preventing exceptions from escaping coroutines and disabling the process. The original text in the message without a lead. */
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

/** A sentence showing failure outside the column model. If the header value is invalid, do not expose the original exception text (possibly including Key). */
internal fun ModelSetupViewModel.listFailureText(e: Exception): String = when (e) {
    is ModelError.IllegalHeader, is IllegalArgumentException -> tr(R.string.model_key_illegal_chars)
    else -> e.message.orEmpty()
}

/**
 * Let [model] call the tool once, and follow the same model-building path as the real task (both request header and session ID are the same): Key is incorrect, missing the request header required by the service provider,
 * If the model name is wrong or the model doesn't know how to call tools, this will be revealed right here without waiting for the first task. If the error exceeds [PROBE_TIMEOUT_MS] and no backcalculation fails, the server's error is recorded as is;
 * Specify which model it is when the model cannot be found, and examples of model names for interfaces like [exampleKind].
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
            // The issue with the proxy section: Calling it a proxy means you can't say it is a model or service provider
            is ModelError.Proxy -> ProbeOutcome.Failed(tr(R.string.model_probe_failed, model, proxyReason(e)))
            is ModelError.IllegalHeader -> ProbeOutcome.Failed(tr(R.string.model_key_illegal_chars))
            else -> ProbeOutcome.Failed(tr(R.string.model_probe_failed, model, e.message.orEmpty()))
        }
    }
}

/**
 * Trial call [model] from the connected service provider: using the stored Key and request header, the capability is configured or preset.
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
 * Gatekeeping before the main model: have [model] call the tool once; if it only replies and does not call the tool, it also fails (the master model must know how to call the tool).
 * [Provider.verifiedModels] Only states that a reply has been made, not as a basis for skipping; The main model is no longer tested.
 * Approval is recorded as verified. Returns the reason for failure, with null as the pass.
 */
internal suspend fun ModelSetupViewModel.verifyMain(p: Provider, model: String): String? {
    // verifiedModels only indicates that a reply has been made (transcribing or no tool reply counts), and cannot prove that the tool will be called; Only those already the main model are no longer tested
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
 * Select the model name you manually filled in on the page, and first try calling this one for Viewing, Lightweight, and Redundancy (main model moves [verifyMain]): If you fill in a mistake, it will be exposed here, so you don't wait for the task to fail.
 * Simply replying without using tools counts as failing; image viewing is an exception (image viewing without tools). Passing (including only recalls) is recorded as verified. Returns the reason for failure, with null as the pass.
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
