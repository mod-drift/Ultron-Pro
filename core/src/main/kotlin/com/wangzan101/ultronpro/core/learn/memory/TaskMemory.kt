package com.wangzan101.ultronpro.core.learn.memory

import kotlinx.serialization.Serializable

/** One step on the timeline of a task: what time, what was done (a sentence shown to others), and the original text read at that step (taken separately as needed). */
@Serializable
data class TaskMemoryStep(
    val atMs: Long,
    val label: String,
    val detail: String,
)

/**
 * Cross-session summary of a task: objective, one-sentence conclusion, moved apps (package names) and websites (domain names), steps on the timeline.
 * Automatically writes and encrypts orders at the end of tasks; The search is divided into three layers: first index (goal / conclusion / apps / sites for compact entries),
 * Then the timeline (the label of steps), and the original text (detail) of the last step. App storage package names are used for stable filtering and tracking by app.
 */
@Serializable
data class TaskMemory(
    val id: String,
    val goal: String,
    val conclusion: String,
    val apps: List<String>,
    val sites: List<String>,
    val createdAt: Long,
    val steps: List<TaskMemoryStep>,
)
