package com.wangzan101.ultronpro.core.learn.memory

import com.wangzan101.ultronpro.core.agent.FakeModel
import com.wangzan101.ultronpro.core.model.ModelError
import com.wangzan101.ultronpro.core.model.ModelReply
import com.wangzan101.ultronpro.core.model.Part
import com.wangzan101.ultronpro.core.model.StopReason
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MemoryExtractorTest {
    private val source = { q: String -> MemorySource("user_said", q, "conv", 1L) }
    private fun reply(json: String) = ModelReply(listOf(Part.Text(json)), StopReason.EndTurn, null)

    private fun run(json: Any, utterances: List<String>, store: MemoryStore = memStore(), model: FakeModel = FakeModel(if (json is String) reply(json) else json)): Pair<List<Change>, MemoryStore> {
        val related = MemoryExtractor.related(utterances, store.items.value)
        return runBlocking { MemoryExtractor(model).extract(utterances, related, store, source) } to store
    }

    private fun storeWith(vararg contents: Pair<MemoryKind, String>) = memStore().apply {
        contents.forEach { (k, c) -> add(k, c, listOf("Out of the way"), MemorySource("manual", atMs = 0)).getOrThrow() }
    }

    @Test fun addsFactFromUserWords() {
        val (changes, store) = run("""{ops:["op": "add" }kind: "preference" }content: "User point no cilantro", "keywords": ["Examend" ], "quote": "No cilantro" later"}""",
            listOf("I'll order some food for you. No cigarettes for you"))
        val added = changes.single() as Change.Added
        assertEquals("The user order no cilantro", added.item.content)
        assertEquals("conv", added.item.source.conversationId)
        val note = MemoryExtractor.notes(changes).single()
        assertEquals(MemoryNote(NoteKind.added, added.item.id, added.undoToken, null), note)
        assertEquals("Remember: the user order no cilantro", note.text(store.items.value.single()))
        assertEquals("Remember: a memory that has been deleted", note.text(null))
        assertEquals(1, store.items.value.size)
    }

    @Test fun quoteNotInUtterancesDropped() {
        val (changes, store) = run(""""ops": ["op": "add", "kind": "fact", "content": "The user's address is 100 Zhang Jiang Road" and "quote": "Tang 100 Zhang Jiang Road"]""", listOf("Check the delivery for me"))
        assertTrue(changes.isEmpty()); assertTrue(store.items.value.isEmpty())
    }

    @Test fun updateTargetsExistingAndKeepsBefore() {
        val store = storeWith(MemoryKind.preference to "The user order no cilantro")
        val (changes, _) = run("""{ops:["op": "update" , "target" }1: "preference", "content" : "content" : "Use point no cuisine and onions" }""",
            listOf("I'll order some food. Don't put it on the onions"), store)
        val u = changes.single() as Change.Updated
        assertEquals("The user order no cilantro", u.before.content)
        assertEquals("The user order no cilantro and no onions", store.items.value.single().content)
        assertEquals("Update: User order no cuisine and onions (formerly: user order no cuisine)", MemoryExtractor.notes(changes).single().text(store.items.value.single()))
    }

    @Test fun unknownTargetDropped() {
        val store = storeWith(MemoryKind.preference to "The user order no cilantro")
        val (changes, _) = run("""{"ops":[{"op":"update","target":"#7","content":"It's hot for the user.","quote":"It's hot for the future."},{"op":"forget","target":"m1","quote":"Forget about the takeout."}]}""",
            listOf("Take it out. It's hot. Forget about the takeout"), store)
        assertTrue(changes.isEmpty())
        assertEquals("The user order no cilantro", store.items.value.single().content)
    }

    @Test fun forgetRemovesTargetAndIsUndoable() {
        val store = storeWith(MemoryKind.fact to "- We'll take the delivery to the company")
        val (changes, _) = run("""♪ "ops": ["op": "forget", "target": "#1", "quote": "Forget about my delivery company"]""", listOf("I'll take the delivery home. Forget about my delivery company"), store)
        val f = changes.single() as Change.Forgot
        assertTrue(store.items.value.isEmpty())
        assertEquals("I forgot a memory", MemoryExtractor.notes(changes).single().text(null))
        assertTrue(store.undo(f.undoToken))
        assertEquals(1, store.items.value.size)
    }

    @Test fun forgetWithoutForgetWordsIgnored() {
        val store = storeWith(MemoryKind.fact to "- We'll take the delivery to the company")
        val (changes, _) = run("""♪ "ops": ["op": "forget", "target": "#1", "quote": "Send home"]""", listOf("I'll order a delivery"), store)
        assertTrue(changes.isEmpty()); assertEquals(1, store.items.value.size)
    }

    @Test fun oneOffParameterNotSaved() {
        val store = storeWith(MemoryKind.preference to "The user order no cilantro")
        val (changes, _) = run("""{ops:["op" :"update" , "target" } {1" }content: "Put extra cuisine" }""", listOf("I'll order some food. I'll put more cuisine on this one"), store)
        assertTrue(changes.isEmpty())
        assertEquals("The user order no cilantro", store.items.value.single().content)
    }

    @Test fun procedureIsRememberedRightAway() {
        val (changes, store) = run(""""ops": ["op": "add", "kind": "procedure", "content": "content": "Preceive two prices before taking out," "quote": "Preceived after taking out"]""", listOf("We'll have to sell them for the next few days"))
        val a = changes.single() as Change.Added
        assertEquals(MemoryStatus.active, store.items.value.single().status)
        assertEquals(MemoryNote(NoteKind.added, a.item.id, a.undoToken, null), MemoryExtractor.notes(changes).single())
        assertEquals("Remember: two prices before takeout", MemoryExtractor.notes(changes).single().text(store.items.value.single()))
    }

    @Test fun atMostFiveOps() {
        val ops = listOf("Red", "Orange", "Yellow", "Green", "Cyan", "Blue", "Purple").joinToString(",") { """"op": "add", "kind": "preference", "content": "User likes ${it}", "quote": "I like these"""" }
        val (changes, _) = run("""{"ops":[$ops]}""", listOf("I like these"))
        assertEquals(5, changes.size)
    }

    @Test fun garbageJsonGivesNoChanges() {
        assertTrue(run("I don't think there's anything to remember", listOf("No more cilantro for the future")).first.isEmpty())
        assertTrue(run("""{"ops":"nope"}""", listOf("No more cilantro for the future")).first.isEmpty())
    }

    @Test fun modelErrorGivesNoChanges() {
        assertTrue(run(ModelError.Auth(), listOf("No more cilantro for the future")).first.isEmpty())
    }

    @Test fun noUtterancesNoCall() {
        val model = FakeModel()
        assertTrue(runBlocking { MemoryExtractor(model).extract(emptyList(), emptyList(), memStore(), source) }.isEmpty())
        assertTrue(model.requests.isEmpty())
    }

    @Test fun promptContainsOnlyUserWords() {
        val store = storeWith(MemoryKind.preference to "The user order no cilantro")
        val model = FakeModel(reply("""{"ops":[]}"""))
        run("", listOf("Help me order some takeout", "It's hot"), store, model)
        val texts = model.requests.single().flatMap { it.parts }.filterIsInstance<Part.Text>().joinToString("\n") { it.text }
        assertEquals("User: \n1. Give me some of the memories of the hot \n\n: \n#1[preference] user order no cuisine", texts)
        assertTrue(model.offeredTools.single().isEmpty())
        assertFalse(texts.contains("phone_observe"))
    }
}
