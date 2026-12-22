package com.wangzan101.ultronpro.settings.ui

import com.wangzan101.ultronpro.core.device.shell.HelperRestart
import com.wangzan101.ultronpro.ChineseUi
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performTextInput
import com.wangzan101.ultronpro.core.search.WebSearchProvider
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.wangzan101.ultronpro.capsule.CapsuleMode
import com.wangzan101.ultronpro.core.agent.SpeedFlags
import com.wangzan101.ultronpro.core.cap.sandbox.SandboxStatus
import com.wangzan101.ultronpro.core.device.shell.BuiltinShellStatus
import com.wangzan101.ultronpro.core.device.shell.ShizukuPlatformState
import com.wangzan101.ultronpro.settings.AccessibilityState
import com.wangzan101.ultronpro.settings.Problem
import com.wangzan101.ultronpro.settings.SystemStatus
import com.wangzan101.ultronpro.settings.WebSearchConfig
import com.wangzan101.ultronpro.task.ParallelCapability
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import androidx.compose.ui.Modifier
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import org.junit.runner.RunWith
import com.wangzan101.ultronpro.core.cap.phone.OperatingPace
import com.wangzan101.ultronpro.capsule.ui.CapsuleScreen
import com.wangzan101.ultronpro.ui.awaitOne
import com.wangzan101.ultronpro.ui.clickInDialog

@RunWith(AndroidJUnit4::class)
class SettingsScreenTest {
    @get:Rule(order = Int.MIN_VALUE) val chinese = ChineseUi()

    @get:Rule val compose = createComposeRule()

    private val ready = SystemStatus(34, BuiltinShellStatus.Running, AccessibilityState.On, notificationsAllowed = true)

    private fun home(
        status: SystemStatus = ready,
        mainModel: String? = "DeepSeek",
        onProblem: (Problem) -> Unit = {},
        opened: MutableList<String> = mutableListOf(),
    ) {
        compose.setContent {
            SettingsContent(
                status = status, androidRelease = "14", mainModel = mainModel, onBack = {}, onProblem = onProblem,
                onOpenModels = { opened += "models" }, onOpenPhoneOps = { opened += "phone" },
                onOpenMessagingChannels = { opened += "messaging" }, onOpenProactive = { opened += "proactive" },
                capsuleMode = CapsuleMode.DuringTasks, onOpenCapsule = { opened += "capsule" },
                onOpenLanguage = { opened += "language" },
                computerAccess = false, onOpenComputerAccess = { opened += "computer" },
                mcpServersCount = 0, onOpenMcpServers = { opened += "mcp" },
                memorySummary = com.wangzan101.ultronpro.memory.ui.MemorySummary(memories = 12, skills = 3),
                onOpenMemory = { opened += "memory" }, onOpenSkills = { opened += "skills" },
                onOpenAdvanced = { opened += "advanced" },
                versionName = "0.1.0", onOpenAbout = { opened += "about" },
            )
        }
    }

    /** The page is a whole column of scrolling content: first scroll this row into the viewport and then assert or click. */
    private fun scrollTo(text: String) {
        compose.awaitOne(text).performScrollTo()
        compose.waitForIdle()
    }

    /** Lines on the first page: Group and line names may be identical ( " models " ), rows are always under group names and last. */
    private fun homeRow(text: String) = compose.onAllNodesWithText(text).onLast().performScrollTo()

    @Test
    fun homeShowsGroupsStatusAndValues() {
        home()
        // When everything is normal, leave the status card on top
        compose.onNodeWithTag("settings-status").assertDoesNotExist()
        // The first page does not write the group name (the "model" only has the line itself) nor does it automatically archive and save operational intercepts
        compose.onAllNodesWithText("Model").assertCountEquals(1)
        for (gone in listOf("Capacity", "Remote", "Prefer", "System", "Data and privacy", "Auto-archive dialogue", "Save Operational Caption")) compose.onAllNodesWithText(gone).assertCountEquals(0)
        // The first page shows only the usual state of models, mobile phone operations, privileges and versions; notification is not available on the permission page
        for (v in listOf("DeepSeek", "Available", "0.1.0")) {
            scrollTo(v)
            compose.onNodeWithText(v).assertIsDisplayed()
        }
    }

