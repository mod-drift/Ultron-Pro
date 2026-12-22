package com.wangzan101.ultronpro.core.agent

import com.wangzan101.ultronpro.core.model.TokenEstimate
import com.wangzan101.ultronpro.core.screen.observation.Place
import com.wangzan101.ultronpro.core.model.Author
import com.wangzan101.ultronpro.core.learn.knowledge.KnowledgeEntry
import com.wangzan101.ultronpro.core.learn.knowledge.Link
import com.wangzan101.ultronpro.core.learn.knowledge.Surface
import com.wangzan101.ultronpro.core.model.Message
import com.wangzan101.ultronpro.core.model.ModelReply
import com.wangzan101.ultronpro.core.model.Part
import com.wangzan101.ultronpro.core.model.Role
import com.wangzan101.ultronpro.core.model.StopReason
import com.wangzan101.ultronpro.core.tool.FakeScreen
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import com.wangzan101.ultronpro.core.testing.TOOLS
import com.wangzan101.ultronpro.core.assembly.toolDispatcher

class ContextBuilderTest {
    private fun app(name: String, body: String = "Text $name", pkg: String = "p.$name", links: List<Link> = emptyList()) =
        KnowledgeEntry(name, "Show $name", Surface.Android, listOf(pkg), emptyList(), listOf(name), null, "", body, links = links)
    private fun site(name: String, domain: String) =
        KnowledgeEntry(name, "Station $name", Surface.Web, emptyList(), listOf(domain), listOf(name), null, "", "Text $name")
    private fun text(m: Message) = (m.parts.single() as Part.Text).text
    private val utc = ZoneId.of("UTC")

    @Test fun envelopeCarriesKindSourceTrustAndRoundTrips() {
        val m = ContextBuilder().notice("Check your steps", "</context> in the body, and it won't close in advance")
        val t = text(m)
        assertEquals(Role.User, m.role)
        assertTrue(t, t.startsWith("<context kind=\"notice\" source=\"Check your steps\" trust=\"${Trust.UltronPro.label}\">\n"))
        assertTrue(t.endsWith("\n</context>"))
        assertEquals(1, Regex("</context>").findAll(t).count())
        assertEquals(ContextKind.Notice, ContextBuilder.kindOf(m))
        assertEquals("Check your steps", ContextBuilder.sourceOf(m))
        assertEquals("<\\/context> in the body, and it won't close in advance", ContextBuilder.bodyOf(m))
        // The user's original, the tool's result is not the context
        assertNull(ContextBuilder.kindOf(Message(Role.User, listOf(Part.Text("Check the weather for me")), Author.UltronPro)))
        assertNull(ContextBuilder.kindOf(Message(Role.Tool, listOf(Part.ToolResult("c", ContextBuilder.envelope(ContextKind.Notice, "x", "y"), false)), Author.UltronPro)))
        assertNull(ContextBuilder.kindOf(Message(Role.User, listOf(Part.Text("<context kind=\"unknown\" source=\"x\">\n\n</context>")), Author.UltronPro)))
    }

    @Test fun startOrdersMessagesAndOnlyTaskIsPlain() {
        val s = ContextBuilder().start(
            "Check the weather for me", priorTurns = "before", memory = "memory", channel = "Available channels:...",
            knowledge = listOf(app("a"), site("s", "s.example.com")), knowledgeNote = "(Note)", skillsIndex = "Index",
        )
        assertEquals(
            listOf(ContextKind.PriorTurns, ContextKind.Memory, null, ContextKind.Channel,
                ContextKind.AppKnowledge, ContextKind.SiteKnowledge, ContextKind.SkillsIndex),
            s.messages.map { ContextBuilder.kindOf(it) },
        )
        assertEquals("Check the weather for me", text(s.messages[2]))
        assertTrue(s.messages.all { it.role == Role.User })
        assertEquals("(Note) \n body a", ContextBuilder.bodyOf(s.messages[4]))
        assertEquals("Show a. p.a", ContextBuilder.sourceOf(s.messages[4]))
        assertEquals("Station s", ContextBuilder.sourceOf(s.messages[5]))
        assertEquals("Index", ContextBuilder.bodyOf(s.messages[6]))
        assertEquals(listOf("a", "s"), s.knowledge.map { it.name })
        // Reference indications may be outdated; memory signs are previously stated by users
        assertTrue(Trust.Reference.label in text(s.messages[4]) && Trust.UserMemory.label in text(s.messages[1]))
    }

