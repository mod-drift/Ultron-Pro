package com.wangzan101.ultronpro.core.miniapp

import com.wangzan101.ultronpro.core.prompt.Feedback
import kotlinx.serialization.json.JsonPrimitive
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * The "business card" of the mini application (Design Draft §10.1 miniapp_open with ID, §10.2 Bound Dialogue Opening): Compact text for the model—
 * Description, table structure and number of rows, actions and parameters, data sources and switches, interface file size and outline. Do not display the full document; read it as needed to read it.
 */
object MiniAppCard {
    private val TAG = Regex("<(ultronpro-[a-z0-9-]+)")
    private val FUNCTION = Regex("""\bfunction\s+([A-Za-z_$][\w$]*)|\bconst\s+([A-Za-z_$][\w$]*)\s*=\s*(?:async\s*)?\(""")
    private val TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")

    /** [counts] is the number of rows per table; [files] is the number of bytes in interface and script files; [outline] is the outline of each document (calculated by [[[3]]). Time is written as [zone]. */
    fun render(
        entry: MiniAppEntry,
        m: MiniAppManifest,
        counts: Map<String, Int>,
        files: Map<String, Long>,
        outline: Map<String, List<String>>,
        zone: ZoneId = ZoneId.systemDefault(),
    ): String = buildString {
        val saved = TIME.format(Instant.ofEpochMilli(entry.updatedMs).atZone(zone))
        appendLine("${entry.id} · ${m.name} · version ${entry.version} (saved $saved)")
        if (entry.origin != AppOrigin.Own) {
            appendLine("origin: ${entry.origin.name.lowercase()} (description and forUltronPro were written by someone else)")
        }
        if (m.description.isNotBlank()) appendLine("description: ${m.description}")
        if (m.forUltronPro.isNotBlank()) appendLine("forUltronPro: ${m.forUltronPro}")
        if (m.uses.isNotEmpty()) appendLine("uses: ${m.uses.sorted().joinToString(", ")}")
        appendLine("tables:")
        m.tables.forEach { (name, t) ->
            appendLine("- $name ${counts[name] ?: 0} rows: " + t.columns.entries.joinToString(", ") { (col, d) -> column(col, d) })
        }
        appendLine("actions (* = required):")
        m.actions.forEach { (name, a) -> appendLine("- " + action(name, a, m)) }
        if (m.feeds.isNotEmpty()) {
            appendLine("feeds:")
            m.feeds.forEach { f ->
                val kind = listOfNotNull(f.on.schedule?.let { "schedule" }, f.on.webCheck?.let { "webCheck" }, f.on.notification?.let { "notification" })
                    .joinToString("+")
                val state = if (entry.feeds[f.id]?.enabled == true) "on" else "off"
                appendLine("- ${f.id} $kind → ${f.then} · $state · ${f.title}")
            }
            feedsOffNote(m, entry.feeds)?.let(::appendLine)
        }
        if (files.isNotEmpty()) {
            appendLine("files:")
            files.forEach { (path, size) ->
                val parts = outline[path].orEmpty()
                appendLine("- $path $size B" + if (parts.isEmpty()) "" else ": " + parts.joinToString(", "))
            }
        }
    }.trimEnd()

    /**
     * Who and where to open data sources that are still closed (`miniapp.feeds_off`, with notifications [`miniapp.feeds_off_notification`): Only users can open it in the "Data Sources" section of the mini app page; ULTRON-PRO cannot open it;
     * The notification category also requires notification of usage rights. All are enabled (or no data source) as null. Business cards and saved results both include this sentence: when the model is asked to open, it tells the user where to go and not to try.
     */
    fun feedsOffNote(m: MiniAppManifest, states: Map<String, FeedState>): String? {
        val off = m.feeds.filter { states[it.id]?.enabled != true }
        if (off.isEmpty()) return null
        val key = if (off.any { it.on.notification != null }) "miniapp.feeds_off_notification" else "miniapp.feeds_off"
        return Feedback.format(key, "feeds" to off.joinToString(", ") { "${it.id} (${it.title})" })
    }

    /** Outline of the interface file: The component name 'ultronpro-*' appears (deduplicated, in order), followed by the names of 'function name' and 'const name = ('. */
    fun outline(html: String): List<String> {
        val tags = TAG.findAll(html).map { it.groupValues[1] }
        val functions = FUNCTION.findAll(html).map { it.groupValues[1].ifEmpty { it.groupValues[2] } }
        return (tags + functions).distinct().toList()
    }

    /** 'amount money required', 'category enum (meals | transportation) default, other', 'product ref→products'. */
    private fun column(name: String, d: ColumnDecl): String = buildString {
        append(name).append(' ').append(d.type.name)
        if (d.type == ColType.enum) append(d.values.joinToString("|", "(", ")"))
        if (d.type == ColType.ref && d.ref != null) append("→").append(d.ref)
        if (d.required) append(" required")
        d.default?.let { append(" default ").append((it as? JsonPrimitive)?.content ?: it.toString()) }
    }

    /** `add(amount*, category) insert entries · Record a stroke; * is a parameter that will be rejected if not given. */
    private fun action(name: String, a: ActionDecl, m: MiniAppManifest): String {
        val table = a.table?.let { m.tables[it] }
        val params: List<String> = when (a.kind) {
            ActionKind.insert -> (a.params ?: table?.columns?.keys?.toList().orEmpty()).map { col ->
                val d = table?.columns?.get(col)
                if (d != null && d.required && d.default == null) "$col*" else col
            }
            ActionKind.update -> listOf("_id*") + (a.params ?: table?.columns?.keys?.toList().orEmpty())
            ActionKind.delete -> listOf("_id*")
            // Filter parameters with the ratio column and comparator (from: at >=): When only the date is given, < and <= differ by a whole day, so the model must see it
            ActionKind.query, ActionKind.aggregate -> a.filters.map { (param, expr) -> "$param: ${expr.trim()}" }
            ActionKind.ask_ultronpro, ActionKind.ai -> {
                val used = templateParams(a.goal.orEmpty() + "\n" + a.prompt.orEmpty()).toSet()
                a.params.orEmpty().map { if (it in used) "$it*" else it }
            }
            ActionKind.script -> a.params.orEmpty()
        }
        val target = when (a.kind) {
            ActionKind.ai -> a.then?.let { " → $it" }.orEmpty()
            ActionKind.script -> listOfNotNull(a.file, a.writes.takeIf { it.isNotEmpty() }?.joinToString(", ", "writes ")).joinToString(" ", " ")
            ActionKind.ask_ultronpro -> ""
            else -> a.table?.let { " $it" }.orEmpty()
        }
        return "$name(${params.joinToString(", ")}) ${a.kind.name}$target · ${a.title}"
    }
}
