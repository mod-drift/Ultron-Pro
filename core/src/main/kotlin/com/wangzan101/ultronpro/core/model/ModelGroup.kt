package com.wangzan101.ultronpro.core.model

/**
 * One group's policy. v1 achieves [Failover]; [Weighted], [LeastLatency], [CostFirst] leave the interface
 * Selection and recording can already be run, and the interface will be gradually released.
 */
enum class GroupStrategy(val wire: String) {
    /** In order of priority, the next one will be used only if the previous one fails. */
    Failover("failover"),

    /** The new conversation is assigned a member by weight and then stuck; it is not polled on every request. */
    Weighted("weighted"),

    /** Select based on recent success rate and delay; members with few samples retain a little exploration. */
    LeastLatency("least-latency"),

    /** Select according to the cost bracket filled in by the user; members without cost data are ranked later. */
    CostFirst("cost-first");

    companion object {
        fun of(wire: String?): GroupStrategy = entries.firstOrNull { it.wire == wire } ?: Failover
    }
}

/**
 * A member of the group. [configId] points to the id of [com.wangzan101.ultronpro.settings.ProviderConfig];
 * Group membership will prevent this configuration from being deleted by `ProviderStore.prune`.
 */
data class GroupMember(
    val configId: String,
    /** The smaller the priority, the higher the precedence; the same priority is in the order of the member list. */
    val priority: Int = 0,
    /** 1..100, only used by [GroupStrategy.Weighted]. */
    val weight: Int = 1,
    val enabled: Boolean = true,
    /** Overwrites the reflection slot for the selected role; null follows the role. Members ignore when they do not support it. */
    val reasoningEffort: String? = null,
    /** Only [GroupStrategy.CostFirst] is used: the smaller, the cheaper; null means the user has not filled it out. */
    val costRank: Int? = null,
)

/** Limit; v1 does not read, v2 connects. */
data class GroupLimits(
    val requestsPerMinute: Int? = null,
    val maxConcurrent: Int? = null,
    val dailyTokens: Long? = null,
    val dailyCostMicros: Long? = null,
)

/**
 * Model group: A group of specific models, press [strategy] to choose one to answer. The order of [members] is the order on the interface;
 * Actually look at [GroupMember.priority] first. Groups cannot be grouped.
 */
data class ModelGroup(
    val id: String,
    val name: String,
    val strategy: GroupStrategy = GroupStrategy.Failover,
    val members: List<GroupMember> = emptyList(),
    /** Try to fix the same conversation to one member to protect the prefix cache; enabled by default. */
    val sticky: Boolean = true,
    /** v3: Allow toolless, read-only parallel racing; disabled by default. */
    val raceReadOnly: Boolean = false,
    val limits: GroupLimits = GroupLimits(),
) {
    val enabledMembers: List<GroupMember> get() = members.filter { it.enabled }

    /**
     * Whether this group can be selected for a certain purpose. The main model requires all members to support tool calling; viewing pictures requires at least one member to be able to read pictures;
     * Lightweight is not mandatory (lightSteps will not be enabled by itself when the tool is not supported). [capsOf] If the configuration cannot be obtained, it will be regarded as unsatisfactory.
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

/** Stable identity of members: by service provider + model name, not by configuration id (the configuration will change if it is deleted and rebuilt). */
data class MemberKey(val providerId: String, val model: String) {
    override fun toString(): String = if (providerId.isEmpty()) model else "$providerId/$model"
}

/** The request for members this time; calculated by ModelCaller based on the actual request. */
data class ModelNeed(
    val toolCalls: Boolean = false,
    val vision: Boolean = false,
    val images: Int = 0,
    /** Estimated entire request token (message + fixed overhead), used to filter out members whose window is too small. */
    val estimatedTokens: Int = 0,
)
