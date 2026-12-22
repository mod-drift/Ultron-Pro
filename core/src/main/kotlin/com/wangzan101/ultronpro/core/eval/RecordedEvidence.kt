package com.wangzan101.ultronpro.core.eval

import com.wangzan101.ultronpro.core.run.record.RunEvent
import com.wangzan101.ultronpro.core.tool.ToolIndex
import com.wangzan101.ultronpro.core.tool.Verb
import com.wangzan101.ultronpro.core.safety.verify.EvidenceLedger
import com.wangzan101.ultronpro.core.screen.observation.InputHints
import com.wangzan101.ultronpro.core.screen.observation.ObsKind
import com.wangzan101.ultronpro.core.screen.observation.Observation
import com.wangzan101.ultronpro.core.screen.observation.Place
import com.wangzan101.ultronpro.core.screen.observation.PlaceKind
import com.wangzan101.ultronpro.core.run.record.Redactor
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * Rebuild Evidence Books from Run Record。Every incoming observation in the new record is recorded. observed(Numbering):Put it back as it was.([EvidenceLedger.restore]),Same as the running book.。
 * Old record(No number. observed)Rebuild fields recorded in the books by the then-tools:Read UI Element Text(Old. screen_text,Renumbered when read 0 It's... observed)
 * and fields read in the results of the tool,It's a hint to the work model.、Annotations、Wrong doesn't count.;The assistant wrote it himself.(Command to run.、It's written in and then it's read back.)No evidence.,
 * Orders are in the area.,Line in the output as it appears in the command(Revert)I don't remember.。Both records are filled with the words of the caller's assistant to enter the input box。
 */
internal object RecordedEvidence {
    fun ledger(events: List<RunEvent>, tools: ToolIndex): EvidenceLedger =
        if (events.any { it is RunEvent.Observed && it.id > 0 }) restored(events, tools) else legacy(events, tools)

    private fun restored(events: List<RunEvent>, tools: ToolIndex): EvidenceLedger {
        val l = EvidenceLedger()
        for (e in events) when (e) {
            is RunEvent.ModelReply -> typed(e, tools)?.let(l::noteTyped)
            is RunEvent.State -> if (e.name == TAKEOVER_STATE) l.noteTakeover()
            is RunEvent.Observed -> if (e.id > 0) l.restore(e.observation())
            else -> Unit
        }
        return l
    }

    /** This time you type in the input box(Not the one who's coded in the running records.)。 */
    private fun typed(e: RunEvent.ModelReply, tools: ToolIndex): String? =
        if (e.acted && tools.verb(e.tool) == Verb.TypeText) obj(e.argsJson.orEmpty())?.s("text")?.takeIf { it != Redactor.MASK } else null

    private fun legacy(events: List<RunEvent>, tools: ToolIndex): EvidenceLedger {
        val l = EvidenceLedger()
        val args = mutableMapOf<String, JsonObject>()
        val labels = mutableMapOf<String, String>()
        val written = mutableSetOf<String>()
        var site: String? = null
        // Recent Open、Title of the page read:When there is no possibility of changing pages later,This is the page that reads the screen.
        var title: Pair<String, Int>? = null
        for (e in events) when (e) {
            is RunEvent.ModelReply -> if (e.acted) {
                val a = obj(e.argsJson.orEmpty()) ?: JsonObject(emptyMap())
                e.tool?.let { args[it] = a }
                if (tools.verb(e.tool) == Verb.TypeText) a.s("text")?.let(l::noteTyped)
            }
            is RunEvent.State -> if (e.name == TAKEOVER_STATE) l.noteTakeover()
            is RunEvent.Observed -> {
                val onSite = e.place?.kind == PlaceKind.Site
                if (onSite) site = e.place?.name
                val head = title?.takeIf { onSite }?.first
                l.add(e.observation().copy(title = head), e.step, e.atMs)
            }
            is RunEvent.ToolResult -> {
                val r = obj(e.resultJson) ?: continue
                when (tools.verb(e.tool)) {
                    Verb.Navigate, Verb.ReadPage, Verb.Tabs -> title = r.s("title")?.takeIf { r["ok"] == JsonPrimitive(true) }?.let { it to e.step }
                    // Points、Back、Button、Typing、Switch App And then I read it, not necessarily that page.
                    in PAGE_CHANGING -> title = null
                    else -> Unit
                }
                note(l, e, tools, r, args[e.tool] ?: JsonObject(emptyMap()), labels, written, site)
            }
            else -> Unit
        }
        return l
    }

    private fun note(
        l: EvidenceLedger, e: RunEvent.ToolResult, tools: ToolIndex, r: JsonObject, a: JsonObject,
        labels: MutableMap<String, String>, written: MutableSet<String>, site: String?,
    ) {
        val ok = r["ok"] == JsonPrimitive(true)
        // The old record used to rename the tool name by the current name.,Same as running time.
        val name = tools[e.tool]?.name ?: e.tool
        fun add(kind: ObsKind, text: String, place: Place? = null, authored: String? = null, title: String? = null) =
            l.add(Observation(kind, text, place = place, authored = authored, title = title), e.step, e.atMs)
        fun page() = add(ObsKind.Fact, "$name:Website ${r.s("url")},Web Title「${r.s("title").orEmpty()}」" + (r.s("httpStatus")?.let { ",HTTP Status $it" } ?: ""))
        when (tools.verb(e.tool)) {
            Verb.Navigate -> if (ok) page()
            Verb.ReadPage -> if (ok) {
                val links = r.list("links").joinToString("\n") { "Link「${it.s("text")}」${it.s("url")}" }
                val images = r.list("images").filter { !it.s("alt").isNullOrBlank() }.joinToString("\n") { "Picture「${it.s("alt")}」${it.s("url")}" }
                val read = listOf(r.s("text").orEmpty(), links, images).filter { it.isNotBlank() }.joinToString("\n")
                if (read.isNotBlank()) add(ObsKind.Read, "Web body(${r.s("url")},From the ${a.s("offset") ?: "0"} Words)\n$read", r.s("url")?.let(Place::page), title = r.s("title"))
                page()
            }
            Verb.Tabs -> if (ok) {
                val tabs = r.list("tabs").ifEmpty { listOf(r) }.filter { it.s("title") != null }
                if (tabs.isNotEmpty()) add(ObsKind.Fact, tabs.joinToString("\n", "$name:\n") { "Tab ${it.s("tabId")}:Website ${it.s("url")},Web Title「${it.s("title")}」" })
            }
            Verb.EvaluateJs -> if (ok) r.s("result")?.let { add(ObsKind.Read, "Results of web-based data scripts(${site ?: "Current Page"})\n$it", site?.let(Place::site)) }
            Verb.SiteCommand -> if (ok) r.s("result")?.let { add(ObsKind.Read, "Site Command ${a.s("name")} Outcome(${site ?: "Current Page"})\n$it", site?.let(Place::site)) }
            Verb.Script -> r.s("result")?.takeIf { it != "null" }?.let { add(ObsKind.Read, "Results of Page Script(${site ?: "Current Page"})\n$it", site?.let(Place::site)) }
            Verb.Downloads -> if (ok) r.list("downloads").takeIf { it.isNotEmpty() }?.let { list ->
                add(ObsKind.Read, list.joinToString("\n", "Download List(File name from the web page):\n") { d ->
                    listOf("file", "status", "bytes", "error").mapNotNull { k -> d.s(k)?.let { "$k=$it" } }.joinToString(" ")
                })
            }
            Verb.Capture -> if (ok) r.s("body")?.let { add(ObsKind.Read, "Network Response(${r.s("url")},HTTP ${r.s("status")})\n$it", r.s("url")?.let(Place::page)) }
            Verb.RunCommand -> r.s("output")?.let { add(ObsKind.Output, "Exit Code ${r.s("exitCode")}:\n$it", Place.command("run_command「${a.s("command")?.take(200)}」"), a.s("command")) }
            Verb.RunBundledScript -> r.s("output")?.let { add(ObsKind.Output, "Exit Code ${r.s("exitCode")}:\n$it", Place.command("run_bundled_script ${a.s("source") ?: a.s("skill")}/${a.s("script")}"), a["args"]?.toString()) }
            Verb.ReadFile -> if (ok && r.s("path") !in written) r.s("content")?.let { add(ObsKind.Output, it, Place.file("read_file ${r.s("path")}")) }
            Verb.WriteFile -> if (ok) {
                r.s("path")?.let { written += it }
                add(ObsKind.Output, "write_file Writing ${r.s("path")}(${r.s("bytesWritten")} Bytes,File now as ${r.s("size")} Bytes)")
            }
            Verb.EditFile -> if (ok) {
                r.s("path")?.let { written += it }
                add(ObsKind.Output, "edit_file Changed. ${r.s("path")}(${r.s("replacements")} Location,File now as ${r.s("size")} Bytes)")
            }
            Verb.JobOutput -> if (ok) r.s("output")?.takeIf { it.isNotEmpty() }?.let { add(ObsKind.Output, it, Place.command("job_output ${a.s("jobId")}")) }
            Verb.SearchFiles -> if (ok) r.list("matches").let { m ->
                add(ObsKind.Output, m.joinToString("\n") { "${it.s("file")}:${it.s("line")}: ${it.s("text")}" }, Place.command("search_files「${a.s("pattern")?.take(100)}」"))
            }
            Verb.ShareFile -> if (ok) add(ObsKind.Output, "share_file Saved ${r.s("savedAs")}")
            Verb.ListApps -> if (ok) r.list("apps").forEach { app -> app.s("package")?.let { p -> app.s("label")?.let { labels[p] = it } } }
            Verb.LaunchApp -> if (ok) a.s("package")?.let { p -> add(ObsKind.Fact, "$name It's open. $p" + (labels[p]?.let { "(App Name「$it」)" } ?: "")) }
            Verb.ShareText -> if (ok) a.s("package")?.let { p -> add(ObsKind.Fact, "$name It's open. $p Other Organiser(It's not out yet.)" + (labels[p]?.let { "(App Name「$it」)" } ?: "")) }
            else -> Unit
        }
    }

    private const val TAKEOVER_STATE = "waiting_takeover"
    private val PAGE_CHANGING = setOf(Verb.Tap, Verb.Back, Verb.PressKey, Verb.TypeText, Verb.Swipe, Verb.Interact, Verb.Script, Verb.OpenLink, Verb.LaunchApp, Verb.ShareText,
        Verb.ShowAlarms, Verb.AddCalendarEvent, Verb.SetWheel)

    private fun obj(s: String): JsonObject? = runCatching { Json.parseToJsonElement(s) as? JsonObject }.getOrNull()
    private fun JsonObject.s(k: String): String? = (this[k] as? JsonPrimitive)?.contentOrNull
    private fun JsonObject.list(k: String): List<JsonObject> = (this[k] as? JsonArray)?.mapNotNull { it as? JsonObject }.orEmpty()
}
