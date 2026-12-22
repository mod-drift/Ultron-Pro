package com.wangzan101.ultronpro.core.model

import com.wangzan101.ultronpro.core.agent.AgentLoop

/**
 * The history of the model after the interposition of the streaming response (see AgentLoop.keepInterrupted): If you are a user, you can have a good time
 * The interrupted section only contains a text reply (the sentence may be broken in half, without thinking or calling), followed by two user messages of interruption and runtime status.
 * The adapter of each service provider must convert it into a legal request as it is.
 */
internal object InterruptedHistory {
    const val ASK = "Please describe the light co-operation"
    const val PARTIAL = "Photocosm is green plants that use light energy to use carbon dioxide and water"
    val STEER = "${AgentLoop.STEER_MARKER}\n short"
    const val RUNTIME = "Current place: no screen or page read yet"

    val messages = listOf(
        Message(Role.User, listOf(Part.Text(ASK)), Author.User),
        Message(Role.Assistant, listOf(Part.Text(PARTIAL)), Author.UltronPro),
        Message(Role.User, listOf(Part.Text(STEER)), Author.User),
        Message(Role.User, listOf(Part.Text(RUNTIME)), Author.UltronPro),
    )
}
