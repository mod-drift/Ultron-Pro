package com.wangzan101.ultronpro.cap.web

import android.view.WindowManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.webkit.WebViewAssetLoader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.int
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.coroutines.resume
import kotlin.math.abs

/** Real machine test: The page script reads the element tree, reads the page, and checks the input. The fixture is provided from the test package via WebViewAssetLoader, and the second hostname is used to build the cross-source framework. */
@RunWith(AndroidJUnit4::class)
class PageScriptTest {
    private val instr = InstrumentationRegistry.getInstrumentation()
    private val ctx = instr.targetContext
    private lateinit var host: WebHost
    private lateinit var tab: WebTab
    private lateinit var page: PageScript

    private fun fixture(name: String) = "https://appassets.androidplatform.net/assets/web-fixtures/$name"

    @Before
    fun setUp() {
        val bounds = ctx.getSystemService(WindowManager::class.java).currentWindowMetrics.bounds
        val dpi = ctx.resources.displayMetrics.densityDpi
        instr.runOnMainSync {
            host = WebHost(ctx, bounds.width(), bounds.height(), dpi)
            val assets = WebViewAssetLoader.AssetsPathHandler(instr.context)
            val main = WebViewAssetLoader.Builder().addPathHandler("/assets/", assets).build()
            val other = WebViewAssetLoader.Builder().setDomain("fixtures2.androidplatform.net").addPathHandler("/assets/", assets).build()
            tab = WebTab(ctx, "t1", "task-1", listOf(main, other))
            host.attach(tab)
        }
        page = PageScript(tab)
    }

    @After
    fun tearDown() {
        instr.runOnMainSync {
            tab.destroy()
            host.close()
        }
    }

    private fun open(name: String) = runBlocking {
        assertTrue("load $name", tab.load(fixture(name)))
        page.install()
    }

    private suspend fun js(script: String): String = withContext(Dispatchers.Main) {
        suspendCancellableCoroutine { c -> tab.view.evaluateJavascript(script) { c.resume(it) } }
    }

    private suspend fun tree(): JsonObject = Json.parseToJsonElement(page.tree()).jsonObject
    private fun JsonObject.els() = this["els"]!!.jsonArray.map { it.jsonObject }
    private fun JsonObject.str(k: String) = this[k]?.jsonPrimitive?.content
    private suspend fun byId(id: String) = tree().els().firstOrNull { it.str("id") == id }
    private suspend fun refOf(id: String): String {
        val els = tree().els()
        val i = els.indexOfFirst { it.str("id") == id }
        assertTrue("$id not in tree", i >= 0)
        return "@e${i + 1}"
    }

    @Test
    fun readsBlobUrlsTheSiteAlreadyRevoked() = runBlocking<Unit> {
        open("files.html")
        // Common practice on web pages: web sites, dot downloads, revoke immediately; web sites are not available when downloading wiretaps
        suspend fun revokedUrl(text: String) = Json.parseToJsonElement(js(
            "(function(){var u=URL.createObjectURL(new Blob(['$text'],{type:'text/csv'}));URL.revokeObjectURL(u);return u;})()",
        )).jsonPrimitive.content
        val first = page.readBlob(revokedUrl("a,b"), 1024) as PageScript.Blob.Ok
        assertEquals("a,b", String(first.bytes))
        assertEquals("text/csv", first.mime)
        // Read only the scripts (used by the user browser) that are only downloaded on the same page as the screen scripts
        val downloadsOnly = PageScript(tab, useDocumentStart = false, downloadsOnly = true)
        downloadsOnly.install()
        val second = downloadsOnly.readBlob(revokedUrl("c,d"), 1024) as PageScript.Blob.Ok
        assertEquals("c,d", String(second.bytes))
    }

    @Test
    fun rolesAndAccessibleNames() = runBlocking<Unit> {
        open("elements.html")
        val expected = mapOf(
            "b1" to ("button" to "external label"),
            "b2" to ("button" to "area label"),
            "i3" to ("textbox" to "associated label"),
            "img4" to ("image" to "alternative text"),
            "b5" to ("button" to "prompt title"),
            "i6" to ("textbox" to "placeholder text"),
            "b7" to ("button" to "button text"),
            "a8" to ("link" to "Link text"),
            "s9" to ("combobox" to "option one"),
            "c10" to ("checkbox" to "check"),
            "h11" to ("heading" to "third-level heading"),
            "d12" to ("button" to "Area of the Portable"),
            "ce13" to ("textbox" to "Editing area: existing content"),
            "file14" to ("file" to "Select file"),
        )
        val els = tree().els().associateBy { it.str("id") }
        for ((id, rn) in expected) {
            val e = els[id] ?: throw AssertionError("$id missing")
            assertEquals("$id role", rn.first, e.str("r"))
            assertEquals("$id name", rn.second, e.str("n"))
        }
        assertEquals("1", els["a8"]!!.str("c"))
        assertEquals("1", els["i3"]!!.str("e"))
        assertEquals("0", els["h11"]!!.str("c"))
    }

