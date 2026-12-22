package com.wangzan101.ultronpro.cap.web

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import com.wangzan101.ultronpro.core.cap.web.DownloadAddressPolicy
import com.wangzan101.ultronpro.core.cap.web.DownloadInfo
import com.wangzan101.ultronpro.cap.sandbox.JVM_GATE
import okhttp3.Dns
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files
import java.util.concurrent.TimeUnit
import com.wangzan101.ultronpro.core.workspace.SandboxTree

class WebDownloadsTest {
    @get:Rule val tmp = TemporaryFolder()
    private val server = MockWebServer()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private lateinit var ws: File
    private val cookieCalls = mutableListOf<String>()

    /** The test server is on this machine: only itself is allowed, and other addresses follow the rules of the real machine (not allowed on this machine or on the LAN). */
    private fun allowServer(url: String): String? =
        if (url.startsWith(server.url("/").toString())) null else DownloadAddressPolicy.refusal(url)

    private fun downloads(maxBytes: Long = 1L shl 20, maxFiles: Int = 50, maxTotalBytes: Long = 1L shl 30, timeoutMs: Long = 60_000) = WebDownloads(
        ws, JVM_GATE, SandboxTree(), OkHttpClient(), cookies = { url -> cookieCalls += url; "sid=abc" }, scope = scope, maxBytes = maxBytes,
        maxFiles = maxFiles, maxTotalBytes = maxTotalBytes, timeoutMs = timeoutMs, addressRefusal = ::allowServer, dns = Dns.SYSTEM)

    @Before
    fun setUp() {
        ws = tmp.newFolder("c-conv")
        server.start()
    }

    @After
    fun tearDown() {
        // Some examples are only registered and not finished with downloads: waiting for the download to be finished before closing the server
        // Otherwise, the off-line connection that hits the bug exit (android.util.Log throws in JVM) is accidentally dropped in the back of the process.
        runBlocking { withTimeoutOrNull(10_000) { scope.coroutineContext[Job]!!.children.forEach { it.join() } } }
        scope.cancel()
        server.shutdown()
    }

    private fun WebDownloads.awaitDone(path: String, ms: Long = 5_000) = runBlocking {
        val end = System.currentTimeMillis() + ms
        while (list().first { it.file == path }.status == "running" && System.currentTimeMillis() < end) kotlinx.coroutines.delay(20)
        list().first { it.file == path }
    }

    /** When the download is not finished, report the failure reasons written down together. Only when there is an occasional failure can you tell which step and what went wrong. */
    private fun assertDone(info: DownloadInfo, note: String = "") =
        assertEquals("${note}error=${info.error}", "done", info.status)

    @Test
    fun downloadLandsInWorkspaceWithCookiesUaAndReferer() {
        server.enqueue(MockResponse().setBody("hello pdf").setHeader("Content-Type", "application/pdf"))
        val d = downloads()
        val url = server.url("/files/report.pdf").toString()
        val path = d.start(url, "TestUA/1", null, "application/pdf", "https://shop.example.com/page")
        assertEquals("/workspace/downloads/report.pdf", path)
        val info = d.awaitDone(path)
        assertDone(info)
        assertEquals(9L, info.bytes)
        assertEquals("application/pdf", info.mime)
        assertEquals("hello pdf", File(ws, "downloads/report.pdf").readText())
        val req = server.takeRequest(1, TimeUnit.SECONDS)!!
        assertEquals("sid=abc", req.getHeader("Cookie"))
        assertEquals("TestUA/1", req.getHeader("User-Agent"))
        assertEquals("https://shop.example.com/page", req.getHeader("Referer"))
    }

    @Test
    fun maliciousFilenameSanitized() {
        server.enqueue(MockResponse().setBody("x"))
        val d = downloads()
        val path = d.start(server.url("/dl").toString(), "UA", "attachment; filename=\"../../x.sh\"", null, null)
        assertEquals("/workspace/downloads/x.sh", path)
        d.awaitDone(path)
        assertTrue(File(ws, "downloads/x.sh").isFile)
        assertFalse(File(ws, "x.sh").exists())
    }

