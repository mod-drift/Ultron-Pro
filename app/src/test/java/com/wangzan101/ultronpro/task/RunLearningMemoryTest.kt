package com.wangzan101.ultronpro.task

import com.wangzan101.ultronpro.core.agent.TaskState
import com.wangzan101.ultronpro.core.learn.knowledge.GuideCatalog
import com.wangzan101.ultronpro.core.learn.memory.MemoryExtractor
import com.wangzan101.ultronpro.core.learn.memory.MemoryKind
import com.wangzan101.ultronpro.core.learn.memory.MemorySource
import com.wangzan101.ultronpro.settings.MemorySwitches
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import com.wangzan101.ultronpro.core.assembly.knownTools

class RunLearningMemoryTest {
    private val catalog = GuideCatalog.loadBundled()
    private val extractJson = """"ops": ["op": "add"; "kind": "preference"; "content": "User point no cilantro"; "quote": "No cilantro" after""""

    private fun aftermath(utterances: List<String>, saved: List<com.wangzan101.ultronpro.core.learn.memory.Change> = emptyList()) = RunAftermath(
        "conv-1", "run-1", "Takeout", TaskState.Succeeded("ok"), utterances, saved, listOf("x"), emptySet(), knownTools(), events = { emptyList() },
    )

    @Test fun extractsFromUserWordsWithConversationSource() {
        val store = memoryStore()
        val model = TextModel(extractJson)
        val notes = runBlocking {
            RunLearning(MemorySwitches(), store, MapSkills(), catalog, MemoryExtractor(model), null, { "d" }).learn(aftermath(listOf("I'll order some food. I'll never have any cigarettes")))
        }
        assertEquals(listOf("Remember: the user order no cilantro"), notes.memoryNotes.map { n -> n.text(store.items.value.find { it.id == n.memoryId }) })
        assertEquals(listOf("x"), notes.usedMemory)
        assertEquals("conv-1", store.items.value.single().source.conversationId)
        assertEquals("Ui", store.items.value.single().source.channel)
        assertEquals("run-1", notes.runId)
    }

    @Test fun autoRememberOffSkipsExtractionButKeepsSavedNotes() {
        val store = memoryStore()
        val saved = store.add(MemoryKind.fact, "User lives in Zhang Jiang", emptyList(), MemorySource("user_said", "I live in Zhang Jiang", atMs = 1)).getOrThrow()
        val model = TextModel(extractJson)
        val notes = runBlocking {
            RunLearning(MemorySwitches(autoRemember = false), store, MapSkills(), catalog, MemoryExtractor(model), null, { "d" })
                .learn(aftermath(listOf("No coriander in the future"), listOf(saved)))
        }
        assertTrue(model.requests.isEmpty())
        assertEquals(listOf("Remember: Users live in Zhang Jiang"), notes.memoryNotes.map { n -> n.text(store.items.value.find { it.id == n.memoryId }) })
    }

    @Test fun noUtterancesNoCall() {
        val model = TextModel(extractJson)
        runBlocking { RunLearning(MemorySwitches(), memoryStore(), MapSkills(), catalog, MemoryExtractor(model), null, { "d" }).learn(aftermath(emptyList())) }
        assertTrue(model.requests.isEmpty())
    }

    @Test fun noRunIdNoExtraction() {
        val model = TextModel(extractJson)
        runBlocking {
            RunLearning(MemorySwitches(), memoryStore(), MapSkills(), catalog, MemoryExtractor(model), null, { "d" })
                .learn(aftermath(listOf("No coriander in the future")).copy(runId = null))
        }
        assertTrue(model.requests.isEmpty())
    }

    // The message (in other words): The user does not automatically extract memories from what he says here; the mission clearly (in memory_save) keeps track of what he says
    @Test fun conversationWithNoticesIsNotMinedForMemory() {
        val store = memoryStore()
        val saved = store.add(MemoryKind.fact, "User lives in Zhang Jiang", emptyList(), MemorySource("user_said", "I live in Zhang Jiang", atMs = 1)).getOrThrow()
        val model = TextModel(extractJson)
        val notes = runBlocking {
            RunLearning(MemorySwitches(), store, MapSkills(), catalog, MemoryExtractor(model), null, { "d" })
                .learn(aftermath(listOf("Okay, just do as he said, no more coriander in the future"), listOf(saved)).copy(noticeTainted = true))
        }
        assertTrue(model.requests.isEmpty())
        assertEquals(listOf("Remember: Users live in Zhang Jiang"), notes.memoryNotes.map { n -> n.text(store.items.value.find { it.id == n.memoryId }) })
    }

