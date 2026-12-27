package com.wangzan101.ultronpro.core.model

interface ChatModel {
    val capabilities: Capabilities

    /** Model name, used only for record-keeping. */
    val name: String get() = ""

    /** Discard [ModelError] on failure. */
    suspend fun complete(system: String, messages: List<Message>, tools: List<ToolSpec>): ModelReply
}

/** Supports a text-by-paragraph model; Unsupported implementations continue [ChatModel.complete]. */
interface StreamingChatModel : ChatModel {
    /** [onText] Received is the full visible text generated for this request; Does not include model private thinking or tool parameters. */
    suspend fun completeStreaming(
        system: String, messages: List<Message>, tools: List<ToolSpec>, onText: (String) -> Unit,
    ): ModelReply
}