    @Test
    fun homeOmitsStaticEntrySubtitles() {
        compose.setContent {
            SettingsContent(
                status = ready, androidRelease = "14", mainModel = "DeepSeek", onBack = {}, onProblem = {}, onOpenModels = {},
                onOpenMessagingChannels = {}, onOpenProactive = {},
                capsuleMode = CapsuleMode.Always, onOpenCapsule = {},
                onOpenBackup = {}, onOpenPersonas = {}, onOpenAdvanced = {},
                versionName = "0.1.0", onOpenAbout = {},
            )
        }
        val staticCopy = listOf(
            "Model configured · Mobile operation available",
            "Models, Service Providers and Token Usage",
            "Real-time voice · Operator phone",
            "Assign tasks to ULTRON-PRO in WeChat",
            "Notifications on the App",
            "Autonomous mode, operating rhythm, upper limit of steps and sounds",
            "Watch task progress on the screen when using other apps",
            "Choose the way ULTRON-PRO talks to you",
            "When does it pop up?",
            "Personal assistant equipment ULTRON-PRO neck screen",
            "Memories, skills, operational routes and network access",
            "Create a complete number of ZIP documents, or add a ZIP",
            "Manage the names and contents of frequently used tasks",
            "It is prohibited to install a Japanese screen for installation, but it is possible to enjoy the Japanese folding screen",
            "Off by default·Native trusted configuration",
            "Exhibition, connection, movement environment and structure",
        )
        for (text in staticCopy) compose.onAllNodesWithText(text).assertCountEquals(0)
        for (value in listOf("DeepSeek", "Available", "0.1.0")) {
            scrollTo(value)
            compose.onNodeWithText(value).assertIsDisplayed()
        }
    }

    @Test
    fun homeRowsOpenTheirPages() {
        val opened = mutableListOf<String>()
        home(opened = opened)
        // Home page: Capability, remote, preferences, systems; Time jobs, files, openings, sidebars
        // Skills at the end of " Capability" (back of MCP server) with memory under "Preferred " personality; connection computers are attached to " Remote" after the channel; notification is on the permission page, not on the first page
        for (t in listOf("Model", "Cellular Operations", "Read Notifications", "MCP Server", "Skills", "Channels", "Connect to computer", "Suspended capsules", "Languages and Appearances", "Memory", "Advanced", "About ULTRON-PRO")) {
            homeRow(t).performClick()
        }
        assertEquals(listOf("models", "phone", "proactive", "mcp", "skills", "messaging", "computer", "capsule", "language", "memory", "advanced", "about"), opened)
        compose.onAllNodesWithTag("settings-notifications").assertCountEquals(0)
        // There are a few skills, and there are several memories
        compose.onNodeWithText("3").assertExists()
        compose.onNodeWithText("12").assertExists()
        // Apply access to mobile phone operating pages without separate first page
        for (t in listOf("Time job", "Documentation", "Small applications", "Memory and skills", "Common Tasks", "Apply Access", "Task Run")) compose.onAllNodesWithText(t).assertCountEquals(0)
    }

    /** There are only two groups left in advanced: extensions (plug-ins, runtime environment) and others (network proxy, developer options). Each row opens the original subpage; compatibility self-checking and script-building scheduled tasks are not here. */
    @Test
    fun advancedRowsOpenTheirPages() {
        val opened = mutableListOf<String>()
        compose.setContent {
            AdvancedSettingsContent(
                onBack = {}, proxy = "", onOpenProxy = { opened += "proxy" },
                sandbox = SandboxStatus.Ready(network = false), onOpenSandbox = { opened += "sandbox" },
                pluginsCount = 0, onOpenPlugins = { opened += "plugins" },
                showDeveloper = true, onOpenDeveloper = { opened += "dev" },
            )
        }
        for (t in listOf("Recovery and rehabilitation", "Environmental variables", "Web Search", "Directory of mobile phones", "Compatibility self-inspection", "Allow scripts to create timed jobs")) compose.onAllNodesWithText(t).assertCountEquals(0)
        for (t in listOf("Plugin", "Operating environment", "Network agent", "Developer Options")) {
            scrollTo(t)
            compose.onNodeWithText(t).performClick()
        }
        assertEquals(listOf("plugins", "sandbox", "proxy", "dev"), opened)
    }

