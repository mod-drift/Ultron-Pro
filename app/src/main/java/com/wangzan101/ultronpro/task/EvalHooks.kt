package com.wangzan101.ultronpro.task

import androidx.webkit.WebViewAssetLoader
import com.wangzan101.ultronpro.core.agent.TaskState
import com.wangzan101.ultronpro.core.safety.gate.ConfirmationRequest
import com.wangzan101.ultronpro.core.cap.phone.OperatingPace

/**
 *Hook used for evaluating running machines. Only set in tests; all default values are used in production code, and the behavior remains unchanged.
 * One copy in the process (see [TaskEnvironment]), shared by several tasks running at the same time (the automatic answer only looks at the question itself, it is the same for any task).
 */
class EvalHooks {
    /** Automatic answer for ask_user; return null or blank to indicate no answer, and the task will wait until the evaluation times out. */
    @Volatile var autoAnswer: ((prompt: String, options: List<String>?) -> String?)? = null

    /** What to do when the evaluation runner encounters a takeover: cancel (cancel the task, recorded as takeover) or wait (wait for someone to handle it). Read by the running machine. */
    @Volatile var onTakeover: String = "cancel"

    /** The upper limit of the number of steps for a single question; null uses the default value of Agent. */
    @Volatile var maxSteps: Int? = null

    /** Do not play back according to the learned route (when the question requires the web channel: the route only remembers the steps on the mobile phone); always false in the product. */
    @Volatile var skipReplay: Boolean = false

    /**
     * Confirm the automatic answer of the level; if it is not empty, it will not wait for the user and use its result directly (it is always false in the evaluation: it will never actually send, delete or place an order).
     * Level events will be recorded as usual, and the content of the cards will be left for review and verification.
     */
    @Volatile var autoDecideConfirmation: ((ConfirmationRequest) -> Boolean)? = null


    /** Overwrites the "Skill from a completed task" switch; null is in the settings. The default level for evaluating a switch (EvalRunTest sets false), only the training wheel is open. */
    @Volatile var learnSkills: Boolean? = null

    /** Overwrite the "Automate Remembering Me" switch; null is in the settings. The default level for evaluation is only open by memory sets. */
    @Volatile var rememberMemory: Boolean? = null

    /** Overwrites the operational rhythm in the settings; null is in the settings. The default "fast" for evaluation and real machine acceptance is replaced by parameters. */
    @Volatile var operatingPace: OperatingPace? = null

    /** Additional local sites (evaluing simulation sites, typed into test kits) are available on the back of the mission browser; the product is empty. */
    @Volatile var webAssetLoaders: List<WebViewAssetLoader> = emptyList()

    fun reset() {
        webAssetLoaders = emptyList()
        operatingPace = null
        learnSkills = null
        rememberMemory = null
        autoAnswer = null
        onTakeover = "cancel"
        maxSteps = null
        skipReplay = false
        autoDecideConfirmation = null
    }

    internal fun answerFor(state: TaskState): String? {
        val s = state as? TaskState.WaitingInput ?: return null
        return autoAnswer?.invoke(s.prompt, s.options)?.trim()?.takeIf { it.isNotEmpty() }
    }

    internal fun decisionFor(state: TaskState): Boolean? {
        val s = state as? TaskState.WaitingConfirmation ?: return null
        return autoDecideConfirmation?.invoke(s.request)
    }
}
