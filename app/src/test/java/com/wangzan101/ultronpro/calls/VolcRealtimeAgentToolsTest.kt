package com.wangzan101.ultronpro.calls

import com.wangzan101.ultronpro.core.assembly.DeskToolIndex
import com.wangzan101.ultronpro.core.frontdesk.DeskPersona
import com.wangzan101.ultronpro.core.frontdesk.DeskPrompt
import com.wangzan101.ultronpro.core.prompt.PersonaPrompt
import com.wangzan101.ultronpro.core.frontdesk.DeskToolSet
import com.wangzan101.ultronpro.core.frontdesk.DeskTools
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.*
import org.junit.Test

/** Local real WebSocket tests for front desk tool registration; no credentials, provider calls or carrier calls. */
class VolcRealtimeAgentToolsTest {
    @Test fun deskToolsAreTheUserSetAndWordsGetAFullUtterance() {
        assertEquals(DeskTools.specs(DeskToolSet.User).map { it.getValue("name").jsonPrimitive.content }.toSet(), VolcRealtimeProtocol.deskToolNames)
        // The user's sentence is to stop the job, and the long "stop that" cannot be blocked by the full cap
        for (name in listOf(DeskTools.DISPATCH, DeskTools.ADD, DeskTools.ANSWER, DeskTools.CANCEL)) {
            // The full package cap left a margin for fields other than original words (title, note) and JSON conversions
            assertTrue(VolcRealtimeProtocol.maxArgumentCharsFor(name) > VolcRealtimeProtocol.MAX_UTTERANCE_CHARS + 2 * VolcRealtimeProtocol.MAX_FUNCTION_ARGUMENT_CHARS)
        }
        assertEquals(VolcRealtimeProtocol.MAX_FUNCTION_ARGUMENT_CHARS, VolcRealtimeProtocol.maxArgumentCharsFor("send_dtmf"))
    }

    @Test fun disabledAgentToolsSendNoUpdateAndKeepInstructionsUntouched() = runBlocking {
        fixture {
            val session = client.connect(credentials, VolcRealtimeConfig(systemPrompt = "Just say it."))
            val create = nextMessage()
            assertEquals("session.create", create.type)
            val created = create.getValue("session").jsonObject
            assertEquals("Just say it.", created.getValue("instructions").jsonPrimitive.content)
            assertFalse(created.containsKey("tools"))
            assertTrue(messages.tryReceive().isFailure)
            finish(session)
        }
    }

    @Test fun enabledAgentToolsRegisterDeskToolsAndWaitForTheAck() = runBlocking {
        fixture(autoAck = false) {
            val connecting = async {
                client.connect(credentials, VolcRealtimeConfig(systemPrompt = "Just say it.", agentTools = true))
            }
            val create = nextMessage()
            assertEquals("session.create", create.type)
            val created = create.getValue("session").jsonObject
            val instructions = created.getValue("instructions").jsonPrimitive.content
            // The front desk indicates that the opening panel is in the back.
            assertTrue(instructions.startsWith(DeskPrompt.user(spoken = true, toolIndex = DeskToolIndex.text)))
            assertTrue(instructions.endsWith("Just say it."))
            assertFalse(created.containsKey("tools"))
            peer().send("""{"type":"session.created","session":{"id":"local"}}""")
            val update = nextMessage()
            assertEquals("session.update", update.type)
            val tools = update.getValue("session").jsonObject.getValue("tools").jsonArray
            assertEquals(JsonArray(DeskTools.specs(DeskToolSet.User)), tools)
            assertFalse(connecting.isCompleted)
            // event_id identifies this server event; it need not echo the request ID.
            peer().send("""{"type":"session.updated","event_id":"server-generated-update-event"}""")
            val session = withTimeout(3_000) { connecting.await() }
            assertTrue(session.sendGreeting("Hello"))
            assertEquals("speech_text_buffer.commit", nextMessage().type)
            // The front desk reported the same path and read out the full code.
            assertTrue(session.sendNotice("The one that ordered the dailies. It's done"))
            val notice = nextMessage()
            assertEquals("speech_text_buffer.commit", notice.type)
            assertEquals("The one that ordered the dailies. It's done", notice.getValue("text").jsonPrimitive.content)
            assertFalse(session.sendNotice(""))
            finish(session)
        }
    }

