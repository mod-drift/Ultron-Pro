package com.wangzan101.ultronpro.core.learn.knowledge

import com.wangzan101.ultronpro.core.agent.FailKind
import com.wangzan101.ultronpro.core.agent.LearnGate
import com.wangzan101.ultronpro.core.agent.RunOutcome
import com.wangzan101.ultronpro.core.agent.TaskState
import com.wangzan101.ultronpro.core.learn.memory.SensitiveFilter
import com.wangzan101.ultronpro.core.model.Author
import com.wangzan101.ultronpro.core.model.ChatModel
import com.wangzan101.ultronpro.core.model.Message
import com.wangzan101.ultronpro.core.model.Part
import com.wangzan101.ultronpro.core.model.Role
import com.wangzan101.ultronpro.core.prompt.Prompts
import com.wangzan101.ultronpro.core.run.record.RunEvent
import com.wangzan101.ultronpro.core.learn.skills.ActionDigest
import com.wangzan101.ultronpro.core.learn.skills.ActionLine
import com.wangzan101.ultronpro.core.learn.skills.Eligibility
import com.wangzan101.ultronpro.core.learn.skills.SkillDrafter
import com.wangzan101.ultronpro.core.tool.ToolIndex
import com.wangzan101.ultronpro.core.tool.Verb
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.Serializable

@Serializable
enum class AppKnowledgeStage { Draft, Trial, Verified, Archived }

/**
 * A version of an app's self-study supplement (just a short list of facts, attached after the app's instructions).
 * [lesson]: learned during a stumbled or unsuccessful operation; [revises]: The supplement used by this app during drafting; this is its revision (the first addition was null).
 */
@Serializable
data class AppKnowledgeDraft(val id: String, val appName: String, val packageName: String,
    val markdown: String, val sourceRun: String, val stage: AppKnowledgeStage, val createdAt: Long,
    val trialOutcomes: List<Boolean> = emptyList(), val lesson: Boolean = false, val revises: String? = null,
    /** The app name shown to users (e.g., "Settings"); The old record does not exist, and the interface reverts to [appName]. */
    val display: String = "")

/** Self-study supplements included after the app instructions when injecting; [trial] is still being tested when set to true, and has not been used by completed tasks. */
data class LearnedNote(val text: String, val trial: Boolean)


/**
 * Self-taught app knowledge. Each app can have up to one copy to be confirmed ([[AppKnowledgeStage.Draft]), and only one copy ([[inUse]).
 * Accepted revisions temporarily replace the revised version during the trial period (that copy is neither injected nor deleted); Only when revisions are converted to formal documents are the old ones archived; when revisions are archived, they are replaced with the old ones.
 */
interface AppKnowledgeDraftStore {
    fun all(): List<AppKnowledgeDraft>
    /** If the same app already has pending confirmation, or [AppKnowledgeDraft.revises] is not the one injected now (outdated revision), it will not be accepted and returns false. */
    fun putPending(draft: AppKnowledgeDraft): Boolean
    /**
     * If the revised version is not the one injected now (outdated), it will not be accepted, archived on the spot, and return false. After accepting, archiving, and trying out the current version,
     * Archive outdated pending revisions from the same app together so they don't block future drafts.
     */
    fun approve(id: String): Boolean
    fun reject(id: String): Boolean
    /** The trial version has finished running: [good] This time it counts as completed ([[LearnGate]); Press [AppKnowledgeTrial.next] to formalize, keep, or archive. */
    fun recordTrial(appName: String, good: Boolean): AppKnowledgeDraft?
    fun notes(): Map<String, LearnedNote>

    /** The supplement that this app is now injecting. */
    fun inUse(appName: String): AppKnowledgeDraft? = AppKnowledgeTrial.inUse(all(), appName)
}

/** How to change the stage after the trial results; Just like personal skills: those that succeed successfully become officials; those learned from lessons must be filed only after two consecutive failures; if the other one fails, they are archived. */
object AppKnowledgeTrial {
    const val LESSON_BAD_STREAK = 2

