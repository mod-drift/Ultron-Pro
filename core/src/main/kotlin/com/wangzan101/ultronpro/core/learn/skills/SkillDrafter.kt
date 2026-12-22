package com.wangzan101.ultronpro.core.learn.skills

import com.wangzan101.ultronpro.core.net.jsonObjectOrNull
import com.wangzan101.ultronpro.core.model.Author
import com.wangzan101.ultronpro.core.learn.knowledge.FrontMatter
import com.wangzan101.ultronpro.core.learn.knowledge.PERSONAL_KIND
import com.wangzan101.ultronpro.core.learn.knowledge.GuideCatalog
import com.wangzan101.ultronpro.core.learn.memory.SensitiveFilter
import com.wangzan101.ultronpro.core.model.ChatModel
import com.wangzan101.ultronpro.core.model.Message
import com.wangzan101.ultronpro.core.model.Part
import com.wangzan101.ultronpro.core.model.Role
import com.wangzan101.ultronpro.core.prompt.Prompts
import com.wangzan101.ultronpro.core.screen.observation.ObsKind
import com.wangzan101.ultronpro.core.screen.observation.PlaceKind
import com.wangzan101.ultronpro.core.run.record.RunEvent
import com.wangzan101.ultronpro.core.safety.verify.AnswerSource
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import com.wangzan101.ultronpro.core.tool.ToolIndex
import com.wangzan101.ultronpro.core.tool.Verb
import com.wangzan101.ultronpro.core.net.UrlHost

/**
 * All inputs for drafting skills: [events] is the event of this run, [toolNames] is the current tool name of ULTRON-PRO,
 * [tools] Check the actions performed by the tool by name.
 */
/** [answer] is the final answer given to the user, [sources] is the source of the answer found by the code (see [AnswerSource]). */
data class DraftInput(
    val runId: String, val goal: String, val answer: String, val sources: List<AnswerSource>, val events: List<RunEvent>,
    val toolNames: Set<String>, val tools: ToolIndex,
)

/** Actions to do things (mobile phone, web page, sandbox); reading the screen, checking skills, finishing, etc. are not counted as steps. */
internal val ACTION_VERBS = setOf(Verb.Tap, Verb.Scroll, Verb.Swipe, Verb.TypeText, Verb.ClearText, Verb.Back, Verb.PressKey, Verb.LaunchApp, Verb.ShareText,
    Verb.Navigate, Verb.Upload, Verb.Tabs, Verb.RunCommand, Verb.RunBundledScript, Verb.WriteFile, Verb.ShareFile)

/** When is it worth drafting; switch and evaluation models are judged by the caller. */
object Eligibility {
    const val MIN_ACTIONS = 5

    /** null = can be drafted; otherwise is the reason for not drafting. [done]: This operation is completed ([com.wangzan101.ultronpro.core.agent.LearnGate]). */
    fun check(events: List<RunEvent>, followedPersonalSkill: String?, tools: ToolIndex, done: Boolean): String? {
        val ended = events.filterIsInstance<RunEvent.TaskEnded>().lastOrNull()
        return when {
            ended?.outcome != "succeeded" -> "not_succeeded"
            !done -> "not_done"
            // This time, the user has given ULTRON-PRO the skills he wants to write, and no more drafts
            events.any { it is RunEvent.ToolResult && tools.verb(it.tool) == Verb.SkillSave && it.resultJson.contains("\"ok\":true") } -> "skill_saved"
            // The wrong move is not a step
            events.count { it is RunEvent.ToolResult && tools.verb(it.tool) in ACTION_VERBS && !it.resultJson.contains("\"ok\":false") } < MIN_ACTIONS -> "too_few_actions"
            else -> interrupted(events) ?: "followed_personal_skill".takeIf { followedPersonalSkill != null }
        }
    }

