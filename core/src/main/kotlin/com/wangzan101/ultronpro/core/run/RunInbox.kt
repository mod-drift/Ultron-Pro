package com.wangzan101.ultronpro.core.run

import com.wangzan101.ultronpro.core.miniapp.PageValues
import com.wangzan101.ultronpro.core.action.ConfirmChoice
import com.wangzan101.ultronpro.core.tool.HandBack
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow

/** Only entry entry in running; the user's original word is in unlimited queue and keeps it word for word, stopping the signal from reaching directly. */
class RunInbox {
    data class UserSteer(val messageId: String, val text: String, val currentTaskOnly: Boolean = false)

    internal interface Handler {
        suspend fun answer(text: String, askId: String?): Boolean
        suspend fun confirm(choice: ConfirmChoice, askId: String?): Boolean
        suspend fun handBack(result: HandBack, askId: String?): Boolean
        fun cancel()
    }

    private val lock = Any()
    private val steers = ArrayDeque<UserSteer>()
    @Volatile private var handler: Handler? = null
    @Volatile private var closed = false
    @Volatile private var stopRequested = false
    private var remaining: List<UserSteer> = emptyList()
    /** Each interrupt wakes up the waiting model request (remove it and ask again with this sentence); the executing tool is not affected. */
    internal val redirects = Channel<Unit>(Channel.CONFLATED)
    private val pending = MutableStateFlow(false)
    /** There is an intervention that has not yet been handed to the model: the wait will end early without losing anything if it is removed (see [waitOrSteer]). */
    val signal = SteerSignal(pending)

    internal fun bind(to: Handler) {
        handler = to
        if (stopRequested) to.cancel()
    }

    val wasCancelled: Boolean get() = stopRequested

    fun cancel(): InputReceipt {
        val to = synchronized(lock) {
            if (closed) return InputReceipt.Closed
            stopRequested = true
            handler
        }
        to?.cancel()
        return InputReceipt.Accepted
    }

    /** Remote append only belongs to the current task; it is mutually exclusive with close and cancel. If rejected, it will not be transferred to the next task. */
    fun steerCurrent(messageId: String, text: String): InputReceipt = synchronized(lock) {
        if (closed || stopRequested) InputReceipt.Closed
        else enqueue(UserSteer(messageId, text, currentTaskOnly = true))
    }

    suspend fun send(input: RunInput): InputReceipt = when (input) {
        is RunInput.Steer -> steer(input.messageId, input.text)
        is RunInput.Redirect -> steer(input.messageId, input.text)
        RunInput.Cancel -> cancel()
        is RunInput.Answer -> if (closed) InputReceipt.Closed else
            // The answer is the user's own words (page-painted work is not an answer): remove the tag for the small application page values, see PageValues
            if (handler?.answer(PageValues.plain(input.text), input.askId) == true) InputReceipt.Accepted else InputReceipt.NoPendingInteraction
        is RunInput.Confirm -> if (closed) InputReceipt.Closed else
            if (handler?.confirm(input.choice, input.askId) == true) InputReceipt.Accepted else InputReceipt.NoPendingInteraction
        is RunInput.HandBack -> if (closed) InputReceipt.Closed else
            if (handler?.handBack(input.result, input.askId) == true) InputReceipt.Accepted else InputReceipt.NoPendingInteraction
    }

    fun steer(id: String, text: String): InputReceipt = synchronized(lock) {
        if (closed) InputReceipt.NextTask else enqueue(UserSteer(id, text))
    }

    private fun enqueue(steer: UserSteer): InputReceipt {
        steers += steer
        pending.value = true
        redirects.trySend(Unit)
        return InputReceipt.Accepted
    }

    /** Only withdraw messages that are still in the inbox or inserted on the phone; are mutually exclusive with handing it to the model and closing. ([UserSteer.currentTaskOnly]) added by the computer cannot be withdrawn and is determined by the computer. */
    fun withdrawSteer(id: String): Boolean = synchronized(lock) {
        val i = steers.indexOfFirst { it.messageId == id }
        if (closed || i < 0 || steers[i].currentTaskOnly) return@synchronized false
        steers.removeAt(i)
        pending.value = steers.isNotEmpty()
        if (steers.isEmpty()) while (redirects.tryReceive().isSuccess) Unit
        true
    }

    /** Are there any interruptions that have not yet been handed over to the model; just ignore them (batch execution stops accordingly between sub-steps). */
    fun hasSteers(): Boolean = synchronized(lock) { steers.isNotEmpty() }

    /** Only taken before a model call or after a batch of tools is completed; clear redirect wakeups that are no longer needed. */
    internal fun takeSteers(): List<UserSteer> = synchronized(lock) {
        val out = steers.toList()
        steers.clear()
        pending.value = false
        while (redirects.tryReceive().isSuccess) Unit
        out
    }

    /** After the end, the unconsumed interruptions are handed over to the host as the next task. */
    internal fun close(): List<UserSteer> = synchronized(lock) {
        if (closed) return@synchronized remaining
        closed = true
        handler = null
        redirects.close()
        pending.value = false
        remaining = steers.toList().also { steers.clear() }
        remaining
    }

    /**
     * Called when the answer is to be handed over and the end is completed: there are still interruptions that have not been handed over to the model and will not be closed (return false, the caller will take it with it and continue);
     * If not, close it (return true), and subsequent interruptions will become the next task. Watching and being locked up in the same lock, there is no way to say anything in between.
     */
    internal fun closeUnlessSteered(): Boolean = synchronized(lock) {
        if (steers.isNotEmpty()) return@synchronized false
        close()
        true
    }

    fun nextTaskMessages(): List<UserSteer> = synchronized(lock) { remaining.toList() }

    /** When the host closes or cancels a job that has not yet started, the unconsuming user is given the next task. */
    fun handoffUnconsumed(): List<UserSteer> = synchronized(lock) {
        close()
        remaining.also { remaining = emptyList() }
    }
}
