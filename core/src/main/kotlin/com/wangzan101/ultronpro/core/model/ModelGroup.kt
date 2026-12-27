package com.wangzan101.ultronpro.core.model

/**
 * A group's policy. v1 implements [Failover]; [Weighted], [[LeastLatency], [[CostFirst] leave the interface first,
 * Selection and recording can now run, and the interface is gradually being released.
 */
enum class GroupStrategy(val wire: String) {
    /** Priority order is used, with the next used only if the previous fails. */
    Failover("failover"),

    /** Assign a member to a new conversation by weight, then stick it; Not polled on a per-request basis. */
    Weighted("weighted"),

    /** Select based on recent success rate and delay; Members with fewer samples should keep a bit of exploration. */
    LeastLatency("least-latency"),

    /** Select according to the cost tier provided by the user; Members without expense data are listed at the back. */
    CostFirst("cost-first");

    companion object {
        fun of(wire: String?): GroupStrategy = entries.firstOrNull { it.wire == wire } ?: Failover
    }
}

/**
 * A member of the group. [configId] Ids pointing to [com.wangzan101.ultronpro.settings.ProviderConfig];
 * Group members will prevent this configuration from being deleted by `ProviderStore.prune`.
 */
data class GroupMember(
    val configId: String,
    /** The smaller the earlier; Same priority is listed in member order order. */
    val priority: Int = 0,
    /** 1..100, only [GroupStrategy.Weighted] is used. */
    val weight: Int = 1,
    val enabled: Boolean = true,
    /** Cover the character's chosen thinking tier; null follows the character. Ignore if members do not support it. */
    val reasoningEffort: String? = null,
    /** Only [GroupStrategy.CostFirst] uses: the smaller the cheaper; null means the user did not fill in the blank. */
    val costRank: Int? = null,
)

/** Quota; v1 is not read, v2 is connected. */
data class GroupLimits(
    val requestsPerMinute: Int? = null,
    val maxConcurrent: Int? = null,
    val dailyTokens: Long? = null,
    val dailyCostMicros: Long? = null,
)

/**
 * Model Group: A specific set of models. Choose one by pressing [strategy] to answer. The order of [members] is the order on the interface;
 * Let's actually look at [GroupMember.priority]. Groups cannot be grouped.
 */
data class ModelGroup(
    val id: String,
    val name: String,
    val strategy: GroupStrategy = GroupStrategy.Failover,
    val members: List<GroupMember> = emptyList(),
    /** The same conversation should be fixed to a member as much as possible to protect the prefix cache; Enabled by default. */
    val sticky: Boolean = true,
    /** v3: Allows tool-free, read-only parallel racing; Default off. */
    val raceReadOnly: Boolean = false,
    val limits: GroupLimits = GroupLimits(),
) {
    val enabledMembers: List<GroupMember> get() = members.filter { it.enabled }

    /**
     * Can this group be selected for a specific purpose? The main model requires all staff to support tool calls; At least one member must be able to view the picture;
     * Lightweight is not enforced (lightSteps itself will not be enabled when the tool is not supported). [capsOf] If no configuration is obtained, it is counted as not met.
     */
    fun usableFor(role: ModelRole, capsOf: (String) -> Capabilities?): Boolean {
        val caps = enabledMembers.mapNotNull { capsOf(it.configId) }
        if (caps.isEmpty()) return false
        return when (role) {
            ModelRole.Main -> caps.all { it.toolCalls }
            ModelRole.Vision -> caps.any { it.vision }
            ModelRole.Light -> true
        }
    }
}

/** Members' stable identities: by service provider + model name, not by configuration ID (deleting configuration will change if rebuilt). */
data class MemberKey(val providerId: String, val model: String) {
    override fun toString(): String = if (providerId.isEmpty()) model else "$providerId/$model"
}

/** This time, the request is made to the members; Calculated by ModelCaller based on actual requests. */
data class ModelNeed(
    val toolCalls: Boolean = false,
    val vision: Boolean = false,
    val images: Int = 0,
    /** Estimated total request tokens (message + fixed overhead), used to filter out members with windows that are too small. */
    val estimatedTokens: Int = 0,
)
