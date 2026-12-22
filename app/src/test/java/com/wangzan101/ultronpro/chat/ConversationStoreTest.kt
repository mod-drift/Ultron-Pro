package com.wangzan101.ultronpro.chat

import com.wangzan101.ultronpro.cap.sandbox.SharedFile
import com.wangzan101.ultronpro.core.model.Usage
import com.wangzan101.ultronpro.settings.ModelChoice
import com.wangzan101.ultronpro.core.run.record.RunMetrics
import com.wangzan101.ultronpro.core.run.record.RunMetricsStore
import com.wangzan101.ultronpro.core.model.usage.ConversationUsage
import com.wangzan101.ultronpro.core.model.usage.RequestComposition
import com.wangzan101.ultronpro.core.agent.Turn
import com.wangzan101.ultronpro.core.agent.GeneratedAudio
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.coroutines.launch
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

class ConversationStoreTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun failedOrCancelledBranchDoesNotPublishHistoryOrRemoveItsFile() {
        val dir = tmp.newFolder()
        val kept = KeptFiles.History(tmp.newFolder(), "ultronpro.attachfiles")
        val store = ConversationStore(dir, kept)
        val card = SharedFile("report.txt", uri = "content://ultronpro.attachfiles/kept/source/3fb01ee9-222e-4e8d-a145-5eb6e6fce2eb/report.txt")
        val file = requireNotNull(kept.file(card.uri)).apply { parentFile!!.mkdirs(); writeText("report") }
        store.append("source", Turn("make report", "done", "succeeded"), listOf(card))

