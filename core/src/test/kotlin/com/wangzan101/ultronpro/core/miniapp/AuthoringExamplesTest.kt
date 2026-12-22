package com.wangzan101.ultronpro.core.miniapp

import com.wangzan101.ultronpro.core.assembly.toolDispatcher
import com.wangzan101.ultronpro.core.model.Part
import com.wangzan101.ultronpro.core.run.RunId
import com.wangzan101.ultronpro.core.run.RunOrigin
import com.wangzan101.ultronpro.core.run.RunProvenance
import com.wangzan101.ultronpro.core.run.RunSpec
import com.wangzan101.ultronpro.core.screen.vision.LocScreen
import com.wangzan101.ultronpro.core.tool.ActionPass
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.ZoneOffset
import kotlin.random.Random

/**
 * Three examples of the built-in skill miniapp-authoring: each is a new miniapp_save complete parameter, the list has been checked,
 * The interface can be built using only labels recognized by the component library and handed over to miniapp_save as they are; the skill text talks about each component and each example.
 */
class AuthoringExamplesTest {
    @get:Rule val tmp = TemporaryFolder()

    private val names = listOf("ledger", "price-watch", "parcel-codes")
    private val dir = "skills/miniapp-authoring"
    private val lib = "https://lib.ultronpro.local/${ComponentLib.VERSION}/"

    private fun resource(path: String): String =
        javaClass.classLoader.getResourceAsStream("$dir/$path")!!.use { it.readBytes().toString(Charsets.UTF_8) }

    private fun example(name: String): JsonObject = Json.parseToJsonElement(resource("examples/$name.json")).jsonObject

    private fun files(e: JsonObject): Map<String, String> =
        e.getValue("files").jsonArray.associate { it.jsonObject.getValue("path").jsonPrimitive.content to it.jsonObject.getValue("content").jsonPrimitive.content }

    private val store by lazy { MiniAppStore(tmp.root.resolve("miniapps"), JdbcOpener, { 1_800_000_000_000L }, Random(3)) }

    @After fun closeAll() = store.list().forEach { store.delete(it.id) }

    private object NoHost : MiniAppHost {
        override fun scriptsAvailable() = false
        override suspend fun askUltronPro(appId: String, goal: String) = error("not used")
        override suspend fun ai(appId: String, prompt: String) = error("not used")
        override suspend fun script(appId: String, file: File, input: String) = error("not used")
    }

    @Test fun examplesPassCheck() = names.forEach { name ->
        val e = example(name)
        val m = MiniAppJson.decodeFromJsonElement(MiniAppManifest.serializer(), e.getValue("manifest"))
        assertEquals(name, emptyList<String>(), ManifestCheck.issues(m, files(e).keys))
    }

    @Test fun examplesUseOnlyKnownTags() = names.forEach { name ->
        val tags = files(example(name)).filterKeys { it.endsWith(".html") }.values
            .flatMap { html -> Regex("<(ultronpro-[a-z0-9-]+)").findAll(html).map { it.groupValues[1] } }.toSet()
        assertTrue(name, tags.isNotEmpty())
        assertTrue("$name: ${tags - ComponentLib.TAGS}", ComponentLib.TAGS.containsAll(tags))
    }

    @Test fun examplesLoadOnlyTheLibrary() = names.forEach { name ->
        val urls = files(example(name)).values.flatMap(::outsideRefs)
        assertTrue("$name: $urls", urls.all { it.startsWith(lib) })
    }

    /** The method of checking external links requires recognizing various writing methods: protocol-relative `//cdn`, other protocols, attributes and addresses in CSS; relative paths and in-page anchors are not counted. */
    @Test fun outsideRefsCatchesEveryForm() {
        val page = """
            <script src="//cdn.jsdelivr.net/npm/chart.js"></script>
            <link rel="stylesheet" href='//fonts.googleapis.com/css'>
            <img src="http://example.com/a.png"><a href="javascript:alert(1)">x</a>
            <style>body { background: url(//cdn.example.com/bg.png) }</style>
            <script>import("//esm.sh/lodash"); fetch('https://api.example.com/x')</script>
            <script src="$lib" ></script><a href="#top">top</a><img src="img/logo.png">
        """.trimIndent()
        val found = outsideRefs(page).filterNot { it.startsWith(lib) }
        listOf("//cdn.jsdelivr.net/npm/chart.js", "//fonts.googleapis.com/css", "http://example.com/a.png", "javascript:alert(1)",
            "//cdn.example.com/bg.png", "//esm.sh/lodash", "https://api.example.com/x").forEach { assertTrue("$it in $found", it in found) }
        assertTrue(found.toString(), found.none { it == "#top" || it == "img/logo.png" })
    }

    /** Addresses pointing elsewhere in the text: those with protocols, those starting with `//` and relative to the protocol (attribute values, CSS url(), and strings in scripts all count). */
    private fun outsideRefs(text: String): List<String> {
        val attrs = Regex("""(?:src|href|action)\s*=\s*["']([^"']*)["']""").findAll(text).map { it.groupValues[1].trim() }
        val css = Regex("""url\(\s*["']?([^"')\s]+)""").findAll(text).map { it.groupValues[1] }
        val bare = Regex("""(?:[a-zA-Z][a-zA-Z0-9+.-]*:)?//[A-Za-z0-9-]+(?:\.[A-Za-z0-9-]+)+[^"'\s)]*""").findAll(text).map { it.value }
        val scheme = Regex("^[a-zA-Z][a-zA-Z0-9+.-]*:")
        return (attrs + css + bare).filter { it.startsWith("//") || scheme.containsMatchIn(it) }.distinct().toList()
    }

