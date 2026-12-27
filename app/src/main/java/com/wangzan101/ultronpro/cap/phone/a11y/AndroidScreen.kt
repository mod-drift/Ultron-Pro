package com.wangzan101.ultronpro.cap.phone.a11y

import com.wangzan101.ultronpro.core.tool.StepTimer
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.Rect
import android.os.SystemClock
import android.view.Display
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.wangzan101.ultronpro.core.cap.phone.GesturePacing
import com.wangzan101.ultronpro.core.cap.phone.TypingPacing
import com.wangzan101.ultronpro.core.screen.uistate.ActionResult
import com.wangzan101.ultronpro.core.screen.uistate.KeyInjectDenied
import com.wangzan101.ultronpro.core.device.shell.KeyInjection
import com.wangzan101.ultronpro.cap.phone.setup.ShellGrantHints
import com.wangzan101.ultronpro.cap.phone.shell.AsciiTextKeys
import com.wangzan101.ultronpro.i18n.tr
import com.wangzan101.ultronpro.media.ShareableFile
import com.wangzan101.ultronpro.core.screen.uistate.APP_IN_USE_BY_OTHER_TASK
import com.wangzan101.ultronpro.core.screen.uistate.AppWait
import com.wangzan101.ultronpro.core.screen.uistate.AppCopy
import com.wangzan101.ultronpro.core.screen.uistate.AppProfiles
import com.wangzan101.ultronpro.core.screen.uistate.LaunchChoice
import com.wangzan101.ultronpro.core.screen.uistate.LaunchChooser
import com.wangzan101.ultronpro.core.screen.uistate.OpenedElsewhere
import com.wangzan101.ultronpro.core.screen.uistate.ScreenCheck
import com.wangzan101.ultronpro.core.screen.uistate.ScreenPort
import com.wangzan101.ultronpro.core.screen.uistate.ScreenEvent
import com.wangzan101.ultronpro.core.screen.uistate.ScreenSnapshot
import com.wangzan101.ultronpro.core.screen.uistate.VisibleTextLine
import com.wangzan101.ultronpro.core.screen.uistate.SystemCommandResult
import com.wangzan101.ultronpro.core.screen.uistate.SystemAction
import com.wangzan101.ultronpro.core.screen.uistate.SystemActionResult
import com.wangzan101.ultronpro.core.screen.uistate.WheelOutcome
import com.wangzan101.ultronpro.core.screen.visual.FrameGrid
import com.wangzan101.ultronpro.core.screen.uistate.Verification
import com.wangzan101.ultronpro.cap.phone.display.FrameMath
import com.wangzan101.ultronpro.cap.phone.display.LazyAgentDisplay
import com.wangzan101.ultronpro.shell.IUltronProShell
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.locks.Lock
import java.util.concurrent.locks.ReentrantLock
import kotlin.math.min

/**
 * [ScreenPort] Android implementation: Read the accessibility window of the Agent virtual screen and operate on this screen.
 * After each action, wait for the interface to quiet down, then use the control tree fingerprint (along with the screen) to verify if it works, and check if the front end has been cut off by another app.
 * Only create a virtual screen when it is used (first launch_app, or system commands or event tools): Before creating it, the screen reading is an empty screen, and other actions fail [NO_APP_OPEN]; these actions will not be created by itself.
 * A good screen setup doesn't mean you've opened an app: tasks that only run system commands are empty on the screen.
 */