    @Test
    fun nameRules() {
        assertEquals("report.pdf", WebDownloads.fileName("attachment; filename*=UTF-8''report.pdf; filename=\"old.pdf\"", "https://a/b", null))
        assertEquals("Quarterly report. pdf", WebDownloads.fileName("attachment; filename*=UTF-8''%E5%AD%A3%E5%BA%A6%E6%8A%A5%E5%91%8A.pdf", "https://a/b", null))
        assertEquals("invoice.pdf", WebDownloads.fileName(null, "https://a.example.com/x/invoice.pdf?token=1", null))
        // Control characters, two-way controllers (can disguise exe as pdf), opening point, backslash path removed
        assertEquals("evilfdp.exe", WebDownloads.fileName("attachment; filename=\"evil‮fdp.exe\"", "https://a/b", null))
        assertEquals("a b.txt", WebDownloads.fileName("attachment; filename=\"a\u0000\u0007 b.txt\"", "https://a/b", null))
        assertEquals("x.sh", WebDownloads.fileName("attachment; filename=\"..\\\\..\\\\x.sh\"", "https://a/b", null))
        assertEquals("env", WebDownloads.fileName("attachment; filename=\".env\"", "https://a/b", null))
        assertEquals("download", WebDownloads.fileName("attachment; filename=\"..\"", "https://a.example.com/", null))
        // Long, short byte, keep extension
        val long = WebDownloads.fileName("attachment; filename=\"${"Man".repeat(200)}.pdf\"", "https://a/b", null)
        assertTrue(long, long.endsWith(".pdf") && long.toByteArray().size <= 200)
    }

    @Test
    fun sameNameGetsANumber() {
        repeat(3) { server.enqueue(MockResponse().setBody("x$it")) }
        val d = downloads()
        val paths = (1..3).map { d.start(server.url("/a.txt").toString(), "UA", null, null, null) }
        assertEquals(listOf("/workspace/downloads/a.txt", "/workspace/downloads/a (2).txt", "/workspace/downloads/a (3).txt"), paths)
    }

    @Test
    fun oversizeAbortedAndPartialDeleted() {
        server.enqueue(MockResponse().setBody(Buffer().write(ByteArray(4096))))
        val d = downloads(maxBytes = 1024)
        val path = d.start(server.url("/big.bin").toString(), "UA", null, null, null)
        val info = d.awaitDone(path)
        assertEquals("failed", info.status)
        assertEquals("too_large", info.error)
        assertFalse(File(ws, "downloads/big.bin").exists())
    }

    @Test
    fun declaredOversizeRefusedBeforeReading() {
        server.enqueue(MockResponse().setBody(Buffer().write(ByteArray(4096))))
        val d = downloads(maxBytes = 1024)
        val info = d.awaitDone(d.start(server.url("/big2.bin").toString(), "UA", null, null, null))
        assertEquals("too_large", info.error)
    }

    @Test
    fun statusRunningThenDone() {
        server.enqueue(MockResponse().setBody(Buffer().write(ByteArray(64 * 1024))).throttleBody(8 * 1024, 100, TimeUnit.MILLISECONDS))
        val d = downloads()
        val path = d.start(server.url("/slow.bin").toString(), "UA", null, null, null)
        assertEquals("running", d.list().single().status)
        assertDone(d.awaitDone(path, 10_000))
        assertEquals(64L * 1024, d.list().single().bytes)
    }

    @Test
    fun httpErrorIsAFailedDownload() {
        server.enqueue(MockResponse().setResponseCode(404))
        val d = downloads()
        val info = d.awaitDone(d.start(server.url("/missing.pdf").toString(), "UA", null, null, null))
        assertEquals("failed", info.status)
        assertEquals("http_404", info.error)
        assertFalse(File(ws, "downloads/missing.pdf").exists())
    }

    /**
     * The error branch downloaded in the background will record a line android.util.Log: it cannot be thrown in the unit test (see android/util/Log.java in the test source code),
     * Otherwise, if the exception leaks out of the coroutine, the download will always stop running and will be counted to a test head behind the same process.
     */
    @Test
    fun unexpectedErrorInBackgroundDownloadIsRecordedAsFailed() {
        server.enqueue(MockResponse().setBody("x"))
        val d = WebDownloads(ws, JVM_GATE, SandboxTree(), OkHttpClient(), cookies = { throw IllegalStateException("boom") },
            scope = scope, addressRefusal = ::allowServer, dns = Dns.SYSTEM)
        val info = d.awaitDone(d.start(server.url("/a.pdf").toString(), "UA", null, null, null))
        assertEquals("failed", info.status)
        assertTrue(info.error, info.error.orEmpty().contains("IllegalStateException"))
    }

