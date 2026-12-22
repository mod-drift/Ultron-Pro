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
 * A version of a self-learning supplement to App (only short lists of facts attached to this App description).
 * [lesson]: learned from unfinished or stumbling operations; [revises]: the supplement used by this App when drafting, this is its revision (the first supplement is null).
 */
@Serializable
data class AppKnowledgeDraft(val id: String, val appName: String, val packageName: String,
    val markdown: String, val sourceRun: String, val stage: AppKnowledgeStage, val createdAt: Long,
    val trialOutcomes: List<Boolean> = emptyList(), val lesson: Boolean = false, val revises: String? = null,
    /** App name for user (e. g. "Setting"); no old records, interface returned to [appName]. */
    val display: String = "")

/** The self-study supplement attached to the App description when injected; when [trial] is true, it is still on trial and has not been used for completed tasks. */
data class LearnedNote(val text: String, val trial: Boolean)


/**
 * Self-taught app knowledge. Each App can have at most one copy to be confirmed ([AppKnowledgeStage.Draft]) and only one copy ([inUse]) injected.
 * The accepted revision will temporarily replace its revised copy during the trial period (that copy will not be injected or deleted); the old revision will be archived only when the revision is made official, and the old revision will be replaced when the revision is archived.
 */
interface AppKnowledgeDraftStore {
    fun all(): List<AppKnowledgeDraft>
    /** If the same App has yet to be confirmed, or [AppKnowledgeDraft.revises] is not the one injected now (outdated revisions), it will not be accepted and false will be returned. */
    fun putPending(draft: AppKnowledgeDraft): Boolean
    /**
     * If the revised copy is not the one injected now (outdated), it will be archived on the spot and false will be returned. After receiving, archiving, and trying to modify the current copy,
     * Archive the outdated revisions of the same App that need to be confirmed together, so that they do not block future drafts.
     */
    fun approve(id: String): Boolean
    fun reject(id: String): Boolean
    /** The run of the trial version has ended: [good] is completed this time ([LearnGate]); press [AppKnowledgeTrial.next] to convert to official, keep or archive. */
    fun recordTrial(appName: String, good: Boolean): AppKnowledgeDraft?
    fun notes(): Map<String, LearnedNote>

    /** The supplement that this App is now injecting. */
    fun inUse(appName: String): AppKnowledgeDraft? = AppKnowledgeTrial.inUse(all(), appName)
}

/** How to change the stage of the trial results; it is the same as personal skills: if it is successfully completed, it will be transferred to the official level. If it is learned from experience, it will be archived if it fails twice in a row, and it will be archived if it fails once. */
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

    /** The copy injected by [appName] in [rows]: trial or verified, and has not been temporarily replaced by a revision in trial. */
    fun inUse(rows: List<AppKnowledgeDraft>, appName: String): AppKnowledgeDraft? {
        val app = rows.filter { it.appName == appName }
        val shadowed = app.filter { it.stage == AppKnowledgeStage.Trial }.mapNotNull { it.revises }.toSet()
        return app.firstOrNull { (it.stage == AppKnowledgeStage.Trial || it.stage == AppKnowledgeStage.Verified) && it.id !in shadowed }
    }
}

/** Drafting is to look at a run: [end] and [outcome] are its endings and the endings judged after handing over the answer. */
data class AppRunInput(
    val runId: String, val goal: String, val end: TaskState, val outcome: RunOutcome, val events: List<RunEvent>, val tools: ToolIndex,
)

/**
 * What kind of process does a run in an App belong to: [Done] is successfully completed; [Bumpy] is completed but an error occurs on the way, the interface does not change, or returns back and forth;
 * [NotDone] failed or was only part of it. The latter two are lessons from "Four times less bend." [wire] is the end of the model that is written in the request.
 */
enum class AppRunKind(val wire: String) { Done("done"), Bumpy("bumpy"), NotDone("not_done") }

