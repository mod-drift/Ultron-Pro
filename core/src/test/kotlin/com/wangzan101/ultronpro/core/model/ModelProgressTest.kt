package com.wangzan101.ultronpro.core.model

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.TimeUnit

/** Only intercept calls that have been silent: progress is counted every time a request is sent, a reply is received, and a line is added to the stream. */
class ModelProgressTest {
    @Test fun aCallThatNeverMovesEndsAfterTheQuietTime() = runTest {
        val started = currentTime
        assertNull(untilQuiet(150_000L) { CompletableDeferred<String>().await() })
        assertEquals(150_000L, currentTime - started)
    }

    @Test fun aCallThatKeepsMovingIsWaitedFor() = runTest {
        val reply = untilQuiet(150_000L) {
            repeat(10) { delay(100_000L); currentCoroutineContext()[ModelProgress]?.tick() }
            "good"
        }
        assertEquals("Okay", reply)
        assertEquals(1_000_000L, currentTime)
    }

    @Test fun aCallThatAnswersInTimeIsUntouched() = runTest {
        assertEquals("Okay", untilQuiet(150_000L) { delay(149_000L); "Okay" })
    }

    /** The adaptor requests are recorded by HttpSupport: requests are sent, responses are received, and bytes are given in the body (i.e., flow-neutral and flow-style). */
    @Test fun httpRequestsCountAsProgress() = runBlocking {
        MockWebServer().use { server ->
            val body = buildJsonObject {
                putJsonArray("choices") { add(buildJsonObject { put("finish_reason", "stop"); putJsonObject("message") { put("content", "Okay") } }) }
            }.toString()
            server.enqueue(MockResponse().setHeader("Content-Type", "application/json").setBody(body))
            server.enqueue(MockResponse().setHeader("Content-Type", "text/event-stream")
                .setBody("data: {\"choices\":[{\"delta\":{\"content\":\"Good\"}}]}\n\ndata: {\"choices\":[{\"delta\":{},\"finish_reason\":\"stop\"}]}\n\ndata: [DONE]\n\n"))
            server.start()
            val model = OpenAiCompatModel(server.url("/v1").toString().trimEnd('/'), "k", "m",
                Capabilities(true, false, 32000, false), OkHttpClient())
            val user = listOf(Message(Role.User, listOf(Part.Text("hi")), Author.User))
            val progress = ModelProgress()
            withContext(progress) { model.complete("s", user, emptyList()) }
            // Request, response received, at least one piece in the body
            val plain = progress.ticks
            assertTrue("$plain", plain >= 3L)
            withContext(progress) { model.completeStreaming("s", user, emptyList()) {} }
            assertTrue("${progress.ticks}", progress.ticks >= plain + 3)
        }
    }

    /**
     * The streamless text comes slowly (a small piece comes every 300 milliseconds, a total of more than 3 seconds), which is much longer than the silent window (1 second):
     * Each reading is byte (OkHttp reading timeout does not trigger), and it keeps moving, and calls wait until the full answer is obtained.
     */
    @Test fun aSlowlyArrivingBodyIsNotCut() = runBlocking {
        MockWebServer().use { server ->
            val answer = "Okay".repeat(120)
            val body = buildJsonObject {
                putJsonArray("choices") { add(buildJsonObject { put("finish_reason", "stop"); putJsonObject("message") { put("content", answer) } }) }
            }.toString()
            server.enqueue(MockResponse().setHeader("Content-Type", "application/json").setBody(body).throttleBody(40, 300, TimeUnit.MILLISECONDS))
            server.start()
            val model = OpenAiCompatModel(server.url("/v1").toString().trimEnd('/'), "k", "m",
                Capabilities(true, false, 32000, false), OkHttpClient())
            val user = listOf(Message(Role.User, listOf(Part.Text("hi")), Author.User))
            val started = System.nanoTime()
            val reply = untilQuiet(1_000L) { model.complete("s", user, emptyList()) }
            assertTrue("body should take longer than the quiet window", System.nanoTime() - started > 2_000_000_000L)
            assertEquals(answer, (reply!!.parts.single() as Part.Text).text)
        }
    }
}
