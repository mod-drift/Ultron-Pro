package com.wangzan101.ultronpro.core.agent

import com.wangzan101.ultronpro.core.model.ChatModel
import com.wangzan101.ultronpro.core.tool.Verb

/** Decide which model to use next, which will be the previous situation. */
data class StepContext(
    val step: Int,
    val lastOk: Boolean,
    val lastHadGuard: Boolean,
    /** After the previous step, the screen changed or not; Reading the screen type is null. */
    val lastChanged: Boolean?,
    /** Playback return, batch stop, verification return, takeover, or follow-up inquiry recovery. */
    val lastWasRecovery: Boolean,
    val sameAppAsLast: Boolean,
    /** The context to be sent contains screenshots; Lightweight models that don't look at the diagram cannot connect. */
    val hasImages: Boolean = false,
    /** After the previous model replied, the user spoke again (interrupted): To re-understand the goal, this step is given to the main model. */
    val userSpoke: Boolean = false,
)

/**
 * Division of labor for the experiment switch lightSteps: simple steps for the lightweight model, rest for the main model.
 * Lightweight models are not equipped and do not support tool calls when the main model is always used. If an error occurs, the guard prompt doesn't change or the screen doesn't change, then [TROUBLE_STEPS] force the master model.
 * The step where the user just interjects ([StepContext.userSpoke]) is also given to the main model.
 *
 * Light Side Chain uses multi-level redundancy (Light Waterfall Chain): When the current lightweight model is unavailable, it switches to the next one in sequence, and only when all are used does the main model revert.
 * Both the main model and the lightweight model can be a model group ([ModelPool]); [pick] Returns the pool itself; the pool is then selected by member; if failure, the member is replaced.
 */