class AndroidScreen(
    internal val a11y: ScreenAccessibility,
    internal val shell: IUltronProShell,
    internal val display: LazyAgentDisplay,
    /** When the clipboard is temporarily replaced with ULTRON-PRO text, it is set to true; after restore, it returns to false; The task service records this and restores the process unexpectedly after it ends. */
    internal val clipHeld: (Boolean) -> Unit = {},
    /** The clipboard is global: when multiple tasks run simultaneously, a single lock is attached to the bottom pocket. */
    internal val clipLock: Lock = ReentrantLock(),
    /** Set to true for parallel tasks: Before opening the app, check whether it is on another screen in ULTRON-PRO for other tasks. */
    internal val checkOtherTasks: Boolean = false,
    /** Occupy this package for the main task during parallel tasks; Returns false when another task is occupied (and still in use). */
    internal val reserve: (String) -> Boolean = { true },
    /** Same as [reserve], occupying the share stored in another user (user ID): separate from the original one, so each task can use one copy. */
    internal val reserveCopy: (String, Int) -> Boolean = { _, _ -> true },
    /** After successfully replacing the clipboard, the user's original text and the text placed by ULTRON-PRO are handed over for encrypted retention (restored after the process is killed). */
    internal val clipSaved: (original: String, ours: String) -> Unit = { _, _ -> },
    /** The app is currently in the user's hands (taking over): whatever appears on the home screen is the user's responsibility and should not be moved. */
    internal val handedOver: () -> Boolean = { false },
    /** Rhythm of gestures: pause before dropping, hold duration, landing point deviation, sliding arc, and speed (see [GesturePacing]). */
    internal val pacing: GesturePacing = GesturePacing.human(),
    /** The rhythm of typing in the app with this package name (see [TypingPacing]); By default, the entire text is written at once. */
    internal val typing: (String?) -> TypingPacing = { TypingPacing.Instant },
    /** Before launching: the one to open is [packageName] (installed in the [user] user; null is the original portion). Task service is quiet for now, and there's no sound right from the start. */
    internal val onBeforeOpen: (packageName: String, user: Int?) -> Unit = { _, _ -> },
    /** Startup refused or not activated: Withdraw [beforeOpen] prematurely. */
    internal val notOpened: (packageName: String, user: Int?) -> Unit = { _, _ -> },
    override val appAccess: com.wangzan101.ultronpro.core.device.access.AppAccessPolicy = com.wangzan101.ultronpro.core.device.access.AppAccessPolicy.ALLOW,
    /** Turn audio in the workspace into a shareable content URI; When empty, this screen does not support audio sharing. */
    internal val shareAudioFile: (suspend (path: String) -> ShareableFile?)? = null,
    /** Turn images in the workspace into shareable content URIs; When empty, this screen does not support image sharing. */
    internal val shareImageFile: (suspend (path: String) -> ShareableFile?)? = null,
    /** Turn videos in the workspace into shareable content URIs; When empty, this screen does not support video sharing. */
    internal val shareVideoFile: (suspend (path: String) -> ShareableFile?)? = null,
    /** For parallel tasks: register by occupation, can this task occupy the package ([user] at this moment; null is the original portion). Only investigate, not occupy. */
    internal val appFree: (packageName: String, user: Int?) -> Boolean = { _, _ -> true },
    /**
     * For parallel tasks: wait for other tasks to release this package, at most that long; [free] is a complete judgment (no other screens have it, no one in the register).
     * The task service records "who is waiting for whom" accordingly, recognizes mutual waiting, and when waiting, the interface says "Waiting for another task to finish using a certain app."
     */
    internal val awaitApp: suspend (packageName: String, user: Int?, timeoutMs: Long, free: suspend () -> Boolean) -> AppWait =
        { _, _, _, _ -> AppWait.Unsupported },
) : ScreenPort {
    /** Before the screen is built, it is -1; Only use after the confirmation screen is set up. */
    internal val displayId get() = display.current?.displayId ?: -1
    /** The screen is already set up (does not mean the app has been opened). */
    internal val hasDisplay get() = display.current != null
    internal val screenWidth get() = display.current?.width ?: display.width
    internal val screenHeight get() = display.current?.height ?: display.height
    internal val ids = NodeIds()

    /** The most recent launch_app successfully opened the package, used to determine if it was cut away. */
    @Volatile internal var targetPackage: String? = null

    /** The most recent packet that the task started (registered before startup, without waiting for it to be opened): when it appears, it was opened by the task, not by the user. */
    @Volatile internal var openingPackage: String? = null

    /** Issue a pre-start call: first register the package to be opened, then hand it over to the task service (such as mute). */
    internal fun beforeOpen(packageName: String, user: Int?) {
        openingPackage = packageName
        onBeforeOpen(packageName, user)
    }

    /** The moment when the task most recently started modifying screen actions (uptime milliseconds); It helps distinguish whether a new app appears on the screen is opened by a task or by the user. */
    @Volatile var agentActAt = 0L

    /**
     * The top of the ULTRON-PRO screen has been changed to [t]. Is this the user tapping on the home screen (after clicking on notifications or desktop icons): After the user tapped an action on a task, just now,
     * What popped up wasn't the app the task was using, nor was it moved back from it, nor was it ULTRON-PRO itself. Such apps should be displayed on the user's home screen (see [sendToMain]).
     */
    fun openedByUser(t: TargetApp): Boolean {
        val tap = ScreenAccessibility.lastMainTapAt
        if (tap == 0L || tap < agentActAt || SystemClock.uptimeMillis() - tap > USER_OPEN_WINDOW_MS) return false
        val target = _target.value
        return t.packageName != a11y.packageName && t.packageName != targetPackage && t.packageName != openingPackage &&
            t.packageName != target?.packageName &&
            t.taskId != target?.taskId && t.taskId !in spill.adopted
    }

    /** Move apps that users have opened but have fallen on the ULTRON-PRO screen back to the user's home screen; Shifted to return true. */
    fun sendToMain(t: TargetApp): Boolean = t.taskId >= 0 && runCatching { shell.moveTask(t.taskId, Display.DEFAULT_DISPLAY) }.getOrDefault(false)

    /** The last time I opened an app, the system asked for the package where the window asked "Which one to open?" was located: it wasn't cut off from the foreground. */
    @Volatile internal var chooserPackage: String? = null

    /**
     * The app the agent is using and its task number (if not at the top when opened, it is -1); Task service then mutes and monitors whether it has been moved.
     * [userId] is the user belonging to that task (after installing two copies, the user can determine which one); Cannot read as -1.
     */
    data class TargetApp(val packageName: String, val taskId: Int, val userId: Int = -1)

    internal val _target = MutableStateFlow<TargetApp?>(null)
    val target: StateFlow<TargetApp?> = _target.asStateFlow()

    internal val systemPickers: Set<String> by lazy { SystemPickers.resolve(a11y.packageManager) }

    /** Package containing system settings (parsed by Settings.ACTION_SETTINGS): Settings pages opened by the target app within its own tasks are not considered removed. */
    internal val settingsPackage: String? by lazy { SystemPickers.settingsPackage(a11y.packageManager) }

    // ---------- Screen Reading / Screenshots / Events ----------

    /** Child objects of screen reading / screenshots / events, see [ScreenCapture]. */
    internal val capture = ScreenCapture(this)

    internal fun windows() = capture.windows()
    internal fun read() = capture.read()
    internal fun treeHash() = capture.treeHash()

    suspend fun accessPackages(): List<String?> = capture.accessPackages()
    suspend fun ensureDisplay() { capture.ensureDisplay() }

    // Screen reading, screenshots, and character recognition time are recorded in the timer for this step (see StepTimer; and other interfaces without specifying them)
    override suspend fun snapshot(): ScreenSnapshot = StepTimer.measure(StepTimer.Part.Read) { capture.snapshot() }
    override suspend fun peek(): ScreenSnapshot = StepTimer.measure(StepTimer.Part.Read) { capture.peek() }
    internal fun foregroundTaskPackage(): String? = capture.foregroundTaskPackage()
    fun foregroundApps(): Flow<TargetApp> = capture.foregroundApps()
    override suspend fun screenshotPng(): ByteArray? = StepTimer.measure(StepTimer.Part.Shot) { capture.screenshotPng() }
    internal fun frameServable(): Boolean = capture.frameServable()
    internal suspend fun awaitFrameAfter(startedAt: Long) = capture.awaitFrameAfter(startedAt)
    override suspend fun readVisibleText(): List<VisibleTextLine>? = StepTimer.measure(StepTimer.Part.Ocr) { capture.readVisibleText() }
    override suspend fun frameGrid(): FrameGrid? = capture.frameGrid()
    private val splash = SplashScan(this)
    override suspend fun skipScan(thorough: Boolean, ids: List<String>): com.wangzan101.ultronpro.core.screen.uistate.SkipScan? = splash.scan(thorough, ids)
    override val splashMemory: com.wangzan101.ultronpro.core.screen.uistate.SplashMemory get() = SplashButtons.of(a11y)
    override suspend fun clickSkip(key: Int): Boolean = splash.click(key)
    override suspend fun pageContent(cap: Int): Int? = splash.content(cap)
    override suspend fun tapSkip(x: Int, y: Int): Boolean = withContext(Dispatchers.IO) { hasDisplay && tapAt(x, y) }
    override fun uiChanges(): Flow<Unit> = kotlinx.coroutines.flow.flow {
        if (hasDisplay) emitAll(a11y.eventsFor(displayId).filter { it.eventType and IGNORED_EVENTS == 0 }.map { })
    }
    override suspend fun checkScreen(): ScreenCheck = capture.checkScreen()
    override suspend fun uiRevision(): Long? = if (hasDisplay) ScreenAccessibility.uiRevision() else null
    override suspend fun waitStable(timeoutMs: Long): Boolean = capture.waitStable(timeoutMs)
    override suspend fun awaitChange(timeoutMs: Long): Boolean = capture.awaitChange(timeoutMs)
    override suspend fun waitFor(condition: String, value: String?, timeoutMs: Long): Boolean = capture.waitFor(condition, value, timeoutMs)
    internal fun containsText(node: com.wangzan101.ultronpro.core.screen.uistate.UiTreeNode, text: String): Boolean = capture.containsText(node, text)
    override suspend fun nextEvent(kind: String, packageName: String?, timeoutMs: Long): ScreenEvent? = capture.nextEvent(kind, packageName, timeoutMs)
    override suspend fun watchEvents(kind: String, packageName: String?, durationMs: Long, maxEvents: Int): List<ScreenEvent> = capture.watchEvents(kind, packageName, durationMs, maxEvents)


    /** The monotonic clock time (nanoseconds) at the start of the most recent startup, compared to the frame timestamp of the virtual screen producer. */
    @Volatile internal var frameGuardSince: Long? = null


    // ---------- Action ----------

    /** Actions such as dot / slide / roll / return are shown in [ScreenActions]. */
    internal val actions = ScreenActions(this)

    override suspend fun systemCommand(command: String): SystemCommandResult? = actions.systemCommand(command)
    override suspend fun tapRef(ref: String, snapshotId: String): ActionResult = actions.tapRef(ref, snapshotId)
    override suspend fun tapXY(x: Int, y: Int): ActionResult = actions.tapXY(x, y)
    override suspend fun doubleTapRef(ref: String, snapshotId: String): ActionResult = actions.doubleTapRef(ref, snapshotId)
    override suspend fun doubleTapXY(x: Int, y: Int): ActionResult = actions.doubleTapXY(x, y)
    override suspend fun longPressRef(ref: String, snapshotId: String, holdMs: Long): ActionResult = actions.longPressRef(ref, snapshotId, holdMs)
    override suspend fun longPressXY(x: Int, y: Int, holdMs: Long): ActionResult = actions.longPressXY(x, y, holdMs)
    override suspend fun swipe(x1: Int, y1: Int, x2: Int, y2: Int, durationMs: Long): ActionResult = actions.swipe(x1, y1, x2, y2, durationMs)
    override suspend fun gesture(paths: List<List<Pair<Int, Int>>>, durationMs: Long): ActionResult = actions.gesture(paths, durationMs)
    override suspend fun scroll(ref: String?, snapshotId: String?, down: Boolean): ActionResult = actions.scroll(ref, snapshotId, down)
    override suspend fun idleScroll(fraction: Double): Boolean = actions.idleScroll(fraction)
    override suspend fun back(): ActionResult = keyed { actions.back() }
    override suspend fun pressKey(keyCode: Int): ActionResult = keyed { actions.pressKey(keyCode) }


    /** Type/paste/clear, see [TextInput]. */
    internal val textInput = TextInput(this)

    override suspend fun typeText(ref: String?, snapshotId: String?, text: String): ActionResult = keyed { textInput.typeText(ref, snapshotId, text) }

    override suspend fun clearText(ref: String?, snapshotId: String?): ActionResult = keyed { textInput.clearText(ref, snapshotId) }

    override suspend fun typeAt(x: Int, y: Int, text: String): ActionResult = keyed { textInput.typeAt(x, y, text) }

    override suspend fun clearAt(x: Int, y: Int): ActionResult = keyed { textInput.clearAt(x, y) }

    // ---------- Buttons ----------
    // All keys are injected via built-in assistants (Back, Delete, Ctrl+A/V, keyboard typing). Some systems have the debug safety switch in developer options turned off,
    // The assistant does not have injection permissions; all key presses are rejected by the system (#1107). At the following entrances, ask the assistant for reasons when the button hasn't been submitted; if they refuse, just note it.
    // At the end of the action, [keyed] rewrites the result to clarify the reason and the method of modification (see [KeyInjectDenied]).

    /** There was a button in this action that the system rejected for lacking permission. */
    @Volatile internal var keyDenied = false

    internal fun injectKey(keyCode: Int): Boolean =
        runCatching { shell.injectKey(displayId, keyCode) }.getOrDefault(false).also { if (!it) noteKeyFailure() }

    internal fun injectCtrlKey(keyCode: Int): Int =
        runCatching { shell.injectCtrlKey(displayId, keyCode) }.getOrDefault(AsciiTextKeys.UNCONFIRMED)
            .also { if (it != AsciiTextKeys.DISPATCHED) noteKeyFailure() }

    /** When the key was not successfully delivered: the assistant said the system rejected it for lack of permission, so note it. */
    internal fun noteKeyFailure() {
        if (runCatching { shell.keyInjectState() }.getOrNull() == KeyInjection.DENIED) keyDenied = true
    }

    private suspend fun keyed(action: suspend () -> ActionResult): ActionResult {
        keyDenied = false
        val r = action()
        return if (keyDenied) KeyInjectDenied.annotate(r, tr(ShellGrantHints.hintFor())) else r
    }

    fun keyboardUp(): Boolean = textInput.keyboardUp()




    /**
     * Boot to virtual screen; [cold] to terminate the process and return to the app's initial page. If the user is using this app on the home screen without starting or closing it,
     * Wait a while and try again. If that still doesn't work, hand it over to the agent to pause or ask the user to take over. The virtual screen was only built here when it was first used.
     */
    // ---------- Open / Share / Link ----------

    /** Open App / Share / Links, see [AppOpening]. */
    internal val opening = AppOpening(this)

    override suspend fun openApp(packageName: String, cold: Boolean): ActionResult = opening.openApp(packageName, cold)
    private val handoff = UserAppHandoff(this)
    override suspend fun takeUserApp(): ActionResult = handoff.adopt()
    override suspend fun presentToUser(): ActionResult = handoff.present()
    override suspend fun openAppCopy(packageName: String, userId: Int, cold: Boolean): ActionResult = opening.openAppCopy(packageName, userId, cold)
    override suspend fun awaitAppFree(packageName: String, userId: Int?, timeoutMs: Long): AppWait = opening.awaitAppFree(packageName, userId, timeoutMs)
    override suspend fun shareText(packageName: String, text: String): ActionResult = opening.shareText(packageName, text)
    override suspend fun shareAudio(packageName: String, path: String, text: String?): ActionResult = opening.shareAudio(packageName, path, text)
    override val canShareAudio: Boolean get() = opening.canShareAudio
    override suspend fun shareImage(packageName: String, path: String, text: String?): ActionResult = opening.shareImage(packageName, path, text)
    override val canShareImage: Boolean get() = opening.canShareImage
    override suspend fun shareVideo(packageName: String, path: String, text: String?): ActionResult = opening.shareVideo(packageName, path, text)
    override val canShareVideo: Boolean get() = opening.canShareVideo
    suspend fun openOwnPage(intent: Intent): ActionResult = opening.openOwnPage(intent)

    /** Open the subobject of the link/system action, see [LinkAndSystemActions]. */
    internal val links = LinkAndSystemActions(this)

    override suspend fun openLink(action: String?, uri: String?, packageName: String?): ActionResult = links.openLink(action, uri, packageName)

    /**
     * If a task is moved back to this screen, wait for its window to appear in the accessibility window list before allowing the Agent to read the screen;
     * Otherwise, the immediately following observe may read an empty screen. If it doesn't get to wait, it will return, and the Agent will read the screen and judge it itself.
     */
    suspend fun awaitContent(): Boolean = withContext(Dispatchers.IO) {
        if (!hasDisplay) return@withContext false
        val deadline = SystemClock.uptimeMillis() + LAUNCH_WAIT_MS
        while (ScreenReader.topPackage(windows()) == null && SystemClock.uptimeMillis() < deadline) delay(POLL_MS)
        waitStable(SETTLE_CAP_MS)
        ScreenReader.topPackage(windows()) != null
    }

    override suspend fun listApps(): List<Pair<String, String>> = withContext(Dispatchers.IO) { launchableApps(a11y.packageManager, a11y.packageName) }

    override suspend fun systemAction(action: SystemAction): SystemActionResult = links.systemAction(action)

    override suspend fun bulkCalendarInsert(events: List<SystemAction.AddCalendarEvent>): SystemActionResult =
        withContext(Dispatchers.IO) { CalendarBulkWriter.insert(a11y, events) }

    // ---------- Scroll ----------

    override suspend fun setWheel(ref: String, snapshotId: String, value: String): WheelOutcome = withContext(Dispatchers.IO) {
        if (!hasDisplay) return@withContext WheelOutcome(false, null, null, 0, "none", error = "no_app_open")
        val (node, _) = resolve(ref, snapshotId) ?: return@withContext WheelOutcome(false, null, null, 0, "none", error = "ref_expired")
        val driver = WheelDriver(
            screenWidth, screenHeight,
            quiet = { q, cap -> withEventClock { it.awaitQuiet(q, cap) } },
            // Slow drag: When moving at a pace, slow down at the end to a stop, and let go without swinging your hand to avoid turning your head; If slow dragging can't move, switch to a quick swipe once
            drag = { points, slow -> drag(points, if (slow) WHEEL_DRAG_MS else WHEEL_SWIPE_MS, bow = false) },
            ocr = { readVisibleText() },
            imeShown = { textInput.imeBox() != null },
            back = { injectKey(KeyEvent.KEYCODE_BACK) },
        )
        driver.set(node, value)
    }

    // ---------- Which one to open----------

    /** The package containing the top readable window (regardless of type: system selection box, some are application windows, some are system windows). */
    internal fun topWindowPackage(): String? =
        ScreenReader.contentWindows(windows()).firstNotNullOfOrNull { it.root?.packageName?.toString() }

    /**
     * After opening [packageName], the system asks which one to open: the top window has been replaced with another system package ([[[1]] is the top one before opening), and the options in the window mention the name of this app.
     * Not null. Only system packages are recognized: Other app windows that mention this name do not count.
     */
    internal fun chooserOf(packageName: String, before: String?): LaunchChoice? {
        val w = ScreenReader.contentWindows(windows()).firstOrNull { it.root != null } ?: return null
        val pkg = w.root?.packageName?.toString() ?: return null
        if (pkg == packageName || pkg == before || !isSystemPackage(pkg)) return null
        val label = appLabel(packageName) ?: return null
        val elements = ScreenReader.read(listOf(w), screenWidth, screenHeight).entries.map { it.element }
        val options = LaunchChooser.options(label, elements, profiles?.get(packageName).orEmpty()) ?: return null
        return LaunchChoice(pkg, options)
    }

    /** The top readable window is replaced with the system package (not [packageName], nor the pre-boot [[before]): that package; Not null. */
    internal fun systemPickerOf(packageName: String, before: String?): String? {
        val pkg = topWindowPackage() ?: return null
        return pkg.takeIf { it != packageName && it != before && isSystemPackage(it) }
    }

    internal val systemPackages = java.util.concurrent.ConcurrentHashMap<String, Boolean>()

    /** Package included by the system; Packages that ULTRON-PRO itself cannot see (package visibility from Android 11 onward) asks the built-in assistant. */
    internal fun isSystemPackage(pkg: String): Boolean = pkg in systemPickers || systemPackages.getOrPut(pkg) {
        val flags = runCatching { a11y.packageManager.getApplicationInfo(pkg, 0).flags }.getOrNull()
        if (flags != null) flags and (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0
        else runCatching { shell.isSystemPackage(pkg) }.getOrDefault(false)
    }

    internal fun appLabel(pkg: String): String? = runCatching {
        val pm = a11y.packageManager
        pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
    }.getOrNull()?.takeIf { it.isNotBlank() }

    /** Apps installed in other users (package name → the names of those users); First time asking for the built-in assistant, then using this one. If you can't ask, don't remember it; ask next time. */
    @Volatile internal var profiles: Map<String, List<String>>? = null

    override suspend fun otherProfiles(): Map<String, List<String>> = withContext(Dispatchers.IO) {
        profiles ?: readProfiles()?.also { profiles = it }.orEmpty()
    }

    internal fun readProfiles(): Map<String, List<String>>? {
        val me = myUser
        val users = AppProfiles.parseUsers(runCatching { shell.listUsers() }.getOrNull() ?: return null).filter { it.id != me && it.running }
        return AppProfiles.alsoIn(users.associateWith { u ->
            AppProfiles.parsePackages(runCatching { shell.listPackages(u.id) }.getOrNull() ?: return null)
        })
    }

    /** Another app that can be opened (rules see [AppCopies], built-in assistant determines which apps users can use); Every time I ask now, I can't get a question, but it's empty. */
    override suspend fun appCopies(): List<AppCopy> = withContext(Dispatchers.IO) {
        runCatching { AppCopyReader.read(shell, listApps()) }.getOrNull().orEmpty()
            .also { copies -> copiedPackages = copiedPackages + copies.map { it.packageName } }
    }

    /** List packages that have been in another portion: whether they have exchanged for another set ([switchedTo]) only ask about them. */
    @Volatile internal var copiedPackages: Set<String> = emptySet()

    /** The user to whom the task belongs; Task does not exist or cannot be asked for -1. */
    internal fun userOf(task: Int): Int = if (task < 0) -1 else runCatching { shell.userOfTask(task) }.getOrDefault(-1)

    // ---------- Verification ----------

    /**
     * Perform the action, wait for the interface to quiet, then compare the front and rear fingerprints; Then check if the front desk has been cut off. Actions to stare at the home screen: the action makes the app open on the user's home screen and then move back,
     * The result is reported as open (see [takeSpill]). The previous action took a while to open the main screen; skip this action—let's talk about the screen change.
     */
    internal suspend fun verified(
        relocatedTo: String? = null,
        fallback: (suspend (EventClock) -> Boolean)? = null,
        retryWhenUnchanged: Boolean = true,
        /** The position (pixels) where this drop lands on the screen; If given, after the bold grid is judged as "unchanged," compare a small area around it (see [spotSettled]). */
        spot: Pair<Int, Int>? = null,
        action: suspend () -> Boolean,
    ): ActionResult {
        spill.lateSpill()?.let { return ActionResult.Failed("opened_elsewhere", spill.hintLateSpill(it.opened)) }
        val beforeTree = treeHash()
        val beforeFrame = frameSignature()
        val beforeSpot = spot?.let { (x, y) -> spotSignature(x, y) }
        // Only actions that may add points require memorizing the frontend package name and input method boundary before the action; for other actions, do not read the window twice
        val backup = fallback?.takeIf { retryWhenUnchanged }
        val beforePkg = backup?.let { ScreenReader.topPackage(windows()) }
        val beforeIme = if (backup != null) textInput.imeBounds() else null
        val w = spill.armSpillWatch()
        val changed = withEventClock { clock ->
            clock.mark()
            if (StepTimer.measure(StepTimer.Part.Gesture) { action() }) {
                val retry: (suspend () -> Boolean)? = if (backup != null) {
                    {
                        if (!handedOver() && ScreenReader.topPackage(windows()) == beforePkg && textInput.imeBounds() == beforeIme) {
                            backup(clock)
                        } else false
                    }
                } else null
                awaitChange(clock, beforeTree, beforeFrame, retry)
            } else if (fallback != null) {
                if (fallback(clock)) awaitChange(clock, beforeTree, beforeFrame) else null
            } else {
                null
            }
        } ?: return ActionResult.Failed("action_failed")
        // Small changes that the thick grid can't see (check a box): the area around the dot changes, but after a while it stays the same, so it's considered a change
        val settled = if (!changed && spot != null && beforeSpot != null) spotSettled(beforeSpot, spot) else false
        // From the tasks I moved back, I opened another one, and counted them all in
        val profile = spill.adoptFromAdopted(w)
        val spilled = spill.takeSpill(w)
        return ok(changed = changed || settled || spilled?.opened?.pulledBack == true, relocatedTo = relocatedTo, spill = spilled, inProfile = profile)
    }

    // ---------- Open to the user's home screen ----------

    /**
     * The system asks on the user's home screen which one to open and which time the user selects: [taskId] the task of the window, its package [[packageName], [app] which app it asks,
     * [[topBefore] The task at the top of the main screen before it appears, [[agentTop] The task at the top of the ULTRON-PRO screen at that time, [[since] the moment it appears.
     * Never move the selection box: if you move the screen, it will rebuild by clicking New Screen, and if you rebuild, it will turn off automatically; ULTRON-PRO does not reopen other apps (the opening party must be the original app).
     */
    class UserPick(val taskId: Int, val packageName: String, val app: String?, val topBefore: Int, val agentTop: Int, val since: Long)

    /** After the user selects: the selected app must be handled manually ([NeedsUser], left on the main screen), and the rest are completed (results are reported in the next screen read or action). */
    sealed interface PickResult {
        data object Settled : PickResult
        class NeedsUser(val taskId: Int, val packageName: String, val app: String?, val userId: Int) : PickResult
    }

    /** Sub-objects of "App opened on user home screen": move back / wait for user selection, see [ScreenSpill]. */
    internal val spill = ScreenSpill(this)

    /** Waiting for users to select on the home screen; The task stops accordingly, and the user is asked to select a capsule. */
    val userPick: StateFlow<UserPick?> get() = spill.userPick

    /**
     * The task precedes the next screen change: wait until the user finishes selecting on the home screen (keep staring at the screen before choosing). After selecting, open the regular page on the home screen and switch back to the ULTRON-PRO screen
     * (Just move, opening it still shows the original app); Items that require users to handle it personally (such as entering a password, which cannot be read by the window, such as payment or fingerprint) remain on the home screen and return [PickResult.NeedsUser];
     * Counting those on the ULTRON-PRO screen; If users close their questions, just tell them honestly. Not null when waiting.
     */
    suspend fun awaitUserPick(): PickResult? = spill.awaitUserPick()

    /** After the user finished handling ([PickResult.NeedsUser]), click continue: it still stays on the main screen, so move back to the ULTRON-PRO screen and continue. If it's already off, just say it honestly. */
    suspend fun afterUserStep(r: PickResult.NeedsUser) = spill.afterUserStep(r)

    /** After the interface stabilizes, the fingerprint is compared (see [ChangeWait]); Confirm changes and immediately returns true. */
    internal suspend fun awaitChange(
        clock: EventClock,
        beforeTree: Long,
        beforeFrame: IntArray?,
        fallback: (suspend () -> Boolean)? = null,
    ): Boolean = StepTimer.settle {
        ChangeWait.awaitStableChange(
            now = SystemClock::uptimeMillis,
            sleep = { delay(it) },
            frame = ::frameSignature,
            quietForMs = clock::quietForMs,
            treeChanged = { treeHash() != beforeTree },
            beforeFrame = beforeFrame,
            fallback = fallback,
        )
    }

    /** When the foreground is not the target app, nor the system page or system selector it recalled, returns the current front-end package name and whether it was opened by the target app. */
    internal fun switchedTo(): AppSwitch.Switch? {
        val target = _target.value
        return AppSwitch.switchedTo(
            targetPackage,
            ScreenReader.topPackage(windows()),
            // Items moved back from the user's home screen (and opened from them) are also opened by the target app along the way
            sameTask = {
                val top = runCatching { shell.topTaskId(displayId) }.getOrDefault(-1)
                top >= 0 && (target != null && target.taskId == top || top in spill.adopted)
            },
            partOfTask = chooserPackage?.let { systemPickers + it } ?: systemPickers,
            settingsPage = { it == settingsPackage },
            // The same app was installed twice: the top copy was replaced with the other user's copy (neither target task nor moved back), which was also cut
            // Only ask for tasks when the target is another item or if the app has listed another one (apps with only one copy of the app should ask no more than twice per action).
            otherCopy = {
                target != null && target.userId >= 0 && (target.userId != myUser || target.packageName in copiedPackages) && run {
                    val top = runCatching { shell.topTaskId(displayId) }.getOrDefault(-1)
                    top >= 0 && top != target.taskId && top !in spill.adopted && userOf(top).let { it >= 0 && it != target.userId }
                }
            },
        )
    }

    /**
     * When opened, the target app hasn't reached the foreground (the system first asks which one to open and starts slowly), then it goes to the top: note its task number,
     * Task Services can mute and monitor whether it has been moved.
     */
    internal suspend fun adoptTargetTask(): String? {
        val t = _target.value ?: return null
        if (t.taskId >= 0 || foregroundTaskPackage() != t.packageName) return null
        val task = runCatching { shell.topTaskId(displayId) }.getOrDefault(-1)
        if (task < 0) return null
        val user = userOf(task)
        _target.value = TargetApp(t.packageName, task, user)
        // The system asked which one to open (two copies were loaded): which one was opened
        return spill.inProfileOf(t.packageName, user)
    }

    /** Bring the result of the action "whether it was cut off"; [spill] is the app that opens this action on the user's home screen, [inProfile] see [[ActionResult.Ok.inProfile]. */
    internal suspend fun ok(
        changed: Boolean? = null, relocatedTo: String? = null, verification: Verification? = null,
        hint: String? = null, secret: Boolean = false, spill: ScreenSpill.Spill? = null, inProfile: String? = null,
    ): ActionResult.Ok {
        val adopted = adoptTargetTask()
        val shown = shownCopy()
        val profile = adopted ?: inProfile ?: shown?.first
        val sw = switchedTo()
        return ActionResult.Ok(
            changed = changed, appSwitched = sw?.packageName, switchedByTarget = sw?.byTarget == true,
            relocated = relocatedTo != null, relocatedTo = relocatedTo, verification = verification, hint = hint, secret = secret,
            chooser = spill?.chooser, opened = spill?.opened, inProfile = profile,
            profileUser = shown?.second, requestedUser = requestedUser.takeIf { shown != null },
        )
    }

    /** The user you want when opening the app (the other one); What you want is the original version, or this time, not when you open the app and it is null. */
    @Volatile internal var requestedUser: Int? = null

    /**
     * When the target app has two copies installed (listing the other copy, wanting the other copy, or opening the other copy), which one is currently displayed on the ULTRON-PRO screen: (inProfile, user to which it belongs).
     * Only one copy is installed, the top is not it or it cannot be read as null; No need to ask for apps that only install one copy.
     */
    internal fun shownCopy(): Pair<String, Int>? {
        val t = _target.value ?: return null
        if (requestedUser == null && t.packageName !in copiedPackages && (t.userId < 0 || t.userId == myUser)) return null
        if (foregroundTaskPackage() != t.packageName) return null
        val user = userOf(runCatching { shell.topTaskId(displayId) }.getOrDefault(-1)).takeIf { it >= 0 } ?: return null
        return (if (user == myUser) OpenedElsewhere.MAIN_PROFILE else OpenedElsewhere.OTHER_PROFILE) to user
    }

    // ---------- Input Box ----------
    // For numbering, parsing, and finding input boxes, see FieldResolver.kt; Write into the box at ClipboardInput.kt; Click, gesture, and touch injection can be found at TouchInjector.kt

    internal sealed interface Field {
        /** [tapped]: The given element itself is not an input box; clicking it only appears (or focuses) the actual input box. */
        class Found(val node: AccessibilityNodeInfo, val tapped: Boolean = false, val relocatedTo: String? = null) : Field
        class Missing(val reason: String) : Field
    }

    /** Identify features used in the "same input box": type, resource ID, position size. */
    internal data class FieldShape(
        val pkg: String?, val windowId: Int, val cls: String?, val rid: String?, val rect: Rect,
    ) {
        companion object {
            fun of(n: AccessibilityNodeInfo) =
                FieldShape(n.packageName?.toString(), n.windowId, n.className?.toString(), n.viewIdResourceName,
                    Rect().also(n::getBoundsInScreen))
        }
    }

    /** [[node] is the first in the [1]]] layer to satisfy [test]. */
    internal fun ancestorOrSelf(node: AccessibilityNodeInfo, test: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo? =
        node.selfAndAncestors(MAX_ANCESTORS).firstOrNull(test)

    /** [node] the first to satisfy [test] by itself or below (breadth first, up to [MAX_DESCENDANTS] satisfying [test]. */
    internal fun descendant(node: AccessibilityNodeInfo, test: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo? =
        node.breadthFirst(MAX_DESCENDANTS).firstOrNull(test)

    // ---------- Screen ----------

    /** Coarse-grained brightness grid of preview frames; Null when no screen is present. */
    internal fun frameSignature(): IntArray? {
        val bmp = display.current?.frames?.value ?: return null
        return runCatching { FrameMath.lumaGrid(bmp.width, bmp.height, bmp::getPixel) }.getOrNull()
    }

    /** The small area of the screen around (x, y) (preview frame smaller than the screen, position proportionally converted); Null when no screen is present. */
    private fun spotSignature(x: Int, y: Int): IntArray? {
        val bmp = display.current?.frames?.value ?: return null
        return runCatching { FrameMath.spot(bmp.width, bmp.height, bmp::getPixel, x * bmp.width / screenWidth, y * bmp.height / screenHeight) }.getOrNull()
    }

    /** The two samples taken after the action [SPOT_SETTLE_MS] are different from before, and the difference between them is the same: the change remains, and the cursor flashing doesn't count. */
    private suspend fun spotSettled(before: IntArray, at: Pair<Int, Int>): Boolean {
        val first = spotSignature(at.first, at.second) ?: return false
        if (!FrameMath.spotDiffers(before, first)) return false
        delay(SPOT_SETTLE_MS)
        val second = spotSignature(at.first, at.second) ?: return false
        return FrameMath.spotSettled(before, first, second)
    }

    /** Whether the screen is completely black; Both the security window and virtual screen synthesis failures can cause such frames, and cannot be relied upon alone. */
    internal fun frameBlack(): Boolean? {
        val bmp = display.current?.frames?.value ?: return null
        return runCatching { FrameMath.isBlack(bmp.width, bmp.height, bmp::getPixel) }.getOrNull()
    }

    // ---------- Event Clock ----------

    /** Record the time of the most recent interface event on this screen. */
    internal class EventClock {
        internal val last = AtomicLong(SystemClock.uptimeMillis())
        fun mark() = last.set(SystemClock.uptimeMillis())
        fun quietForMs() = SystemClock.uptimeMillis() - last.get()

        /** Wait until there are no interface events in the sequence [quietMs]; [capMs] wait until true is returned. */
        suspend fun awaitQuiet(quietMs: Long, capMs: Long): Boolean = StepTimer.settle { quiet(quietMs, capMs) }

        private suspend fun quiet(quietMs: Long, capMs: Long): Boolean {
            val deadline = SystemClock.uptimeMillis() + capMs.coerceAtLeast(0)
            while (true) {
                val now = SystemClock.uptimeMillis()
                val quietFor = now - last.get()
                if (quietFor >= quietMs) return true
                if (now >= deadline) return false
                delay(min(quietMs - quietFor, deadline - now).coerceIn(10, 100))
            }
        }
    }

    /** Perform [block] during subscription to the screen's accessibility event; Subscriptions are created before blocks, so the first events triggered by actions are not missed. */
    internal suspend fun <T> withEventClock(block: suspend (EventClock) -> T): T = coroutineScope {
        val clock = EventClock()
        val job = launch(start = CoroutineStart.UNDISPATCHED) {
            a11y.eventsFor(displayId).collect { if (it.eventType and IGNORED_EVENTS == 0) clock.mark() }
        }
        try {
            block(clock)
        } finally {
            job.cancel()
        }
    }

    internal companion object {
        const val TAG = "UltronProScreen"
        /** How long after the action starts, any task that appears on the main screen counts as the one that was triggered. */
        const val SPILL_WINDOW_MS = 6_000L
        /** How long after a user clicks on the home screen does the app appear on the ULTRON-PRO screen count as the user opening it? */
        const val USER_OPEN_WINDOW_MS = 3_000L
        /**
         * The window width and height are at least as wide as the main screen to count as a full-screen page; Smaller ones include dialog boxes and bottom pop-up layers.
         * Keep it wider: the status bar, navigation bar, and punch-hole make the entire screen app window smaller than the screen, and when in landscape mode, the navigation bar stays on the side.
         */
        const val FULL_SCREEN_SHARE = 0.8f
        /** The window that just popped up might still be in the opening animation: after waiting so long, watch again to confirm if it's not a full screen all along. */
        const val POPUP_SETTLE_MS = 300L
        const val MAX_USER_TAPS = 32
        /** After selecting the app in the home screen's selection box, how long does it take for the selected app to appear? Waiting for users to choose how often they can check it. */
        const val PICK_WAIT_MS = 3_000L
        const val PICK_POLL_MS = 300L
        /** How long before the selection box is closed also counts as selected (check if the selection box is closed or not is checked every so often). */
        const val PICK_SLACK_MS = 1_000L
        /** After the selected app appears, at most you can wait this long to read its window and see if you want to handle it yourself. */
        const val PICK_READ_MS = 2_000L
        val NO_APP_OPEN = ActionResult.Failed("no_app_open")
        const val NO_FOCUS = "no_focus"
        const val EDITOR_NOT_VISIBLE = "editor_not_visible"
        const val PER_USER_RANGE = 100_000
        /** User of ULTRON-PRO: The original app was here. */
        val myUser: Int get() = AppCopyReader.myUser
        const val COPY_NOT_FOUND = "copy_not_found"
        const val COPY_NOT_OPENED = "copy_not_opened"
        const val PASTE_UNAVAILABLE = "paste_unavailable"
        const val INPUT_NOT_SENT = "input_not_sent"
        const val HINT_PASTE_BLOCKED = "The clipboard could not be used safely right now. " +
            "Call hand_to_user so the user can type in this field."
        val IN_USE_BY_OTHER = ActionResult.Failed(APP_IN_USE_BY_OTHER_TASK)

        const val QUIET_MS = 500L

        /** When judging small changes at a click, the two samples are taken so long: the cursor's half-blink period is about 500 milliseconds, so the two times are usually in opposite phases. */
        const val SPOT_SETTLE_MS = 450L

        /** The scrollable section in the pause area takes up at least this much screen space. */
        const val IDLE_MIN_AREA = 0.5

        /** Scroll gently in the pause, at least this many pixels (if you don't, you won't notice). */
        const val IDLE_MIN_PX = 8

        /** The duration of a gentle roll in the pause: slow enough, treat it as a slow drag, pause before raising your hand. */
        const val IDLE_SCROLL_MS = 900L
        const val CHECK_CAP_MS = 1_500L
        const val SECOND_LOOK_QUIET_MS = 300L
        const val SECOND_LOOK_CAP_MS = 800L
        const val SETTLE_CAP_MS = 2_000L
        const val READBACK_QUIET_MS = 200L
        const val READBACK_CAP_MS = 800L
        const val LAUNCH_WAIT_MS = 5_000L
        const val IN_USE_RETRY_MS = 3_000L
        const val IN_USE_POLL_MS = 500L
        const val POLL_MS = 100L
        /** After setting an alarm, wait for the next alarm in the system to change, and at most check it once for that long or that long. */
        const val ALARM_WAIT_MS = 3_000L
        const val ALARM_POLL_MS = 150L
        const val SYSTEM_ACTION_REQUEST = 0x5A
        /** Drag Wheel duration: No shorter than the slow drag in the rhythm, stopped when you let go. */
        const val WHEEL_DRAG_MS = 1_000L
        /** When you can't drag slowly, quickly swipe for a short time (like manually scrolling on a wheel). */
        const val WHEEL_SWIPE_MS = 400L
        const val TYPE_ATTEMPTS = 2
        const val WEB_VIEW = "android.webkit.WebView"
        const val PASTE_WAIT_MS = 1_500L
        const val PASTE_MENU_MIN_HOLD_MS = 800L
        const val PASTE_MENU_WAIT_MS = 3_000L
        const val HINT_PASTE_UNAVAILABLE = "This field only receives real input (it needs a paste), but the clipboard could not be used safely, " +
            "so the text may only be displayed and the app may not have received it. Check that the app reacted (e.g. its save button became enabled) " +
            "before relying on it; if it did not, call hand_to_user so the user can type it."
        const val HINT_TAPPED_TO_FOCUS = "The element you gave is not a text field itself, so it was tapped first and the text went into the field that got focus after the tap (often a separate search page). Check which field holds your text before submitting."
        const val HINT_FIELD_REPLACED = "Tapping the field opened a new input in its place (often a separate search page), so the text went into the field that holds focus now. Check which field holds your text before submitting."
        const val HINT_FOCUS_UNCONFIRMED = "The field did not confirm input focus after both focus and tap, so the text was written directly. Trust the readback verification, not the focus state."
        const val FOCUS_WAIT_MS = 2_000L
        const val SAME_FIELD_SIZE = 0.03
        val SEARCH_WORDS = listOf("Search", "Search", "Search", "search")
        const val HINT_READBACK_FROZEN = "The field keeps reporting the same text, so what was typed could not be read back; " +
            "but new text containing it appeared on the screen after typing (e.g. suggestions), so the app seems to have received it. Observe to check before submitting."
        const val HINT_SHARE_PICKER = "The system is asking which of the app's share screens to use (the screen lists them). " +
            "Tap the one the task needs (for a message, the one that sends to a contact or chat); do not share again."
        const val HINT_COLD_IGNORED = "coldIgnored: app has a task outside ULTRON-PRO's screen, so it was not restarted (that would wipe the user's state there). It was opened as-is; navigate back to its start screen yourself if needed."
        const val MAX_ANCESTORS = 8
        const val MAX_DESCENDANTS = 500

        // Hovering, touch exploration, gesture recognition, and accessibility focus are not changes to interface content
        const val IGNORED_EVENTS = AccessibilityEvent.TYPE_VIEW_HOVER_ENTER or AccessibilityEvent.TYPE_VIEW_HOVER_EXIT or
            AccessibilityEvent.TYPE_TOUCH_EXPLORATION_GESTURE_START or AccessibilityEvent.TYPE_TOUCH_EXPLORATION_GESTURE_END or
            AccessibilityEvent.TYPE_GESTURE_DETECTION_START or AccessibilityEvent.TYPE_GESTURE_DETECTION_END or
            AccessibilityEvent.TYPE_TOUCH_INTERACTION_START or AccessibilityEvent.TYPE_TOUCH_INTERACTION_END or
            AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUSED or AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUS_CLEARED
    }
}

/** Apps that can be opened on the desktop (package name, display name), excluding ULTRON-PRO itself; Just use the package manager, don't have built-in assistants or accessibility. */
fun launchableApps(pm: android.content.pm.PackageManager, ownPackage: String): List<Pair<String, String>> {
    val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
    return pm.queryIntentActivities(launcher, 0)
        .map { it.activityInfo.packageName to it.loadLabel(pm).toString() }
        .filter { it.first != ownPackage }
        .distinctBy { it.first }
        .sortedBy { it.second }
}
