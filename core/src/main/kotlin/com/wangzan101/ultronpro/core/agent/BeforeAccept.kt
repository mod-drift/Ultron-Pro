package com.wangzan101.ultronpro.core.agent

/**
 * A reply without an invocation is accepted as the final answer at the moment (seam): the external can also insert a sentence here, such as a message sent again by the user while the task is in progress.
 * [Accept] Accepted as usual (then verified); [Continue] is not accepted; instead, [note] is given to the model as a reminder, and the task continues.
 */
sealed interface BeforeAccept {
    data object Accept : BeforeAccept
    data class Continue(val note: String) : BeforeAccept
}
