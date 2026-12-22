package com.wangzan101.ultronpro.voice.cascade

import android.content.ContextWrapper
import com.wangzan101.ultronpro.core.frontdesk.DeskTools
import com.wangzan101.ultronpro.core.frontdesk.LlmBrain
import com.wangzan101.ultronpro.core.frontdesk.ReplyContext
import com.wangzan101.ultronpro.core.model.Capabilities
import com.wangzan101.ultronpro.core.model.ChatModel
import com.wangzan101.ultronpro.core.model.Message
import com.wangzan101.ultronpro.core.model.ModelReply
import com.wangzan101.ultronpro.core.model.Part
import com.wangzan101.ultronpro.core.model.StopReason
import com.wangzan101.ultronpro.core.model.ToolSpec
import com.wangzan101.ultronpro.voice.model.MemoryVoiceCatalogBackend
import com.wangzan101.ultronpro.voice.model.VoiceCatalogStore
import com.wangzan101.ultronpro.voice.model.voiceTestEnvironment
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Test

/** The review of the standard phone reception front desk: "The mouth promised but no work started" asked which model (#1345 later on used lightweight models for chat pages, which were not used here before, but thought models). */
class CascadeEngineJudgeTest {
    private val engine = CascadeEngine(
        ContextWrapper(null),
        voiceTestEnvironment(VoiceCatalogStore(MemoryVoiceCatalogBackend(), migrated = true)),
    )
    private val deskTools = listOf(ToolSpec(DeskTools.DISPATCH, "start work", "{}"))
    private val promise = listOf(Part.Text("Okay, I'll just go open it up and handle it."))
    private val dispatch = listOf(Part.ToolCall("c1", DeskTools.DISPATCH, """"words": "Open it," "title": "Screw it""""))

    // The use of internal phone calls to think about models is only promised, there is no list: the sentence is light; the three rounds of thinking models that are asked (promise, return, dispatch, end of dispatch) are not meant to be judged
    @Test fun promiseWithoutStartingIsJudgedByTheLightModel() = runBlocking {
        val think = Scripted(promise, dispatch, listOf(Part.Text("")))
        val light = Judge("STARTED_NOTHING")
        engine.standardBrain(think, "rules", deskTools, background = null, judge = light, recordRequest = true)
            .reply("Open it and do the above thing", ToolRecorder())
        assertEquals(1, light.asked)
        assertEquals(3, think.seen.size)
        assertEquals(LlmBrain.NOT_STARTED_NOTE, think.seen[1].last().parts.filterIsInstance<Part.Text>().joinToString("") { it.text })
    }

    // No light model: think of the model yourself, as before the change (commitment, dictum, dispatch, end four rounds)
    @Test fun withoutALightModelTheThinkModelJudgesItself() = runBlocking {
        val think = Scripted(promise, listOf(Part.Text("STARTED_NOTHING")), dispatch, listOf(Part.Text("")))
        val ctx = ToolRecorder()
        engine.standardBrain(think, "rules", deskTools, background = null, judge = null, recordRequest = true)
            .reply("Open it and do the above", ctx)
        assertEquals(4, think.seen.size)
        assertEquals(LlmBrain.NOT_STARTED_NOTE, think.seen[2].last().parts.filterIsInstance<Part.Text>().joinToString("") { it.text })
        assertEquals(listOf(DeskTools.DISPATCH), ctx.calls)
    }

    /** Fake model that gives several rounds of responses in sequence (non-streaming); repeat the last round after use. */
    private class Scripted(vararg val replies: List<Part>) : ChatModel {
        override val capabilities = Capabilities(toolCalls = true, vision = false, contextTokens = 8000, reasoning = false)
        val seen = mutableListOf<List<Message>>()
        override suspend fun complete(system: String, messages: List<Message>, tools: List<ToolSpec>): ModelReply {
            seen += messages
            return ModelReply(replies[minOf(seen.size - 1, replies.size - 1)], StopReason.EndTurn, null)
        }
    }

    /** The false model of "promised but not started": took a few questions and returned to the fixed sentence. */
    private class Judge(val verdict: String) : ChatModel {
        override val capabilities = Capabilities(toolCalls = false, vision = false, contextTokens = 8000, reasoning = false)
        var asked = 0
        override suspend fun complete(system: String, messages: List<Message>, tools: List<ToolSpec>): ModelReply {
            asked++
            return ModelReply(listOf(Part.Text(verdict)), StopReason.EndTurn, null)
        }
    }

    private class ToolRecorder : ReplyContext {
        val calls = mutableListOf<String>()
        override suspend fun say(delta: String) {}
        override suspend fun callTool(name: String, arguments: JsonObject): JsonObject {
            calls += name
            return buildJsonObject { put("status", "started"); put("task_id", "t1") }
        }
    }
}
