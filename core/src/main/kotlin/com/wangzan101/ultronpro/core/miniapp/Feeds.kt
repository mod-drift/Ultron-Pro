package com.wangzan101.ultronpro.core.miniapp

import com.wangzan101.ultronpro.core.prompt.Feedback
import com.wangzan101.ultronpro.core.prompt.Prompts
import com.wangzan101.ultronpro.core.screen.observation.Untrusted
import com.wangzan101.ultronpro.core.trigger.ConditionNotify
import com.wangzan101.ultronpro.core.trigger.TriggerDefinition
import com.wangzan101.ultronpro.core.trigger.TriggerSource
import com.wangzan101.ultronpro.core.trigger.nextCalendarAt
import com.wangzan101.ultronpro.core.trigger.normalizedCalendarTimes
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.time.ZoneId

/**
 * A data source in a notification hit: [params] is the value obtained by filling plus regular regex; [complete] is true, all the required parameters for the then action are now available.
 * [missing] means the column received by insert has no value or default value (both required and optional): when writing AI, the lightweight model fills in it; otherwise, it will always be empty.
 */
data class NoticeHit(val feed: FeedDecl, val params: JsonObject, val complete: Boolean, val missing: List<String> = emptyList())

/**
 * Core rules for data sources (Design Draft §9): Timed and webpage conditions become a regular plan ([trigger]), handled by an unattended run [[goal];
 * The notification selects data sources and retrieves parameters ([[matchNotice]) by package name and regex; when regex is not selected, a lightweight model is used to extract ([[extractPrompt], [parseExtract]).
 * Scheduling, listening for notifications, and actually writing to the app side.
 */
object Feeds {
    // Marks used to secure space during fixed finishing will not appear in the template
    private const val MARK = "\u0000"

    /**
     * Start a scheduled schedule for scheduling or web page conditional data source times: Goal is set with [goal], with the source set as the user (the switch is set by the user).
     * Include the affiliated mini-application [appId] and the data source ID. On the plan page <Name>'belongs to', the app searches the name by pressing miniappId, and after renaming, it is still correct, so the name is not saved here.
     *
     * Timer: If dailyAt is written, repeat the local hour of [zone] (weekdays specifies the day of the week, empty means daily); otherwise, set the interval to everyMinutes.
     * The first time after [nowMs] interval; Both are written according to dailyAt (the plan can only be a repetition).
     * Webpage condition: Check the condition every time the condition is met ([ConditionNotify.EachTimeMet]), each time a new value is set.
     * The notification class does not schedule a plan and throws an IllegalArgumentException.
     */
    fun trigger(appId: String, feed: FeedDecl, threadId: String, id: String, nowMs: Long, zone: ZoneId): TriggerDefinition {
        val base = TriggerDefinition(id = id, threadId = threadId, goal = goal(appId, feed), nextAtMs = nowMs,
            source = TriggerSource.User, miniappId = appId, miniappFeed = feed.id)
        feed.on.schedule?.let { s ->
            if (s.dailyAt.isNotEmpty()) {
                val clocks = normalizedCalendarTimes(s.dailyAt)
                val days = s.weekdays.distinct().sorted()
                return base.copy(
                    nextAtMs = nextCalendarAt(clocks, zone.id, days, nowMs),
                    calendarTime = clocks.first(),
                    calendarTimes = clocks.takeIf { it.size > 1 }.orEmpty(),
                    calendarZone = zone.id,
                    calendarDays = days,
                )
            }
            val interval = requireNotNull(s.everyMinutes) { "feed ${feed.id}: schedule needs everyMinutes or dailyAt" } * 60_000L
            return base.copy(nextAtMs = nowMs + interval, intervalMs = interval)
        }
        feed.on.webCheck?.let { w ->
            val interval = w.everyMinutes * 60_000L
            return base.copy(nextAtMs = nowMs + interval, intervalMs = interval, conditionGoal = w.condition,
                notifyWhen = ConditionNotify.EachTimeMet)
        }
        throw IllegalArgumentException("feed ${feed.id}: only schedule and webCheck feeds become plans")
    }

    /**
     * The goal of an unattended run is to be set as the goal written in the data source plus a fixed ending sentence (`miniapp.feed_goal`),
     * After retrieving it, it is written by the miniapp_run action with the then action of the [appId]; if it cannot be retrieved, the reason is explained and not written.
     */
    fun goal(appId: String, feed: FeedDecl): String {
        val own = requireNotNull(feed.goal?.takeIf { it.isNotBlank() }) { "feed ${feed.id} has no goal" }
        return Feedback.format("miniapp.feed_goal", "goal" to own, "id" to appId, "then" to feed.then)
    }