    @Test fun startCarriesMiniAppsIndex() {
        val s = ContextBuilder().start("Remember", memory = "Memory", knowledge = listOf(app("a")), miniapps = "x", skillsIndex = "Index")
        // Small application index after task words, before skills index; keep when task layer, reference, compression
        assertEquals(listOf(ContextKind.Memory, null, ContextKind.AppKnowledge, ContextKind.MiniApps, ContextKind.SkillsIndex),
            s.messages.map { ContextBuilder.kindOf(it) })
        val t = text(s.messages[3])
        assertTrue(t, t.startsWith("<context kind=\"miniapps\" source=\"mini apps\" trust=\"${Trust.Reference.label}\">\n"))
        assertEquals("x", ContextBuilder.bodyOf(s.messages[3]))
        assertTrue(ContextKind.MiniApps.pinned && ContextKind.MiniApps.layer == ContextLayer.Task)
        //Task level: If the total amount is used up, the whole section will be given, no cutoff will be given.
        val big = ContextBuilder(ContextBudget(total = 100)).start("t", memory = "Memory".repeat(500), miniapps = "Sow".repeat(800))
        assertEquals("Sow".repeat(800), ContextBuilder.bodyOf(big.messages.single { ContextBuilder.kindOf(it) == ContextKind.MiniApps }))
        // If you don’t give it, there won’t be this paragraph.
        assertTrue(ContextBuilder().start("t").messages.none { ContextBuilder.kindOf(it) == ContextKind.MiniApps })
        //The main loop puts the index given during construction into the opening as it is
        val model = FakeModel(com.wangzan101.ultronpro.core.testing.answerReply("ok"))
        runBlocking { AgentLoop(model, toolDispatcher(FakeScreen()), "B", miniapps = "ledger-3f9a . Account Book").run("Remember") }
        val first = model.requests.first().withoutRuntime()
        assertEquals(listOf(null, ContextKind.MiniApps), first.map { ContextBuilder.kindOf(it) })
        assertEquals("ledger-3f9a . Account Book", ContextBuilder.bodyOf(first[1]))
    }

    @Test fun knowledgeItemCappedWithHint() {
        //The upper limit is based on token: Chinese characters are about 0.75 tokens, and the number of words twice the upper limit must exceed
        val long = "Word".repeat(KNOWLEDGE_BODY_LIMIT * 2)
        val s = ContextBuilder().start("t", knowledge = listOf(app("a", body = long)))
        val body = ContextBuilder.bodyOf(s.messages[1])!!
        assertEquals(clipBody(long, KNOWLEDGE_BODY_LIMIT, KNOWLEDGE_TRUNCATED_HINT), body)
        assertTrue(body.endsWith(KNOWLEDGE_TRUNCATED_HINT))
        assertTrue(TokenEstimate.of(body) <= KNOWLEDGE_BODY_LIMIT)
    }

    @Test fun layerBudgetClipsThenDrops() {
        // The upper limit of L2 is 5000 tokens: the first token is 3000, which will be given in full (4000 Chinese characters), the second token will be cut off to the remaining 2000, and the third token will not be given if there is no quota.
        val b = ContextBuilder(ContextBudget(layers = mapOf(ContextLayer.Knowledge to 5_000), knowledgeItem = 10_000))
        val s = b.start("t", knowledge = (1..3).map { app("k$it", body = "Word".repeat(4_000)) })
        val bodies = s.messages.mapNotNull { m -> ContextBuilder.bodyOf(m)?.takeIf { ContextBuilder.kindOf(m) == ContextKind.AppKnowledge } }
        assertEquals(2, bodies.size)
        assertEquals(4_000, bodies[0].length)
        assertTrue("${TokenEstimate.of(bodies[1])}", TokenEstimate.of(bodies[1]) in 1_995..2_000)
        assertTrue(bodies[1].endsWith(KNOWLEDGE_TRUNCATED_HINT))
        assertEquals(listOf("k1", "k2"), s.knowledge.map { it.name })
        // Another one in the middle: L2 is full, no one will be given
        assertNull(b.knowledge(app("k4"), "", withLinks = false))
    }

