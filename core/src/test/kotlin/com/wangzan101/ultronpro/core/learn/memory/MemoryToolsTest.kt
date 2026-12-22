package com.wangzan101.ultronpro.core.learn.memory

import com.wangzan101.ultronpro.core.agent.AgentLoop
import com.wangzan101.ultronpro.core.tool.execute
import com.wangzan101.ultronpro.core.agent.FakeModel
import com.wangzan101.ultronpro.core.model.ModelReply
import com.wangzan101.ultronpro.core.model.Part
import com.wangzan101.ultronpro.core.model.StopReason
import com.wangzan101.ultronpro.core.run.record.RunEvent
import com.wangzan101.ultronpro.core.run.record.RunSink
import com.wangzan101.ultronpro.core.screen.uistate.ScreenPort
import com.wangzan101.ultronpro.core.screen.uistate.ScreenSnapshot
import com.wangzan101.ultronpro.core.screen.uistate.UiElement
import com.wangzan101.ultronpro.core.tool.FakeScreen
import com.wangzan101.ultronpro.core.tool.HandBack
import com.wangzan101.ultronpro.core.tool.HandBackOutcome
import com.wangzan101.ultronpro.core.tool.ToolDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import com.wangzan101.ultronpro.core.assembly.toolDispatcher

private class MemPersistence : MemoryPersistence {
    override fun load() = emptyList<MemoryItem>()
    override fun save(items: List<MemoryItem>) {}
}

internal fun memStore(inferenceAllowed: () -> Boolean = { false }): MemoryStore {
    var seq = 0
    return MemoryStore(MemPersistence(), clock = { 1L }, ids = { "id${++seq}" }, inferenceAllowed = inferenceAllowed)
}

private var callSeq = 0
internal fun memCall(name: String, args: JsonObject = JsonObject(emptyMap())) = Part.ToolCall("mc${++callSeq}", name, args.toString())
internal fun toolReply(c: Part.ToolCall) = ModelReply(listOf(c), StopReason.ToolUse, null)
internal fun saveArgs(kind: String, content: String, quote: String) = buildJsonObject {
    put("kind", kind); put("content", content); put("quote", quote); putJsonArray("keywords") { add(kotlinx.serialization.json.JsonPrimitive("Out of the way.")) }
}
internal fun editArgs(op: String, id: String, quote: String, content: String? = null) = buildJsonObject {
    put("op", op); put("id", id); put("quote", quote); content?.let { put("content", it) }
}
internal val finishReply = com.wangzan101.ultronpro.core.testing.answerReply("ok")

@OptIn(ExperimentalCoroutinesApi::class)
class MemoryToolsTest {
    private fun dispatcher(store: MemoryStore?, utterances: UserUtterances?, screen: ScreenPort = FakeScreen()) =
        toolDispatcher(screen, memory = store, utterances = utterances)

    private fun ToolDispatcher.run(name: String, args: JsonObject) = runBlocking { execute(memCall(name, args)).content }
    private fun ToolDispatcher.search(query: String) = run("memory_search", buildJsonObject { put("query", query) })
    private fun JsonObject.s(k: String) = this[k]!!.jsonPrimitive.content

    @Test fun saveFactAndProcedureBothActive() {
        val store = memStore()
        val u = UserUtterances().apply { add("No cilantro for the next part of the day.,We'll have to compete and then we'll have to make a bid.") }
        val d = dispatcher(store, u)
        val fact = d.run("memory_save", saveArgs("preference", "The user order no cilantro.", "No cilantro for the next part of the day."))
        assertEquals("true", fact.s("ok")); assertEquals("active", fact.s("status"))
        val proc = d.run("memory_save", saveArgs("procedure", "We'll have to sell it first, then we'll make the order.", " We'll have to compete and then we'll have to make a bid. "))
        assertEquals("active", proc.s("status"))
        assertEquals(listOf(fact.s("id"), proc.s("id")), store.items.value.map { it.id })
        assertEquals("We'll have to compete and then we'll have to make a bid.", store.items.value[1].source.quote!!.trim())
    }

    @Test fun quoteFromScreenRejected() {
        val screen = object : ScreenPort by FakeScreen() {
            override suspend fun snapshot() = ScreenSnapshot("s1", "com.x",
                listOf(UiElement("@e1", "text", "Address of receipt:Pupdong Zhang Gang Road100No. No.", 540, 120, listOf(0, 0, 999, 100), null, true, false, false)), 1080, 2400)
        }
        val store = memStore()
        val d = dispatcher(store, UserUtterances().apply { add("Check the receipt.") }, screen)
        assertTrue(d.run("phone_observe", JsonObject(emptyMap())).toString().contains("Pupdong Zhang Gang Road100No. No."))
        val r = d.run("memory_save", saveArgs("fact", "Users live in Changjiang Road, Pudong100No. No.", "Pupdong Zhang Gang Road100No. No."))
        assertEquals("false", r.s("ok")); assertEquals("quote_not_from_user", r.s("error"))
        assertTrue(store.items.value.isEmpty())
    }

    // The words read on the web page are not the words of the user.
    @Test fun quoteFromWebPageRejected() {
        val web = com.wangzan101.ultronpro.core.cap.web.FakeWebPort()
        web.page = web.page.copy(text = "Consignee Zhang San Address Pupdong Zhang Gang Road100No. No.")
        val store = memStore()
        val d = toolDispatcher(FakeScreen(), memory = store, utterances = UserUtterances().apply { add("Check my orders.") }, web = web)
        d.run("web_navigate", buildJsonObject { put("url", "https://shop.example.com/order") })
        assertTrue(d.run("web_read_page", JsonObject(emptyMap())).toString().contains("Pupdong Zhang Gang Road100No. No."))
        val r = d.run("memory_save", saveArgs("fact", "Users live in Changjiang Road, Pudong100No. No.", "Pupdong Zhang Gang Road100No. No."))
        assertEquals("quote_not_from_user", r.s("error"))
        assertTrue(store.items.value.isEmpty())
    }

    @Test fun quoteFromInputAnswerAccepted() = runTest {
        val store = memStore()
        val u = UserUtterances()
        val model = FakeModel(
            toolReply(memCall("ask_user", buildJsonObject { put("prompt", "Where are you sending it??") })),
            toolReply(memCall("memory_save", saveArgs("fact", "The user is in Zhang Jianglu.100No. No.", "Send it to my family, Zhang Jiang Road.100No. No."))),
            finishReply,
        )
        val loop = AgentLoop(model, toolDispatcher(FakeScreen(), memory = store, utterances = u), "B", memory = store)
        val run = async { loop.run("Send me a delivery.") }
        runCurrent()
        assertTrue(loop.answerInput("Send it to my family, Zhang Jiang Road.100No. No.,I'll send it here."))
        run.await()
        assertEquals(listOf("The user is in Zhang Jianglu.100No. No."), store.items.value.map { it.content })
        assertTrue("Send it to my family, Zhang Jiang Road.100No. No.,I'll send it here." in u.all)
    }

