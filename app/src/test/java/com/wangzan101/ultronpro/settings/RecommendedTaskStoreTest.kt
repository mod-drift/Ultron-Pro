package com.wangzan101.ultronpro.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class RecommendedTaskStoreTest {
    @get:Rule val tmp = TemporaryFolder()

    private var nextId = 0
    private fun store(name: String = "recommended-tasks.json") =
        RecommendedTaskStore(File(tmp.root, name)) { "id-${nextId++}" }

    @Test fun seedsOnceAndKeepsEditsAcrossReload() {
        val file = File(tmp.root, "recommended-tasks.json")
        val first = RecommendedTaskStore(file) { "id-${nextId++}" }
        first.ensureLoaded { listOf("Wrap up the group message" to "Open the text and summarize today's news.", "  " to " ") }
        assertEquals(listOf("Wrap up the group message"), first.tasks.value.map { it.title })
        assertNull(first.update("id-0", "Summary", "Open a message to summarize today's news. \n lists the responses that you want."))
        assertNull(first.add("The other one", "Another hint"))
        assertNull(first.delete("id-0"))

        val second = RecommendedTaskStore(file) { "New" }
        second.ensureLoaded { listOf("I shouldn't have come back" to "I shouldn't have come back") }
        assertEquals(listOf("The other one" to "Another hint"), second.tasks.value.map { it.title to it.prompt })
        assertFalse(file.readText().contains("I shouldn't have come back"))
        assertFalse(File(tmp.root, "recommended-tasks.json.tmp").exists())
    }

    @Test fun reorderedTasksPersistAndStaleOrdersCannotLoseTasks() {
        val tasks = store()
        tasks.ensureLoaded { listOf("One" to "Point one", "Two" to "Clindr. 2", "III" to "Clindr") }
        val original = tasks.tasks.value
        val order = original.map { it.id }.reversed()
        assertNull(tasks.reorder(order))
        val reloaded = store()
        reloaded.ensureLoaded { emptyList() }
        assertEquals(order, reloaded.tasks.value.map { it.id })
        assertEquals(RecommendedTaskError.SaveFailed, tasks.reorder(order.dropLast(1)))
        assertEquals(RecommendedTaskError.SaveFailed, tasks.reorder(listOf(order[0], order[0], order[1])))
        assertEquals(order, tasks.tasks.value.map { it.id })
        val file = File(tmp.root, "recommended-tasks.json")
        assertTrue(file.delete())
        assertTrue(file.mkdir())
        assertEquals(RecommendedTaskError.SaveFailed, tasks.reorder(original.map { it.id }))
        assertEquals(order, tasks.tasks.value.map { it.id })
    }

    @Test fun emptyListStaysEmpty() {
        val file = File(tmp.root, "recommended-tasks.json")
        val first = RecommendedTaskStore(file) { "id" }
        first.ensureLoaded { listOf("Default" to "Default hint") }
        assertNull(first.delete("id"))
        assertEquals("[]", file.readText())

        val second = RecommendedTaskStore(file) { "New" }
        second.ensureLoaded { listOf("Default" to "Default hint") }
        assertTrue(second.tasks.value.isEmpty())
        assertFalse(second.unreadable.value)
    }

    @Test fun trimsEndsButKeepsInternalSpacingAndDuplicateTitles() {
        val tasks = store()
        tasks.ensureLoaded { emptyList() }
        assertNull(tasks.add("  Summary  ", "  First \n\n2  "))
        assertNull(tasks.add("Summary", "The other one"))
        assertEquals(listOf("Summary" to "First \n\n2", "Summary" to "The other one"), tasks.tasks.value.map { it.title to it.prompt })
        val reloaded = RecommendedTaskStore(File(tmp.root, "recommended-tasks.json")) { "New" }
        reloaded.ensureLoaded { emptyList() }
        assertEquals(tasks.tasks.value, reloaded.tasks.value)
    }

    @Test fun rejectsBlankAndOverlongTextWithoutWriting() {
        val tasks = store()
        tasks.ensureLoaded { emptyList() }
        assertEquals(RecommendedTaskError.BlankTitle, tasks.add("  ", "Phrasing"))
        assertEquals(RecommendedTaskError.BlankPrompt, tasks.add("Title", " \n "))
        assertEquals(RecommendedTaskError.TooLong, tasks.add("Mark".repeat(RecommendedTaskStore.TITLE_MAX + 1), "Phrasing"))
        assertEquals(RecommendedTaskError.TooLong, tasks.add("😀".repeat(RecommendedTaskStore.TITLE_MAX + 1), "Phrasing"))
        assertNull(tasks.add("😀".repeat(RecommendedTaskStore.TITLE_MAX), "Short"))
        assertEquals(RecommendedTaskError.TooLong, tasks.update("id-0", "Title", "Word".repeat(RecommendedTaskStore.PROMPT_MAX + 1)))
        assertEquals("Short", tasks.tasks.value.single().prompt)
    }

    @Test fun stopsAtTheTaskLimit() {
        val tasks = store()
        tasks.ensureLoaded { emptyList() }
        repeat(RecommendedTaskStore.MAX_TASKS) { assertNull(tasks.add("Heading $it", "Phrasing $it")) }
        assertEquals(RecommendedTaskError.TooMany, tasks.add("One more", "One more"))
        assertEquals(RecommendedTaskStore.MAX_TASKS, tasks.tasks.value.size)
    }

    @Test fun corruptFileIsKeptUntilTheUserDiscardsIt() {
        val file = File(tmp.root, "recommended-tasks.json")
        file.writeText("Other Organiser")
        val tasks = RecommendedTaskStore(file) { "id" }
        tasks.ensureLoaded { listOf("Default" to "Default hint") }
        assertTrue(tasks.unreadable.value)
        assertTrue(tasks.tasks.value.isEmpty())
        assertEquals(RecommendedTaskError.Unreadable, tasks.add("New", "New Phrasing"))
        assertEquals("Other Organiser", file.readText())

        assertNull(tasks.discardUnreadable())
        assertFalse(tasks.unreadable.value)
        assertEquals("[]", file.readText())
        val reloaded = RecommendedTaskStore(file) { "New" }
        reloaded.ensureLoaded { listOf("Default" to "Default hint") }
        assertTrue(reloaded.tasks.value.isEmpty())
    }

    @Test fun failedSaveLeavesThePreviousListUntouched() {
        val file = File(tmp.root, "recommended-tasks.json")
        val tasks = RecommendedTaskStore(file) { "id-${nextId++}" }
        tasks.ensureLoaded { listOf("I see" to "Original Phrasing") }
        assertTrue(file.delete())
        assertTrue(file.mkdir())
        assertEquals(RecommendedTaskError.SaveFailed, tasks.add("New", "New Phrasing"))
        assertEquals(listOf("I see"), tasks.tasks.value.map { it.title })
    }
    @Test fun retiredSeedIsRemovedOnlyWhenUntouched() {
        val file = File(tmp.root, "recommended-tasks.json")
        file.writeText(
            """[{"id":"a","title":"Organize PDF summary","prompt":"Organize the sent PDF into a summary"},""" +
                """{"id":"b","title":"Set a few alarm clocks","prompt":"Set me an alarm clock for 9:40, 9:50, and 10:00 tomorrow morning"},""" +
                """{"id":"c","title":"My own task","prompt":"Organize the sent PDF into a summary"}]""",
        )
        val retired = listOf("Collapse PDF Summary" to "Putting PDF in a summary")
        val tasks = RecommendedTaskStore(file)
        tasks.ensureLoaded(seed = { emptyList() }, retired = { retired })
        // Unmoved bottom example removed; same hint but the title was written by the user, kept
        assertEquals(listOf("Order a few alarms", "My own mission"), tasks.tasks.value.map { it.title })
        // The user adds one to the file and the offline will not be in the reading results
        assertNull(tasks.add("New", "New Phrasing"))
        val reopened = RecommendedTaskStore(file)
        reopened.ensureLoaded(seed = { emptyList() }, retired = { retired })
        assertEquals(listOf("Order a few alarms", "My own mission", "New"), reopened.tasks.value.map { it.title })
    }

    @Test fun legacyMarkersStayLiteralAndFillInOptInSurvivesReloadAndEdit() {
        val file = File(tmp.root, "tasks.json")
        file.writeText("""["id": "old", "title": "old mission", "prompt": "Retain"""")
        val tasks = RecommendedTaskStore(file)
        tasks.ensureLoaded { emptyList() }
        assertFalse(tasks.tasks.value.single().fillIn)
        assertNull(tasks.add("Collapse Requirements", "Other Organiser", fillIn = true))
        val id = tasks.tasks.value.last().id
        assertNull(tasks.update(id, "Collapse New Needs", "Look for recent information from {contact}"))
        val reopened = RecommendedTaskStore(file).also { it.ensureLoaded { emptyList() } }
        assertFalse(reopened.tasks.value.first().fillIn)
        assertTrue(reopened.tasks.value.last().fillIn)
        assertEquals(tasks.tasks.value, reopened.tasks.value)
        assertNull(reopened.update(id, "Normal tasks", "Other Organiser", fillIn = false))
        assertFalse(reopened.tasks.value.last().fillIn)
    }

    @Test fun tooManyFieldsDoNotOverwriteStoredTasks() {
        val tasks = store()
        tasks.ensureLoaded { emptyList() }
        assertNull(tasks.add("Existing", "{contact}", fillIn = true))
        val before = tasks.tasks.value
        val prompt = (1..TaskTemplate.MAX_FIELDS + 1).joinToString { "{field $it}" }
        assertEquals(RecommendedTaskError.TooManyFields, tasks.add("Add", prompt, fillIn = true))
        assertEquals(RecommendedTaskError.TooManyFields, tasks.update(before.single().id, "Change", prompt))
        assertEquals(before, tasks.tasks.value)
        assertNull(tasks.add("Normal Text", prompt))
    }

}