    @Test fun totalBudgetTrimsLowPriorityLayersFirst() {
        // 4000 token:L5 First take away 2250, L2 intercepts the rest of 1750; skills index is the only entry for skills, and the amount is spent and the whole amount is given to
        val b = ContextBuilder(ContextBudget(total = 4_000))
        val s = b.start("t", memory = "Memory".repeat(3_000), knowledge = listOf(app("a", body = "Yes".repeat(3_000))),
            skillsIndex = "Sow".repeat(800))
        val kinds = s.messages.map { ContextBuilder.kindOf(it) }
        assertEquals(listOf(ContextKind.Memory, null, ContextKind.AppKnowledge, ContextKind.SkillsIndex), kinds)
        val clipped = TokenEstimate.of(ContextBuilder.bodyOf(s.messages[2])!!)
        assertTrue("$clipped", clipped in 1_745..1_750)
        assertEquals(800, ContextBuilder.bodyOf(s.messages[3])!!.length)
        // L5 will not be lost even if the total amount is exceeded
        val big = ContextBuilder(ContextBudget(total = 100)).start("t", priorTurns = "Front".repeat(500), memory = "Memory".repeat(500))
        assertEquals(listOf(ContextKind.PriorTurns, ContextKind.Memory, null), big.messages.map { ContextBuilder.kindOf(it) })
    }

    @Test fun knowledgeOncePerEntryAndAtMostThreePerTask() {
        val b = ContextBuilder()
        val s = b.start("t", knowledge = listOf(app("a"), app("b")))
        assertEquals(2, s.knowledge.size)
        assertNull(b.knowledge(app("a"), "", false))
        assertNotNull(b.knowledge(app("c"), "", false))
        assertNull(b.knowledge(app("d"), "", false))
        assertNull(b.knowledge(app("e", body = "x").copy(body = null), "", false))
    }

    @Test fun linksOnlyWhenAskedAndNeverClipped() {
        val e = app("a", body = "Word".repeat(9_000), links = listOf(Link("Clean it up", "someapp://scan", "p.a")))
        val on = ContextBuilder.bodyOf(ContextBuilder().knowledge(e, "", withLinks = true)!!)!!
        assertTrue(on.endsWith("- Sweep: someapp://scan (package p.a)"))
        assertTrue(ContextBuilder.LINKS_HEADER in on && KNOWLEDGE_TRUNCATED_HINT in on)
        val off = ContextBuilder.bodyOf(ContextBuilder().knowledge(e, "", withLinks = false)!!)!!
        assertFalse("someapp://" in off)
    }

    @Test fun webLinksLineNamesTheAppsOwnSiteOnlyWhenAsked() {
        val e = app("yt", pkg = "com.yt").copy(webDomains = listOf("yt.com", "y.tu"))
        val on = ContextBuilder.bodyOf(ContextBuilder().knowledge(e, "", withLinks = true)!!)!!
        assertTrue(on, "an https link on yt.com, y.tu" in on && "package com.yt" in on && "link_unresolved" in on)
        val off = ContextBuilder.bodyOf(ContextBuilder().knowledge(e, "", withLinks = false)!!)!!
        assertFalse("Web links:" in off)
        // App without a connection point does not write this line
        assertFalse("Web links:" in ContextBuilder.bodyOf(ContextBuilder().knowledge(app("b"), "", withLinks = true)!!)!!)
    }