    @Test fun takeoverNoteAccepted() = runTest {
        val store = memStore()
        val model = FakeModel(
            toolReply(memCall("hand_to_user", buildJsonObject { put("reason", "login"); put("message", "Please log in.") })),
            toolReply(memCall("memory_save", saveArgs("preference", "User's account account is login with a cell phone number.", "The take-out account is registered on the cell phone."))),
            finishReply,
        )
        val loop = AgentLoop(model, toolDispatcher(FakeScreen(), memory = store, utterances = UserUtterances()), "B", memory = store)
        val run = async { loop.run("Log in.") }
        runCurrent()
        loop.resumeAfterTakeover(HandBack(HandBackOutcome.complete, note = "Just log in the account number with the phone."))
        run.await()
        assertEquals(1, store.items.value.size)
    }

    // User-to-peer memory:Password、The same thing with the authentication code.,The user's demand is based on
    @Test fun userAskedSecretsAreSaved() {
        val store = memStore()
        val d = dispatcher(store, UserUtterances().apply { add("Remember my home. WiFi The password is... P@ssw0rd!") })
        val r = d.run("memory_save", saveArgs("fact", "User's WiFi The password is... P@ssw0rd!", "WiFi The password is... P@ssw0rd!"))
        assertEquals("true", r.s("ok"))
        assertEquals(listOf("User's WiFi The password is... P@ssw0rd!"), store.items.value.map { it.content })
    }

    @Test fun memoryFullReported() {
        val store = MemoryStore(MemPersistence(), { 1L }, { "x" }, limit = 0)
        val d = dispatcher(store, UserUtterances().apply { add("No more cilantro for the takeout.") })
        assertEquals("memory_full", d.run("memory_save", saveArgs("fact", "No cilantro for takeout.", "No cilantro for the takeout.")).s("error"))
    }

    @Test fun searchFindsProceduresToo() {
        val store = memStore()
        store.add(MemoryKind.preference, "No cilantro for the takeout.", listOf("Out of the way."), MemorySource("manual", atMs = 1)).getOrThrow()
        store.add(MemoryKind.procedure, "We'll have to make a deal.", listOf("Out of the way."), MemorySource("manual", atMs = 1)).getOrThrow()
        val d = dispatcher(store, UserUtterances())
        val r = d.run("memory_search", buildJsonObject { put("query", "Out of the way.") })
        val found = r["memories"]!!.jsonArray.map { it.jsonObject }
        assertEquals(setOf("No cilantro for the takeout.", "We'll have to make a deal."), found.map { it.s("content") }.toSet())
        assertTrue(found.all { it.keys == setOf("id", "kind", "content") })
    }

    @Test fun noStoreNoTools() {
        val d = toolDispatcher(FakeScreen())
        assertFalse(d.definitions().any { it.name.startsWith("memory_") })
        assertEquals("unknown_tool", d.run("memory_save", saveArgs("fact", "x", "x")).s("error"))
        // It's not available to either of them.
        assertFalse(dispatcher(memStore(), null).definitions().any { it.name.startsWith("memory_") })
        assertTrue(dispatcher(memStore(), UserUtterances()).definitions().map { it.name }.containsAll(listOf("memory_search", "memory_save", "memory_edit")))
    }

    @Test fun utterancesNormalizeWidthAndShortQuotes() {
        val u = UserUtterances().apply { add("  Mine.ＱＱThis is the number.  ") }
        assertTrue(u.contains("QQNo."))
        assertTrue(u.contains(" ＱＱNo. "))
        assertFalse(u.contains("I'm..."))
        assertFalse(u.contains("Someone else's number."))
    }

    @Test fun runRecordHasNoMemoryText() = runTest {
        val store = memStore()
        store.add(MemoryKind.preference, "The user order no cilantro.", listOf("Out of the way."), MemorySource("manual", atMs = 1)).getOrThrow()
        val events = mutableListOf<RunEvent>()
        val model = FakeModel(
            toolReply(memCall("memory_search", buildJsonObject { put("query", "Out of the way.") })),
            toolReply(memCall("memory_save", saveArgs("fact", "The user's company is in the river development area.", "The company is in the river of the river."))),
            toolReply(memCall("hand_to_user", buildJsonObject { put("reason", "login"); put("message", "Please log in.") })),
            finishReply,
        )
        val loop = AgentLoop(model, toolDispatcher(FakeScreen(), memory = store, utterances = UserUtterances()), "B",
            sink = object : RunSink { override fun event(e: RunEvent) { events += e } }, memory = store)
        val run = async { loop.run("Order me a delivery for the company.,The company is in the river of the river.") }
        runCurrent()
        loop.resumeAfterTakeover(HandBack(HandBackOutcome.complete, note = "The account number is my wife's cell phone number."))
        run.await()
        assertEquals(2, store.items.value.size)
        val tools = events.filter { it is RunEvent.ModelReply || it is RunEvent.ToolResult }.joinToString("\n") { RunEvent.encode(it) }
        for (secret in listOf("No cilantro.", "♪ The river of Zhui ♪", "My wife's cell phone number.")) assertFalse(secret, tools.contains(secret))
        assertTrue(tools.contains("preference")) // Numbering、Type
    }

    @Test fun sourceCarriesConversationAndStoreClock() {
        val store = MemoryStore(MemPersistence(), clock = { 4242L }, ids = { "s1" })
        val d = toolDispatcher(FakeScreen(), memory = store, utterances = UserUtterances().apply { add("No more cilantro for the takeout.") }, conversationId = "conv-9")
        d.run("memory_save", saveArgs("preference", "No cilantro for the user.", "No cilantro for the takeout."))
        val src = store.items.value.single().source
        assertEquals("conv-9", src.conversationId)
        assertEquals(4242L, src.atMs)
    }

    @Test fun contentDetailsFromScreenRejected() {
        val store = memStore()
        val d = dispatcher(store, UserUtterances().apply { add("Write down this address for me.,I'll send it here.") })
        val r = d.run("memory_save", saveArgs("fact", "The user's address is Pupdong Zhang Gang Road.100No. No.", "I'll send it here."))
        assertEquals("content_not_from_user", r.s("error"))
        assertTrue(store.items.value.isEmpty())
        // The specific values the user can say are fine.
        val ok = dispatcher(store, UserUtterances().apply { add("I'll send it to Zhang Jiang Road100No. No.") })
            .run("memory_save", saveArgs("fact", "The user's address is Pupdong Zhang Gang Road.100No. No.", "I'll send it to Zhang Jiang Road100No. No."))
        assertEquals("true", ok.s("ok"))
    }

