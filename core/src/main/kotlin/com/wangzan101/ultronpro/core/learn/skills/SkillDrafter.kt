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
 * All inputs for drafting skills: [events] is the event running this time, [toolNames] is the current tool name of ULTRON-PRO,
 * [tools] Actions performed by search tools by name.
 */
/** [answer] is the final answer given to the user, and [sources] is the source of the answer found by the code (see [[AnswerSource]). */
data class DraftInput(
    val runId: String, val goal: String, val answer: String, val sources: List<AnswerSource>, val events: List<RunEvent>,
    val toolNames: Set<String>, val tools: ToolIndex,
)

/** Actions to do things (phone, web, sandbox); Reading screens, checking skills, and finishing up don't count as steps. */
internal val ACTION_VERBS = setOf(Verb.Tap, Verb.Scroll, Verb.Swipe, Verb.TypeText, Verb.ClearText, Verb.Back, Verb.PressKey, Verb.LaunchApp, Verb.ShareText,
    Verb.Navigate, Verb.Upload, Verb.Tabs, Verb.RunCommand, Verb.RunBundledScript, Verb.WriteFile, Verb.ShareFile)

/** When is it worth drafting; The switch and evaluation mode are determined by the caller. */
object Eligibility {
    const val MIN_ACTIONS = 5

    /** null = Can draft; Otherwise, it is not a reason to draft it. [done]: This run is considered complete ([[com.wangzan101.ultronpro.core.agent.LearnGate]). */
    fun check(events: List<RunEvent>, followedPersonalSkill: String?, tools: ToolIndex, done: Boolean): String? {
        val ended = events.filterIsInstance<RunEvent.TaskEnded>().lastOrNull()
        return when {
            ended?.outcome != "succeeded" -> "not_succeeded"
            !done -> "not_done"
            // This time, the user has already had ULTRON-PRO write down the skill as he wished, without creating a new draft
            events.any { it is RunEvent.ToolResult && tools.verb(it.tool) == Verb.SkillSave && it.resultJson.contains("\"ok\":true") } -> "skill_saved"
            // Mistaken actions do not count toward steps (results may be truncated and judged according to the original text).
            events.count { it is RunEvent.ToolResult && tools.verb(it.tool) in ACTION_VERBS && !it.resultJson.contains("\"ok\":false") } < MIN_ACTIONS -> "too_few_actions"
            else -> interrupted(events) ?: "followed_personal_skill".takeIf { followedPersonalSkill != null }
        }
    }

    /** This time, there was a part of the process that ULTRON-PRO did not go through itself (skipping takeover, users handling it themselves, disagreeing to confirm), and you can't learn anything from it: return the reason, otherwise it's null. */
    fun interrupted(events: List<RunEvent>): String? = when {
        events.any { it is RunEvent.Takeover && it.outcome == "skipped" } -> "takeover_skipped"
        // The user completed it themselves: that section of the route ULTRON-PRO never walked
        events.any { it is RunEvent.Takeover && it.outcome == "user_finished" } -> "takeover_user_finished"
        events.any { it is RunEvent.Confirmation && it.decision in DECLINED } -> "confirmation_declined"
        else -> null
    }

    private val DECLINED = setOf("declined", "declined_before")
}

/**
 * One line in the action list: only the tool, target element name, the app or website ([where], where the website is written as "Website Hostname"), whether it is valid, and error code.
 * [typed]: This step is to enter text.
 */
data class ActionLine(
    val step: Int, val tool: String, val target: String?, val where: String?, val changed: Boolean?, val error: String?,
    val typed: Boolean = false,
)

/** Extract a streamlined list of actions from running events. Do not capture the full text of the screen; 'type_text' text is not taken (rendered as '<Enter content>'). */
object ActionDigest {
    private val ELEMENT = Regex("\"ref\":\"(@e\\d+)\",\"role\":\"[^\"]*\",\"name\":(\"(?:[^\"\\\\]|\\\\.)*\")")
    private val CURRENT_APP = Regex("\"currentApp\":\"([^\"]+)\"")
    private val CURRENT_SITE = Regex("\"currentSite\":\"([^\"]+)\"")
    private val READS = setOf(Verb.Observe, Verb.ListElements)

