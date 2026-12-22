package com.wangzan101.ultronpro.ui

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.wangzan101.ultronpro.R
import com.wangzan101.ultronpro.ChineseUi
import com.wangzan101.ultronpro.chat.ConversationStore
import com.wangzan101.ultronpro.chat.DeleteImpact
import com.wangzan101.ultronpro.chat.ProjectDeleteImpact
import com.wangzan101.ultronpro.chat.ProjectStore
import com.wangzan101.ultronpro.core.agent.TaskState
import com.wangzan101.ultronpro.core.agent.Turn
import com.wangzan101.ultronpro.settings.Prerequisites
import com.wangzan101.ultronpro.settings.RecommendedTaskStore
import com.wangzan101.ultronpro.takeover.Takeover
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID
import com.wangzan101.ultronpro.chat.ui.ChatScreen
import com.wangzan101.ultronpro.chat.ui.ChatViewModel
import com.wangzan101.ultronpro.chat.ui.ChatWithDrawer
import com.wangzan101.ultronpro.chat.ui.TaskActions

/**
 * Sidebar project grouping UI test: create a new project and initiate a conversation in it, display the project capsule at the top of the chat page,
 * Clean up member conversations and keep independent conversations when collapsing/expanding projects, renaming projects, and deleting projects.
 */
@RunWith(AndroidJUnit4::class)
class ProjectDrawerUiTest {
    @get:Rule(order = Int.MIN_VALUE) val chinese = ChineseUi()

    @get:Rule val compose = createComposeRule()

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val store = ConversationStore(File(context.cacheDir, "project-drawer-chat-" + UUID.randomUUID()))
    private val projects = ProjectStore(File(context.cacheDir, "project-drawer-proj-" + UUID.randomUUID()))
    private val recommendations = RecommendedTaskStore(File(context.cacheDir, "recommendations-" + UUID.randomUUID())).also {
        it.ensureLoaded { emptyList() }
    }
    private val removedProjects = mutableListOf<String>()

    private val actions = object : TaskActions {
        override fun start(goal: String, conversationId: String) {}
        override fun cancelIn(conversationId: String) {}
        override fun resumeIn(conversationId: String) {}
        override fun takeOverIn(conversationId: String) {}
        override fun handBackIn(conversationId: String) {}
        override fun finishedMyselfIn(conversationId: String) {}
        override fun skipIn(conversationId: String) {}
        override fun answerIn(conversationId: String, text: String) {}
        override fun approveIn(conversationId: String, key: Int) {}
        override fun declineIn(conversationId: String, key: Int) {}
    }

    private fun vm(
        projectImpact: ProjectDeleteImpact = ProjectDeleteImpact(conversations = 0, runningTasks = 0, schedules = 0),
    ) = ChatViewModel(
        CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
        MutableStateFlow(TaskState.Idle),
        MutableStateFlow(Takeover.Stage.None),
        actions,
        store,
        deletionImpact = { DeleteImpact(runningTask = false, schedules = 0) },
        removeConversation = { store.delete(it) },
        branchTitle = { "$it Branch" },
        sandboxReady = MutableStateFlow(false),
        io = Dispatchers.Main.immediate,
        projectStore = projects,
        projectDeletionImpact = { projectImpact },
        removeProject = { id ->
            removedProjects += id
            store.list(includeArchived = true).filter { it.projectId == id }.forEach { store.delete(it.id) }
            projects.delete(id)
        },
    )

    private fun show(vm: ChatViewModel, drawerOpen: Boolean) {
        compose.setContent {
            ChatWithDrawer(
                vm, Prerequisites.Check(emptyList()), reduceMotion = true,
                conversations = { store.list(includeArchived = true) }, conversationChanges = store.changes, conversationTitle = store::title,
                onSettings = {}, reopen = drawerOpen,
            ) { open ->
                ChatScreen(
                    vm, Prerequisites.Check(emptyList()), MutableStateFlow(null), MutableStateFlow(false),
                    reduceMotion = true, onOpenDrawer = open, openSettings = {}, recommendations = recommendations,
                )
            }
        }
        compose.waitForIdle()
    }

