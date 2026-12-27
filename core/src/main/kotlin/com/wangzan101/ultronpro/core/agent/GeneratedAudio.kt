package com.wangzan101.ultronpro.core.agent

/**
 * In one round of conversation, ULTRON-PRO generated and left an audio clip in the workspace. The path is a sandbox path `/workspace/out/audio/…`;
 * [durationMs] If not readable, null; [text] was a composite draft at the time (only for the interface); [atMs] is the generation time.
 * Only record the path; do not save audio bytes in the conversation file.
 */
@kotlinx.serialization.Serializable
data class GeneratedAudio(
    val path: String,
    val durationMs: Long? = null,
    val text: String? = null,
    val atMs: Long? = null,
)