    /** There is a part of this process that ULTRON-PRO did not take by itself (it skipped the takeover, the user completed it by himself, and did not agree to confirm). Nothing can be learned from it: return the reason, otherwise null. */
    fun interrupted(events: List<RunEvent>): String? = when {
        events.any { it is RunEvent.Takeover && it.outcome == "skipped" } -> "takeover_skipped"
        // Users did it themselves: the route, ULTRON-PRO, never passed
        events.any { it is RunEvent.Takeover && it.outcome == "user_finished" } -> "takeover_user_finished"
        events.any { it is RunEvent.Confirmation && it.decision in DECLINED } -> "confirmation_declined"
        else -> null
    }

    private val DECLINED = setOf("declined", "declined_before")
}

/**
 * The list of actions is a line: only tools, target elements' names, locations of App or websites ([where], which is written as "web hostname"), validity, error code.
 * [typed]: This step is to enter text.
 */
data class ActionLine(
    val step: Int, val tool: String, val target: String?, val where: String?, val changed: Boolean?, val error: String?,
    val typed: Boolean = false,
)

/** Take a simple action list from a running event. Do not take the full screen;`type_text` Text not taken(Render `<Enter content>`)。 */
object ActionDigest {
    private val ELEMENT = Regex("\"ref\":\"(@e\\d+)\",\"role\":\"[^\"]*\",\"name\":(\"(?:[^\"\\\\]|\\\\.)*\")")
    private val CURRENT_APP = Regex("\"currentApp\":\"([^\"]+)\"")
    private val CURRENT_SITE = Regex("\"currentSite\":\"([^\"]+)\"")
    private val READS = setOf(Verb.Observe, Verb.ListElements)

    fun of(events: List<RunEvent>, tools: ToolIndex, maxLines: Int = 60): List<ActionLine> {
        val args = HashMap<Int, JsonObject>()
        var names = emptyMap<String, String>()
        // Which station is on the phone, which site is on the App, which side is onWeb at this point?
        var app: String? = null
        var site: String? = null
        var onWeb = false
        val out = mutableListOf<ActionLine>()
        for (e in events) {
            when (e) {
                is RunEvent.ModelReply -> e.argsJson?.let(::parse)?.let { args[e.step] = it }
                is RunEvent.Observed -> if (e.kind == ObsKind.Read.wire) when (e.place?.kind) {
                    PlaceKind.Site -> { site = e.place.name; onWeb = true }
                    PlaceKind.Page -> UrlHost.of(e.place.name)?.let { site = it; onWeb = true }
                    PlaceKind.App -> { app = e.place.name; onWeb = false }
                    else -> Unit
                }
                is RunEvent.ToolResult -> {
                    // The screen reading results may be shortened to incomplete JSON, using ref names by element, only to name the target
                    val verb = tools.verb(e.tool)
                    if (verb in READS) {
                        names = ELEMENT.findAll(e.resultJson).associate { m -> m.groupValues[1] to unquote(m.groupValues[2]) }
                        CURRENT_APP.find(e.resultJson)?.let { app = it.groupValues[1]; onWeb = false }
                        CURRENT_SITE.find(e.resultJson)?.let { site = it.groupValues[1]; onWeb = true }
                    } else {
                        // Where's the screen from the action?
                        CURRENT_SITE.find(e.resultJson)?.let { site = it.groupValues[1]; onWeb = true }
                            ?: CURRENT_APP.find(e.resultJson)?.let { app = it.groupValues[1]; onWeb = false }
                    }
                    if (verb !in ACTION_VERBS || out.size >= maxLines) continue
                    val a = args[e.step]
                    fun arg(k: String) = (a?.get(k) as? JsonPrimitive)?.contentOrNull
                    if (verb == Verb.LaunchApp || verb == Verb.ShareText) arg("package")?.let { app = it; onWeb = false }
                    if (verb == Verb.Navigate) arg("url")?.let(UrlHost::of)?.let { site = it; onWeb = true }
                    val target = when (verb) {
                        // Just remember which App was shared, not text: may have personal information
                        Verb.LaunchApp, Verb.ShareText -> arg("package")
                        Verb.PressKey -> arg("key") ?: arg("keys")
                        // Just remember the site, not the site: there may be personal information in the query string
                        Verb.Navigate -> arg("url")?.let(UrlHost::of)
                        Verb.Tabs -> arg("action")
                        // Command, path, upload file may carry personal information: not remember
                        Verb.RunCommand, Verb.RunBundledScript, Verb.WriteFile, Verb.ShareFile, Verb.Upload -> null
                        else -> arg("ref")?.let { names[it] }?.takeIf { it.isNotBlank() }
                    }
                    val result = parse(e.resultJson)
                    val error = (result?.get("error") as? JsonPrimitive)?.contentOrNull
                    val where = if (onWeb) site?.let { "Website $it" } else app
                    out += ActionLine(e.step, e.tool, target, where, e.changed, error, typed = verb == Verb.TypeText)
                }
                else -> Unit
            }
        }
        return out
    }