    // We'll start with more. This is the current; it's all cleared, without prejudice to the other sidebar tests
    @Before @After fun resetDrawerNav() {
        context.getSharedPreferences("drawer_nav", android.content.Context.MODE_PRIVATE).edit().clear().commit()
    }

    @Test fun createProjectShowsPillAndSupportsQuickNewChatFromHeader() {
        val vm = vm()
        show(vm, drawerOpen = true)

        // No " project " segment in the sidebar when no item is available; new entry is in " More " (open first if you keep it)
        compose.onNodeWithTag("drawer-projects-new").assertDoesNotExist()
        if (compose.onAllNodesWithTag("drawer-new-project").fetchSemanticsNodes().isEmpty()) {
            compose.onNodeWithTag("drawer-all-features").performClick()
        }
        compose.onNodeWithTag("drawer-new-project").performClick()
        compose.onNodeWithText("Dialogue in the project shared a paper", substring = true).assertIsDisplayed()
        compose.onNodeWithTag("project-name-field").performTextReplacement("ULTRON-PRO R & D")
        compose.onNodeWithTag("confirm-create-project").performClick()
        compose.waitForIdle()

        val created = projects.projects.value.single()
        assertEquals("ULTRON-PRO R & D", created.name)
        assertEquals(created.id, vm.ui.value.projectId)
        compose.onNode(hasText("ULTRON-PRO R & D") and hasAnyAncestor(hasTestTag("chat-project-pill"))).assertIsDisplayed()

        compose.onNodeWithContentDescription("Menu").performClick()
        compose.onNode(hasTestTag("project-header") and hasText("ULTRON-PRO R & D")).assertExists()
        // With the project, there are no new items in the "More" entry for the "+" next to the "Project" title
        compose.onNodeWithTag("drawer-new-project").assertDoesNotExist()
        compose.onNodeWithTag("drawer-projects-new").assertExists()
        compose.onNode(hasTestTag("project-new-chat") and hasAnyAncestor(hasTestTag("drawer"))).performClick()
        compose.waitForIdle()

        assertEquals(created.id, vm.ui.value.projectId)
        compose.onNode(hasText("ULTRON-PRO R & D") and hasAnyAncestor(hasTestTag("chat-project-pill"))).assertIsDisplayed()
    }

