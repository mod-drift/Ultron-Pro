package com.wangzan101.ultronpro.core.agent

import com.wangzan101.ultronpro.core.learn.knowledge.KnowledgeEntry
import com.wangzan101.ultronpro.core.model.Author
import com.wangzan101.ultronpro.core.model.ChatModel
import com.wangzan101.ultronpro.core.model.Message
import com.wangzan101.ultronpro.core.model.Part
import com.wangzan101.ultronpro.core.model.Role
import com.wangzan101.ultronpro.core.screen.observation.PlaceKind
import com.wangzan101.ultronpro.core.prompt.Feedback
import com.wangzan101.ultronpro.core.prompt.Prompts
import com.wangzan101.ultronpro.core.tool.ToolExecution
import com.wangzan101.ultronpro.core.tool.Verb
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** Ordinal of the work in progress. This is deliberately independent of completion evidence. */
data class TaskStage(val number: Int, val total: Int, val label: String, val detail: String) {
    val ordinal get() = "$number/$total"
    val compact get() = "$ordinal $label".takeIf { label.isNotBlank() && it.length <= 7 } ?: ordinal
}

private data class Stage(val label: String, val detail: String, val pkg: String? = null)

class TaskStages(private val changed: () -> Unit = {}) {
    @Volatile var current: TaskStage? = null
        private set
    private var plan = emptyList<Stage>()
    private var appNames = emptyMap<String, App>()
    private var explicit = false
    private var attempted = false

    internal fun prepare(words: String, installed: List<Pair<String, String>>, knowledge: List<KnowledgeEntry>) {
        attempted = false
        appNames = stageAppNames(installed, knowledge)
        plan = orderedApps(words, appNames)
        explicit = plan.isNotEmpty()
        if (explicit) publish(1) else if (current != null) {
            current = null
            changed()
        }
    }

