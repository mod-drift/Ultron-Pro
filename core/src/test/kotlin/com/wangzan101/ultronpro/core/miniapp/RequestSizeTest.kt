package com.wangzan101.ultronpro.core.miniapp

import com.wangzan101.ultronpro.core.agent.AgentLoop
import com.wangzan101.ultronpro.core.agent.ContextBuilder
import com.wangzan101.ultronpro.core.assembly.toolDispatcher
import com.wangzan101.ultronpro.core.model.Capabilities
import com.wangzan101.ultronpro.core.model.ChatModel
import com.wangzan101.ultronpro.core.model.Message
import com.wangzan101.ultronpro.core.model.ModelReply
import com.wangzan101.ultronpro.core.model.TokenEstimate
import com.wangzan101.ultronpro.core.model.ToolSpec
import com.wangzan101.ultronpro.core.prompt.Prompts
import com.wangzan101.ultronpro.core.run.RunId
import com.wangzan101.ultronpro.core.run.RunOrigin
import com.wangzan101.ultronpro.core.run.RunProvenance
import com.wangzan101.ultronpro.core.run.RunSpec
import com.wangzan101.ultronpro.core.screen.vision.LocScreen
import com.wangzan101.ultronpro.core.testing.answerReply
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.ZoneOffset

/**
 * Design Draft §17: When there are no mini-applications and there are 30 mini-applications, the difference in request size for the same task unrelated to the mini-application shall not exceed the entry description plus 600 tokens.
 * The real request is assembled (the system prompts, messages, and tool definitions given to the model at the beginning of AgentLoop), except that the model is replaced with a fake model that records the request.
 */
class RequestSizeTest {
    @get:Rule val tmp = TemporaryFolder()

    private val store by lazy { MiniAppStore(tmp.root.resolve("miniapps"), JdbcOpener, { 1_800_000_000_000L }) }
    private val port by lazy { LocalMiniAppPort(store, MiniAppSaver(store, { _, _ -> emptyList() }, ZoneOffset.UTC), NoHost, ZoneOffset.UTC) }

    @After fun closeAll() = store.list().forEach { store.delete(it.id) }

    private object NoHost : MiniAppHost {
        override fun scriptsAvailable() = false
        override suspend fun askUltronPro(appId: String, goal: String) = error("not used")
        override suspend fun ai(appId: String, prompt: String) = error("not used")
        override suspend fun script(appId: String, file: File, input: String) = error("not used")
    }

    /** Note down the fake model requested at the beginning. */
    private class Recorder : ChatModel {
        override val capabilities = Capabilities(toolCalls = true, vision = false, contextTokens = 128_000, reasoning = false)
        var tokens = 0
        override suspend fun complete(system: String, messages: List<Message>, tools: List<ToolSpec>): ModelReply {
            if (tokens == 0) tokens = TokenEstimate.of(system) + TokenEstimate.of(messages) +
                tools.sumOf { TokenEstimate.of(it.name) + TokenEstimate.of(it.description) + TokenEstimate.of(it.parametersJsonSchema) }
            return answerReply("Okay")
        }
    }

    private val task = "Set an alarm clock for 9"

    /** The size of a request for the start of a task where the user is present; [withMiniApps] installs small application tools and gives the start index (the same ContextBuilder.miniAppIndex as MiniApps.index in the App). */
    private fun requestTokens(withMiniApps: Boolean): Int = runBlocking {
        val spec = RunSpec(RunId("r1"), task, "conv-1", provenance = RunProvenance(RunOrigin.Ui))
        val d = if (withMiniApps) toolDispatcher(LocScreen(), runSpec = spec, miniapps = port) else toolDispatcher(LocScreen(), runSpec = spec)
        val index = if (withMiniApps) ContextBuilder.miniAppIndex(port.list(), task, store.clock()) else null
        val model = Recorder()
        AgentLoop(model, d, "B", miniapps = index).run(task)
        model.tokens
    }

    private val samples = listOf(
        MiniAppSamples.LEDGER_JSON to MiniAppSamples.LEDGER_HTML,
        MiniAppSamples.PRICE_WATCH_JSON to MiniAppSamples.PRICE_WATCH_HTML,
        MiniAppSamples.PARCEL_JSON to MiniAppSamples.PARCEL_HTML,
    )

    /** Three templates are installed in turn [n], with different names. */
    private fun install(n: Int) = repeat(n) { i ->
        val (json, html) = samples[i % samples.size]
        val m = parseManifest(json).getOrThrow().let { it.copy(name = "${it.name} ${i + 1}") }
        store.create(m, mapOf(m.ui to html.toByteArray()), AppOrigin.Own, null)
    }

    @Test fun thirtyAppsCostAtMostTheEntryNotePlus600() {
        val off = requestTokens(withMiniApps = false)
        val none = requestTokens(withMiniApps = true)
        install(30)
        assertEquals(30, store.list().size)
        val thirty = requestTokens(withMiniApps = true)
        // Entry: There are more when the small application is opened and there is no one than when it is not opened. Measured down to about 210 =
        // miniapp_open 3 + Short description of prompts/entries/miniapp_open.md 60 + Parameters (id, file and shared reason) row for 107 + Capabilities Group
        // Parameters and grouping lines are the structural costs of every entry tool. "Stocks of token" are short notes
        val entry = none - off
        println("request tokens: off=$off, 0 apps=$none (entry $entry), 30 apps=$thirty (index ${thirty - none})")
        assertTrue("entry $entry", entry in 1..ENTRY_CEILING)
        assertTrue("30 apps add ${thirty - none} over 0 apps", thirty - none <= MiniAppIndex.BUDGET_TOKENS)
        assertTrue("30 apps vs off: ${thirty - off}", thirty - off <= ENTRY_CEILING + MiniAppIndex.BUDGET_TOKENS)
    }

    /** The short description of the entrance tool is the "Downsus of the §10.1" "Downsy token" of the design, which is the same level of access to mobile phones, web pages, sandboxes. */
    @Test fun entryNoteStaysInTheTensOfTokens() {
        val note = TokenEstimate.of(Prompts.entry("miniapp_open"))
        assertTrue("entry note $note", note in 1..ENTRY_NOTE_CEILING)
    }

    private companion object {
        /** The upper limit of the entire entry tool (name, short description, parameters, grouping lines): measure about 210, leaving a little margin; the short description will exceed the full text (about 180 more). */
        const val ENTRY_CEILING = 250
        const val ENTRY_NOTE_CEILING = 100
    }
}
