package com.wangzan101.ultronpro.voicecall

import com.wangzan101.ultronpro.calls.CallRealtimeSession
import com.wangzan101.ultronpro.calls.VolcRealtimeProtocol
import com.wangzan101.ultronpro.core.frontdesk.DeskReport
import com.wangzan101.ultronpro.core.frontdesk.DeskSurface
import com.wangzan101.ultronpro.core.frontdesk.DeskToolExecutor
import com.wangzan101.ultronpro.core.frontdesk.DeskTools
import com.wangzan101.ultronpro.core.frontdesk.FrontDesk
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.takeWhile
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * A layer between in-app voice calls and the frontend:
 * - The front-end tool for model adjustment during the call is handed over to [executor], and the results will be returned immediately when the order is dispatched. The task is run in the background and does not wait for the call;
 * - Press [copy] to turn the report at the front desk into a sentence, and give it to the current call session [session] to be said after the current sentence; when the session is no longer there, return false.
 * If interrupted by an interruption, it will be canceled. Both methods are transferred from the front desk to the sink (writing back to the session and sending notifications). If spoken, hand it to [onSpoken] (for the echo window).
 *
 * The user's interruption only interrupts what is being said in the call and does not touch background tasks.
 */
class VoiceDeskBridge(
    private val desk: FrontDesk,
    private val executor: DeskToolExecutor,
    private val session: () -> CallRealtimeSession?,
    private val copy: (DeskReport) -> String,
    private val onSpoken: (String) -> Unit = {},
) : DeskSurface {
    /** Receive it from the front desk; after closing the returned handle, the report is handed over to the sink. */
    fun attach(): AutoCloseable = desk.attach(this)

    /**
     * Follow the call status to connect to the front desk, regardless of whether the call page is hidden or not: continue before it ends; release when failed (report to the chat page or the bottom of the page), the user will try again and then connect again;
     * When it falls to Ended, release it and return, and the chat page will take the front desk back accordingly. Also released when canceled.
     */
    suspend fun attachWhileLive(state: StateFlow<VoiceCallState>) {
        var handle: AutoCloseable? = null
        try {
            state.takeWhile { it !is VoiceCallState.Ended }.collect {
                if (it is VoiceCallState.Failed) {
                    handle?.close()
                    handle = null
                } else if (handle == null) {
                    handle = attach()
                }
            }
        } finally {
            handle?.close()
        }
    }

    /** Performs a tool call and returns the result back to the call session; returns the result itself. */
    suspend fun onFunctionCall(callId: String, name: String, args: JsonObject): JsonObject {
        val result = execute(name, args)
        session()?.sendToolResult(callId, result)
        return result
    }

    /**
     * Execute a front-end tool call. If the user's original words exceed the upper limit of one sentence, they will be directly rejected and will never be truncated (if they are cut, they will no longer be the original words);
     * The remaining fields (note, title, task_id) are truncated according to the upper limit of tool parameters.
     */
    suspend fun execute(name: String, args: JsonObject): JsonObject {
        val words = (args["words"] as? JsonPrimitive)?.content
        if (words != null && words.length > VolcRealtimeProtocol.MAX_UTTERANCE_CHARS) return WORDS_TOO_LONG
        val bounded = JsonObject(
            args.mapValues { (key, value) ->
                if (key == "words" || value !is JsonPrimitive || !value.isString) value
                else JsonPrimitive(value.content.take(VolcRealtimeProtocol.MAX_FUNCTION_ARGUMENT_CHARS))
            },
        )
        return executor.execute(name, bounded)
    }

    /** When the conversation cannot be directly connected to typing, the typed words will be assigned as a task (the title will be the first few words). */
    suspend fun dispatchTyped(text: String): JsonObject = execute(
        DeskTools.DISPATCH,
        buildJsonObject { put("words", text) },
    )

    /**
     * Leave it to the phone and wait until this sentence is finished before returning (the front desk sends them one by one accordingly). I was interrupted mid-sentence, or the call ended before it was my turn to talk.
     * Throw [CancellationException] according to the agreement of the front desk: This article will be handed over to the sink by the front desk to write back to the session, and will not be read a second time.
     */
    override suspend fun deliver(report: DeskReport): Boolean {
        val live = session() ?: return false
        val text = copy(report).ifBlank { return true }
        val end = CompletableDeferred<Boolean>()
        if (!live.sendNotice(text) { end.complete(it) }) return false
        onSpoken(text)
        if (!end.await()) throw CancellationException("notice cut off")
        return true
    }

    private companion object {
        val WORDS_TOO_LONG = buildJsonObject { put("status", "rejected"); put("reason", "words_too_long") }
    }
}
