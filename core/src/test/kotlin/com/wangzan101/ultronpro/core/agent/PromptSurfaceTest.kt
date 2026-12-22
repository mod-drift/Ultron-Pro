package com.wangzan101.ultronpro.core.agent

import com.wangzan101.ultronpro.core.model.TokenEstimate
import com.wangzan101.ultronpro.core.cap.root.RootPort
import com.wangzan101.ultronpro.core.cap.root.RootRun
import com.wangzan101.ultronpro.core.learn.knowledge.GuideCatalog
import com.wangzan101.ultronpro.core.learn.memory.MemoryItem
import com.wangzan101.ultronpro.core.learn.memory.MemoryPersistence
import com.wangzan101.ultronpro.core.learn.memory.MemoryStore
import com.wangzan101.ultronpro.core.learn.memory.UserUtterances
import com.wangzan101.ultronpro.core.model.ModelReply
import com.wangzan101.ultronpro.core.model.Part
import com.wangzan101.ultronpro.core.model.StopReason
import com.wangzan101.ultronpro.core.cap.sandbox.FakeSandbox
import com.wangzan101.ultronpro.core.cap.sandbox.SandboxStatus
import com.wangzan101.ultronpro.core.testing.PromptSurface
import com.wangzan101.ultronpro.core.tool.FakeScreen
import com.wangzan101.ultronpro.core.tool.ToolDispatcher
import com.wangzan101.ultronpro.core.screen.vision.JvmTestImageOps
import com.wangzan101.ultronpro.core.screen.vision.VisionService
import com.wangzan101.ultronpro.core.screen.vision.says
import com.wangzan101.ultronpro.core.cap.web.FakeWebPort
import kotlinx.coroutines.runBlocking
import org.junit.Test
import com.wangzan101.ultronpro.core.assembly.toolDispatcher
import com.wangzan101.ultronpro.core.learn.knowledge.KnowledgeStore

/**
 * All prompt word surfaces that the model can see: complete system prompt words for each ability combination, definition of each tool (name, description, parameter schema),
 * Prompt words for internal roles. The golden sample is in core/src/test/resources/prompt-surface/; it must be verbatim before and after reconstruction.
 * Regenerate: ./gradlew :core:test --tests '*PromptSurface*' -PupdateSnapshots
 */
class PromptSurfaceTest {
    private class Mem : MemoryPersistence {
        override fun load(): List<MemoryItem> = emptyList()
        override fun save(items: List<MemoryItem>) {}
    }

    /** There is small application capability, but there is no small application: there is only the entry of miniapp_open at the beginning. */
    private object NoMiniApps : com.wangzan101.ultronpro.core.miniapp.MiniAppPort {
        override fun list() = emptyList<com.wangzan101.ultronpro.core.miniapp.IndexApp>()
        override fun card(id: String): String? = null
        override fun file(id: String, path: String): String? = null
        override fun query(id: String, action: String?, sql: String?, params: kotlinx.serialization.json.JsonObject, forModel: Boolean) =
            com.wangzan101.ultronpro.core.miniapp.ActionResult.Rejected("no_app", id)
        override suspend fun run(id: String, action: String, params: kotlinx.serialization.json.JsonObject, source: String, allowAsk: Boolean, page: com.wangzan101.ultronpro.core.miniapp.PageCaller?) =
            com.wangzan101.ultronpro.core.miniapp.ActionResult.Rejected("no_app", id)
        override fun undo(id: String, batch: Long, source: String) = com.wangzan101.ultronpro.core.miniapp.ActionResult.Rejected("no_app", id)
        override fun batchOf(id: String, table: String, row: Long): Long? = null
        override suspend fun save(req: com.wangzan101.ultronpro.core.miniapp.SaveRequest) = com.wangzan101.ultronpro.core.miniapp.SaveOutcome.Invalid(listOf("not here"))
        override fun boundTo(conversationId: String): String? = null
        override fun signals(id: String, signals: Set<String>) {}
    }

    private class Combo(val tools: () -> ToolDispatcher, val flags: SpeedFlags = SpeedFlags.OFF, val memory: MemoryStore? = null)