    /** Only errors such as TLS/handshake will be fetched from the page, and the address rules will still pass before changing the path; if the connection cannot be made normally, it will not be changed. */
    @Test
    fun pageFallbackOnlyForTlsFailures() {
        val host = "127.0.0.1"
        val local = { url: String -> if (url.toHttpUrlOrNull()?.host in setOf(host, server.url("/").host)) null else DownloadAddressPolicy.refusal(url) }
        val d = WebDownloads(ws, JVM_GATE, SandboxTree(), OkHttpClient(), { null }, scope, addressRefusal = local, dns = Dns.SYSTEM)
        var asked = 0
        val viaPage: suspend (Long) -> Pair<ByteArray, String?>? = { asked++; "%PDF".toByteArray() to "application/pdf" }
        // A port that only returns clear text: the handshake fails when connecting to it using https
        val plain = java.net.ServerSocket(0, 1, java.net.InetAddress.getByName(host))
        val answering = Thread {
            runCatching { while (true) plain.accept().use { it.getOutputStream().write("HTTP/1.1 400 Bad Request\r\n\r\n".toByteArray()) } }
        }.apply { isDaemon = true; start() }
        val tls = d.awaitDone(d.start("https://$host:${plain.localPort}/a.pdf", "UA", null, null, null, viaPage = viaPage))
        plain.close(); answering.interrupt()
        assertDone(tls); assertEquals(1, asked)
        // No one listens to the port: normal network error, type of error, no change
        val closed = MockWebServer().apply { start() }.let { s -> s.url("/b.pdf").toString().also { s.shutdown() } }
        val net = d.awaitDone(d.start(closed, "UA", null, null, null, viaPage = viaPage))
        assertEquals("failed", net.status); assertEquals(1, asked)
        assertTrue(net.error!!, net.error!!.startsWith("network_error (") && "Exception" in net.error!!)
    }

    @Test
    fun onlyWebAddressesAreFetched() {
        val d = downloads()
        val path = d.start("file:///etc/passwd", "UA", null, null, null)
        assertEquals("failed", d.list().single { it.file == path }.status)
        assertTrue(cookieCalls.isEmpty())
    }

    @Test
    fun savedBytesFromBlobAndDataUrls() {
        val d = downloads()
        val blob = d.save("blob:https://a.example.com/123", null, "text/csv", "a,b\n1,2".toByteArray())
        assertEquals("/workspace/downloads/download.csv", blob)
        assertDone(d.list().single { it.file == blob })
        val data = d.dataUrl("data:text/plain;base64,aGVsbG8=", "attachment; filename=\"hi.txt\"")
        assertEquals("/workspace/downloads/hi.txt", data)
        assertEquals("hello", File(ws, "downloads/hi.txt").readText())
        val big = WebDownloads(ws, JVM_GATE, SandboxTree(), OkHttpClient(), { null }, scope, maxBlobBytes = 4)
        val refused = big.save("blob:x", null, null, ByteArray(10))
        assertEquals("too_large", big.list().single { it.file == refused }.error)
    }

    @Test
    fun dataUrlNonBase64PayloadUsesUrlByteSemantics() {
        val d = downloads()
        fun check(payload: String, name: String, expected: ByteArray, base64: Boolean = false) {
            val marker = if (base64) ";base64" else ""
            val path = d.dataUrl("data:application/octet-stream$marker,$payload", null, suggested = name)
            assertDone(d.list().single { it.file == path }, "$payload: ")
            assertArrayEquals(payload, expected, File(ws, "downloads/$name").readBytes())
        }
        check("a+b", "literal-plus.bin", byteArrayOf(0x61, 0x2B, 0x62))
        check("a%2Bb", "escaped-plus.bin", byteArrayOf(0x61, 0x2B, 0x62))
        check("%20", "escaped-space.bin", byteArrayOf(0x20))
        check("a b", "literal-space.bin", byteArrayOf(0x61, 0x20, 0x62))
        check("%FF%80", "non-utf8.bin", byteArrayOf(0xFF.toByte(), 0x80.toByte()))
        check("A+%20%FF Snowpost", "mixed.bin", byteArrayOf(
            0x41, 0x2B, 0x20, 0xFF.toByte(), 0xE9.toByte(), 0x9B.toByte(), 0xAA.toByte(),
            0x20, 0x70, 0x6F, 0x73, 0x74))
        // Untransformed Unicode write clearly by UTF-8 without %HH string decode
        check("Snow+Psyl", "unicode.bin", byteArrayOf(
            0xE9.toByte(), 0x9B.toByte(), 0xAA.toByte(), 0x2B,
            0xF0.toByte(), 0x9F.toByte(), 0x98.toByte(), 0x80.toByte()))
        // The Base64 path remains unchanged, and the control case covers NUL, non-UTF-8 and plus bytes at the same time
        check("AP8r", "base64.bin", byteArrayOf(0x00, 0xFF.toByte(), 0x2B), base64 = true)
    }

