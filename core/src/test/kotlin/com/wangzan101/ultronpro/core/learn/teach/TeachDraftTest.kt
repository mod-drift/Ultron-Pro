package com.wangzan101.ultronpro.core.learn.teach

import com.wangzan101.ultronpro.core.model.Capabilities
import com.wangzan101.ultronpro.core.model.ChatModel
import com.wangzan101.ultronpro.core.model.Message
import com.wangzan101.ultronpro.core.model.ModelReply
import com.wangzan101.ultronpro.core.model.Part
import com.wangzan101.ultronpro.core.model.StopReason
import com.wangzan101.ultronpro.core.model.ToolSpec
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TeachDraftTest {
    private val id = "b".repeat(32)

    private class FixedModel(private val reply: String) : ChatModel {
        override val capabilities = Capabilities(toolCalls = true, vision = false, contextTokens = 8_000, reasoning = false)
        override suspend fun complete(system: String, messages: List<Message>, tools: List<ToolSpec>): ModelReply =
            ModelReply(listOf(Part.Text(reply)), StopReason.EndTurn, null)
    }

    private suspend fun drafted(reply: String) = TeachDraft.draft(
        session(), route(), FixedModel(reply), emptySet(), null, emptySet(), { false }, 1_000L,
    )

    private fun session() = TeachSession(
        id = id,
        goal = "Search and remodel the first book in Little Red Book",
        phase = TeachPhase.Reviewing,
        steps = listOf(
            TeachStep(
                id = 1, atMs = 1_000L, packageName = "com.xingin.xhs", window = "Home Page",
                kind = TeachKind.Click, nodeName = "Search", viewId = null,
                insufficient = false, sensitiveOmitted = false, needsClarification = false,
            ),
        ),
    )

    private fun route() = TeachRoute(
        steps = listOf(
            RouteStep("com.xingin.xhs", "Start com.xingin.xhs", null),
            RouteStep("com.xingin.xhs", "[observation] Click \"search\" (com.xingin.xhs home page)", TeachKind.Click),
        ),
        apps = listOf(RouteApp("com.xingin.xhs", "com.xingin.xhs", false)),
        folded = listOf("Cut to Desktop", "I ordered Little Red Book"),
    )

    @Test fun requestTellsTheModelToUseDirectLaunchesAndLinks() {
        val req = TeachDraft.request(session(), route())
        assertTrue(req.contains("Start com.xingin.xhs"))
        assertTrue(req.contains("Open it directly"))
        assertTrue(req.contains("Don't write") && req.contains("Desktop"))
    }

    @Test fun requestCarriesTheFoldedHumanSteps() {
        val req = TeachDraft.request(session(), route())
        assertTrue(req.contains("ULTRON-PRO capability saved"))
        assertTrue(req.contains("I ordered Little Red Book"))
        assertTrue(req.contains("The text entered was not saved"))
    }

    @Test fun localAssemblyNeverMentionsTheDesktop() {
        val md = TeachDraft.assemble(session(), route(), "xhs-search")
        assertFalse(md.contains("Desktop"))
        assertTrue(md.contains("Start com.xingin.xhs"))
    }

    @Test fun localAssemblyKeepsTheEvidenceCaveats() {
        val md = TeachDraft.assemble(session(), route(), "xhs-search")
        assertTrue(md.contains(TeachSkill.NOT_ABSENT))
        assertTrue(md.contains(TeachSkill.NOT_TRIAL_RUN))
        assertTrue(md.contains(TeachSkill.STOP_IF_UNMATCHED))
    }

    /** The target is the language in which the model is written; the "observation" of the skill body without Chinese cannot be lost. */
    @Test fun modelDraftInTheGoalLanguageIsKeptWithoutChineseEvidenceLabels() = runBlocking {
        val reply = """
            ---
            name: xhs-search-save
            display: Search Xiaohongshu and save the first note
            description: When the user wants to search Xiaohongshu and save a note.
            apps: [com.xingin.xhs]
            aliases: [save a xiaohongshu note]
            source: demonstrated
            ---
            ## Entrance
            Open Xiaohongshu directly. The search icon is at the top of the home feed.
            ## Steps
            1. Open Xiaohongshu.
            2. Search for the requested keyword and open the first note.
            3. Tap the star at the bottom right to save it.
            ## Where to go wrong
            The star is the third icon in the bottom bar, not the heart.
            ## How to calculate it (verify evidence)
            The star turns yellow and a "Saved" toast appears.
            ## When to stop and hand it over to the user
            Stop if a login wall appears.
        """.trimIndent()
        val skill = drafted(reply)
        assertNotNull(skill)
        assertTrue(skill!!.skill.markdown.contains("The star is the third icon in the bottom bar"))
        assertFalse(skill.skill.markdown.contains("This is a model"))
        assertTrue("Retain the model script to mark it as a model", skill.byModel)
    }

    /** When the model draft is not formed, it will still be returned to the machine for sorting, so the entire demonstration will not be lost. */
    @Test fun brokenModelDraftFallsBackToLocalAssembly() = runBlocking {
        val skill = drafted("Just a sentence, no sections at all.")
        assertNotNull(skill)
        assertTrue(skill!!.skill.markdown.contains("This is a model"))
        assertFalse("The scripts in this machine can't be marked as modeled", skill.byModel)
    }

    /** The model says "test run success" does not take its copy: the source hint cannot be erased. */    @Test fun modelClaimingATrialRunFallsBackToTheLocalAssembly() = runBlocking {
        val reply = """
            ---
            name: xhs-search-save
            display: Small Red Book Search and Renovation and Collection
            description:, when I say "help me find the renovation case and collect the first one,"
            apps: [com.xingin.xhs]
            aliases: []
            source: demonstrated
            ---
            ## Entrance
            Just open the little red book.
            ## Steps
            1. Dot search, enter keywords.
            ## Where to go wrong
            It's not careful.
            ## How to calculate it (verify evidence)
            The run has been successfully run and the bottom displays the collection.
            ## When to stop and hand it over to the user
            Stop when you encounter a login page.
        """.trimIndent()
        val skill = drafted(reply)
        assertNotNull(skill)
        assertFalse("The model that claims to have been successfully tested is not available", skill!!.skill.markdown.contains("It's been tested"))
        assertTrue(skill.skill.markdown.contains("This is a model"))
    }

    /** The only thing that can be done is to "start the App" route without skills: no real demonstration should have turned into a shell. */
    @Test fun aRouteWithoutAnyRealActionProducesNoSkill() = runBlocking {
        val onlyLaunch = TeachRoute(
            steps = listOf(RouteStep("com.xingin.xhs", "Start com.xingin.xhs", null)),
            apps = listOf(RouteApp("com.xingin.xhs", "com.xingin.xhs", false)),
            folded = emptyList(),
        )
        assertNull(TeachDraft.draft(session(), onlyLaunch, null, emptySet(), null, emptySet(), { false }, 1_000L))
    }
}
