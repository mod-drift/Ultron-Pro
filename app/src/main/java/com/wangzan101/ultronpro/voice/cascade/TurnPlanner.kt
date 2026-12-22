package com.wangzan101.ultronpro.voice.cascade

/**
 * After the other party has finished speaking a sentence in a standard call, first ask the planner if he wants to say what he has prepared in advance (for the selection of sentences for outgoing personal calls, see calls/persona/CallPlanner).
 * The planner only cares about what to say, and the voice is emitted by [CascadeVoiceSession]; the prepared sentences are handed over to the session through [bind] for synthesis.
 */
interface TurnPlanner {
    /** Adjust once when the conversation is connected: [prepare] synthesizes a sentence first; all the sentences that have been prepared and those that will be prepared later are handed over to it. */
    fun bind(prepare: (String) -> Unit)

    /** After the other party finishes speaking, he decides how to respond. Errors are handled by the session as [PlannedTurn.Live]. */
    suspend fun turn(heard: String): PlannedTurn

    /** The words we say (opening remarks, selected sentences, back-up words and immediate responses) are recorded in the call record of the planner. */
    fun said(text: String)

    /** At the end of the call, it is transferred by the party who created it; all subsequent [turn]s are handed over to the model. */
    fun close()
}

sealed interface PlannedTurn {
    /** Silent: The other party just responded or said something that had nothing to do with the call. */
    data object Quiet : PlannedTurn

    /** Just say the sentence ready. */
    data class Say(val text: String) : PlannedTurn

    /** Leave it to the model to think about; [filler] will add this sentence if it is not empty. */
    data class Live(val filler: String) : PlannedTurn
}