    @Test
    fun dataUrlRejectsMalformedPercentEscapes() {
        val d = downloads()
        for (payload in listOf("%", "%0", "%GG", "%0G", "%G0", "abc%2")) {
            val path = d.dataUrl("data:application/octet-stream,$payload", null, suggested = "bad.bin")
            val info = d.list().last()
            assertEquals(payload, path, info.file)
            assertEquals(payload, "failed", info.status)
            assertEquals(payload, "bad_data_url", info.error)
        }
        assertFalse(File(ws, "downloads/bad.bin").exists())
    }

    /** The name (<a download>) given on the link on the page is used for each download, and the cleaning rules remain the same; the name in the response header takes precedence, and the URL last. */
    @Test
    fun pageGivenNamesReachEveryDownloadPath() {
        val d = downloads()
        // blob: and data: have no response headers, and do not use the URL as the name: they are given by the page.
        assertEquals("/workspace/downloads/report.csv", d.save("blob:https://a.example.com/1", null, "text/csv", "a".toByteArray(), suggested = "report.csv"))
        assertEquals("/workspace/downloads/note.txt", d.dataUrl("data:text/plain;base64,aGVsbG8=", null, suggested = "note.txt"))
        // Page Cleans up names: Remove Path
        assertEquals("/workspace/downloads/x.sh", d.save("blob:https://a.example.com/2", null, null, "a".toByteArray(), suggested = "../../x.sh"))
        // http: The name given by the page is ranked before the URL and after the response header.
        server.enqueue(MockResponse().setBody("1"))
        server.enqueue(MockResponse().setBody("2"))
        assertEquals("/workspace/downloads/ Monthly newspaper.pdf", d.start(server.url("/dl?id=1").toString(), "UA", null, "application/pdf", null, suggested = "Monthly. pdf"))
        assertEquals("/workspace/downloads/from-header.pdf",
            d.start(server.url("/dl?id=2").toString(), "UA", "attachment; filename=\"from-header.pdf\"", null, null, suggested = "page.pdf"))
        // Ask the page for your name first and then register: waitNamed waits while asking, and you will get it after asking.
        val before = d.count()
        d.withPageName({ kotlinx.coroutines.delay(100); "later.bin" }) { name -> d.save("blob:https://a.example.com/3", null, null, "b".toByteArray(), name) }
        runBlocking { d.awaitNamed(2_000) }
        assertEquals(listOf("/workspace/downloads/later.bin"), d.since(before).map { it.file })
        // Pages are not available and download as well. Use another name
        val before2 = d.count()
        d.withPageName({ error("page gone") }) { name -> d.save("blob:https://a.example.com/4", null, "text/csv", "c".toByteArray(), name) }
        runBlocking { d.awaitNamed(2_000) }
        assertEquals(listOf("/workspace/downloads/download.csv"), d.since(before2).map { it.file })
    }

    @Test
    fun symlinkedDownloadsDirIsRefused() {
        val outside = tmp.newFolder("outside")
        Files.createSymbolicLink(File(ws, "downloads").toPath(), outside.toPath())
        server.enqueue(MockResponse().setBody("x"))
        val d = downloads()
        val info = d.awaitDone(d.start(server.url("/a.txt").toString(), "UA", null, null, null))
        assertEquals("failed", info.status)
        assertEquals("unsafe_path", info.error)
        assertTrue(outside.list()!!.isEmpty())
    }

    @Test
    fun everyRedirectHopIsChecked() {
        // Go to LAN, port on the machine: no
        server.enqueue(MockResponse().setResponseCode(302).setHeader("Location", "http://192.168.1.1/router.cfg"))
        server.enqueue(MockResponse().setResponseCode(301).setHeader("Location", "http://127.0.0.1:1/x"))
        val d = downloads()
        val a = d.awaitDone(d.start(server.url("/a.bin").toString(), "UA", null, null, null))
        // The error indicates which address was stopped
        assertTrue(a.error, a.error.orEmpty().startsWith("blocked_redirect") && "192.168.1.1" in a.error.orEmpty())
        val b = d.awaitDone(d.start(server.url("/b.bin").toString(), "UA", null, null, null))
        assertTrue(b.error, b.error.orEmpty().startsWith("blocked_redirect") && "127.0.0.1" in b.error.orEmpty())
        assertTrue(File(ws, "downloads").list()!!.isEmpty())
        // The same server is always following and pressing the jump address belt Cookie
        server.enqueue(MockResponse().setResponseCode(302).setHeader("Location", "/final/c.txt"))
        server.enqueue(MockResponse().setBody("ok"))
        val c = d.awaitDone(d.start(server.url("/c.txt").toString(), "UA", null, null, null))
        assertDone(c)
        assertTrue(cookieCalls.any { it.endsWith("/final/c.txt") })
    }