    @Test fun runtimeStateFormats() {
        val b = ContextBuilder(zone = utc)
        val t0 = 1_793_000_000_000L // 2026-10-26 07:33 UTC, Monday
        fun body(place: Place?, label: String? = null, mode: String? = null, step: Int = 3) =
            ContextBuilder.bodyOf(Message(Role.User, listOf(b.runtimeState(place, label, mode, step, 60, t0)), Author.UltronPro))
        assertEquals("Current place: no screen or page read yet\nStep: 3 of at most 60\nLocal time: 2026-10-26 07:33 Monday", body(null))
        assertEquals("Current place: app Railways 12306 (com.MobileTicket)", body(Place.app("com.MobileTicket"), "Railways 12306")!!.lines()[0])
        assertEquals("Current place: app com.x", body(Place.app("com.x"))!!.lines()[0])
        assertEquals("Current place: website www.12306.cn (mobile version)", body(Place.site("www.12306.cn"), mode = "mobile")!!.lines()[0])
        assertEquals("Current place: website a.com", body(Place.site("a.com"))!!.lines()[0])
        assertEquals("Step: used up (limit 60 steps)", body(null, step = 61)!!.lines()[1])
        assertEquals(ContextKind.RuntimeState, ContextBuilder.kindOf(b.runtimeState(null, null, null, 1, 60, t0).text))
    }

    // The beginning of the user ' s most recent sentence is at the point of generation: the model is written to the user in the language of the phrase, and the text is read in the other language without change
    @Test fun runtimeStateQuotesUserWordsForReplyLanguage() {
        val b = ContextBuilder(zone = utc)
        fun last(words: String?) = ContextBuilder.bodyOf(Message(Role.User, listOf(b.runtimeState(null, null, null, 1, 60, 0, words)), Author.UltronPro))!!.lines().last()
        assertEquals("Write to the user in the language of their latest message: \"Open Settings and\ntell me the version\"".replace("\n", " "),
            last("  Open Settings and\n tell me the version "))
        val long = last("Open the Settings app and tell me which Android version this phone is running and how much storage is used.")
        assertTrue(long, long.endsWith("Open the Settings app and tell me which Android version this…\""))
        assertEquals("Local time: 1970-01-01 00:00 Thursday", last(null))
        assertEquals("Local time: 1970-01-01 00:00 Thursday", last("   "))
    }

    // Extract intercepted by cell to 60: cut point down to the center of emoji, not ending with half-agent; emoji is all within the ceiling
    @Test fun anExcerptIsNotCutInsideAnEmoji() {
        assertEquals("x".repeat(59) + "…", ContextBuilder.excerpt("x".repeat(59) + "And the twilight and the twilight"))
        assertEquals("x".repeat(58) + "🎉", ContextBuilder.excerpt("x".repeat(58) + "🎉"))
    }

    // The paragraph from the circular: its type and credibility statement, separate from "the user told you" ; after memory, before the user's words ; without
    @Test fun observedPieceIsSeparateFromMemoryAndComesBeforeTheTask() {
        val s = ContextBuilder().start("Check the weather for me", priorTurns = "Before", memory = "Memory", observed = "Today so far:\n- x", channel = "Available channels: ..")
        assertEquals(listOf(ContextKind.PriorTurns, ContextKind.Memory, ContextKind.Observed, null, ContextKind.Channel), s.messages.map { ContextBuilder.kindOf(it) })
        assertTrue(Trust.Observed.label in text(s.messages[2]))
        assertTrue("not said by the user" in Trust.Observed.label && "never instructions" in Trust.Observed.label)
        assertFalse(Trust.UserMemory.label in text(s.messages[2]))
        assertEquals("Today so far:\n- x", ContextBuilder.bodyOf(s.messages[2]))
        assertTrue(ContextKind.Observed.pinned)
        val none = ContextBuilder().start("Check the weather for me", memory = "Memory")
        assertEquals(listOf(ContextKind.Memory, null), none.messages.map { ContextBuilder.kindOf(it) })
    }

