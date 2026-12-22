package com.wangzan101.ultronpro.core.agent

import com.wangzan101.ultronpro.core.model.TokenEstimate
import com.wangzan101.ultronpro.core.learn.knowledge.KnowledgeStore
import com.wangzan101.ultronpro.core.learn.knowledge.GuideCatalog
import com.wangzan101.ultronpro.core.model.Part
import com.wangzan101.ultronpro.core.model.ToolSpec
import com.wangzan101.ultronpro.core.tool.FakeScreen
import com.wangzan101.ultronpro.core.testing.FakeChatModel
import com.wangzan101.ultronpro.core.testing.FakeRequest
import com.wangzan101.ultronpro.core.testing.Screen
import com.wangzan101.ultronpro.core.testing.ScriptedScreen
import com.wangzan101.ultronpro.core.testing.button
import com.wangzan101.ultronpro.core.testing.fakeModel
import com.wangzan101.ultronpro.core.testing.label
import com.wangzan101.ultronpro.core.assembly.toolDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Analysis tool: Use the fake model to drive the real AgentLoop to run a typical multi-step mobile task and print the information sent to the model round by round.
 * Input token structure (fixed overhead = system prompt word + tool definition; history = message list; number of pictures).
 * The caliber is exactly the same as ModelCaller: overhead = TokenEstimate.of(system) + Σ TokenEstimate.of(name+desc+schema),
 * history = TokenEstimate.of(messages)。
 * Note: The fake model has no vision, and there are no screenshots in the history; the real machine also comes with a ~1280px screenshot (about 983 tokens) every time you look at the screen.
 * This area is estimated separately at the end of the report. Running method: ./gradlew :core:test --tests '*TokenProfileTest' --info
 */
class TokenProfileTest {

    private fun overheadTokens(system: String, tools: List<ToolSpec>): Int =
        TokenEstimate.of(system) + tools.sumOf { TokenEstimate.of(it.name + it.description + it.parametersJsonSchema) }

    private fun historyTokens(req: FakeRequest): Int = TokenEstimate.of(req.messages)

    private fun imageCount(req: FakeRequest): Int =
        req.messages.sumOf { m -> m.parts.count { it is Part.Image } }

    @Test fun profileTypicalPhoneTask() = runTest {
        // A common "WLAN connection" task: Watch screen dots, watch screen dots, watch screen dots, answer answers (3 second view).
        val screen = ScriptedScreen(listOf(
            Screen(SETTINGS, listOf(label("@e1", "Settings", 80), button("@e2", "WLAN", 300), button("@e3", "Bluetooth", 400))),
            Screen(SETTINGS, listOf(label("@e1", "WLAN", 80), label("@e2", "Open", 200), label("@e3", "home-5G", 320), label("@e4", "Connected", 360))),
            Screen(SETTINGS, listOf(label("@e1", "home-5G", 80), label("@e2", "Connected", 200), label("@e3", "The signal's strong", 300))),
        ))
        val main = fakeModel("main") {
            reply { thinking("First look at setting the front page"); text("Check the setup front page"); call("phone_observe") }
            call("phone_tap", "ref" to "@e2", "snapshotId" to "s1")
            call("phone_observe")
            call("phone_tap", "ref" to "@e3", "snapshotId" to "s2")
            call("phone_observe")
            answer("Cell phone company is home-5G, connected, strong.")
        }
        val catalog by lazy { GuideCatalog.loadBundled() }
        val bundled by lazy { KnowledgeStore(KnowledgeStore.loadBundled()) }
        val loop = AgentLoop(
            main, toolDispatcher(screen, skills = catalog), SystemPrompt.identity(), maxSteps = 20,
            knowledge = bundled, skills = catalog,
        )
        val end = loop.run("Look at the phone")
        assertTrue("$end", end is TaskState.Succeeded)

        val sb = StringBuilder()
        sb.append("= = typical mission token profile (false model driven, caliber = ModelCaller) = = = \n")
        sb.append("Mission: look at which WLAN in the cell phone company; total ${main.requests.size} wheel \n\n")
        sb.append("%-3s %8s %8s %8s %5s %8s\n".format("Wheel", "System", "Tools", "History", "Picture", "Total"))
        var totalInput = 0
        var totalSystem = 0
        var totalTools = 0
        var totalHistory = 0
        main.requests.forEachIndexed { i, req ->
            val sys = TokenEstimate.of(req.system)
            val tools = overheadTokens(req.system, req.tools) - sys
            val hist = historyTokens(req)
            val img = imageCount(req)
            val total = sys + tools + hist
            totalInput += total; totalSystem += sys; totalTools += tools; totalHistory += hist
            sb.append("%-3d %8d %8d %8d %5d %8d\n".format(i + 1, sys, tools, hist, img, total))
        }
        sb.append("\n Total token: $totalInput (system KK3KT + tool $totalTools + History $totalHistory) \n")
        sb.append("Fixed cost (system+tools reissued on each round): ${totalSystem + totalTools}, or ${"%.1f".format((totalSystem + totalTools) * 100.0 / totalInput)}%%\n")

        // Real-time pictures: Each time phone_observe is attached to an amplogram, ModelImage shrinks to the side of 1280, JPEG 80, about 983 token/.
        val observesReal = main.requests.count { "phone_observe" in it.toolNames }
        val imageEstimate = observesReal * 983
        sb.append("Live screen $observesReal x-ray Picture $imageEstimate token (estimated, not in the history column above) \n")
        sb.append("Total, live(With pictures): ${totalInput + imageEstimate}\n")

        println(sb)
    }

    @Test fun toolCostAudit() {
        // The fully active tool set for cell phones missions (and simplePhoneTask-calibre) = the one sent to the model on each round of 2 rotation.
        val dispatcher = toolDispatcher(FakeScreen())
        val specs = dispatcher.offeredNow(all = true)
        data class Row(val name: String, val nameT: Int, val descT: Int, val schemaT: Int, val total: Int)
        val rows = specs.map { s ->
            val nameT = TokenEstimate.of(s.name)
            val descT = TokenEstimate.of(s.description)
            val schemaT = TokenEstimate.of(s.parametersJsonSchema)
            Row(s.name, nameT, descT, schemaT, nameT + descT + schemaT)
        }.sortedByDescending { it.total }
        val total = rows.sumOf { it.total }
        val nameSum = rows.sumOf { it.nameT }
        val descSum = rows.sumOf { it.descT }
        val schemaSum = rows.sumOf { it.schemaT }

        val sb = StringBuilder()
        sb.append("=== Tool definition cost audit(All cell phone missions are on., ${rows.size} A tool) ===\n")
        sb.append("${total} token = name $nameSum + description $descSum + schema5KTK\n\nKT")
        sb.append("The fattest 15: \n")
        sb.append("%-24s %6s %6s %6s %6s\n".format("Tools", "Name", "Description", "schema", "Total"))
        rows.take(15).forEach { sb.append("%-24s %6d %6d %6d %6d\n".format(it.name, it.nameT, it.descT, it.schemaT, it.total)) }

        //Duplicate cost of reason field: Each non-ownReason tool comes with a description of ~24 tokens.
        val reasonTokens = TokenEstimate.of(com.wangzan101.ultronpro.core.tool.REASON_NOTE)
        val withReason = specs.count { "\"reason\"" in it.parametersJsonSchema }
        sb.append("reason description: ${reasonTokens} token x $withReason tool ≈ ${reasonTokens * withReason} token/ wheel \n")
        println(sb)
    }

    private companion object { const val SETTINGS = "com.android.settings" }
}