    /** Only an ambiguous, tool-using task needs the extra, bounded, tool-free request. */
    internal suspend fun planIfNeeded(words: String, model: ChatModel) {
        if (explicit || attempted || words.isBlank()) return
        attempted = true
        val raw = try {
            withTimeoutOrNull(6_000) {
                val message = Message(Role.User, listOf(Part.Text(words)), Author.User)
                model.complete(Prompts.role("task_stages"), listOf(message), emptyList())
                    .parts.filterIsInstance<Part.Text>().joinToString("") { it.text }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        } ?: return
        val json = raw.trim().removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
        if (json.length > 4096) return
        val rows = runCatching { Json.parseToJsonElement(json) }.getOrNull() as? JsonArray ?: return
        if (rows.size !in 1..9) return
        val stages = rows.map {
            val row = it as? JsonObject ?: return
            val title = (row["goal"] as? JsonPrimitive)?.takeIf { v -> v.isString }?.content?.trim()
                ?.takeIf { v -> v.length in 1..64 && v.none(Char::isISOControl) } ?: return
            val label = (row["label"] as? JsonPrimitive)?.content.orEmpty()
            // Only reviewed generic labels enter the collapsed, publicly visible notification.
            val app = (row["app"] as? JsonPrimitive)?.takeIf { v -> v.isString }?.content?.trim()?.lowercase()
            Stage(label.takeIf { v -> v in actionLabels }.orEmpty(), title, appNames[app]?.pkg)
        }
        plan = stages
        publish(1)
    }

    internal fun hint(): String? {
        val stage = current ?: return null
        if (explicit || plan.size == 1 || stage.number == plan.size) return null
        val next = stage.number + 1
        return Feedback.format("stage_hint", "number" to stage.number, "current" to JsonPrimitive(stage.detail),
            "next" to next, "goal" to JsonPrimitive(plan[next - 1].detail))
    }

    internal fun reported(number: Int) {
        if (!explicit && number == (current?.number ?: return) + 1 && number <= plan.size) publish(number)
    }

    /** Only the task's own successful screen action reaches the next app stage. */
    internal fun action(verb: Verb?, args: JsonObject, result: ToolExecution) {
        val number = current?.number ?: return
        val nextApp = plan.getOrNull(number)?.pkg ?: return
        val currentApp = plan[number - 1].pkg ?: return
        if (nextApp == currentApp || result.content["ok"] != JsonPrimitive(true)) return
        val place = result.place
        val pkg = when {
            place != null -> place.takeIf { it.kind == PlaceKind.App }?.name
            verb == Verb.LaunchApp -> (args["package"] as? JsonPrimitive)?.content
            else -> null
        } ?: return
        if (pkg == nextApp) publish(number + 1)
    }

    private fun publish(number: Int) {
        val entry = plan[number - 1]
        current = TaskStage(number, plan.size, entry.label, entry.detail)
        changed()
    }
}

private val actionLabels = setOf("Check the ticket", "Book tickets", "Refund ticket", "Rebooking", "Address check", "Store selection", "Strategy", "Price comparison", "Search", "Filtering", "Verification",
    "Organize", "Summary", "Book", "Record", "Planning", "Inquiry", "Contrast", "Tickets", "Book", "Refund", "Find", "Check", "Compare", "Save", "Plan", "Summarize")

private data class App(val pkg: String, val name: String, val label: String, val aliases: List<String> = emptyList())
private val commonApps = listOf(
    App("com.autonavi.minimap", "Gaode Map", "Gaode", listOf("Gaode")),
    App("com.dianping.v1", "Dianping", "Commentary", listOf("Commentary")),
    App("com.xingin.xhs", "Xiaohongshu", "Xiaohongshu"),
    App("ctrip.android.view", "Ctrip travel", "Ctrip", listOf("Ctrip")),
    App("com.MobileTicket", "Railway 12306", "12306", listOf("12306")),
)
private val ambiguousOrder = Regex("\u6216\u8005|\u6216\u662f|\u8fd8\u662f|\u5982\u679c|\u4efb\u9009\u5176\u4e00|\u4efb\u9009|\u4efb\u610f\u987a\u5e8f|\u4e0d\u7528|\u4e0d\u8981|\u522b\u53bb|\u4e4b\u524d|\u4ee5\u524d|\\bor\\b|\\bbefore\\b|\u6216(?=\u7528|\u53bb|\u5728|\u6253\u5f00)", RegexOption.IGNORE_CASE)
private val appPrefix = Regex("(?:\u6309|\u4f9d\u6b21|\u987a\u5e8f[\u662f\u4e3a\uff1a:]?|\u5728|\u7528|\u6253\u5f00|\u5230|\u4e0a|\u5207\u5230|\u5207\u6362\u5230|\u8fdb\u5165|\u56de\u5230|\u53bb|\u5148|\u7136\u540e|\u63a5\u7740|\u6700\u540e|\u518d|\\b(?:in|on|open|then|use)\\s+)\\s*$", RegexOption.IGNORE_CASE)
private val listSeparator = Regex("\\s*(?:\u2192|->|\u3001|\uff0c|,|\u518d|\u7136\u540e|\u63a5\u7740)\\s*")

// "12306 Check Tickets, Ctrip Hotel View" names each app at the head of its own clause.
private val clauseBoundary = Regex("""[,\uff0c;\uff1b\u3002!\uff01:\uff1a\u2192]\s*$""")
private val choiceQuestion = Regex("""^\s*(?:\u91cc|\u4e2d|\u91cc\u9762)?\s*(?:\u54ea\u4e2a|\u54ea\u4e00\u4e2a|\u9009\u4e00\u4e2a|\u4e8c\u9009\u4e00|\u4e09\u9009\u4e00)""")

private fun stageAppNames(installed: List<Pair<String, String>>, known: List<KnowledgeEntry>): Map<String, App> {
    val installedNames = installed.toMap()
    val apps = commonApps + installed.map { (pkg, name) -> App(pkg, name, name) } +
        known.flatMap { entry -> entry.packages.map { App(it, entry.display, entry.display) } }
    val names = mutableMapOf<String, App>()
    for (app in apps.distinctBy { it.pkg }) {
        val aliases = known.filter { app.pkg in it.packages }.flatMap { entry ->
            (entry.aliases + entry.display).filter { (entry.packageAliases[it] ?: entry.packages.first()) == app.pkg }
        }
        for (name in app.aliases + app.name + installedNames[app.pkg].orEmpty() + aliases) {
            if (name.length >= 2) names.putIfAbsent(name.lowercase(), app)
        }
    }
    return names
}

private fun orderedApps(words: String, names: Map<String, App>): List<Stage> {
    if (words.isBlank() || ambiguousOrder.containsMatchIn(words)) return emptyList()
    val present = names.keys.filter { words.contains(it, ignoreCase = true) }
    if (present.isEmpty()) return emptyList()
    val pattern = present.sortedByDescending { it.length }.joinToString("|") { name ->
        val start = if (name.first().code < 128 && name.first().isLetterOrDigit()) "(?<![A-Za-z0-9])" else ""
        val end = if (name.last().code < 128 && name.last().isLetterOrDigit()) "(?![A-Za-z0-9])" else ""
        start + Regex.escape(name) + end
    }
    val mentions = Regex(pattern, RegexOption.IGNORE_CASE).findAll(words).toList()
    if (mentions.size < 2 || choiceQuestion.containsMatchIn(words.substring(mentions.last().range.last + 1))) return emptyList()
    val namesOnly = words.trim().split(Regex("""\s+""")).all { it.lowercase() in names }
    val targets = mutableListOf<MatchResult>()
    // Inspect the actual text before each name. Adjacent words can be a verb ("Amap Search")
    // or the object of a search ("First Five Notes") even when they also name installed apps.
    for ((i, match) in mentions.withIndex()) {
        val gap = words.substring(if (i == 0) 0 else mentions[i - 1].range.last + 1, match.range.first)
        if (i > 0 && gap.trim() == "Or") return emptyList()
        val startsClause = if (listSeparator.matches(gap)) targets.lastOrNull() == mentions.getOrNull(i - 1)
            else clauseBoundary.containsMatchIn(gap)
        if (namesOnly || (i == 0 && gap.isBlank()) || appPrefix.containsMatchIn(gap) || startsClause) targets += match
    }
    val result = mutableListOf<Stage>()
    for ((i, match) in targets.withIndex()) {
        val app = names.getValue(match.value.lowercase())
        if (result.lastOrNull()?.pkg == app.pkg) continue
        val clause = words.substring(match.range.last + 1, targets.getOrNull(i + 1)?.range?.first ?: words.length)
        val label = if (app.pkg != "com.MobileTicket") app.label else when {
            Regex("(\u9000\u7968|\u6539\u7b7e)(\u89c4\u5219|\u653f\u7b56|\u624b\u7eed\u8d39)").containsMatchIn(clause) -> "\u67e5\u8be2"
            "\u9000\u7968" in clause -> "\u9000\u7968"
            "\u6539\u7b7e" in clause -> "\u6539\u7b7e"
            Regex("\u4e70\u7968|\u8ba2\u7968|\u8d2d\u7968").containsMatchIn(clause) -> "\u8ba2\u7968"
            Regex("\u4f59\u7968|\u67e5\u7968|\u67e5\u8f66\u7968|\u67e5\u706b\u8f66\u7968|\u67e5[^\uff0c,\u3002\uff1b;]{0,16}(?:\u7968|\u8f66\u6b21)").containsMatchIn(clause) -> "\u67e5\u7968"
            else -> app.label
        }
        val detail = if (label != app.label) "${app.name} \u00b7 $label" else app.name
        result += Stage(label, detail, app.pkg)
    }
    return result.takeIf { it.size >= 2 }.orEmpty()
}
