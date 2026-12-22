package com.wangzan101.ultronpro.task

import com.wangzan101.ultronpro.core.general.NOTICES_READ
import com.wangzan101.ultronpro.core.proactive.ObservedContext
import com.wangzan101.ultronpro.R
import com.wangzan101.ultronpro.i18n.tr
import com.wangzan101.ultronpro.core.agent.LearnGate
import com.wangzan101.ultronpro.core.agent.RunOutcome
import com.wangzan101.ultronpro.core.agent.TaskState
import com.wangzan101.ultronpro.core.learn.knowledge.FrontMatter
import com.wangzan101.ultronpro.core.learn.knowledge.GuideCatalog
import com.wangzan101.ultronpro.core.learn.knowledge.KnowledgeStore
import com.wangzan101.ultronpro.core.learn.knowledge.AppKnowledgeDrafter
import com.wangzan101.ultronpro.core.learn.knowledge.AppKnowledgeDraftStore
import com.wangzan101.ultronpro.core.learn.knowledge.AppKnowledgeStage
import com.wangzan101.ultronpro.core.learn.knowledge.AppRunInput
import com.wangzan101.ultronpro.core.learn.replay.RouteStore
import com.wangzan101.ultronpro.core.learn.memory.Change
import com.wangzan101.ultronpro.core.learn.memory.MemoryExtractor
import com.wangzan101.ultronpro.core.learn.memory.MemorySource
import com.wangzan101.ultronpro.core.learn.memory.MemoryStore
import com.wangzan101.ultronpro.core.run.record.RunEvent
import com.wangzan101.ultronpro.core.screen.observation.PlaceKind
import com.wangzan101.ultronpro.core.run.RunOrigin
import com.wangzan101.ultronpro.core.learn.skills.DraftInput
import com.wangzan101.ultronpro.core.learn.skills.DraftResult
import com.wangzan101.ultronpro.core.learn.skills.Eligibility
import com.wangzan101.ultronpro.core.learn.skills.PersonalSkills
import com.wangzan101.ultronpro.core.learn.skills.SkillDrafter
import com.wangzan101.ultronpro.core.learn.skills.SkillFollow
import com.wangzan101.ultronpro.core.learn.skills.SkillNote
import com.wangzan101.ultronpro.core.learn.skills.SkillOutcomes
import com.wangzan101.ultronpro.core.learn.skills.SkillResult
import com.wangzan101.ultronpro.core.learn.skills.SkillStatus
import com.wangzan101.ultronpro.core.screen.map.ScreenMapBuilder
import com.wangzan101.ultronpro.core.screen.map.ScreenMapGrower
import com.wangzan101.ultronpro.core.screen.map.ScreenMapStore
import com.wangzan101.ultronpro.memory.RunNotes
import com.wangzan101.ultronpro.settings.MemorySwitches
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.wangzan101.ultronpro.core.tool.ToolIndex

/** After a run, all the materials needed to learn something; handed over by [TaskRun] at the end of the task. */
data class RunAftermath(
    val conversationId: String,
    val runId: String?,
    val goal: String,
    val end: TaskState,
    /** What the user said this time; empty when the memory is turned off. */
    val utterances: List<String>,
    /** Changes written by memory_save / memory_edit in the task. */
    val saved: List<Change>,
    val usedMemory: List<String>,
    val toolNames: Set<String>,
    /** Actions performed by the search tool by name. */
    val tools: ToolIndex,
    /** The events of this run (read from the run record); if not read, it will be empty. */
    val events: suspend () -> List<RunEvent>,
    val origin: RunOrigin = RunOrigin.Ui,
    val knowledge: KnowledgeStore? = null,
    /** The outcome will be judged after handing in the answer; only learn from completed ones ([LearnGate]). Failure or failure is [RunOutcome.Unknown]. */
    val outcome: RunOutcome = RunOutcome.Unknown,
    /**
     * There is a notification reminder ([com.wangzan101.ultronpro.core.agent.NoticeTurn]) in this conversation, or the paragraph obtained from the notification is included when this task is started.
     * ([com.wangzan101.ultronpro.core.proactive.ObservedContext]): Most of what users say here is responding to notifications written by others.
     * The user clearly says that the memory_save is not affected.
     */
    val noticeTainted: Boolean = false,
)

/**
 * After the mission: Recording the results of the App knowledge (possibly automatically disabled, officially converted or archived), extracting memories from user's words,
 *Drafting skills for completed tasks; drafting revisions of knowledge supplements from completed, failed, and stumbling runs of apps (see [AppKnowledgeDrafter]).
 * The results of the trial ([RunAftermath.outcome]) are based on the results of the surrender, without the "rendering of the answer" or the requirement to run through the final verification ([LearnGate]).
 * Everything is done in the background coroutine after the result notification is sent ([launchAfter]); any error in any step will not affect the outcome of the task.
 *
 *Another scenario for not drafting: This time I took the replay route ([RunEvent.Replay] has corresponding steps) - the route has been memorized,
 * Drafting again will only copy the same route again. Only a few batch steps (do_steps) were taken to draft as usual, which was planned by the model itself.
 */