    /**
     * Data source: goal: remove the fixed ending [goal] (`miniapp.feed_goal`, English with the mini app ID, if not the user);
     * Return as is, without this ending. The beginning of the ending is calculated according to the template (three place occupancies replaced with marks, taking the segment between the first and second marks). The template changes accordingly.
     */
    fun ownGoal(text: String): String {
        val ending = Feedback.format("miniapp.feed_goal", "goal" to MARK, "id" to MARK, "then" to MARK)
            .split(MARK).getOrNull(1)?.takeIf { it.isNotBlank() } ?: return text
        return if (ending in text) text.substringBeforeLast(ending) else text
    }

    /**
     * The data source Run is shown in conversations or notifications: [manifest] which data source's [goal] is exactly [[text], so use its name;
     * If you can't find it (list can't be read, this item no longer exists, or blank name), use its own goal([[ownGoal]). [text] If the target is not a data source, it is null and displays the original text as usual.
     */
    fun runTitle(appId: String, manifest: MiniAppManifest?, text: String): String? {
        manifest?.feeds?.firstOrNull { f -> runCatching { goal(appId, f) }.getOrNull() == text }
            ?.title?.takeIf { it.isNotBlank() }?.let { return it }
        return ownGoal(text).takeIf { it != text && it.isNotBlank() }
    }

    /**
     * The title shown on the plan page: List the data source of this plan under your own name ([FeedDecl.title]). The planned goals are for runs, which no one is present,
     * Carrying a fixed ending of `miniapp.feed_goal` and a mini app ID, not showing it to others; "Belongs to<Name>" is marked separately on the project page.
     * If a plan is not a data source, [manifest] cannot be read, or the data source is no longer in the list (or the name is blank), it is null, and the caller will display the goal as usual.
     */
    fun planTitle(plan: TriggerDefinition, manifest: MiniAppManifest?): String? {
        val feedId = plan.miniappFeed ?: return null
        if (plan.miniappId == null) return null
        return manifest?.feeds?.firstOrNull { it.id == feedId }?.title?.takeIf { it.isNotBlank() }
    }

    /**
     * A notification (package name [pkg], body [[text]) hits which notification data sources in [manifest]; Just look at the few messages with notifications,
     * Whether to open or not ([FeedState.enabled]) is first filtered by the caller, ignored here.
     *
     * Package name: User-bound [FeedState.apps] takes priority (apps in the list are bound items and cleared during export). If not bound, apps written in the list are empty, and if both sides are empty, all packages are counted.
     * Main text: match. Use Kotlin regex to find the first match (no full segment required). If you don't match, it doesn't count as a hit.
     * Parameters: first place fill (default and fixed values), then overwrite the values obtained from the regular naming group (all strings); Groups not involved in matching are not covered.
     * Only columns received by the then action are selected; other naming groups are only used for positioning (such as card numbers and ending numbers), without entering parameters.
     * [NoticeHit.complete]: The required parameters for the then action are all present and are not null or blank; [NoticeHit.missing]: Columns still missing (see [gaps]).
     */
    fun matchNotice(feeds: List<Pair<FeedDecl, FeedState>>, pkg: String, text: String, manifest: MiniAppManifest): List<NoticeHit> =
        feeds.mapNotNull { (feed, state) ->
            val on = feed.on.notification ?: return@mapNotNull null
            val apps = state.apps.ifEmpty { on.apps }
            if (apps.isNotEmpty() && pkg !in apps) return@mapNotNull null
            // Checklist checks reject bad regex entries; If it slips in, just consider it a missed miss
            val match = runCatching { Regex(on.match) }.getOrNull()?.find(text) ?: return@mapNotNull null
            val action = manifest.actions[feed.then]
            val accepted = action?.let { acceptedColumns(it, manifest) }.orEmpty().toSet()
            val params = LinkedHashMap<String, JsonElement>(feed.fill)
            // Only accept columns accepted by the then action: 'Trailing columns (?<card>). \d{4})` Groups that help locate are not parameters and will be rejected as unknown parameters for the entire time.
            // Group names are scanned from the regular text; names like `(?<x>` in character classes cannot be retrieved and skipped
            groupNames(on.match).filter { it in accepted }.forEach { name ->
                runCatching { match.groups[name] }.getOrNull()?.let { params[name] = JsonPrimitive(it.value) }
            }
            val required = action?.let { requiredParams(it, manifest) }
            NoticeHit(feed, JsonObject(params), required != null && required.all { present(params[it]) }, action?.let { gaps(it, manifest, params) }.orEmpty())
        }