    private val bundled = KnowledgeStore(KnowledgeStore.loadBundled())
    private val LAYERS = linkedMapOf("chat" to emptyList(), "phone" to listOf("phone"), "web" to listOf("web"), "all" to listOf("phone", "web", "sandbox"))
    private val combos: Map<String, Combo> = linkedMapOf(
        "phone" to Combo({ toolDispatcher(FakeScreen()) }),
        "phone-inline-batch" to Combo({ toolDispatcher(FakeScreen(), inlineScreen = true) }, SpeedFlags(inlineScreen = true, batchSteps = true)),
        "phone-web" to Combo({ toolDispatcher(FakeScreen(), web = FakeWebPort()) }),
        "phone-sandbox-offline" to Combo({ toolDispatcher(FakeScreen(), sandbox = FakeSandbox(), workspace = { "w" }) }),
        "phone-web-sandbox-online" to Combo({
            toolDispatcher(FakeScreen(), web = FakeWebPort(), sandbox = FakeSandbox(SandboxStatus.Ready(network = true)), workspace = { "w" })
        }),
        "phone-sandbox-preparing" to Combo({ toolDispatcher(FakeScreen(), sandbox = FakeSandbox(SandboxStatus.NotInstalled), workspace = { "w" }) }),
        // The root command was opened by the user on the phone of root
        "phone-root" to Combo({ toolDispatcher(FakeScreen(), root = object : RootPort {
            override suspend fun run(command: String, timeoutMs: Long): RootRun = RootRun.Unavailable
        }) }),
        "everything" to MemoryStore(Mem(), clock = { 1L }, ids = { "m" }).let { mem ->
            Combo({
                toolDispatcher(
                    FakeScreen(), visionEnabled = true, skills = GuideCatalog.loadBundled(), vision = VisionService(says(), JvmTestImageOps),
                    web = FakeWebPort(), inlineScreen = true, deepLinks = true,
                    memory = mem, utterances = UserUtterances(), sandbox = FakeSandbox(SandboxStatus.Ready(network = false)), workspace = { "w" },
                    personalSkills = com.wangzan101.ultronpro.core.learn.skills.InMemoryPersonalSkills(),
                    // Sub-tasks and previous rounds: Only when a run-up has been recorded before do history_read
                    runSpec = com.wangzan101.ultronpro.core.run.RunSpec(com.wangzan101.ultronpro.core.run.RunId("t"), "t", "thread",
                        priorTurns = listOf(Turn("Before", "Okay", "succeeded", runId = "r1"))),
                    childHost = com.wangzan101.ultronpro.core.run.ChildRunHost { spec, _ ->
                        com.wangzan101.ultronpro.core.run.ChildResult(spec.id, com.wangzan101.ultronpro.core.run.ChildPhase.Completed, "") },
                    runRecords = NoRecords,
                    miniapps = NoMiniApps,
                )
            }, SpeedFlags(inlineScreen = true, batchSteps = true, deepLinks = true), mem)
        },
    )

    /** When [open], three groups were used in the previous round: they were all expanded at the beginning (provided by this task); otherwise, they were all closed, with only the entrance. */
    private fun offered(c: Combo, open: Boolean = true): FakeRequestCapture = runBlocking {
        val m = FakeRequestCapture()
        AgentLoop(m, c.tools(), SystemPrompt.identity(), flags = c.flags, memory = c.memory)
            .run("t", if (open) listOf(Turn("before", "good", "succeeded", groups = listOf("phone", "web", "sandbox"))) else emptyList())
        m
    }

    /** The system prompt word when each group of each combination is expanded (see layeredSurfaces for the collapsed appearance). */
    @Test fun systemPromptPerCombination() {
        for ((name, c) in combos) {
            val m = offered(c)
            PromptSurface.check("system/$name", PromptSurface.system(m.system!!, m.tools))
        }
    }

    @Test fun toolDefinitions() {
        // The same name tool may have several definitions (one more surface parameter) by this task, and the entry tool is short when it is collected: each is listed
        val all = combos.values.flatMap { offered(it).tools + offered(it, open = false).tools }
            .distinctBy { it.name + it.description + it.parametersJsonSchema }.sortedBy { it.name }
        PromptSurface.check("tools", PromptSurface.tools(all))
    }