    fun next(d: AppKnowledgeDraft, good: Boolean): AppKnowledgeDraft {
        val outcomes = d.trialOutcomes + good
        val stage = when {
            good -> AppKnowledgeStage.Verified
            !d.lesson -> AppKnowledgeStage.Archived
            outcomes.size >= LESSON_BAD_STREAK && outcomes.takeLast(LESSON_BAD_STREAK).none { it } -> AppKnowledgeStage.Archived
            else -> AppKnowledgeStage.Trial
        }
        return d.copy(stage = stage, trialOutcomes = outcomes)
    }

    /** The version injected by [[appName] in [rows]: Trial or verified, and not temporarily replaced by a revision during a trial. */
    fun inUse(rows: List<AppKnowledgeDraft>, appName: String): AppKnowledgeDraft? {
        val app = rows.filter { it.appName == appName }
        val shadowed = app.filter { it.stage == AppKnowledgeStage.Trial }.mapNotNull { it.revises }.toSet()
        return app.firstOrNull { (it.stage == AppKnowledgeStage.Trial || it.stage == AppKnowledgeStage.Verified) && it.id !in shadowed }
    }
}

/** Draft a run to watch: [end] and [[outcome] are its outcome and the outcome judged after submitting the answer. */
data class AppRunInput(
    val runId: String, val goal: String, val end: TaskState, val outcome: RunOutcome, val events: List<RunEvent>, val tools: ToolIndex,
)

/**
 * What kind of process does running in an app fall under the category: [Done] Successfully completed; [Bumpy] Completed but errors occurred along the way, the interface didn't change, or it went back and forth;
 * [NotDone] Not completed or only partially completed. The latter two are lessons about "avoiding detours next time." [wire] is the outcome written to the model in the request.
 */
enum class AppRunKind(val wire: String) { Done("done"), Bumpy("bumpy"), NotDone("not_done") }

/**
 * Write a review of a run in an app as a supplementary revision to that app's knowledge: Please provide a model (without tools) to the built-in instructions for the app,
 * List of supplements, endings, and streamlined actions in use (including error codes, interface changes), and the full text after supplementation and revision; Nothing (most common) worth supplementing produces nothing.
 *
 * Returned supplements will be accepted as is; Documents containing passwords, verification codes, and similar documents are not accepted.
 */
