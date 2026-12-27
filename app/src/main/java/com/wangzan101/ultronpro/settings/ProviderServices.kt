package com.wangzan101.ultronpro.settings

import com.wangzan101.ultronpro.core.model.ApiKeyText
import com.wangzan101.ultronpro.core.model.KeyPoolManager
import com.wangzan101.ultronpro.core.model.Capabilities
import com.wangzan101.ultronpro.core.model.Author
import com.wangzan101.ultronpro.core.model.ChatModel
import com.wangzan101.ultronpro.core.model.GeminiTtsModel
import com.wangzan101.ultronpro.core.model.OpenAiSpeechModel
import com.wangzan101.ultronpro.core.model.TtsCapabilities
import com.wangzan101.ultronpro.core.model.TtsModel
import com.wangzan101.ultronpro.core.model.GeminiImageModel
import com.wangzan101.ultronpro.core.model.ImageCapabilities
import com.wangzan101.ultronpro.core.model.ImageModel
import com.wangzan101.ultronpro.core.model.OpenAiImagesModel
import com.wangzan101.ultronpro.core.model.VideoEndpoint
import com.wangzan101.ultronpro.core.model.VideoModel
import com.wangzan101.ultronpro.core.model.ListFailure
import com.wangzan101.ultronpro.core.model.ListedModel
import com.wangzan101.ultronpro.core.model.Message
import com.wangzan101.ultronpro.core.model.ModelCatalog
import com.wangzan101.ultronpro.core.model.ModelEndpoint
import com.wangzan101.ultronpro.core.model.ModelError
import com.wangzan101.ultronpro.core.model.ModelListResult
import com.wangzan101.ultronpro.core.model.ModelRole
import com.wangzan101.ultronpro.core.model.ModelSession
import com.wangzan101.ultronpro.core.model.Part
import com.wangzan101.ultronpro.core.model.Role
import com.wangzan101.ultronpro.core.search.GoogleGroundingSearch
import com.wangzan101.ultronpro.core.search.WebSearch
import com.wangzan101.ultronpro.core.model.usage.ProactiveBudget
import com.wangzan101.ultronpro.core.proactive.ProactiveCall
import com.wangzan101.ultronpro.core.proactive.TargetedModel
import com.wangzan101.ultronpro.core.proactive.TriageTarget
import com.wangzan101.ultronpro.core.model.usage.Tariffs
import com.wangzan101.ultronpro.core.model.usage.UsagePurpose
import com.wangzan101.ultronpro.core.model.usage.UsageSource
import com.wangzan101.ultronpro.core.model.usage.metered
import kotlinx.coroutines.CancellationException
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.util.concurrent.TimeUnit
import com.wangzan101.ultronpro.settings.ProviderStore.GroundingTarget
import com.wangzan101.ultronpro.settings.ProviderStore.Companion.http
import com.wangzan101.ultronpro.settings.ProviderStore.Companion.modelHttp
import com.wangzan101.ultronpro.settings.ProviderStore.Companion.PROBE_ID
import com.wangzan101.ultronpro.settings.ProviderStore.Companion.PROBE_SYSTEM
import com.wangzan101.ultronpro.settings.ProviderStore.Companion.PROBE_TEXT
import com.wangzan101.ultronpro.settings.ProviderStore.Companion.PROBE_TOOL
import com.wangzan101.ultronpro.settings.ProviderStore.Companion.PROBE_MAX_TOKENS
import com.wangzan101.ultronpro.settings.ProviderStore.Companion.adapterFor
import com.wangzan101.ultronpro.settings.ProviderStore.Companion.get

// Service provider storage: active task metering, search grounding, voice and image models, detection and column models
/**
 * Models for active capabilities: lightweight models, and main models when not available; Usage is recorded under [UsagePurpose.Proactive].
 * Before each request, only the proactive capability checks its own daily budget (see [ProactiveBudget]); if not checked, it does not occupy the service provider's daily budget.
 */
fun ProviderStore.proactiveModel(session: ModelSession = ModelSession.fresh(), call: ProactiveCall = ProactiveCall.Triage): ChatModel? =
    proactiveTargeted(call, session)?.model

