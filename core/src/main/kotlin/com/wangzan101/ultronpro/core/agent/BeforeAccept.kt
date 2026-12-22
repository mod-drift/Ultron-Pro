package com.wangzan101.ultronpro.core.agent

/**
 * The moment before a reply without a call is accepted as the final answer (the seam): The outside can also insert a sentence here, such as another message from the user while the task is in progress.
 * [Accept] accept as usual (check again); [Continue] do not accept, give [note] to the model as a reminder, and continue the task.
 */
sealed interface BeforeAccept {
    data object Accept : BeforeAccept
    data class Continue(val note: String) : BeforeAccept
}
