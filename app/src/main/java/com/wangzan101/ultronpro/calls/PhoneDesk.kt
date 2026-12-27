package com.wangzan101.ultronpro.calls

import com.wangzan101.ultronpro.core.agent.TaskState
import com.wangzan101.ultronpro.core.frontdesk.DeskBackground
import com.wangzan101.ultronpro.core.frontdesk.DeskPrompt
import com.wangzan101.ultronpro.core.frontdesk.DeskTaskPhase
import com.wangzan101.ultronpro.core.frontdesk.DeskTools
import com.wangzan101.ultronpro.core.frontdesk.deskPhaseOf
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** The problem is where it was sent: the notification popped up (it was also in the session), it only entered the session (the notification could not be sent), and it was not sent anywhere. */
enum class OwnerReach { Notified, InConversation, Unreachable }

/** Channel for requesting instructions from the owner on the phone: write into the session to which this call belongs, and send a notification that can be directly replied to. */
interface OwnerAsk {
    /** Send [question] to the owner; when the owner (in conversation or notification) replies, use the original text as [onReply], whichever comes first counts. */
    fun ask(question: String, onReply: (String) -> Unit): OwnerReach

    /** Remove unanswered questions and their notifications; later late replies will not be called back. */
    fun cancel()
}

/**
 * The front desk in the AI phone: The other end of the phone is a third party, so it only has one tool [DeskTools.ASK_OWNER] (ask the owner),
 * There is no dispatch, addition, cancellation, and no query tools; the user's front-end tool name is all unsupported here, and will never use the user's front-end executor.
 *
 * The owner's reply and the status of the task are only given to the model and relayed by it, and will never be read to the other party as they are:
 * - Reply with [cue] (a prompt, the model continues to speak after reading it); resend if it is not spoken (interrupted); keep it if it is not spoken twice, and the model will get it as the result the next time it asks for instructions.
 * - The protocol cannot receive prompts ([canCue] is false): the reply will always be kept, and the request result and prompt word clearly indicate that the reply will not arrive by itself, and you have to ask for instructions again to get it;
 * If there is no reply when asking for instructions again, it is still_waiting (not considered busy). Those that have not been picked up when hanging up will be handed over to [unrelayed] and recorded in the call record.
 * - Status: Each round of a standard call is used as a trailing note ([Companion.background]); prompt words are written at the beginning of a real-time call, and then [context] is used as a background push.
 * If you can't push it, just keep it in the request result.
 */