/** [proactiveModel] Actual service providers and models used (also lightweight first, then main models); No model creation, no key read. Users are asked to confirm the interface accordingly. */
fun ProviderStore.proactiveTarget(): TriageTarget? = proactiveConfig()?.let { (_, cfg) -> targetOf(cfg) }

/**
 * The model of active capability (same as [proactiveModel]), along with the service provider and model corresponding to the configuration used to build it: both come from the same one-time read configuration.
 * Before sending a request, check for consent on this target; even if you switch models midway, the notification text won't be sent to the one who hasn't consented.
 * [call] Which kind of request should be sent this time: the reply limit will follow it (see [ProactiveModelSetup]). No default value: If you miss it, the ones with long recovery will quietly use the short cap.
 */
fun ProviderStore.proactiveTargeted(call: ProactiveCall, session: ModelSession = ModelSession.fresh()): TargetedModel? =
    proactiveConfig()?.let { (role, cfg) ->
        TargetedModel(targetOf(cfg), meteredWith(cfg, role, session, UsagePurpose.Proactive, { checkProactiveBudget() }, call, { _, started -> checkProactiveRetry(started) }))
    }

/** The configuration for active capabilities and its purpose: lightweight model, and when not available, use the main model. Read configuration only once. */
internal fun ProviderStore.proactiveConfig(): Pair<ModelRole, ProviderConfig>? =
    configFor(ModelRole.Light)?.let { ModelRole.Light to it } ?: configFor(ModelRole.Main)?.let { ModelRole.Main to it }

internal fun ProviderStore.targetOf(cfg: ProviderConfig) = TriageTarget(cfg.providerId, provider(cfg.providerId)?.name ?: cfg.name, cfg.model)

/** Build the model using [cfg] (the configuration retrieved according to [[role]) and set the metering. [effortOverride] is the thinking level of each group member. */
internal fun ProviderStore.meteredWith(
    cfg: ProviderConfig, role: ModelRole, session: ModelSession, purpose: UsagePurpose, beforeCall: (UsageSource) -> Unit,
    call: ProactiveCall = ProactiveCall.Triage,
    beforeRetry: (UsageSource, Int) -> Unit = { _, _ -> },
    effortOverride: String? = null,
    useRoleEffort: Boolean = true,
): ChatModel {
    val p = provider(cfg.providerId)
    val listed = listedOf(cfg)
    val source = UsageSource(cfg.providerId, p?.name ?: cfg.name, cfg.model, purpose,
        tariff = Tariffs.forEndpoint(adapterFor(cfg, listed?.endpoint).second))
    val settings = p?.contextSettings?.get(cfg.model)
    val configured = if (settings == null) cfg.copy(capabilities = cfg.capabilities.copy(
        compactionEveryRounds = TEMP_COMPACTION_EVERY_ROUNDS,
    )) else cfg.copy(capabilities = cfg.capabilities.copy(
        contextTokens = settings.windowTokens ?: cfg.capabilities.contextTokens,
        compactionTriggerTokens = settings.triggerTokens,
        compactionEveryRounds = TEMP_COMPACTION_EVERY_ROUNDS,
    ))
    val roleEffort = if (useRoleEffort) effortOverride ?: _roles.value.reasoningEffort(role) else effortOverride
    // Proactive ability: Think to the lowest level specified by the service provider; The two types of requests with short replies have separate limits (see ProactiveModelSetup)
    val (effort, cap) = if (purpose == UsagePurpose.Proactive) {
        ProactiveModelSetup.of(adapterFor(cfg, listed?.endpoint).first, ReasoningOptions.of(cfg, listed), roleEffort, call)
    } else roleEffort to null
    return modelFactory(configured, apiKey(cfg.id), listed?.endpoint, ClientSetup(
        headers(p?.sessionHeader, session), maxOutputTokens = cap, reasoningEffort = effort,
        thinkingTypes = listed?.thinkingTypes, readTimeoutSeconds = settings?.readTimeoutSeconds,
        serviceTier = p?.requestedServiceTier(cfg.model, listed?.endpoint),
        promptCacheKey = session.id,
    )).metered(source, usage, beforeRetry = beforeRetry, beforeCall = beforeCall)
}