    // I'll rephrase it.,I'm gonna bring it out.「Yes.」「Park」「Tastes.」This is for the「Dow、Park、Lee.、City…」Common words at the end:They're not addresses.,It's not a specific value that the user has not said.
    @Test fun ordinaryWordsThatEndLikeAPlaceNameAreNotTakenForDetails() {
        val cases = listOf(
            "Remember, I like to hang out in the park on the weekends." to "Users like to go for a walk in the park on weekends.",
            "Answer me briefly later.,I know the background." to "User already knows the background,I hope you'll be brief.",
            "Remember, I like the taste of it." to "Users like to be heavy.,Preferably a delicious dish.",
            "Remember that my place of work is west of town." to "The user's company is west of the city.",
            "Remember I work at home." to "Users usually work at home.,Very rarely.",
            "Remember I don't like shopping." to "Users don't like shopping.,I don't go to the supermarket often.",
            "Remember I changed the number." to "The user recently changed his cell phone number.",
            "Remember, I want to know more about this channel." to "The users want to know what's on this channel.,I asked where I could see it.",
        )
        for ((said, content) in cases) {
            val u = UserUtterances().apply { add(said) }
            assertEquals("$said -> $content", emptyList<String>(), u.unsupportedMemorySpecifics(content, said))
        }
        val store = memStore()
        val ok = dispatcher(store, UserUtterances().apply { add("Remember, I like to hang out in the park on the weekends.") })
            .run("memory_save", saveArgs("preference", "Users like to go for a walk in the park on weekends.", "I like to go to the park this weekend."))
        assertEquals("true", ok.s("ok"))
    }

    // The real address footage is the same as usual.:Road name、Small area name、Administrative District、The plaque.
    @Test fun realAddressFragmentsStillNeedTheUsersWords() {
        val said = "Write down this address for me.,I'll send it here."
        fun bad(content: String) = UserUtterances().apply { add(said) }.unsupportedMemorySpecifics(content, said)
        assertEquals(listOf("Zhang Jianglu"), bad("The user's receipt address is on Zhang Jiang Road."))
        assertEquals(listOf("A piñata."), bad("User lives in a tablet."))
        assertEquals(listOf("East New Zone"), bad("Users live in Punedong."))
        assertEquals(listOf("Happiness Village"), bad("The user's home is in Happiness Village."))
        assertEquals(listOf("Vanco District"), bad("Users live in the Vanco subdistrict."))
        assertTrue(bad("Users live near People's Road.,I go to the park often.").contains("People's Road"))
        // And it's also a place name suffix for the common word.、Follow the position behind the real names.:And so on.
        assertEquals(listOf("Anne Street."), bad("Users live on Changan Street."))
        assertEquals(listOf("Fook Home."), bad("Users live in happy homes."))
        assertEquals(listOf("Trade building"), bad("Users work in the National Trade Building."))
        assertEquals(listOf("Fukucang"), bad("Users live in happy communities"))
        assertTrue(bad("Users often go to shops on People's Road.").contains("People's Road"))
        // The administrative division goes straight behind the agency name.:Open the image.「Citizens」「Distinction」「It's not a problem.」「Villagers」,Place names are always calculated.
        assertEquals(listOf("Nanjing City"), bad("Users work at the Nanjing City Civil Administration."))
        assertEquals(listOf("The Sun-yang district."), bad("Users work at the Sunset Division."))
        assertEquals(listOf("Guangdong Province"), bad("Users work in the Guangdong Department of Business"))
        assertEquals(listOf("Lee Kamura."), bad("Users worked on the Lee Villagers Committee."))
        // Here.「All the way.」「Road」「Mountain」The real names at the end.
        assertEquals(listOf("You're a good guy."), bad("Users' companies are on the way to technology."))
        assertEquals(listOf("Poshan."), bad("The user lives in Poshan."))
        assertEquals(listOf("The main road."), bad("Users live on the main road."))
        assertTrue(bad("The user's home is at Zhang Gang Road.").contains("Zhang Jianglu"))
        assertTrue(bad("The user lives in Lee's village.").contains("Lee Kamura."))
        assertTrue("3" in bad("User lives3Building"))
        // The user said it was a receipt.
        val own = "Remember I live in the Zhang Gang Road."
        assertEquals(emptyList<String>(), UserUtterances().apply { add(own) }.unsupportedMemorySpecifics("Users live in the Zhang Gang Road", own))
    }

    // The rule is not to receive an answer to this article.,It's not a malfunction.:The result indicates no consecutive failure,It's still not recoverable.(Don't try the same one again.)
    @Test fun rulesBasedRefusalsDoNotCountAsOperationFailures() {
        val store = memStore()
        val d = dispatcher(store, UserUtterances().apply { add("Write down this address for me.,I'll send it here.") })
        val notSaid = d.run("memory_save", saveArgs("fact", "The user's address is Pupdong Zhang Gang Road.100No. No.", "I'll send it here."))
        val badQuote = d.run("memory_save", saveArgs("fact", "People like tea.", "It says on the screen that you like tea."))
        for (r in listOf(notSaid, badQuote)) {
            assertEquals("false", r.s("ok"))
            assertEquals("false", r.s("counts_as_failure"))
            assertEquals("false", r.s("recoverable"))
        }
        assertEquals("content_not_from_user", notSaid.s("error"))
        assertEquals("quote_not_from_user", badQuote.s("error"))
        assertTrue(store.items.value.isEmpty())
    }

    // And then you'll come back as you're not.:First time I'm answering.,Second run-down is a failure.(The model didn't listen.「Don't try again.」)
    @Test fun repeatingARefusedSaveCountsAsAFailure() {
        val d = dispatcher(memStore(), UserUtterances().apply { add("Write down this address for me.,I'll send it here.") })
        val args = saveArgs("fact", "The user's address is Pupdong Zhang Gang Road.100No. No.", "I'll send it here.")
        assertEquals("false", d.run("memory_save", args).s("counts_as_failure"))
        val again = d.run("memory_save", args)
        assertEquals("content_not_from_user", again.s("error"))
        assertFalse(again.containsKey("counts_as_failure"))
        // - What?,It's the first time.
        assertEquals("false", d.run("memory_save", saveArgs("fact", "The user's address is Pupdong Zhang Gang Road.200No. No.", "I'll send it here.")).s("counts_as_failure"))
    }