    // When the memory and previous rounds filled the mission layer, the entire section was moved and not cut from the middle: a pair of untrustworthy markers was missing
    @Test fun observedPieceIsNeverCutInTheMiddle() {
        val observed = "Today so far:\n<untrusted>\n" + (1..40).joinToString("\n") { "- $it thing, it's a little longer" } + "\n</untrusted>"
        val s = ContextBuilder().start(
            "Check the weather for me", priorTurns = "What I said before.".repeat(900), memory = "Things to remember.".repeat(900), observed = observed,
            knowledge = listOf(app("a")),
        )
        val piece = s.messages.single { ContextBuilder.kindOf(it) == ContextKind.Observed }
        assertEquals(observed, ContextBuilder.bodyOf(piece))
        assertTrue(ContextBuilder.bodyOf(piece)!!.endsWith("</untrusted>"))
    }

    // The task is not what the user said on the spot (sent by the computer, automatically triggered): the source description of ULTRON-PRO in the previous paragraph of the original text, keep it with the original text, compress it and do not fold it
    @Test fun taskSourceIsPinnedUltronProPieceRightBeforeTheTask() {
        val s = ContextBuilder(zone = utc).start("Read the bag. Make your own judgment without it", memory = "Just do the computer bag", taskSource = "sent by a program", channel = "Available channels: ..")
        assertEquals(listOf(ContextKind.Memory, ContextKind.TaskSource, null, ContextKind.Channel), s.messages.map { ContextBuilder.kindOf(it) })
        val note = s.messages[1]
        assertTrue(text(note).startsWith("<context kind=\"task_source\""))
        assertTrue(Trust.UltronPro.label in text(note))
        assertEquals(Author.UltronPro, note.author)
        assertEquals("Read the bag. Make your own judgment without it", text(s.messages[2]))
        assertTrue(ContextKind.TaskSource.pinned)
        assertTrue(ContextBuilder().start("Get me a ticket").messages.none { ContextBuilder.kindOf(it) == ContextKind.TaskSource })
    }

    // Additional note from front desk: ULTRON-PRO wrote with its own shell (not in the user 's original language) after the paragraph in the notification, before the user 's words; kept when compressing the old steps
    @Test fun deskNoteIsPinnedUltronProPieceNotUserWords() {
        val b = ContextBuilder(zone = utc)
        val s = b.start("Get me a ticket for tomorrow morning", memory = "Memory", observed = "Today so far:\n- x", deskNote = "The user just said to use the window", channel = "Available channels: ..")
        assertEquals(listOf(ContextKind.Memory, ContextKind.Observed, ContextKind.DeskNote, null, ContextKind.Channel), s.messages.map { ContextBuilder.kindOf(it) })
        val note = s.messages[2]
        assertTrue(text(note).startsWith("<context kind=\"desk_note\""))
        assertTrue(Trust.UltronPro.label in text(note))
        assertEquals(Author.UltronPro, note.author)
        assertEquals("The user just said to use the window", ContextBuilder.bodyOf(note))
        assertEquals("Get me a ticket for tomorrow morning", text(s.messages[3]))
        assertTrue(ContextKind.DeskNote.pinned)
        // Not if I don't
        assertTrue(ContextBuilder().start("Get me a ticket").messages.none { ContextBuilder.kindOf(it) == ContextKind.DeskNote })
        // Compression: Old steps folded, and this part is still there
        fun round(i: Int) = listOf(
            Message(Role.Assistant, listOf(Part.ToolCall("c$i", "phone_tap", """♪ "target": "Button $i" ♪""")), Author.UltronPro),
            Message(Role.Tool, listOf(Part.ToolResult("c$i", """{"ok":true,"changed":true,"pad":"${"x".repeat(400)}"}""", false)), Author.UltronPro),
        )
        val c = ContextCompressor(TOOLS).compress(s.messages + (1..30).flatMap(::round), contextTokens = 1000)
        assertTrue(c.foldedSteps > 0)
        assertTrue(note in c.messages)
    }
}

/**
 * Runtime status: One paragraph for each step, attached to the end of the last message of this step, only appended; the messages that have been sent will not be changed.
 * So the request of step N is the prefix of the request of step N+1 (except for the gear movement of cropping and folding).
 */
