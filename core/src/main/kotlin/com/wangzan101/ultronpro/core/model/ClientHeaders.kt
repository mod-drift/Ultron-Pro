package com.wangzan101.ultronpro.core.model

import okhttp3.Request
import java.util.UUID

/**
 * External session ID for a conversation: Every request in the same conversation (main model, image viewing, lightweight, title setting, verification, intent judgment, explanation after stopping) uses the same number,
 * Service providers route requests to a location and reuse prompt caches accordingly. Derived from the conversation id (UUID v3, irreversible), do not send out the conversation id itself.
 * Requests not belonging to any conversation (connection tests, column models) use [fresh] each time with a new number.
 */
@JvmInline
value class ModelSession(val id: String) {
    companion object {
        fun of(conversationId: String): ModelSession =
            ModelSession(UUID.nameUUIDFromBytes("ultronpro-conversation:$conversationId".toByteArray()).toString())

        fun fresh(): ModelSession = ModelSession(UUID.randomUUID().toString())
    }
}

/** Every request sent to the model service is prefixed; The head of the Key is added by each adapter itself. */
object ClientHeaders {
    /**
     * [userAgent] indicates which ULTRON-PRO version is (provided by the app, the core does not specify the version number); [sessionHeader] is the first name the service provider declares to place the session number,
     * If there is no declaration (null or empty), no session ID will be issued.
     */
    fun of(userAgent: String, sessionHeader: String?, session: ModelSession): Map<String, String> = buildMap {
        put("User-Agent", userAgent)
        if (!sessionHeader.isNullOrBlank()) put(sessionHeader.trim(), session.id)
    }
}

internal fun Request.Builder.withHeaders(headers: Map<String, String>): Request.Builder =
    apply { headers.forEach { (k, v) -> headerOrReject(k, v) } }