    // I'm changing it.、I've got to take all the usual statements I have to delete.(「Make it simpler.」「Just a little bit.」「Merge」「Get rid of it.」);I said no.、I was just asking.、No mention of a new one.
    @Test fun everydayWaysOfAskingToEditAreRecognised() {
        fun attempt(said: String, op: String): JsonObject {
            val store = memStore()
            val item = store.add(MemoryKind.preference, "The user order no cilantro.", listOf("Out of the way."), MemorySource("manual", atMs = 1)).getOrThrow().item
            val d = dispatcher(store, UserUtterances().apply { add(said) })
            d.search("Out of the way.")
            return d.run("memory_edit", editArgs(op, item.id, said, if (op == "update") "The user order no cilantro." else null))
        }
        for (ask in listOf(
            "Make the takeout a little simpler.", "Make the takeout short.", "The takeout.", "The takeout.", "I'll merge these takeout into one.",
            "Clean up the takeout memory.", "I'll replace the takeout with the new one.", "Change the takeout.", "Please shorten the takeaway memory", "Rewrite that memory",
            // 「Can you change it?」「Do you want to change it?」It's asking it to change.,It's not that I can't change.
            "Can you make that one simple?", "Can we get the takeout short?",
        )) assertEquals(ask, "true", attempt(ask, "update").s("ok"))
        for (ask in listOf("- Get the takeout.", "Take the takeout off.", "Clear the takeout.", "Don't leave the takeout.,Remove it.", "Erase the takeaway memory", "Can you delete the takeout?")) {
            assertEquals(ask, "true", attempt(ask, "delete").s("ok"))
        }
        for (no in listOf("Don't change the takeout.", "Don't change the takeout.", "We'll talk about the takeout one day.", "Remember the takeout?", "Don't change the takeaway memory",
            "If I say make the takeout simple,,How would you change it??")) {
            assertEquals(no, "edit_not_requested", attempt(no, "update").s("error"))
        }
        for (no in listOf("Don't delete the takeout.", "Don't take the takeout.", "If I say delete the memory of the takeout,,What will you do with it??Explain first.,Do Not Execute。",
            "If I asked you to delete that memory, what would you do?")) {
            assertEquals(no, "edit_not_requested", attempt(no, "delete").s("error"))
        }
        // The conditional sentence itself is the content to be written down.、I'm not asking.「What would you do?」:Change it.
        assertEquals("true", attempt("Change the takeout to:If I say the same thing,,Just don't want the cilantro.", "update").s("ok"))
    }

    // The sentence also reads the Japanese comma.、Arabic commas and question marks:Only the last sentence is pressed when quoting the last sentence.
    @Test fun clauseEndsIncludeJapaneseAndArabicPunctuation() {
        fun clauses(said: String, quote: String) = UserUtterances().apply { add(said) }.quotedClauses(quote).single().map { it.trim() }
        assertEquals(listOf("It's a tan."), clauses("I'm in the middle of nowhere.、It's a tan.", "It's a tan."))
        assertEquals(listOf("واحفظ عنواني"), clauses("لا تحفظ رقمي، واحفظ عنواني", "واحفظ عنواني"))
        assertEquals(listOf("احفظ رقمي الجديد"), clauses("هل تتذكر عنواني؟ احفظ رقمي الجديد", "احفظ رقمي الجديد"))
    }

    // The rest of the language is determined by the tool entrance.:Spanish、The Turkish version of the deletion;I said I wouldn't.、Just asking what it's gonna do.
    @Test fun editsInOtherLanguagesGoThroughTheTool() {
        fun attempt(said: String, op: String): JsonObject {
            val store = memStore()
            val item = store.add(MemoryKind.preference, "The user order no cilantro.", listOf("Out of the way."), MemorySource("manual", atMs = 1)).getOrThrow().item
            val d = dispatcher(store, UserUtterances().apply { add(said) })
            d.search("Out of the way.")
            return d.run("memory_edit", editArgs(op, item.id, said, if (op == "update") "The user order no cilantro." else null))
        }
        assertEquals("true", attempt("Cambia el recuerdo del pedido de comida", "update").s("ok"))
        assertEquals("true", attempt("Borra el recuerdo del pedido de comida", "delete").s("ok"))
        assertEquals("true", attempt("O kaydı sil", "delete").s("ok"))
        assertEquals("edit_not_requested", attempt("No borres el recuerdo del pedido de comida", "delete").s("error"))
        assertEquals("edit_not_requested", attempt("لا تحذف العنوان", "delete").s("error"))
        assertEquals("edit_not_requested", attempt("Handcuffs.「The memory of the Republic is cut off.」- You're right.、Zenium", "delete").s("error"))
    }

    // 「Make that one simple.」:The address that was in the entry.、Take the numbers.,Not new.;The other ones are still not accepted.
    @Test fun rewordingAnEntryMayKeepTheDetailsItAlreadyHas() {
        val store = memStore()
        val item = store.add(MemoryKind.fact, "Users are often in Zhang Jianglu.100I'll take it up near the number.,A week. 3 Number of times", listOf("Out of the way.", "Meituan"), MemorySource("manual", atMs = 1)).getOrThrow().item
        val d = dispatcher(store, UserUtterances().apply { add("Make the takeout a little simpler.") })
        d.search("Out of the way.")
        val shorter = d.run("memory_edit", editArgs("update", item.id, "Make the takeout a little simpler.", "Users often order Zhang Jianglu100No. No. No. No.,Weekly 3 Number of times"))
        assertEquals("true", shorter.s("ok"))
        assertEquals("Users often order Zhang Jianglu100No. No. No. No.,Weekly 3 Number of times", store.items.value.single().content)
        // I didn't.、The user didn't say anything about this round.:No, I'm not.,Do not move entry
        val added = d.run("memory_edit", editArgs("update", item.id, "Make the takeout a little simpler.", "Users often order Zhang Jianglu100# And the Avenue of the Century #200No. No. No. No."))
        assertEquals("content_not_from_user", added.s("error"))
        assertEquals("Users often order Zhang Jianglu100No. No. No. No.,Weekly 3 Number of times", store.items.value.single().content)
        // It's what's in the keyword.
        val args = buildJsonObject {
            put("op", "update"); put("id", item.id); put("quote", "Make the takeout a little simpler."); put("content", "Users often order Zhang Jianglu100No. No. No. No.")
            putJsonArray("keywords") { add(kotlinx.serialization.json.JsonPrimitive("Meituan")) }
        }
        assertEquals("true", d.run("memory_edit", args).s("ok"))
    }

    // UltronPro It's the one that's rewritten.;The user said the story himself.,It's a user's word.
    @Test fun rewordingUltronProsOwnConclusionKeepsItMarkedAsSuch() {
        val store = memStore(inferenceAllowed = { true })
        val item = store.add(MemoryKind.fact, "Users are often in Zhang Jianglu.100I'll take it up near the number.", listOf("Out of the way."),
            MemorySource(MemoryContext.INFERRED, "You'll have to summarize some of the notes for your memory.", atMs = 1)).getOrThrow().item
        val d = dispatcher(store, UserUtterances().apply { add("Make the takeout a little simpler."); add("I'll change the takeout to my regular century road.200No. No. No. No.") })
        d.search("Out of the way.")
        assertEquals("true", d.run("memory_edit", editArgs("update", item.id, "Make the takeout a little simpler.", "Users often order Zhang Jianglu100No. No. No. No.")).s("ok"))
        assertEquals(MemoryContext.INFERRED, store.items.value.single().source.type)
        assertEquals("true", d.search("Out of the way.")["memories"]!!.jsonArray.single().jsonObject.s("inferred"))
        // The user himself said something new.:This one is now spoken by the user.
        assertEquals("true", d.run("memory_edit", editArgs("update", item.id, "I'll change the takeout to my regular century road.200No. No. No. No.", "Users often call for century Avenue.200No. No. No. No.")).s("ok"))
        assertEquals("user_said", store.items.value.single().source.type)
    }