    @Test fun blankPromptStillCarriesTheDeskPrompt() = runBlocking {
        fixture {
            val session = client.connect(credentials, VolcRealtimeConfig(agentTools = true))
            val create = nextMessage()
            assertEquals("session.create", create.type)
            val instructions = create.getValue("session").jsonObject.getValue("instructions").jsonPrimitive.content
            assertEquals(DeskPrompt.user(spoken = true, toolIndex = DeskToolIndex.text), instructions)
            assertEquals("session.update", nextMessage().type)
            finish(session)
        }
    }

    @Test fun phoneAndAgentToolsShareOneCompleteReplacementUpdate() = runBlocking {
        fixture {
            val session = client.connect(
                credentials,
                VolcRealtimeConfig(enablePhoneDtmf = true, agentTools = true),
            )
            assertEquals("session.create", nextMessage().type)
            val update = nextMessage()
            assertEquals("session.update", update.type)
            // tools is a complete replacement on the wire, so one update must carry the whole set.
            val names = update.getValue("session").jsonObject.getValue("tools").jsonArray
                .map { it.jsonObject.getValue("name").jsonPrimitive.content }
            assertEquals(listOf("send_dtmf", DeskTools.ASK_OWNER) + DeskTools.specs(DeskToolSet.User).map { it.getValue("name").jsonPrimitive.content }, names)
            assertTrue(messages.tryReceive().isFailure)
            finish(session)
        }
    }

    @Test fun agentToolsRideOnTheOpenAiProtocol() {
        val config = VolcRealtimeConfig(agentTools = true, protocol = CallVoiceProtocol.OPENAI_REALTIME)
        val session = Json.parseToJsonElement(OpenAiCallProtocol.configure(config))
            .jsonObject.getValue("session").jsonObject
        val names = session.getValue("tools").jsonArray
            .map { it.jsonObject.getValue("name").jsonPrimitive.content }
        assertEquals(DeskTools.specs(DeskToolSet.User).map { it.getValue("name").jsonPrimitive.content }, names)
        // The front desk says you have to follow it, or the model doesn't know what it's worth
        val instructions = session.getValue("instructions").jsonPrimitive.content
        assertTrue(instructions.contains(DeskPrompt.user(spoken = true, persona = config.deskPersona, toolIndex = DeskToolIndex.text)))
    }

