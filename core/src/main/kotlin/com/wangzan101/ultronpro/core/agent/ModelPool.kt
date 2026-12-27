package com.wangzan101.ultronpro.core.agent

import com.wangzan101.ultronpro.core.model.TokenEstimate
import com.wangzan101.ultronpro.core.model.Capabilities
import com.wangzan101.ultronpro.core.model.ChatModel
import com.wangzan101.ultronpro.core.model.GroupStrategy
import com.wangzan101.ultronpro.core.model.MemberKey
import com.wangzan101.ultronpro.core.model.Message
import com.wangzan101.ultronpro.core.model.ModelError
import com.wangzan101.ultronpro.core.model.ModelErrors
import com.wangzan101.ultronpro.core.model.ModelGroup
import com.wangzan101.ultronpro.core.model.ModelNeed
import com.wangzan101.ultronpro.core.model.ModelReply
import com.wangzan101.ultronpro.core.model.Part
import com.wangzan101.ultronpro.core.model.Role
import com.wangzan101.ultronpro.core.model.StreamingChatModel
import com.wangzan101.ultronpro.core.model.ToolSpec
import com.wangzan101.ultronpro.core.net.ProxyFailure
import kotlinx.coroutines.CancellationException
import kotlin.random.Random

/** Whether a member should be replaced after a failed call, and how long this member should be cooled down. */
object FailoverPolicy {
    /**
     * Can changing members solve the problem? Limit traffic, 5xx, network, authentication, quota, model not existing/unavailable, unsupported tools, login invalid all replaced;
     * Content rejection, excessively long context, incorrect request, failure to parse the entire reply without replacement (replace bad content during streaming, disconnect from the same stream) (see [[[0]'s retry category).
     */
    fun canFailover(e: Throwable): Boolean = when (e) {
        is ModelError.RateLimited, is ModelError.Network, is ModelError.StreamCut -> true
        // The content that cannot be read during the flow sequence is of the same category as the stream disconnect; Even if the entire reply format doesn't match, it's still the same
        is ModelError.BadResponse -> ModelErrors.streamFault(e)
        is ModelError.Proxy -> e.failure == ProxyFailure.Unreachable
        is ModelError.Server -> e.status >= 500 || e.status == 429
        is ModelError.Auth, is ModelError.QuotaExceeded, is ModelError.ModelNotFound, is ModelError.ModelNotAvailable,
        is ModelError.ToolsUnsupported, is ModelError.ChatGptLimitReached, is ModelError.ChatGptNotEligible,
        is ModelError.SignInExpired, is ModelError.AccountPlanNotAllowed -> true
        else -> false
    }

    /** How long does this member cool down after [e] is released? Consecutive failures double; Throttle by Retry-After; Authentication and quota types take longer. */
    fun cooldownMs(e: Throwable, failures: Int): Long = when (e) {
        is ModelError.RateLimited -> (e.retryAfterMs ?: 30_000L).coerceIn(5_000L, 30 * 60_000L)
        is ModelError.Auth, is ModelError.QuotaExceeded, is ModelError.SignInExpired,
        is ModelError.ChatGptLimitReached, is ModelError.ChatGptNotEligible, is ModelError.AccountPlanNotAllowed ->
            5 * 60_000L
        else -> (30_000L shl (failures - 1).coerceIn(0, 5)).coerceAtMost(10 * 60_000L)
    }
}

/** A member's recent health status; Only in memory, process restart to clear the space. */
data class MemberHealth(
    val consecutiveFailures: Int = 0,
    val calls: Long = 0,
    val failures: Long = 0,
    val cooldownUntilMs: Long = 0,
    val ewmaLatencyMs: Double = 0.0,
    val latencySamples: Int = 0,
    val lastError: String? = null,
) {
    /** The smaller, the more priority; Members without samples are ranked at the back, and whether to try is determined by the exploration probability of the strategy. */
    fun score(): Double {
        if (latencySamples == 0) return Double.MAX_VALUE
        // Only use consecutive failures: one success resets to zero, and an early failure does not permanently lower the score
        return ewmaLatencyMs * (1 + 2.0 * consecutiveFailures)
    }
}

/** Each member's health status is shared by [MemberKey]: the same model from the same provider can be referenced by several configurations or groups, and only one cooldown is sufficient. */
class ModelHealthRegistry(private val now: () -> Long = System::currentTimeMillis) {
    private val states = HashMap<MemberKey, MemberHealth>()

    @Synchronized
    fun snapshot(key: MemberKey): MemberHealth = states[key] ?: MemberHealth()

    /** Cool down is over (or has never failed) and is available. After cooldown, first insert a request; if successful, it will recover automatically. */
    @Synchronized
    fun available(key: MemberKey): Boolean = now() >= (states[key]?.cooldownUntilMs ?: 0)

