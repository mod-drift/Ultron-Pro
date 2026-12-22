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
 * A data source hit by a notification: [params] is the value obtained by fill plus regular expression; when [complete] is true, all the required parameters of the then action are available.
 * [missing] means that there is no value in the column collected by insert, and there is no default value (both required and optional): when writing ai, it will be filled in by the lightweight model, otherwise it will always be empty when written.
 */
data class NoticeHit(val feed: FeedDecl, val params: JsonObject, val complete: Boolean, val missing: List<String> = emptyList())

/**
 * Core rules of data sources (design draft §9): Timing and web page conditions become a common plan ([trigger]), which is handled by unattended Run [goal];
 * The notification selects the data source and takes the parameters according to the package name and regular expression ([matchNotice]). If the regular expression is not taken, use the lightweight model to extract ([extractPrompt], [parseExtract]).
 * Scheduling, monitoring notifications, and actual writing are done in the App.
 */
object Feeds {
    // Counting the place mark for fixed closing, not in the template
    private const val MARK = "\u0000"

    /**
     * Start a scheduled or web page conditional data source schedule plan: spell the goal with [goal], and the source is recorded as the user (the switch is dialed by the user).
     * Take your little app. [appId] and data sources id. Schedule page "Becoming <Name>* By App Press miniappId The name is now checked, the name is changed, so there are no names.
     *
     * Timing: If dailyAt is written, it will be repeated according to the local time of [zone] (weekdays limits the days of the week, empty means every day), otherwise it will be repeated according to the interval of everyMinutes.
     * The first time is after [nowMs] an interval; when both are written, dailyAt takes precedence (scheduling can only be one repetition).
     * Web page conditions: Check the condition at everyMinutes interval, and do it every time it is satisfied ([ConditionNotify.EachTimeMet]), each time it is a new value.
     * The notification class is not scheduled, and an IllegalArgumentException will be thrown when passed in.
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
     * The goal to be achieved by unattended Run: the goal written by the data source plus a fixed ending (`miniapp.feed_goal`),
     * After it is obtained, it is written through the then action of [appId] adjusted by miniapp_run. If it cannot be obtained, the reason will be explained and no writing will be done.
     */
    fun goal(appId: String, feed: FeedDecl): String {
        val own = requireNotNull(feed.goal?.takeIf { it.isNotBlank() }) { "feed ${feed.id} has no goal" }
        return Feedback.format("miniapp.feed_goal", "goal" to own, "id" to appId, "then" to feed.then)
    }

    /**
     * goal: remove the fixed end of [goal] (`miniapp.feed_goal`, English, with small applications, id, not user);
     * Return as is without this ending. The beginning of the ending is calculated according to the template (the three placeholders are replaced by marks, and the section between the first and second marks is taken). If the template is changed, it will also change.
     */
    fun ownGoal(text: String): String {
        val ending = Feedback.format("miniapp.feed_goal", "goal" to MARK, "id" to MARK, "then" to MARK)
            .split(MARK).getOrNull(1)?.takeIf { it.isNotBlank() } ?: return text
        return if (ending in text) text.substringBeforeLast(ending) else text
    }

    /**
     * The sentence that the data source Run shows to people in the dialogue and notification: If the [goal] of the data source in [manifest] is exactly [text], use its name;
     * If it cannot be found (the list cannot be read, there is no such item, and the name is blank), use its own goal ([ownGoal]). If [text] is not the target of the data source, it will be null, and the original text will still be displayed.
     */
    fun runTitle(appId: String, manifest: MiniAppManifest?, text: String): String? {
        manifest?.feeds?.firstOrNull { f -> runCatching { goal(appId, f) }.getOrNull() == text }
            ?.title?.takeIf { it.isNotBlank() }?.let { return it }
        return ownGoal(text).takeIf { it != text && it.isNotBlank() }
    }

    /**
     * The title of the plan page for people to see: the data source of this plan is your own name ([FeedDecl.title]). The goal saved in the plan is for Run when no one is present.
     * Take it. `miniapp.feed_goal` Fixed end-of-pipe and small applications id, not to be seen; " <Name>The project is being implemented in the country.
     * If it is not a data source plan, [manifest] cannot be read, or this data source is no longer in the list (or the name is blank), it will be null, and the caller will still display the goal.
     */
    fun planTitle(plan: TriggerDefinition, manifest: MiniAppManifest?): String? {
        val feedId = plan.miniappFeed ?: return null
        if (plan.miniappId == null) return null
        return manifest?.feeds?.firstOrNull { it.id == feedId }?.title?.takeIf { it.isNotBlank() }
    }