        assertThrows(CancellationException::class.java) {
            store.branch("source", "cancelled", 0, checkActive = { throw CancellationException() })
        }
        val temp = File(dir, "failed.json.tmp")
        assertTrue(temp.mkdir())
        assertFalse(store.branch("source", "failed", 0))
        assertFalse(temp.exists())
        assertFalse(store.exists("cancelled"))
        assertFalse(store.exists("failed"))
        assertEquals(listOf(card), store.records("source").single().second)
        assertEquals("report", file.readText())
    }

    // The backstage number sent by the front desk is saved with that round and read back to the same; no old record of this item is read out
    @Test fun turnTasksRoundTrip() {
        val dir = tmp.newFolder()
        val store = ConversationStore(dir)
        val turn = Turn("Get me a ticket", "Okay, I'm on it", "succeeded", atMs = 1, deskTasks = listOf("c1", "c2"))
        store.append("p", turn)
        assertEquals(listOf(turn), ConversationStore(dir).turns("p"))
        File(dir, "old.json").writeText("""["userText": "Issage", "outcome": "Results", "status": "succeeded"]""")
        assertEquals(emptyList<String>(), ConversationStore(dir).turns("old").single().deskTasks)
        // I don't write this without a task number
        store.append("plain", Turn("Problem", "Result", "succeeded"))
        assertFalse("deskTasks" in File(dir, "plain.json").readText())
    }

    // The live dialogue of the front-office side remembers its conversation from the front-office and does not appear on the list; delete the dialogue from the side-office and delete it along with the link
    @Test fun deskChildrenHiddenFromList() {
        val dir = tmp.newFolder()
        val store = ConversationStore(dir)
        store.append("p", Turn("Get me a ticket", "- Yes, sir", "succeeded"))
        store.append("c1", Turn("I'll book the tickets for tomorrow morning", "It's set", "succeeded"))
        assertNull(store.deskParent("c1"))
        store.setDeskParent("c1", "p")
        assertEquals("p", store.deskParent("c1"))
        assertEquals("p", ConversationStore(dir).deskParent("c1"))
        assertEquals(listOf("p"), ConversationStore(dir).list(includeArchived = true).map { it.id })
        assertNull(store.deskParent("p"))
        store.delete("c1")
        assertFalse(File(dir, "c1.desk_parent").exists())
    }

    // The conversation for the user: the hidden sub-dialogue is the chat that it belongs to; the current conversation is the same, read it back and the former re-dialogue is the same
    @Test fun shownConversationMapsHiddenDeskChildToParent() {
        val dir = tmp.newFolder()
        val store = ConversationStore(dir)
        store.append("p", Turn("Get me a ticket", "- Yes, sir", "desk"))
        store.append("c1", Turn("I'll book the tickets for tomorrow morning", "It's set", "succeeded"))
        store.setDeskParent("c1", "p")
        assertEquals("p", store.shownConversation("c1"))
        assertEquals("p", store.shownConversation("p"))
        store.setCurrent(CurrentChat.Open("c1"))
        assertEquals(CurrentChat.Open("p"), store.currentChat())
        File(dir, "current").writeText("c1") // The old version recorded a sub-dialogue
        assertEquals(CurrentChat.Open("p"), ConversationStore(dir).currentChat())
        // The conversation was deleted: the dialogue itself was back on the list, and it was open to itself
        store.delete("p")
        assertEquals("c1", store.shownConversation("c1"))
    }

    // The dialogue between children is hidden only while the dialogue is still in the front desk: the dialogue between the front desk is deleted (or not found after restarting), the dialogue between children is returned to the list and will never be found again
    @Test fun deskChildShownOnceParentIsGone() {
        val dir = tmp.newFolder()
        val store = ConversationStore(dir)
        store.append("c1", Turn("I'll book the tickets for tomorrow morning", "It's set", "succeeded"))
        // The front desk conversation has not yet been saved, but the process has just begun: hide it
        store.setDeskParent("c1", "p")
        assertEquals(emptyList<String>(), store.list().map { it.id })
        store.append("p", Turn("Get me a ticket", "- Yes, sir", "desk"))
        assertEquals(listOf("p"), ConversationStore(dir).list().map { it.id })
        store.delete("p")
        assertEquals(listOf("c1"), store.list().map { it.id })
        assertEquals(listOf("c1"), ConversationStore(dir).list().map { it.id })
        // The conversation was never saved: the dialogue was also listed
        store.append("c2", Turn("Check the weather", "Clear", "succeeded"))
        store.setDeskParent("c2", "never-saved")
        assertTrue("c2" in ConversationStore(dir).list().map { it.id })
    }

    // The dialogue is alive: the one that is saved, not deleted; the other that is not. Delete the conversation without deleting them
    @Test fun deskChildrenListsSavedChildrenOfThatParent() {
        val dir = tmp.newFolder()
        val store = ConversationStore(dir)
        store.append("p", Turn("Get me a ticket", "- Yes, sir", "desk"))
        store.append("c1", Turn("I'll book the tickets for tomorrow morning", "It's set", "succeeded"))
        store.append("c2", Turn("Car number", "Got it", "succeeded"))
        store.append("x", Turn("Something else", "Okay", "succeeded"))
        store.setDeskParent("c1", "p")
        store.setDeskParent("c2", "p")
        store.setDeskParent("x", "q")
        store.setDeskParent("unsaved", "p")
        assertEquals(setOf("c1", "c2"), store.deskChildren("p").toSet())
        assertEquals(setOf("c1", "c2"), ConversationStore(dir).deskChildren("p").toSet())
        assertEquals(listOf("x"), store.deskChildren("q"))
        assertEquals(emptyList<String>(), store.deskChildren("c1"))
        assertEquals(emptyList<String>(), store.deskChildren(""))
        store.delete("c2")
        assertEquals(listOf("c1"), store.deskChildren("p"))
        // Delete the front desk conversation: Keep the sub-dialogue and go back to the list
        store.delete("p")
        assertTrue("c1" in store.list().map { it.id })
    }

    @Test fun failedFileDeletionKeepsHistoryAndAllowsRetry() {
        val dir = tmp.newFolder()
        val store = ConversationStore(dir)
        store.append("a", Turn("Problem", "Result", "succeeded"))
        store.setCurrent(CurrentChat.Open("a"))
        val blocker = File(dir, "a.json.tmp")
        assertTrue(blocker.mkdir())
        val child = File(blocker, "keep")
        child.writeText("data")

        assertThrows(IOException::class.java) { store.delete("a") }
        assertEquals(CurrentChat.Open("a"), store.currentChat())
        assertEquals(listOf("a"), ConversationStore(dir).list().map { it.id })
        assertTrue(store.rename("a", "Reservations dialogue"))
        assertTrue(child.isFile)

        assertTrue(child.delete())
        assertTrue(blocker.delete())
        store.delete("a")
        assertTrue(ConversationStore(dir).list().isEmpty())
        assertNull(store.currentChat())
    }

    @Test fun usageSurvivesHistoryPruningAndNeverChargesAnotherChat() {
        val dir = tmp.newFolder("chats")
        val store = ConversationStore(dir)
        val history = RunMetricsStore(File(dir.parentFile, RunMetricsStore.FILE_NAME), keep = 1)
        store.append("a", Turn("one", "ok", "succeeded", runId = "r1"))
        history.append(RunMetrics(runId = "r1", allInputTokens = 80, allOutputTokens = 4))
        val live = store.meter("a")
        live.record(Usage(100, 10, 40), 1)
        history.append(RunMetrics(runId = "r2"))
        store.append("a", Turn("two", "ok", "succeeded", runId = "r2"))
        live.record(Usage(5, 1), 1)
        val saved = ConversationStore(dir).usageSnapshot("a")
        assertEquals(185L, saved.input)
        assertEquals(15L, saved.output)
        assertTrue(saved.partial)
        assertEquals(0.4, saved.cacheRate!!, 0.00001)
        assertTrue(store.branch("a", "b", 0, origin = BranchOrigin("a", 0, true, 1)))
        assertEquals(ConversationUsage(), store.usageSnapshot("b"))
        val branch = store.meter("b")
        branch.record(Usage(20, 3, cacheReported = true), 1)
        assertEquals(0.0, store.usageSnapshot("b").cacheRate!!, 0.0)
        assertEquals(saved, store.usageSnapshot("a"))
        store.delete("a")
        live.record(Usage(2, 1), 1)
        assertEquals(ConversationUsage(), store.usageSnapshot("a"))
        assertFalse(File(dir, "a.json.usage").exists())
    }

    @Test fun overlappingAuxiliaryCallsAccumulateOnce() {
        val store = ConversationStore(tmp.newFolder())
        val meter = store.meter("chat")
        val jobs = List(4) { Thread { repeat(10) { meter.record(Usage(6, 1), 1) } } }
        jobs.forEach(Thread::start)
        jobs.forEach(Thread::join)
        assertEquals(ConversationUsage(input = 240, output = 40), store.usageSnapshot("chat"))
    }

    @Test fun persistsAcrossInstances() {
        val dir = tmp.newFolder("c")
        val a = ConversationStore(dir)
        val id = a.newConversation()
        a.append(id, Turn("Check the weather", "Clear", "succeeded"))
        a.append(id, Turn("Tickets.", "Authentication Code\n\"I can't get through.\"", "failed"))
        val b = ConversationStore(dir)
        assertEquals(listOf(Turn("Check the weather.", "Clear", "succeeded"), Turn("Tickets.", "Authentication Code\n\"I can't get through.\"", "failed")), b.turns(id).map { it.copy(atMs = null) })
        assertEquals(emptyList<Turn>(), b.turns(b.newConversation()))
        assertNotEquals(id, b.newConversation())
    }

    @Test fun appendStampsNewTurnsAndPreservesExplicitTimes() {
        val dir = tmp.newFolder("times")
        var now = 1_000L
        val store = ConversationStore(dir, clock = { now })
        store.append("c", Turn("One", "Ace", "succeeded"))
        now = 2_000L
        store.append("c", Turn("Two", "B", "succeeded", atMs = 42L))
        now = 3_000L
        store.append("c", Turn("III", "c", "succeeded"))
        // I'm gonna take the moment to where it's been told
        assertEquals(listOf(42L, 1_000L, 3_000L), ConversationStore(dir).turns("c").map { it.atMs })
        val saved = Json.parseToJsonElement(java.io.File(dir, "c.json").readText()) as JsonArray
        assertEquals(listOf("42", "1000", "3000"), saved.map { (it as JsonObject).getValue("atMs").toString() })
    }

    /**
     * I write it when I hang up in the last round of the call. The line that completed the tasks during the period is written in first: that round is still in front of the report and does not run to the back.
     * The order of saving in at the same time; old records without time are still first.
     */
    @Test fun lateTurnGoesBackToWhenItWasSaid() {
        val dir = tmp.newFolder("late")
        val store = ConversationStore(dir, clock = { 0L })
        store.append("c", Turn("Can you hear me?", "Yes, I can hear you", "desk", atMs = 887L))
        store.append("c", Turn("", "Shenzhen is in a cloud today", "desk_report", atMs = 946L))
        store.append("c", Turn("Look at the weather in Shenzhen", "I'm working on it", "desk", atMs = 898L))
        store.append("c", Turn("", "It's coming after the same time", "desk_report", atMs = 946L))
        assertEquals(
            listOf("Yes, I can hear you", "I'm working on it", "Shenzhen is in a cloud today", "It's coming after the same time"),
            ConversationStore(dir).turns("c").map { it.outcome },
        )
    }

    @Test fun oldTurnKeepsUnknownTimeWhenANewTurnIsAppended() {
        val dir = tmp.newFolder("old")
        java.io.File(dir, "c.json").writeText("""["userText": "old", "outcome": "Good", "status": "succeeded"]""")
        val store = ConversationStore(dir, clock = { 99L })
        assertNull(store.turns("c").single().atMs)
        store.append("c", Turn("New", "Good", "succeeded"))
        val read = ConversationStore(dir).turns("c")
        assertEquals(listOf(null, 99L), read.map { it.atMs })
        val saved = Json.parseToJsonElement(java.io.File(dir, "c.json").readText()) as JsonArray
        assertFalse("atMs" in (saved[0] as JsonObject))
        assertEquals("99", (saved[1] as JsonObject).getValue("atMs").toString())
    }

    @Serializable
    private data class LegacyTurn(val userText: String, val outcome: String, val status: String)

    @Test fun oldReaderIgnoresTheNewOptionalTimeField() {
        val dir = tmp.newFolder("compat")
        ConversationStore(dir).append("c", Turn("Problem", "Answer", "succeeded", atMs = 123L))
        val raw = java.io.File(dir, "c.json").readText()
        val old = Json { ignoreUnknownKeys = true }.decodeFromString<List<LegacyTurn>>(raw)
        assertEquals(listOf(LegacyTurn("Problem", "Answer", "succeeded")), old)
    }

    /** The page (site) left running in the background and the reason why it was later closed are saved with that round; these two fields are not written in rounds where no page is left. */
    @Test fun persistsKeptPage() {
        val dir = tmp.newFolder("c")
        val a = ConversationStore(dir)
        val id = a.newConversation()
        a.append(id, Turn("Play the class, hang the off", "It's starting to play", "succeeded", runId = "r1", keptPage = "course.example.com"))
        a.append(id, Turn("Thank you", "You're welcome", "succeeded", runId = "r2"))
        assertEquals(listOf("course.example.com", null), ConversationStore(dir).turns(id).map { it.keptPage })
        a.updateTurn(id, "r1") { it.copy(keptPageClosed = "expired") }
        assertEquals("expired", ConversationStore(dir).turns(id).first().keptPageClosed)
        assertFalse("keptPage" in java.io.File(dir, "$id.json").readText().substringAfter("Thank you"))
    }

    /** The ability groups used in this round will be saved (pre-expanded accordingly at the start of the next round); if they have not been used, this field will not be written. */
    @Test fun persistsUsedGroups() {
        val dir = tmp.newFolder("c")
        val a = ConversationStore(dir)
        val id = a.newConversation()
        a.append(id, Turn("Open Settings", "Okay", "succeeded", groups = listOf("phone", "web")))
        a.append(id, Turn("Thank you", "You're welcome", "succeeded"))
        assertEquals(listOf(listOf("phone", "web"), emptyList()), ConversationStore(dir).turns(id).map { it.groups })
        assertFalse("groups" in java.io.File(dir, "$id.json").readText().substringAfter("Thank you"))
    }

    /** The reply interrupted by the interruption is saved in one-to-one correspondence with the interruption; this field is not written in the rounds that have not been interrupted, and the old file is empty when read. */
    @Test fun persistsInterruptedReplies() {
        val dir = tmp.newFolder("c")
        val a = ConversationStore(dir)
        val id = a.newConversation()
        a.append(id, Turn("Check the weather", "Tomorrow's cloudy", "succeeded", steers = listOf("Change to \"D\" day", "And look at the day after tomorrow"), interruptedReplies = listOf("It's clear today", "")))
        a.append(id, Turn("Thank you", "You're welcome", "succeeded", steers = listOf("Okay")))
        val read = ConversationStore(dir).turns(id)
        assertEquals(listOf(listOf("It's clear today", ""), emptyList()), read.map { it.interruptedReplies })
        assertEquals(listOf("Change to \"D\" day", "And look at the day after tomorrow"), read.first().steers)
        assertFalse("interruptedReplies" in java.io.File(dir, "$id.json").readText().substringAfter("Thank you"))
    }

    /** The source of the placeholder cancellation result will be saved; subsequent summaries will clear the source, and old files and ordinary rounds will be read as empty. */
    @Test fun persistsOutcomeSystemType() {
        val dir = tmp.newFolder("c")
        val a = ConversationStore(dir)
        val id = a.newConversation()
        a.append(id, Turn("Checking the data", "Canceled", "cancelled", runId = "r1", outcomeSystemType = "task_cancelled"))
        a.append(id, Turn("Thank you", "Canceled", "succeeded", runId = "r2"))
        assertEquals(listOf("task_cancelled", null), ConversationStore(dir).turns(id).map { it.outcomeSystemType })
        assertFalse("outcomeSystemType" in java.io.File(dir, "$id.json").readText().substringAfter("Thank you"))
        a.updateTurn(id, "r1") { it.copy(outcome = "I found two", outcomeSystemType = null) }
        assertEquals(null, ConversationStore(dir).turns(id).first().outcomeSystemType)
    }

    /** Replies that have been finished before interrupting are also stored in one-to-one correspondence; if there are none, this field is not written. */
    @Test fun persistsFinishedReplies() {
        val dir = tmp.newFolder("c")
        val a = ConversationStore(dir)
        val id = a.newConversation()
        a.append(id, Turn("Check the weather", "Tomorrow's cloudy", "succeeded", steers = listOf("Change to \"D\" day"), finishedReplies = listOf("Sunshine, highest 25 degree today.")))
        a.append(id, Turn("Thank you", "You're welcome", "succeeded", steers = listOf("Okay")))
        assertEquals(listOf(listOf("Sunshine, highest 25 degree today."), emptyList()), ConversationStore(dir).turns(id).map { it.finishedReplies })
        assertFalse("finishedReplies" in java.io.File(dir, "$id.json").readText().substringAfter("Thank you"))
    }

    /** Delete conversation: The conversation file, title, damaged files that have been moved aside, and temporary files are all deleted. They are no longer in the list, and other conversations remain unchanged. After deletion, a change will be posted. */
    @Test fun deleteRemovesTheConversationAndItsSidecars() = kotlinx.coroutines.runBlocking {
        val dir = tmp.newFolder("c")
        val store = ConversationStore(dir)
        val id = store.newConversation()
        val other = store.newConversation()
        store.append(id, Turn("Check the weather", "Clear", "succeeded"))
        store.setTitle(id, "Weather")
        store.setPinned(id, true, at = 5L)
        store.setProject(id, "proj-sidecar")
        java.io.File(dir, "$id.json.corrupt-1").writeText("x")
        java.io.File(dir, "$id.json.tmp").writeText("x")
        store.append(other, Turn("Tickets", "Okay", "succeeded"))
        val changes = mutableListOf<String>()
        val deletions = mutableListOf<String>()
        val job = launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) { store.changes.collect { changes += it } }
        val gone = launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) { store.deletions.collect { deletions += it } }
        store.delete(id)
        kotlinx.coroutines.yield()
        job.cancel()
        gone.cancel()
        assertEquals(listOf(id), changes)
        assertEquals(listOf(id), deletions)
        // Dialogue papers and side papers were deleted; proxy documents were kept and the rewritten of the old mission was identified by it
        assertEquals(setOf("$id.epoch", "$other.json"), dir.list()!!.toSet())
        assertEquals(listOf(other), store.list().map { it.id })
        assertEquals(emptyList<Turn>(), store.turns(id))
        assertEquals(null, store.title(id))
        assertEquals(null, store.pinnedAt(id))
    }

    /** The temporary file left half-way through writing the branch source will be deleted when deleting the conversation. */
    @Test fun deleteRemovesAHalfWrittenBranchOrigin() {
        val dir = tmp.newFolder("c")
        val store = ConversationStore(dir)
        val id = store.newConversation()
        val other = store.newConversation()
        store.append(id, Turn("Check the weather", "Clear", "succeeded"))
        java.io.File(dir, "$id.branch.tmp").writeText("x")
        store.append(other, Turn("Tickets", "Okay", "succeeded"))
        store.delete(id)
        assertEquals(setOf("$id.epoch", "$other.json"), dir.list()!!.toSet())
    }

    /** The name changed by the user has the final say: the title will not be overwritten even if it is late in the background; the user can still change the title that has been set; the empty title will not be changed. */
    @Test fun renameByUserWinsOverAutoTitle() {
        val dir = tmp.newFolder("c")
        val store = ConversationStore(dir)
        val id = store.newConversation()
        store.append(id, Turn("Check the weather in Shanghai tomorrow", "Clear", "succeeded"))
        assertTrue(store.rename(id, "  Weather  "))
        assertFalse(store.setTitle(id, "Shanghai weather"))
        assertEquals("Weather", ConversationStore(dir).title(id))

        val other = store.newConversation()
        store.append(other, Turn("Tickets", "Okay", "succeeded"))
        assertTrue(store.setTitle(other, "- I'll get you a high-speed ticket"))
        assertTrue(store.rename(other, "The ticket home"))
        assertFalse(store.rename(other, "   "))
        assertEquals("The ticket home", store.title(other))
        assertEquals(setOf("Weather", "The ticket home"), store.list().map { it.title }.toSet())

        store.delete(other)
        assertFalse(store.rename(other, "Change it again"))
    }

    /** The pin is recorded in `.pin` (the pin time), and it will still be there after restarting; the pin time will be included in the list, and the order of the conversation will not be changed; it will disappear if you cancel the pin. */
    @Test fun pinPersistsAndShowsInTheList() {
        val dir = tmp.newFolder("c")
        val store = ConversationStore(dir)
        store.append("a", Turn("One", "Okay", "succeeded"))
        store.append("b", Turn("Two", "Okay", "succeeded"))
        assertTrue(store.setPinned("a", true, at = 123L))
        val again = ConversationStore(dir)
        assertEquals(123L, again.pinnedAt("a"))
        assertEquals(null, again.pinnedAt("b"))
        assertEquals(mapOf("a" to 123L, "b" to null), again.list().associate { it.id to it.pinnedAt })
        assertTrue(again.setPinned("a", false))
        assertEquals(null, again.pinnedAt("a"))
        assertFalse(java.io.File(dir, "a.pin").exists())
        // The deleted conversation is no longer at the top
        again.delete("b")
        assertFalse(again.setPinned("b", true))
    }

    /** If the rewriting comes after deletion (the title created in the background, the ending added after the ending), the dialogue will not be written back; if you save it again, you will use this number again. */
    @Test fun lateWritesDoNotReviveADeletedConversation() {
        val dir = tmp.newFolder("c")
        val store = ConversationStore(dir)
        val id = store.newConversation()
        store.append(id, Turn("Check the weather", "Clear", "succeeded", runId = "r1"))
        store.delete(id)
        assertFalse(store.setTitle(id, "Weather"))
        store.updateTurn(id, "r1") { it.copy(outcome = "It's a patch") }
        // Only proxy documents left: dialogue papers not written back
        assertEquals(listOf("$id.epoch"), dir.list()!!.toList())
        assertEquals(emptyList<Turn>(), store.turns(id))

        // Unintergenerationally written (dialogue pages, reminders, etc.) is the usual "replacement of another round is renumbering this number."
        store.append(id, Turn("Again", "Okay", "succeeded"))
        assertTrue(store.setTitle(id, "Again"))
        assertEquals(listOf("Again"), store.list().map { it.title })
    }

    /** When deleting a conversation, the generation is permanently increased by one: the round of writing back at the end of the old generation is discarded, and the deleted conversation will not be written back. */
    @Test fun staleRunWriteDoesNotReviveADeletedConversation() {
        val dir = tmp.newFolder("c")
        val store = ConversationStore(dir)
        val id = store.newConversation()
        val runEpoch = store.epoch(id)
        store.append(id, Turn("Check the weather", "Clear", "succeeded"))
        store.setProject(id, "proj-sidecar")

        store.delete(id)
        assertEquals(runEpoch + 1, store.epoch(id))

        store.append(id, Turn("Check the weather", "Stopped", "cancelled", runId = "r1"), runEpoch = runEpoch)

        assertEquals(emptyList<Turn>(), store.turns(id))
        assertTrue(store.list(includeArchived = true).isEmpty())
        assertNull(store.projectId(id))
        assertFalse(java.io.File(dir, "$id.json").exists())
        // The tombstone is still there: the title and other documents cannot be written back
        assertFalse(store.setTitle(id, "Weather"))
        assertFalse(java.io.File(dir, "$id.title").exists())
    }

    /** The newly triggered run after deletion will get the new generation that has been added: the first result can still be written under the original conversation number (the scheduled plan will not be invalidated due to deletion). */
    @Test fun writeWithTheCurrentEpochStartsAFreshConversationAfterDelete() {
        val dir = tmp.newFolder("c")
        val store = ConversationStore(dir)
        val id = store.newConversation()
        val staleEpoch = store.epoch(id)
        store.append(id, Turn("Every day, check the weather", "Yesterday, it was clear", "succeeded"))
        store.delete(id)

        // Deleting scheme: Current (new) generation is recorded when creating
        val freshEpoch = store.epoch(id)
        store.append(id, Turn("Every day, check the weather", "Yesterday, it was clear", "succeeded", runId = "run-old"), runEpoch = staleEpoch)
        assertTrue(store.turns(id).isEmpty())

        store.append(id, Turn("Every day, check the weather", "It's clear today", "succeeded", runId = "run-new"), runEpoch = freshEpoch)
        assertEquals(listOf("It's clear today"), store.turns(id).map { it.outcome })
        assertEquals(listOf(id), store.list().map { it.id })

        // The two runs are interleaved: if the old run is written back one step later, it will still be rejected, and the new results will be kept as they are.
        store.append(id, Turn("Every day, check the weather", "Old run-up", "cancelled", runId = "run-old"), runEpoch = staleEpoch)
        assertEquals(listOf("It's clear today"), store.turns(id).map { it.outcome })
    }

    /** Generations are retained across processes: the reopened ConversationStore does not have an in-process tombstone, and the writeback of the old generation is still rejected. */
    @Test fun staleEpochIsRejectedByANewStoreInstance() {
        val dir = tmp.newFolder("c")
        val first = ConversationStore(dir)
        val id = first.newConversation()
        val runEpoch = first.epoch(id)
        first.append(id, Turn("Check the weather", "Clear", "succeeded"))
        first.delete(id)

        val reopened = ConversationStore(dir)
        assertEquals(runEpoch + 1, reopened.epoch(id))
        reopened.append(id, Turn("Check the weather", "It's a patch", "succeeded"), runEpoch = runEpoch)

        assertTrue(reopened.turns(id).isEmpty())
        assertTrue(reopened.list().isEmpty())
        assertFalse(java.io.File(dir, "$id.json").exists())
    }

    /** If half of the history deletion fails (side files cannot be deleted), the history is retained; retry the deletion to advance the generation again. After deletion, the old generation is still expired. */
    @Test fun failedDeleteKeepsHistoryAndTheEpochStaysMonotonic() {
        val dir = tmp.newFolder("c")
        val store = ConversationStore(dir)
        val id = store.newConversation()
        store.append(id, Turn("Check the weather", "Clear", "succeeded"))
        val runEpoch = store.epoch(id)
        val blocker = java.io.File(dir, "$id.json.tmp")
        assertTrue(blocker.mkdir())
        val child = java.io.File(blocker, "keep")
        child.writeText("data")

        assertThrows(IOException::class.java) { store.delete(id) }
        // History (main file undeleted) and generation: old runback still denied
        assertEquals(listOf(id), store.list().map { it.id })
        assertTrue(store.epoch(id) > runEpoch)
        store.append(id, Turn("Old Run", "It's a patch", "succeeded"), runEpoch = runEpoch)
        assertEquals(listOf("Check the weather"), store.turns(id).map { it.userText })

        child.delete()
        assertTrue(blocker.delete())
        store.delete(id)
        assertFalse(java.io.File(dir, "$id.json").exists())
    }

    @Test fun corruptFileReadsAsEmpty() {
        val dir = tmp.newFolder("c")
        val s = ConversationStore(dir)
        java.io.File(dir, "x.json").writeText("{not json")
        assertEquals(emptyList<Turn>(), s.turns("x"))
        s.append("x", Turn("a", "b", "cancelled"))
        assertEquals(1, s.turns("x").size)
    }

    @Test fun corruptFileIsMovedAsideNotOverwritten() {
        val dir = tmp.newFolder("c")
        val s = ConversationStore(dir)
        java.io.File(dir, "x.json").writeText("{not json")
        s.append("x", Turn("a", "b", "cancelled"))
        val aside = dir.listFiles().orEmpty().filter { it.name.startsWith("x.json.corrupt-") }
        assertEquals(1, aside.size)
        assertEquals("{not json", aside.single().readText())
        assertEquals(listOf(Turn("a", "b", "cancelled")), s.turns("x").map { it.copy(atMs = null) })
        assertEquals(listOf("x"), s.list().map { it.id })
    }

    @Test fun listsConversationsNewestFirst() {
        val dir = tmp.newFolder("c")
        val s = ConversationStore(dir)
        val a = s.newConversation()
        val b = s.newConversation()
        s.append(a, Turn("Check the weather", "Clear", "succeeded"))
        s.append(b, Turn("Tickets", "Okay", "succeeded"))
        s.append(b, Turn("Resign", "Okay", "succeeded"))
        java.io.File(dir, "$a.json").setLastModified(1_000)
        java.io.File(dir, "$b.json").setLastModified(2_000)
        java.io.File(dir, "broken.json").writeText("{")
        assertEquals(listOf(b to "Tickets", a to "Check the weather"), s.list().map { it.id to it.title })
    }

    @Test fun unverifiedTurnKeepsItsNote() {
        val dir = tmp.newFolder()
        val id = ConversationStore(dir).let { s -> s.newConversation().also { s.append(it, Turn("Balance check", "Balance 10", "unverified", note = "Block screens")) } }
        assertEquals(listOf(Turn("Balance check", "Balance 10", "unverified", note = "Block screens")), ConversationStore(dir).turns(id).map { it.copy(atMs = null) })
    }

    @Test fun turnKeepsItsRunId() {
        val dir = tmp.newFolder()
        val s = ConversationStore(dir)
        val id = s.newConversation()
        s.append(id, Turn("Check the weather", "Clear", "succeeded", runId = "20261023-120000-abc123"))
        s.append(id, Turn("Old", "Okay", "succeeded"))
        assertEquals(listOf("20261023-120000-abc123", null), ConversationStore(dir).turns(id).map { it.runId })
    }

    @Test fun memoryNotesStoredWithoutContentAndStripped() {
        val dir = tmp.newFolder()
        val store = ConversationStore(dir)
        val note = com.wangzan101.ultronpro.core.learn.memory.MemoryNote(com.wangzan101.ultronpro.core.learn.memory.NoteKind.added, "m1", "t1", null)
        val other = com.wangzan101.ultronpro.core.learn.memory.MemoryNote(com.wangzan101.ultronpro.core.learn.memory.NoteKind.pending, "m2", "t2", "m2")
        store.append("c1", Turn("Takeout", "ok", "succeeded", runId = "r1"))
        store.updateTurn("c1", "r1") { it.copy(memoryNotes = listOf(note, other), usedMemory = listOf("m1", "m3")) }
        val raw = java.io.File(dir, "c1.json").readText()
        assertTrue(raw.contains("\"memoryId\":\"m1\""))
        assertFalse(raw.contains("text"))
        assertEquals(listOf(note, other), ConversationStore(dir).turns("c1").single().memoryNotes)
        store.stripMemory(setOf("m1"))
        val t = ConversationStore(dir).turns("c1").single()
        assertEquals(listOf(other), t.memoryNotes)
        assertEquals(listOf("m3"), t.usedMemory)
        store.stripMemory(null)
        assertTrue(ConversationStore(dir).turns("c1").single().memoryNotes.isEmpty())
    }

    @Test fun filesKeptPerTurn() {
        val dir = tmp.newFolder("c")
        val a = ConversationStore(dir)
        val id = a.newConversation()
        val f = SharedFile("Figure png", 1234, "Download/ULTRON-PRO/ diagram. png", "content://media/external/downloads/7")
        a.append(id, Turn("Draw", "Okay", "succeeded"), listOf(f))
        a.append(id, Turn("Again", "Okay", "succeeded"))
        val b = ConversationStore(dir)
        assertEquals(listOf(listOf(f), emptyList()), b.records(id).map { it.second })
        assertEquals(2, b.turns(id).size)
    }

    // When adding memory prompts or deleting memories after the task, the file cards of this round cannot be lost.
    @Test fun filesSurviveNoteUpdatesAndStrip() {
        val dir = tmp.newFolder("d")
        val store = ConversationStore(dir)
        val f = SharedFile("Table csv", 10, "Download/ULTRON-PRO/ Table. csv", "content://media/external/downloads/8")
        store.append("c1", Turn("Export", "Okay", "succeeded", runId = "r1"), listOf(f))
        val note = com.wangzan101.ultronpro.core.learn.memory.MemoryNote(com.wangzan101.ultronpro.core.learn.memory.NoteKind.added, "m1", "t1", null)
        store.updateTurn("c1", "r1") { it.copy(memoryNotes = listOf(note)) }
        store.stripMemory(null)
        val r = ConversationStore(dir).records("c1").single()
        assertEquals(listOf(f), r.second)
        assertTrue(r.first.memoryNotes.isEmpty())
    }

    // Writes the number of any conversation: saves the round, changes the round, removes the reminder
    @Test fun announcesChangedConversations() = kotlinx.coroutines.test.runTest {
        val s = ConversationStore(tmp.newFolder("c"))
        val seen = mutableListOf<String>()
        val deleted = mutableListOf<String>()
        backgroundScope.launch(kotlinx.coroutines.test.UnconfinedTestDispatcher(testScheduler)) { s.changes.collect { seen += it } }
        backgroundScope.launch(kotlinx.coroutines.test.UnconfinedTestDispatcher(testScheduler)) { s.deletions.collect { deleted += it } }
        s.append("a", Turn("Check the weather", "Clear", "succeeded", runId = "r1", usedMemory = listOf("m1")))
        s.append("b", Turn("Tickets", "Okay", "succeeded"))
        s.updateTurn("a", "r1") { it.copy(outcome = "# The clouds are turning") }
        s.updateTurn("a", "missing") { it }
        s.stripMemory(setOf("m1"))
        assertEquals(listOf("a", "b", "a", "a"), seen)
        // Only when we delete the conversation
        assertEquals(emptyList<String>(), deleted)
    }

    /** Which page the conversation starts from: record it in the .page file next to it, and it will be included in the list; the old conversation will be read as usual without it; delete the conversation and delete it together. */
    @Test fun pageOriginPersistsAndIsOptional() {
        val dir = tmp.newFolder("c")
        val a = ConversationStore(dir)
        val plain = a.newConversation()
        a.append(plain, Turn("Check the weather", "Clear", "succeeded"))
        val paged = a.newConversation()
        assertTrue(a.setPageOrigin(paged, PageOrigin("https://shop.example.com/s?k=1", "shop.example.com", "Search")))
        a.append(paged, Turn("Pick one", "Okay", "succeeded"))
        val b = ConversationStore(dir)
        assertEquals(PageOrigin("https://shop.example.com/s?k=1", "shop.example.com", "Search"), b.pageOrigin(paged))
        assertEquals(null, b.pageOrigin(plain))
        val listed = b.list().associateBy { it.id }
        assertEquals("shop.example.com", listed.getValue(paged).page?.host)
        assertEquals(null, listed.getValue(plain).page)
        // The format of the dialogue document remains unchanged: no more fields
        assertFalse(java.io.File(dir, "$paged.json").readText().contains("shop.example.com"))
        // It's broken. page
        java.io.File(dir, "$plain.page").writeText("{not json")
        assertEquals(null, b.pageOrigin(plain))
        b.delete(paged)
        assertFalse(java.io.File(dir, "$paged.page").exists())
        assertFalse(b.setPageOrigin(paged, PageOrigin("https://a.example/", "a.example")))
    }

    /**
     * The following is a post-renewal blog that has been published in the blog of the Global Voices Online: "What is the user talking at this time?": "The capsules are then followed by the conversation, not by the time of the document"
     * Newly opened conversations that have not yet been spoken are recorded as [CurrentChat.Fresh]; when deleting it, they will be cleared together; this file will not be entered into the conversation list.
     */
    @Test fun remembersTheConversationOnScreen() {
        val dir = tmp.newFolder("c")
        val a = ConversationStore(dir)
        val id = a.newConversation()
        a.append(id, Turn("Check the weather", "Clear", "succeeded"))
        assertEquals(null, a.currentChat())

        a.setCurrent(CurrentChat.Fresh)
        assertEquals(CurrentChat.Fresh, a.currentChat())
        // There is no dialogue document for the new conversation. Read it back after restarting
        assertEquals(CurrentChat.Fresh, ConversationStore(dir).currentChat())
        assertEquals(listOf(id), ConversationStore(dir).list().map { it.id })

        a.setCurrent(CurrentChat.Open(id))
        assertEquals(CurrentChat.Open(id), ConversationStore(dir).currentChat())
        assertEquals(CurrentChat.Open(id), ConversationStore(dir).current.value)
        // Write in next to the current file, do not move the dialogue file, do not add a list
        assertEquals(setOf("$id.json", "current"), dir.list()!!.toSet())
        assertEquals(listOf(id), a.list().map { it.id })

        // Delete the conversation: clear the records that point to it and the capsule goes back to the nearest one
        a.delete(id)
        assertEquals(null, ConversationStore(dir).currentChat())
    }

    /** The branch is copied to the selected round (inclusive), and subsequent ones are not copied; the source conversation remains unchanged. */
    @Test fun branchCopiesThroughTheChosenTurn() {
        val dir = tmp.newFolder("c")
        val store = ConversationStore(dir)
        val source = store.newConversation()
        store.append(source, Turn("One", "Ace", "succeeded", atMs = 11L))
        store.append(source, Turn("Two", "B", "succeeded", atMs = 22L))
        store.append(source, Turn("III", "c", "succeeded", atMs = 33L))
        val target = store.newConversation()
        assertTrue(store.branch(source, target, throughTurn = 1))
        assertEquals(
            listOf(Turn("One", "Ace", "succeeded", atMs = 11L), Turn("Two", "B", "succeeded", atMs = 22L)),
            ConversationStore(dir).turns(target),
        )
        // The source dialogue is still three rounds
        assertEquals(listOf("One", "Two", "III"), store.turns(source).map { it.userText })
    }

    /** The branch takes away the title, web page source and branch source, but does not take away the top. */
    @Test fun branchCopiesTitlePageAndOriginButNotPin() {
        val dir = tmp.newFolder("c")
        val store = ConversationStore(dir)
        val source = store.newConversation()
        store.append(source, Turn("Check the weather", "Clear", "succeeded"))
        store.setTitle(source, "Original dialogue")
        store.setPinned(source, true, at = 1L)
        val page = PageOrigin("https://a.example/", "a.example", "Example:")
        store.setPageOrigin(source, page)
        val target = store.newConversation()
        val origin = BranchOrigin(source, 0, afterTurn = true, at = 123L)
        assertTrue(store.branch(source, target, 0, title = "· Branch", origin = origin))
        val again = ConversationStore(dir)
        assertEquals("· Branch", again.title(target))
        assertEquals(page, again.pageOrigin(target))
        assertEquals(origin, again.branchOrigin(target))
        assertEquals(null, again.pinnedAt(target))
    }

    /** The source does not exist, the source file is damaged, the round is out of bounds, and the target already has a dialogue file: all return false and write nothing. */
    @Test fun branchRejectsBadInput() {
        val dir = tmp.newFolder("c")
        val store = ConversationStore(dir)
        val source = store.newConversation()
        store.append(source, Turn("One", "Ace", "succeeded"))
        store.append(source, Turn("Two", "B", "succeeded"))
        val target = store.newConversation()

        assertFalse(store.branch("missing", target, 0))
        assertFalse(java.io.File(dir, "$target.json").exists())

        java.io.File(dir, "broken.json").writeText("{not json")
        assertFalse(store.branch("broken", target, 0))

        assertFalse(store.branch(source, target, throughTurn = 2))
        assertFalse(store.branch(source, target, throughTurn = -1))
        assertFalse(java.io.File(dir, "$target.json").exists())
        assertFalse(java.io.File(dir, "$target.branch").exists())

        store.append(target, Turn("Existing", "Okay", "succeeded"))
        assertFalse(store.branch(source, target, 0))
        assertEquals(listOf("Existing"), store.turns(target).map { it.userText })
    }

    /** Branches can branch again, the number of rounds is calculated based on the content of the branch at the previous level, and the source points to the previous conversation. */
    @Test fun branchOfBranchWorks() {
        val dir = tmp.newFolder("c")
        val store = ConversationStore(dir)
        val source = store.newConversation()
        store.append(source, Turn("One", "Ace", "succeeded"))
        store.append(source, Turn("Two", "B", "succeeded"))
        store.append(source, Turn("III", "c", "succeeded"))
        val middle = store.newConversation()
        assertTrue(store.branch(source, middle, 2, origin = BranchOrigin(source, 2, afterTurn = true, at = 1L)))
        val leaf = store.newConversation()
        assertTrue(store.branch(middle, leaf, 0, origin = BranchOrigin(middle, 0, afterTurn = true, at = 2L)))
        assertEquals(listOf("One"), store.turns(leaf).map { it.userText })
        assertEquals(middle, store.branchOrigin(leaf)?.parentId)
        assertEquals(source, store.branchOrigin(middle)?.parentId)
    }

    /** When deleting a conversation, the branch source is also deleted. */
    @Test fun deleteRemovesBranchSidecar() {
        val dir = tmp.newFolder("c")
        val store = ConversationStore(dir)
        val source = store.newConversation()
        store.append(source, Turn("One", "Ace", "succeeded"))
        val target = store.newConversation()
        assertTrue(store.branch(source, target, 0, origin = BranchOrigin(source, 0, afterTurn = true, at = 1L)))
        val origin = java.io.File(dir, "$target.branch")
        assertTrue(origin.isFile)
        store.delete(target)
        assertFalse(origin.exists())
        assertEquals(null, store.branchOrigin(target))
    }

    /** List with branch source; normal conversations, old conversations without .branch are null. */
    @Test fun listExposesBranchOrigin() {
        val dir = tmp.newFolder("c")
        val store = ConversationStore(dir)
        val source = store.newConversation()
        store.append(source, Turn("One", "Ace", "succeeded"))
        val target = store.newConversation()
        val origin = BranchOrigin(source, 0, afterTurn = true, at = 9L)
        assertTrue(store.branch(source, target, 0, origin = origin))
        val listed = ConversationStore(dir).list().associateBy { it.id }
        assertEquals(origin, listed.getValue(target).branchOf)
        assertEquals(null, listed.getValue(source).branchOf)
    }

    /** Re-ask from user message: Only copy the rounds before this round, the source is recorded as after=false. */
    @Test fun branchBeforeCopiesOnlyEarlierTurns() {
        val dir = tmp.newFolder("c")
        val store = ConversationStore(dir)
        val source = store.newConversation()
        store.append(source, Turn("One", "Ace", "succeeded"))
        store.append(source, Turn("Two", "B", "succeeded"))
        store.append(source, Turn("III", "c", "succeeded"))
        val page = PageOrigin("https://a.example/", "a.example", "Example:")
        store.setPageOrigin(source, page)
        val target = store.newConversation()
        val origin = BranchOrigin(source, 1, afterTurn = false, at = 2L)

        assertTrue(store.branchBefore(source, target, beforeTurn = 1, title = "· Branch", origin = origin))

        assertEquals(listOf("One"), ConversationStore(dir).turns(target).map { it.userText })
        assertEquals(origin, store.branchOrigin(target))
        assertEquals(page, store.pageOrigin(target))
        assertEquals(listOf("One", "Two", "III"), store.turns(source).map { it.userText })
    }

    /** There are no rounds before the first round: the branch is empty and does not enter the side column; the title and source have been written, and the first sentence is saved and used later. */
    @Test fun branchBeforeTheFirstTurnMakesAnEmptyBranch() {
        val dir = tmp.newFolder("c")
        val store = ConversationStore(dir)
        val source = store.newConversation()
        store.append(source, Turn("One", "Ace", "succeeded"))
        val target = store.newConversation()
        val origin = BranchOrigin(source, 0, afterTurn = false, at = 3L)

        assertTrue(store.branchBefore(source, target, beforeTurn = 0, title = "i. Branches", origin = origin))

        assertEquals(emptyList<Turn>(), store.turns(target))
        assertTrue(java.io.File(dir, "$target.json").isFile)
        assertTrue(store.list().none { it.id == target })
        assertEquals("i. Branches", store.title(target))
        assertEquals(origin, store.branchOrigin(target))
        store.append(target, Turn("Change the question", "Another answer", "succeeded"))
        assertEquals(listOf("Change the question"), store.turns(target).map { it.userText })
        assertTrue(store.list().any { it.id == target })
    }

    /** Request also rejects bad input: the source does not exist, the round is out of bounds, and the target already has a file. */
    /** The personality binding can be read back; only the changes will be remembered when switching, and the same one will not be repeated if rewritten; null means returning to the default. */
    @Test fun personaBindingRoundTripsAndRecordsSwitches() {
        val dir = tmp.newFolder("c")
        val store = ConversationStore(dir)
        val id = store.newConversation()
        assertNull(store.persona(id))
        assertTrue(store.setPersona(id, "p1", at = 10L))
        assertEquals("p1", ConversationStore(dir).persona(id)?.personaId)
        assertEquals(emptyList<PersonaSwitch>(), store.persona(id)?.history)
        assertTrue(store.setPersona(id, "p2", at = 20L))
        assertEquals(listOf(PersonaSwitch(20L, "p1", "p2")), store.persona(id)?.history)
        assertTrue(store.setPersona(id, "p2", at = 30L))
        assertEquals(1, store.persona(id)?.history?.size)
        assertTrue(store.setPersona(id, null))
        assertNull(store.persona(id))
        assertFalse(java.io.File(dir, "$id.persona").exists())
    }

    /** The branch copies the current personality and does not copy the switching record; delete the conversation and delete the adjacent files together. */
    @Test fun personaBindingFollowsBranchesAndDeletion() {
        val dir = tmp.newFolder("c")
        val store = ConversationStore(dir)
        val source = store.newConversation()
        store.append(source, Turn("One", "Ace", "succeeded"))
        store.append(source, Turn("Two", "B", "succeeded"))
        store.setPersona(source, "p1", at = 10L)
        store.setPersona(source, "p2", at = 20L)
        val target = store.newConversation()
        assertTrue(store.branch(source, target, throughTurn = 0))
        assertEquals("p2", store.persona(target)?.personaId)
        assertEquals(emptyList<PersonaSwitch>(), store.persona(target)?.history)
        store.delete(source)
        assertFalse(java.io.File(dir, "$source.persona").exists())
    }

    /** Illegal personality IDs will not be written; bad IDs in the side files will be ignored. */
    @Test fun personaBindingRejectsBadIds() {
        val dir = tmp.newFolder("c")
        val store = ConversationStore(dir)
        val id = store.newConversation()
        assertFalse(store.setPersona(id, "../escape"))
        assertNull(store.persona(id))
        java.io.File(dir, "$id.persona").writeText("""{"current":"../escape"}""")
        assertNull(store.persona(id))
    }

    /** Archived conversations do not enter the sidebar by default; use includeArchived when you want them all; they are still there when you change the instance, and come back after canceling the archive. */
    @Test fun archivedConversationsHiddenUntilRequested() {
        val dir = tmp.newFolder("c")
        val store = ConversationStore(dir)
        store.append("a", Turn("Check the weather", "Clear", "succeeded"))
        store.append("b", Turn("Tickets", "Okay", "succeeded"))

        assertTrue(store.setArchived("a", true, at = 123L))
        assertEquals(123L, store.archivedAt("a"))
        assertEquals(listOf("b"), store.list().map { it.id })
        assertEquals(setOf("a", "b"), store.list(includeArchived = true).map { it.id }.toSet())
        assertEquals(123L, store.list(includeArchived = true).first { it.id == "a" }.archivedAt)

        val reopened = ConversationStore(dir)
        assertEquals(123L, reopened.archivedAt("a"))
        assertEquals(listOf("b"), reopened.list().map { it.id })

        assertTrue(reopened.setArchived("a", false))
        assertNull(reopened.archivedAt("a"))
        assertEquals(setOf("a", "b"), reopened.list().map { it.id }.toSet())
    }

    /** When canceling the archive, note the recovery time; delete it together when deleting the conversation. */
    @Test fun unarchiveRecordsTheRestoreTime() {
        val dir = tmp.newFolder("c")
        val store = ConversationStore(dir)
        store.append("a", Turn("Check the weather", "Clear", "succeeded"))
        store.setArchived("a", true, at = 1L)

        assertTrue(store.setArchived("a", false, at = 456L))
        assertEquals(456L, store.restoredAt("a"))
        assertEquals(456L, ConversationStore(dir).list(includeArchived = true).single().restoredAt)

        store.delete("a")
        assertFalse(File(dir, "a.restored").exists())
        assertNull(ConversationStore(dir).restoredAt("a"))
    }

    /** When deleting an archived conversation, the adjacent files will also be deleted; use a new instance to view it so as not to be blocked by the deletion record in the process. */
    @Test fun deleteRemovesArchiveSidecar() {
        val dir = tmp.newFolder("c")
        val store = ConversationStore(dir)
        store.append("a", Turn("Check the weather", "Clear", "succeeded"))
        store.setArchived("a", true, at = 1L)
        assertTrue(File(dir, "a.archive").isFile)

        store.delete("a")

        assertFalse(File(dir, "a.archive").exists())
        assertNull(ConversationStore(dir).archivedAt("a"))
        assertTrue(ConversationStore(dir).list(includeArchived = true).isEmpty())
    }

    /** Branches branched from archived conversations are new and active and do not inherit the archive. */
    @Test fun branchDoesNotInheritArchive() {
        val dir = tmp.newFolder("c")
        val store = ConversationStore(dir)
        val source = store.newConversation()
        store.append(source, Turn("One", "Ace", "succeeded"))
        store.setArchived(source, true, at = 1L)
        val target = store.newConversation()

        assertTrue(store.branch(source, target, 0))

        assertNull(store.archivedAt(target))
        assertTrue(store.list().any { it.id == target })
        assertTrue(store.list().none { it.id == source })
    }

    /** If the file next to the archive cannot be read, it will be treated as not being archived and the list will not be blocked. */
    @Test fun corruptArchiveFileIsTreatedAsActive() {
        val dir = tmp.newFolder("c")
        val store = ConversationStore(dir)
        store.append("a", Turn("Check the weather", "Clear", "succeeded"))
        File(dir, "a.archive").writeText("not-a-time")

        assertNull(store.archivedAt("a"))
        assertEquals(listOf("a"), store.list().map { it.id })
    }

    /** When a new round of archived dialogue comes, the archive will be automatically unarchived; only changes to the existing round and only changes to the title will not be counted. */
    @Test fun appendClearsArchiveButEditingAnExistingTurnDoesNot() {
        val dir = tmp.newFolder("c")
        val store = ConversationStore(dir)
        store.append("a", Turn("Check the weather", "Clear", "succeeded"))
        store.setArchived("a", true, at = 1L)

        store.updateTurn("a", runId = "missing") { it }
        store.setTitle("a", "Weather")
        assertEquals(1L, store.archivedAt("a"))

        store.append("a", Turn("What about tomorrow?", "It's clear", "succeeded"))

        assertNull(store.archivedAt("a"))
        assertTrue(store.list().any { it.id == "a" })
    }

    @Test fun generatedAudiosSurviveReopen() {
        val dir = tmp.newFolder("audio")
        val store = ConversationStore(dir)
        val audios = listOf(
            GeneratedAudio("/workspace/out/audio/line.wav", 1_200L, "Hello", 42L),
            GeneratedAudio("/workspace/out/audio/two.mp3", null, null, null),
        )
        store.append("a", Turn("Say a word", "Okay", "succeeded", audios = audios))
        assertEquals(audios, ConversationStore(dir).turns("a").single().audios)
    }

    @Test fun projectSidecarPersistsInheritsOnBranchAndCleansOnDelete() {
        val dir = tmp.newFolder("project-sidecar")
        val store = ConversationStore(dir)
        val a = store.newConversation()
        store.append(a, Turn("First round", "Okay", "succeeded"))
        assertTrue(store.setProject(a, "proj-1"))
        assertFalse(store.setProject(a, "../bad"))
        assertEquals("proj-1", ConversationStore(dir).projectId(a))
        assertEquals("proj-1", store.list().single { it.id == a }.projectId)

        val branched = store.newConversation()
        assertTrue(store.branch(a, branched, 0))
        assertEquals("proj-1", ConversationStore(dir).projectId(branched))

        // Remove source dialogue link to clear its .project side file, branch reserved
        store.delete(a)
        assertNull(store.projectId(a))
        assertFalse(File(dir, "$a.project").exists())
        assertFalse(store.setProject(a, "proj-2"))
        assertEquals("proj-1", store.projectId(branched))

        // Untie and return to independent dialogue
        assertTrue(store.setProject(branched, null))
        assertNull(store.projectId(branched))
        assertFalse(File(dir, "$branched.project").exists())
    }

    // The caller's turn is the one that's been written; the call record is replaced by the number, the number is pressed, the line is reread and the conversation is deleted with the log
    @Test fun callRecordsRoundTrip() {
        val dir = tmp.newFolder()
        val store = ConversationStore(dir)
        val turn = Turn("What time is it?", "Nine o'clock", "desk", atMs = 300, callId = "a")
        store.append("p", turn)
        assertEquals("a", ConversationStore(dir).turns("p").single().callId)
        store.append("plain", Turn("Problem", "Result", "succeeded"))
        assertFalse("callId" in File(dir, "plain.json").readText())

        store.recordCall("p", ConversationCall("b", 500))
        store.recordCall("p", ConversationCall("a", 200))
        store.recordCall("p", ConversationCall("a", 200, 400, ConversationCall.END_IDLE, spoke = true))
        val calls = ConversationStore(dir).calls("p")
        assertEquals(listOf("a", "b"), calls.map { it.id })
        assertEquals(400L, calls.first().endMs)
        assertEquals(ConversationCall.END_IDLE, calls.first().endReason)
        assertEquals(emptyList<ConversationCall>(), store.calls("plain"))

        store.delete("p")
        assertEquals(emptyList<ConversationCall>(), ConversationStore(dir).calls("p"))
        assertFalse(dir.listFiles().orEmpty().any { it.name.endsWith(".calls") })
    }

    @Test fun generatedVideosSurviveReopen() {
        val dir = tmp.newFolder("video")
        val store = ConversationStore(dir)
        val videos = listOf(
            com.wangzan101.ultronpro.core.agent.GeneratedVideo("/workspace/out/video/take.mp4", 5_000L, 1280, 720, "The sunset on the beach", 42L),
            com.wangzan101.ultronpro.core.agent.GeneratedVideo("/workspace/out/video/raw.mp4"),
        )
        store.append("a", Turn("Generate a paragraph", "Okay", "succeeded", videos = videos))
        assertEquals(videos, ConversationStore(dir).turns("a").single().videos)
    }

    @Test fun miniAppMarksSurviveReopen() {
        val dir = tmp.newFolder("miniapp")
        val store = ConversationStore(dir)
        val marks = listOf(
            com.wangzan101.ultronpro.core.miniapp.MiniAppMark("ledger-3f9a", "Recording"),
            com.wangzan101.ultronpro.core.miniapp.MiniAppMark("ledger-3f9a", "Recording", batch = 7L),
        )
        store.append("a", Turn("Remember a lunch, 18", "Remember that", "succeeded", miniapps = marks))
        assertEquals(marks, ConversationStore(dir).turns("a").single().miniapps)
        // There's no such thing as the old record: it's empty
        store.append("b", Turn("Hello", "Hello", "succeeded"))
        assertEquals(emptyList<com.wangzan101.ultronpro.core.miniapp.MiniAppMark>(), ConversationStore(dir).turns("b").single().miniapps)
    }

    @Test fun deskChildUsageForwardsToActiveParentAndStopsAfterParentDelete() = runBlocking {
        val dir = tmp.newFolder("desk-usage")
        val store = ConversationStore(dir)
        store.setDeskParent("c1", "p")
        val firstUpdate = CompletableDeferred<ConversationUsage>()
        val observer = launch(start = CoroutineStart.UNDISPATCHED) {
            store.observeUsage("p").collect { usage ->
                if (usage.input > 0 && !firstUpdate.isCompleted) firstUpdate.complete(usage)
            }
        }
        val comp = RequestComposition("gpt-main", 2, 128_000, 100, 50, 20, 30, 10)
        val childMeter = store.meter("c1")
        // Even if the front desk conversation is not written in the first round (identified by liveDeskParents), the subtask and context are immediately synchronized with the parent's dialogue
        childMeter.request(comp)
        childMeter.record(Usage(120, 18, 80, cacheReported = true), 1)
        val expected1 = ConversationUsage(input = 120, output = 18, cached = 80, cacheReportedInput = 120, latest = comp)
        assertEquals(expected1, store.usageSnapshot("c1"))
        assertEquals(expected1, store.usageSnapshot("p"))
        assertEquals(expected1, withTimeout(5_000) { firstUpdate.await() })
        observer.cancel()

        // Fathers ' dialogue disks and repeats over and over again; branches do not inherit subtasks
        store.append("p", Turn("Check it out for me", "Okay", "desk"))
        val reopened = ConversationStore(dir)
        reopened.meter("c1").record(Usage(30, 5, 10, cacheReported = true), 1)
        val expected2 = ConversationUsage(input = 150, output = 23, cached = 90, cacheReportedInput = 150, latest = comp)
        assertEquals(expected2, reopened.usageSnapshot("p"))
        assertEquals(expected2, reopened.observeUsage("p").first())
        assertTrue(reopened.branch("p", "b", 0, origin = BranchOrigin("p", 0, true, 1)))
        assertEquals(ConversationUsage(), reopened.usageSnapshot("b"))

        // After deleting the parent dialogue, the child dialogue continues to be recorded and no more father dialogue. usage
        reopened.delete("p")
        assertFalse(File(dir, "p.json.usage").exists())
        reopened.meter("c1").record(Usage(40, 6), 1)
        assertEquals(ConversationUsage(input = 190, output = 29, cached = 90, cacheReportedInput = 150, latest = comp), reopened.usageSnapshot("c1"))
        assertEquals(ConversationUsage(), reopened.usageSnapshot("p"))
        assertFalse(File(dir, "p.json.usage").exists())

        ConversationStore(dir).meter("c1").record(Usage(10, 2), 1)
        assertFalse(File(dir, "p.json.usage").exists())
    }

    // The dialogue sent by the front desk did not choose the main model: the opening line was the choice of dialogue with the front desk (model or model group), and the task in the rear row was followed by the front desk re-election
    @Test fun deskChildRunsOnTheParentsMainChoice() {
        val store = ConversationStore(tmp.newFolder())
        store.setDeskParent("c1", "p")
        assertNull(store.runMainChoice("c1"))
        store.setSettings("p", ConversationSettings(ModelChoice.Group("group-1")))
        assertEquals(ModelChoice.Group("group-1"), store.runMainChoice("c1"))
        store.setSettings("p", ConversationSettings(ModelChoice.Model("cfg-x")))
        assertEquals(ModelChoice.Model("cfg-x"), store.runMainChoice("c1"))
        // The sub-dialogue didn't write by-products. The configuration cleanup wouldn't have been because it kept this configuration
        assertEquals(ConversationSettings(), store.settings("c1"))
    }

    // The choice of the front desk conversation is not written in the side file (the caller is not sending the dialogue page): first, the "following settings" are overwritten by the old side file
    @Test fun deskChildPrefersTheParentsUnsavedChoice() {
        val store = ConversationStore(tmp.newFolder())
        store.setDeskParent("c1", "p")
        store.setSettings("p", ConversationSettings(ModelChoice.Model("cfg-old")))
        store.setPendingMainChoice("p", ModelChoice.Model("cfg-x"))
        assertEquals(ModelChoice.Model("cfg-x"), store.runMainChoice("c1"))
        store.setPendingMainChoice("p", null)
        assertNull(store.runMainChoice("c1"))
    }

    // You've chosen your own dialogue; you've not been sent to talk without looking at others
    @Test fun ownMainChoiceWinsAndPlainChatsIgnoreOthers() {
        val store = ConversationStore(tmp.newFolder())
        store.setDeskParent("c1", "p")
        store.setSettings("p", ConversationSettings(ModelChoice.Model("cfg-x")))
        store.setSettings("c1", ConversationSettings(ModelChoice.Model("cfg-own")))
        assertEquals(ModelChoice.Model("cfg-own"), store.runMainChoice("c1"))
        assertNull(store.runMainChoice("plain"))
    }

    @Test fun editTurnUserTextUpdatesOnlyTargetTurnAndPreservesFilesAndLaterTurns() {
        val dir = tmp.newFolder()
        val store = ConversationStore(dir)
        val f0 = SharedFile("a.txt", 10, "Download/ULTRON-PRO/a.txt", "content://a")
        store.append("c1", Turn("first prompt", "first reply", "succeeded", runId = "r0"), listOf(f0))
        store.append("c1", Turn("second prompt", "second reply", "succeeded", runId = "r1"))

        assertFalse(store.editTurnUserText("c1", 0, "   "))
        assertFalse(store.editTurnUserText("c1", 2, "nope"))
        assertFalse(store.editTurnUserText("missing", 0, "nope"))
        assertTrue(store.editTurnUserText("c1", 0, "edited first prompt"))
        assertTrue(store.editTurnUserText("c1", 0, "edited first prompt v2"))

        val records = ConversationStore(dir).records("c1")
        assertEquals(2, records.size)
        assertEquals("edited first prompt v2", records[0].first.userText)
        assertTrue(records[0].first.edited)
        assertEquals(listOf("first prompt", "edited first prompt"), records[0].first.editHistory)
        assertEquals("first reply", records[0].first.outcome)
        assertEquals("r0", records[0].first.runId)
        assertEquals(listOf(f0), records[0].second)
        assertEquals("second prompt", records[1].first.userText)
        assertFalse(records[1].first.edited)
        assertEquals("second reply", records[1].first.outcome)
    }

    @Test fun truncateFromDropsTargetAndLaterTurns() {
        val dir = tmp.newFolder()
        val store = ConversationStore(dir)
        store.append("c1", Turn("t0", "a0", "succeeded"))
        store.append("c1", Turn("t1", "a1", "succeeded"))
        store.append("c1", Turn("t2", "a2", "succeeded"))

        assertFalse(store.truncateFrom("c1", -1))
        assertFalse(store.truncateFrom("c1", 3))
        assertFalse(store.truncateFrom("missing", 0))

        assertTrue(store.truncateFrom("c1", 1))
        assertEquals(listOf("t0"), ConversationStore(dir).turns("c1").map { it.userText })

        assertTrue(store.truncateFrom("c1", 0))
        assertTrue(ConversationStore(dir).turns("c1").isEmpty())
    }

    // Edited and re-issued: the new round is kept in the pre-version, but not "edited unreproduced"
    @Test fun resentTurnKeepsEditHistoryButIsNoLongerMarkedEdited() {
        val dir = tmp.newFolder()
        val store = ConversationStore(dir)
        store.append("c1", Turn("v1", "a1", "succeeded"))
        assertTrue(store.truncateFrom("c1", 0))
        store.carryEditHistory("c1", "v2", listOf("v1"))
        store.append("c1", Turn("v2", "a2", "succeeded"))

        val stored = ConversationStore(dir).turns("c1").single()
        assertEquals("v2", stored.userText)
        assertFalse(stored.edited)
        assertEquals(listOf("v1"), stored.editHistory)
    }

    // List reading process summary table: first full sweep, then various writings are updated in situ and dialogue files are not read again
    @Test fun listReadsSummaryTableAndWritesUpdateItInPlace() {
        val dir = tmp.newFolder()
        var reads = 0
        val s = ConversationStore(dir, readConversation = { reads++; it.readText() })
        s.append("a", Turn("Check the weather", "Clear", "succeeded"))
        s.append("b", Turn("Tickets", "Okay", "succeeded"))
        s.setDeskParent("child", "a")
        s.append("child", Turn("Submission", "Okay", "succeeded"))
        // List by the time of modification of the dialogue file, the file is only accurate to the kernel clock scale, and c may be written at the same time as they are: first, change the files to a fixed time earlier
        listOf("a", "b", "child").forEachIndexed { i, id -> java.io.File(dir, "$id.json").setLastModified(1_000L * (i + 1)) }
        assertEquals(setOf("a", "b"), s.list().map { it.id }.toSet())
        val loaded = reads

        s.rename("a", "Weather")
        s.setPinned("b", true, at = 5)
        s.setArchived("b", true, at = 6)
        s.setProject("a", "p1")
        s.setSettings("a", ConversationSettings(ModelChoice.Model("cfg")))
        s.append("c", Turn("New Dialogue", "Okay", "succeeded"))
        val listed = s.list(includeArchived = true).associateBy { it.id }
        assertEquals(loaded, reads)
        assertEquals("Weather", listed.getValue("a").title)
        assertEquals("p1", listed.getValue("a").projectId)
        assertEquals(5L, listed.getValue("b").pinnedAt)
        assertEquals(6L, listed.getValue("b").archivedAt)
        assertEquals("c", s.list().first().id)
        assertFalse(s.list().any { it.id == "b" })
        assertEquals(listOf("child"), s.deskChildren("a"))
        assertEquals(setOf("cfg"), s.referencedModelConfigIds())

        s.delete("a")
        assertEquals(setOf("b", "c", "child"), s.list(includeArchived = true).map { it.id }.toSet())
        assertTrue(s.referencedModelConfigIds().isEmpty())
        // New examples are coming out of the disk
        assertEquals(s.list(includeArchived = true), ConversationStore(dir).list(includeArchived = true))
    }
}