    @Synchronized
    fun noteSuccess(key: MemberKey, latencyMs: Long) {
        val old = states[key] ?: MemberHealth()
        val samples = old.latencySamples + 1
        val ewma = if (old.latencySamples == 0) latencyMs.toDouble() else old.ewmaLatencyMs * 0.7 + latencyMs * 0.3
        states[key] = old.copy(
            consecutiveFailures = 0, calls = old.calls + 1, cooldownUntilMs = 0,
            ewmaLatencyMs = ewma, latencySamples = samples,
        )
    }

    @Synchronized
    fun noteFailure(key: MemberKey, error: Throwable) {
        val old = states[key] ?: MemberHealth()
        val unhealthy = FailoverPolicy.canFailover(error)
        // Content rejection, overly long context, or incorrect requests don't necessarily mean the member is broken: only count the number of attempts, not count for consecutive failures/cooldowns/delay scores
        val failures = if (unhealthy) old.consecutiveFailures + 1 else old.consecutiveFailures
        val cooldown = if (unhealthy) now() + FailoverPolicy.cooldownMs(error, failures) else old.cooldownUntilMs
        states[key] = old.copy(
            consecutiveFailures = failures, calls = old.calls + 1, failures = old.failures + 1,
            cooldownUntilMs = cooldown, lastError = error::class.simpleName,
        )
    }

    /** After the service provider changes the address, they clear its cooldown and delay memory and keep it for other providers. */
    @Synchronized
    fun clearProvider(providerId: String) {
        states.keys.removeAll { it.providerId == providerId }
    }

    @Synchronized
    fun reset() {
        states.clear()
    }
}

/** The same conversation is fixed on a member; LRU limit [limit], process restart to clear the space. */
class StickyTable(private val limit: Int = 512) {
    private val map = object : LinkedHashMap<String, MemberKey>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, MemberKey>): Boolean = size > limit
    }

    @Synchronized
    fun get(key: String): MemberKey? = map[key]

    @Synchronized
    fun put(key: String, value: MemberKey) {
        map[key] = value
    }

    @Synchronized
    fun remove(key: String) {
        map.remove(key)
    }
}

/** A member in the pool: real model + metadata for selection. */
data class PoolMember(
    val key: MemberKey,
    val model: ChatModel,
    val priority: Int = 0,
    val weight: Int = 1,
    val costRank: Int? = null,
    /** The name of the service provider on the interface; Only used for running records, not for selection. */
    val providerName: String = "",
) {
    /** Title in the operation log: Service provider · Model. */
    val label: String get() = if (providerName.isEmpty()) key.model else "$providerName · ${key.model}"
}

/**
 * A single call allows selection of a set of models. Single models are also enclosed as pools (with only one member), so ModelCaller has only one path;
 * [GroupPool] is a multi-member, healthy, and sticky implementation.
 */
interface ModelPool {
    val members: List<PoolMember>
    val groupName: String?

    /** The pool's ability as a whole to commit to the caller; Use it without going through the ModelCaller caller. */
    val capabilities: Capabilities

    /** Arrange the order of attempts according to the requirements and strategies of this request; An empty list indicates no available members. */
    fun ordered(need: ModelNeed): List<PoolMember>

    /** Result of one attempt: success [error] is null; It is used to refresh health and stickiness. */
    fun noteResult(member: PoolMember, latencyMs: Long?, error: Throwable?)

    /** [model] Is it a member of this pool (used to determine the "response given by the lightweight model"). */
    fun owns(model: ChatModel): Boolean
}

/** Single-member pool: behaves exactly the same as before adding a group. */
class SingleMemberPool(override val members: List<PoolMember>) : ModelPool {
    constructor(model: ChatModel) : this(listOf(PoolMember(MemberKey("", model.name), model)))

    override val groupName: String? = null
    override val capabilities: Capabilities get() = members.first().model.capabilities

    override fun ordered(need: ModelNeed): List<PoolMember> = members

    override fun noteResult(member: PoolMember, latencyMs: Long?, error: Throwable?) = Unit

    override fun owns(model: ChatModel): Boolean = members.any { it.model === model }
}

/** Any ChatModel can be used as a pool; GroupPool itself is a pool. */
fun ChatModel.asPool(): ModelPool = if (this is ModelPool) this else SingleMemberPool(this)

/** The current cumulative value of weighted polling is shared by group: each task creates a new pool, and the cumulative value cannot be lost along with the pool. Process restart to clear the system. */
class GroupWeights {
    private val perGroup = HashMap<String, HashMap<MemberKey, Int>>()

    @Synchronized
    fun forGroup(groupId: String): MutableMap<MemberKey, Int> = perGroup.getOrPut(groupId) { HashMap() }
}

