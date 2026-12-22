package com.wangzan101.ultronpro.task

import com.wangzan101.ultronpro.DeviceTaskState
import com.wangzan101.ultronpro.core.model.Capabilities
import com.wangzan101.ultronpro.core.model.ChatModel
import com.wangzan101.ultronpro.core.model.Message
import com.wangzan101.ultronpro.core.model.ModelReply
import com.wangzan101.ultronpro.core.model.Part
import com.wangzan101.ultronpro.core.model.StopReason
import com.wangzan101.ultronpro.core.model.ToolSpec
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicInteger

/** Script model for real machine testing: complete is reported first (how many times, history of receipt), and then waits for the test to feed the next tool call. */
class ScriptedModel : ChatModel {
    class Call(val number: Int, val messages: List<Message>)

    // Window is sufficient: the task flow is measured here, and the ad hoc compression is done; the tool description when 64K is added to the screen will cross the compression trigger and even the latest screen is removed
    override val capabilities = Capabilities(toolCalls = true, vision = false, contextTokens = 128_000, reasoning = false)
    private val calls = Channel<Call>(Channel.UNLIMITED)
    private val replies = Channel<List<Part>>(Channel.UNLIMITED)
    private val n = AtomicInteger()
    /** The number of pre-completion verification requests received. */
    val verifierRequests = AtomicInteger()
    /** The number of requests to write the explanation after stopping; return [stopSummary] (default is blank, the explanation is written directly according to the record), it does not occupy the script and does not count. */
    val summaryRequests = AtomicInteger()
    @Volatile var stopSummary: String = ""
    /** Fixed answer for verification; default passed. */
    @Volatile var verdict: String = PASS
    /**
     * The task that was initiated from the interface when proposing the first tool for call was asked whether the model "the user is discussing, reading or operating" and whether it is the model without lightweight.
     * The default fixed answer is ACT (the test scripts are all operational tasks), which does not occupy the script and does not count; when other judgments are to be tested, change it to READ / DISCUSS,
     * When set to null, this question needs to be tested like other calls.
     */
    @Volatile var intent: String? = "ACT"

    override suspend fun complete(system: String, messages: List<Message>, tools: List<ToolSpec>): ModelReply {
        // The script is not available for one separate question from the background (heading, representation, intention, verification, interpretation, mission stage ...)
        if (!SideCalls.isMain(system)) {
            fun text(t: String) = ModelReply(listOf(Part.Text(t)), StopReason.EndTurn, null)
            when {
                SideCalls.isRole(system, "verifier") -> { verifierRequests.incrementAndGet(); return text(verdict) }
                SideCalls.isRole(system, "stop_summary") -> { summaryRequests.incrementAndGet(); return text(stopSummary) }
                // Set intent to null and leave the question of intent to the test.
                SideCalls.isRole(system, "intent_gate") -> intent?.let { return text(it) }
                else -> return text(SideCalls.reply(system))
            }
        }
        calls.send(Call(n.incrementAndGet(), messages))
        val parts = replies.receive()
        return ModelReply(parts, if (parts.any { it is Part.ToolCall }) StopReason.ToolUse else StopReason.EndTurn, null)
    }

    /** [say] is what the model said incidentally at this step (displayed below the step on the interface). */
    fun feed(name: String, args: String = "{}", say: String? = null) =
        replies.trySend(listOfNotNull(say?.let { Part.Text(it) }, Part.ToolCall("c${n.get()}", name, args)))

    /** Reply without call: The final answer is handed over to the user, and the task ends (it will be returned once if the check does not match). */
    fun answer(text: String) = replies.trySend(listOf(Part.Text(text)))

    companion object {
        const val PASS = """"checks": ["criterion": "The result is to be shown on screen" , "status" , "quote" , "quote" , "verdict" : "pass" , "reason" : "Script" }"""
        const val CANNOT_VERIFY = """{"checks":["criterion": "The result is on screen" , "status": "unknown", "quote": null" , "verdict": "cannot_verify", "reason": "Script: No result" }"""
    }

    fun awaitCall(): Call = runBlocking {
        withTimeoutOrNull(30_000) { calls.receive() } ?: error("model not called; task state ${DeviceTaskState.state.value}")
    }
}
