package com.wangzan101.ultronpro.core.miniapp

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement

/** Read and write app.json uses JSON: Errors are immediately triggered when keys are not recognized (errors in the list should be detected early), default values are not written. */
val MiniAppJson = Json { ignoreUnknownKeys = false; encodeDefaults = false }

/** Additional capabilities that can be declared in uses: AI for lightweight model adjustment, web page networking, task dispatch ULTRON-PRO, script actions. */
val KNOWN_USES = setOf("ai", "net", "task", "script")

/** Checklist of small applications app.json (Design Draft §6.2). Whether it is valid is determined by [ManifestCheck], and the resolution only depends on the shape. */
@Serializable
data class MiniAppManifest(
    val schema: Int = 1,
    val name: String,
    val description: String = "",
    /** The "When and How to Use It" shown to ULTRON-PRO is an opening index. */
    val forUltronPro: String = "",
    val tables: Map<String, TableDecl> = emptyMap(),
    val actions: Map<String, ActionDecl> = emptyMap(),
    val feeds: List<FeedDecl> = emptyList(),
    val uses: Set<String> = emptySet(),
    /** Interface entry, relative version directory. */
    val ui: String = "ui/index.html",
    /** Referenced component library version. */
    val lib: Int = 1,
)

@Serializable
data class TableDecl(val columns: Map<String, ColumnDecl>)

@Serializable
data class ColumnDecl(
    val type: ColType,
    val required: Boolean = false,
    /** Default value; The time column can be written as "now" or "today", and the date column as "today" (which varies with the time of writing; see [Values.defaultDependsOnNow]). */
    val default: JsonElement? = null,
    /** Optional values for the enum column. */
    val values: List<String> = emptyList(),
    /** The ref column points to the table for this application. */
    val ref: String? = null,
)

/** Column types (Design Draft §6.3): money stores integer minutes, time stores milliseconds, date stores yyyy-MM-dd, file stores data/files/ relative paths. */
@Serializable
enum class ColType { text, number, money, bool, time, date, `enum`, ref, json, file }

/** Types of actions (Design Draft §7.1); The first three are for writing actions. */
@Serializable
enum class ActionKind { insert, update, delete, query, aggregate, ask_ultronpro, ai, script }

@Serializable
data class ActionDecl(
    val title: String,
    val kind: ActionKind,
    val table: String? = null,
    /** Which columns are accepted as parameters; Insert all columns of the table when not writing. */
    val params: List<String>? = null,
    /** Parameter name → "<Column> <Compare and match>", such as "from": "at >=". */
    val filters: Map<String, String> = emptyMap(),
    /** "<Column>" or "<Column>asc|desc". */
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
    /** Prompt template for AI actions. */
    val prompt: String? = null,
    /** Which one writes the AI action output? */
    val then: String? = null,
    /** script action script, relative to the version directory. */
    val file: String? = null,
    /** Read-only query run before script action execution: name → SQL. */
    val inputs: Map<String, String> = emptyMap(),
    /** The script action allows writing through which write actions. */
    val writes: List<String> = emptyList(),
)

/** Data source (Design Draft §9): When (on) + How to retrieve (goal or notification regex) + Through which action (then). */
@Serializable
data class FeedDecl(
    val id: String,
    val title: String,
    val on: FeedOn,
    val then: String,
    /** Timers and web conditions are two goals handled by an unattended Run. */
    val goal: String? = null,
    /** Fixed parameters for fill write actions. */
    val fill: Map<String, JsonElement> = emptyMap(),
    /** If the notification regex does not take all parameters, use a lightweight model to draw again. */
    val ai: Boolean = false,
)

/** Of the three triggers, just write one. */
@Serializable
data class FeedOn(val schedule: ScheduleOn? = null, val webCheck: WebCheckOn? = null, val notification: NotificationOn? = null)

/** Weekdays 1:7 correspond to Monday to Sunday. */
@Serializable
data class ScheduleOn(val everyMinutes: Int? = null, val dailyAt: List<String> = emptyList(), val weekdays: List<Int> = emptyList())

@Serializable
data class WebCheckOn(val condition: String, val everyMinutes: Int)

/** apps are bound items (cleared during export); The match name group directly becomes the parameter for writing the action. */
@Serializable
data class NotificationOn(val apps: List<String> = emptyList(), val match: String)

/** In ask_ultronpro's goal and AI's prompt, '{{parametername}}' (spaces can be on both sides of braces). */
private val PLACEHOLDER = Regex("\\{\\{\\s*([^{}\\s]+)\\s*\\}\\}")

/** Parameter names referenced in the template are arranged in order of appearance and deduplicated. */
fun templateParams(template: String): List<String> = PLACEHOLDER.findAll(template).map { it.groupValues[1] }.distinct().toList()

/**
 * Fill the template with [[values]: each '{{parametername}}' is replaced with a value once (any '{{...}} ` that appears in the value will not be replaced again);
 * Leave parameter names not in [values] as is, and the caller first uses [templateParams] to check them all.
 */
fun fillTemplate(template: String, values: Map<String, String>): String =
    PLACEHOLDER.replace(template) { m -> values[m.groupValues[1]] ?: m.value }

/** Parse app.json; only check JSON shapes; verify content legality and use [ManifestCheck.issues]. */
fun parseManifest(text: String): Result<MiniAppManifest> = runCatching { MiniAppJson.decodeFromString(MiniAppManifest.serializer(), text) }