    @Test fun dispatchCallsArriveWithFullLengthWordsAndGetResults() = runBlocking {
        fixture {
            val session = connectAgent()
            val events = Channel<VolcRealtimeEvent>(32)
            val collector = async { session.events.collect { events.send(it) } }
            // Longer than the 256-char DTMF argument cap, well within the 4096-char utterance cap.
            val utterance = "Give this whole thing to the mission system" + "♪ And the word never goes ♪".repeat(500)
            peer().send(functionFrame(item("call-1", DeskTools.DISPATCH, """"words": "$utterance", "title": "transmit"""")))
            val call = nextEvent(events) as VolcRealtimeEvent.FunctionCall
            assertEquals("call-1", call.callId)
            assertEquals(DeskTools.DISPATCH, call.name)
            assertEquals(utterance, call.arguments.getValue("words").jsonPrimitive.content)
            assertTrue(session.sendToolResult("call-1", buildJsonObject { put("ok", true); put("text", "Transferred") }))
            val returned = nextMessage()
            assertEquals("conversation.item.create", returned.type)
            val item = returned.getValue("items").jsonArray.single().jsonObject
            assertEquals("call-1", item.getValue("call_id").jsonPrimitive.content)
            finish(session)
            withTimeout(3_000) { collector.await() }
        }
    }

    @Test fun fullLengthWordsWithTitleAndNoteArriveEvenWhenEscaped() = runBlocking {
        fixture {
            val session = connectAgent()
            val events = Channel<VolcRealtimeEvent>(32)
            val collector = async { session.events.collect { events.send(it) } }
            val words = "Staple".repeat(VolcRealtimeProtocol.MAX_UTTERANCE_CHARS)
            val title = "Topic".repeat(VolcRealtimeProtocol.MAX_FUNCTION_ARGUMENT_CHARS)
            val note = "Ready".repeat(VolcRealtimeProtocol.MAX_FUNCTION_ARGUMENT_CHARS)
            // Some service-ends transpose non-ASCII to \uXXXX, with six characters in one word
            fun escaped(text: String) = text.map { "\\u%04x".format(it.code) }.joinToString("")
            val raw = """{"words":"${escaped(words)}","title":"${escaped(title)}","note":"${escaped(note)}"}"""
            peer().send(functionFrame(item("full", DeskTools.DISPATCH, raw)))
            val call = nextEvent(events) as VolcRealtimeEvent.FunctionCall
            assertEquals(words, call.arguments.getValue("words").jsonPrimitive.content)
            assertEquals(note, call.arguments.getValue("note").jsonPrimitive.content)
            finish(session)
            withTimeout(3_000) { collector.await() }
        }
    }

    private fun audio(type: String, response: String, request: String? = null) = buildJsonObject {
        put("type", type); put("response_id", response)
        request?.let { put("event_id", it) }
    }.toString()

    @Test fun aNoticeEndsSpokenOnlyWhenItsResponseFinishes() = runBlocking {
        fixture {
            val session = connectAgent()
            val events = Channel<VolcRealtimeEvent>(32)
            val collector = async { session.events.collect { events.send(it) } }
            // The previous sentence is still being broadcast: after it is broadcast, this report is not finished. Wait for the client to recognize that it is broadcasting before submitting the report. This is also the order on the slow machine.
            peer().send(audio(VolcRealtimeProtocol.AUDIO_STARTED, "r0"))
            withTimeout(3_000) { while (events.receive() !is VolcRealtimeEvent.AssistantAudioStarted) Unit }
            val ends = Channel<Boolean>(4)
            assertTrue(session.sendNotice("The one that ordered the dailies. It's done") { ends.trySend(it) })
            val notice = nextMessage()
            assertEquals("speech_text_buffer.commit", notice.type)
            peer().send(audio(VolcRealtimeProtocol.AUDIO_DONE, "r0"))
            peer().send(audio(VolcRealtimeProtocol.AUDIO_STARTED, "r1", notice.getValue("event_id").jsonPrimitive.content))
            delay(200)
            assertTrue("The last sentence is finished, it's just started. It's not finished", ends.isEmpty)
            peer().send(audio(VolcRealtimeProtocol.AUDIO_DONE, "r1"))
            assertEquals(true, withTimeout(3_000) { ends.receive() })
            finish(session)
            withTimeout(3_000) { collector.await() }
        }
    }

    @Test fun aNoticeCutByTheUserOrACancelEndsUnspoken() = runBlocking {
        fixture {
            val session = connectAgent()
            val collector = async { session.events.collect {} }
            val ends = Channel<Boolean>(4)
            assertTrue(session.sendNotice("The one that ordered the dailies. It's done") { ends.trySend(it) })
            assertEquals("speech_text_buffer.commit", nextMessage().type)
            peer().send(audio(VolcRealtimeProtocol.AUDIO_STARTED, "r1"))
            peer().send("""{"type":"${VolcRealtimeProtocol.USER_STARTED}","item_id":"u1"}""")
            assertEquals(false, withTimeout(3_000) { ends.receive() })
            // The service's not finished
            assertTrue(session.sendNotice("Check the weather. It's clear tomorrow") { ends.trySend(it) })
            assertEquals("speech_text_buffer.commit", nextMessage().type)
            peer().send(audio(VolcRealtimeProtocol.AUDIO_STARTED, "r2"))
            peer().send(audio(VolcRealtimeProtocol.CANCELED, "r2"))
            assertEquals(false, withTimeout(3_000) { ends.receive() })
            finish(session)
            withTimeout(3_000) { collector.await() }
        }
    }

    @Test fun aNoticeStillPendingWhenTheCallEndsEndsUnspoken() = runBlocking {
        fixture {
            val session = connectAgent()
            val ends = Channel<Boolean>(4)
            assertTrue(session.sendNotice("The one that ordered the dailies. It's done") { ends.trySend(it) })
            assertEquals("speech_text_buffer.commit", nextMessage().type)
            finish(session)
            assertEquals(false, withTimeout(3_000) { ends.receive() })
        }
    }

    @Test fun oversizedOrMalformedDeskArgumentsAreAnsweredWithErrors() = runBlocking {
        fixture {
            val session = connectAgent()
            val events = Channel<VolcRealtimeEvent>(32)
            val collector = async { session.events.collect { events.send(it) } }
            val cases = listOf(
                item("huge", DeskTools.DISPATCH, """{"words":"${"Word".repeat(VolcRealtimeProtocol.maxArgumentCharsFor(DeskTools.DISPATCH))}","title":"x"}"""),
                item("empty", DeskTools.DISPATCH, """{"words":"","title":"x"}"""),
                item("missing", DeskTools.ANSWER, """"words": "7:00""""),
                item("extra", DeskTools.DISPATCH, """"words": "Call me an alarm clock," "title": "x", "foo": "x""""),
                item("number", DeskTools.CANCEL, """{"task_id":1}"""),
                item("old", "ultronpro_request", """"utterance": "Call me an alarm clock""""),
                item("dtmf", "send_dtmf", """{"digits":"1"}"""),
                item("other", "dial_number", """{"number":"123"}"""),
            )
            for (case in cases) peer().send(functionFrame(case))
            val errors = (1..cases.size).map { nextMessage() }
            val contents = errors.flatMap { frame ->
                frame.getValue("items").jsonArray.map {
                    it.jsonObject.getValue("content").jsonArray.single().jsonObject.getValue("text").jsonPrimitive.content
                }
            }
            assertTrue(contents.all { it.contains("invalid_arguments") || it.contains("unsupported_tool") })
            assertTrue(contents.any { it.contains("unsupported_tool") })
            assertFalse(events.tryReceive().isSuccess)
            finish(session)
            withTimeout(3_000) { collector.await() }
        }
    }

    @Test fun phoneCallsOnlyLetAskOwnerThroughNotTheUserDeskTools() = runBlocking {
        fixture {
            val session = connectAgent(VolcRealtimeConfig(enablePhoneDtmf = true))
            val events = Channel<VolcRealtimeEvent>(32)
            val collector = async { session.events.collect { events.send(it) } }
            peer().send(functionFrame(item("ask", DeskTools.ASK_OWNER, """"question": "The other side asked if it could be Sunday."""")))
            val call = nextEvent(events) as VolcRealtimeEvent.FunctionCall
            assertEquals(DeskTools.ASK_OWNER, call.name)
            assertEquals("They asked if they could change it to Sunday", call.arguments.getValue("question").jsonPrimitive.content)
            // The user reception desk's delivery tool is not registered on the phone. The client returns to unsupported_tool without handing it over to the top
            peer().send(functionFrame(item("dispatch", DeskTools.DISPATCH, """"words": "Call me a seat," "title": "x"""")))
            assertTrue(nextMessage().toString().contains("unsupported_tool"))
            assertFalse(events.tryReceive().isSuccess)
            // The only text that this protocol can give to the model is a text that speech_text_buffer: has not been prompted to enter, or that it has not been sent back to false, and nothing has been sent
            assertFalse(session.sendCue("[Tips] Master answer: seven o'clock"))
            assertFalse(session.sendContext("[Tip] Job completed"))
            finish(session)
            withTimeout(3_000) { collector.await() }
        }
    }

    @Test fun toolSetupTimeoutIsBoundedAndNeverRetries() = runBlocking {
        fixture(autoAck = true, ackTools = false, timeoutMs = 250) {
            val failure = runCatching { client.connect(credentials, VolcRealtimeConfig(agentTools = true)) }
                .exceptionOrNull()
            assertEquals(VolcRealtimeException.Kind.TIMEOUT, (failure as VolcRealtimeException).kind)
            assertEquals("session.create", nextMessage().type)
            assertEquals("session.update", nextMessage().type)
            assertEquals(1, server.requestCount)
        }
    }

    private val credentials = VolcRealtimeCredentials(apiKey = "local-test-key")
    private val JsonObject.type get() = getValue("type").jsonPrimitive.content

    private fun item(id: String, name: String, arguments: String) = buildJsonObject {
        put("call_id", id); put("name", name); put("arguments", arguments)
    }

    private fun functionFrame(vararg items: JsonObject) = buildJsonObject {
        put("type", VolcRealtimeProtocol.FUNCTION_CALL)
        put("items", JsonArray(items.toList()))
    }.toString()

    private suspend fun nextEvent(events: Channel<VolcRealtimeEvent>) = withTimeout(3_000) { events.receive() }

    private inner class Fixture(val server: MockWebServer, val client: VolcRealtimeClient, val scope: CoroutineScope) : CoroutineScope by scope {
        val messages = Channel<JsonObject>(32)
        val socket = CompletableDeferred<WebSocket>()
        suspend fun peer() = withTimeout(3_000) { socket.await() }
        suspend fun nextMessage() = withTimeout(3_000) { messages.receive() }
        suspend fun connectAgent(config: VolcRealtimeConfig = VolcRealtimeConfig(agentTools = true)): VolcRealtimeSession {
            val session = client.connect(credentials, config)
            assertEquals("session.create", nextMessage().type)
            assertEquals("session.update", nextMessage().type)
            return session
        }
        suspend fun finish(session: VolcRealtimeSession) {
            session.close()
            assertEquals("session.close", nextMessage().type)
            withTimeout(3_000) { session.awaitClosed() }
        }
    }

    private suspend fun fixture(
        autoAck: Boolean = true,
        ackTools: Boolean = true,
        timeoutMs: Long = 3_000,
        block: suspend Fixture.() -> Unit,
    ) = coroutineScope {
        val server = MockWebServer()
        val http = OkHttpClient()
        val fixture = Fixture(server, VolcRealtimeClient(http, server.url("/realtime").toString(), timeoutMs, 250), this)
        server.enqueue(MockResponse().withWebSocketUpgrade(object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) { fixture.socket.complete(webSocket) }
            override fun onMessage(webSocket: WebSocket, text: String) {
                val frame = Json.parseToJsonElement(text).jsonObject
                check(fixture.messages.trySend(frame).isSuccess)
                when (frame.type) {
                    "session.create" -> if (autoAck) webSocket.send("""{"type":"session.created"}""")
                    "session.update" -> if (autoAck && ackTools) webSocket.send("""{"type":"session.updated"}""")
                    "session.close" -> webSocket.send("""{"type":"session.closed"}""")
                }
            }
            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) { webSocket.close(code, null) }
        }))
        try { fixture.block() } finally {
            http.dispatcher.executorService.shutdownNow()
            http.connectionPool.evictAll()
            server.shutdown()
        }
    }

    // The front desk description for real-time calls also carries the user-selected personality: call in the first sentence, the layer of personality is attached to the front desk, and the opening panel is at the end
    @Test fun realtimeDeskInstructionsCarryThePersona() {
        val layer = PersonaPrompt.layer("Be gentle", "Speak softly.", assistant = "Vivian")!!
        val config = VolcRealtimeConfig(systemPrompt = "Taskboard", agentTools = true, deskPersona = DeskPersona("Vivian", layer))
        val session = Json.parseToJsonElement(VolcRealtimeProtocol.create("e1", config)).jsonObject.getValue("session").jsonObject
        val instructions = session.getValue("instructions").jsonPrimitive.content
        assertEquals(DeskPrompt.user(spoken = true, persona = DeskPersona("Vivian", layer), toolIndex = DeskToolIndex.text) + "\n\n panel", instructions)
        assertTrue(instructions.contains(layer))
    }
}