    /**
     * Prompt for lightweight models without regex (`roles/miniapp_extract.md`): List the parameters accepted by the then action [action], their respective column types, and which are required,
     * The notification body [text] is wrapped in `<untrusted source="notification">`, requiring output of only one JSON object.
     */
    fun extractPrompt(action: ActionDecl, manifest: MiniAppManifest, text: String): String {
        val table = action.table?.let { manifest.tables[it] }
        val required = requiredParams(action, manifest).toSet()
        val fields = acceptedColumns(action, manifest).joinToString("\n") { col ->
            val d = table?.columns?.get(col)
            val type = when {
                d == null -> "text"
                d.type == ColType.enum -> "enum: " + d.values.joinToString(" | ")
                else -> d.type.name
            }
            "- $col${if (col in required) "*" else ""} ($type)"
        }
        return Prompts.fill(Prompts.role("miniapp_extract"), mapOf("fields" to fields, "notice" to Untrusted.wrap(text, "notification")))
    }

    /** The first JSON object in the lightweight model replies (possibly wrapped in instructions or code blocks); Not null. */
    fun parseExtract(reply: String): JsonObject? = firstJsonObject(reply)

    /**
     * Use the lightweight model to fill in the missing parameters of [[extracted] and [hit], recalculate [NoticeHit.complete] and [NoticeHit.missing]: only fill in what is not yet (or null, blank),
     * The regex and fill are not covered; Only accept columns from the then action; discard any extra keys given by the model (if given to the action, it will be rejected as an unknown parameter in the entire time).
     */
    fun fillExtracted(hit: NoticeHit, extracted: JsonObject, manifest: MiniAppManifest): NoticeHit {
        val action = manifest.actions[hit.feed.then] ?: return hit
        val accepted = acceptedColumns(action, manifest).toSet()
        val params = LinkedHashMap<String, JsonElement>(hit.params)
        extracted.forEach { (k, v) -> if (k in accepted && !present(params[k]) && present(v)) params[k] = v }
        return hit.copy(
            params = JsonObject(params),
            complete = requiredParams(action, manifest).all { present(params[it]) },
            missing = gaps(action, manifest, params),
        )
    }

    /**
     * Missing columns: insert The accepted column has no value, and no default values. update does not count (columns not given are not modified), delete only requires `_id`,
     * These two only look at [NoticeHit.complete].
     */
    private fun gaps(action: ActionDecl, manifest: MiniAppManifest, params: Map<String, JsonElement>): List<String> {
        if (action.kind != ActionKind.insert) return emptyList()
        val columns = action.table?.let { manifest.tables[it] }?.columns.orEmpty()
        return acceptedColumns(action, manifest).filter { col -> !present(params[col]) && columns[col]?.default == null }
    }

    /** Naming groups in regular terms '<Name>(? `; Java group names can only be alphanumeric letters. The backslash `\(` before it is a literal parenthesis and does not count. */
    internal fun groupNames(pattern: String): List<String> = GROUP_NAME.findAll(pattern).map { it.groupValues[1] }.distinct().toList()

    private val GROUP_NAME = Regex("(?<!\\\\)\\(\\?<([a-zA-Z][a-zA-Z0-9]*)>")

    /** Which columns are included in write operations: insert and update are params (columns in the entire table when not written), delete does not accept columns. */
    internal fun acceptedColumns(action: ActionDecl, manifest: MiniAppManifest): List<String> = when (action.kind) {
        ActionKind.insert, ActionKind.update ->
            action.params ?: action.table?.let { manifest.tables[it] }?.columns?.keys?.toList().orEmpty()
        else -> emptyList()
    }

    /**
     * Parameters that are rejected if not given, same as the action engine: insert is a required column with no default value; update and delete require `_id`;
     * Other types are not data sources that can be written or not.
     */
    internal fun requiredParams(action: ActionDecl, manifest: MiniAppManifest): List<String> = when (action.kind) {
        ActionKind.insert -> action.table?.let { manifest.tables[it] }?.columns.orEmpty()
            .filter { (_, d) -> d.required && d.default == null }.keys.toList()
        ActionKind.update, ActionKind.delete -> listOf("_id")
        else -> emptyList()
    }

    internal fun present(v: JsonElement?): Boolean = when (v) {
        null, JsonNull -> false
        is JsonPrimitive -> !v.isString || v.content.isNotBlank()
        else -> true
    }
}