    fun of(events: List<RunEvent>, tools: ToolIndex, maxLines: Int = 60): List<ActionLine> {
        val args = HashMap<Int, JsonObject>()
        var names = emptyMap<String, String>()
        // Which app or website is on which site on your phone; onWeb is on which side at this moment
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
                    // The screen reading result may be truncated into incomplete JSON, with each element renamed as a ref → text and used only to name the target
                    val verb = tools.verb(e.tool)
                    if (verb in READS) {
                        names = ELEMENT.findAll(e.resultJson).associate { m -> m.groupValues[1] to unquote(m.groupValues[2]) }
                        CURRENT_APP.find(e.resultJson)?.let { app = it.groupValues[1]; onWeb = false }
                        CURRENT_SITE.find(e.resultJson)?.let { site = it.groupValues[1]; onWeb = true }
                    } else {
                        // Where is the screen in the action results also reported?
                        CURRENT_SITE.find(e.resultJson)?.let { site = it.groupValues[1]; onWeb = true }
                            ?: CURRENT_APP.find(e.resultJson)?.let { app = it.groupValues[1]; onWeb = false }
                    }
                    if (verb !in ACTION_VERBS || out.size >= maxLines) continue
                    val a = args[e.step]
                    fun arg(k: String) = (a?.get(k) as? JsonPrimitive)?.contentOrNull
                    if (verb == Verb.LaunchApp || verb == Verb.ShareText) arg("package")?.let { app = it; onWeb = false }
                    if (verb == Verb.Navigate) arg("url")?.let(UrlHost::of)?.let { site = it; onWeb = true }
                    val target = when (verb) {
                        // Only remember which app you shared with, not the text: possibly personal information
                        Verb.LaunchApp, Verb.ShareText -> arg("package")
                        Verb.PressKey -> arg("key") ?: arg("keys")
                        // Only record the site, not the URL: the query thread may contain personal information
                        Verb.Navigate -> arg("url")?.let(UrlHost::of)
                        Verb.Tabs -> arg("action")
                        // Commands, paths, and uploaded files may contain personal information: not recorded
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

    /** The target does not take the self-reading screen action. */

    fun render(lines: List<ActionLine>): String = lines.joinToString("\n") { l ->
        buildString {
            append(l.step).append(". ").append(l.tool)
            l.target?.let { append(" 「").append(it).append("」") }
            if (l.typed) append(" Input <entered content>")
            l.where?.let { append(" Yes ").append(it) }
            when {
                l.error != null -> append(" Error:").append(l.error)
                l.changed == true -> append(" Effective")
                l.changed == false -> append(" The scene hasn't changed")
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
     * [isUpdateOf]: The model judges the same type of skill as an existing personal skill, and drafts its update;
     * [replacesPending]: For the same type of case judged as a draft pending confirmation, it is the draft number—return it to its original location and replace it, without creating a new copy.
     */
    data class Draft(val skill: PersonalSkill, val isUpdateOf: String?, val replacesPending: String? = null) : DraftResult
    data class Dropped(val reason: String) : DraftResult
}

/**
 * A single model call (without tools) writes the completed task into a skill draft, which is then validated by code; But just discard it and don't disturb users.
 * The model is given the goal, final answer, source of the answer (where and which step is read), and a list of actions; The values in the target and the input text are replaced with placeholders, excluding the original text read.
 * Also list existing personal skills (along with drafts pending confirmation): This incident corresponds to which one is of the same category, with the model writing '<Name>updates: ` in the header to explain; the code only verifies the name as a confirmation.
 */
class SkillDrafter(private val model: ChatModel) {
    suspend fun draft(input: DraftInput, existing: PersonalSkills, catalog: GuideCatalog): DraftResult {
        // This time, the value (the quotes in the target, the text and numbers entered this time) is replaced with placeholders, so the skill can be used next time with a different target;
        // Answers and the text on the screen are given exactly as they are, and the names of the buttons inside are exactly the way things are done
        val literals = SkillRedactor.literals(input.goal, emptyList()) + SkillRedactor.textLiterals(typedTexts(input.events, input.tools))
        val keepDigits = catalogDigits(catalog)
        // Existing skill names are given as they are (if the numbers are changed, they no longer match); They are the user's own skills, not just the value of this time
        val request = SkillRedactor.scrubNumbers(SkillRedactor.redact(request(input), literals), keepDigits) + "\n" + existingSkills(existing)
        val reply = try {
            model.complete(PROMPT, listOf(Message(Role.User, listOf(Part.Text(request)), Author.UltronPro)), emptyList())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return DraftResult.Dropped("model_error")
        }
        val redacted = SkillRedactor.redact(stripFence(reply.parts.filterIsInstance<Part.Text>().joinToString("") { it.text }), literals)
        // First, check as is: the draft includes passwords, card numbers, and similar things, indicating the draft went off track. Even if the numbers are replaced, it won't be accepted
        if (SensitiveFilter.hit(redacted) != null) return DraftResult.Dropped("sensitive")
        // To update which copy to take before changing numbers: the number in the skill name is part of the name
        val updates = (FrontMatter.parse(redacted).first["updates"] as? String)?.trim()?.takeIf { it.isNotEmpty() }
        val md = PersonalSkills.withoutField(SkillRedactor.scrubNumbers(redacted, keepDigits), "updates")

        validate(md, input.toolNames, input.tools.nameOf(Verb.RunBundledScript), catalog.runnableScripts())?.let { return DraftResult.Dropped(it) }
        val meta = FrontMatter.parse(md).first
        val name = meta["name"] as String

        // A model refers to a draft pending confirmation: replace that one (if it is an update to an existing skill, the new draft updates the new one);
        // Refers to accepted (in-use, trial, or deactivated): as its update. Names that don't match (missing this skill or having built-in skills) are not counted and are considered new
        val pending = updates?.let { u -> existing.drafts().entries.firstOrNull { it.value.name == u } }
        // Import skills from other vendors are saved as is; do not update drafts (start a new copy if learned).
        val updateOf = if (pending != null) pending.value.replacesDraftOf else updates?.takeIf { existing.get(it)?.let { s -> !s.standardImport } == true }
        // Newly drafted documents cannot override built-in skills, existing personal skills, or drafts; Update drafts must always use the name of the updated version (overwrite it upon receipt, making sure the header matches correctly)
        if (pending == null && updateOf == null &&
            (existing.get(name) != null || existing.pending().any { it.name == name } || catalog.items.any { it.name == name }))
            return DraftResult.Dropped("name_taken")
        val finalName = pending?.value?.name ?: updateOf ?: name
        // The origin of which run was written by code: all the numbers in the request were replaced with placeholders, so the model couldn't copy the actual run number
        val finalMd = PersonalSkills.withField(PersonalSkills.withName(md, finalName), "learned_from", input.runId)

        val skill = PersonalSkill(
            name = finalName, markdown = finalMd, status = SkillStatus.pending, learnedFrom = input.runId, replacesDraftOf = updateOf,
            createdAt = input.events.lastOrNull()?.atMs ?: 0L, outcomes = emptyList(),
            baseHash = updateOf?.let { name -> existing.get(name)?.markdown?.let { PersonalSkills.fingerprint(it) } },
        )
        return DraftResult.Draft(skill, updateOf, pending?.key)
    }

    /** Existing personal skills (accepted first, drafts to be confirmed later, listed by name), each copy in one line: name, display name, description. */
    private fun existingSkills(existing: PersonalSkills): String {
        val lines = (existing.list().sortedBy { it.name } + existing.pending().sortedBy { it.name }).map { s ->
            val meta = FrontMatter.parse(s.markdown).first
            "- ${s.name}(${meta["display"] as? String ?: s.name}):${meta["description"] as? String ?: ""}"
        }
        return "Existing personal skills (including drafts pending user confirmation):" + if (lines.isEmpty()) "None" else "\n" + lines.joinToString("\n")
    }


    /** This time, type_text entered text (the password box has been replaced with ***) in the record. */
    private fun typedTexts(events: List<RunEvent>, tools: ToolIndex): List<String> = events.filterIsInstance<RunEvent.ModelReply>()
        .filter { tools.verb(it.tool) == Verb.TypeText }
        .mapNotNull { e ->
            val o = Json.jsonObjectOrNull(e.argsJson ?: return@mapNotNull null)
            (o?.get("text") as? JsonPrimitive)?.contentOrNull?.takeIf { it != "***" }
        }

    /** Built-in skill names, display names, and numbers included in aliases (such as the name of the railway app) are retained in drafts. */
    private fun catalogDigits(catalog: GuideCatalog): Set<String> =
        catalog.items.filter { it.kind != PERSONAL_KIND }.flatMap { listOf(it.name, it.display) + it.aliases }
            .flatMap { Regex("\\d{2,}").findAll(SkillRedactor.norm(it)).map { m -> m.value }.toList() }.toSet()

    private fun request(input: DraftInput): String = buildString {
        appendLine("\u8fd0\u884c\u7f16\u53f7:${input.runId}")
        appendLine("\u76ee\u6807:${input.goal}")
        appendLine("\u6700\u7ec8\u56de\u7b54:${input.answer}")
        if (input.sources.isNotEmpty()) {
            appendLine("Source of the answer:")
            input.sources.forEach { s -> appendLine("- Step ${s.step} ${s.kind} ${s.place.orEmpty()}" + s.title?.let { "「$it」" }.orEmpty()) }
        }
        appendLine("Exercise List:")
        appendLine(ActionDigest.render(ActionDigest.of(input.events, input.tools)))
        append("Available tools:").append(input.toolNames.sorted().joinToString(", "))
    }

    companion object {
        /** Remove the code block fence surrounding the model reply. */
        fun stripFence(text: String): String {
            val t = text.trim()
            if (!t.startsWith("```")) return t
            return t.substringAfter('\n').removeSuffix("```").trim()
        }

        const val MAX_CHARS = 4000

        /**
         * Format and security verification of skill documents (drafts and full texts edited by users all pass this stage); By returning null, otherwise return the reason:
         * Names must be legitimate, described, complete in all five sections, not exceeding [MAX_CHARS], tool names in backquotes must be in [toolNames], sensitive filtering and missing targets;
         * When mentioning tools for running skill scripts ([scriptTool]), there must be at least one, and all of the script paths in the text must be in [runnableScripts] (marked as executable in the list).
         */
        fun validate(md: String, toolNames: Set<String>, scriptTool: String?, runnableScripts: Set<String> = emptySet(), userAsked: Boolean = false): String? {
            val (meta, body) = FrontMatter.parse(md)
            val name = meta["name"] as? String
            if (name == null || !PersonalSkills.NAME.matches(name)) return "invalid_name"
            if ((meta["description"] as? String).isNullOrBlank()) return "missing_description"
            val headings = body.lines().filter { it.startsWith("## ") }
            if (SECTIONS.any { aliases -> headings.none { h -> val t = h.removePrefix("## ").trim().lowercase(); aliases.any { t.startsWith(it) } } }) return "missing_section"
            if (md.length > MAX_CHARS) return "too_long"
            if (TOOL_MENTION.findAll(md).any { it.groupValues[1] !in toolNames }) return "unknown_tool"
            if (scriptTool != null && TOOL_MENTION.findAll(md).any { it.groupValues[1] == scriptTool }) {
                val scripts = SCRIPT_PATH.findAll(md).map { it.value }.toList()
                fun runnable(path: String) = runnableScripts.any { it == path || it.endsWith("/$path") }
                if (scripts.isEmpty() || !scripts.all(::runnable)) return "unrunnable_script"
            }
            // Users write, edit, or manually store ([[userAsked]) not checked: the user's request is the basis; Self-study and imported drafts are reviewed accordingly
            if (!userAsked && SensitiveFilter.hit(md) != null) return "sensitive"
            return null
        }
        val SECTIONS = listOf(listOf("entrance", "entry"), listOf("steps"), listOf("places prone to error", "common mistake"), listOf("how to calculate completion", "how to calculate success", "how is it considered successful", "how do you get it done"), listOf("when to stop"))
        /** Identifiers in backquotes that resemble tool names. */
        private val TOOL_MENTION = Regex("`([a-z][a-z0-9_]*)`")
        /** The skill script paths in the text, such as `scripts/extract_pdf.py` or `skills/documents/scripts/extract_pdf.py`. */
        private val SCRIPT_PATH = Regex("[A-Za-z0-9_./-]*scripts/[A-Za-z0-9_./-]+\\.(?:py|mjs|js|sh)(?![A-Za-z0-9_])")

        val PROMPT: String by lazy { Prompts.role("skill_draft") }
    }
}