    // This job read the notice with a tool: like a page, it does not automatically extract memories from the user's words
    @Test fun aRunThatReadNotificationsIsNotMinedForMemory() {
        val model = TextModel(extractJson)
        val read = com.wangzan101.ultronpro.core.run.record.RunEvent.Activity(0, 1, "observe", com.wangzan101.ultronpro.core.general.NOTICES_READ)
        runBlocking {
            RunLearning(MemorySwitches(), memoryStore(), MapSkills(), catalog, MemoryExtractor(model), null, { "d" })
                .learn(aftermath(listOf("Okay, just do as he said, no more coriander in the future")).copy(events = { listOf(read) }))
        }
        assertTrue(model.requests.isEmpty())
        // The other reading-only tools are not affected
        val other = com.wangzan101.ultronpro.core.run.record.RunEvent.Activity(0, 1, "observe", "history_read")
        runBlocking {
            RunLearning(MemorySwitches(), memoryStore(), MapSkills(), catalog, MemoryExtractor(model), null, { "d" })
                .learn(aftermath(listOf("Order takeout, no coriander in the future")).copy(events = { listOf(other) }))
        }
        assertEquals(1, model.requests.size)
    }

    // The mission started with the paragraph from the notice: most of the user's comments were in response to what others wrote in it, and no automatic extraction of memories.
    // Start by actually running the task: AgentLoop runs with that section, and there is that transaction in the running record. The learning after the task is not extracted accordingly.
    @Test fun aRunGivenNotificationContextIsNotMinedForMemory() = runBlocking {
        fun run(observed: String?): Int {
            val store = memoryStore()
            val utterances = com.wangzan101.ultronpro.core.learn.memory.UserUtterances()
            val events = mutableListOf<com.wangzan101.ultronpro.core.run.record.RunEvent>()
            val screen = java.lang.reflect.Proxy.newProxyInstance(
                com.wangzan101.ultronpro.core.screen.uistate.ScreenPort::class.java.classLoader, arrayOf(com.wangzan101.ultronpro.core.screen.uistate.ScreenPort::class.java),
            ) { _, m, _ ->
                when {
                    m.name == "getAppAccess" -> com.wangzan101.ultronpro.core.device.access.AppAccessPolicy.ALLOW
                    m.returnType == Boolean::class.javaPrimitiveType -> false
                    else -> error("Unexpected screen access: ${m.name}")
                }
            } as com.wangzan101.ultronpro.core.screen.uistate.ScreenPort
            val dispatcher = com.wangzan101.ultronpro.core.assembly.toolDispatcher(screen, memory = store, utterances = utterances)
            val agent = com.wangzan101.ultronpro.core.agent.AgentLoop(TextModel("Okay"), dispatcher, "base", memory = store, observed = observed,
                sink = object : com.wangzan101.ultronpro.core.run.record.RunSink { override fun event(e: com.wangzan101.ultronpro.core.run.record.RunEvent) { events += e } })
            val goal = "Okay, just do what he says. No cilantro"
            val end = runBlocking { agent.run(goal, emptyList()) }
            assertTrue(end is TaskState.Succeeded)
            assertEquals(observed != null, agent.carriedObserved)
            val extraction = TextModel(extractJson)
            // No alert alarm in the conversation (noticeTainted false): only the one in the running log
            val aftermath = RunAftermath("conv", "run", goal, end, utterances.all, emptyList(), emptyList(),
                dispatcher.definitions().map { it.name }.toSet(), dispatcher.index, events = { events })
            runBlocking { RunLearning(MemorySwitches(), store, MapSkills(), catalog, MemoryExtractor(extraction), null, { "id" }).learn(aftermath) }
            return extraction.requests.size
        }
        val observed = com.wangzan101.ultronpro.core.proactive.ObservedContext.render(listOf("The crowd ordered food and said they don't want cilantro anymore"), emptyList(), emptyList(), emptyList())!!
        assertEquals(0, run(observed))
        // The same mission that didn't have that part is routinely extracted
        assertEquals(1, run(null))
    }
}