    // And so is changing memories.:I don't know what to change.、The new content contains specific values that the user has not said.,It's all a response to this article.,Does not count consecutive failures
    @Test fun refusedEditsDoNotCountAsOperationFailuresEither() {
        val store = memStore()
        val item = store.add(MemoryKind.fact, "User home, Pudong", listOf("Address"), MemorySource("manual", atMs = 1)).getOrThrow().item
        val d = dispatcher(store, UserUtterances().apply { add("That's not the address."); add("Change that address to where I live now.") })
        assertTrue(item.id in d.search("Address").toString())
        val notAsked = d.run("memory_edit", editArgs("update", item.id, "That's not the address.", "Zhang Jiang, user home"))
        val notSaid = d.run("memory_edit", editArgs("update", item.id, "Change that address to where I live now.", "The user lives in Zhang Jiang Road.100No. No."))
        assertEquals("edit_not_requested", notAsked.s("error"))
        assertEquals("content_not_from_user", notSaid.s("error"))
        for (r in listOf(notAsked, notSaid)) {
            assertEquals("false", r.s("counts_as_failure"))
            assertEquals("false", r.s("recoverable"))
        }
        assertTrue("The change is,「No change.」,No, it's not.「It's not here.」", "Nothing was changed" in notSaid.s("message"))
        assertEquals("User home, Pudong", store.items.value.single().content)
        // The real troubles are as usual.:I've never searched it before.,It's not the right way to use it.,The model should be re-extended.
        val missing = d.run("memory_edit", editArgs("update", "nope", "Change that address to where I live now.", "Zhang Jiang, user home"))
        assertEquals("not_found", missing.s("error"))
        assertFalse(missing.containsKey("counts_as_failure"))
    }

    // ---- 「Jean. UltronPro I'll put it all together.」:Open it.、The user has been able to remember it for the first time.,Record content with values that the user has not mentioned,Source Mark UltronPro Summarized. ----

    private val askedToSum = "Let's see what kind of person I am, according to today's news.,And then write something you think is right into your memory."

    @Test fun ownConclusionsAreSavedAsInferredWhenAllowedAndAsked() {
        val store = memStore(inferenceAllowed = { true })
        val d = dispatcher(store, UserUtterances().apply { add(askedToSum) })
        val r = d.run("memory_save", saveArgs("fact", "Users are often active around Zhang Jiang Road.,Weekly 3 - I'm not a good guy.", "Write something you think is right in your memory."))
        assertEquals("true", r.s("ok"))
        assertEquals("true", r.s("inferred"))
        assertTrue(r.s("note").contains("not as something the user said"))
        val item = store.items.value.single()
        assertEquals(MemoryContext.INFERRED, item.source.type)
        // The quote from the user's request.
        assertEquals("Write something you think is right in your memory.", item.source.quote)
    }

    // Close it.(Default)I'll take it as usual.:The old rules are the same upriver.
    @Test fun ownConclusionsAreRefusedByDefault() {
        val store = memStore()
        val r = dispatcher(store, UserUtterances().apply { add(askedToSum) })
            .run("memory_save", saveArgs("fact", "Users are often active around Zhang Jiang Road.", "Write something you think is right in your memory."))
        assertEquals("content_not_from_user", r.s("error"))
        assertEquals("false", r.s("counts_as_failure"))
        assertTrue(store.items.value.isEmpty())
    }

    // Switches are read every time they are saved:User changes on page are effective
    @Test fun theSwitchIsReadOnEverySave() {
        var on = false
        val store = memStore(inferenceAllowed = { on })
        val d = dispatcher(store, UserUtterances().apply { add(askedToSum) })
        val args = saveArgs("fact", "Users are often active around Zhang Jiang Road.", "Write something you think is right in your memory.")
        assertEquals("content_not_from_user", d.run("memory_save", args).s("error"))
        on = true
        assertEquals("true", d.run("memory_save", args).s("ok"))
        on = false
        assertEquals("content_not_from_user", d.run("memory_save", saveArgs("fact", "Users work on Putumn Avenue.", "Write something you think is right in your memory.")).s("error"))
        assertEquals(1, store.items.value.size)
    }

    // It's just a collection.「Summarized.」:The user's own words are the same as the user's.,Unsumed Tags
    @Test fun whatTheUserSaidStaysUserSaidWithTheSwitchOn() {
        val store = memStore(inferenceAllowed = { true })
        val r = dispatcher(store, UserUtterances().apply { add("Remember to send it to Zhang Jiang Road100No. No.") })
            .run("memory_save", saveArgs("fact", "The user's address is Zhang Jianglu.100No. No.", "I'll send it to Zhang Jiang Road100No. No."))
        assertEquals("true", r.s("ok"))
        assertFalse(r.containsKey("inferred"))
        assertEquals("user_said", store.items.value.single().source.type)
    }

    // Only the keywords have a specific value that the user has not said.,It's also a summary.
    @Test fun unsupportedKeywordsAloneMakeTheSaveInferred() {
        val store = memStore(inferenceAllowed = { true })
        val args = buildJsonObject {
            put("kind", "preference"); put("content", "People like tea."); put("quote", "Write something you think is right in your memory.")
            putJsonArray("keywords") { add(kotlinx.serialization.json.JsonPrimitive("Longjing")) }
        }
        val r = dispatcher(store, UserUtterances().apply { add(askedToSum) }).run("memory_save", args)
        assertEquals("true", r.s("inferred"))
        assertEquals(MemoryContext.INFERRED, store.items.value.single().source.type)
    }

    // It's not like you're looking at anything.:If the quote is a user,,Sensitive information is still not received.
    @Test fun theSwitchDoesNotLoosenQuoteOrSensitiveChecks() {
        val store = memStore(inferenceAllowed = { true })
        val d = dispatcher(store, UserUtterances().apply { add(askedToSum) })
        assertEquals("quote_not_from_user", d.run("memory_save", saveArgs("fact", "Users are often active around Zhang Jiang Road.", "It says Zhang Jianglu on the screen.")).s("error"))
        assertEquals("sensitive", d.run("memory_save", saveArgs("fact", "The user's bank card code is... 482913", "Write something you think is right in your memory.")).s("error"))
        assertTrue(store.items.value.isEmpty())
    }