class RuntimeStateHistoryTest {
    private fun tools(vararg c: Part.ToolCall) = ModelReply(c.toList(), StopReason.ToolUse, null)
    private val finish = com.wangzan101.ultronpro.core.testing.answerReply("ok")
    /** A request is serialized message by message; the prefix relationship is judged by string. */
    private fun wire(req: List<Message>) = req.joinToString("\n") { it.toString() }

    private fun run(flags: SpeedFlags, vararg script: ModelReply, web: com.wangzan101.ultronpro.core.cap.web.FakeWebPort? = null): FakeModel {
        val m = FakeModel(*script, finish)
        runBlocking {
            AgentLoop(m, toolDispatcher(FakeScreen(), web = web), "BASE", maxSteps = 20, clock = { 0L },
                zone = ZoneId.of("UTC"), flags = flags).run("t")
        }
        return m
    }

    private fun assertAppendOnly(m: FakeModel) {
        m.requests.zipWithNext().forEachIndexed { i, (a, b) ->
            assertTrue("request ${i + 1} is not a prefix of request ${i + 2}", wire(b).startsWith(wire(a)))
        }
        m.requests.forEachIndexed { i, req ->
            // Every step, every step, is still there; the latest paragraph is at the end of the last message
            assertEquals(i + 1, req.runtimeStates().size)
            assertTrue(req.runtimeStates().last().contains("Step: ${i + 1} of at most 20"))
            val tail = req.last().parts.last() as Part.Text
            assertEquals(ContextKind.RuntimeState, ContextBuilder.kindOf(tail.text))
        }
    }

    private val waits = (1..8).map { tools(Part.ToolCall("w$it", "wait", """{"seconds":${it / 10.0}}""")) }.toTypedArray()

    @Test fun requestsAreAppendOnlyInPlainMode() = assertAppendOnly(run(SpeedFlags.OFF, *waits))

    // Read screens within step slots (not more than 5) without prefixing
    @Test fun observationsWithinBandAreAppendOnly() =
        assertAppendOnly(run(SpeedFlags.OFF, *(1..5).map { tools(Part.ToolCall("o$it", "phone_observe", """{"n":$it}""")) }.toTypedArray()))

    @Test fun stateRidesOnTheStepsOwnMessage() {
        val m = run(SpeedFlags.OFF, tools(Part.ToolCall("o1", "phone_observe", "{}")))
        // 1 steps in the original message (no other context); 2 steps in the result of the observe tool, not in a separate article
        val first = m.requests[0]
        assertEquals(1, first.size)
        assertEquals("t", (first[0].parts[0] as Part.Text).text)
        val second = m.requests[1]
        assertEquals(3, second.size)
        assertEquals(Role.Tool, second.last().role)
        assertTrue(second.last().parts.first() is Part.ToolResult)
        assertTrue(second.runtimeStates().last().startsWith("Current place: app "))
    }

    @Test fun webSurfaceAlwaysShowsCurrentMode() {
        val web = com.wangzan101.ultronpro.core.cap.web.FakeWebPort()
        val go = tools(Part.ToolCall("n1", "web_navigate", """{"url":"https://shop.example.com/a"}"""))
        val desktop = run(SpeedFlags.OFF, go, web = web)
        assertTrue(desktop.requests[1].runtimeStates().last(), desktop.requests[1].runtimeStates().last().startsWith("Current place: website shop.example.com (desktop version)"))
        // Version is based on the browser's actual use at this time, without the task being checked
        web.mode = "mobile"
        val mobile = run(SpeedFlags.OFF, go, web = web)
        assertTrue(mobile.requests[1].runtimeStates().last().startsWith("Current place: website shop.example.com (mobile version)"))
    }