class PhoneDesk(
    private val ownerTask: () -> StateFlow<TaskState>?,
    private val ask: OwnerAsk,
    private val cue: (text: String, ended: (spoken: Boolean) -> Unit) -> Boolean = { _, _ -> false },
    private val context: (text: String) -> Boolean = { false },
    /** Whether the protocol of this call can receive prompts ([cue]); if not, the reply will not arrive by itself, and the model will ask for instructions again. See [canCue]. */
    private val canCue: Boolean = true,
    private val languageTag: String? = null,
    private val unrelayed: (reply: String) -> Unit = {},
) {
    private val lock = Any()
    private var pending = false
    private var closed = false
    /** The owner has replied but has not yet been able to hand over the model. */
    private var held: String? = null
    private val ended = CompletableDeferred<Unit>()

    suspend fun execute(name: String, args: JsonObject): JsonObject {
        if (name != DeskTools.ASK_OWNER) return status("unsupported")
        val question = (args["question"] as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim()
            ?.take(MAX_QUESTION_CHARS)
        if (question.isNullOrEmpty()) return status("invalid_arguments")
        synchronized(lock) {
            if (closed) return unavailable()
            held?.let { reply ->
                held = null
                return result("owner_replied", "The owner has answered. Relay it to the caller in your own words; never read it out verbatim.") {
                    put("reply", reply)
                }
            }
            if (pending) {
                // When you can't accept the reminder, you ask for instructions again just to get the reply: If you haven't replied yet, it's not considered busy.
                return if (canCue) result("busy", "Still waiting for the owner. Ask the caller to hold on a moment, or offer to get back to them.")
                else result("still_waiting", "No answer from the owner yet. Ask the caller to hold on a moment, or offer to get back to them; " +
                    "call ask_owner again a little later to collect the answer.")
            }
            pending = true
        }
        // Only recognize the reply to this question: once you reply once, you will not receive it again.
        var answered = false
        val reach = ask.ask(question) { reply ->
            val relay = synchronized(lock) {
                if (closed || answered) return@synchronized false
                answered = true
                pending = false
                true
            }
            if (relay && reply.isNotBlank()) relay(reply.trim(), attemptsLeft = 2)
        }
        return when (reach) {
            OwnerReach.Unreachable -> {
                synchronized(lock) { pending = false }
                unavailable()
            }
            OwnerReach.Notified -> result("asked", "Tell the caller you are checking and will reply shortly. " + collectHint())
            OwnerReach.InConversation -> result("asked", "The owner may not see this right away. Tell the caller you have " +
                "passed the question on; if no answer comes during this call, say the owner will get back to them. " + collectHint())
        }
    }

    /** How to get the reply: If the prompt can be received, it will be sent as a reminder; if it cannot be received, the model must ask for instructions to get it. */
    private fun collectHint() = if (canCue) "The owner's answer will reach you as a note; relay it in your own words."
    else "The owner's answer will NOT arrive by itself: call ask_owner again to collect it when the caller is waiting " +
        "or after a short while, then relay it in your own words."

    /** The current status of the task to which this call belongs, in a word; it is null when there is no task to which it belongs. */
    fun ownerTaskLine(): String? = renderOwnerTask(ownerTask()?.value, languageTag)

    /**
     * Real-time call: The opening status has been written into the prompt word. After the status changes (doing → completing this level of change, not every step), it will be used as a background to push a sentence, and the model will not be allowed to speak for this.
     * Wait until [close] before returning.
     */
    suspend fun pushOwnerTaskChanges() {
        val flow = ownerTask() ?: return
        val cueMark = cueMarkFor(languageTag)
        coroutineScope {
            val watcher = launch {
                flow.map { renderOwnerTask(it, languageTag) }.distinctUntilChanged().drop(1).collect { line ->
                    if (line != null && !isClosed()) context(cueMark + line)
                }
            }
            ended.await()
            watcher.cancel()
        }
    }

    /** End of call: Cancel pending questions and notifications, late replies will no longer be forwarded; replies that have not yet been delivered to the model will be recorded in the call record. */
    fun close() {
        val left = synchronized(lock) {
            if (closed) return
            closed = true
            pending = false
            held.also { held = null }
        }
        ask.cancel()
        ended.complete(Unit)
        left?.let(unrelayed)
    }

    private fun isClosed() = synchronized(lock) { closed }

    private fun relay(reply: String, attemptsLeft: Int) {
        if (attemptsLeft <= 0) return hold(reply)
        if (isClosed()) return unrelayed(reply)
        if (!canCue) return hold(reply)
        val accepted = cue(replyCue(reply, languageTag)) { spoken -> if (!spoken) relay(reply, attemptsLeft - 1) }
        // The protocol does not prompt for input: it is useless to resend it, just leave it to the next request.
        if (!accepted) hold(reply)
    }

    private fun hold(reply: String) {
        val stored = synchronized(lock) {
            if (closed) false else { held = reply; true }
        }
        if (!stored) unrelayed(reply)
    }

    private fun status(value: String) = buildJsonObject { put("status", value) }

    private fun result(status: String, next: String, extra: JsonObjectBuilder.() -> Unit = {}) = buildJsonObject {
        put("status", status)
        extra()
        put("next", next)
        ownerTaskLine()?.let { put("owner_task", it) }
    }

    private fun unavailable() = result("unavailable",
        "The owner can't be reached right now. Don't commit to anything; offer to get back to the caller later.")

    companion object {
        /** The beginning of the prompt: Tell the model that this is not what the other person said, and don't read it. */
        const val CUE_MARK = "[The tips ULTRON-PRO gives you are not what the other party said, so don’t take them seriously] "
        const val CUE_MARK_EN = "[ULTRON-PRO hint for you, not spoken by the other party; do not read verbatim] "
        const val OWNER_TASK_PREFIX = "The task this call belongs to:"
        const val OWNER_TASK_PREFIX_EN = "Call task status: "
        const val MAX_QUESTION_CHARS = 300

        private fun isChinese(languageTag: String?): Boolean =
            languageTag == null || CallPolicy.isChineseLanguage(languageTag)

        fun cueMarkFor(languageTag: String? = null): String =
            if (isChinese(languageTag)) CUE_MARK else CUE_MARK_EN

        /** The master replies to the prompt given to the model. */
        fun replyCue(reply: String, languageTag: String? = null): String =
            if (isChinese(languageTag)) CUE_MARK + "The master replied to your request just now: \"" + reply + "”. Tell the person briefly in your own words."
            else CUE_MARK_EN + "The owner replied to your question: \"" + reply + "\". Relay this briefly in your own words."

        /** Trailing notes for standard calls: Get the current state of [owner] before each model adjustment, without entering the system prompt (keep the cache prefix). */
        fun background(owner: StateFlow<TaskState>, languageTag: String? = null): DeskBackground =
            DeskBackground { renderOwnerTask(owner.value, languageTag) }

        fun renderOwnerTask(state: TaskState?, languageTag: String? = null): String? = state?.let {
            if (isChinese(languageTag)) {
                OWNER_TASK_PREFIX + when (deskPhaseOf(it)) {
                    DeskTaskPhase.Running -> "In progress"
                    DeskTaskPhase.Queued -> "Queuing"
                    DeskTaskPhase.NeedsYou -> "Waiting for the owner to handle"
                    DeskTaskPhase.Done -> "Completed"
                    DeskTaskPhase.Failed -> "Not done"
                    DeskTaskPhase.Cancelled -> "Canceled"
                }
            } else {
                OWNER_TASK_PREFIX_EN + when (deskPhaseOf(it)) {
                    DeskTaskPhase.Running -> "Running"
                    DeskTaskPhase.Queued -> "Queued"
                    DeskTaskPhase.NeedsYou -> "Waiting for owner"
                    DeskTaskPhase.Done -> "Completed"
                    DeskTaskPhase.Failed -> "Failed"
                    DeskTaskPhase.Cancelled -> "Cancelled"
                }
            }
        }

        /**
         * System prompts for phone calls: The existing phone prompts ([phonePrompt], including call rules and this task) are at the front, and the front desk instructions are at the back.
         * [openingOwnerTask] is only given in real-time calls (task status at the beginning); the status of standard calls is appended with annotations, indicating that the bytes remain unchanged.
         */
        fun systemPrompt(
            phonePrompt: String,
            task: CallTaskBrief?,
            openingOwnerTask: String?,
            canCue: Boolean = true,
            languageTag: String? = null,
        ): String {
            val chinese = isChinese(languageTag)
            val brief = buildString {
                if (chinese) {
                    append(task?.let { "Goal:" + it.goal } ?: "The call did not specify specific goals.")
                    task?.questions?.takeIf { it.isNotEmpty() }?.let { append("\nRequired questions:").append(it.joinToString("；")) }
                    openingOwnerTask?.let { append('\n').append(it) }
                    append('\n').append(if (canCue) RELAY_BY_CUE else RELAY_BY_ASKING)
                } else {
                    append(task?.let { "Goal: " + it.goal } ?: "No specific goal was provided for this call.")
                    task?.questions?.takeIf { it.isNotEmpty() }?.let { append("\nQuestions to ask: ").append(it.joinToString("; ")) }
                    openingOwnerTask?.let { append('\n').append(it) }
                    append('\n').append(if (canCue) RELAY_BY_CUE_EN else RELAY_BY_ASKING_EN)
                }
            }
            return phonePrompt + "\n\n" + DeskPrompt.phone(brief, if (chinese) POLICY else POLICY_EN)
        }

        private const val POLICY = "The call rules and authorization boundaries above shall prevail; any conflict with the above shall apply strictly."
        private const val POLICY_EN = "Follow the call rules and authorization boundaries above; if anything conflicts, apply the stricter rule."

        /**
         * Can this call give the prompt to the model and let it continue: standard call (recorded in the model's history) and real-time protocol that can add system text items (add an item and then ask it to reply);
         * The only text that the duplex conversation protocol can give to the model is the speech_text_buffer, not the speech_text_buffer. Be consistent with sendCue of each session.
         */
        fun canCue(standard: Boolean, protocol: CallVoiceProtocol): Boolean = standard || protocol == CallVoiceProtocol.OPENAI_REALTIME

        /** For calls that can receive reminders: the reply will be sent by itself. */
        const val RELAY_BY_CUE = "The owner's reply will be sent to you with a prompt starting with \"[ULTRON-PRO gives you a tip...]\": tell the other party in your own words, do not read the prompts."
        const val RELAY_BY_CUE_EN = "The owner's reply will arrive as a hint starting with \"[ULTRON-PRO hint for you...]\"; relay it in your own words without reading the hint verbatim."

        /** Unable to receive the prompt call: the reply will not arrive by itself, and you have to ask for instructions again to get it. */
        const val RELAY_BY_ASKING = "The master's reply will not be sent to you by itself: after requesting instructions, the other party will wait or after a while, call the master again to ask for instructions;" +
            "If the result is owner_replied, tell the other party in your own words. If the result is still_waiting, ask the other party to wait or reply later."
        const val RELAY_BY_ASKING_EN = "The owner's reply will not arrive automatically: after asking, if the other party is waiting or after a brief pause, call ask_owner again to collect it; if the status is owner_replied, relay it in your own words, and if it is still_waiting, ask them to hold or offer to follow up later."
    }
}