    /** The target is not taken from the action of reading the screen. */

    fun render(lines: List<ActionLine>): String = lines.joinToString("\n") { l ->
        buildString {
            append(l.step).append(". ").append(l.tool)
            l.target?.let { append(" 「").append(it).append("」") }
            if (l.typed) append(" Input <Enter content>")
            l.where?.let { append(" Yes ").append(it) }
            when {
                l.error != null -> append(" Error:").append(l.error)
                l.changed == true -> append(" Entry into force")
                l.changed == false -> append(" The picture hasn't changed")
            }
        }
    }

    private fun parse(s: String): JsonObject? = try {
        Json.parseToJsonElement(s) as? JsonObject
    } catch (e: Exception) {
        null
    }

    private fun unquote(s: String) = try {
        (Json.parseToJsonElement(s) as? JsonPrimitive)?.contentOrNull ?: ""
    } catch (e: Exception) {
        ""
    }
}

sealed interface DraftResult {
    /**
     * [isUpdateOf]: The model is judged to be the same type of thing that already has personal skills, and is drafted as its update;
     * [replacesPending]: The same thing that is judged as a draft to be confirmed is the number of that draft-save it back to the original place and replace it, without starting a new one.
     */
    data class Draft(val skill: PersonalSkill, val isUpdateOf: String?, val replacesPending: String? = null) : DraftResult
    data class Dropped(val reason: String) : DraftResult
}

/**
 * A single model call (without tools) writes the completed task into a skill draft, which is then verified by the code; however, it is discarded without disturbing the user.
 * What is sent to the model is the goal, the final answer, the source of the answer (which step was read where) and the action list; the value in the goal and the input text are replaced with placeholders, excluding the original text read.
 * Also list existing personal skills(with drafts to be confirmed):Which one of these things is the same?,Write by model in the head `updates: <Name>` Annotations,The code only checks names.
 */