class ModelRouter(
    private val main: ChatModel,
    private val light: ChatModel?,
    private val fallbacks: List<ChatModel> = emptyList(),
) {
    private val mainPool: ModelPool = main.asPool()
    /** Lightweight side backup chain; Each level can be a single model or a group of models. */
    private val lightChain: List<ChatModel> = listOfNotNull(light) + fallbacks
    private val lightPools: List<ModelPool> = lightChain.map { it.asPool() }
    private var lightIndex = 0
    private var forcedMain = 0
    private var disabled = false

    /** Currently active lightweight models (possibly groups). */
    val currentLight: ChatModel? get() = lightChain.getOrNull(lightIndex)
    private val currentPool: ModelPool? get() = lightPools.getOrNull(lightIndex)

    /** Can lightweight models be used to connect with mobile phones; If not, lightSteps does not take effect. Only one member in the group needs to support the tool. At each step, filter by need. */
    val active: Boolean get() = !disabled && currentPool?.members?.any { it.model.capabilities.toolCalls } == true

    /**
     * Lightweight models made mistakes that could not be retried (Key, Amount, Model Name, Request is incorrect):
     * If there is a redundant lightweight model, switch to the next backup; Otherwise, use the main model for the rest.
     */
    fun disable() {
        if (!switchToNextLight()) {
            disabled = true
        }
    }

    /** Attempting to switch to the next lightweight redundant model returns true successfully; returns false if no more backups are found */
    fun switchToNextLight(): Boolean {
        if (lightIndex + 1 < lightChain.size) {
            lightIndex++
            return true
        }
        disabled = true
        return false
    }

    fun pick(ctx: StepContext): ChatModel {
        if (!ctx.lastOk || ctx.lastHadGuard || ctx.lastChanged == false) noteTrouble()
        if (forcedMain > 0) {
            forcedMain--
            return main
        }
        val l = currentLight?.takeIf { active } ?: return main
        val simple = ctx.step > 1 && !ctx.lastWasRecovery && !ctx.userSpoke && ctx.sameAppAsLast && (!ctx.hasImages || l.capabilities.vision)
        return if (simple) l else main
    }

    /** If an issue occurs (including failure of lightweight model calls or reassignment to the main model): then step [TROUBLE_STEPS] to use the main model. */
    fun noteTrouble() { forcedMain = TROUBLE_STEPS }

    /** Is this model a member of the lightweight side (including backup) (not equal by object; members in the group must be recognized even after switching members); The lightweight pool itself counts. */
    fun isLight(m: ChatModel): Boolean = lightChain.any { it === m } || lightPools.any { it.owns(m) }

    /** Which model group does this member belong to? Single model is null. The group itself is counted when it comes in as a member. */
    fun groupOf(m: ChatModel): String? {
        val pool = if (isLight(m)) {
            lightChain.firstOrNull { it === m }?.asPool() ?: lightPools.firstOrNull { it.owns(m) }
        } else {
            mainPool.takeIf { it === m || it.owns(m) }
        }
        return pool?.groupName
    }

    companion object {
        const val TROUBLE_STEPS = 2
        /** When the lightweight model gives these calls (and do_steps), they do not execute; instead, they ask the main model: abandon, acknowledge, take over, follow-up, sandbox commands, and root commands are all decided by the main model. */
        private val MAIN_ONLY_VERBS = setOf(Verb.EndNotDone, Verb.RequestConfirmation, Verb.HandToUser, Verb.AskUser, Verb.HandleObstacle,
            Verb.PhoneRun, Verb.Collect, Verb.PhoneFind, Verb.PhoneDialog, Verb.PhoneGesture, Verb.PhoneCommand,
            // Commands written by the model run as root only, like phone_system_command, only the main model writes
            Verb.RootCommand) +
            // The sandbox runs commands written by the model: only the main model writes
            setOf(Verb.RunCommand, Verb.RunBundledScript, Verb.ReadFile, Verb.WriteFile, Verb.SearchFiles, Verb.ShareFile, Verb.ViewImage,
                Verb.EditFile, Verb.ListFiles, Verb.JobStatus, Verb.JobOutput, Verb.JobStop)
        /** Calls that can only be given by the main model ([name] is the tool name, [verb] is the action it performs). */
        fun mainOnly(name: String, verb: Verb?): Boolean = name == DO_STEPS_TOOL || verb in MAIN_ONLY_VERBS

        /** The next step after these actions is considered recovery (waiting for the user). */
        internal val RECOVERY_VERBS = setOf(Verb.HandToUser, Verb.AskUser, Verb.RequestConfirmation)
        /** These actions will switch to the front-end app or webpage (opening the URL, changing the tag); The next step is not the same place. */
        internal val APP_SWITCH_VERBS = setOf(Verb.LaunchApp, Verb.OpenLink, Verb.ShareText, Verb.ShowAlarms, Verb.AddCalendarEvent, Verb.Navigate, Verb.Tabs)
    }
}

/** AgentLoop uses : to record the situation at each step and spell out the next [StepContext]. */
internal class StepTrack {
    private var ok = true
    private var guard = false
    private var changed: Boolean? = null
    private var recovery = false
    private var app: String? = null
    private var appBefore: String? = null
    private var switched = false

    fun context(step: Int, hasImages: Boolean) =
        StepContext(step, ok, guard, changed, recovery, !switched && app != null && app == appBefore, hasImages)

    /** [app] means null means the result of this step was not reported to the frontend app, continuing the previous method. */
    /** Just recovered from situations like playback return or batch stop: the next step is counted as the recovery step. Called after [after]. */
    fun markRecovery() { recovery = true }

    fun after(verb: Verb?, ok: Boolean, guard: Boolean, changed: Boolean?, recovery: Boolean, app: String?) {
        this.ok = ok
        this.guard = guard
        this.changed = changed
        this.recovery = recovery || verb in ModelRouter.RECOVERY_VERBS
        appBefore = this.app
        if (app != null) this.app = app
        switched = verb in ModelRouter.APP_SWITCH_VERBS
    }
}