    @Test fun collapseRenameAndDeleteProjectRemoveMembersOnly() {
        val existing = projects.create("Client").getOrThrow()
        store.append("c1", Turn("Structure discussion", "Okay", "succeeded"))
        store.setTitle("c1", "Structure discussion")
        store.setProject("c1", existing.id)
        store.append("c2", Turn("Members Chat", "Okay", "succeeded"))
        store.setTitle("c2", "Members Chat")
        store.setProject("c2", existing.id)
        store.append("c3", Turn("Independent dialogue", "Okay", "succeeded"))
        store.setTitle("c3", "Independent dialogue")

        val vm = vm(projectImpact = ProjectDeleteImpact(conversations = 2, runningTasks = 1, schedules = 2))
        show(vm, drawerOpen = true)

        // There are only two lines on the left side of the sidebar: 24 for normal dialogue, 60 for navigation text, project name, and dialogue in the project; the right line is 24
        fun bounds(node: androidx.compose.ui.test.SemanticsMatcher) = compose.onAllNodes(node, useUnmergedTree = true)[0].getUnclippedBoundsInRoot()
        val drawer = bounds(hasTestTag("drawer"))
        fun fromLeft(node: androidx.compose.ui.test.SemanticsMatcher) = (bounds(node).left - drawer.left).value
        val navText = context.getString(R.string.recommendations_title)
        val second = fromLeft(hasTestTag("project-name"))
        assertEquals(60f, second, 0.5f)
        assertEquals(second, fromLeft(hasText(navText) and hasAnyAncestor(hasTestTag("drawer-saved-tasks"))), 0.5f)
        assertEquals(second, fromLeft(hasText("Members Chat") and hasAnyAncestor(hasTestTag("conversation-row"))), 0.5f)
        assertEquals(24f, fromLeft(hasText("Independent dialogue") and hasAnyAncestor(hasTestTag("conversation-row"))), 0.5f)
        compose.onAllNodes(hasTestTag("conversation-time"), useUnmergedTree = true).fetchSemanticsNodes().forEach {
            assertEquals(24f, (drawer.right - androidx.compose.ui.unit.Dp(it.boundsInRoot.right / context.resources.displayMetrics.density)).value, 0.5f)
        }

        // The opening of the / collection project hides and re-shows members ' conversations
        compose.onNode(hasTestTag("conversation-row") and hasText("Members Chat")).assertExists()
        compose.onNode(hasTestTag("project-header") and hasText("Client")).performClick()
        compose.waitForIdle()
        assertEquals(0, compose.onAllNodesWithText("Members Chat").fetchSemanticsNodes().size)
        compose.onNode(hasTestTag("project-header") and hasText("Client")).performClick()
        compose.waitForIdle()
        compose.onNode(hasTestTag("conversation-row") and hasText("Members Chat")).assertExists()

        // Long renamed "end-side inner core" by header of the project
        compose.onNode(hasTestTag("project-header") and hasText("Client")).performTouchInput { longClick() }
        compose.onNodeWithTag("project-menu-rename").performClick()
        compose.onNodeWithTag("project-name-field").performTextReplacement("Side kernel")
        compose.onNodeWithTag("confirm-rename-project").performClick()
        compose.waitForIdle()
        compose.onNode(hasTestTag("project-header") and hasText("Side kernel")).assertExists()

        // Delete items by item header: confirm bullet windows to identify impacts and keep the original dialogue
        compose.onNode(hasTestTag("project-header") and hasText("Side kernel")).performTouchInput { longClick() }
        compose.onNodeWithTag("project-menu-delete").performClick()
        compose.onNodeWithTag("delete-project-body").assertExists()
        val body = compose.onNodeWithTag("delete-project-body").fetchSemanticsNode().config
            .getOrNull(SemanticsProperties.Text)?.joinToString { it.text }.orEmpty()
        assertTrue(body, "Side kernel" in body && "Stop" in body && "2" in body)

        compose.onNodeWithTag("confirm-delete-project").performClick()
        compose.waitUntil(5_000) { existing.id in removedProjects }
        compose.waitForIdle()

        assertEquals(0, compose.onAllNodesWithText("Side kernel").fetchSemanticsNodes().size)
        assertEquals(0, compose.onAllNodesWithText("Structure discussion").fetchSemanticsNodes().size)
        assertEquals(0, compose.onAllNodesWithText("Members Chat").fetchSemanticsNodes().size)
        compose.onNode(hasTestTag("conversation-row") and hasText("Independent dialogue")).assertExists()
    }

    @Test fun archivedListShowsProjectNameForProjectChats() {
        val project = projects.create("Scientific research projects").getOrThrow()
        store.append("c-arch", Turn("Archiving member", "Okay", "succeeded"))
        store.setTitle("c-arch", "Archiving member")
        store.setProject("c-arch", project.id)
        store.setArchived("c-arch", true)
        store.append("c-solo", Turn("Archive Independence", "Okay", "succeeded"))
        store.setTitle("c-solo", "Archive Independence")
        store.setArchived("c-solo", true)

        val vm = vm()
        show(vm, drawerOpen = true)

        compose.onNodeWithTag("drawer-archive").performClick()
        compose.waitForIdle()

        compose.onNode(hasTestTag("conversation-row") and hasText("Archiving member") and hasText("Scientific research projects")).assertExists()
        compose.onNode(hasTestTag("conversation-row") and hasText("Archive Independence")).assertExists()
    }
}