/**
 * Active ability calls only check its own daily budget: the entire hard limit (Token limit, and the maximum number of requests calculated by it, see [ProactiveBudget.check]).
 * Determine only part of it, which is [com.wangzan101.ultronpro.proactive.TriageRunner] stopping first, not here.
 */
internal fun ProviderStore.checkProactiveBudget() = ProactiveBudget.check(proactiveUsage(), proactiveLimit(), proactiveCalls())

/**
 * Before sending another request in the same call: the [started] that have already been sent this call have not yet been recorded in the ledger, plus check again.
 * Otherwise, when only the last quota remains, compatibility retries in one call will push the limit over the number of attempts.
 */
internal fun ProviderStore.checkProactiveRetry(started: Int) =
    ProactiveBudget.check(proactiveUsage(), proactiveLimit(), proactiveCalls() + started)

/** Returns a stored Gemini Developer API key (`Kind.Gemini` only). */
fun ProviderStore.geminiDeveloperApiKey(): String? = synchronized(this) { geminiDeveloperKey()?.second }

/**
 * When the decision model does not fill in a separate key, it borrows the Gemini provider's key pool: one is taken now, the next is replaced if rejected.
 * Which company to borrow from is decided at the same place as [geminiDeveloperApiKey]; No available Gemini service providers are null.
 */
fun ProviderStore.geminiDeveloperKeyRotation(): ProviderKeyRotation? =
    synchronized(this) { geminiDeveloperKey()?.first }?.let(::keyRotation)

/**
 * Borrow the key from which Gemini service provider: use the main model provider if it's Gemini; otherwise, find the first one in order.
 * When storing multiple keys (commas, semicolons, line breaks together; settings pages and pasting can be these styles), only one is selected from the pool,
 * Don't treat the whole string as a single handful; No available for null.
 * The one you take out should look like a real Key (without spaces or tabs): it's a whole string that wasn't separated when pasting,
 * You can't treat half of it as a single shipment, and this family doesn't need it.
 */
private fun ProviderStore.geminiDeveloperKey(): Pair<String, String>? {
    fun stored(providerId: String): String? =
        providerKeys(providerId).firstOrNull()?.takeIf { key -> key.all { ch -> ch.code in 33..126 } }
    val mainCfg = configFor(ModelRole.Main)
    if (mainCfg?.kind == ProviderConfig.Kind.Gemini) stored(mainCfg.providerId)?.let { return mainCfg.providerId to it }
    return _providers.value.asSequence()
        .filter { it.kind == ProviderConfig.Kind.Gemini }
        .firstNotNullOfOrNull { p -> stored(p.id)?.let { p.id to it } }
}

internal fun ProviderStore.resolveGrounding(): GroundingTarget? {
    val cfg = configFor(ModelRole.Main) ?: return null
    val p = provider(cfg.providerId)
    val providerName = p?.name?.ifBlank { null } ?: ProviderConnection.displayName(cfg)
    val endpoint = listedOf(cfg)?.endpoint
    val (kind, baseUrl) = adapterFor(cfg, endpoint)
    return when (kind) {
        ProviderConfig.Kind.Gemini -> {
            val key = apiKey(cfg.id)?.trim().orEmpty()
            val cleanModel = cfg.model.trim().removePrefix("models/").trim()
            val cleanBase = baseUrl.trim()
            val validUrl = cleanBase.isNotEmpty() &&
                cleanModel.isNotEmpty() &&
                (cleanBase.trimEnd('/') + "/v1beta/models/$cleanModel:generateContent").toHttpUrlOrNull() != null
            if (key.isBlank() || !ApiKeyText.isHeaderLegal(key) || !validUrl) {
                GroundingTarget.Unsupported(providerName)
            } else {
                GroundingTarget.Gemini(providerName, cleanBase, key, cfg.model, p?.sessionHeader, cfg.providerId)
            }
        }
        else -> GroundingTarget.Unsupported(providerName)
    }
}