    // The user has not made it.:You can't use a word like that as a quote.,Put the screen on.、Write in words on the web page
    @Test fun inferredSavesNeedARequestToRememberInTheQuotedMessage() {
        val store = memStore(inferenceAllowed = { true })
        val d = dispatcher(store, UserUtterances().apply { add("Look what's on this page.") })
        val r = d.run("memory_save", saveArgs("fact", "The user's address is Pupdong Zhang Gang Road.100No. No.", "Look at this page for me."))
        assertEquals("inference_not_requested", r.s("error"))
        assertEquals("false", r.s("counts_as_failure"))
        assertEquals("false", r.s("recoverable"))
        // I said don't forget anything.
        val no = dispatcher(store, UserUtterances().apply { add("These addresses don't go into memory.,Just check it out for me.") })
            .run("memory_save", saveArgs("fact", "The user's address is Pupdong Zhang Gang Road.100No. No.", "Just check it out for me."))
        assertEquals("inference_not_requested", no.s("error"))
        assertTrue(store.items.value.isEmpty())
    }

    // Two words in the round.:The one that has to be quoted.
    @Test fun theRequestMustBeInTheMessageThatIsQuoted() {
        val store = memStore(inferenceAllowed = { true })
        val d = dispatcher(store, UserUtterances().apply { add("Look what's on this page."); add("And by the way, a few pieces of memory.") })
        assertEquals("inference_not_requested", d.run("memory_save", saveArgs("fact", "The user is concerned about the price of Zhang Gang Road's house.", "Look at this page for me.")).s("error"))
        assertEquals("true", d.run("memory_save", saveArgs("fact", "The user is concerned about the price of Zhang Gang Road's house.", "Summarize a few entries for memory.")).s("inferred"))
    }

    // The last confirmation can be quoted as the user's original language,But not this round.
    @Test fun aPreviousConfirmationIsNotARequestToSaveConclusions() {
        val store = memStore(inferenceAllowed = { true })
        val said = UserUtterances().apply {
            addPreviousConfirmation("Okay.,Remember that.", "I suggest you write down this address.,What do you think??", "succeeded")
            add("Keep going.")
        }
        val r = dispatcher(store, said).run("memory_save", saveArgs("fact", "The user lives in Zhang Jiang Road.100No. No.", "Okay.,Remember that."))
        assertEquals("inference_not_requested", r.s("error"))
        assertTrue(store.items.value.isEmpty())
    }

    // Chinese、It's in English that he can remember the words.(Capitalise sentence、I'll give you the bending quote.);If you don't...、I said I'd keep it in mind.。
    // The rest of the language is in the MemoryRequestsTest It's been in there by species.,Just a few confirmations, same as the tool entrance.
    @Test fun requestsToRememberAreRecognisedInEveryInterfaceLanguage() {
        fun save(said: String, quote: String = said): JsonObject =
            dispatcher(memStore(inferenceAllowed = { true }), UserUtterances().apply { add(said) })
                .run("memory_save", saveArgs("fact", "Users are often active around Zhang Jiang Road.", quote))
        val asks = listOf(
            "I'm not sure what I'm like today.,And write.,And then write something you think is right into your memory.", "You take a summary and write it down.", "I need some of my memories.",
            "Put your weight in your memory.", "Don't forget this.", "Can you help me remember this?", "Remember whatever you think matters about me", "Save a few notes about my habits",
            "Please add what matters to your memory",
            // Several short sentences that users will pass after they have been rejected
            "Then remember.", "Save it.,It's okay.", "All these are on the list.", "Save it.",
            // - Let me remember.,It's just the same thing.:The whole sentence.,Let the half of the sentence count.
            "Summarize a few entries for memory.,Don't remember my cell phone.", "Save a summary of my habits, but don't save my phone number",
            "Don't get me wrong.,Remember this.", "Don't forget to write these down.",
            // Japanese、Korean、Spanish、It's in Russian.
            "The contents of the article are in the middle.", "지금까지 내용을 정리해서 기억해 줘", "Recuerda lo que creas importante sobre mí", "Запомни, что считаешь важным обо мне",
        )
        for (ask in asks) assertTrue("$ask -> ${save(ask)}", save(ask).toString().contains("\"inferred\":true"))
        val plain = listOf(
            "Help me see what's in the chat record.", "Does this address exist?,Check it out.", "I don't remember.,Check it out.", "What is on this page?",
            "Don't remember that.,Just check it out for me.", "Don't save it.,I'll think about it.", "Don't put this in there.", "Don't you need to remember.",
            // Just mention「Memory」「memory」That's not a word to remember.
            "How do you work with your memory function??", "This page has a memory error; explain what it means.", "Do you remember what I said yesterday?",
            // Don't remember.:Quote、I'll give you all the bending quotes.
            "Don't remember any of this", "Don’t remember any of this", "Please do not save anything from this page",
            // The rest of the language is not to be remembered.
            "The information is in the middle of the memory.", "이 정보는 기억하지 마세요", "No guardes nada de esta página", "Не сохраняй эту информацию",
        )
        for (p in plain) assertTrue("$p -> ${save(p)}", save(p).toString().contains("inference_not_requested"))
        // The one that's not to be remembered.:The last part.「Remember.」You can't lend it to me.;I'm not taking that part of the quote.
        val mixed = "Don't write down my address.,Remember I like tea."
        assertEquals("inference_not_requested", save(mixed, "Don't write down my address.").s("error"))
        assertTrue(save(mixed, "Remember I like tea.").toString().contains("\"inferred\":true"))
        assertEquals("inference_not_requested", save("Don't save my address. Remember that I like tea.", "Don't save my address").s("error"))
    }

    // When we find out, we'll mark out which ones are summarized.;In the material for verification.,They're the facts that the tool found.,Not counting the facts from the user.
    @Test fun inferredMemoriesAreMarkedInSearchAndKeptOutOfUserFacts() {
        val store = memStore(inferenceAllowed = { true })
        store.add(MemoryKind.preference, "The user order no cilantro.", listOf("Out of the way."), MemorySource("manual", atMs = 1)).getOrThrow()
        val d = dispatcher(store, UserUtterances().apply { add(askedToSum) })
        d.run("memory_save", saveArgs("fact", "The user always orders the delivery from Zhang Gang Road.", "Write something you think is right in your memory."))
        val found = d.search("Out of the way.")
        val rows = found["memories"]!!.jsonArray.map { it.jsonObject }
        assertEquals(2, rows.size)
        assertEquals("true", rows.single { "Zhang Jianglu" in it.s("content") }.s("inferred"))
        assertFalse(rows.single { "Quisine." in it.s("content") }.containsKey("inferred"))
        val obs = com.wangzan101.ultronpro.core.general.MemorySearch.observations(
            buildJsonObject { put("query", "Out of the way.") }, com.wangzan101.ultronpro.core.tool.ToolExecution(found), com.wangzan101.ultronpro.core.tool.EvidenceLog())
        val said = obs.single { it.kind == com.wangzan101.ultronpro.core.screen.observation.ObsKind.UserSaid }
        val own = obs.single { it.kind == com.wangzan101.ultronpro.core.screen.observation.ObsKind.Fact }
        assertTrue("Quisine." in said.text); assertFalse("Zhang Jianglu" in said.text)
        assertTrue("Zhang Jianglu" in own.text); assertTrue("It's not what the users say." in own.text); assertFalse("Quisine." in own.text)
    }

