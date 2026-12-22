package com.wangzan101.ultronpro.core.run

import com.wangzan101.ultronpro.core.action.ConfirmChoice
import com.wangzan101.ultronpro.core.agent.Turn
import com.wangzan101.ultronpro.core.tool.Verb

@JvmInline value class RunId(val value: String) {
    init { require(value.isNotBlank()) }
    override fun toString(): String = value
}

/** Immutable opening information for one run. Subsequent steps will include capabilities, resource budgets, and approval snapshots. */
data class RunSpec(
    val id: RunId,
    val goal: String,
    val threadId: String,
    val priorTurns: List<Turn> = emptyList(),
    val provenance: RunProvenance = RunProvenance(),
    /** null indicates default capabilities; sub-Run can give strict subsets. */
    val capabilities: Set<String>? = null,
    /** Conditional check Run only allows reading; web navigation is an exception as a preparatory action to obtain the read object. */
    val readOnly: Boolean = false,
    val parent: RunId? = null,
    val stepBudget: Int? = null,
    /**
     * false: This time, instead of following the learned route (playback), hand it over to the model from the beginning. The route is only recorded on the mobile phone, so the evaluation runner is turned off when the mandatory web channel is evaluated;
     * Product paths are always true.
     */
    val replay: Boolean = true,
    /** Subtasks dispatched in parallel from the same batch, the host allocates stateful resources to them separately. */
    val parallelChild: Boolean = false,
    val preauthorizedCallNumber: String? = null,
    /** The data source Run only cares about this small application: the miniapp tool only recognizes this id and does not give miniapp_save; null is not limited. */
    val miniappScope: String? = null,
    /** The data source Run is for which data source in [miniappScope] is run: the written row source is recorded as `feed:<id>` (Design Draft §6), which is the same as the notification type data source is written directly. */
    val miniappFeed: String? = null,
    /**
     * The person speaking is not the owner (other people in the group are @ULTRON-PRO, the owner did not let others use their mobile phones): This round is just chatting. Does not install any capabilities (mobile phone, browser, sandbox,
     * External services...) General tools only keep the [GUEST_VERBS]s; touch master data (memory, information cards, skills, knowledge, previous records,
     * The host does not put in the message, nor does it rotate from the host's memory or information.
     */
    val guest: Boolean = false,
) {
    init {
        require(goal.isNotBlank() && threadId.isNotBlank())
    }
}

/** The general tool that was returned to [RunSpec.guest]: wait for the end of the record, search for the web, read the web. It doesn't touch the owner's data. */
val GUEST_VERBS: Set<Verb> = setOf(
    Verb.Wait, Verb.EndNotDone,
    Verb.WebSearch, Verb.WebFetch,
)

/** Input sent to the run from this session. Cancel the control channel and will not wait in the interrupt queue. */
sealed interface RunInput {
    /**
     * The interjection is a supplement: Cancel the model request that is still waiting, and then ask again after the existing history (all the ones that have been done will be retained); the tool being executed will be completed as usual, and the results will be recorded.
     * The wait ends early without losing anything if removed (see [waitOrSteer]).
     */
    data class Steer(val messageId: String, val text: String) : RunInput
    /** Take the same path as [Steer] (the name of the old entrance). */
    data class Redirect(val messageId: String, val text: String) : RunInput
    data class Answer(val text: String, val askId: String? = null) : RunInput
    data class Confirm(val choice: ConfirmChoice, val askId: String? = null) : RunInput
    data class HandBack(val result: com.wangzan101.ultronpro.core.tool.HandBack, val askId: String? = null) : RunInput
    data object Cancel : RunInput
}

enum class InputReceipt { Accepted, NoPendingInteraction, NextTask, Closed }

sealed interface RunPhase {
    data object Queued : RunPhase
    data object Preparing : RunPhase
    data object Running : RunPhase
    data class WaitingUser(val askId: String? = null) : RunPhase
    data class Parked(val askId: String) : RunPhase
    data class Paused(val reason: String) : RunPhase
    data object Finishing : RunPhase
    data object Aftercare : RunPhase
    data object Ended : RunPhase
    data object Interrupted : RunPhase
}