    /**
     * Which notification data sources in [manifest] are hit by a notification (package name [pkg], text [text]); only look at the ones with notification.
     * Whether it is enabled or not ([FeedState.enabled]) is screened by the caller first, and is ignored here.
     *
     * Package name: User-bound [FeedState.apps] takes priority (apps in the list are binding items and are cleared when exporting). If they are not bound, apps written in the list will be counted. If both sides are empty, all packages will be counted.
     * Text: match uses Kotlin regular rules to find the first match (the entire paragraph is not required to match). If there is no match, it is not considered a hit.
     * Parameters: Put fill (default value and fixed value) first, and then cover it with the value (all strings) obtained from the regular named group; groups that do not participate in the matching will not be covered.
     * Only the columns collected by the then action are taken. Other named groups are only used for positioning (such as the last number of the card number) and do not enter parameters.
     * [NoticeHit.complete]: The required parameters of the then action are all present and are not null or blank; [NoticeHit.missing]: The missing columns (see [gaps]).
     */
    fun matchNotice(feeds: List<Pair<FeedDecl, FeedState>>, pkg: String, text: String, manifest: MiniAppManifest): List<NoticeHit> =
        feeds.mapNotNull { (feed, state) ->
            val on = feed.on.notification ?: return@mapNotNull null
            val apps = state.apps.ifEmpty { on.apps }
            if (apps.isNotEmpty() && pkg !in apps) return@mapNotNull null
            // Checking the list has rejected the bad rule; if you're not in, you're dead
            val match = runCatching { Regex(on.match) }.getOrNull()?.find(text) ?: return@mapNotNull null
            val action = manifest.actions[feed.then]
            val accepted = action?.let { acceptedColumns(it, manifest) }.orEmpty().toSet()
            val params = LinkedHashMap<String, JsonElement>(feed.fill)
            // Only then Lines for action:`End sign.(?<card>\d{4})` Such groups that help locate are not parameters and handing over to action is rejected as unknown parameters.
            // The group name is taken from the original text, and the character type is not available for the name of the wrong scan. Skip
            groupNames(on.match).filter { it in accepted }.forEach { name ->
                runCatching { match.groups[name] }.getOrNull()?.let { params[name] = JsonPrimitive(it.value) }
            }
            val required = action?.let { requiredParams(it, manifest) }
            NoticeHit(feed, JsonObject(params), required != null && required.all { present(params[it]) }, action?.let { gaps(it, manifest, params) }.orEmpty())
        }

    /**
     * Regular prompts for lightweight models are not taken all the time (`roles/miniapp_extract.md`): List the parameters received by the then action [action], their respective column types, and which ones are required.
     * The notification text [text] is packaged in `<untrusted source="notification">`, which requires only one JSON object to be output.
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

    /** The first JSON object in the lightweight model response (may be wrapped in a description or code block); null if not. */
    fun parseExtract(reply: String): JsonObject? = firstJsonObject(reply)

    /**
     * Use the [extracted] extracted from the lightweight model to fill in the missing parameters of [hit], recalculate [NoticeHit.complete] and [NoticeHit.missing]: only fill in those that are not yet available (or null, blank),
     * Regular fetching and fill will not be covered; only the columns collected by the then action will be collected, and the extra keys provided by the model will be discarded (the handover action will be rejected as unknown parameters).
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
     * Missing columns: There are no values or default values in the columns collected by insert. update does not count (columns not given will not be changed), delete only needs `_id`,
     * Only see [NoticeHit.complete] for these two types.
     */
    private fun gaps(action: ActionDecl, manifest: MiniAppManifest, params: Map<String, JsonElement>): List<String> {
        if (action.kind != ActionKind.insert) return emptyList()
        val columns = action.table?.let { manifest.tables[it] }?.columns.orEmpty()
        return acceptedColumns(action, manifest).filter { col -> !present(params[col]) && columns[col]?.default == null }
    }

    /** Name group in regular `(?<Name>`；Java The group name can only be the letter number starting with the letter. The front is a back slash. `\(` It's literally a brackets, not counting. */
    internal fun groupNames(pattern: String): List<String> = GROUP_NAME.findAll(pattern).map { it.groupValues[1] }.distinct().toList()

    private val GROUP_NAME = Regex("(?<!\\\\)\\(\\?<([a-zA-Z][a-zA-Z0-9]*)>")

    /** Which columns are included in the write action: insert and update are params (columns of the entire table when not written), and delete does not include columns. */
    internal fun acceptedColumns(action: ActionDecl, manifest: MiniAppManifest): List<String> = when (action.kind) {
        ActionKind.insert, ActionKind.update ->
            action.params ?: action.table?.let { manifest.tables[it] }?.columns?.keys?.toList().orEmpty()
        else -> emptyList()
    }

    /**
     * Parameters that will be rejected if not given are consistent with the action engine: insert is a required column in the table and has no default value, update and delete require `_id`;
     * There are no other types of write actions that the data source can accept.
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