    /**
     * The example uses the miniapp_save parameter sent as a model as it is: real storage and library, only fake host and test run.
     * After completion, the query of each component in the interface will be run as a read-only SQL on the bridge and cannot be rejected.
     */
    @Test fun examplesSaveAsNewAppsAndTheirQueriesRun() = runTest {
        val saver = MiniAppSaver(store, { _, _ -> emptyList() }, ZoneOffset.UTC)
        val port = LocalMiniAppPort(store, saver, NoHost, ZoneOffset.UTC) { _, _ -> }
        val spec = RunSpec(RunId("r1"), "I'm doing a little app", "conv-1", provenance = RunProvenance(RunOrigin.Ui))
        val d = toolDispatcher(LocScreen(), runSpec = spec, miniapps = port)
        for (name in names) {
            val r = d.execute(Part.ToolCall("c", "miniapp_save", resource("examples/$name.json")), ActionPass()).content
            assertEquals("$name: $r", "true", r.getValue("ok").jsonPrimitive.content)
            val id = r.getValue("id").jsonPrimitive.content
            val queries = files(example(name)).values.flatMap { html -> Regex("query=\"([^\"]*)\"").findAll(html).map { it.groupValues[1] } }
            assertTrue(name, queries.isNotEmpty())
            queries.forEach { sql ->
                val q = port.query(id, null, unescape(sql), JsonObject(emptyMap()), forModel = false)
                assertTrue("$name: $sql → $q", q is ActionResult.Rows)
            }
        }
        assertEquals(3, store.list().size)
    }

    /**
     * The list of price-tracked products is spelled out according to the filling method of the component library (empty values are filled in with empty strings), and each line is readable: for products that have not seen the price and have not filled in the target price,
     * The "current price" "wanted to wait" is not to be shown (see the simulator for acceptance).
     */
    @Test fun priceWatchListReadsWellBeforeAnyPrice() = runTest {
        val saver = MiniAppSaver(store, { _, _ -> emptyList() }, ZoneOffset.UTC)
        val port = LocalMiniAppPort(store, saver, NoHost, ZoneOffset.UTC) { _, _ -> }
        val d = toolDispatcher(LocScreen(), runSpec = RunSpec(RunId("r1"), "I'm doing a little app", "conv-1", provenance = RunProvenance(RunOrigin.Ui)), miniapps = port)
        val id = d.execute(Part.ToolCall("c", "miniapp_save", resource("examples/price-watch.json")), ActionPass()).content
            .getValue("id").jsonPrimitive.content
        port.run(id, "add_product", buildJsonObject { put("name", "A kettle") }, "user", allowAsk = false)
        port.run(id, "add_product", buildJsonObject { put("name", "Headphones"); put("target", 199) }, "user", allowAsk = false)
        port.run(id, "add_product", buildJsonObject { put("name", "Lamps"); put("target", 59.9) }, "user", allowAsk = false)
        port.run(id, "record_price", buildJsonObject { put("product", 2); put("price", 249.5) }, "user", allowAsk = false)
        val list = Regex("<ultronpro-list[^>]*>").find(files(example("price-watch")).getValue("ui/index.html"))!!.value
        val item = unescape(Regex("item=\"([^\"]*)\"").find(list)!!.groupValues[1])
        val rows = port.query(id, null, unescape(Regex("query=\"([^\"]*)\"").find(list)!!.groupValues[1]), JsonObject(emptyMap()), forModel = false)
            as ActionResult.Rows
        val texts = rows.rows.map { row ->
            item.replace(Regex("""\{\{(\w+)\}\}""")) { m ->
                row[rows.columns.indexOf(m.groupValues[1])].let { if (it is JsonNull) "" else it.jsonPrimitive.content }
            }
        }
        assertEquals(listOf("The kettle, I haven't seen the price", "Headphones . Current price ..249.50 Dollar ..Want to wait until .K1KT Dollar", "The lamp... hasn't seen the price... wants to wait until the 59.90 dollar"), texts)
    }

    private fun unescape(attr: String) =
        attr.replace("&quot;", "\"").replace("&#39;", "'").replace("&lt;", "<").replace("&gt;", ">").replace("&amp;", "&")

    @Test fun skillCoversEveryComponentAndExample() {
        val skill = resource("SKILL.md")
        ComponentLib.TAGS.forEach { assertTrue(it, "<$it" in skill) }
        names.forEach { assertTrue(it, "examples/$it.json" in skill) }
        assertTrue("<script src=\"https://lib.ultronpro.local/${ComponentLib.VERSION}/ultronpro-ui.js\">" in skill)
    }

    @Test fun samplesAreTheExamples() {
        // The lists and interfaces of the three templates all copy the examples in the skills, and none of them should be out of shape.
        listOf(
            "ledger" to (MiniAppSamples.LEDGER_JSON to MiniAppSamples.LEDGER_HTML),
            "price-watch" to (MiniAppSamples.PRICE_WATCH_JSON to MiniAppSamples.PRICE_WATCH_HTML),
            "parcel-codes" to (MiniAppSamples.PARCEL_JSON to MiniAppSamples.PARCEL_HTML),
        ).forEach { (name, sample) ->
            val e = example(name)
            assertEquals(name, e.getValue("manifest"), Json.parseToJsonElement(sample.first))
            assertEquals(name, files(e).getValue("ui/index.html"), sample.second)
        }
    }
}
