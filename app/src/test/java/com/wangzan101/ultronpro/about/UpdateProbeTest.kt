package com.wangzan101.ultronpro.about

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.Call
import okhttp3.EventListener
import okhttp3.OkHttpClient
import okhttp3.Response
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Check three sources for updates: GitHub API; mirror redirects `/releases/latest` (302); mirror itself follows the release page (200).
 * Read the APK file name and sha256 from the attachment page when publishing the page.
 */
class UpdateProbeTest {
    private val server = MockWebServer()
    private lateinit var api: String
    private lateinit var releases: String
    private lateinit var mirror: String

    @Before fun start() {
        server.start()
        api = server.url("/api").toString()
        releases = server.url("/releases").toString()
        mirror = server.url("/mirror/").toString()
    }

    @After fun stop() = server.shutdown()

    private fun dispatcher(block: (String) -> MockResponse) = object : Dispatcher() {
        override fun dispatch(request: RecordedRequest): MockResponse = block(request.path.orEmpty())
    }

    private val digest = "sha256:" + "a".repeat(64)

    private fun assetsPage(vararg apks: Pair<String, String?>) = buildString {
        append("<ul>")
        for ((name, sha) in apks) {
            append("<li><a href=\"/mod-drift/Ultron-Pro/releases/download/v0.3.0/$name\">$name</a>")
            sha?.let { append("<span>sha256:$it</span>") }
            append("</li>")
        }
        append("</ul>")
    }

    @Test fun readsReleaseFromGitHubApi() = runTest {
        server.dispatcher = dispatcher {
            MockResponse().setBody(
                """{"tag_name":"v0.3.0","name":"ULTRON-PRO 0.3.0","body":"- New stuff","published_at":"2026-11-01T00:00:00Z",
                   "html_url":"https://github.com/mod-drift/Ultron-Pro/releases/tag/v0.3.0",
                   "assets":[{"name":"ULTRON-PRO-v0.3.0.apk","browser_download_url":"https://github.com/mod-drift/Ultron-Pro/releases/download/v0.3.0/ULTRON-PRO-v0.3.0.apk","size":123,"digest":"$digest"}]}""",
            )
        }
        val found = UpdateProbe.fetch(UpdateChecker.defaultClient(), "", api, releases, emptyList(), "ULTRON-PRO/test")
        assertNotNull(found)
        assertEquals("0.3.0", found!!.version)
        assertEquals("https://github.com/mod-drift/Ultron-Pro/releases/download/v0.3.0/ULTRON-PRO-v0.3.0.apk", found.apkUrl)
        assertEquals(123L, found.apkSize)
        assertEquals(digest, found.apkDigest)
    }

    @Test fun rejectsOversizedMetadataWithoutAContentLength() = runTest {
        val metadata = """{"tag_name":"v0.3.0","assets":[]}"""
        server.enqueue(MockResponse().setChunkedBody(metadata.padEnd(2 * 1024 * 1024 + 1), 8192))
        val found = UpdateProbe.fetch(UpdateChecker.defaultClient(), mirror, api, releases, emptyList(), "ULTRON-PRO/test")
        assertNull(found)
        assertEquals(1, server.requestCount)
    }

    @Test fun rejectsOversizedReleaseAndAssetPages() = runTest {
        val releasePage = """<a href="/releases/tag/v0.3.0">latest</a>"""
        server.dispatcher = dispatcher { path ->
            when {
                path.endsWith("/api") -> MockResponse().setResponseCode(403)
                path.endsWith("/latest") -> MockResponse().setBody(releasePage.padEnd(2 * 1024 * 1024 + 1))
                else -> MockResponse().setResponseCode(404)
            }
        }
        assertNull(UpdateProbe.fetch(UpdateChecker.defaultClient(), mirror, api, releases, emptyList(), "ULTRON-PRO/test"))
        server.dispatcher = dispatcher { path ->
            when {
                path.endsWith("/api") -> MockResponse().setResponseCode(403)
                path.endsWith("/latest") -> MockResponse().setBody(releasePage)
                else -> MockResponse().setBody(assetsPage("ULTRON-PRO-v0.3.0.apk" to null).padEnd(2 * 1024 * 1024 + 1))
            }
        }
        assertNull(UpdateProbe.fetch(UpdateChecker.defaultClient(), mirror, api, releases, emptyList(), "ULTRON-PRO/test"))
    }

