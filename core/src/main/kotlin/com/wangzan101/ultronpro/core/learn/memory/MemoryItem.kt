package com.wangzan101.ultronpro.core.learn.memory

import kotlinx.serialization.Serializable

@Suppress("EnumEntryName")
enum class MemoryKind { fact, preference, procedure }

/** Only the method will be pending (waiting for user approval). */
@Suppress("EnumEntryName")
enum class MemoryStatus { active, pending }

/**
 * [type]: `user_said` (with user original [quote]), `manual` (user writing by hand in settings), or `inferred` - user to ULTRON-PRO to write to ULTRON-PRO
 * Summarized by myself (it contains specific values that the user has not said); at this time [quote] is the sentence that the user requested, not the source of the content. Only users open it
 * The only way to "let ULTRON-PRO put it together" is to have one (see [MemoryStore.inferenceAllowed]); it's not what the user says when giving the task and interface.
 */
@Serializable
data class MemorySource(
    val type: String,
    val quote: String? = null,
    val conversationId: String? = null,
    val atMs: Long,
    val channel: String? = null,
)

/** [replaces]: The old version of the update is only one version (the interface "original:"). */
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
