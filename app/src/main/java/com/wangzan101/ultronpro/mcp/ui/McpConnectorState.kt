package com.wangzan101.ultronpro.mcp.ui

import com.wangzan101.ultronpro.core.cap.mcp.McpCatalog
import com.wangzan101.ultronpro.core.cap.mcp.McpPreset
import com.wangzan101.ultronpro.settings.McpServerConfig
import com.wangzan101.ultronpro.settings.McpServerStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** Connection phase of bootstrap access. The state machine for directory browsing and connection arrangement is read only by the UI, without assembling the URL/header/argv itself. */
sealed interface McpConnectStage {
    /** Navigating the directory (or no presets open). */
    data object Browsing : McpConnectStage

    /** A preset is enabled: fill fields / authorize / confirm stdio package / wait for connection. */
    data class Form(
        val preset: McpPreset,
        val values: Map<String, String>,
        val secretValues: Map<String, String>,
        val connecting: Boolean,
        val needsPackageConsent: Boolean,
        val error: String?,
    ) : McpConnectStage

    /** Connection successful and enabled; Tools comes from the real tool directory. */
    data class Connected(val config: McpServerConfig, val tools: List<String>) : McpConnectStage
}

/**
 * Arrange directory presets into existing [McpServerStore] connection paths: fill in fields → (authorize/acknowledge packages if necessary) → connect and read tools.
 * Secrets are only stored encrypted in the store and do not enter any logs or normal configurations outside this state.
 */
