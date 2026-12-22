package com.wangzan101.ultronpro.settings

import com.wangzan101.ultronpro.core.agent.GroupPool
import com.wangzan101.ultronpro.core.agent.PoolMember
import com.wangzan101.ultronpro.core.agent.RetryingChatModel
import com.wangzan101.ultronpro.core.model.MemberKey
import com.wangzan101.ultronpro.core.model.ModelGroup
import com.wangzan101.ultronpro.core.model.AnthropicModel
import com.wangzan101.ultronpro.core.model.BearerToken
import com.wangzan101.ultronpro.core.model.ChatModel
import com.wangzan101.ultronpro.core.model.ClientHeaders
import com.wangzan101.ultronpro.core.model.GeminiModel
import com.wangzan101.ultronpro.core.model.ModelEndpoint
import com.wangzan101.ultronpro.core.model.ModelError
import com.wangzan101.ultronpro.core.model.ModelFacts
import com.wangzan101.ultronpro.core.model.OutputLimit
import com.wangzan101.ultronpro.core.model.ModelRole
import com.wangzan101.ultronpro.core.model.ModelSession
import com.wangzan101.ultronpro.core.model.OpenAiCompatModel
import com.wangzan101.ultronpro.core.model.ResponsesModel
import com.wangzan101.ultronpro.core.miniapp.PageValues
import com.wangzan101.ultronpro.core.model.usage.UsagePurpose
import com.wangzan101.ultronpro.core.model.usage.UsageSource
import com.wangzan101.ultronpro.core.model.usage.metered
import java.util.concurrent.TimeUnit
import com.wangzan101.ultronpro.settings.ProviderStore.Companion.http
import com.wangzan101.ultronpro.settings.ProviderStore.Companion.XAI_ACCOUNT
import com.wangzan101.ultronpro.settings.ProviderStore.Companion.adapterFor
import com.wangzan101.ultronpro.settings.ProviderStore.Companion.get

// Service provider storage: development of searchable models and alternative chains by use, configuration and model group
/**
 * The actual configuration used for this purpose; null when not selected or not used. Click to view the image mark and push it out, regardless of whether the stored list data has been written:
 * Always true when selected individually as a view model; group members and other uses are based on [ModelOptions.seesImages] - what the user has said on this model shall prevail.
 * It's not like it's the same configuration (selecting the same model, or "using the main model"), but it's the same thing. It's just like the screenshots that are attached to it, and there's no need to set up another one.
 */
fun ProviderStore.configFor(role: ModelRole): ProviderConfig? = configFor(role, _roles.value)

/** Resolve representative configuration against a valid role selection; conversation overrides will not be written back to global roles. */
internal fun ProviderStore.configFor(role: ModelRole, choices: RoleChoices): ProviderConfig? {
    // Group press "Pilot enabler" to represent the interface; the real route is in primaryModelFor by members
    val id = choices.resolveConfig(role)
        ?: choices.resolveGroup(role)?.let(::group)?.enabledMembers?.firstOrNull()?.configId ?: return null
    val cfg = configById(id) ?: return null
    val visionConfigId = choices.resolveConfig(ModelRole.Vision)
    return cfg.withEffectiveVision(provider(cfg.providerId), visionConfigId,
        forceVision = role == ModelRole.Vision && visionConfigId != null)
}

/** Whether an overlay can still be used as the main model at this moment; invalid overlays are retained in the file next to the dialog, and are only returned to the global during parsing. */
fun ProviderStore.usableMainChoice(choice: ModelChoice?): ModelChoice? = when (choice) {
    is ModelChoice.Model -> choice.takeIf { c ->
        _configs.value.any { it.id == c.configId && it.canUseForChat() && it.capabilities.toolCalls }
    }
    is ModelChoice.Group -> choice.takeIf { groupUsable(it.groupId, ModelRole.Main) }
    null -> null
}

/**
 * The only coverage parsing entry shared by main model, SameAsMain, fallback and prompt metadata.
 * [mainEffort] is the main model thinking slot that talks about its own, replacing the global primary model slot (the use of the "master model" follows it); null follows the global context.
 * [effortCap] Pass through the last gear of each application again (for example, AI phone lowers the slower gear); if the application without a gear is passed in, null will be passed in.
 */