/**
 * Write a process of running an app into a revision to supplement the knowledge of the app: ask for a model (without tools) and give it the built-in instructions of the app,
 * For supplements, endings and streamlined action lists in use (with error codes and interface changes), the full text after the changes are required; if there is nothing worth adding (the most common), nothing will be produced.
 *
 * The returned supplements will be accepted as they are; the complete copies with written passwords, verification codes, etc. will not be accepted.
 */
class AppKnowledgeDrafter(private val model: ChatModel) {
    suspend fun draft(run: AppRunInput, app: KnowledgeEntry, builtIn: String?, current: AppKnowledgeDraft?, id: String, atMs: Long): AppKnowledgeDraft? {
        if (app.surface != Surface.Android || app.packages.isEmpty()) return null
        if (Eligibility.interrupted(run.events) != null || run.events.any { it is RunEvent.Replay && it.matched }) return null
        val lines = ActionDigest.of(run.events, run.tools).filter { it.where in app.packages }
        val kind = kind(run.end, run.outcome, lines, run.tools) ?: return null
        // The additional check-ups, which are mostly successful, indicate that nothing new can be done at a time (models will only go back to NONE): No, please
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
        /** When it is successfully completed, at least this many steps of effective actions in this App are worth writing (the same threshold as personal skill drafting). */
        const val MIN_DONE_ACTIONS = Eligibility.MIN_ACTIONS
        /** The lesson is that you have to go through at least this many steps in this App: those that stop after one or two steps are mostly stuck at the beginning (not logged in, unable to open), and the interface cannot be explained. */
        const val MIN_LESSON_ACTIONS = 3
        /** If you have made so many mistakes or if you have not changed the interface, you will trip it: one without a single point, two times indicating that the entry or interface is different from the one you were expecting. */
        const val BUMPY_MISSES = 2
        /** Returning so many times means you have taken a detour: it is common to return once after reading the details, but it is most likely that you went back to the wrong entrance twice. */
        const val BUMPY_BACKS = 2
        /** Supplement at most this many items and this many words: append it to the description when injecting, and should not be longer than the description itself. */
        const val MAX_FACTS = 12
        const val MAX_CHARS = 1500
        /** The model says "no one worth filling" but only goes back to the word. */
        const val NOTHING = "NONE"

        val PROMPT: String by lazy { Prompts.role("app_knowledge") }
        private val INPUT: String by lazy { Prompts.role("app_knowledge_input") }

        private val TOOL_MENTION = Regex("`([a-z][a-z0-9_]*)`")
        /**
         * A supplementary thing is done: remove the head, title and empty lines, not the "-" addition. The old version was drafted as a APP.md
         * In this way, you can continue to revise and compare which lines have been changed.
         */
        fun facts(markdown: String): String = FrontMatter.parse(markdown).second.lines().map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("#") }
            .joinToString("\n") { if (it.startsWith("- ")) it else "- " + it.removePrefix("-").removePrefix("*").trim() }

        /** What kind of process is this time running in [app]? The ones that are not worth learning are null (cancelled, failed, failed to be verified, and have too few actions). */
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

        /** Among the apps that I have used on my mobile phone this time, those that have knowledge items (in order, one for each). Apps without entries have no place to add supplements and no learning. */
        fun touched(events: List<RunEvent>, tools: ToolIndex, knowledge: KnowledgeStore): List<KnowledgeEntry> =
            ActionDigest.of(events, tools).mapNotNull { it.where }.distinct()
                .mapNotNull { knowledge.byPackage(it)?.takeIf { e -> e.surface == Surface.Android } }.distinctBy { it.name }

        /** Only things starting with '-' are within the ceiling, with no reference to unregistered tool names, and sensitive filters that fail. */
        private fun valid(facts: String, tools: ToolIndex): Boolean {
            val lines = facts.lines().filter { it.isNotBlank() }
            return lines.isNotEmpty() && lines.size <= MAX_FACTS && facts.length <= MAX_CHARS &&
                lines.all { it.startsWith("- ") && it.length > 4 } &&
                TOOL_MENTION.findAll(facts).all { it.groupValues[1] in tools.names } &&
                SensitiveFilter.hit(facts) == null
        }
    }
}