class McpConnectorState(
    private val store: McpServerStore,
    private val catalog: McpCatalog,
    private val scope: CoroutineScope,
) {
    private val _stage = MutableStateFlow<McpConnectStage>(McpConnectStage.Browsing)
    val stage: StateFlow<McpConnectStage> = _stage.asStateFlow()

    /** Ongoing connection/authorization tasks; Testing with join to wait for settlement, UI aborted with [cancel]. */
    internal var inFlight: Job? = null
        private set

    /** Open a preset and only render the fields declared by that preset; stdio includes packages and is not yet confirmed when entering pending confirmation. Reopen the same preset to retain unsubmitted non-secret drafts, and discard secret drafts. */
    fun openPreset(id: String) {
        cancel()
        val preset = catalog.presets.find { it.id == id } ?: return
        val needsConsent = preset.packageSpec?.let { !store.packageAccepted(it) } == true
        val existing = _stage.value as? McpConnectStage.Form
        val savedValues = store.servers.value.firstOrNull { it.presetId == id }?.fieldValues.orEmpty()
        _stage.value = if (existing?.preset?.id == id) {
            existing.copy(connecting = false, error = null, needsPackageConsent = needsConsent, secretValues = emptyMap())
        } else {
            McpConnectStage.Form(
                preset = preset,
                values = savedValues,
                secretValues = emptyMap(),
                connecting = false,
                needsPackageConsent = needsConsent,
                error = null,
            )
        }
    }

    /** Update fields: secret fields are stored separately from regular fields, and secrets never enter the normal configuration. */
    fun updateField(id: String, value: String) {
        val form = _stage.value as? McpConnectStage.Form ?: return
        val isSecret = form.preset.fields.any { it.id == id && it.secret }
        _stage.value = if (isSecret) {
            form.copy(secretValues = form.secretValues + (id to value), error = null)
        } else {
            form.copy(values = form.values + (id to value), error = null)
        }
    }

    /** After confirming the stdio package (name + exact version + source), continue connecting. */
    fun confirmPackage() {
        val form = _stage.value as? McpConnectStage.Form ?: return
        form.preset.packageSpec?.let { store.acceptPackage(it) }
        _stage.value = form.copy(needsPackageConsent = false, error = null)
        connect()
    }

    /** No authentication / API Key / stdio (confirmed package) connection entry. OAuth uses [authorize]. */
    fun connect() {
        val form = _stage.value as? McpConnectStage.Form ?: return
        val preset = form.preset
        val spec = preset.packageSpec
        if (spec != null && !store.packageAccepted(spec)) {
            _stage.value = form.copy(needsPackageConsent = true, error = null)
            return
        }
        launch(form) {
            store.connectPreset(preset.id, form.values, form.secretValues).fold(
                onSuccess = { result ->
                    val saved = store.servers.value.firstOrNull { it.presetId == preset.id }
                    if (saved != null) {
                        McpConnectStage.Connected(saved, result.tools)
                    } else {
                        store.presetConfig(preset.id, form.values).fold(
                            onSuccess = { config -> McpConnectStage.Connected(config, result.tools) },
                            onFailure = { form.copy(connecting = false, error = it.message) },
                        )
                    }
                },
                onFailure = { form.copy(connecting = false, error = it.message) },
            )
        }
    }

    /** OAuth: After saving the configuration, proceed to the current discovery/registration/PKCE process; Callbacks automatically read the tool directory after obtaining the token. Retrying/reauthorizing reuse of the same config ID without creating duplicate entries. */
    fun authorize(openBrowser: (String) -> Unit) {
        val form = _stage.value as? McpConnectStage.Form ?: return
        val preset = form.preset
        launch(form) {
            val config = store.presetConfig(preset.id, form.values).getOrElse {
                return@launch form.copy(connecting = false, error = it.message)
            }
            val saved = store.savePreset(config).getOrElse {
                return@launch form.copy(connecting = false, error = it.message)
            }
            store.authorize(saved, openBrowser).getOrElse {
                store.setEnabled(saved.id, false)
                return@launch form.copy(connecting = false, error = it.message)
            }
            store.test(saved).fold(
                onSuccess = { McpConnectStage.Connected(saved, it.tools) },
                onFailure = {
                    store.setEnabled(saved.id, false)
                    form.copy(connecting = false, error = it.message)
                },
            )
        }
    }

    /** Retry after failure: Proceed with the original preset current field and confirmed status. */
    fun retry() = connect()

    /**
     * Only replace secrets of non-empty fields in [secrets]; Null values retain the original secret. Only write encrypted storage, do not enter standard configuration.
     * Fields not declared in the preset snapshot are ignored to prevent arbitrary keys from being written as secrets.
     */
    fun replaceSecrets(config: McpServerConfig, secrets: Map<String, String>) {
        val declared = config.presetSnapshot?.fields?.filter { it.secret }?.map { it.id }?.toSet()
        secrets.forEach { (fieldId, value) ->
            if (value.isNotBlank() && (declared == null || fieldId in declared)) {
                store.setSecret(config.id, fieldId, value)
            }
        }
    }

    /** cancel ongoing connections/downloads; Drafts (non-secret input) are kept in the form. */
    fun cancel() {
        inFlight?.cancel()
        inFlight = null
        val form = _stage.value as? McpConnectStage.Form ?: return
        if (form.connecting) _stage.value = form.copy(connecting = false)
    }

    /** Return to directory browsing. */
    fun close() {
        cancel()
        _stage.value = McpConnectStage.Browsing
    }

    private fun launch(form: McpConnectStage.Form, block: suspend () -> McpConnectStage) {
        if (form.connecting || inFlight?.isActive == true) return
        inFlight = scope.launch {
            _stage.value = form.copy(connecting = true, error = null)
            val result = try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Preflight errors such as missing required fields also appear as failures, without bubbles or crashes.
                form.copy(connecting = false, error = e.message ?: e.javaClass.simpleName)
            }
            _stage.value = if (result is McpConnectStage.Form) {
                // Fields remain editable during connection; When finalizing, bring back the current draft (non-secret value + secret value + package acknowledgment) and don't overwrite the edit with an old snapshot in the moment you click.
                val current = _stage.value as? McpConnectStage.Form
                result.copy(
                    values = current?.values ?: result.values,
                    secretValues = current?.secretValues ?: result.secretValues,
                    needsPackageConsent = current?.needsPackageConsent ?: result.needsPackageConsent,
                )
            } else {
                result
            }
        }
    }
}
