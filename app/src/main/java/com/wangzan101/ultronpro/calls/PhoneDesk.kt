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

/** Where the problem was sent: the notification was played (it was also in the session), the session was only entered (the notification could not be sent), and it was not sent anywhere. */
enum class OwnerReach { Notified, InConversation, Unreachable }

/** The channel for asking the owner for instructions on the phone: write into the session to which this call belongs, and send a notification that can be directly replied to. */
interface OwnerAsk {
    /** Send [question] to the owner; when the owner (in conversation or notification) replies, use the original text to adjust [onReply], whichever comes first counts. */
    fun ask(question: String, onReply: (String) -> Unit): OwnerReach

    /** Remove unanswered questions and their notifications; later late replies will no longer be called back. */
    fun cancel()
}

/**
 * Front desk in AI phone: The other end of the phone is a third party, so it only has one tool [DeskTools.ASK_OWNER] (ask the owner),
 * No tasks, supplements, cancellations, or query-type tools; no user front-office tools are here without unsupported and no user-office implementer.
 *
 * The master's response and the status of the mission are given to the model, which is reproduced and never given to the other:
 * - Use [cue] for reply (a prompt, the model continues to speak after reading it); resend if it is not spoken (interrupted); keep it if it is not spoken twice, and the model will get it as the result the next time it asks for instructions.
 * - The protocol cannot accept the prompt ([canCue] is false): the reply will be kept, and the request result and prompt word clearly indicate that the reply will not arrive by itself, and you have to ask for instructions again to get it;
 * If there is no reply when asking for instructions again, it is still_waiting (not considered busy). Those that have not been picked up when hanging up will be handed over to [unrelayed] and recorded in the call record.
 * - Status: Each round of a standard call is used as a trailing note ([Companion.background]); prompt words are written at the beginning of a real-time call, and then [context] is used as the background push.
 *   I can't push it, I can't just carry it in the results.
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
                // When you can't get a hint, you'll be asked to answer the question: not yet, not too busy
                return if (canCue) result("busy", "Still waiting for the owner. Ask the caller to hold on a moment, or offer to get back to them.")
                else result("still_waiting", "No answer from the owner yet. Ask the caller to hold on a moment, or offer to get back to them; " +
                    "call ask_owner again a little later to collect the answer.")
            }
            pending = true
        }
        // Reply to the question: no more once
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

    /** How to get the reply: If the prompt can be received, it will be sent as a reminder; if it cannot be received, the model must ask for instructions again. */
    private fun collectHint() = if (canCue) "The owner's answer will reach you as a note; relay it in your own words."
    else "The owner's answer will NOT arrive by itself: call ask_owner again to collect it when the caller is waiting " +
        "or after a short while, then relay it in your own words."

    /** The current status of the task to which this call belongs, in one sentence; null when there is no task to which it belongs. */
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

    /** End of call: Cancel pending questions and notifications, late replies will no longer be forwarded; replies that have not yet been handed over to the model will be recorded in the call record. */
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
        // The protocol does not hint in: re-issuing is useless and left to the next request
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
        /** The beginning of the tip: Tell the model that it's not what the other side says, and don't read it. */
        const val CUE_MARK = "[ULTRON-PRO hints to you, not the other one. Don't read it.] "
        const val CUE_MARK_EN = "[ULTRON-PRO hint for you, not spoken by the other party; do not read verbatim] "
        const val OWNER_TASK_PREFIX = "This phone call is for the following tasks:"
        const val OWNER_TASK_PREFIX_EN = "Call task status: "
        const val MAX_QUESTION_CHARS = 300

        private fun isChinese(languageTag: String?): Boolean =
            languageTag == null || CallPolicy.isChineseLanguage(languageTag)

        fun cueMarkFor(languageTag: String? = null): String =
            if (isChinese(languageTag)) CUE_MARK else CUE_MARK_EN

        /** The owner replies to the prompt given to the model. */
        fun replyCue(reply: String, languageTag: String? = null): String =
            if (isChinese(languageTag)) CUE_MARK + "The master answered your request:" + reply + "\"I'm not sure if I'm going to be able to get a chance to get a chance to get a chance to get a chance to get a chance to get a chance to get a better chance.\""
            else CUE_MARK_EN + "The owner replied to your question: \"" + reply + "\". Relay this briefly in your own words."

        /** Trailing notes for standard calls: Get the current state of [owner] before each model adjustment, without entering the system prompt (keep the cache prefix). */
        fun background(owner: StateFlow<TaskState>, languageTag: String? = null): DeskBackground =
            DeskBackground { renderOwnerTask(owner.value, languageTag) }

        fun renderOwnerTask(state: TaskState?, languageTag: String? = null): String? = state?.let {
            if (isChinese(languageTag)) {
                OWNER_TASK_PREFIX + when (deskPhaseOf(it)) {
                    DeskTaskPhase.Running -> "Ongoing"
                    DeskTaskPhase.Queued -> "Line up"
                    DeskTaskPhase.NeedsYou -> "Wait for the master to take care of it"
                    DeskTaskPhase.Done -> "Completed"
                    DeskTaskPhase.Failed -> "It didn't work out"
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
         * Phone system prompts: The existing phone prompt ([phonePrompt], including call rules and this task) is at the front, and the front desk instructions are at the back.
         * [openingOwnerTask] is only given in real-time calls (task status when opening); the status of standard calls is appended with annotations, and the prompts keep the bytes unchanged.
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
                    append(task?.let { "Objectives:" + it.goal } ?: "The current telephone call did not address specific targets.")
                    task?.questions?.takeIf { it.isNotEmpty() }?.let { append("\n must ask:").append(it.joinToString("；")) }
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

        private const val POLICY = "Depending on the rules of call and authorized boundaries above; in case of conflict with above."
        private const val POLICY_EN = "Follow the call rules and authorization boundaries above; if anything conflicts, apply the stricter rule."

        /**
         * The call will give the hint to the model, which will continue: a standard call (the round of model history) and a real-time protocol (plus a reply to the system text) that will add to the system text item;
         * The text that the duplex conversation protocol can give to the model can only be read in the speech_text_buffer, but not the text. Be consistent with sendCue of each session.
         */
        fun canCue(standard: Boolean, protocol: CallVoiceProtocol): Boolean = standard || protocol == CallVoiceProtocol.OPENAI_REALTIME

        /** Calls that can receive prompts: the reply will be sent by itself. */
        const val RELAY_BY_CUE = "The owner's reply will be sent to you with a hint starting with \"(ULTRON-PRO hints...\"): Tell each other in your own words, not to take the hint."
        const val RELAY_BY_CUE_EN = "The owner's reply will arrive as a hint starting with \"[ULTRON-PRO hint for you...]\"; relay it in your own words without reading the hint verbatim."

        /** Unable to receive the prompt call: the reply will not arrive by itself, and you have to ask for instructions again to get it. */
        const val RELAY_BY_ASKING = "The owner ' s reply will not be sent to you: after the instructions, the other party is waiting or later, calling the owner again to get them;" +
            "If the result is owner_replied, tell the other party in your own words. If the result is still_waiting, please ask the other party to wait or reply later. "
        const val RELAY_BY_ASKING_EN = "The owner's reply will not arrive automatically: after asking, if the other party is waiting or after a brief pause, call ask_owner again to collect it; if the status is owner_replied, relay it in your own words, and if it is still_waiting, ask them to hold or offer to follow up later."
    }
}
