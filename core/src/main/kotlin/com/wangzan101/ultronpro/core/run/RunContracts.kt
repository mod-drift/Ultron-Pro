package com.wangzan101.ultronpro.core.run

import com.wangzan101.ultronpro.core.action.ConfirmChoice
import com.wangzan101.ultronpro.core.agent.Turn
import com.wangzan101.ultronpro.core.tool.Verb

@JvmInline value class RunId(val value: String) {
    init { require(value.isNotBlank()) }
    override fun toString(): String = value
}

/** Immutable start information for a single run. Next steps will supplement the capability, resource budget, and approval snapshot. */
data class RunSpec(
    val id: RunId,
    val goal: String,
    val threadId: String,
    val priorTurns: List<Turn> = emptyList(),
    val provenance: RunProvenance = RunProvenance(),
    /** null indicates default capability; Sub-Run can be given a strict subset. */
    val capabilities: Set<String>? = null,
    /** Condition check Run only allows reading; Web navigation is an exception for preparing to retrieve the read object. */
    val readOnly: Boolean = false,
    val parent: RunId? = null,
    val stepBudget: Int? = null,
    /**
     * false: This time, instead of following the learned route (playback), leave it to the model from the start. The route only records the mobile method, so when reviewing forced web channels, the review runner turns it off;
     * The product path is always true.
     */
    val replay: Boolean = true,
    /** Subtasks distributed in parallel within the same batch are individually assigned stateful resources by the host. */
    val parallelChild: Boolean = false,
    val preauthorizedCallNumber: String? = null,
    /** The data source Run only manages this small app: the miniapp tool only recognizes this ID and does not give it a miniapp_save; null is unlimited. */
    val miniappScope: String? = null,
    /** The Run for the data source is for which data source in [miniappScope]: the row source written in is recorded as `feed:<id>` (Design Draft §6), which is the same as the notification data source written directly. */
    val miniappFeed: String? = null,
    /**
     * The speaker is not the owner (someone else in the group is @ULTRON-PRO, and the owner didn't let anyone use their phone): this round is just chatting. No abilities installed (phone, browser, sandbox,
     * External services ......), general tools only keep the few items listed in [GUEST_VERBS]; Touch the owner's data (memory, data card, skills, knowledge, previous records,
     * Notifications, settings, schedules) are not given. The host neither places the host's memories and information into the prompt nor learns from this round.
     */
    val guest: Boolean = false,
) {
    init {
        require(goal.isNotBlank() && threadId.isNotBlank())
    }
}

/** [RunSpec.guest] The general tools given in that round are: Wait a moment, achievement ends if not completed, search web pages, read web pages. None of them touched the owner's data. */
val GUEST_VERBS: Set<Verb> = setOf(
    Verb.Wait, Verb.EndNotDone,
    Verb.WebSearch, Verb.WebFetch,
)

/** Input sent from this conversation to the run. Canceling the control channel means you won't wait in the interjection queue. */
sealed interface RunInput {
    /**
     * The interjection is supplementary: withdraw the model request that is still pending, and reask after the existing history (all previous requests are kept); The tools in progress are completed as usual, results are recorded,
     * Removing it without losing anything ends early (see [waitOrSteer]).
     */
    data class Steer(val messageId: String, val text: String) : RunInput
    /** and [Steer] on the same path (the name of the old entrance). */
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