class SkillDrafter(private val model: ChatModel) {
    suspend fun draft(input: DraftInput, existing: PersonalSkills, catalog: GuideCatalog): DraftResult {
        // The value of this one time (the text, the number of the entries) is replaced by the place, and the next change of skills is also needed;
        // Answers and the words on the screen are given as they are, as they are: the page, the button name inside is exactly what it is
        val literals = SkillRedactor.literals(input.goal, emptyList()) + SkillRedactor.textLiterals(typedTexts(input.events, input.tools))
        val keepDigits = catalogDigits(catalog)
        // The names of the skills already available are given as they are (and the numbers are not right); they are the skills of the users themselves, not the value of this time
        val request = SkillRedactor.scrubNumbers(SkillRedactor.redact(request(input), literals), keepDigits) + "\n" + existingSkills(existing)
        val reply = try {
            model.complete(PROMPT, listOf(Message(Role.User, listOf(Part.Text(request)), Author.UltronPro)), emptyList())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return DraftResult.Dropped("model_error")
        }
        val redacted = SkillRedactor.redact(stripFence(reply.parts.filterIsInstance<Part.Text>().joinToString("") { it.text }), literals)
        // Check it out as it is: the draft contains a code, card number, it means it's been drafted in error, the numbers are changed and it's not taken
        if (SensitiveFilter.hit(redacted) != null) return DraftResult.Dropped("sensitive")
        // Which one to update before changing the number: the number in the skill name is part of the name
        val updates = (FrontMatter.parse(redacted).first["updates"] as? String)?.trim()?.takeIf { it.isNotEmpty() }
        val md = PersonalSkills.withoutField(SkillRedactor.scrubNumbers(redacted, keepDigits), "updates")

        validate(md, input.toolNames, input.tools.nameOf(Verb.RunBundledScript), catalog.runnableScripts())?.let { return DraftResult.Dropped(it) }
        val meta = FrontMatter.parse(md).first
        val name = meta["name"] as String

        // The model refers to a draft to be confirmed: replace the one (if it is an update of an existing skill, the new draft will be updated);
        // It's a collection (in use, on trial or off-use): as an update. The name is not the same
        val pending = updates?.let { u -> existing.drafts().entries.firstOrNull { it.value.name == u } }
        // Imported foreign skills are not available to be retained in their original form (a different copy of the skills learned)
        val updateOf = if (pending != null) pending.value.replacesDraftOf else updates?.takeIf { existing.get(it)?.let { s -> !s.standardImport } == true }
        // New drafts cannot replace built-in skills, personal skills or drafts; updated drafts are always given the name of the updated one (cover it when collected, head name is right)
        if (pending == null && updateOf == null &&
            (existing.get(name) != null || existing.pending().any { it.name == name } || catalog.items.any { it.name == name }))
            return DraftResult.Dropped("name_taken")
        val finalName = pending?.value?.name ?: updateOf ?: name
        // From which run it was written by code: the numbers in the request were changed to place, the model could not copy the actual running number
        val finalMd = PersonalSkills.withField(PersonalSkills.withName(md, finalName), "learned_from", input.runId)

        val skill = PersonalSkill(
            name = finalName, markdown = finalMd, status = SkillStatus.pending, learnedFrom = input.runId, replacesDraftOf = updateOf,
            createdAt = input.events.lastOrNull()?.atMs ?: 0L, outcomes = emptyList(),
            baseHash = updateOf?.let { name -> existing.get(name)?.markdown?.let { PersonalSkills.fingerprint(it) } },
        )
        return DraftResult.Draft(skill, updateOf, pending?.key)
    }

    /** Existing personal skills (accepted ones first, drafts to be confirmed last, each arranged by name), one line for each copy: name, display name, description. */
    private fun existingSkills(existing: PersonalSkills): String {
        val lines = (existing.list().sortedBy { it.name } + existing.pending().sortedBy { it.name }).map { s ->
            val meta = FrontMatter.parse(s.markdown).first
            "- ${s.name}(${meta["display"] as? String ?: s.name}):${meta["description"] as? String ?: ""}"
        }
        return "Existing personal skills (including drafts to be confirmed by users):" + if (lines.isEmpty()) "None" else "\n" + lines.joinToString("\n")
    }


    /** The text entered by type_text this time (the password box has been replaced by *** in the record). */
    private fun typedTexts(events: List<RunEvent>, tools: ToolIndex): List<String> = events.filterIsInstance<RunEvent.ModelReply>()
        .filter { tools.verb(it.tool) == Verb.TypeText }
        .mapNotNull { e ->
            val o = Json.jsonObjectOrNull(e.argsJson ?: return@mapNotNull null)
            (o?.get("text") as? JsonPrimitive)?.contentOrNull?.takeIf { it != "***" }
        }