class AppKnowledgeDrafter(private val model: ChatModel) {
    suspend fun draft(run: AppRunInput, app: KnowledgeEntry, builtIn: String?, current: AppKnowledgeDraft?, id: String, atMs: Long): AppKnowledgeDraft? {
        if (app.surface != Surface.Android || app.packages.isEmpty()) return null
        if (Eligibility.interrupted(run.events) != null || run.events.any { it is RunEvent.Replay && it.matched }) return null
        val lines = ActionDigest.of(run.events, run.tools).filter { it.where in app.packages }
        val kind = kind(run.end, run.outcome, lines, run.tools) ?: return null
        // Verified supplements: if you successfully complete it on the first try, it usually doesn't indicate anything new (the model will only reply to NONE): No invitation
        if (kind == AppRunKind.Done && current?.stage == AppKnowledgeStage.Verified) return null
        val said = when (val end = run.end) {
            is TaskState.Succeeded -> end.answer
            is TaskState.Failed -> end.reason
            else -> return null
        }
        val existing = current?.let { facts(it.markdown) }
        val request = Prompts.fill(INPUT, mapOf(
            "app" to app.display + " (" + app.packages.joinToString(", ") + ")",
            "outcome" to kind.wire,
            "goal" to run.goal,
            "said" to said,
            "built_in" to builtIn.orEmpty(),
            "current" to existing.orEmpty(),
            "actions" to ActionDigest.render(lines),
        ))
        val reply = try {
            model.complete(PROMPT, listOf(Message(Role.User, listOf(Part.Text(request)), Author.UltronPro)), emptyList())
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { return null }
        val raw = SkillDrafter.stripFence(reply.parts.filterIsInstance<Part.Text>().joinToString("") { it.text })
        if (raw.isEmpty() || raw.equals(NOTHING, ignoreCase = true)) return null
        if (!valid(raw, run.tools)) return null
        val facts = raw.lines().map { it.trim() }.filter { it.isNotEmpty() }.joinToString("\n")
        if (facts == existing) return null
        return AppKnowledgeDraft(id, app.name, app.packages.first(), facts, run.runId, AppKnowledgeStage.Draft, atMs,
            lesson = kind != AppRunKind.Done, revises = current?.id, display = app.display)
    }

    companion object {
        /** When successfully completed, at least this many steps of action in the app are worth writing (the same threshold as personal skill drafting). */
        const val MIN_DONE_ACTIONS = Eligibility.MIN_ACTIONS
        /** The lesson is to go through at least this many steps in this app: those who stop after one or two are mostly stuck at the beginning (not logged in, can't open), and the interface can't be explained. */
        const val MIN_LESSON_ACTIONS = 3
        /** If there are so many actions that make mistakes or the interface hasn't changed, it's considered a stumble: missing the first time is common, and twice means the entrance or interface is different from what you expected. */
        const val BUMPY_MISSES = 2
        /** Returning so many times is considered a detour: it's common to return once after reading the details, but twice is usually because you entered the wrong entrance and then returned again. */
        const val BUMPY_BACKS = 2
        /** Add at most this many articles and so many words: when injected, it should be attached after the description and should not be longer than the description itself. */
        const val MAX_FACTS = 12
        const val MAX_CHARS = 1500
        /** When the model says "nothing worth adding," it only responds with this word. */
        const val NOTHING = "NONE"

        val PROMPT: String by lazy { Prompts.role("app_knowledge") }
        private val INPUT: String by lazy { Prompts.role("app_knowledge_input") }

        private val TOOL_MENTION = Regex("`([a-z][a-z0-9_]*)`")
        /**
         * A supplementary fact line: remove the header, heading, and blank line, not fill in the line starting with "-". The old version drafted the entire APP.md,
         * This way, you can continue to revise and compare which lines have been changed.
         */
        fun facts(markdown: String): String = FrontMatter.parse(markdown).second.lines().map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("#") }
            .joinToString("\n") { if (it.startsWith("- ")) it else "- " + it.removePrefix("-").removePrefix("*").trim() }

        /** Which type of operation is the process in [app] this time? Things not worth learning are null (canceled, not approved, failed verification, or performed too little). */
        fun kind(end: TaskState, outcome: RunOutcome, lines: List<ActionLine>, tools: ToolIndex): AppRunKind? {
            val misses = lines.count { it.error != null || it.changed == false }
            val backs = lines.count { tools.verb(it.tool) == Verb.Back }
            val bumpy = lines.size >= MIN_LESSON_ACTIONS && (misses >= BUMPY_MISSES || backs >= BUMPY_BACKS)
            val notDone = (end is TaskState.Succeeded && (outcome == RunOutcome.Partial || outcome == RunOutcome.NotPossible)) ||
                (end is TaskState.Failed && (end.kind == FailKind.GaveUp || end.kind == FailKind.StepLimit || end.kind == FailKind.TokenLimit))
            return when {
                LearnGate.done(end, outcome) -> when {
                    bumpy -> AppRunKind.Bumpy
                    lines.count { it.error == null } >= MIN_DONE_ACTIONS -> AppRunKind.Done
                    else -> null
                }
                notDone && lines.size >= MIN_LESSON_ACTIONS -> AppRunKind.NotDone
                else -> null
            }
        }

        /** Among the apps I worked on on my phone this time, those with knowledge entries (in order, each once). Apps without entries have no supplementary attachments, so I don't learn. */
        fun touched(events: List<RunEvent>, tools: ToolIndex, knowledge: KnowledgeStore): List<KnowledgeEntry> =
            ActionDigest.of(events, tools).mapNotNull { it.where }.distinct()
                .mapNotNull { knowledge.byPackage(it)?.takeIf { e -> e.surface == Surface.Android } }.distinctBy { it.name }

        /** Only factual lines starting with "-" are allowed, with the number of entries and characters within the limits. Do not mention unregistered tool names, and sensitive filtering will not be accurate. */
        private fun valid(facts: String, tools: ToolIndex): Boolean {
            val lines = facts.lines().filter { it.isNotBlank() }
            return lines.isNotEmpty() && lines.size <= MAX_FACTS && facts.length <= MAX_CHARS &&
                lines.all { it.startsWith("- ") && it.length > 4 } &&
                TOOL_MENTION.findAll(facts).all { it.groupValues[1] in tools.names } &&
                SensitiveFilter.hit(facts) == null
        }
    }
}