    @Test
    fun privateAddressesAreNotFetchedAtAll() {
        val d = WebDownloads(ws, JVM_GATE, SandboxTree(), OkHttpClient(), { null }, scope)
        for (u in listOf("http://127.0.0.1:${server.port}/x", "http://localhost:${server.port}/x", "http://10.0.0.2/x", "http://[::1]/x")) {
            d.start(u, "UA", null, null, null)
            val error = d.list().last().error.orEmpty()
            assertTrue(error, error.startsWith("blocked_address (") && u.toHttpUrlOrNull()!!.host in error)
        }
        assertEquals(0, server.requestCount)
    }

    @Test
    fun perTaskQuotaAndTimeout() {
        repeat(2) { server.enqueue(MockResponse().setBody("12345")) }
        val d = downloads(maxFiles = 2)
        val p1 = d.start(server.url("/1.txt").toString(), "UA", null, null, null)
        val p2 = d.start(server.url("/2.txt").toString(), "UA", null, null, null)
        val p3 = d.start(server.url("/3.txt").toString(), "UA", null, null, null)
        assertDone(d.awaitDone(p1))
        assertDone(d.awaitDone(p2))
        assertEquals("download_limit", d.list().single { it.file == p3 }.error)

        server.enqueue(MockResponse().setBody("x".repeat(10)))
        val small = downloads(maxTotalBytes = 4)
        assertEquals("download_limit", small.awaitDone(small.start(server.url("/big.txt").toString(), "UA", null, null, null)).error)
        assertFalse(File(ws, "downloads/big.txt").exists())

        server.enqueue(MockResponse().setBody(Buffer().write(ByteArray(64 * 1024))).throttleBody(1024, 200, TimeUnit.MILLISECONDS))
        val slow = downloads(timeoutMs = 500)
        val info = slow.awaitDone(slow.start(server.url("/slow2.bin").toString(), "UA", null, null, null), 10_000)
        assertEquals("timed_out", info.error)
        assertFalse(File(ws, "downloads/slow2.bin").exists())
    }

    @Test
    fun namesAreCappedAt80Characters() {
        val n = WebDownloads.fileName("attachment; filename=\"${"a".repeat(150)}.pdf\"", "https://a/b", null)
        assertEquals(80, n.length)
        assertTrue(n.endsWith(".pdf"))
        val cjk = WebDownloads.fileName("attachment; filename=\"${"Man".repeat(100)}.pdf\"", "https://a/b", null)
        assertTrue(cjk, cjk.codePointCount(0, cjk.length) <= 80 && cjk.endsWith(".pdf"))
    }

    @Test
    fun dataUrlLengthCheckedBeforeDecoding() {
        val d = WebDownloads(ws, JVM_GATE, SandboxTree(), OkHttpClient(), { null }, scope, maxBlobBytes = 30)
        d.dataUrl("data:text/plain;base64," + "A".repeat(100), null)
        assertEquals("too_large", d.list().last().error)
        d.dataUrl("data:text/plain," + "a".repeat(100), null)
        assertEquals("too_large", d.list().last().error)
        val ok = d.dataUrl("data:text/plain;base64,aGVsbG8=", "attachment; filename=\"h.txt\"")
        assertDone(d.list().single { it.file == ok })
    }

    @Test
    fun hardLinkedDownloadNameIsNeverWrittenThrough() {
        val outside = tmp.newFolder("outside2")
        val private = File(outside, "db").apply { writeText("keep") }
        File(ws, "downloads").mkdirs()
        Files.createLink(File(ws, "downloads/a.txt").toPath(), private.toPath())
        server.enqueue(MockResponse().setBody("new"))
        val d = downloads()
        val path = d.start(server.url("/a.txt").toString(), "UA", null, null, null)
        assertEquals("/workspace/downloads/a (2).txt", path) // Existing names never covered
        d.awaitDone(path)
        assertEquals("keep", private.readText())
    }
}