    /** The built-in skill name, display name, and numbers in the alias (such as the name of the Railway App) are retained in the draft. */
    private fun catalogDigits(catalog: GuideCatalog): Set<String> =
        catalog.items.filter { it.kind != PERSONAL_KIND }.flatMap { listOf(it.name, it.display) + it.aliases }
            .flatMap { Regex("\\d{2,}").findAll(SkillRedactor.norm(it)).map { m -> m.value }.toList() }.toSet()

    private fun request(input: DraftInput): String = buildString {
        appendLine("Run-ID: ${input.runId}")
        appendLine("Target: ${input.goal}")
        appendLine("Final answer: ${input.answer}")
        if (input.sources.isNotEmpty()) {
            appendLine("Source of answer:")
            input.sources.forEach { s -> appendLine("- ${s.step} Step ${s.kind}K2KT" + s.title?.let { "「$it」" }.orEmpty()) }
        }
        appendLine("Action list:")
        appendLine(ActionDigest.render(ActionDigest.of(input.events, input.tools)))
        append("Available tools:").append(input.toolNames.sorted().joinToString(", "))
    }

    companion object {
        /** The code block fence surrounding the model reply is removed. */
        fun stripFence(text: String): String {
            val t = text.trim()
            if (!t.startsWith("```")) return t
            return t.substringAfter('\n').removeSuffix("```").trim()
        }

        const val MAX_CHARS = 4000

        /**
         * Format and security verification of skills documents (drafts drafted and full texts revised and accepted by users all pass this level); by returning null, otherwise return reason:
         * The name is legal, has a description, has five complete sections, does not exceed [MAX_CHARS] characters, the tool names in backticks are all in [toolNames], and the sensitive filtering does not hit;
         * When talking about the tool for running skill scripts ([scriptTool]), there must be at least one script path in the article, and all of them must be in [runnableScripts] (marked as runnable in the list).
         */
        fun validate(md: String, toolNames: Set<String>, scriptTool: String?, runnableScripts: Set<String> = emptySet(), userAsked: Boolean = false): String? {
            val (meta, body) = FrontMatter.parse(md)
            val name = meta["name"] as? String
            if (name == null || !PersonalSkills.NAME.matches(name)) return "invalid_name"
            if ((meta["description"] as? String).isNullOrBlank()) return "missing_description"
            val headings = body.lines().filter { it.startsWith("## ") }
            if (SECTIONS.any { s -> headings.none { it.removePrefix("## ").trim().startsWith(s) } }) return "missing_section"
            if (md.length > MAX_CHARS) return "too_long"
            if (TOOL_MENTION.findAll(md).any { it.groupValues[1] !in toolNames }) return "unknown_tool"
            if (scriptTool != null && TOOL_MENTION.findAll(md).any { it.groupValues[1] == scriptTool }) {
                val scripts = SCRIPT_PATH.findAll(md).map { it.value }.toList()
                fun runnable(path: String) = runnableScripts.any { it == path || it.endsWith("/$path") }
                if (scripts.isEmpty() || !scripts.all(::runnable)) return "unrunnable_script"
            }
            // Users write, change, and submit to the user: the user's request is based; self-learning, imported drafts are checked
            if (!userAsked && SensitiveFilter.hit(md) != null) return "sensitive"
            return null
        }
        val SECTIONS = listOf("The entrance", "Steps", "It's a place where you can make mistakes", "How do you get it done?", "When to stop, give it to the user")
        /** An identifier in the form of a tool name in backticks. */
        private val TOOL_MENTION = Regex("`([a-z][a-z0-9_]*)`")
        /** The skill script path in the article, such as `scripts/extract_pdf.py` or `skills/documents/scripts/extract_pdf.py`. */
        private val SCRIPT_PATH = Regex("[A-Za-z0-9_./-]*scripts/[A-Za-z0-9_./-]+\\.(?:py|mjs|js|sh)(?![A-Za-z0-9_])")

        val PROMPT: String by lazy { Prompts.role("skill_draft") }
    }
}