internal fun ProviderStore.effectiveRoles(
    mainOverride: ModelChoice? = null,
    mainEffort: String? = null,
    effortCap: ((String?) -> String?)? = null,
): RoleChoices {
    val current = _roles.value.let { r ->
        if (mainEffort == null) r else r.copy(reasoningEfforts = r.reasoningEfforts + (ModelRole.Main to mainEffort))
    }.let { r ->
        if (effortCap == null) r
        else r.copy(reasoningEfforts = ModelRole.entries.mapNotNull { role -> effortCap(r.reasoningEfforts[role])?.let { role to it } }.toMap())
    }
    return when (val usable = usableMainChoice(mainOverride)) {
        is ModelChoice.Model -> current.copy(main = usable.configId, mainGroup = null)
        is ModelChoice.Group -> current.copy(main = null, mainGroup = usable.groupId)
        null -> current
    }
}

/** The main model gives the home if it has not yet passed the test; use the same coverage resolution as this run. */
fun ProviderStore.untestedMainProvider(mainOverride: ModelChoice? = null): Provider? {
    val choices = effectiveRoles(mainOverride)
    val cfg = configFor(ModelRole.Main, choices) ?: return null
    val candidates = choices.resolveGroup(ModelRole.Main)?.let(::group)?.enabledMembers
        ?.mapNotNull { m -> _configs.value.firstOrNull { it.id == m.configId } } ?: listOf(cfg)
    return candidates.firstNotNullOfOrNull { c -> provider(c.providerId)?.takeIf { it.untested(c.model) } }
}

/**
 * The model used for this purpose comes with its own backup chain and retry: the only entrance to the callable model is built in the App (active capability [proactiveModel]).
 * Use it directly for one-time calls (call summary, small application, teaching ULTRON-PRO, application classification...): if there is a temporary failure (current limiting, 5xx, network), try again on the same model first.
 * After giving up, change to the next one on the backup chain, the rules are the same as the main cycle of the task ([RetryingChatModel]). It is null when not selected or not used.
 * Use [primaryModelFor] to manage the backup chain and retries (task main loop, front desk) by yourself, so as to avoid having two layers of retries.
 */
fun ProviderStore.modelFor(
    role: ModelRole,
    session: ModelSession = ModelSession.fresh(),
    mainOverride: ModelChoice? = null,
    mainEffort: String? = null,
): ChatModel? {
    val primary = primaryModelFor(role, session, mainOverride, mainEffort) ?: return null
    return RetryingChatModel(listOf(primary) + fallbackChain(role, session, mainOverride, mainEffort))
}

/**
 * The model selected for this purpose is itself measured, free of backup and retry; null is not selected, if not used. The image and light call in the name of [role] is used to mark the main model
 * The service provider and model are configured as the main model. Only the service chain is provided to yourself, where you try again (mission snapshots, front desk); and [modelFor] is used elsewhere.
 * Return to [GroupPool] when a model group is selected: members are measured individually, and the group itself is only responsible for selection and transfer.
 * [session] is the conversation to which this call belongs (the models built in the same conversation are all given to the same one); the service provider declares the session header, and every request carries it.
 */
fun ProviderStore.primaryModelFor(
    role: ModelRole,
    session: ModelSession = ModelSession.fresh(),
    mainOverride: ModelChoice? = null,
    mainEffort: String? = null,
    effortCap: ((String?) -> String?)? = null,
): ChatModel? {
    val choices = effectiveRoles(mainOverride, mainEffort, effortCap)
    // This use must be satisfied whether the group is from the dialogue coverage or from global settings (e.g., Vision can be viewed by at least one member).
    choices.resolveGroup(role)?.let(::group)?.let { group ->
        if (!groupUsable(group, role)) return null
        return groupModelFor(role, group, session, choices)
    }
    val cfg = configFor(role, choices) ?: return null
    val effort = choices.reasoningEffort(role)?.takeIf { ReasoningOptions.of(cfg, listedOf(cfg))?.levels?.contains(it) == true }
    return meteredWith(cfg, role, session, UsagePurpose.of(role), {},
        effortOverride = effort, useRoleEffort = false)
}

/**
 * [primaryModelFor] For the model built for this purpose, how long can a request wait at most (milliseconds): configure a separate read timeout and click it (slow local inference can be adjusted larger, #295),
 * What is not set is the global default; when a model group is selected, the longest among the enabled members will be used (it can wait for any member to be transferred to). The analysis is the same as [primaryModelFor], and it will be null when the model cannot be built.
 */
