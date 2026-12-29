package com.wangzan101.ultronpro.calls.persona

import com.wangzan101.ultronpro.voice.cascade.PlannedTurn
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CallPlannerTest {
    private val plan = """{"purpose": "Well, I'd like to book a seat for Friday night.", "replies": [
        {"id": "yes", "when": "The other party said there is a spot", "say": "Oh, thank you!"},
        {"id": "full", "when": "The other party is full", "say": "What about after 7:30?"}]}"""
    private val faq = """{"faq": [{"id": "diet", "when": "Does anyone ask if there is a taboo?", "say": "No taboos."}]}"""

    private fun planner(
        cfg: CallPersonaConfig = CallPersonaConfig(enabled = true, ownerName = "Ms. Lee"),
        chat: suspend (String, String) -> String? = { system, _ -> if ("prepared answers" in system) faq else plan },
        decide: suspend (Map<String, String>, String, Map<String, String>) -> Pair<String, Double>?,
        dispatcher: kotlinx.coroutines.CoroutineDispatcher,
        seen: MutableList<Map<String, String>> = mutableListOf(),
    ) = CallPlanner(cfg, "Make a reservation for three people on Friday at 6:30 p.m.", "The other party on this type of call often asks: Taboo.", chat,
        { state, intro, options -> seen += options; decide(state, intro, options) }, threshold = 0.85, dispatcher = dispatcher)

    @Test
    fun answeredOpeningPlaysThePreparedPurpose() = runTest {
        val p = planner(decide = { _, _, _ -> "go" to 0.95 }, dispatcher = StandardTestDispatcher(testScheduler))
        assertTrue(p.prep())
        p.said("Hello, this is ULTRON-PRO AI telephone assistant. Can I speak to you now?")
        assertEquals(PlannedTurn.Say("Well, I'd like to book a seat for Friday night."), p.turn("Yes, I do"))
        p.close()
    }

    @Test
    fun openingWithoutAPlanOrADoubtfulChoiceGoesLive() = runTest {
        val unprepared = planner(decide = { _, _, _ -> "go" to 0.99 }, dispatcher = StandardTestDispatcher(testScheduler))
        assertEquals(PlannedTurn.Live("Got it, thanks."), unprepared.turn("Hello?"))
        val doubtful = planner(decide = { _, _, _ -> "go" to 0.6 }, dispatcher = StandardTestDispatcher(testScheduler))
        doubtful.prep()
        assertTrue(doubtful.turn("Hello?") is PlannedTurn.Live)
        unprepared.close(); doubtful.close()
    }

    @Test
    fun picksPreparedRepliesFaqAndKitLines() = runTest {
        var pick = "r_full"
        val seen = mutableListOf<Map<String, String>>()
        val p = planner(decide = { _, _, _ -> pick to 0.9 }, dispatcher = StandardTestDispatcher(testScheduler), seen = seen)
        p.prep()
        pick = "go"; p.turn("You tell me")
        p.said("Well, I'd like to book a seat for Friday night.")
        pick = "r_full"
        assertEquals(PlannedTurn.Say("What about after 7:30?"), p.turn("It's half past six"))
        pick = "f_diet"
        assertEquals(PlannedTurn.Say("No taboos."), p.turn("Any sign of a sign?"))
        pick = "k_who"
        assertEquals(PlannedTurn.Say("I'm Ms. Lee's AI assistant, calling for Ms. Lee."), p.turn("Who are you?"))
        val options = seen.last()
        assertTrue(options.keys.containsAll(listOf("noise", "ack", "r_yes", "r_full", "f_diet", "k_hear", "k_wait", "k_who", "repeat", "ask", "other")))
        p.close()
    }

    @Test
    fun quietLiveAndRepeatChoices() = runTest {
        var pick = "go"
        val p = planner(decide = { _, _, _ -> pick to 0.9 }, dispatcher = StandardTestDispatcher(testScheduler))
        p.prep()
        p.turn("You tell me")
        p.said("Well, I'd like to book a seat for Friday night.")
        pick = "ack"; assertEquals(PlannedTurn.Quiet, p.turn("Yeah"))
        pick = "noise"; assertEquals(PlannedTurn.Quiet, p.turn("Mom, turn the TV down"))
        pick = "ask"; assertEquals(PlannedTurn.Live("Hmm, let me check."), p.turn("What are you driving here?"))
        pick = "other"; assertEquals(PlannedTurn.Live("Got it, thanks."), p.turn("We're going to do it today"))
        pick = "repeat"; assertEquals(PlannedTurn.Say("Well, I'd like to book a seat for Friday night."), p.turn("What? Say it again"))
        p.close()
    }

    @Test
    fun ownerLinesWithoutAnOwnerNameAreNotScripted() = runTest {
        val seen = mutableListOf<Map<String, String>>()
        val p = planner(CallPersonaConfig(enabled = true), decide = { _, _, _ -> "k_who" to 0.99 },
            dispatcher = StandardTestDispatcher(testScheduler), seen = seen)
        p.turn("Hello?")
        assertTrue(p.turn("Who are you?") is PlannedTurn.Live)
        assertFalse("k_who" in seen.last())
        p.close()
    }

    @Test
    fun slowDecisionGoesLive() = runTest {
        val p = planner(decide = { _, _, _ -> delay(10_000); "r_full" to 0.99 }, dispatcher = StandardTestDispatcher(testScheduler))
        p.prep()
        p.turn("Hello?")
        assertEquals(PlannedTurn.Live("Got it, thanks."), p.turn("It's full"))
        p.close()
    }

    @Test
    fun badPlanJsonKeepsTheCallLive() = runTest {
        val p = planner(chat = { _, _ -> "I'm sorry, I can't write it" }, decide = { _, _, _ -> "go" to 0.99 },
            dispatcher = StandardTestDispatcher(testScheduler))
        assertFalse(p.prep())
        assertTrue(p.turn("Hello?") is PlannedTurn.Live)
        p.close()
    }

    @Test
    fun preparedLinesAreOfferedForSynthesis() = runTest {
        val p = planner(decide = { _, _, _ -> null }, dispatcher = StandardTestDispatcher(testScheduler))
        val offered = mutableListOf<String>()
        p.bind { offered += it }
        assertTrue("Got it, thanks." in offered && "Yes, I can hear you — go ahead." in offered)
        p.prep()
        assertTrue(offered.containsAll(listOf("Well, I'd like to book a seat for Friday night.", "What about after 7:30?", "No taboos.")))
        p.close()
    }

    @Test
    fun lineIdsAreSanitizedAndUnique() {
        val json = CallPlanner.parseJson("""{"replies":[{"id":"a b","when":"x","say":"1"},{"id":"a b","when":"y","say":"2"},{"id":"c","when":"","say":"3"}]}""")
        val lines = CallPlanner.lines(json?.get("replies"), "r_")
        assertEquals(listOf("r_a_b", "r_a_b_"), lines.map { it.id })
    }
}