    @Test
    fun focusAndPlaceholderCarried() = runBlocking<Unit> {
        open("elements.html")
        js("document.getElementById('i6').focus()")
        val els = tree().els().associateBy { it.str("id") }
        assertEquals("1", els["i6"]!!.str("f"))
        assertNull(els["b7"]!!["f"])
        assertEquals("Placeholder Text", els["i6"]!!.str("ph"))
        assertNull(els["b7"]!!["ph"])
    }

    @Test
    fun hiddenAndOffscreenExcluded() = runBlocking<Unit> {
        open("elements.html")
        val ids = tree().els().mapNotNull { it.str("id") }.toSet()
        assertTrue("b7" in ids)
        for (h in listOf("h-none", "h-vis", "h-op", "h-op2", "h-zero", "h-off", "h-below")) assertFalse("$h listed", h in ids)
    }

    @Test
    fun coveredElementExcluded() = runBlocking<Unit> {
        open("elements.html")
        assertNull(byId("under"))
        assertTrue(tree().els().any { it.str("n") == "Mask" })
    }

    @Test
    fun openShadowRootIncluded() = runBlocking<Unit> {
        open("shadow.html")
        val ids = tree().els().mapNotNull { it.str("id") }
        assertTrue("inshadow" in ids)
        assertFalse("inclosed" in ids)
    }

    @Test
    fun sameOriginFrameOffsetApplied() = runBlocking<Unit> {
        open("frames.html")
        val btn = pollTree { it.els().filter { e -> e.str("id") == "childbtn" }.takeIf { l -> l.isNotEmpty() } }
        assertEquals("only the same-origin child is read", 1, btn.size)
        val b = btn[0]
        assertTrue("x=${b.str("x")}", abs(b["x"]!!.jsonPrimitive.int - 60) <= 1)
        assertTrue("y=${b.str("y")}", abs(b["y"]!!.jsonPrimitive.int - 110) <= 1)
    }

    @Test
    fun crossOriginFrameListedAsFrame() = runBlocking<Unit> {
        open("frames.html")
        val frame = pollTree { it.els().firstOrNull { e -> e.str("r") == "frame" } }
        assertEquals("Embedded page: fixtures2.androidplatform.net", frame.str("n"))
    }

    @Test
    fun passwordValueNeverExposed() = runBlocking<Unit> {
        open("elements.html")
        val raw = page.tree()
        assertFalse(raw.contains("secret123"))
        assertFalse("role override must not expose the value", raw.contains("hunter22"))
        assertEquals("Password: filled with 9 bits", byId("pw")!!.str("n"))
        assertEquals(FieldValue.Password(9), page.fieldValue(refOf("pw")))
        js("document.getElementById('pw').focus()")
        assertEquals(FieldValue.Password(9), page.fieldValue(null))
        js("document.getElementById('i6').focus()")
        assertEquals(FieldValue.Text(""), page.fieldValue(null))
        assertEquals(FieldValue.NotAField, page.fieldValue(refOf("b7")))
    }

    @Test
    fun capsAt400AndMarksTruncated() = runBlocking<Unit> {
        open("long.html")
        val t = tree()
        assertEquals(400, t.els().size)
        assertTrue(t["trunc"]!!.jsonPrimitive.boolean)
    }

    @Test
    fun noDomAttributesWritten() = runBlocking<Unit> {
        assertTrue(tab.load(fixture("elements.html")))
        val before = js("document.documentElement.outerHTML")
        page.install()
        page.tree()
        page.centerOf("@e1")
        page.hitTest("@e1")
        page.readPage(12_000, 0)
        assertEquals(before, js("document.documentElement.outerHTML"))
    }

    @Test
    fun statesAndLinkTargetsCarried() = runBlocking<Unit> {
        open("elements.html")
        js("document.getElementById('c10').checked=true;document.getElementById('b7').disabled=true;" +
            "document.getElementById('b1').setAttribute('aria-expanded','true')")
        val els = tree().els().associateBy { it.str("id") }
        assertEquals("checked", els["c10"]!!.str("st"))
        assertEquals("disabled", els["b7"]!!.str("st"))
        assertEquals("expanded", els["b1"]!!.str("st"))
        assertNull(els["b2"]!!.str("st"))
        // Links to other websites are all written; only written paths from the same source
        assertEquals("https://example.com/x", els["a8"]!!.str("u"))
        val own = tree().els().first { it.str("n") == "Text Link" }
        assertEquals("/assets/web-fixtures/long.html", own.str("u"))
    }

