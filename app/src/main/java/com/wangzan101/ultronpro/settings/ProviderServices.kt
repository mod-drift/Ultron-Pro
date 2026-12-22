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

// Service provider storage: active mission measurement, search site, voice and image model, detection and column model
/**
 * Model used for active abilities: lightweight model, main model is used when not available; the usage is recorded under the name [UsagePurpose.Proactive].
 * Only the active capacity ' s own daily budget (see [ProactiveBudget]) is checked before each request, and neither does it represent the daily budget of the service provider.
 */
fun ProviderStore.proactiveModel(session: ModelSession = ModelSession.fresh(), call: ProactiveCall = ProactiveCall.Triage): ChatModel? =
    proactiveTargeted(call, session)?.model

/** [proactiveModel] The service provider and model that will actually be used (also lightweight first, then the main model); no model is built, no Key is read. The interface asks the user to confirm accordingly. */
fun ProviderStore.proactiveTarget(): TriageTarget? = proactiveConfig()?.let { (_, cfg) -> targetOf(cfg) }

/**
 * The active capability model (same as [proactiveModel]), together with the service provider and model corresponding to the configuration used to build it: both come from the same read configuration.
 * Check the target for approval before sending the request. If the model is changed in the middle, the notification text will not be sent to the one that has not agreed.
 * [call] is what kind of request to send this time: the upper limit of the reply is determined by it (see [ProactiveModelSetup]). There is no default value: if you leave it out, the long reply types will secretly use the short upper limit.
 */
fun ProviderStore.proactiveTargeted(call: ProactiveCall, session: ModelSession = ModelSession.fresh()): TargetedModel? =
    proactiveConfig()?.let { (role, cfg) ->
        TargetedModel(targetOf(cfg), meteredWith(cfg, role, session, UsagePurpose.Proactive, { checkProactiveBudget() }, call, { _, started -> checkProactiveRetry(started) }))
    }

/** The configuration used for the active ability and its purpose: lightweight model, use the main model when not available. Read configuration only once. */
internal fun ProviderStore.proactiveConfig(): Pair<ModelRole, ProviderConfig>? =
    configFor(ModelRole.Light)?.let { ModelRole.Light to it } ?: configFor(ModelRole.Main)?.let { ModelRole.Main to it }

internal fun ProviderStore.targetOf(cfg: ProviderConfig) = TriageTarget(cfg.providerId, provider(cfg.providerId)?.name ?: cfg.name, cfg.model)

/** Use [cfg] (the configuration taken out by pressing [role]) to build a model and set up the measurement. [effortOverride] is the thinking gear of each member of the group. */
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
    // Active ability: Consider taking the lowest level specified by the service provider; set an upper limit for the two requests with short responses (see ProactiveModelSetup)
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
 * The active ability call only checks its own daily budget: the entire hard upper limit (Token upper limit, and the upper limit of the number of requests calculated following it, see [ProactiveBudget.check]).
 * Only part of it is used for judgment, that is [com.wangzan101.ultronpro.proactive.TriageRunner]. Stop yourself first, not here.
 */
internal fun ProviderStore.checkProactiveBudget() = ProactiveBudget.check(proactiveUsage(), proactiveLimit(), proactiveCalls())

/**
 * Before sending another request in the same call: [started] that have been sent in this call have not been recorded in the ledger, add them and check again.
 * Otherwise, when there is only the last quota left, compatible retries in one call will push the upper limit.
 */
internal fun ProviderStore.checkProactiveRetry(started: Int) =
    ProactiveBudget.check(proactiveUsage(), proactiveLimit(), proactiveCalls() + started)

/** Returns a stored Gemini Developer API key (`Kind.Gemini` only). */
fun ProviderStore.geminiDeveloperApiKey(): String? = synchronized(this) { geminiDeveloperKey()?.second }

/**
 * When the decision-making model does not fill in a separate Key, it borrows the key pool of the Gemini service provider: take one now, and replace it with the next one if it is rejected.
 * Which one to borrow is determined by the same place as [geminiDeveloperApiKey]; if there is no available Gemini service provider, it is null.
 */
fun ProviderStore.geminiDeveloperKeyRotation(): ProviderKeyRotation? =
    synchronized(this) { geminiDeveloperKey()?.first }?.let(::keyRotation)

/**
 * Borrow which key from which Gemini service provider: If the main model is Gemini, use it, otherwise go to the first one in order.
 * When there are multiple Keys stored (comma, semicolon, newline connected, settings page and paste may be written in these ways), only take one from the pool.
 * Do not send the entire string as a handful; null if not available.
 * The one taken out should also look like a real Key (without spaces, tabs, etc.): it is the entire string that was not separated when pasted.
 * One of them cannot be used as a single dispatch, and this family is not.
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
 * Sound model: The address, key, and request header are taken from this service provider; the measurement of the conversation model is not included (the reading usage is separately recorded by the caller).
 * It is null when the service provider does not exist or the address is illegal. Synthesis is slower than a sentence, and the read timeout is set to 120 seconds.
 */
