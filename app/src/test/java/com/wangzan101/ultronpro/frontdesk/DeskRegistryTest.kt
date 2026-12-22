package com.wangzan101.ultronpro.frontdesk

import com.wangzan101.ultronpro.cap.sandbox.JVM_GATE
import com.wangzan101.ultronpro.cap.sandbox.SandboxDirs
import com.wangzan101.ultronpro.cap.sandbox.WorkspaceKey
import com.wangzan101.ultronpro.chat.AndroidBranchWorkspace
import com.wangzan101.ultronpro.chat.ConversationStore
import com.wangzan101.ultronpro.core.agent.TaskState
import com.wangzan101.ultronpro.core.agent.Turn
import com.wangzan101.ultronpro.core.frontdesk.DeskReport
import com.wangzan101.ultronpro.core.frontdesk.DeskSink
import com.wangzan101.ultronpro.core.frontdesk.DeskTaskPhase
import com.wangzan101.ultronpro.core.frontdesk.DeskTaskPort
import com.wangzan101.ultronpro.core.frontdesk.DeskTools
import com.wangzan101.ultronpro.core.frontdesk.DispatchOutcome
import com.wangzan101.ultronpro.core.workspace.SandboxTree
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class DeskRegistryTest {
    @get:Rule val tmp = TemporaryFolder()

    private class FakePort : DeskTaskPort {
        val states = HashMap<String, MutableStateFlow<TaskState>>()
        override fun dispatch(words: String, note: String, parentConversation: String, resultOf: String?): DispatchOutcome {
            states["new"] = MutableStateFlow(TaskState.Running(1, "Start"))
            return DispatchOutcome.Started("new")
        }
        override fun state(taskId: String): StateFlow<TaskState>? = states[taskId]
        override fun queuePosition(taskId: String): Int? = null
        override fun steer(taskId: String, words: String) = false
        override fun answer(taskId: String, words: String) = false
        override fun cancel(taskId: String) = false
    }

    private object NoSink : DeskSink {
        override suspend fun record(conversationId: String, report: DeskReport) {}
    }

    @Test fun registryRestoresFromTurns() {
        val store = ConversationStore(tmp.newFolder())
        store.append("p", Turn("Check the weather for me", "Okay, backstage", "desk", deskTasks = listOf("c1")))
        store.append("c1", Turn("Find out what weather is in the sky", "Clear", "succeeded"))
        store.setDeskParent("c1", "p")
        val port = FakePort().apply { states["c1"] = MutableStateFlow(TaskState.Succeeded("Clear")) }
        val registry = DeskRegistry(store, port, NoSink, { null })

        val desk = registry.desk("p")
        assertSame(desk, registry.desk("p"))
        val view = desk.active.value.single()
        assertEquals("c1", view.taskId)
        assertEquals("Find out what weather is in the sky", view.title)
        assertEquals(DeskTaskPhase.Done, view.state)
    }

    @Test fun executorDispatchIsTrackedByTheDesk() = runBlocking {
        val store = ConversationStore(tmp.newFolder())
        val registry = DeskRegistry(store, FakePort(), NoSink, { null })
        val result = registry.executor("p", AnyWords).execute(DeskTools.DISPATCH, buildJsonObject { put("words", "Check the weather") })
        assertEquals("started", result["status"].toString().trim('"'))
        assertEquals(listOf("new"), registry.desk("p").active.value.map { it.taskId })
    }

    @Test fun backgroundCarriesBoardAndMemory() = runBlocking {
        val store = ConversationStore(tmp.newFolder())
        val registry = DeskRegistry(store, FakePort(), NoSink, { "- Likes to lean against the window" })
        registry.executor("p", AnyWords).execute(DeskTools.DISPATCH, buildJsonObject { put("words", "Tickets") })
        val text = registry.background("p").render("Tickets")!!
        assertTrue(text.contains("Tickets"))
        assertTrue(text.contains("Likes to lean against the window"))
    }

    // There's a user's little application in the background of the front desk
    @Test fun backgroundCarriesTheUsersMiniApps() = runBlocking {
        val store = ConversationStore(tmp.newFolder())
        val said = mutableListOf<String>()
        val registry = DeskRegistry(store, FakePort(), NoSink, { null }, miniApps = { said += it; "• To be used in the collection of expenses" })
        val text = registry.background("p").render("Lunch spent 32")!!
        assertTrue(text, text.endsWith("${com.wangzan101.ultronpro.core.frontdesk.DeskBackground.miniAppsHeading()}\nAccount books · For spending"))
        assertEquals(listOf("Lunch spent 32"), said)
    }

    // After the session is deleted, its front desk is also closed, and a new front desk comes with the same number.
    @Test fun deletedConversationDropsItsDesk() {
        val store = ConversationStore(tmp.newFolder())
        val registry = DeskRegistry(store, FakePort(), NoSink, { null })
        val desk = registry.desk("p")
        store.append("p", Turn("Hello?", "Yes", "desk"))
        registry.forget("p")
        assertNotSame(desk, registry.desk("p"))
    }

    // This line is only shown when a user has copied a file previously sent into a sub-session and listed it individually (sandbox paths and bytes).
    @Test fun carriedInboxFilesAreListedWithSizes() = runBlocking {
        assumeTrue("JVM gate requires Unix file attributes", tmp.root.toPath().fileSystem.supportedFileAttributeViews().contains("unix"))
        val dirs = SandboxDirs(tmp.newFolder("sandbox"), tmp.newFolder("tmp"), tmp.newFolder("lib"), JVM_GATE, SandboxTree())
        val parent = dirs.workspace(WorkspaceKey.Conversation("p"))
        File(parent, "inbox/notes").mkdirs()
        File(parent, "inbox/a.pdf").writeText("PDF-1")
        File(parent, "inbox/notes/b.txt").writeText("BB")

        assertEquals(
            listOf("/workspace/inbox/a.pdf" to 5L, "/workspace/inbox/notes/b.txt" to 2L),
            carryInboxFiles(AndroidBranchWorkspace(dirs), "p", "c"),
        )
        val child = dirs.workspace(WorkspaceKey.Conversation("c"))
        assertEquals("PDF-1", File(child, "inbox/a.pdf").readText())
        assertEquals("BB", File(child, "inbox/notes/b.txt").readText())
    }

    // Sources and targets are analysed to the same workspace: the document is already in place, not copied, and listed as such.
    @Test fun sharedWorkspaceListsExistingInboxFiles() = runBlocking {
        assumeTrue("JVM gate requires Unix file attributes", tmp.root.toPath().fileSystem.supportedFileAttributeViews().contains("unix"))
        val dirs = SandboxDirs(tmp.newFolder("sandbox"), tmp.newFolder("tmp"), tmp.newFolder("lib"), JVM_GATE, SandboxTree())
        val shared = WorkspaceKey.Project("proj")
        File(dirs.workspace(shared), "inbox").mkdirs()
        File(dirs.workspace(shared), "inbox/a.pdf").writeText("PDF-1")
        val workspace = AndroidBranchWorkspace(dirs) { shared }

        assertEquals(listOf("/workspace/inbox/a.pdf" to 5L), carryInboxFiles(workspace, "p", "c"))
    }
}