    @Test
    fun wholePageReadIncludesTextOutsideMain() = runBlocking<Unit> {
        open("elements.html")
        val text = Json.parseToJsonElement(page.readPage(12_000, 0, scroll = false, whole = true)).jsonObject.str("text")!!
        assertTrue(text, text.contains("Navigation Link") && text.contains("Footer Text") && text.contains("First paragraph of the text"))
    }

    @Test
    fun readPageMainContentAndHeadings() = runBlocking<Unit> {
        open("elements.html")
        val p = Json.parseToJsonElement(page.readPage(12_000, 0)).jsonObject
        val text = p.str("text")!!
        assertTrue(text, text.lines().contains("# Main title"))
        assertTrue(text, text.lines().contains("# The title of the section"))
        assertTrue(text, text.contains("First paragraph of the text"))
        assertFalse(text, text.contains("Navigation Link"))
        assertFalse(text, text.contains("Footer Text"))
        val links = p["links"]!!.jsonArray.map { it.jsonObject }
        assertTrue("$links", links.any { it.str("text") == "Text Link" && it.str("url") == fixture("long.html") })
        val images = p["images"]!!.jsonArray.map { it.jsonObject }
        assertTrue("$images", images.any { it.str("alt") == "Text Picture" })
        assertFalse(p["truncated"]!!.jsonPrimitive.boolean)
    }

    @Test
    fun readPagePaginates() = runBlocking<Unit> {
        open("long.html")
        val all = StringBuilder()
        var offset = 0
        var pages = 0
        while (true) {
            val p = Json.parseToJsonElement(page.readPage(10_000, offset)).jsonObject
            val text = p.str("text")!!
            all.append(text)
            pages++
            val next = p["nextOffset"]?.jsonPrimitive?.intOrNull ?: break
            assertTrue(p["truncated"]!!.jsonPrimitive.boolean)
            assertEquals(offset + text.length, next)
            offset = next
            assertTrue("too many pages", pages < 50)
        }
        assertTrue(pages > 1)
        val markers = Regex("P-(\\d{4})").findAll(all).map { it.groupValues[1].toInt() }.toList()
        assertEquals((1..4000).toList(), markers)
    }

    @Test
    fun readPageNoScrollLeavesLazyContentAlone() = runBlocking<Unit> {
        open("long.html")
        js("window.scrollTo(0, 50)")
        val text = Json.parseToJsonElement(page.readPage(30_000, 0, scroll = false)).jsonObject.str("text")!!
        assertFalse(text.contains("LAZY-LOADED-SECTION"))
        assertEquals(0 to 50, page.scrollState(null))
    }

    @Test
    fun readPageTriggersLazyLoadAndRestoresScroll() = runBlocking<Unit> {
        open("long.html")
        js("window.scrollTo(0, 50)")
        assertEquals(0 to 50, page.scrollState(null))
        val text = Json.parseToJsonElement(page.readPage(30_000, 0)).jsonObject.str("text")!!
        assertTrue(text.contains("LAZY-LOADED-SECTION"))
        assertEquals(0 to 50, page.scrollState(null))
    }

    @Test
    fun bridgeNotDiscoverable() = runBlocking<Unit> {
        open("elements.html")
        val n = page.bridgeName
        val exposed = js(
            "Object.getOwnPropertyNames(window).filter(function (k) { try { var v = window[k];" +
                " return v && typeof v === 'object' && typeof v.tree === 'function'; } catch (e) { return false; } }).length"
        )
        assertEquals("0", exposed)
        assertEquals("\"undefined\"", js("typeof window['$n']()"))
        assertEquals("\"undefined\"", js("typeof window['$n']('guess')"))
        assertEquals("false", js("Object.getOwnPropertyDescriptor(window, '$n').configurable"))
        js("try { window['$n'] = null; delete window['$n']; } catch (e) {}")
        assertEquals("\"function\"", js("typeof window['$n']"))
    }

    @Test
    fun documentStartBeatsPagePoisoning() = runBlocking<Unit> {
        page.install()
        assumeTrue("document-start injection not supported", page.documentStart)
        assertTrue(tab.load(fixture("poison.html")))
        val t = tree()
        assertTrue("$t", t.els().any { it.str("id") == "btn" && it.str("r") == "button" })
    }

