package com.wangzan101.ultronpro.core.agent

import com.wangzan101.ultronpro.core.model.TokenEstimate
import com.wangzan101.ultronpro.core.learn.knowledge.GuideCatalog
import com.wangzan101.ultronpro.core.learn.knowledge.KnowledgeStore
import com.wangzan101.ultronpro.core.model.ToolSpec
import com.wangzan101.ultronpro.core.testing.FakeRequest
import com.wangzan101.ultronpro.core.testing.Screen
import com.wangzan101.ultronpro.core.testing.ScriptedScreen
import com.wangzan101.ultronpro.core.testing.button
import com.wangzan101.ultronpro.core.testing.fakeModel
import com.wangzan101.ultronpro.core.testing.label
import com.wangzan101.ultronpro.core.assembly.toolDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Test

/**
 * Cost profile: Run real AgentLoop, take the exact token structure for each wheel, and put in a cache model to estimate where the money is spent.
 * Caliber: overhead = system prompt word + tool definition (resent in each round, cacheable); history = message text (cacheable);
 * image = one picture each time you view the screen ~1280px JPEG (983 token). The fake model has no vision, and the screenshots are estimated at 983/time, falling into the next round where the observation results enter.
 * Cache model (Anthropic type): hit prefix ×0.1, new write ×1.25.
 * Running method: ./gradlew :core:test --tests '*CostBreakdownTest' --info
 */
class CostBreakdownTest {

    private fun overheadTokens(system: String, tools: List<ToolSpec>): Int =
        TokenEstimate.of(system) + tools.sumOf { TokenEstimate.of(it.name + it.description + it.parametersJsonSchema) }

    private fun historyTokens(req: FakeRequest): Int = TokenEstimate.of(req.messages)

    /** A mobile phone mission called "See screen dot dot watch screen"...: cycles clicked, cycles+1 screen, 2+2K5KTKcyclesK wheel. */
    private suspend fun phoneScenario(name: String, cycles: Int): List<FakeRequest> {
        val screens = (0..cycles).map { i ->
            Screen("com.android.settings", listOf(
                label("@e1", "Title of page ${i + 1}", 120),
                button("@e2", "Next Page Button $i", 420),
                label("@e3", "Some of the narratives on the main text of this page", 280),
            ))
        }
        val main = fakeModel(name) {
            reply { thinking("Look at this screen first"); text("Look at the current screen"); call("phone_observe") }
            repeat(cycles) { i ->
                call("phone_tap", "ref" to "@e2", "snapshotId" to "s${i + 1}")
                call("phone_observe")
            }
            answer("After that, I saw the ${cycles + 1} page.")
        }
        val catalog by lazy { GuideCatalog.loadBundled() }
        val bundled by lazy { KnowledgeStore(KnowledgeStore.loadBundled()) }
        val loop = AgentLoop(
            main, toolDispatcher(ScriptedScreen(screens), skills = catalog), SystemPrompt.identity(),
            maxSteps = 300, knowledge = bundled, skills = catalog,
        )
        loop.run("Finish this multistep cell phone mission")
        return main.requests
    }

    @Test fun costAcrossScenarios() = runTest {
        val imgPerObserve = 983
        val scenarios = listOf(
            "Easy (3 views)" to 2,
            "Secondary (8th grade)" to 7,
            "Long task (16 screen views)" to 15,
        )

        val sb = StringBuilder()
        sb.append("=== Cost profiling(Real AgentLoop It's... token Structure + Estimated costs of caches) ===\n\n")
        sb.append("Cache model: Anthropic - Hit prefix x 0.1, newly written x 1.25; picture is new (x 1.25 first read with history x 0.1). \n\n")

        for ((name, cycles) in scenarios) {
            val requests = phoneScenario(name, cycles)
            val turns = requests.size
            val observes = cycles + 1

            var prevOverhead = 0
            var prevHistory = 0
            var totalOverhead = 0
            var totalHistory = 0
            var cachedCost = 0.0
            var writtenCost = 0.0

            requests.forEachIndexed { i, req ->
                val overhead = overheadTokens(req.system, req.tools)
                val hist = historyTokens(req)
                val newImg = if (i % 2 == 1) imgPerObserve else 0 // The results are in the next round of history
                totalOverhead += overhead
                totalHistory += hist
                val overheadChanged = overhead != prevOverhead
                val cached = (if (overheadChanged) 0 else overhead) + prevHistory + (i / 2) * imgPerObserve
                val written = (if (overheadChanged) overhead else 0) + (hist - prevHistory).coerceAtLeast(0) + newImg
                cachedCost += 0.1 * cached
                writtenCost += 1.25 * written
                prevOverhead = overhead
                prevHistory = hist
            }
            val imageTokens = observes * imgPerObserve
            val totalTokens = totalOverhead + totalHistory + imageTokens
            val estCost = cachedCost + writtenCost

            sb.append("▪ $name - $turns wheel / $observes subscreen \n")
            sb.append("   token Composition: Fixed Cost (system+tool) %8d (%.0f%) \n".format(totalOverhead, totalOverhead * 100.0 / totalTokens))
            sb.append("               History %8d (%.0f%) \n".format(totalHistory, totalHistory * 100.0 / totalTokens))
            sb.append("               Picture %8d (%.0f%) \n".format(imageTokens, imageTokens * 100.0 / totalTokens))
            sb.append("               %8d token\n".format(totalTokens))
            sb.append("   Estimated cost (after cache): ~%.0f unit (no cache %.0f, cache %.0f%) ~\n".format(
                estCost, totalTokens * 1.0, (1 - estCost / totalTokens) * 100))
            sb.append("   Of which: ~%.0f (%.0f%), new written ~%.0f (%.0f%%) ~\n\n".format(
                cachedCost, cachedCost * 100.0 / estCost, writtenCost, writtenCost * 100.0 / estCost))
        }
        println(sb)
    }
}