/**
 * A pool built from a model. In addition to [ModelPool], it also implements [ChatModel]/[StreamingChatModel], and does not pass through [ModelCaller]
 * Bypass calls (title, classification, verification, image viewing); That path performs a lightweight transfer on its own, without participating in context compression.
 *
 * [stickyKey] is the key for "Group + Dialogue"; Do not stick when null (one-time call). [weightedWeights] is given by [[GroupWeights] by group.
 */
class GroupPool(
    private val group: ModelGroup,
    override val members: List<PoolMember>,
    private val health: ModelHealthRegistry,
    private val stickyTable: StickyTable,
    private val stickyKey: String?,
    private val weightedWeights: MutableMap<MemberKey, Int> = HashMap(),
    private val random: Random = Random.Default,
    private val now: () -> Long = System::currentTimeMillis,
) : ModelPool, ChatModel, StreamingChatModel {

    override val groupName: String get() = group.name.ifBlank { group.id }

    override val name: String get() = groupName

    override val capabilities: Capabilities = Capabilities(
        toolCalls = members.isNotEmpty() && members.all { it.model.capabilities.toolCalls },
        // The shape of the prompt is determined by the member at the front: if the main member cannot view the image, they will not open the screenshot, avoiding permanently switching to a backup member after the first image
        vision = (members.minByOrNull { it.priority })?.model?.capabilities?.vision == true,
        contextTokens = members.minOfOrNull { it.model.capabilities.contextTokens } ?: 0,
        reasoning = members.any { it.model.capabilities.reasoning },
        groundingVerified = members.isNotEmpty() && members.all { it.model.capabilities.groundingVerified },
        promptCaching = members.firstOrNull()?.model?.capabilities?.promptCaching ?: com.wangzan101.ultronpro.core.model.PromptCaching.Implicit,
        maxImages = members.maxOfOrNull { it.model.capabilities.maxImages } ?: 0,
        compactionTriggerTokens = null,
        // The maximum replies are calculated based on the smallest member: the output reserved for the group is enough for anyone
        maxOutputTokens = members.mapNotNull { it.model.capabilities.maxOutputTokens }.minOrNull(),
    )

    private val orderIndex: Map<MemberKey, Int> = members.withIndex().associate { it.value.key to it.index }
    private val lock = Any()

    override fun ordered(need: ModelNeed): List<PoolMember> = synchronized(lock) {
        // If there are not enough members in the window, it is not directly excluded: ModelCaller will compress first before reposting. sticky members should especially be retained,
        // Otherwise, long conversations will silently switch from the main member to a larger window of alternate member.
        val relaxed = eligible(need.copy(estimatedTokens = 0))
        if (relaxed.isEmpty()) return emptyList()
        val strict = eligible(need)
        val stickyMember = if (group.sticky && stickyKey != null) {
            relaxed.firstOrNull { it.key == stickyTable.get(stickyKey) }
        } else null
        val pool = if (stickyMember != null) relaxed else if (strict.isNotEmpty()) strict else relaxed
        val first = stickyMember ?: when (group.strategy) {
            GroupStrategy.Failover -> pool.minWith(compareBy({ it.priority }, { orderIndex[it.key] ?: Int.MAX_VALUE }))
            GroupStrategy.Weighted -> weightedFirst(pool)
            GroupStrategy.LeastLatency -> leastLatencyFirst(pool)
            GroupStrategy.CostFirst -> pool.minWith(compareBy({ it.costRank ?: Int.MAX_VALUE }, { it.priority }))
        }
        val firstIndex = pool.indexOfFirst { it === first }
        val rest = pool.filterIndexed { i, _ -> i != firstIndex }
            .sortedWith(compareBy({ it.priority }, { orderIndex[it.key] ?: Int.MAX_VALUE }))
        listOf(first) + rest
    }

    private fun eligible(need: ModelNeed): List<PoolMember> = members.filter { m ->
        val caps = m.model.capabilities
        (!need.toolCalls || caps.toolCalls) &&
            (!need.vision || caps.vision) &&
            (need.images == 0 || need.images <= caps.maxImages) &&
            (need.estimatedTokens == 0 || need.estimatedTokens <= caps.contextTokens) &&
            health.available(m.key)
    }

    /** Members with fewer than 3 samples retain 10% of exploration, with the rest sorted by recent velocity and consecutive failures. */
    private fun leastLatencyFirst(pool: List<PoolMember>): PoolMember {
        val unsampled = pool.filter { health.snapshot(it.key).latencySamples < 3 }
        if (unsampled.isNotEmpty() && random.nextDouble() < 0.1) return unsampled.random(random)
        return pool.minByOrNull { health.snapshot(it.key).score() } ?: pool.first()
    }

    /** Smooth weighted polling: select only once in the "New Conversation"; after selection, stickiness fixes. Cumulative values are shared by group, and selecting different tasks simultaneously is safe. */
    private fun weightedFirst(pool: List<PoolMember>): PoolMember = synchronized(weightedWeights) {
        var best: PoolMember? = null
        for (m in pool) {
            val w = (weightedWeights[m.key] ?: 0) + m.weight.coerceAtLeast(1)
            weightedWeights[m.key] = w
            if (best == null || w > (weightedWeights[best.key] ?: 0)) best = m
        }
        val total = pool.sumOf { it.weight.coerceAtLeast(1) }
        val chosen = best ?: pool.first()
        weightedWeights[chosen.key] = (weightedWeights[chosen.key] ?: 0) - total
        chosen
    }

    override fun noteResult(member: PoolMember, latencyMs: Long?, error: Throwable?) = synchronized(lock) {
        if (error == null) {
            health.noteSuccess(member.key, latencyMs ?: 0)
            if (group.sticky && stickyKey != null) stickyTable.put(stickyKey, member.key)
        } else {
            health.noteFailure(member.key, error)
            if (group.sticky && stickyKey != null && FailoverPolicy.canFailover(error)) stickyTable.remove(stickyKey)
        }
    }

    override fun owns(model: ChatModel): Boolean = members.any { it.model === model }

    override suspend fun complete(system: String, messages: List<Message>, tools: List<ToolSpec>): ModelReply =
        attempt(system, messages, tools, onText = null)

    override suspend fun completeStreaming(
        system: String, messages: List<Message>, tools: List<ToolSpec>, onText: (String) -> Unit,
    ): ModelReply = attempt(system, messages, tools, onText)

    /**
     * A transfer of a bypass call. These calls do not go through [ModelCaller], so it is unknown who gave each message, so all are excluded from other models
     * Think about content and tools calling private fields; Messages used in one go are newly written and won't lose useful precedent.
     * If you've already spat out text in the flow system, clear it first before moving on to the next one. Do not retry with the same member (that's [ModelCaller]).
     */
    private suspend fun attempt(system: String, messages: List<Message>, tools: List<ToolSpec>, onText: ((String) -> Unit)?): ModelReply {
        val need = needOf(system, messages, tools)
        val candidates = ordered(need)
        if (candidates.isEmpty()) throw ModelError.GroupUnavailable(groupName, unavailableReason(need))
        val view = stripForeignPrivate(messages)
        var last: Throwable? = null
        for ((index, member) in candidates.withIndex()) {
            val started = now()
            try {
                val reply = if (onText != null && member.model is StreamingChatModel) {
                    (member.model as StreamingChatModel).completeStreaming(system, view, tools, onText)
                } else {
                    member.model.complete(system, view, tools).also { r ->
                        if (onText != null) {
                            r.parts.filterIsInstance<Part.Text>().joinToString("") { it.text }
                                .takeIf { it.isNotEmpty() }?.let(onText)
                        }
                    }
                }
                noteResult(member, now() - started, null)
                return reply
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                noteResult(member, now() - started, e)
                last = e
                onText?.invoke("")
                if (!FailoverPolicy.canFailover(e) || index == candidates.lastIndex) throw e
            }
        }
        throw last ?: ModelError.GroupUnavailable(groupName)
    }

    private fun needOf(system: String, messages: List<Message>, tools: List<ToolSpec>): ModelNeed {
        val images = messages.sumOf { m -> m.parts.count { it is Part.Image } }
        val overhead = TokenEstimate.of(system) + tools.sumOf { TokenEstimate.of(it.name + it.description + it.parametersJsonSchema) }
        return ModelNeed(
            toolCalls = tools.isNotEmpty(), vision = images > 0, images = images,
            estimatedTokens = TokenEstimate.of(messages) + overhead,
        )
    }

    private fun unavailableReason(need: ModelNeed): String = when {
        members.isEmpty() -> "There are no members in the group"
        need.toolCalls && members.none { it.model.capabilities.toolCalls } -> "No member supporting tool calls"
        need.vision && members.none { it.model.capabilities.vision } -> "No members can see the picture"
        members.none { health.available(it.key) } -> "The members are all cooling off"
        else -> "Member context window is insufficient"
    }
}

/** When switching members, remove the thinking content and tools provided by other models to call private fields; They can only be fed back to the model that produced them as-is. */
internal fun stripForeignPrivate(messages: List<Message>): List<Message> = messages.map { m ->
    if (m.role != Role.Assistant || m.parts.none { it is Part.Thinking || (it is Part.ToolCall && it.opaque != null) }) m
    else m.copy(parts = m.parts.mapNotNull { p ->
        when {
            p is Part.Thinking -> null
            p is Part.ToolCall && p.opaque != null -> p.copy(opaque = null)
            else -> p
        }
    })
}
