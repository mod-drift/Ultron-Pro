package com.wangzan101.ultronpro.core.agent

/**
 * In one round of conversation, ULTRON-PRO generated and left a video in the workspace. The path is a sandbox path `/workspace/out/video/…`;
 * [durationMs]/[[width]/[height] Read from the finished product; if unreadable, it is null / 0; [prompt] is the description at the time (only for the interface);
 * [atMs] is the generation time. Only record the path, do not save video bytes to the conversation file.
 */
@kotlinx.serialization.Serializable
data class GeneratedVideo(
    val path: String,
    val durationMs: Long? = null,
    val width: Int = 0,
    val height: Int = 0,
    val prompt: String? = null,
    val atMs: Long? = null,
)