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

/** The connection phase of guided access. The state machine of directory browsing and connection orchestration, the UI only reads this state and does not assemble URL/header/argv by itself. */
sealed interface McpConnectStage {
    /** Browsing directory (or no presets open). */
    data object Browsing : McpConnectStage

    /** A preset has been opened: fill in fields / authorize / confirm stdio package / wait for connection. */
    data class Form(
        val preset: McpPreset,
        val values: Map<String, String>,
        val secretValues: Map<String, String>,
        val connecting: Boolean,
        val needsPackageConsent: Boolean,
        val error: String?,
    ) : McpConnectStage

    /** Connection successful and enabled; tools comes from the real tools directory. */
    data class Connected(val config: McpServerConfig, val tools: List<String>) : McpConnectStage
}

/**
 * Arrange directory defaults to the connection path of an existing [McpServerStore]: fill in the fields → (authorize/confirm the package if necessary) → connect and read the tool.
 * Secrets are only stored encrypted in the store and are not entered in any logs or general configuration outside of this state.
 */
class McpConnectorState(
    private val store: McpServerStore,
    private val catalog: McpCatalog,
    private val scope: CoroutineScope,
) {
    private val _stage = MutableStateFlow<McpConnectStage>(McpConnectStage.Browsing)
    val stage: StateFlow<McpConnectStage> = _stage.asStateFlow()

    /** In-progress connection/authorization task; test using join to wait for finalization, UI to use [cancel] to abort. */
    internal var inFlight: Job? = null
        private set

    /** Open the preset and only display the fields declared by the preset; stdio contains the package and enters pending confirmation if it has not yet been confirmed. Reopening the same preset retains uncommitted non-secret drafts and discards secret drafts. */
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

    /** Update fields: Secret fields are stored separately from ordinary fields, and secrets never enter the ordinary configuration. */
    fun updateField(id: String, value: String) {
        val form = _stage.value as? McpConnectStage.Form ?: return
        val isSecret = form.preset.fields.any { it.id == id && it.secret }
        _stage.value = if (isSecret) {
            form.copy(secretValues = form.secretValues + (id to value), error = null)
        } else {
            form.copy(values = form.values + (id to value), error = null)
        }
    }

    /** Confirm the stdio package (name + exact version + source) and continue connecting. */
    fun confirmPackage() {
        val form = _stage.value as? McpConnectStage.Form ?: return
        form.preset.packageSpec?.let { store.acceptPackage(it) }
        _stage.value = form.copy(needsPackageConsent = false, error = null)
        connect()
    }

    /** No authentication / API Key / connection entry for stdio (confirmed package). OAuth uses [authorize]. */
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

    /** OAuth: After saving the configuration, go through the existing discovery/registration/PKCE process; the callback automatically reads the tool directory after getting the token. Retry/reauthorization reuses the same config id and does not generate duplicate entries. */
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

    /** Retry after failure: Use the original default current field and confirmed status. */
    fun retry() = connect()

    /**
     * Only replace secrets in non-null fields in [secrets]; null values retain the original secret. Only write encrypted storage, no normal configuration.
     * Fields not declared in the default snapshot are ignored to prevent any key from being written as a secret.
     */
    fun replaceSecrets(config: McpServerConfig, secrets: Map<String, String>) {
        val declared = config.presetSnapshot?.fields?.filter { it.secret }?.map { it.id }?.toSet()
        secrets.forEach { (fieldId, value) ->
            if (value.isNotBlank() && (declared == null || fieldId in declared)) {
                store.setSecret(config.id, fieldId, value)
            }
        }
    }

    /** Cancels a connection/download in progress; drafts (non-secret input) remain in the Form. */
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
                // Pre-checking errors such as missing mandatory fields are also presented as failures and do not flaunt.
                form.copy(connecting = false, error = e.message ?: e.javaClass.simpleName)
            }
            _stage.value = if (result is McpConnectStage.Form) {
                // Fields can still be edited while connected; the current draft (non-secret value + secret value + package confirmed) is returned when set, so that the editor is not overwritten by clicking on the current snapshot.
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