fun ProviderStore.ttsModel(choice: VoiceChoice, capabilities: TtsCapabilities): TtsModel? {
    val p = provider(choice.providerId) ?: return null
    val model = choice.model.trim()
    if (p.baseUrl.trim().toHttpUrlOrNull() == null) return null
    val client = modelHttp.newBuilder().readTimeout(120, TimeUnit.SECONDS).build()
    val header = headers(p.sessionHeader, ModelSession.fresh())
    // The service provider kept more Key than one in the current pool, and was denied the right account for the next one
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
 * Can this service provider produce pictures? When you can identify which one ([Vendors.of]) it is, please look at the service provider list: only if it is written on the list that it can produce pictures (a company that can only chat will not be regarded as being able to produce pictures);
 * Unrecognized custom addresses (transit, self-created) can be forwarded to the image, and the interface says OpenAI / Gemini is still available for users to choose.
 */
fun Provider.canGenerateImages(): Boolean = Vendors.of(this)?.let { it.imageFor(this) != null }
    ?: (kind == ProviderConfig.Kind.OpenAiCompat || kind == ProviderConfig.Kind.Gemini || kind == ProviderConfig.Kind.OpenAiResponses)

/** What interface does a service provider have to use to map out: the type of interface that the service provider lists; the custom address for Gemini to go to Gemini images; the rest to go to OpenAI Images? */
fun Provider.imageProtocol(): ImageProtocol = Vendors.of(this)?.imageFor(this)?.protocol
    ?: if (kind == ProviderConfig.Kind.Gemini) ImageProtocol.GeminiImage else ImageProtocol.OpenAiImages

/**
 * Model for image generation. [choice] When pointing to the service added by the user on the picture page, the address and Key are taken from that service ([settings]);
 * Otherwise, get the added service provider (address, Key, request header). The measurement of the conversation model is not included (the image usage is separately recorded by the caller).
 * It is null when the service or model is missing and the service provider cannot produce the drawing. The image is slower than a sentence, and the read timeout is set to 180 seconds.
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
    // The service provider has more than one Key in the current pool, and has been denied a check-in; the whole series of Keys is never sent as a single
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
 * Model for video generation: Only build if you choose a service that can generate videos ([VideoProviders.resolve] is Ready).
 * The added service provider will get its address, Key, and request header; the service added on the video page will get the address and Key stored in [settings].
 *Protocol and model capabilities are determined by the selected [com.wangzan101.ultronpro.core.model.VideoBackend].
 * Does not apply to the measurement of dialogue models. It is null when there is no Key or the Key contains characters that cannot be put into the request header. Submission and polling are both short requests, and the results are downloaded separately.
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
 * After the user confirms the specified model for testing, [model] is built according to the adapter and request header of the real task,
 * Take a parameterless tool ([PROBE_TOOL]) and ask it to be called; the reply is limited to a short time (protocol allows, see [buildModel]).
 * The tool call returned is [ProbeResult.ToolCalled], and the only response is [ProbeResult.NoToolCall]. If the request fails, the server error will be returned as is.
 * Unmeasured: These tokens do not belong to any purpose. Use a new session number that does not belong to any conversation. Timeouts are managed by the caller.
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

/** This model was last listed by the service provider (individually specified interfaces, stated thinking methods, etc.); check it every time you build a model, and use the new one if it is re-listed. */
internal fun ProviderStore.listedOf(cfg: ProviderConfig): ListedModel? =
    provider(cfg.providerId)?.models?.firstOrNull { it.id == cfg.model }

/** Lists the available models for this service provider (see [ModelCatalog]); does not belong to any conversation, declares the session header with a new session number. */
suspend fun ProviderStore.listModels(kind: ProviderConfig.Kind, baseUrl: String, apiKey: String?, sessionHeader: String? = null): ModelListResult {
    val probeKey = apiKey?.let { KeyPoolManager.shared.parseKeys(it).firstOrNull() ?: it }
    val listed = modelLister(kind, baseUrl, probeKey, headers(sessionHeader, ModelSession.fresh()))
    // This one does not provide a list, or it does not: using the list of the models that are built in. Key is not right, cannot be connected to such failures, and does not cover it with the list
    val noList = (listed as? ModelListResult.Failed)?.reason == ListFailure.NotSupported || (listed as? ModelListResult.Ok)?.models?.isEmpty() == true
    if (!noList) return listed
    return com.wangzan101.ultronpro.core.model.ModelFacts.listed(baseUrl)?.let { ModelListResult.Ok(it, fromCatalog = true) } ?: listed
}

/** Relist a model of the connected service provider: use the saved Key; use the access token for subscription login (replace with a new one if it is about to expire). */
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