fun ProviderStore.readTimeoutMsFor(role: ModelRole): Long? {
    val choices = effectiveRoles()
    val configs = choices.resolveGroup(role)?.let(::group)?.let { g ->
        if (!groupUsable(g, role)) return null
        g.members.filter { it.enabled }.mapNotNull { m -> _configs.value.firstOrNull { it.id == m.configId }?.takeIf { provider(it.providerId) != null } }
    } ?: listOfNotNull(configFor(role, choices))
    return configs.maxOfOrNull { cfg ->
        val seconds = provider(cfg.providerId)?.contextSettings?.get(cfg.model)?.readTimeoutSeconds?.takeIf { it in MODEL_READ_TIMEOUT_SECONDS }
        (seconds ?: DEFAULT_MODEL_READ_TIMEOUT_SECONDS) * 1_000L
    }
}

/** Each member is created in order of membership of the group; the context of the member, the reflection slot, the request header is assigned to each member. */
internal fun ProviderStore.groupModelFor(
    role: ModelRole,
    group: ModelGroup,
    session: ModelSession,
    choices: RoleChoices = _roles.value,
): ChatModel? {
    val visionConfigId = choices.resolveConfig(ModelRole.Vision)
    val members = group.members.filter { it.enabled }.mapNotNull { m ->
        val raw = configById(m.configId) ?: return@mapNotNull null
        val p = provider(raw.providerId) ?: return@mapNotNull null
        val cfg = raw.withEffectiveVision(p, visionConfigId)
        val effort = memberReasoningEffort(cfg, p, m.reasoningEffort ?: choices.reasoningEffort(role))
        val model = meteredWith(cfg, role, session, UsagePurpose.of(role), {},
            effortOverride = effort, useRoleEffort = false)
        PoolMember(
            key = MemberKey(p.id, cfg.model), model = model, priority = m.priority,
            weight = m.weight.takeIf { it > 0 } ?: 1, costRank = m.costRank, providerName = p.name,
        )
    }
    if (members.isEmpty()) return null
    return GroupPool(
        group, members, health, sticky,
        stickyKey = "${group.id}/${session.id}",
        weightedWeights = weights.forGroup(group.id),
    )
}

/** Pass null when the member does not support the selected gear of the character, so as not to send out a value that the service provider does not recognize. */
internal fun ProviderStore.memberReasoningEffort(cfg: ProviderConfig, p: Provider, effort: String?): String? {
    if (effort == null) return null
    val levels = ReasoningOptions.of(cfg, listedOf(cfg))?.levels ?: return null
    return effort.takeIf { it in levels }
}

/** [configId] This configuration itself (image tags are not pushed according to usage); if it does not exist, it is null. */
fun ProviderStore.configById(configId: String): ProviderConfig? = _configs.value.firstOrNull { it.id == configId }

/** Only the single model directly responsible for the image viewing request is forced to view the image. When selecting a group, members are still judged one by one so that the routing can skip models that cannot be viewed in pictures. */
internal fun ProviderConfig.withEffectiveVision(
    provider: Provider?, visionConfigId: String? = null, forceVision: Boolean = false,
): ProviderConfig {
    val sees = forceVision || ModelOptions.seesImages(capabilities.vision,
        provider?.visionOverrides?.get(model), usedForVision = visionConfigId == id)
    return if (sees == capabilities.vision) this else copy(capabilities = capabilities.copy(vision = sees))
}

/**
 * Create a model based on the configuration ID for the specified role (for backup chain): metering and daily budget checks are all on the same path as the role.
 * Returns null if the configuration does not exist.
 */