    /**
     * The full picture of the first request in each case after stratification (system prompt word + full text of the definition of each tool), combined with everything, and no confirmed tools by product path:
     * chat only chat (all are stored), phone / web group used in the previous round (expanded at the beginning), all three groups are expanded. Sizes are written separately in layers/sizes.
     */
    @Test fun layeredSurfaces() {
        val c = combos.getValue("everything")
        val sizes = StringBuilder()
        for ((name, groups) in LAYERS) {
            val m = FakeRequestCapture()
            val prior = if (groups.isEmpty()) emptyList() else listOf(Turn("Before", "Okay", "succeeded", groups = groups))
            runBlocking { AgentLoop(m, c.tools(), SystemPrompt.identity(), flags = c.flags, memory = c.memory, confirmations = null).run("t", prior) }
            PromptSurface.check("layers/$name", PromptSurface.layer(m.system!!, m.tools))
            val system = m.system!!.toByteArray().size
            val tools = m.tools.sumOf { (it.name + it.description + it.parametersJsonSchema).toByteArray().size }
            val tokens = TokenEstimate.of(listOf(com.wangzan101.ultronpro.core.model.Message(com.wangzan101.ultronpro.core.model.Role.User,
                listOf(Part.Text(m.system!! + m.tools.joinToString("") { it.name + it.description + it.parametersJsonSchema })), com.wangzan101.ultronpro.core.model.Author.UltronPro)))
            sizes.appendLine("$name: system $system bytes, ${m.tools.size} tools $tools bytes, total ${system + tools} bytes, ~$tokens tokens")
        }
        print(sizes)
        PromptSurface.check("layers/sizes", sizes.toString())
    }

    @Test fun rolePrompts() {
        PromptSurface.check("roles", PromptSurface.roles())
    }

    /** Personality layer: fix the full text of the head, tail and main text, and directly look at the differences when reviewing changes. When there is no personality, the other gold samples will not be affected. */
    @Test fun personaLayer() {
        PromptSurface.check("persona/layer", com.wangzan101.ultronpro.core.prompt.PersonaPrompt.layer("Test personality", "First, you draw conclusions, then you expand; less exclamation marks.")!!)
    }

    /** The model that changed the name saw more and more different parts: the identity section, the description of "ULTRON-PRO is the name of App", the fixed head of the personality layer. */
    @Test fun personaRenamed() {
        val identity = SystemPrompt.identity("Fai-Nin").substringBefore("\n\nPrinciples:")
        val layer = com.wangzan101.ultronpro.core.prompt.PersonaPrompt.layer("Test personality", "First, conclusions.", assistant = "Fai-Nin")!!.substringBefore("\n\nWhat the persona may change")
        PromptSurface.check("persona/renamed", identity + "\n\n---\n\n" + layer)
    }

    /** Personality layer with options: fixed head and tail + sentence of options + written by the user. */
    @Test fun personaLayerWithOptions() {
        val style = com.wangzan101.ultronpro.core.prompt.PersonaStyle(
            base = com.wangzan101.ultronpro.core.prompt.PersonaStyle.Base.Crisp,
            emoji = com.wangzan101.ultronpro.core.prompt.PersonaStyle.Level.Less,
            length = com.wangzan101.ultronpro.core.prompt.PersonaStyle.Level.Less,
            progress = com.wangzan101.ultronpro.core.prompt.PersonaStyle.Level.Less,
        )
        PromptSurface.check("persona/layer-options", com.wangzan101.ultronpro.core.prompt.PersonaPrompt.layer("Test personality", "First, you draw conclusions, then you expand; less exclamation marks.", style)!!)
    }

    @Test fun feedbackFromTools() {
        PromptSurface.check("feedback-tools", runBlocking { PromptSurfaceFeedback.tools() })
    }

    @Test fun feedbackFromLoop() {
        PromptSurface.check("feedback-loop", PromptSurfaceFeedback.loop())
    }

    private object NoRecords : com.wangzan101.ultronpro.core.run.record.RunRecords {
        override suspend fun summary(runId: String): com.wangzan101.ultronpro.core.run.record.RunSummary? = null
        override suspend fun events(runId: String) = emptyList<com.wangzan101.ultronpro.core.run.record.RunEvent>()
    }

    /** Only one finish is returned: record the system prompt word and tool for the request to start the work. */
    private class FakeRequestCapture : com.wangzan101.ultronpro.core.model.ChatModel {
        override val capabilities = com.wangzan101.ultronpro.core.model.Capabilities(toolCalls = true, vision = false, contextTokens = 128_000, reasoning = false)
        var system: String? = null
        var tools: List<com.wangzan101.ultronpro.core.model.ToolSpec> = emptyList()
        override suspend fun complete(system: String, messages: List<com.wangzan101.ultronpro.core.model.Message>, tools: List<com.wangzan101.ultronpro.core.model.ToolSpec>): ModelReply {
            if (this.system == null) { this.system = system; this.tools = tools }
            return com.wangzan101.ultronpro.core.testing.answerReply("ok")
        }
    }
}