class RunLearning(
    private val switches: MemorySwitches,
    /** null when the memory master switch is off. */
    private val store: MemoryStore?,
    private val skills: PersonalSkills,
    private val catalog: GuideCatalog,
    private val extractor: MemoryExtractor?,
    private val drafter: SkillDrafter?,
    private val ids: () -> String,
    private val yieldToForeground: suspend () -> Unit = {},
    private val appDrafter: AppKnowledgeDrafter? = null,
    private val appDrafts: AppKnowledgeDraftStore? = null,
    /** The screen image warehouse of each App; when it is null, there will be no image at the end. */
    private val screenMaps: ScreenMapStore? = null,
    /** Remembered operation route; when it is null, the disabled route will not be mentioned on the result card. */
    private val routes: RouteStore? = null,
) {
    suspend fun learn(a: RunAftermath): RunNotes {
        yieldToForeground()
        val events = guarded(emptyList()) { a.events() }
        growGraphs(a, events)
        val used = events.filterIsInstance<RunEvent.SkillUsed>()
        // The skills that you did (not read only): The results and the drafting
        val followed = SkillFollow.followed(events, used, a.tools, catalog::skillPlaces)
        val skillNotes = recordOutcomes(followed, used, a.end, a.outcome).toMutableList()
        // App knowledge and personal skills under trial are based on the same result: cancelled, undecided
        val trial = SkillOutcomes.resultOf(a.end, a.outcome)?.takeIf { it != SkillResult.unreviewed }
        val trialNames = events.filterIsInstance<RunEvent.State>().filter { it.name == "knowledge_trial_used" }.map { it.detail }.distinct()
        if (trial != null) trialNames.forEach { name -> guarded(null) { appDrafts?.recordTrial(name, trial == SkillResult.verified) } }

        val changes = a.saved.toMutableList()
        val store = store
        val extractor = extractor
        // No hints are hung without running numbers, and users cannot see or cancel: no extraction
        val learnable = a.origin == RunOrigin.Ui && a.end is TaskState.Succeeded
        val readWeb = events.filterIsInstance<RunEvent.Observed>().any { it.place?.kind in setOf(PlaceKind.Site, PlaceKind.Page) }
        // Read the message on the same task as read the page: users are mostly responding to what others write this time, not automatically extracting it
        val readNotices = events.filterIsInstance<RunEvent.Activity>().any { it.label == NOTICES_READ }
            // The same thing with the part of the notice when work starts
            || events.filterIsInstance<RunEvent.State>().any { it.name == ObservedContext.RUN_STATE }
        if (learnable && !readWeb && !readNotices && !a.noticeTainted && a.runId != null && store != null && extractor != null && switches.autoRemember && a.utterances.isNotEmpty()) {
            val now = store.clock()
            changes += guarded(emptyList()) {
                yieldToForeground()
                extractor.extract(a.utterances, MemoryExtractor.related(a.utterances, store.items.value), store) { q ->
                    MemorySource("user_said", q, a.conversationId, now, a.origin.name)
                }
            }
        }

        // Only learn from what has been done: if the answer is truthfully it was not done, only a part of it was done, or it was not judged to be successful, no drafting will be done
        val done = learnable && LearnGate.done(a.end, a.outcome)
        if (done) draft(a, events, followed.toList())?.let(skillNotes::add)
        // App knowledge can also be learned through unfinished and stumbling operations (whether it is worth it or not will be judged by AppKnowledgeDrafter based on experience)
        if (a.origin == RunOrigin.Ui) draftApps(a, events)
        return RunNotes(a.conversationId, a.runId.orEmpty(), MemoryExtractor.notes(changes), a.usedMemory, skillNotes)
    }

    /**
     * Read and rewrite each skill separately (note the results at the same time as other tasks without losing them); mistakes in one will not affect the others.
     * As a result, only the skills that were followed this time will be recorded ([followed], see [SkillFollow]): only the skills that have been read will not be recorded;
     * If you follow more than one copy, you can’t tell who owns the result, and don’t remember one copy, lest the unused skills will be recorded as failed and disabled (#569).
     */
    private suspend fun recordOutcomes(followed: Set<String>, used: List<RunEvent.SkillUsed>, end: TaskState, outcome: RunOutcome): List<SkillNote> {
        val result = SkillOutcomes.resultOf(end, outcome) ?: return emptyList()
        if (followed.size != 1) return emptyList()
        return used.filter { it.name in followed }.groupBy { it.name }.mapNotNull { (name, uses) ->
            val next = guarded(null) {
                skills.update(name) { s -> if (s.status == SkillStatus.active || s.status == SkillStatus.trial) SkillOutcomes.record(s, result, followed = true) else null }
            } ?: return@mapNotNull null
            when (next.status) {
                SkillStatus.suspended -> SkillNote(tr(R.string.skill_suspended, name), suspended = name)
                SkillStatus.active -> if (uses.isNotEmpty() && result == SkillResult.verified) SkillNote(tr(R.string.skill_verified, name)) else null
                else -> null
            }
        }
    }

    private suspend fun draft(a: RunAftermath, events: List<RunEvent>, used: List<String>): SkillNote? {
        val d = drafter ?: return null
        val runId = a.runId ?: return null
        if (!switches.learnSkills) return null
        if (events.any { it is RunEvent.Replay && it.matched }) return null
        // One-time results, no more drafting; just reading, not doing what you did
        val followed = used.firstOrNull().takeIf { SkillOutcomes.resultOf(a.end, a.outcome) == SkillResult.verified }
        val done = a.end as? TaskState.Succeeded
        if (Eligibility.check(events, followed, a.tools, done = LearnGate.done(a.end, a.outcome)) != null) return null
        val r = guarded(null) {
            yieldToForeground()
            d.draft(DraftInput(runId, a.goal, done?.answer.orEmpty(), done?.sources.orEmpty(), events, a.toolNames, a.tools), skills, catalog)
        }
        val draft = r as? DraftResult.Draft ?: return null
        // It is an update of a draft pending confirmation: write back the draft, and no other one
        val id = draft.replacesPending ?: ids()
        guarded(Unit) { skills.putPending(id, draft.skill) }
        // The draft is prepared for trial, without user confirmation: it is used to formalize achievements and automatically disables (SkillOutcomes)
        guarded(null) { skills.approve(id) } ?: return null
        val description = FrontMatter.parse(draft.skill.markdown).first["description"] as? String ?: draft.skill.name
        return SkillNote(tr(R.string.skill_learned_trial, description), draftId = id)
    }

    /**
     * Each App that has been used this time and has knowledge entries will be judged once; if the same App has revisions that need to be confirmed, it will not be drafted again.
     * After drafting, you can directly enter the trial (ULTRON-PRO manages it yourself: use it to convert to a regular employee or to archive, see AppKnowledgeTrial). The user will not be asked on the interface, nor will it be written into the result card.
     */
    private suspend fun draftApps(a: RunAftermath, events: List<RunEvent>) {
        val drafter = appDrafter ?: return
        val drafts = appDrafts ?: return
        val knowledge = a.knowledge ?: return
        val runId = a.runId ?: return
        if (!switches.learnSkills) return
        val run = AppRunInput(runId, a.goal, a.end, a.outcome, events, a.tools)
        AppKnowledgeDrafter.touched(events, a.tools, knowledge).forEach { app ->
            if (guarded(true) { drafts.all().any { it.appName == app.name && it.stage == AppKnowledgeStage.Draft } }) return@forEach
            val current = guarded(null) { drafts.inUse(app.name) }
            val draft = guarded(null) {
                yieldToForeground()
                drafter.draft(run, app, knowledge.builtIn(app.name), current, ids(), events.lastOrNull()?.atMs ?: 0L)
            } ?: return@forEach
            if (guarded(false) { drafts.putPending(draft) }) guarded(false) { drafts.approve(draft.id) }
        }
    }

    /** Any error in each step of learning will not affect other steps; cancellation will be thrown out as usual. */
    private suspend fun <T> guarded(fallback: T, block: suspend () -> T): T = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        fallback
    }

    /** Final long picture: Replay this event to get the screen/edge fragment, press the screen ID and merge into the saved picture. Failure only counts and does not affect the mission outcome. */
    private suspend fun growGraphs(a: RunAftermath, events: List<RunEvent>) {
        val store = screenMaps ?: return
        if (a.origin != RunOrigin.Ui) return
        val fragments = ScreenMapBuilder().apply(a.runId ?: "", events)
        if (fragments.isEmpty()) return
        guarded(Unit) {
            withContext(Dispatchers.IO) { ScreenMapGrower.grow(store, fragments) }
        }
    }

    companion object {
        /** Send result notification first, and then learn in the background: users see the results first, and it doesn’t matter if they learn things slowly. */
        suspend fun launchAfter(scope: CoroutineScope, notify: suspend () -> Unit, learn: suspend () -> Unit): Job {
            notify()
            return scope.launch { learn() }
        }
    }
}