    /** When the image does not proxy API (403), return to the release page: 302 to get the tag from the Location, and then get the file name and summary from the attachment page. */
    @Test fun mirrorApi403FallsBackToRedirectingReleasePage() = runTest {
        server.dispatcher = dispatcher { path ->
            when {
                path.endsWith("/api") -> MockResponse().setResponseCode(403)
                path.endsWith("/releases/latest") ->
                    MockResponse().setResponseCode(302)
                        .setHeader("Location", "https://github.com/mod-drift/Ultron-Pro/releases/tag/v0.3.0")
                path.endsWith("/expanded_assets/v0.3.0") ->
                    MockResponse().setBody(assetsPage(
                        "ULTRON-PRO-v0.3.0-arm64.apk" to "b".repeat(64),
                        "ULTRON-PRO-v0.3.0.apk" to "a".repeat(64),
                    ))
                else -> MockResponse().setResponseCode(404)
            }
        }
        // The image settings for API only indicate that it does not represent API and continues with the trial release page.
        val found = UpdateProbe.fetch(UpdateChecker.defaultClient(), mirror, api, releases, listOf("arm64-v8a"), "ULTRON-PRO/test")
        assertNotNull(found)
        assertEquals("0.3.0", found!!.version)
        assertEquals(releases.trimEnd('/') + "/download/v0.3.0/ULTRON-PRO-v0.3.0-arm64.apk", found.apkUrl)
        assertEquals("sha256:" + "b".repeat(64), found.apkDigest)
        assertTrue(found.pageUrl.endsWith("/tag/v0.3.0"))
    }

    /** Some images follow to the end by themselves: `/releases/latest` directly returns the 200 release page. */
    @Test fun mirrorServingLatestPageDirectlyIsRead() = runTest {
        server.dispatcher = dispatcher { path ->
            when {
                path.endsWith("/api") -> MockResponse().setResponseCode(403)
                path.endsWith("/releases/latest") -> MockResponse().setBody(
                    "<html><a href=\"/mod-drift/Ultron-Pro/releases/tag/v0.4.0\">latest</a></html>",
                )
                path.endsWith("/expanded_assets/v0.4.0") -> MockResponse().setBody(assetsPage("ULTRON-PRO-v0.4.0.apk" to "c".repeat(64)))
                else -> MockResponse().setResponseCode(404)
            }
        }
        val found = UpdateProbe.fetch(UpdateChecker.defaultClient(), mirror, api, releases, emptyList(), "ULTRON-PRO/test")
        assertEquals("0.4.0", found?.version)
        assertEquals("sha256:" + "c".repeat(64), found?.apkDigest)
    }

    /** When the attachment page cannot be read, use a fixed name to spell out the full architecture package address. At least you can still try it when downloading. */
    @Test fun missingAssetPageStillProducesTheUniversalApkUrl() = runTest {
        server.dispatcher = dispatcher { path ->
            when {
                path.endsWith("/api") -> MockResponse().setResponseCode(403)
                path.endsWith("/releases/latest") ->
                    MockResponse().setResponseCode(302).setHeader("Location", "https://github.com/mod-drift/Ultron-Pro/releases/tag/v0.5.0")
                else -> MockResponse().setResponseCode(404)
            }
        }
        val found = UpdateProbe.fetch(UpdateChecker.defaultClient(), mirror, api, releases, emptyList(), "ULTRON-PRO/test")
        assertEquals("0.5.0", found?.version)
        assertEquals(releases.trimEnd('/') + "/download/v0.5.0/ULTRON-PRO-v0.5.0.apk", found?.apkUrl)
        assertNull(found?.apkDigest)
    }

    @Test fun publishedAssetsWithoutACompatibleApkOnlyOfferTheReleasePage() = runTest {
        for (assets in listOf(assetsPage("ULTRON-PRO-v0.3.0-arm64.apk" to null), assetsPage())) {
            server.dispatcher = dispatcher { path ->
                when {
                    path.endsWith("/api") -> MockResponse().setResponseCode(403)
                    path.endsWith("/releases/latest") ->
                        MockResponse().setResponseCode(302).setHeader("Location", "/releases/tag/v0.3.0")
                    else -> MockResponse().setBody(assets)
                }
            }
            val found = UpdateProbe.fetch(UpdateChecker.defaultClient(), mirror, api, releases, listOf("x86_64"), "ULTRON-PRO/test")
            assertEquals("0.3.0", found?.version)
            assertEquals("$releases/tag/v0.3.0", found?.pageUrl)
            assertNull(found?.apkUrl)
        }
    }

