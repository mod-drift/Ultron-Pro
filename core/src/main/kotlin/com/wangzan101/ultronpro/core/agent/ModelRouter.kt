package com.wangzan101.ultronpro.core.agent

import com.wangzan101.ultronpro.core.model.ChatModel
import com.wangzan101.ultronpro.core.tool.Verb

/** Look at the previous step when deciding which model to use next. */
data class StepContext(
    val step: Int,
    val lastOk: Boolean,
    val lastHadGuard: Boolean,
    /** The screen has not changed since the previous step; if the screen reading type does not report the time, it is null. */
    val lastChanged: Boolean?,
    /** Playback return, batch stop, verification return, takeover or recovery after questioning. */
    val lastWasRecovery: Boolean,
    val sameAppAsLast: Boolean,
    /** There are screenshots in the context to be sent; lightweight models without pictures cannot be received. */
    val hasImages: Boolean = false,
    /** After the previous model reply, the user said something again (interjected): To re-understand the goal, this step is for the main model. */
    val userSpoke: Boolean = false,
)

/**
 * Experimental switch lightSteps division of labor: simple steps are given to the lightweight model, and the rest are given to the main model.
 * When the lightweight model is not configured and does not support tool calling, the main model is always used. If there is an error in one step, the guard prompts or the screen does not change, the next [TROUBLE_STEPS] step forces the main model.
 * The step where the user just interrupted ([StepContext.userSpoke]) is also given to the main model.
 *
 * The lightweight side continues to use multi-level backup (Light Waterfall Chain): when the current lightweight model is unavailable, it switches to the next one in sequence, and only returns to the main model when all are used up.
 * Both the main model and the lightweight model can be model groups ([ModelPool]); [pick] returns the pool itself. The pool is then selected by member, and members are replaced if it fails.
 */
class ModelRouter(
    private val main: ChatModel,
    private val light: ChatModel?,
    private val fallbacks: List<ChatModel> = emptyList(),
) {
    private val mainPool: ModelPool = main.asPool()
    /** Lightweight side backup chain; each level may be a single model or a group of models. */
    private val lightChain: List<ChatModel> = listOfNotNull(light) + fallbacks
    private val lightPools: List<ModelPool> = lightChain.map { it.asPool() }
    private var lightIndex = 0
    private var forcedMain = 0
    private var disabled = false

    /** The currently active lightweight model (possibly a group). */
    val currentLight: ChatModel? get() = lightChain.getOrNull(lightIndex)
    private val currentPool: ModelPool? get() = lightPools.getOrNull(lightIndex)

    /** Whether the lightweight model can receive mobile phone steps; if not, lightSteps will not take effect. As long as there is one member in the group who supports the tool, filter by need for each step. */
    val active: Boolean get() = !disabled && currentPool?.members?.any { it.model.capabilities.toolCalls } == true

    /**
     * There is an error in the lightweight model that makes retry useless (the Key, quota, model name, and request are incorrect):
     * If there is a backup lightweight model, switch to the next backup; otherwise, use the main model for the rest.
     */
    fun disable() {
        if (!switchToNextLight()) {
            disabled = true
        }
    }

    /** Try to switch to the next lightweight backup model, return true if successful, return false if there is no more backup */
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

    /** Something went wrong (including the lightweight model call failed and the reply was redirected to the main model): use the main model in the [TROUBLE_STEPS] step afterwards. */
    fun noteTrouble() { forcedMain = TROUBLE_STEPS }

    /** Is this model a member of the lightweight side (including backup) (not equal by object: it must be recognized even if members are changed in the group); the lightweight pool itself also counts. */
    fun isLight(m: ChatModel): Boolean = lightChain.any { it === m } || lightPools.any { it.owns(m) }

    /** Which model group this member belongs to; single model is null. Also counts when the group itself is passed in as a member. */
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
        /** These calls (and do_steps) are not executed when the lightweight model is given. This step is changed to the main model: abandon, confirm, take over, question, sandbox command, and root command are all determined by the main model. */
        private val MAIN_ONLY_VERBS = setOf(Verb.EndNotDone, Verb.RequestConfirmation, Verb.HandToUser, Verb.AskUser, Verb.HandleObstacle,
            Verb.PhoneRun, Verb.Collect, Verb.PhoneFind, Verb.PhoneDialog, Verb.PhoneGesture, Verb.PhoneCommand,
            // As root, the commands written by the model are run. Like phone_system_command, only the main model is allowed to write.
            Verb.RootCommand) +
            // The sandbox runs by modeling command: only the main model
            setOf(Verb.RunCommand, Verb.RunBundledScript, Verb.ReadFile, Verb.WriteFile, Verb.SearchFiles, Verb.ShareFile, Verb.ViewImage,
                Verb.EditFile, Verb.ListFiles, Verb.JobStatus, Verb.JobOutput, Verb.JobStop)
        /** A call that can only be given by the main model ([name] is the tool name, [verb] is the action it does). */
        fun mainOnly(name: String, verb: Verb?): Boolean = name == DO_STEPS_TOOL || verb in MAIN_ONLY_VERBS

        /** The step after these actions is considered recovery (waiting for the user). */
        internal val RECOVERY_VERBS = setOf(Verb.HandToUser, Verb.AskUser, Verb.RequestConfirmation)
        /** These actions will change the front-end App or web page (open the URL, change the tab); the subsequent steps are not considered the same place. */
        internal val APP_SWITCH_VERBS = setOf(Verb.LaunchApp, Verb.OpenLink, Verb.ShareText, Verb.ShowAlarms, Verb.AddCalendarEvent, Verb.Navigate, Verb.Tabs)
    }
}

/** AgentLoop usage: write down the situation of each step and spell out the [StepContext] of the next step. */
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

    /** [app] is null, which means that the result of this step is not reported to the front-end App, and the previous one is used. */
    /** Just recovered from the situation of playback return and batch stop: the next step is to follow the recovery steps. Called after [after]. */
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