    @Test
    fun digestGivesPartsDialogsAndDeclaredTimes() = runBlocking<Unit> {
        open("digest.html")
        val raw = page.digest()!!
        val d = com.wangzan101.ultronpro.core.cap.web.PageDigest.parse(raw)
        assertEquals(1, d.dialogs.size)
        assertTrue(d.dialogs[0].joinToString(" ").contains("We use cookies"))
        val r = com.wangzan101.ultronpro.core.cap.web.PageDigest.render(d, unfold = false)
        assertTrue(r.text, r.text.contains("# Rain expected tomorrow"))
        // Lines are broken into a row (previews are usually taken from that line); there are no entries in the other line. Each line is divided into one line at the time of expansion
        val lines = r.text.lines()
        assertTrue(r.text, lines.any { it.startsWith("<<collapsed") && it.contains("More stories") })
        assertFalse(r.text, lines.any { !it.startsWith("<<collapsed") && it.contains("Story four") })
        val open = com.wangzan101.ultronpro.core.cap.web.PageDigest.render(d, unfold = true).text.lines()
        assertTrue(open.toString(), "Story four" in open && open.none { it.startsWith("<<collapsed") })
        assertTrue(r.links.any { it.second == "https://agency.example.org/report" })
        val (published, updated) = com.wangzan101.ultronpro.core.cap.web.PageDigest.dates(d.signals)
        assertEquals("2026-10-20T08:30:00+08:00", published)
        assertEquals("2026-10-21T09:00:00Z", updated)
        assertTrue(page.contentSample()!!.first > 0)
    }

    @Test
    fun bridgeOnlyInMainFrame() = runBlocking<Unit> {
        page.install()
        assertTrue(tab.load(fixture("frames.html")))
        page.tree()
        delay(300)
        val n = page.bridgeName
        assertEquals("\"function\"", js("typeof window['$n']"))
        assertEquals("\"undefined\"", js("typeof document.getElementById('same').contentWindow['$n']"))
    }

    @Test
    fun revealedPasswordInFrameStaysHidden() = runBlocking<Unit> {
        open("export.html")
        delay(300)
        page.tree()
        js("document.getElementById('pwframe').contentWindow.reveal()")
        assertEquals("\"text\"", js("document.getElementById('pwframe').contentDocument.getElementById('framepw').type"))
        assertFalse(page.tree().contains("frame-secret-7"))
    }

    @Test
    fun autocompletePasswordTreatedAsPassword() = runBlocking<Unit> {
        open("export.html")
        assertFalse(page.tree().contains("pw-secret-5"))
        assertEquals(FieldValue.Password("pw-secret-5".length), page.fieldValue(refOf("pw2")))
    }

    @Test
    fun cardValuesNeverExposedButCodesAreRead() = runBlocking<Unit> {
        open("export.html")
        val raw = page.tree()
        assertFalse(raw.contains("card-secret-6"))
        assertEquals("13 bit filled", byId("card")!!.str("n"))
        // Authentication code frames readable as usual
        assertTrue(raw.contains("otp-secret-4"))
        assertTrue(raw.contains("otp-area-secret-9"))
        // Check against old read values after typing (only in App, not to model)
        assertEquals(FieldValue.Text("card-secret-6"), page.fieldValue(refOf("card")))
    }

    @Test
    fun lateInjectionRotatesBridgePerDocument() = runBlocking<Unit> {
        val late = PageScript(tab, useDocumentStart = false)
        assertTrue(tab.load(fixture("host.html")))
        late.install()
        assertFalse(late.documentStart)
        val first = late.bridgeName
        assertTrue(late.tree().contains("btn"))
        assertTrue(tab.load(fixture("elements.html")))
        assertTrue(late.tree().contains("b7"))
        val second = late.bridgeName
        assertTrue("$first vs $second", first != second)
        assertEquals("\"undefined\"", js("typeof window['$first']"))
    }

    @Test
    fun revealedPasswordStaysHidden() = runBlocking<Unit> {
        open("export.html")
        js("revealPassword()")
        assertEquals("\"text\"", js("document.getElementById('pw').type"))
        val raw = page.tree()
        assertFalse(raw.contains("pw-secret-1"))
        assertEquals(FieldValue.Password("pw-secret-1".length), page.fieldValue(refOf("pw")))
    }

    private suspend fun <T : Any> pollTree(timeoutMs: Long = 5_000, pick: (JsonObject) -> T?): T {
        val end = System.currentTimeMillis() + timeoutMs
        var last: JsonObject
        do {
            last = tree()
            pick(last)?.let { return it }
            delay(200)
        } while (System.currentTimeMillis() < end)
        throw AssertionError("not found in tree: $last")
    }
}