    /** When connecting directly to GitHub, if the API clearly returns an HTTP error (current limit, etc.), it will be considered that it was not found this time and no more web page requests will be made. */
    @Test fun directGitHubApiFailureDoesNotFetchTheReleasePage() = runTest {
        var requests = 0
        server.dispatcher = dispatcher {
            requests++
            MockResponse().setResponseCode(500)
        }
        assertNull(UpdateProbe.fetch(UpdateChecker.defaultClient(), "", api, releases, emptyList(), "ULTRON-PRO/test"))
        assertEquals(1, requests)
    }

    /** When there is a network error (not an HTTP response), the direct connection also returns to the release page: GitHub itself may just be blocked by the API. */
    @Test fun directNetworkFailureFallsBackToReleasePage() = runTest {
        server.dispatcher = dispatcher { path ->
            when {
                path.endsWith("/api") -> MockResponse().setSocketPolicy(okhttp3.mockwebserver.SocketPolicy.DISCONNECT_AT_START)
                path.endsWith("/releases/latest") ->
                    MockResponse().setResponseCode(302).setHeader("Location", "https://github.com/mod-drift/Ultron-Pro/releases/tag/v0.6.0")
                path.endsWith("/expanded_assets/v0.6.0") -> MockResponse().setBody(assetsPage("ULTRON-PRO-v0.6.0.apk" to null))
                else -> MockResponse().setResponseCode(404)
            }
        }
        val found = UpdateProbe.fetch(UpdateChecker.defaultClient(), "", api, releases, emptyList(), "ULTRON-PRO/test")
        assertEquals("0.6.0", found?.version)
        assertNull(found?.apkDigest)
    }

    @Test fun cancellationInterruptsSlowResponseBody() = runBlocking {
        val headersReceived = CountDownLatch(1)
        val client = OkHttpClient.Builder().eventListener(object : EventListener() {
            override fun responseHeadersEnd(call: Call, response: Response) {
                headersReceived.countDown()
            }
        }).build()
        server.enqueue(MockResponse().setBody("""{"tag_name":"v0.3.0","assets":[]}""")
            .setBodyDelay(3, TimeUnit.SECONDS))
        val job = launch(Dispatchers.IO) {
            UpdateProbe.fetch(client, "", api, releases, emptyList(), "ULTRON-PRO/test")
        }
        assertTrue(withContext(Dispatchers.IO) { headersReceived.await(2, TimeUnit.SECONDS) })
        delay(200) // The response head is here, and the response body is still waiting to read into the jam.
        withTimeout(1_000) { job.cancelAndJoin() }
        assertTrue(job.isCancelled)
    }

    @Test fun mirrorTestLimitsTheWholeProbe() = runBlocking {
        val latestStarted = CountDownLatch(1)
        server.dispatcher = dispatcher { path ->
            if (path.endsWith("/api")) {
                MockResponse().setResponseCode(403).setHeadersDelay(150, TimeUnit.MILLISECONDS)
            } else {
                latestStarted.countDown()
                MockResponse().setBody("<a href=\"/releases/tag/v0.3.0\">latest</a>")
                    .setBodyDelay(2, TimeUnit.SECONDS)
            }
        }
        val result = UpdateProbe.test(mirror, OkHttpClient(), api, releases, timeoutMs = 500)
        assertTrue(latestStarted.await(1, TimeUnit.SECONDS))
        // The page is read in 2 seconds, and it's finished; when you get the null, it means the whole section is blocked, no more wall clocks compared to 1.5 seconds
        assertNull(result)
    }

    @Test fun allSourcesFailingMeansNoResult() = runTest {
        server.dispatcher = dispatcher { MockResponse().setResponseCode(500) }
        assertNull(UpdateProbe.fetch(UpdateChecker.defaultClient(), mirror, api, releases, emptyList(), "ULTRON-PRO/test"))
    }
}
