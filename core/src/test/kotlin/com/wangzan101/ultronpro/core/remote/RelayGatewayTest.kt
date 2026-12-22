package com.wangzan101.ultronpro.core.remote

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.*
import org.junit.Test
import java.net.ServerSocket

class RelayGatewayTest {
    @Test fun productionRequiresHttpsOriginWithoutCredentialsOrQuery() {
        assertEquals("https://relay.example/", RelayGateway.parse("https://relay.example").toString())
        for (bad in listOf("http://relay.example", "http://127.0.0.1", "https://user:pass@relay.example", "https://relay.example/path", "https://relay.example?key=secret", "https://relay.example/#fragment")) {
            try { RelayGateway.parse(bad); fail("unsafe address accepted") } catch (_: IllegalArgumentException) { }
        }
    }

    @Test fun pairingSendsOnlyCodeAndChecksReturnedEndpoint() = runBlocking {
        MockWebServer().use { server ->
            server.start()
            server.enqueue(MockResponse().setBody("""{"deviceToken":"${"d".repeat(43)}","mcpUrl":"${server.url("/mcp")}"}"""))
            val result = RelayGateway(server.url("/"), RelayGateway.http()).pair("one-time-code")
            val sent = Json.parseToJsonElement(server.takeRequest().body.readUtf8()).jsonObject
            assertEquals("one-time-code", sent.getValue("code").jsonPrimitive.content)
            assertEquals(setOf("code"), sent.keys)
            assertFalse(result.toString().contains(result.deviceToken))
        }
    }

    @Test fun redirectsNeverReceivePairingSecrets() = runBlocking {
        MockWebServer().use { server -> MockWebServer().use { other ->
            server.start(); other.start()
            server.enqueue(MockResponse().setResponseCode(307).setHeader("Location", other.url("/pair")))
            try { RelayGateway(server.url("/"), RelayGateway.http()).pair("one-time-code"); fail() }
            catch (_: RelayGateway.Failure) { }
            assertEquals(0, other.requestCount)
        } }
    }

    @Test fun revokedGatewayCanBeForgottenWithoutClearingAnotherDevice() = runBlocking {
        MockWebServer().use { server ->
            server.start(); server.enqueue(MockResponse().setResponseCode(401))
            RelayGateway(server.url("/"), RelayGateway.http()).unpair("old-device-token")
            assertEquals("DELETE", server.takeRequest().method)
        }
    }

    /** The nature of the failure is different when the pairing code is rejected by the gateway (401/403) and when the gateway cannot be connected and the gateway returns other errors. */
    private suspend fun pairFailure(setup: (MockWebServer) -> Unit): RelayGateway.Failure {
        var failure: RelayGateway.Failure? = null
        MockWebServer().use { server ->
            server.start(); setup(server)
            try { RelayGateway(server.url("/"), RelayGateway.http()).pair("one-time-code") }
            catch (e: RelayGateway.Failure) { failure = e }
        }
        return requireNotNull(failure) { "pairing unexpectedly succeeded" }
    }

    @Test fun rejectedPairingCodeIsToldApartFromOtherFailures() = runBlocking {
        // The gateway expressly rejects pairing: it is wrong, expired or used.
        for (code in listOf(401, 403)) assertTrue("HTTP $code",
            pairFailure { it.enqueue(MockResponse().setResponseCode(code).setBody("""{"error":"invalid_pairing_code"}""")) }.unauthorized)
        // All other things are universal failures: the gateway has been matched with other mobile phones, and the return content is not correct.
        assertFalse(pairFailure { it.enqueue(MockResponse().setResponseCode(409).setBody("""{"error":"pairing_unavailable"}""")) }.unauthorized)
        assertFalse(pairFailure { it.enqueue(MockResponse().setResponseCode(200).setBody("""{"deviceToken":"short","mcpUrl":"https://elsewhere.example/mcp"}""")) }.unauthorized)
        // It's not even connected to the Internet.
        val port = ServerSocket(0).use { it.localPort }
        var unreachable: RelayGateway.Failure? = null
        try { RelayGateway("http://127.0.0.1:$port/".toHttpUrl(), RelayGateway.http()).pair("one-time-code") }
        catch (e: RelayGateway.Failure) { unreachable = e }
        assertNotNull(unreachable)
        assertFalse(unreachable!!.unauthorized)
    }

    /**
     * The gateway pairing limit flow (over 5 within one minute of the same client) and the login error are 403, which is only the wrong number in body;
     * The 403 blocked by the intermediate device is not even in the format of the gateway. The pairing code is rejected only if the gateway explicitly states that the pairing code is invalid.
     */
    @Test fun onlyTheGatewaysInvalidCodeCountsAsARejectedPairingCode() = runBlocking {
        assertFalse("rate limited", pairFailure { it.enqueue(MockResponse().setResponseCode(403).setBody("""{"error":"access_denied"}""")) }.unauthorized)
        assertFalse("blocked by a proxy", pairFailure { it.enqueue(MockResponse().setResponseCode(403).setBody("<html><body>403 Forbidden</body></html>")) }.unauthorized)
        assertFalse("empty body", pairFailure { it.enqueue(MockResponse().setResponseCode(403)) }.unauthorized)
        assertFalse("another gateway error", pairFailure { it.enqueue(MockResponse().setResponseCode(403).setBody("""{"error":"invalid_device_token"}""")) }.unauthorized)
        assertTrue("wrong code", pairFailure { it.enqueue(MockResponse().setResponseCode(403).setBody("""{"error":"invalid_pairing_code"}""")) }.unauthorized)
    }

    /**
     * When the gateway current is limited (the same client exceeds 5 times in one minute), what you should do is to wait for one minute, not check the address, network and pairing code, so it is counted separately.
     * Only the access_denied stated by the gateway counts as current limit: pairing code rejection, 403 blocked by the intermediate device, other gateway errors, and other status codes do not count.
     */
    @Test fun onlyTheGatewaysAccessDeniedCountsAsRateLimitedPairing() = runBlocking {
        assertTrue("rate limited", pairFailure { it.enqueue(MockResponse().setResponseCode(403).setBody("""{"error":"access_denied"}""")) }.rateLimited)
        assertFalse("wrong code", pairFailure { it.enqueue(MockResponse().setResponseCode(403).setBody("""{"error":"invalid_pairing_code"}""")) }.rateLimited)
        assertFalse("blocked by a proxy", pairFailure { it.enqueue(MockResponse().setResponseCode(403).setBody("<html><body>403 Forbidden</body></html>")) }.rateLimited)
        assertFalse("empty body", pairFailure { it.enqueue(MockResponse().setResponseCode(403)) }.rateLimited)
        assertFalse("another gateway error", pairFailure { it.enqueue(MockResponse().setResponseCode(403).setBody("""{"error":"invalid_device_token"}""")) }.rateLimited)
        assertFalse("another status", pairFailure { it.enqueue(MockResponse().setResponseCode(409).setBody("""{"error":"access_denied"}""")) }.rateLimited)
    }
}