/** Whether Google Search grounding is available for the active main model. */
fun ProviderStore.groundingStatus(): GroundingStatus = when (val target = resolveGrounding()) {
    null -> GroundingStatus(available = false, providerName = null)
    is GroundingTarget.Unsupported -> GroundingStatus(available = false, providerName = target.providerName)
    is GroundingTarget.Gemini -> GroundingStatus(available = true, providerName = target.providerName)
}

/** Builds a Google Search grounding client for the main model, or null when unsupported/unconfigured. */
fun ProviderStore.googleGroundingSearch(session: ModelSession = ModelSession.fresh()): WebSearch? =
    when (val target = resolveGrounding()) {
        null, is GroundingTarget.Unsupported -> null
        is GroundingTarget.Gemini -> {
            val pool = keyRotation(target.providerId)
            GoogleGroundingSearch.forGemini(
                baseUrl = target.baseUrl,
                apiKey = target.apiKey,
                model = target.model,
                client = http,
                headers = headers(target.sessionHeader, session),
                keySupplier = pool?.nextKey,
                keyLedger = pool?.keyLedger,
            )
        }
    }

/**
 * Sound model: address, key, request header for this service provider; No dialogue model metrics are applied (reading usage is recorded separately by the caller).
 * Null if the service provider does not exist or the address is invalid. Synthesis is slower than a sentence, and the read timeout is set to 120 seconds.
 */
fun ProviderStore.ttsModel(choice: VoiceChoice, capabilities: TtsCapabilities): TtsModel? {
    val p = provider(choice.providerId) ?: return null
    val model = choice.model.trim()
    if (p.baseUrl.trim().toHttpUrlOrNull() == null) return null
    val client = modelHttp.newBuilder().readTimeout(120, TimeUnit.SECONDS).build()
    val header = headers(p.sessionHeader, ModelSession.fresh())
    // When the service provider stores multiple keys, each time they combine one from the cash pool and the rejection (429/401/403) is recorded and exchanged for the next one
    val pool = keyRotation(p.id)
    val key = pool?.nextKey?.invoke() ?: providerKeys(p.id).firstOrNull()
    return when (choice.protocol) {
        TtsProtocol.OpenAiSpeech -> OpenAiSpeechModel(p.baseUrl, key, model, capabilities, client, header,
            keySupplier = pool?.nextKey, keyLedger = pool?.keyLedger)
        TtsProtocol.GeminiTts -> GeminiTtsModel(p.baseUrl, key.orEmpty(), model, capabilities, client, header,
            keySupplier = pool?.nextKey, keyLedger = pool?.keyLedger)
        TtsProtocol.AndroidSystem -> null
    }
}

/**
 * Can this service provider provide images? When identifying a company ([Vendors.of]), follow the service provider's list: only if the list states 'image output' (a company that can only chat will not be considered capable of producing images);
 * Unrecognized custom addresses (relay, self-created) may be forwarded to the image, and the interface says OpenAI/Gemini will continue to let users choose as usual.
 */
fun Provider.canGenerateImages(): Boolean = Vendors.of(this)?.let { it.imageFor(this) != null }
    ?: (kind == ProviderConfig.Kind.OpenAiCompat || kind == ProviderConfig.Kind.Gemini || kind == ProviderConfig.Kind.OpenAiResponses)

/** Which interface does an existing provider use when issuing images: the type specified in the provider's list; Custom addresses for Gemini go to Gemini Images, others to OpenAI Images. */
fun Provider.imageProtocol(): ImageProtocol = Vendors.of(this)?.imageFor(this)?.protocol
    ?: if (kind == ProviderConfig.Kind.Gemini) ImageProtocol.GeminiImage else ImageProtocol.OpenAiImages

/**
 * The model used for image generation. [choice] When pointing to a service added by the user on the image page, select the address and key for which service ([[settings]);
 * Otherwise, retrieve the added service provider (address, Key, request header). Do not apply dialogic model metrics (image usage is recorded separately by the caller).
 * Null when the service or model is missing or the service provider cannot produce the drawing. The image is slower than a sentence, with a readout time set to 180 seconds.
 */
