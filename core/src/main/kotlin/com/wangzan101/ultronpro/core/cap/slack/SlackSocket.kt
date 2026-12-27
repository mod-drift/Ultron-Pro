package com.wangzan101.ultronpro.core.cap.slack

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.util.concurrent.atomic.AtomicReference

/**
 * Slack Socket Mode WebSocket client: offers DM messages to the inbox before acknowledging their envelopes.
 * When Slack issues `disconnect` (refresh, warning) or the server normally closes the connection, [runSession] returns normally, and the caller reconnects;
 * Exceptions are thrown only when connection errors occur. [http] Constructed by the caller: long connections do not have read timeout or ping enabled.
 */
class SlackSocket(
    private val http: OkHttpClient,
) {
    private val json = Json { ignoreUnknownKeys = true }

    sealed interface Event {
        data object Connected : Event
        data class Message(val message: SlackMessage) : Event
    }

    /** [onEvent] Record the received message first, then return; Time-consuming processing is handled by the caller to avoid delays in confirmation. If the error is thrown, it is not confirmed and Slack retries it. */
    suspend fun runSession(
        socketUrl: String,
        /** Also includes @Robots events (app_mention) in the channel; When the group chat switch is off, only private messages are accepted. */
        includeMentions: Boolean = false,
        onEvent: suspend (Event) -> Unit,
    ) = withContext(Dispatchers.IO) {
        val frames = Channel<String>(Channel.UNLIMITED)
        val closed = CompletableDeferred<Throwable?>()
        val activeWs = AtomicReference<WebSocket?>(null)

        val listener = object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                activeWs.set(webSocket)
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                frames.trySend(text)
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                webSocket.close(code, reason)
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                frames.close()
                closed.complete(null)
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                frames.close(t)
                closed.complete(t)
            }
        }

        val ws = http.newWebSocket(Request.Builder().url(socketUrl).build(), listener)
        activeWs.set(ws)

        try {
            for (raw in frames) {
                val obj = runCatching { json.parseToJsonElement(raw) as? JsonObject }.getOrNull() ?: continue
                val type = obj["type"]?.jsonPrimitive?.contentOrNull
                if (type == "events_api") {
                    messageOf(obj, includeMentions)?.let { onEvent(Event.Message(it)) }
                }
                val envelopeId = obj["envelope_id"]?.jsonPrimitive?.contentOrNull
                if (!envelopeId.isNullOrBlank()) {
                    val ack = buildJsonObject { put("envelope_id", envelopeId) }.toString()
                    ws.send(ack)
                }

                when (type) {
                    "hello" -> onEvent(Event.Connected)

                    "disconnect" -> {
                        val reason = obj["reason"]?.jsonPrimitive?.contentOrNull.orEmpty()
                        if (reason == "link_disabled") {
                            throw SlackSocketDisabledException("Slack Socket Mode is disabled on this app")
                        }
                        ws.close(1000, "Disconnect: $reason")
                        break
                    }

                }
            }
            val err = if (closed.isCompleted) closed.await() else null
            if (err != null && err !is CancellationException) throw err
        } finally {
            activeWs.get()?.close(1000, "Session closed")
        }
    }

    /**
     * Messages in private messages (message.im), and messages from @Robots in channels when [includeMentions] (app_mention).
     * Normal message events in channels (which will appear when users subscribe to message.channels) should not be allowed: the @ message has already been app_mention.
     */
    private fun messageOf(envelope: JsonObject, includeMentions: Boolean): SlackMessage? {
        val payload = envelope["payload"] as? JsonObject ?: return null
        val event = payload["event"] as? JsonObject ?: return null
        val channelId = event["channel"]?.jsonPrimitive?.contentOrNull ?: return null
        val eventId = payload["event_id"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
        val teamId = payload["team_id"]?.jsonPrimitive?.contentOrNull.orEmpty()
        return when {
            event["type"]?.jsonPrimitive?.contentOrNull == SLACK_MENTION ->
                if (includeMentions) slackMessageOf(json, event, channelId, eventId, teamId, type = SLACK_MENTION, channelType = SLACK_MENTION) else null
            event["channel_type"]?.jsonPrimitive?.contentOrNull == "im" -> slackImMessageOf(json, event, channelId, eventId, teamId)
            else -> null
        }
    }
}