    /** There are no developer options in the advanced and other releases. */
    @Test
    fun developerRowHiddenInRelease() {
        compose.setContent { AdvancedSettingsContent(onBack = {}, showDeveloper = false) }
        compose.onAllNodesWithText("Developer Options").assertCountEquals(0)
    }

    /** When there is a problem, the status card changes to a prompt, and the button hands the problem to onProblem. */
    @Test
    fun statusCardTurnsIntoFixPrompt() {
        val clicked = mutableListOf<Problem>()
        home(
            SystemStatus(34, BuiltinShellStatus.WirelessDebuggingOff, AccessibilityState.On, notificationsAllowed = true),
            onProblem = { clicked += it },
        )
        compose.onNodeWithText("Wireless debugging off").assertIsDisplayed()
        compose.onAllNodesWithText("Everything's ready").assertCountEquals(0)
        compose.onNodeWithText("Needed to be addressed").assertIsDisplayed()
        compose.awaitOne("Open it").performClick()
        assertEquals(listOf<Problem>(Problem.PhoneHelper(BuiltinShellStatus.WirelessDebuggingOff)), clicked)
    }

    @Test
    fun noModelAndOldSystem() {
        home(SystemStatus(30, BuiltinShellStatus.Running, AccessibilityState.EnabledNotRunning, notificationsAllowed = false), mainModel = null)
        compose.onNodeWithText("Cellular operation not available").assertIsDisplayed()
        compose.onNodeWithText("Not set").assertIsDisplayed()
        compose.onNodeWithText("Not supported").assertIsDisplayed()
    }

    /** The "autonomy mode" is in the "doing business" of mobile phones; switch-to-do or line-to-line (defaultly open by ApprovalStore pipe, only line and switch). */
    @Test
    fun autonomousSwitchToggles() {
        val toggled = mutableListOf<Boolean>()
        var on by mutableStateOf(true)
        compose.setContent {
            PhoneOpsScreen(ready, "14", onProblem = {}, onBack = {}, autonomous = on, onAutonomous = { toggled += it; on = it })
        }
        val title = "Auto mode"
        compose.onNodeWithText(title).performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag("work-autonomous").assertIsOn().performClick()
        compose.onNodeWithTag("work-autonomous").assertIsOff()
        compose.onNodeWithText(title).performClick()
        compose.onNodeWithTag("work-autonomous").assertIsOn()
        assertEquals(listOf(false, true), toggled)
    }

    /** Mobile operation › Operation rhythm when doing things: one line, write the global gear on the right, click to open the operation rhythm page. */
    @Test
    fun operatingPaceIsOneRowOpeningItsPage() {
        var opened = 0
        compose.setContent {
            PhoneOpsScreen(ready, "14", onProblem = {}, onBack = {}, operatingPace = OperatingPace.HUMAN, onOpenPace = { opened++ })
        }
        compose.onNodeWithText("When you're doing your job,").performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag("work-pace").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Like a man").assertIsDisplayed()
        compose.onNodeWithTag("work-pace").performClick()
        assertEquals(1, opened)
    }

    /** The first line of the "suspendant capsule" says the current choice. */
    @Test
    fun capsuleRowShowsCurrentChoice() {
        compose.setContent {
            SettingsContent(status = ready, androidRelease = "14", mainModel = "m", onBack = {}, onProblem = {}, onOpenModels = {}, capsuleMode = CapsuleMode.Always)
        }
        compose.awaitOne("Always Show").assertIsDisplayed()
    }