    @Test fun previousConfirmationDoesNotWeakenCurrentQuoteChecks() {
        val store = memStore()
        val said = UserUtterances().apply {
            addPreviousConfirmation("Okay.，My family lives in Zhang Jiang Road.100No. No.", "I suggest you remember this address.，What do you think??", "succeeded")
            add("Remember this.")
        }
        val result = dispatcher(store, said).run("memory_save", saveArgs("fact", "The user lives in Zhang Jiang Road.100No. No.", "Remember this."))
        assertEquals("content_not_from_user", result.s("error"))
        assertTrue(store.items.value.isEmpty())
    }

    // The last round is definitely registered in the other interface languages as well.(The statement is... MemoryConfirmations.kt):Save in the late round、The last round of confirmations is no longer rejected.
    @Test fun previousConfirmationIsRecognisedInOtherLanguages() {
        val cases = listOf(
            // - I'm in.、Zhang Jiang Road100No. No. No. / Homes。(No question mark questions.)
            Triple("- I'm in.、Zhang Jiang Road100No. No. No.", "Homes。", "Zhang Jiang Road100No. No. No." to "Zhang Jianglu is in the residence of Zhang Zhang Zhang100No. No."),
            // نعم، رقم المنزل 100 / هل أحفظ هذا العنوان؟(Arabic question mark)
            Triple("نعم، رقم المنزل 100", "هل أحفظ هذا العنوان؟", "رقم المنزل 100" to "The user's door plate is100"),
        )
        for ((confirmation, proposal, saved) in cases) {
            val (quote, content) = saved
            val store = memStore()
            val said = UserUtterances().apply { addPreviousConfirmation(confirmation, proposal, "succeeded"); add("Write it down.") }
            val r = dispatcher(store, said).run("memory_save", saveArgs("fact", content, quote))
            assertTrue("$confirmation -> $r", r["error"] == null)
            assertEquals(confirmation, 1, store.items.value.size)
        }
    }

    private fun saveWith(said: String, content: String, quote: String, keywords: List<String> = emptyList()): JsonObject {
        val args = buildJsonObject {
            put("kind", "fact"); put("content", content); put("quote", quote)
            putJsonArray("keywords") { keywords.forEach { add(kotlinx.serialization.json.JsonPrimitive(it)) } }
        }
        return dispatcher(memStore(), UserUtterances().apply { add(said) }).run("memory_save", args)
    }

    @Test fun separatedAndChineseDigitsChecked() {
        assertEquals("true", saveWith("My phone is...13800138000", "The phone number of the user is... 138 0013 8000", "My phone is...13800138000").s("ok"))
        assertEquals("content_not_from_user", saveWith("Remember my phone.", "The phone number of the user is... 138-0013-8001", "Remember my phone.").s("error"))
        assertEquals("content_not_from_user", saveWith("Remember my sign number.", "The user's door number is 108.", "Remember my sign number.").s("error"))
        assertEquals("true", saveWith("My name is...1008", "The user's home number is 108.", "My name is...1008").s("ok"))
        assertEquals("true", saveWith("My number is 108", "The user's door number is...1008", "My number is 108").s("ok"))
    }

    @Test fun placeNamesAndKeywordsChecked() {
        assertEquals("content_not_from_user", saveWith("I'll send it to my house.", "The user is in the Tuntons.", "I'll send it to my house.").s("error"))
        assertEquals("content_not_from_user", saveWith("I'll send it to my house.", "The user's receipt address is at home.", "I'll send it to my house.", listOf("Zhang Jianglu100No. No.")).s("error"))
        // The third person says the transposition itself is not copied from the screen.
        assertEquals("true", saveWith("I have a cat in my house.", "The user has a cat in his house.", "I have a cat in my house.").s("ok"))
    }

    @Test fun utterancesClearedAtRunStart() = runTest {
        val u = UserUtterances().apply { add("What you said on your last mission.") }
        val store = memStore()
        AgentLoop(FakeModel(finishReply), toolDispatcher(FakeScreen(), memory = store, utterances = u), "B", memory = store).run("This mission.")
        assertEquals(listOf("This mission."), u.all)
    }

    @Test fun savedEventEmitted() = runTest {
        val store = memStore()
        val events = mutableListOf<RunEvent>()
        val model = FakeModel(toolReply(memCall("memory_save", saveArgs("procedure", "We'll have to make a deal.", "We'll have to make a deal."))), finishReply)
        AgentLoop(model, toolDispatcher(FakeScreen(), memory = store, utterances = UserUtterances()), "B",
            sink = object : RunSink { override fun event(e: RunEvent) { events += e } }, memory = store).run("Remember.:We'll have to make a deal.")
        assertEquals(listOf(RunEvent.MemorySaved(0, "id1", "procedure", "active")), events.filterIsInstance<RunEvent.MemorySaved>().map { it.copy(atMs = 0) })
    }

    @Test fun updateAndDeleteUseStableIdAndKeepUndoableRecords() {
        val store = memStore()
        val original = store.add(MemoryKind.preference, "The user order no cilantro.", listOf("Out of the way."), MemorySource("manual", atMs = 1)).getOrThrow().item
        val said = UserUtterances().apply {
            add("Change the takeout to a later takeout without cissor and onions.")
            add("And then we'll erase that memory.")
        }
        val d = dispatcher(store, said)
        d.search("Out of the way.")
        val updated = d.run("memory_edit", editArgs("update", original.id, "Change the takeout to a later takeout without cissor and onions.", "The user order no cilantro and no onions."))
        assertEquals("true", updated.s("ok")); assertEquals("update", updated.s("op")); assertEquals(original.id, updated.s("id"))
        assertEquals("The user order no cilantro and no onions.", store.items.value.single().content)
        assertEquals(original.content, store.items.value.single().replaces)
        assertEquals("Change the takeout to a later takeout without cissor and onions.", store.items.value.single().source.quote)

        val deleted = d.run("memory_edit", editArgs("delete", original.id, "And then we'll erase that memory."))
        assertEquals("true", deleted.s("ok")); assertEquals("true", deleted.s("deleted"))
        assertTrue(store.items.value.isEmpty())
        assertEquals(listOf(NoteKind.updated, NoteKind.forgot), MemoryExtractor.notes(d.savedChanges).map { it.kind })
        assertTrue(store.undo((d.savedChanges[1] as Change.Forgot).undoToken))
        assertTrue(store.undo((d.savedChanges[0] as Change.Updated).undoToken))
        assertEquals(listOf(original), store.items.value)
    }