fun ProviderStore.modelForRoleConfig(
    role: ModelRole,
    configId: String,
    session: ModelSession = ModelSession.fresh(),
    roleEffort: String? = _roles.value.reasoningEffort(role),
): ChatModel? {
    val raw = configById(configId) ?: return null
    if (!raw.canUseForChat() && configId !in _roles.value.referenced) return null
    val p = provider(raw.providerId)
    val source = UsageSource(raw.providerId, p?.name ?: raw.name, raw.model, UsagePurpose.of(role))
    val listed = listedOf(raw)
    val settings = p?.contextSettings?.get(raw.model)
    val adjusted = raw.withEffectiveVision(p, _roles.value.resolveConfig(ModelRole.Vision), forceVision = role == ModelRole.Vision)
    val configured = if (settings == null) adjusted.copy(capabilities = adjusted.capabilities.copy(
        compactionEveryRounds = TEMP_COMPACTION_EVERY_ROUNDS,
    )) else adjusted.copy(capabilities = adjusted.capabilities.copy(
        contextTokens = settings.windowTokens ?: adjusted.capabilities.contextTokens,
        compactionTriggerTokens = settings.triggerTokens,
        compactionEveryRounds = TEMP_COMPACTION_EVERY_ROUNDS,
    ))
    val effort = roleEffort?.takeIf { ReasoningOptions.of(configured, listed)?.levels?.contains(it) == true }
    return modelFactory(configured, apiKey(raw.id), listed?.endpoint, ClientSetup(
        headers(p?.sessionHeader, session), reasoningEffort = effort, thinkingTypes = listed?.thinkingTypes,
        readTimeoutSeconds = settings?.readTimeoutSeconds,
        serviceTier = p?.requestedServiceTier(raw.model, listed?.endpoint),
        promptCacheKey = session.id,
    )).metered(source, usage)
}

/**
 * Return the backup model in the order of the backup chain of the specified role.
 * If the configuration is gone or the position that cannot be built is skipped, it can still run if the chain is shorter.
 */
fun ProviderStore.fallbackChain(
    role: ModelRole,
    session: ModelSession = ModelSession.fresh(),
    mainOverride: ModelChoice? = null,
    mainEffort: String? = null,
    effortCap: ((String?) -> String?)? = null,
): List<ChatModel> {
    val models = ArrayList<ChatModel>()
    val choices = effectiveRoles(mainOverride, mainEffort, effortCap)
    val rolePrimaryId = choices.resolve(role)
    for (id in choices.fallbacks(role)) {
        if (id == rolePrimaryId) continue
        val m = modelForRoleConfig(role, id, session, choices.reasoningEffort(role)) ?: continue
        models += m
    }
    return models
}

/** Return fallback models in the order of [RoleChoices.mainFallbacks]. */
fun ProviderStore.mainFallbackChain(
    session: ModelSession = ModelSession.fresh(),
    mainOverride: ModelChoice? = null,
    mainEffort: String? = null,
): List<ChatModel> = fallbackChain(ModelRole.Main, session, mainOverride, mainEffort)

/** Visual model backup chain; SameAsMain excludes the main configuration itself according to the valid main model this time. */
fun ProviderStore.visionFallbackChain(
    session: ModelSession = ModelSession.fresh(),
    mainOverride: ModelChoice? = null,
    mainEffort: String? = null,
): List<ChatModel> = fallbackChain(ModelRole.Vision, session, mainOverride, mainEffort)

/** Lightweight model backup chain; SameAsMain excludes the main configuration itself based on this valid main model. */
fun ProviderStore.lightFallbackChain(
    session: ModelSession = ModelSession.fresh(),
    mainOverride: ModelChoice? = null,
    mainEffort: String? = null,
): List<ChatModel> = fallbackChain(ModelRole.Light, session, mainOverride, mainEffort)

fun ProviderStore.mainProviderId(mainOverride: ModelChoice? = null): String? =
    configFor(ModelRole.Main, effectiveRoles(mainOverride))?.providerId

internal fun ProviderStore.headers(sessionHeader: String?, session: ModelSession) = ClientHeaders.of(userAgent, sessionHeader, session)

/** Requests that do not belong to any conversation (such as voice transcription) bring a header to this company: client ID, and use a new session number if the session header is declared. */
fun ProviderStore.clientHeaders(p: Provider): Map<String, String> = headers(p.sessionHeader, ModelSession.fresh())