    /** Select one of the three floating capsule subpages, and select the callback new value; after turning it off, the style settings are stored. */
    @Test
    fun capsulePageOffersThreeChoices() {
        var mode by mutableStateOf(CapsuleMode.DuringTasks)
        val picked = mutableListOf<CapsuleMode>()
        compose.setContent { CapsuleScreen(mode, onMode = { picked += it; mode = it }, onBack = {}) }
        compose.awaitOne("Show on task").assertIsDisplayed()
        compose.onNodeWithText("Close").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Auto-hiding Paste").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Hide capsules on fullscreen").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Allows addition to shortcut settings").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("The level of display after seconds", substring = true).assertDoesNotExist()
        compose.onNodeWithText("Backstage application covered with screens", substring = true).assertDoesNotExist()
        // Footnotes are under three options, and you can see them on short screens or large fonts
        compose.onNodeWithText("The capsule is gone", substring = true).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Always Show").performScrollTo().performClick()
        compose.onNodeWithText("Close").performScrollTo().performClick()
        assertEquals(listOf(CapsuleMode.Always, CapsuleMode.Off), picked)
        // Put away the style and behavior set-up when it's closed, and leave "ULTRON-PRO without capsule."
        compose.onNodeWithText("Auto-hiding Paste").assertDoesNotExist()
        compose.onNodeWithTag("capsule-idle-opacity").assertDoesNotExist()
        compose.onNodeWithText("You can call ULTRON-PRO without a capsule").performScrollTo().assertIsDisplayed()
    }

    /** Developer options: The experimental group can only open the page directly (add picture positioning when there is a picture model), and the speed-up and loading templates that have been converted are no longer there. */
    @Test
    fun developerOptionsKeepsOnlyUnsettledSwitches() {
        val changed = mutableListOf<SpeedFlags>()
        var flags by mutableStateOf(SpeedFlags.OFF)
        compose.setContent {
            DeveloperOptionsScreen(
                flags, onSpeed = { flags = it; changed += it }, onBack = {},
                grounding = GroundingSetting("qwen-vl", verified = false), onMiniAppSelfTest = { emptyList() },
            )
        }
        compose.onNodeWithText("Experiment").assertIsDisplayed()
        compose.onNodeWithText("The viewing position is verified").assertIsDisplayed()
        for (gone in listOf("Speed", "Read the elements first. See the drawings if necessary", "Bringing changes back to the screen after operation", "I'll do a few steps when I'm sure", "Simple step to light model",
            "Do as you did last time", "New screen element table", "Load the sample applet")) compose.onAllNodesWithText(gone).assertCountEquals(0)
        compose.onNodeWithText("Open the page to go directly").performClick()
        assertEquals(listOf(SpeedFlags(deepLinks = true)), changed)
        scrollTo("Small Application Library Self-check")
        compose.onNodeWithText("Small Application Library Self-check").assertIsDisplayed()
    }

    /** "Seek positioning" is being moved to developer options: a visual model appears, and it's switching. */
    @Test
    fun groundingSwitchShowsOnlyWithVisionModel() {
        val toggled = mutableListOf<Boolean>()
        var grounding by mutableStateOf<GroundingSetting?>(null)
        compose.setContent {
            DeveloperOptionsScreen(SpeedFlags.OFF, onSpeed = {}, onBack = {}, grounding = grounding, onGrounding = { toggled += it })
        }
        compose.onNodeWithText(GroundingCopy.TITLE).assertDoesNotExist()
        grounding = GroundingSetting("qwen-vl-max", verified = false)
        scrollTo(GroundingCopy.TITLE)
        compose.onNodeWithText(GroundingCopy.TITLE).performClick()
        assertEquals(listOf(true), toggled)
    }

    private class Calls { var reset = 0; val network = mutableListOf<Boolean>() }

    private fun advanced(status: SandboxStatus, network: Boolean = false, isolationIssue: Boolean = false): Calls {
        val c = Calls()
        compose.setContent {
            Column {
                AdvancedSection(
                    status = status, networkAllowed = network, isolationIssue = isolationIssue,
                    onNetworkChange = { c.network += it }, onReset = { c.reset++ },
                )
            }
        }
        return c
    }

    @Test
    fun unsupportedHidesAdvanced() {
        advanced(SandboxStatus.Unsupported("This device is not supported (needs) arm64）"))
        compose.onAllNodesWithText(SandboxCopy.NETWORK_TITLE).assertCountEquals(0)
        compose.onAllNodesWithText("Reset Operating Environment").assertCountEquals(0)
    }

    @Test
    fun advancedHasNoInstallOrSandboxWording() {
        advanced(SandboxStatus.NotInstalled)
        compose.onNodeWithText(SandboxCopy.NETWORK_TITLE).assertIsDisplayed()
        compose.onNodeWithText("Reset Operating Environment").assertIsDisplayed()
        for (t in listOf("Sandbox", "Installation of sandboxes", "Software Sources", "Empty the workspace")) compose.onAllNodesWithText(t, substring = true).assertCountEquals(0)
    }

    @Test
    fun resetAsksFirst() {
        val c = advanced(SandboxStatus.Ready(network = false))
        compose.onNodeWithText("Reset Operating Environment").performClick()
        assertEquals(0, c.reset)
        compose.onNodeWithText(SandboxCopy.RESET_BODY).assertIsDisplayed()
        compose.onNodeWithText("Cancel").performClick()
        assertEquals(0, c.reset)
        compose.onNodeWithText("Reset Operating Environment").performClick()
        compose.onNodeWithText("Reset").performClick()
        assertEquals(1, c.reset)
    }

    @Test
    fun isolationIssueShown() {
        advanced(SandboxStatus.Ready(network = true), network = true, isolationIssue = true)
        compose.onNodeWithText(SandboxCopy.NETWORK_SUBTITLE).assertIsDisplayed()
        compose.onNodeWithText(SandboxCopy.ISOLATION_UNAVAILABLE).assertIsDisplayed()
    }

    @Test
    fun networkToggleReportsChange() {
        val c = advanced(SandboxStatus.Ready(network = false))
        compose.onNodeWithTag("sandbox-network").performClick()
        assertTrue(c.network == listOf(true))
    }

    /** Used space: one line in the workspace of each conversation. Click on the pop-up to see what can be done. If there are tasks running, please indicate that they cannot be cleared or have not been cleaned. Cleaning must be confirmed first, and then called back after confirmation. */
    @Test
    fun usageClearsAWorkspaceOnlyAfterConfirming() {
        val usage = com.wangzan101.ultronpro.cap.sandbox.SandboxUsage(
            runtime = 300L shl 20, skills = 2L shl 20,
            workspaces = listOf(
                com.wangzan101.ultronpro.cap.sandbox.WorkspaceUsage("c-a", "a", "Check the delivery", 5L shl 20, busy = true),
                com.wangzan101.ultronpro.cap.sandbox.WorkspaceUsage("c-b", "b", "Collapse Tables", 1L shl 20, busy = false),
                com.wangzan101.ultronpro.cap.sandbox.WorkspaceUsage("c-gone", null, null, 1024, busy = false),
            ),
        )
        val cleared = mutableListOf<String>()
        var all = 0
        compose.setContent {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                AdvancedSection(
                    status = SandboxStatus.Ready(network = false), networkAllowed = false, isolationIssue = false,
                    onNetworkChange = {}, onReset = {}, usage = usage,
                    onClearWorkspace = { cleared += it.dirName }, onClearAll = { all++ },
                )
            }
        }
        compose.onNodeWithText(SandboxCopy.USAGE_TITLE).assertExists()
        compose.onNodeWithText("Deleting Dialogue").assertExists()
        compose.onNodeWithText("This conversation is running. It can't be cleaned up for now").assertExists()
        compose.onNodeWithText("Check the delivery").performScrollTo().performClick()
        compose.onAllNodesWithText(SandboxCopy.CLEAR).assertCountEquals(0)
        compose.onNodeWithText("Cancel").performClick()
        compose.onNodeWithText("Collapse Tables").performScrollTo().performClick()
        compose.onNodeWithText(SandboxCopy.clearBody(usage.workspaces[1])).assertIsDisplayed()
        assertEquals(emptyList<String>(), cleared)
        compose.onNodeWithText(SandboxCopy.CLEAR).performClick()
        assertEquals(listOf("c-b"), cleared)
        compose.onNodeWithText(SandboxCopy.CLEAR_ALL).performScrollTo().performClick()
        compose.onNodeWithText(SandboxCopy.CLEAR_ALL_BODY).assertIsDisplayed()
        compose.onNodeWithText(SandboxCopy.CLEAR).performClick()
        assertEquals(1, all)
    }

    /** Mobile operation: Delete the term subtitle and the directory description of the repair connection; do not occupy a line when the system version has no problem. */
    @Test
    fun phoneOpsOmitsRedundantSubtitles() {
        compose.setContent { PhoneOpsScreen(ready, "14", onProblem = {}, onBack = {}) }
        compose.onAllNodesWithText("Read and operate", substring = true).assertCountEquals(0)
        compose.onAllNodesWithText("Changed the phone settings", substring = true).assertCountEquals(0)
        compose.onAllNodesWithText("Satisfied").assertCountEquals(0)
        compose.onAllNodesWithText("Andrey 14").assertCountEquals(0)
    }

    /**
     * The mobile operation page is covered in one page: status card, connection method (one line is collected when connected, click to expand on the spot; root only appears sometimes), application access, and a card at the bottom of the page;
     * There is no secondary page, no disconnection; old rows such as accessibility no longer occupy rows.
     */
    @Test
    fun phoneOpsShowsStatusConnectionSplashAndFolders() {
        var opened = 0
        var status by mutableStateOf(
            ready.copy(shizuku = ShizukuPlatformState(installed = false, running = false, permissionGranted = false), wirelessPaired = true),
        )
        compose.setContent {
            PhoneOpsScreen(
                status, "14", onProblem = { opened += 1000 }, onBack = {},
                onRepair = { opened++ }, usbCommand = "adb shell sh /x",
                onGrantShizuku = { opened += 100 }, onOpenShizukuGuide = { opened += 10 },
                splashSkip = true, onSplashSkip = {}, folders = listOf("Download"), onOpenFolders = { opened += 10000 },
                blockedApps = 2, onOpenAppAccess = { opened += 100000 },
                onOpenSelfCheck = { opened += 1000000 },
            )
        }
        compose.onNodeWithText("We can operate this phone").assertIsDisplayed()
        for (gone in listOf("Accessibility", "Cellular Data", "Advanced Settings", "Keep it online", "Disconnect and revoke authorization", "Ready")) {
            compose.onAllNodesWithText(gone).assertCountEquals(0)
        }
        // A line of harvests, which road to write; a few roads to open, no root cell phone to drop root
        compose.onAllNodesWithTag("phone-wireless").assertCountEquals(0)
        compose.onNodeWithTag("phone-connection").performScrollTo().performClick()
        compose.onNodeWithTag("phone-wireless").performScrollTo().performClick()
        compose.onNodeWithTag("phone-shizuku-status").performScrollTo().performClick()
        compose.onAllNodesWithTag("helper-start-root").assertCountEquals(0)
        compose.onNodeWithTag("helper-start-usb").performScrollTo().performClick()
        compose.onNodeWithText("adb shell sh /x").assertExists()
        compose.onNodeWithText("Automatically skips the open screen ad").performScrollTo().assertExists()
        // The folder visits were made in the "Doing Business" group (with the application access) and several were written
        compose.onNodeWithText("1").performScrollTo().assertExists()
        compose.onNodeWithTag("phone-folders").performScrollTo().performClick()
        // Apply access in "Doing Business" group, several times are disabled, and the page is opened
        compose.onNodeWithText("2 is disabled").performScrollTo().assertExists()
        compose.onNodeWithTag("phone-app-access").performScrollTo().performClick()
        // Check the end-end compatibility. Click to open the self-check page
        compose.onNodeWithTag("phone-self-check").performScrollTo().performClick()
        assertEquals(1110011, opened)
        // Shizuku is running without authorization: click to authorize, there is no longer a switch to select the startup method
        status = status.copy(shizuku = ShizukuPlatformState(installed = true, running = true, permissionGranted = false))
        compose.onNodeWithText("Running . To be authorized", substring = true).assertExists()
        compose.onAllNodesWithTag("helper-start-prefer").assertCountEquals(0)
        compose.onNodeWithTag("phone-shizuku-status").performScrollTo().performClick()
        assertEquals(1110111, opened)
        // Accessibility not open: status card writing problem
        status = ready.copy(accessibility = AccessibilityState.Off)
        compose.onAllNodesWithText("We can operate this phone").assertCountEquals(0)
        compose.onNodeWithTag("phone-ops-status").performScrollTo().assertIsDisplayed()
    }

    /** The permissions page lists the permissions required for work and functions, one line for each item. */
    @Test
    fun permissionsPageListsBothGroups() {
        compose.setContent { PermissionsScreen(ready, onBack = {}) }
        for (tag in listOf("perm-notifications", "perm-battery", "perm-exactalarm", "perm-notificationaccess", "perm-phone", "perm-contacts")) {
            compose.onNodeWithTag(tag).performScrollTo().assertIsDisplayed()
        }
    }

    /** When the built-in assistant is not connected, the connection method is expanded by default, and rooted phones will list root. */
    @Test
    fun connectionOpensWhenHelperIsDown() {
        compose.setContent {
            PhoneOpsScreen(ready.copy(builtinShell = BuiltinShellStatus.WirelessDebuggingOff), "14", onProblem = {}, onBack = {}, rootPresent = true)
        }
        compose.onNodeWithTag("phone-wireless").performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag("helper-start-root").performScrollTo().assertIsDisplayed()
    }

    /**
     * "When doing things", it only applies the access and operational rhythm: the autonomy model is removed (payment always first), the pocket model is always open, and only the following sentence is used;
     * The screens, silences, parallels, steps are not released as usual; the mobile phones below Anjo 12 are not operational and the whole group does not appear when doing business.
     */
    @Test
    fun workRowsLiveInPhoneOps() {
        var status by mutableStateOf(ready)
        compose.setContent {
            PhoneOpsScreen(status, "14", onProblem = {}, onBack = {}, blockedApps = 0, operatingPace = OperatingPace.FAST, pocketAvailable = true)
        }
        for (t in listOf("Keep the screen bright", "An operated App Mute", "Operating your cell phone simultaneously", "Maximum step per mission", "Autolock after Job", "Token budget per mission", "Auto mode", "Pocket Mode")) {
            compose.onAllNodesWithText(t).assertCountEquals(0)
        }
        compose.onNodeWithTag("work-pace").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Put the pocket in auto-blackscreen against error", substring = true).performScrollTo().assertIsDisplayed()
        status = ready.copy(sdkInt = 30)
        compose.onAllNodesWithText("When you're doing your job,").assertCountEquals(0)
        compose.onAllNodesWithTag("work-pace").assertCountEquals(0)
    }

    /** Suspension Capsule: The two slider descriptions are deleted, and the three-mode difference description is retained. */
    @Test
    fun capsuleOmitsSliderDetails() {
        compose.setContent { CapsuleScreen(CapsuleMode.DuringTasks, onMode = {}, onBack = {}) }
        compose.onAllNodesWithText("A few seconds later,", substring = true).assertCountEquals(0)
        compose.onAllNodesWithText("Zoom in the Whole", substring = true).assertCountEquals(0)
        compose.onNodeWithText("Show on task").assertIsDisplayed()
    }

    /** The portal to the page search contains the Model page, setting out that the line is no longer available on the front page. */
    @Test
    fun webSearchRowIsNotOnHome() {
        compose.setContent {
            SettingsContent(status = ready, androidRelease = "14", mainModel = "DeepSeek", onBack = {}, onProblem = {}, onOpenModels = {})
        }
        compose.onNodeWithText("Web Search").assertDoesNotExist()
    }

    /** Web search subpage: only switch is turned off; service providers are listed when turned on. If the required key is missing, please indicate it. If it is not saved, fill it in and save it. */
    @Test
    fun webSearchPageSavesOnlyWhatIsComplete() {
        val saved = mutableListOf<WebSearchConfig>()
        compose.setContent { WebSearchScreen(WebSearchConfig(), onSave = { saved += it }, onBack = {}) }
        compose.onAllNodesWithText("Jina").assertCountEquals(0)
        compose.onNodeWithTag("web-search-enabled").performClick()
        compose.waitForIdle()
        assertEquals(true, saved.last().enabled)
        compose.onNodeWithTag("web-search-provider-jina").performScrollTo().performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Jina requires a API key to use.").performScrollTo().assertIsDisplayed()
        assertEquals(WebSearchProvider.You, saved.last().provider)
        compose.onNodeWithTag("web-search-key").performScrollTo().performTextInput("k1")
        compose.waitForIdle()
        assertEquals(WebSearchProvider.Jina, saved.last().provider)
        assertEquals("k1", saved.last().current.apiKey)
    }
}

