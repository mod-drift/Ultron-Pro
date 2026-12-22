package com.wangzan101.ultronpro.core.miniapp

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement

/** Json used to read and write app.json: Unknown keys will directly report an error (typos in the list should be discovered early), and the default value will not be written. */
val MiniAppJson = Json { ignoreUnknownKeys = false; encodeDefaults = false }

/** Additional capabilities that can be declared in uses: ai to adjust lightweight models, net page networking, tasks to be sent to ULTRON-PRO, script script actions. */
val KNOWN_USES = setOf("ai", "net", "task", "script")

/** List of small applications app.json (Design Draft §6.2). Whether it is legal or not is judged by [ManifestCheck], and the analysis only takes into account the shape. */
@Serializable
data class MiniAppManifest(
    val schema: Int = 1,
    val name: String,
    val description: String = "",
    /** For ULTRON-PRO, "When, how, when, how, how, how, how, how, how, how, how, how, how, how, how, how, how, how, how, how, how, how, how, how, how, how, how, how, how, how, how, how, how, how, how, how, how, how, how, how, how, how, how, how, how, how, how, how, how, how, how, how, how, how, how, how, how, how, how, how, how, how, how, how, how, how, how, how, how, how, how, how, how, how, how, how, how, how, how, how, how, how, how, how, how, how, how, how, how, how, how, how, how, how, how, how, how, how, how, how, how, how, how, how, how, how, how, how, how, how, how, how, how, how. */
    val forUltronPro: String = "",
    val tables: Map<String, TableDecl> = emptyMap(),
    val actions: Map<String, ActionDecl> = emptyMap(),
    val feeds: List<FeedDecl> = emptyList(),
    val uses: Set<String> = emptySet(),
    /** Interface entry, relative to the version directory. */
    val ui: String = "ui/index.html",
    /** The referenced component library version. */
    val lib: Int = 1,
)

@Serializable
data class TableDecl(val columns: Map<String, ColumnDecl>)

@Serializable
data class ColumnDecl(
    val type: ColType,
    val required: Boolean = false,
    /** Default value; the time column can be written as "now" and "today", and the date column can be written as "today" (changes with the writing time, see [Values.defaultDependsOnNow]). */
    val default: JsonElement? = null,
    /** Optional value for enum column. */
    val values: List<String> = emptyList(),
    /** The table of this application pointed to by the ref column. */
    val ref: String? = null,
)

/** Column type (Design Draft §6.3): money stores integer minutes, time stores milliseconds, date stores yyyy-MM-dd, and file stores relative paths under data/files/. */
@Serializable
enum class ColType { text, number, money, bool, time, date, `enum`, ref, json, file }

/** Types of actions (Design Draft §7.1); the first three are writing actions. */
@Serializable
enum class ActionKind { insert, update, delete, query, aggregate, ask_ultronpro, ai, script }

@Serializable
data class ActionDecl(
    val title: String,
    val kind: ActionKind,
    val table: String? = null,
    /** Which columns are collected as parameters; if not written, insert collects all columns of the table. */
    val params: List<String>? = null,
    /** Parameter Name → "<Columns> <Comparer>", e.g. "from": "at >="。 */
    val filters: Map<String, String> = emptyMap(),
    /** "<Columns>" or "<Columns> asc|desc"。 */
    val orderBy: String? = null,
    val limit: Int? = null,
    val groupBy: List<String> = emptyList(),
    val count: Boolean = false,
    val sum: List<String> = emptyList(),
    val avg: List<String> = emptyList(),
    val min: List<String> = emptyList(),
    val max: List<String> = emptyList(),
    /** ask_ultronpro Target template assigned to ULTRON-PRO. */
    val goal: String? = null,
    /** Prompt word template for ai action. */
    val prompt: String? = null,
    /** Which write action is given the output of the ai action. */
    val then: String? = null,
    /** script Action script, relative to the version directory. */
    val file: String? = null,
    /** Read-only query run before script action: Name → SQL. */
    val inputs: Map<String, String> = emptyMap(),
    /** The script action allows writing via which write actions. */
    val writes: List<String> = emptyList(),
)

/** Data source (design draft §9): when (on) + how to get it (goal or notification regular) + which writing action to write (then). */
@Serializable
data class FeedDecl(
    val id: String,
    val title: String,
    val on: FeedOn,
    val then: String,
    /** Timing and web page conditions are two goals that are handled by unattended Run. */
    val goal: String? = null,
    /** Fixed filling in the parameters of the write action. */
    val fill: Map<String, JsonElement> = emptyMap(),
    /** Notify the regex that when the full parameters are not taken, use the lightweight model to draw again. */
    val ai: Boolean = false,
)

/** Write exactly one of the three triggers. */
@Serializable
data class FeedOn(val schedule: ScheduleOn? = null, val webCheck: WebCheckOn? = null, val notification: NotificationOn? = null)

/** weekdays 1..7 corresponds to Monday to Sunday. */
@Serializable
data class ScheduleOn(val everyMinutes: Int? = null, val dailyAt: List<String> = emptyList(), val weekdays: List<Int> = emptyList())

@Serializable
data class WebCheckOn(val condition: String, val everyMinutes: Int)

/** apps is the binding item (cleared when exporting); the named group of match directly becomes the parameter of the write action. */
@Serializable
data class NotificationOn(val apps: List<String> = emptyList(), val match: String)

/** ask_ultronpro It's... goal、ai It's... prompt - Yes. `{{Parameter Name}}`(The brackets can be filled with slots). */
private val PLACEHOLDER = Regex("\\{\\{\\s*([^{}\\s]+)\\s*\\}\\}")

/** The parameter names referenced in the template are arranged in order of appearance and duplicates are removed. */
fun templateParams(template: String): List<String> = PLACEHOLDER.findAll(template).map { it.groupValues[1] }.distinct().toList()

/**
 * Press [values] Filling template: Each `{{Parameter Name}}` One-time conversion value (re-in-value) `{{…}}` No more exchanges;
 * Parameter names that are not in [values] are left as they are, and the caller first uses [templateParams] to check them.
 */
fun fillTemplate(template: String, values: Map<String, String>): String =
    PLACEHOLDER.replace(template) { m -> values[m.groupValues[1]] ?: m.value }

/** Parse app.json; only check the JSON shape, if the content is legal, use [ManifestCheck.issues]. */
fun parseManifest(text: String): Result<MiniAppManifest> = runCatching { MiniAppJson.decodeFromString(MiniAppManifest.serializer(), text) }