/** If the model specifies the interface separately, select the adapter according to its protocol and use its address; otherwise, use the configured interface type and address. Keys are all from service providers. */
/**
 * The first four protocols are required. The upper limit of replies ([ClientSetup.maxOutputTokens], used for short replies for connection tests and active capabilities) is only for Messages (required in the first place)
 * and generateContent;The undelivered one, by the adaptor's own method.([OutputLimit]):Model response cap from built-in model information([ModelFacts.outputTokens],
 * Check by service provider address) In the supplementary capabilities, four adapters and context reservations use it.
 * If the read timeout ([ClientSetup.readTimeoutSeconds]) is configured, the client (shared connection pool and proxy) is derived according to it, and the slow local inference can be adjusted (#295);
 * If not configured, use global default (120 seconds). Derivation only occurs once when building a model and does not affect other models.
 * Each adapter is covered with [PageValues.rendering]: The value filled in the target on the applet page is stored as the original word with an invisible mark, and is packaged into untrusted data here before being sent to the service provider.
 */
internal fun ProviderStore.buildModel(cfg: ProviderConfig, apiKey: String?, endpoint: ModelEndpoint?, setup: ClientSetup): ChatModel =
    PageValues.rendering(adapter(cfg, apiKey, endpoint, setup))

private fun ProviderStore.adapter(cfg: ProviderConfig, apiKey: String?, endpoint: ModelEndpoint?, setup: ClientSetup): ChatModel {
    val (kind, adapterBase) = adapterFor(cfg, endpoint)
    // Current address of the subscriber (possibly changed at login) with the configuration stored when added
    val baseUrl = if (cfg.kind == ProviderConfig.Kind.Xai) {
        provider(cfg.providerId)?.baseUrl?.takeIf { it.isNotBlank() } ?: adapterBase
    } else adapterBase
    val defaultHttp = http
    val http = setup.readTimeoutSeconds
        ?.takeIf { it in MODEL_READ_TIMEOUT_SECONDS }
        ?.let { seconds -> defaultHttp.newBuilder().readTimeout(seconds.toLong(), TimeUnit.SECONDS).build() }
        ?: defaultHttp
    val pool = keyRotation(cfg.providerId)
    val caps = cfg.capabilities.let { c ->
        if (c.maxOutputTokens != null) c
        else c.copy(maxOutputTokens = provider(cfg.providerId)?.baseUrl?.let { ModelFacts.outputTokens(it, cfg.model) })
    }
    return when (kind) {
        ProviderConfig.Kind.OpenAiCompat ->
            OpenAiCompatModel(
                baseUrl, apiKey, cfg.model, caps, http, endpoint?.reasoningField, setup.headers,
                reasoningEffort = setup.reasoningEffort,
                keySupplier = pool?.nextKey,
                keyLedger = pool?.keyLedger,
                promptCacheKey = setup.promptCacheKey,
            )
        ProviderConfig.Kind.Anthropic -> AnthropicModel(
            baseUrl, apiKey.orEmpty(), cfg.model, caps, http,
            maxTokens = setup.maxOutputTokens,
            headers = setup.headers, reasoningEffort = setup.reasoningEffort, thinkingTypes = setup.thinkingTypes,
            keySupplier = pool?.nextKey,
            keyLedger = pool?.keyLedger,
        )
        ProviderConfig.Kind.Gemini ->
            GeminiModel(
                baseUrl, apiKey.orEmpty(), cfg.model, caps, http, setup.headers, setup.maxOutputTokens,
                reasoningEffort = setup.reasoningEffort,
                keySupplier = pool?.nextKey,
                keyLedger = pool?.keyLedger,
            )
        ProviderConfig.Kind.OpenAiResponses ->
            ResponsesModel(baseUrl, BearerToken.fixed(apiKey), cfg.model, caps, http, headers = setup.headers,
                reasoningEffort = setup.reasoningEffort, serviceTier = setup.serviceTier,
                keySupplier = pool?.nextKey,
                keyLedger = pool?.keyLedger, promptCacheKey = setup.promptCacheKey)
        ProviderConfig.Kind.ChatGpt ->
            ResponsesModel(baseUrl, tokensFor(cfg.providerId), cfg.model, caps, http, chatGptPlan = true, headers = setup.headers,
                reasoningEffort = setup.reasoningEffort, serviceTier = setup.serviceTier, promptCacheKey = setup.promptCacheKey)
        ProviderConfig.Kind.Xai ->
            ResponsesModel(baseUrl, accountTokensFor(cfg.providerId), cfg.model, caps, http, headers = setup.headers,
                reasoningEffort = setup.reasoningEffort, accountLogin = XAI_ACCOUNT, promptCacheKey = setup.promptCacheKey)
    }
}