fun ProviderStore.imageModel(choice: ImageChoice, capabilities: ImageCapabilities, settings: ImageModelSettings? = null): ImageModel? {
    if (choice.model.isBlank()) return null
    val client = modelHttp.newBuilder().readTimeout(180, TimeUnit.SECONDS).build()
    settings?.service(choice.providerId)?.let { service ->
        val key = settings.serviceKey(service.id)
        val header = headers(null, ModelSession.fresh())
        return when (service.protocol) {
            ImageProtocol.OpenAiImages -> OpenAiImagesModel(service.baseUrl, key, choice.model, capabilities, client, header)
            ImageProtocol.GeminiImage -> GeminiImageModel(service.baseUrl, key.orEmpty(), choice.model, capabilities, client, header)
            else -> com.wangzan101.ultronpro.core.model.VendorImageModel(service.protocol.dialect!!, service.baseUrl, key, choice.model, capabilities, client, header)
        }
    }
    val p = provider(choice.providerId)?.takeIf { it.canGenerateImages() } ?: return null
    val header = headers(p.sessionHeader, ModelSession.fresh())
    // When the service provider holds multiple keys, each time one is generated from the cash withdrawal pool, and if rejected (429/401/403), the account is recorded and the next one is exchanged; A string of keys is never sent out as a single hand
    val pool = keyRotation(p.id)
    val key = pool?.nextKey?.invoke() ?: providerKeys(p.id).firstOrNull()
    return when (p.imageProtocol()) {
        ImageProtocol.OpenAiImages -> OpenAiImagesModel(p.baseUrl, key, choice.model, capabilities, client, header,
            keySupplier = pool?.nextKey, keyLedger = pool?.keyLedger)
        ImageProtocol.GeminiImage -> GeminiImageModel(p.baseUrl, key.orEmpty(), choice.model, capabilities, client, header,
            keySupplier = pool?.nextKey, keyLedger = pool?.keyLedger)
        else -> com.wangzan101.ultronpro.core.model.VendorImageModel(p.imageProtocol().dialect!!, p.baseUrl, key, choice.model, capabilities, client, header,
            keySupplier = pool?.nextKey, keyLedger = pool?.keyLedger)
    }
}

/**
 * Model for video generation: Only build a service that can generate video ([VideoProviders.resolve] is Ready).
 * Added service providers retrieve their address, key, and request header; Services added on the video page take the address and key stored in [settings].
 * Protocol and model capabilities are determined by the selected [com.wangzan101.ultronpro.core.model.VideoBackend].
 * Do not apply dialogue model metrics. No Key or if Key contains characters that cannot be placed in the request header are null. Both submission and polling are short requests, and the results are downloaded separately.
 */
fun ProviderStore.videoModel(choice: VideoChoice?, settings: VideoSettings? = null): VideoModel? {
    val ready = VideoProviders.resolve(choice, providers.value, settings?.state?.value?.services.orEmpty())
        as? VideoSelection.Ready ?: return null
    val target = ready.target
    val p = target.provider
    val pool = p?.let { keyRotation(it.id) }
    val raw = if (p == null) settings?.serviceKey(target.id) else pool?.nextKey?.invoke() ?: providerKeys(p.id).firstOrNull()
    val key = raw?.trim()?.takeIf { it.isNotEmpty() && ApiKeyText.isHeaderLegal(it) } ?: return null
    val client = modelHttp.newBuilder().readTimeout(60, TimeUnit.SECONDS).build()
    val header = headers(p?.sessionHeader, ModelSession.fresh())
    return target.backend.create(VideoEndpoint(target.baseUrl.trim(), key, ready.model, client, header, pool?.nextKey, pool?.keyLedger))
}

/**
 * After the user confirms testing the specified model, they build [model] according to the adapter and request header for the real task,
 * Bring a parameter-free tool ([PROBE_TOOL]), ask it to call it; Replies are limited to very short (if the agreement allows, see [buildModel]).
 * The tool call was returned as [ProbeResult.ToolCalled], only the reply was [ProbeResult.NoToolCall], and the request failed with the server's error returned as is.
 * Unmeasurable: These tokens are not used for any purpose. The session number is new and does not belong to any conversation. Timeout is handled by the calling square tube.
 */
