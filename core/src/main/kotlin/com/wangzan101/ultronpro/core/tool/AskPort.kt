package com.wangzan101.ultronpro.core.tool

/**
 * The tool waits for the user to answer a sentence in its own execute (the same consent of its own operation).
 * Return null when there is no one to ask (unattended, timed out, channel unable to answer); the caller must reject the request and never agree automatically.
 */
internal interface AskPort {
    suspend fun awaitAnswer(prompt: String, options: List<String>?): String?
}
