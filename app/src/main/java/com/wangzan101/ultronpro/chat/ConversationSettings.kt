package com.wangzan101.ultronpro.chat

import com.wangzan101.ultronpro.settings.ModelChoice

/**
 * A conversation's own running settings are stored in `<id>.settings.json` in the conversation directory.
 * [main] is null, which means following the global main model; [effort] is the thinking gear of the main model, and null means following the global settings. Dialogue settings only affect the next mission.
 */
data class ConversationSettings(
    val main: ModelChoice? = null,
    val effort: String? = null,
)