    @Test fun editRequiresCurrentExplicitRequest() {
        val store = memStore()
        val item = store.add(MemoryKind.fact, "User home, Pudong", emptyList(), MemorySource("manual", atMs = 1)).getOrThrow().item
        val said = UserUtterances().apply {
            addPreviousConfirmation("Yeah.，Okay.，Zhui", "I suggest you call me Zhisai.，What do you think??", "succeeded")
            add("Zhang Jiang, user home")
            add("Don't delete that memory.")
            add("Don't change that memory.")
            add("Don't forget that memory.")
        }
        val d = dispatcher(store, said)
        d.search("Pudong!")
        val oldQuote = d.run("memory_edit", editArgs("delete", item.id, "Yeah.，Okay.，Zhui"))
        assertEquals("quote_not_from_user", oldQuote.s("error"))
        val noRequest = d.run("memory_edit", editArgs("update", item.id, "Zhang Jiang, user home", "Zhang Jiang, user home"))
        assertEquals("edit_not_requested", noRequest.s("error"))
        for ((op, quote) in listOf(
            "delete" to "Don't delete that memory.",
            "delete" to "Remove that memory.",
            "update" to "Don't change that memory.",
            "update" to "Change that memory.",
            "delete" to "Don't forget that memory.",
        )) {
            val negated = d.run("memory_edit", editArgs(op, item.id, quote, if (op == "update") "Zhang Jiang, user home" else null))
            assertEquals(quote, "edit_not_requested", negated.s("error"))
        }
        assertEquals(listOf(item), store.items.value)
        assertTrue(d.savedChanges.isEmpty())
    }

    @Test fun editMissingIdDoesNothing() {
        val store = memStore()
        val d = dispatcher(store, UserUtterances().apply { add("Remove that memory.") })
        d.search("Cannot initialise Evolution's mail component.")
        val result = d.run("memory_edit", editArgs("delete", "missing", "Remove that memory."))
        assertEquals("not_found", result.s("error"))
        assertTrue(d.savedChanges.isEmpty())
    }

    @Test fun editRequiresIdInLatestSearchCandidates() {
        val store = memStore()
        val first = store.add(MemoryKind.fact, "The user order no cilantro.", listOf("Out of the way."), MemorySource("manual", atMs = 1)).getOrThrow().item
        val second = store.add(MemoryKind.fact, "User home, Pudong", listOf("Address"), MemorySource("manual", atMs = 1)).getOrThrow().item
        val original = store.items.value
        val d = dispatcher(store, UserUtterances().apply { add("Remove that memory.") })

        val noSearch = d.run("memory_edit", editArgs("delete", first.id, "Remove that memory."))
        assertEquals("not_found", noSearch.s("error"))
        assertEquals(original, store.items.value)

        d.search("No match.")
        val emptySearch = d.run("memory_edit", editArgs("delete", first.id, "Remove that memory."))
        assertEquals("not_found", emptySearch.s("error"))
        assertEquals(original, store.items.value)

        d.search("Out of the way.")
        val notCandidate = d.run("memory_edit", editArgs("delete", second.id, "Remove that memory."))
        assertEquals("not_found", notCandidate.s("error"))
        assertEquals(original, store.items.value)
        assertTrue(d.savedChanges.isEmpty())
    }

    // Both memories.「Shanghai」:I can find two by that word.(I couldn't find any of them before.),And narrow down by more specific words.,You can delete the user's finger.
    @Test fun searchFindsEveryMemorySharingTheWordSoEditsCanTargetOne() {
        val store = memStore()
        val home = store.add(MemoryKind.fact, "Users live in Zhang Jiang, Shanghai", emptyList(), MemorySource("manual", atMs = 1)).getOrThrow().item
        val food = store.add(MemoryKind.preference, "The users like Shanghai food.", emptyList(), MemorySource("manual", atMs = 1)).getOrThrow().item
        val said = "Remove that memory of the address."
        val d = dispatcher(store, UserUtterances().apply { add(said) })

        val shared = d.search("Shanghai")["memories"]!!.jsonArray.map { it.jsonObject.s("id") }
        assertEquals(setOf(home.id, food.id), shared.toSet())
        val address = d.search("I live in Shanghai.")["memories"]!!.jsonArray.map { it.jsonObject.s("id") }
        assertEquals(listOf(home.id), address)

        assertEquals("true", d.run("memory_edit", editArgs("delete", home.id, said)).s("ok"))
        assertEquals(listOf(food), store.items.value)
    }

    @Test fun multipleCandidatesNeedExactIdInCurrentQuote() {
        val store = memStore()
        val first = store.add(MemoryKind.fact, "User home, Pudong", listOf("Address"), MemorySource("manual", atMs = 1)).getOrThrow().item
        val second = store.add(MemoryKind.fact, "Zhang Jiang, user home", listOf("Address"), MemorySource("manual", atMs = 1)).getOrThrow().item
        val generic = "Remove that memory."
        val exact = "- Put it on. ${first.id} The memory was erased."
        val d = dispatcher(store, UserUtterances().apply { add(generic); add(exact) })
        d.search("Address")

        val ambiguous = d.run("memory_edit", editArgs("delete", first.id, generic))
        assertEquals("ambiguous_target", ambiguous.s("error"))
        assertEquals(listOf(first, second), store.items.value)
        assertTrue(d.savedChanges.isEmpty())

        val deleted = d.run("memory_edit", editArgs("delete", first.id, exact))
        assertEquals("true", deleted.s("ok"))
        assertEquals(listOf(second), store.items.value)
        assertEquals(1, d.savedChanges.size)
    }

    @Test fun editRunRecordKeepsOperationButNoMemoryText() = runTest {
        val store = memStore()
        val item = store.add(MemoryKind.fact, "The user thinks the old name is bad.", emptyList(), MemorySource("manual", atMs = 1)).getOrThrow().item
        val events = mutableListOf<RunEvent>()
        val model = FakeModel(
            toolReply(memCall("memory_search", buildJsonObject { put("query", "Old name.") })),
            toolReply(memCall("memory_edit", editArgs("delete", item.id, "Remove that memory."))),
            finishReply,
        )
        AgentLoop(model, toolDispatcher(FakeScreen(), memory = store, utterances = UserUtterances()), "B",
            sink = object : RunSink { override fun event(e: RunEvent) { events += e } }, memory = store).run("Remove that memory.")
        val record = events.filter { it is RunEvent.ModelReply || it is RunEvent.ToolResult }.joinToString("\n") { RunEvent.encode(it) }
        assertTrue(record.contains("memory_edit")); assertTrue(record.contains("delete")); assertTrue(record.contains(item.id))
        assertFalse(record.contains("The user thinks the old name is bad.")); assertFalse(record.contains("Remove that memory."))
        assertEquals(1, events.filterIsInstance<RunEvent.ToolResult>().count { "memory_edit" in RunEvent.encode(it) })
    }
}