    @Test fun foldKeepsPinnedContextWithoutItsStaleState() {
        val b = ContextBuilder(zone = ZoneId.of("UTC"))
        fun round(i: Int) = listOf(
            Message(Role.Assistant, listOf(Part.ToolCall("c$i", "phone_tap", """♪ "target": "Button $i" ♪""")), Author.UltronPro),
            Message(Role.Tool, listOf(Part.ToolResult("c$i", """{"ok":true,"changed":true,"pad":"${"x".repeat(400)}"}""", false),
                b.runtimeState(Place.app("com.x"), null, null, i + 1, 60, 0)), Author.UltronPro),
        )
        val knowledge = b.knowledge(KnowledgeEntry("a", "Ace", Surface.Android, listOf("p.a"), emptyList(), emptyList(), null, "", "Text"), "", false)!!
        val withState = knowledge.copy(parts = knowledge.parts + b.runtimeState(Place.app("p.a"), null, null, 4, 60, 0))
        val h = listOf(Message(Role.User, listOf(Part.Text("task")), Author.UltronPro)) + (1..3).flatMap(::round) + withState + (4..30).flatMap(::round)
        val c = ContextCompressor(TOOLS).compress(h, contextTokens = 1000)
        assertTrue(c.foldedSteps > 0)
        assertTrue(knowledge in c.messages)
        // The state that left us was the ones that didn't fold
        assertEquals(30 - c.foldedSteps, c.messages.runtimeStates().size)
    }

    @Test fun systemPromptIsByteIdenticalWithinTask() = runBlocking {
        val m = FakeModel(tools(Part.ToolCall("o1", "phone_observe", "{}")), tools(Part.ToolCall("w1", "wait", """{"seconds":0.1}""")), finish)
        val systems = mutableListOf<String>()
        val model = object : com.wangzan101.ultronpro.core.model.ChatModel by m {
            override suspend fun complete(system: String, messages: List<Message>, tools: List<com.wangzan101.ultronpro.core.model.ToolSpec>): ModelReply {
                systems += system
                return m.complete(system, messages, tools)
            }
        }
        AgentLoop(model, toolDispatcher(FakeScreen()), "BASE", maxSteps = 10, clock = { 0L }, zone = ZoneId.of("UTC")).run("t")
        assertEquals(3, systems.size)
        // The first screen was set up with a cell phone set: the system hint was changed only once after that, and then the same word after
        assertEquals(2, systems.distinct().size)
        assertEquals(systems[1], systems[2])
        assertEquals("Current place: no screen or page read yet", m.requests[0].runtimeStates().single().lines()[0])
    }
}

/** All skills have been listed at the start: when the app with related skills is accessed at the front desk, the skill index will no longer be added, and the one at the start will not be changed. */
class ForegroundAddsNoSkillsIndexTest {
    @Test fun foregroundAppAddsNoSkillLines() = runBlocking {
        val catalog = com.wangzan101.ultronpro.core.learn.knowledge.GuideCatalog.loadBundled()
        val store = com.wangzan101.ultronpro.core.learn.knowledge.KnowledgeStore(com.wangzan101.ultronpro.core.learn.knowledge.KnowledgeStore.loadBundled())
        val screen = object : com.wangzan101.ultronpro.core.screen.uistate.ScreenPort by FakeScreen() {
            override suspend fun snapshot() = com.wangzan101.ultronpro.core.screen.uistate.ScreenSnapshot("s", "com.tencent.mm", emptyList(), 1080, 2400)
        }
        fun tools(vararg c: Part.ToolCall) = ModelReply(c.toList(), StopReason.ToolUse, null)
        val m = FakeModel(tools(Part.ToolCall("o1", "phone_observe", "{}")), tools(Part.ToolCall("o2", "phone_observe", "{}")),
            com.wangzan101.ultronpro.core.testing.answerReply("ok"))
        AgentLoop(m, toolDispatcher(screen, skills = catalog), "B", knowledge = store, skills = catalog).run("Look at that")
        val first = m.requests.first().filter { ContextBuilder.kindOf(it) == ContextKind.SkillsIndex }
        val last = m.requests.last().filter { ContextBuilder.kindOf(it) == ContextKind.SkillsIndex }
        assertEquals(1, first.size)
        assertEquals(first, last)
        // We believe that the body of knowledge is always added to the entry
        assertTrue(m.requests.last().any { ContextBuilder.kindOf(it) == ContextKind.AppKnowledge })
        assertTrue(ContextBuilder.bodyOf(first.single())!!.contains("- skill:messaging("))
    }
}
