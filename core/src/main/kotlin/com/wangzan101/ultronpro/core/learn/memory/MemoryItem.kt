package com.wangzan101.ultronpro.core.learn.memory

import kotlinx.serialization.Serializable

@Suppress("EnumEntryName")
enum class MemoryKind { fact, preference, procedure }

/** Only practices will be in pending (pending user approval). */
@Suppress("EnumEntryName")
enum class MemoryStatus { active, pending }

/**
 * [type]:`user_said` (with the user's original words [[quote]), `manual` (handwritten by the user in settings), or `inferred` — the user wants ULTRON-PRO to remember, but the content is ULTRON-PRO
 * Summarized by themselves (some specific values not mentioned by the user); At this point, [quote] refers to the sentence requested by the user, not the source of the content. Only users opened it
 * "Let ULTRON-PRO summarize and record it on its own" (see [MemoryStore.inferenceAllowed]); When handing over tasks and interfaces, it is clearly indicated that it was not the user's words.
 */
@Serializable
data class MemorySource(
    val type: String,
    val quote: String? = null,
    val conversationId: String? = null,
    val atMs: Long,
    val channel: String? = null,
)

/** [replaces]: Old content removed this time, only one version retained (interface "Originally:..."). */
@Serializable
data class MemoryItem(
    val id: String,
    val kind: MemoryKind,
    val content: String,
    val keywords: List<String>,
    val source: MemorySource,
    val status: MemoryStatus,
    val pinned: Boolean = false,
    val createdAt: Long,
    val updatedAt: Long,
    val lastUsedAt: Long? = null,
    val useCount: Int = 0,
    val replaces: String? = null,
)
