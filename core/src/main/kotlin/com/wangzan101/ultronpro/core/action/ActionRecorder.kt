package com.wangzan101.ultronpro.core.action

import com.wangzan101.ultronpro.core.run.record.StepTiming
import com.wangzan101.ultronpro.core.safety.gate.Irreversible
import com.wangzan101.ultronpro.core.run.record.Redactor
import com.wangzan101.ultronpro.core.run.record.RunEvent
import com.wangzan101.ultronpro.core.run.record.RunSink
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import com.wangzan101.ultronpro.core.tool.Verb

/**
 * Operation records: tool results, confirmation levels, screens. Screenshot numbers are uniformly sent here (looping saved images can also be numbered from here).
 * Recording failures do not affect the task. [saveScreen] When null, the step-by-step screen is not saved (the number is not issued).
 */
class ActionRecorder(
    private val sink: RunSink,
    private val clock: () -> Long = System::currentTimeMillis,
    private val saveScreen: ((Int, ByteArray) -> Unit)? = null,
) {
    private var shots = 0

    val savesScreens: Boolean get() = saveScreen != null

    fun now(): Long = clock()

    fun nextShot(): Int = ++shots

    fun event(e: RunEvent) {
        try {
            sink.event(e)
        } catch (x: CancellationException) {
            throw x
        } catch (x: Throwable) {
            // Recording failures do not affect the task
        }
    }

    fun confirmation(hit: Irreversible, decision: String) =
        event(RunEvent.Confirmation(clock(), hit.action.name, RunEvent.clip(Redactor.text(hit.matched)), null, null, decision))

    /**
     * The most recent action where you changed the status (changing things on the interface, externally, irreversible, or writing operations in the sandbox; Failing but not mentioning the interface changes does not count) The location of the evidence ledger before executing it;
     * If not reread afterwards, please verify the answer separately before submitting it (see AnswerReview). There is no such action as null.
     */
    var lastChangeMark: Int? = null
        private set

    fun noteChange(ledgerMark: Int) { lastChangeMark = ledgerMark }

    /** This task allows several external or irreversible actions (send, submit, place order, delete, ......); Answer: Before handing it over, decide whether to verify the model based on this. */
    var outwardActs = 0
        private set

    fun approval(origin: Origin, tool: String, hit: Irreversible, risk: Risk, decision: String) {
        if (decision == "allowed" && risk.level.outward) outwardActs++
        event(RunEvent.Approval(clock(), origin.step, origin.policy.source, tool, hit.action.name, RunEvent.clip(Redactor.text(hit.matched)),
            risk.level.name, risk.payment, decision))
    }

    /** The result of a single call; [content] is the copy handed to the model (or caller), and [extra] is the field that only enters the run record. */
    fun result(
        step: Int, tool: String, verb: Verb?, content: JsonObject, extra: JsonObject, changed: Boolean?, shotId: Int?, durationMs: Long,
        source: String, callId: String, waitMs: Long = 0, timing: StepTiming? = null,
    ) {
        // The user's response might be a verification code or something similar, not entering the runtime
        val shown = if (verb == Verb.AskUser && content.containsKey("answer")) JsonObject(content + ("answer" to JsonPrimitive(HIDDEN_ANSWER))) else content
        val recorded = Redactor.result(verb, shown).let { if (extra.isEmpty()) it else JsonObject(it + extra) }
        event(RunEvent.ToolResult(clock(), step, tool, RunEvent.clipResult(Redactor.text(recorded.toString())), changed, shotId, durationMs,
            waitMs = waitMs, source = source, callId = callId, timing = timing?.takeIf { it.any }))
    }

    /** Save a sub-step screenshot on the spot and return the screenshot number; Null when no screen is saved. */
    fun saveFrame(png: ByteArray): Int? {
        val save = saveScreen ?: return null
        val id = nextShot()
        try {
            save(id, png)
        } catch (x: CancellationException) {
            throw x
        } catch (x: Throwable) {
            // Same as above
        }
        return id
    }

    private companion object {
        const val HIDDEN_ANSWER = "(User answers, not recorded)"
    }
}