suspend fun ProviderStore.probe(
    kind: ProviderConfig.Kind, baseUrl: String, apiKey: String?, sessionHeader: String?,
    model: String, endpoint: ModelEndpoint?, caps: Capabilities,
    providerId: String = "",
): ProbeResult {
    val probeKey = apiKey?.let { KeyPoolManager.shared.parseKeys(it).firstOrNull() ?: it }
    val cfg = ProviderConfig(PROBE_ID, kind, baseUrl, model, caps.copy(toolCalls = true), providerId = providerId)
    val session = ModelSession.fresh()
    val m = modelFactory(cfg, probeKey, endpoint, ClientSetup(headers(sessionHeader, session), PROBE_MAX_TOKENS, promptCacheKey = session.id))
    return try {
        val reply = m.complete(PROBE_SYSTEM, listOf(Message(Role.User, listOf(Part.Text(PROBE_TEXT)), Author.UltronPro)), listOf(PROBE_TOOL))
        if (reply.parts.any { it is Part.ToolCall }) ProbeResult.ToolCalled else ProbeResult.NoToolCall
    } catch (e: ModelError) {
        ProbeResult.Failed(e)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        ProbeResult.Failed(ModelError.BadResponse(e.message.orEmpty(), e))
    }
}

/** The most recent model listed by the service provider (specifically specified interfaces, clearly stated ways of thinking, etc.); Each time a model is created, it is checked on the spot; if relisted, the new one is used. */
internal fun ProviderStore.listedOf(cfg: ProviderConfig): ListedModel? =
    provider(cfg.providerId)?.models?.firstOrNull { it.id == cfg.model }

/** List the available models for this provider (see [ModelCatalog]); If it does not belong to any conversation, the conversation header is declared with a new session number. */
suspend fun ProviderStore.listModels(kind: ProviderConfig.Kind, baseUrl: String, apiKey: String?, sessionHeader: String? = null): ModelListResult {
    val probeKey = apiKey?.let { KeyPoolManager.shared.parseKeys(it).firstOrNull() ?: it }
    val listed = modelLister(kind, baseUrl, probeKey, headers(sessionHeader, ModelSession.fresh()))
    // This company does not provide a list, or the list is empty: use the built-in model list from this company. Failures like 'Key Miss' or 'Unable to Connect' are honest, without overwriting the list
    val noList = (listed as? ModelListResult.Failed)?.reason == ListFailure.NotSupported || (listed as? ModelListResult.Ok)?.models?.isEmpty() == true
    if (!noList) return listed
    return com.wangzan101.ultronpro.core.model.ModelFacts.listed(baseUrl)?.let { ModelListResult.Ok(it, fromCatalog = true) } ?: listed
}

/** Relist a model of an already connected service provider: using the stored Key; Use access tokens for subscription login (replace them with new ones when they are about to expire). */
suspend fun ProviderStore.listModels(p: Provider): ModelListResult {
    if (p.kind != ProviderConfig.Kind.ChatGpt && p.kind != ProviderConfig.Kind.Xai) {
        val key = activeApiKey(p.id) ?: providerKeys(p.id).firstOrNull()
        return listModels(p.kind, p.baseUrl, key, p.sessionHeader)
    }
    val token = try {
        if (p.kind == ProviderConfig.Kind.ChatGpt) tokensFor(p.id).get(fresh = false) else accountTokensFor(p.id).get(fresh = false)
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (e: ModelError.SignInExpired) {
        return ModelListResult.Failed(ListFailure.Auth)
    } catch (e: ModelError) {
        return ModelListResult.Failed(if (e is ModelError.Network || e is ModelError.Proxy) ListFailure.of(e) else ListFailure.Server)
    }
    val base = provider(p.id)?.baseUrl ?: p.baseUrl
    return listModels(p.kind, base, token, p.sessionHeader)
}
