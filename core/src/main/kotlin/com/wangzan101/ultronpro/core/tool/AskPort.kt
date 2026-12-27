package com.wangzan101.ultronpro.core.tool

/**
 * The tool waits for the user to respond in its execute (the same agreement as its own operation).
 * Returns null when there are no people to ask (unattended, timed out, channel unable to answer); The caller must treat it as a rejection and will never automatically agree.
 */
internal interface AskPort {
    suspend fun awaitAnswer(prompt: String, options: List<String>?): String?
}
