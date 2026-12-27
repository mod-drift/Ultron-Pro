package com.wangzan101.ultronpro.voice.cascade

/**
 * In a standard call, after the other party has finished speaking, he first asks the planner if he wants to say what he has prepared in advance (for the selection of sentences for outgoing personal calls, see calls/persona/CallPlanner).
 * The planner only says what to say, and the sound is produced by [CascadeVoiceSession]; the prepared sentences are handed over to the conversation through [bind] for synthesis.
 */
interface TurnPlanner {
    /** Tune it once when the conversation is connected: [prepare] Compose a sentence first; all the sentences that have been prepared and those that will be prepared later are handed over to it. */
    fun bind(prepare: (String) -> Unit)

    /** After the other party has finished speaking, he decides how to respond. Errors are handled by the session as [PlannedTurn.Live]. */
    suspend fun turn(heard: String): PlannedTurn

    /** A paragraph of words we say (opening remarks, selected sentences, supplementary words and thoughtful replies) are recorded in the call record of the planner. */
    fun said(text: String)

    /** At the end of the call, it is adjusted by the party that created it; all subsequent [turn] will be handed over to the model. */
    fun close()
}

sealed interface PlannedTurn {
    /** Silent: The other party just responded or said something that had nothing to do with the call. */
    data object Quiet : PlannedTurn

    /** Just say ready. */
    data class Say(val text: String) : PlannedTurn

    /** Leave it to the model to think; [filler] If it is not empty, add this sentence first. */
    data class Live(val filler: String) : PlannedTurn
}
