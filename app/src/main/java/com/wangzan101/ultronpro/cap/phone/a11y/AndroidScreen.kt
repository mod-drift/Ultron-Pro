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
 * Android implementation of [ScreenPort]: read the barrier-free window of the Agent virtual screen and operate on this screen.
 * After each action, wait for the interface to quiet down, use the control tree fingerprint (supplemented by the screen) to verify whether it has taken effect, and check whether the front desk has been cut away by other apps.
 * The virtual screen is only built when it is used (first launch_app, or system command, event tool): before it is built, the screen reading is an empty screen, and other actions fail [NO_APP_OPEN]. These actions will not build the screen by themselves.
 * After the screen is created, it does not mean that the App has been opened: the task screen that only runs system commands will be empty.
 */
class AndroidScreen(
    internal val a11y: ScreenAccessibility,
    internal val shell: IUltronProShell,
    internal val display: LazyAgentDisplay,
    /** It is true when the clipboard is temporarily changed to the text of ULTRON-PRO, and it is false after restoration; the task service records this and starts the restoration next time after the process ends unexpectedly. */
    internal val clipHeld: (Boolean) -> Unit = {},
    /** The clipboard is global: when several tasks are running at the same time, the same lock is shared. */
    internal val clipLock: Lock = ReentrantLock(),
    /** True for parallel tasks: Before opening the App, check whether it is being used for other tasks on another screen of ULTRON-PRO. */
    internal val checkOtherTasks: Boolean = false,
    /** When running parallel tasks, occupy this package for this task; return false when other tasks already occupy it (and are still using it). */
    internal val reserve: (String) -> Boolean = { true },
    /** Same as [reserve], it occupies the share installed in another user (user number): it is occupied separately from the original share, and two tasks can each use one share. */
    internal val reserveCopy: (String, Int) -> Boolean = { _, _ -> true },
    /** The clipboard is successfully replaced with the user ' s original text and the text ULTRON-PRO is placed in it for encryption to leave the bottom (the process is returned accordingly). */
    internal val clipSaved: (original: String, ours: String) -> Unit = { _, _ -> },
    /** App is in the hands of the user: It's the user's business to open anything on the main screen at this time. */
    internal val handedOver: () -> Boolean = { false },
    /** The rhythm of the gesture: the pause before the finger is released, the holding time, the deviation of the landing point, the arc and speed of the sliding (see [GesturePacing]). */
    internal val pacing: GesturePacing = GesturePacing.human(),
    /** The rhythm of typing in the App of this package name (see [TypingPacing]); by default, the entire text is written at once. */
    internal val typing: (String?) -> TypingPacing = { TypingPacing.Instant },
    /** Before launch:It's open. [packageName](♪ In the middle of ♪ [user] From the user.;null For the original.). Mission service will be quieted down.,It started without a sound. */
    internal val onBeforeOpen: (packageName: String, user: Int?) -> Unit = { _, _ -> },
    /** Startup refused, not opened: withdraw [beforeOpen] done in advance. */
    internal val notOpened: (packageName: String, user: Int?) -> Unit = { _, _ -> },
    override val appAccess: com.wangzan101.ultronpro.core.device.access.AppAccessPolicy = com.wangzan101.ultronpro.core.device.access.AppAccessPolicy.ALLOW,
    /** Turn the audio in the workspace into a shareable content URI; when empty, this screen does not support audio sharing. */
    internal val shareAudioFile: (suspend (path: String) -> ShareableFile?)? = null,
    /** Turn the images in the workspace into shareable content URIs; when empty, this screen does not support image sharing. */
    internal val shareImageFile: (suspend (path: String) -> ShareableFile?)? = null,
    /** Turn the video in the workspace into a shareable content URI; when empty, this screen does not support video sharing. */
    internal val shareVideoFile: (suspend (path: String) -> ShareableFile?)? = null,
    /** Parallel tasks: If this is a package by occupation registration, this is a package at this time. [user] is the original. No. */
    internal val appFree: (packageName: String, user: Int?) -> Boolean = { _, _ -> true },
    /**
     * During parallel tasks: wait for other tasks to release this package, up to that long; [free] is a complete judgment (it is not on other screens, and no one is occupying it in the registration).
     * The mission service then registers "who is waiting for whom" and recognizes each other, and the interface says "when another mission is running out of a App".
     */
    internal val awaitApp: suspend (packageName: String, user: Int?, timeoutMs: Long, free: suspend () -> Boolean) -> AppWait =
        { _, _, _, _ -> AppWait.Unsupported },
) : ScreenPort {
    /** -1 when the screen has not been built yet; only used after confirming that the screen has been built. */
    internal val displayId get() = display.current?.displayId ?: -1
    /** The screen has been created (it does not mean that the App has been opened). */
    internal val hasDisplay get() = display.current != null
    internal val screenWidth get() = display.current?.width ?: display.width
    internal val screenHeight get() = display.current?.height ?: display.height
    internal val ids = NodeIds()

    /** The latest package successfully opened by launch_app, used to determine whether it has been removed. */
    @Volatile internal var targetPackage: String? = null

    /** The latest startup package issued by the task (registered before startup, not waiting for it to be opened): when it appeared, it was opened by the task, not by the user. */
    @Volatile internal var openingPackage: String? = null

    /** Called before starting: first register the package to be opened, and then hand it over to the task service (mute, etc.). */
    internal fun beforeOpen(packageName: String, user: Int?) {
        openingPackage = packageName
        onBeforeOpen(packageName, user)
    }

    /** The last time the task started to change the screen (uptime milliseconds); used to distinguish whether the newly popped up App on the screen was opened by the task or clicked by the user. */
    @Volatile var agentActAt = 0L

    /**
     * The top of the ULTRON-PRO screen has been replaced with [t]. Did the user click on it on the home screen (clicked on notifications, desktop icons): The user clicked on it after the previous action on the task, just now,
     * This App should be on the user's main screen (see [sendToMain]).
     */
    fun openedByUser(t: TargetApp): Boolean {
        val tap = ScreenAccessibility.lastMainTapAt
        if (tap == 0L || tap < agentActAt || SystemClock.uptimeMillis() - tap > USER_OPEN_WINDOW_MS) return false
        val target = _target.value
        return t.packageName != a11y.packageName && t.packageName != targetPackage && t.packageName != openingPackage &&
            t.packageName != target?.packageName &&
            t.taskId != target?.taskId && t.taskId !in spill.adopted
    }

    /** Moves the user point open but falls on the ULTRON-PRO screen to the user main screen; it is moved to return to true. */
    fun sendToMain(t: TargetApp): Boolean = t.taskId >= 0 && runCatching { shell.moveTask(t.taskId, Display.DEFAULT_DISPLAY) }.getOrDefault(false)

    /** The last time the App was opened, the system asked which window was the package: it was not cut off at the front desk. */
    @Volatile internal var chooserPackage: String? = null

    /**
     * The App the Agent is using and its task number (-1 if it is not at the top when opened); the task service is muted accordingly and monitors whether it has been moved.
     * [userId] is the user to which the task belongs (when two copies are installed, you can find out which copy it is); if it cannot be read, it is -1.
     */
    data class TargetApp(val packageName: String, val taskId: Int, val userId: Int = -1)

    internal val _target = MutableStateFlow<TargetApp?>(null)
    val target: StateFlow<TargetApp?> = _target.asStateFlow()

    internal val systemPickers: Set<String> by lazy { SystemPickers.resolve(a11y.packageManager) }

    /** The package where the system settings are located (parsed according to Settings.ACTION_SETTINGS): The settings page opened by the target App in its own task is not considered to be cut away. */
    internal val settingsPackage: String? by lazy { SystemPickers.settingsPackage(a11y.packageManager) }

    // ---------- Screen reading / screenshot / event ----------

    /** Sub-object of screen reading/screenshot/event, see [ScreenCapture]. */
    internal val capture = ScreenCapture(this)

    internal fun windows() = capture.windows()
    internal fun read() = capture.read()
    internal fun treeHash() = capture.treeHash()

    suspend fun accessPackages(): List<String?> = capture.accessPackages()
    suspend fun ensureDisplay() { capture.ensureDisplay() }

    // Time-consuming reading of screens, screenshots, dyslexia to record the time of this step (see StepTimer; etc., unrecorded)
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


    /** The monotonic clock moment (in nanoseconds) at which the last boot started, compared to the frame timestamp of the virtual screen producer. */
    @Volatile internal var frameGuardSince: Long? = null


    // ---------- Action ----------

    /** Point/slide/roll/return and other actions, see [ScreenActions]. */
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


    /** Type/Paste/Clear, see [TextInput]. */
    internal val textInput = TextInput(this)

    override suspend fun typeText(ref: String?, snapshotId: String?, text: String): ActionResult = keyed { textInput.typeText(ref, snapshotId, text) }

    override suspend fun clearText(ref: String?, snapshotId: String?): ActionResult = keyed { textInput.clearText(ref, snapshotId) }

    override suspend fun typeAt(x: Int, y: Int, text: String): ActionResult = keyed { textInput.typeAt(x, y, text) }

    override suspend fun clearAt(x: Int, y: Int): ActionResult = keyed { textInput.clearAt(x, y) }

    // ---------- Key ----------
    // Keys are injected by an in-house assistant (return, delete, Ctrl+A/V, keyboard type). Some systems are closed to debug security switches in the developers' options
    // The assistant is not given permission to inject the key, and the system has refused it (#1107). The following entry points ask the assistant why he did not deliver the key, and the key is taken down
    // At the end of the action, [keyed] changes the result to the one that explains the cause and the change (see [KeyInjectDenied]).

    /** There are keys in this action that are rejected by the system due to lack of permissions. */
    @Volatile internal var keyDenied = false

    internal fun injectKey(keyCode: Int): Boolean =
        runCatching { shell.injectKey(displayId, keyCode) }.getOrDefault(false).also { if (!it) noteKeyFailure() }

    internal fun injectCtrlKey(keyCode: Int): Int =
        runCatching { shell.injectCtrlKey(displayId, keyCode) }.getOrDefault(AsciiTextKeys.UNCONFIRMED)
            .also { if (it != AsciiTextKeys.DISPATCHED) noteKeyFailure() }

    /** Called when the key is not delivered successfully: the assistant says it was rejected by the system due to lack of permissions, so write it down. */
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
     * Start to the virtual screen; when [cold] is selected, end the process first and return to the initial page of the App. The user does not start or end the app while using it on the home screen.
     * Try again later, and then turn it over to Agent to pause or ask the user to take over. The virtual screen is built here for the first time.
     */
    // ---------- Open / share / link ----------

    /** Open App/Share/Link, see [AppOpening]. */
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

    /** Open link/system action sub-object, see [LinkAndSystemActions]. */
    internal val links = LinkAndSystemActions(this)

    override suspend fun openLink(action: String?, uri: String?, packageName: String?): ActionResult = links.openLink(action, uri, packageName)

    /**
     * After a task is moved back to this screen, wait for its window to appear in the accessible window list before letting the Agent read the screen;
     * Otherwise, the following observe may read a blank screen. It will return if it cannot wait, and it will be judged by the Agent himself by reading the screen.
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

    // ---------- Roller ----------

    override suspend fun setWheel(ref: String, snapshotId: String, value: String): WheelOutcome = withContext(Dispatchers.IO) {
        if (!hasDisplay) return@withContext WheelOutcome(false, null, null, 0, "none", error = "no_app_open")
        val (node, _) = resolve(ref, snapshotId) ?: return@withContext WheelOutcome(false, null, null, 0, "none", error = "ref_expired")
        val driver = WheelDriver(
            screenWidth, screenHeight,
            quiet = { q, cap -> withEventClock { it.awaitQuiet(q, cap) } },
            // Slow down: slow down to the end of the run, let go, or turn around; turn around if you slow down, and scratch
            drag = { points, slow -> drag(points, if (slow) WHEEL_DRAG_MS else WHEEL_SWIPE_MS, bow = false) },
            ocr = { readVisibleText() },
            imeShown = { textInput.imeBox() != null },
            back = { injectKey(KeyEvent.KEYCODE_BACK) },
        )
        driver.set(node, value)
    }

    // ---------- Which one to open ----------

    /** The package where the top readable window (regardless of type: some system selection boxes are application windows, some are system windows) is located. */
    internal fun topWindowPackage(): String? =
        ScreenReader.contentWindows(windows()).firstNotNullOfOrNull { it.root?.packageName?.toString() }

    /**
     * After opening [packageName], the system asks which one to open: the top one is replaced by the window of another system package ([before] is the top one before opening), and the options in the window mention the name of this App.
     * is not null. Only recognize system packages: mentioning this name in other App windows does not count.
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

    /** The top readable window is replaced by the system package (not [packageName], nor [before] before startup): that package; is not null. */
    internal fun systemPickerOf(packageName: String, before: String?): String? {
        val pkg = topWindowPackage() ?: return null
        return pkg.takeIf { it != packageName && it != before && isSystemPackage(it) }
    }

    internal val systemPackages = java.util.concurrent.ConcurrentHashMap<String, Boolean>()

    /** Packages that come with the system; ULTRON-PRO asks the built-in assistant for packages that cannot be seen by itself (package visibility starting from Android 11). */
    internal fun isSystemPackage(pkg: String): Boolean = pkg in systemPickers || systemPackages.getOrPut(pkg) {
        val flags = runCatching { a11y.packageManager.getApplicationInfo(pkg, 0).flags }.getOrNull()
        if (flags != null) flags and (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0
        else runCatching { shell.isSystemPackage(pkg) }.getOrDefault(false)
    }

    internal fun appLabel(pkg: String): String? = runCatching {
        val pm = a11y.packageManager
        pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
    }.getOrNull()?.takeIf { it.isNotBlank() }

    /** App, also in other users; first ask the inside assistant, then use this. If you don't remember, ask again. */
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

    /** Another App that can be opened (for rules, see [AppCopies], the built-in assistant determines which copies can be used by users); if asked every time, it will be empty if not asked. */
    override suspend fun appCopies(): List<AppCopy> = withContext(Dispatchers.IO) {
        runCatching { AppCopyReader.read(shell, listApps()) }.getOrNull().orEmpty()
            .also { copies -> copiedPackages = copiedPackages + copies.map { it.packageName } }
    }

    /** Packages that have been listed in another copy: only ask them if they have been changed to another copy ([switchedTo]). */
    @Volatile internal var copiedPackages: Set<String> = emptySet()

    /** The user to whom the task belongs; -1 if the task does not exist or cannot be requested. */
    internal fun userOf(task: Int): Int = if (task < 0) -1 else runCatching { shell.userOfTask(task) }.getOrDefault(-1)

    // ---------- Verify ----------

    /**
     * Execute the action and compare the front and rear fingerprints after the interface is quiet; then check whether the front desk has been cut away. Staring at the home screen before and after the action: The action causes the app to open on the user’s home screen and then move it back.
     * The result is opened (see [takeSpill]). The last move was taken a while before it was on the main screen, and this move was not done, but the screen changed.
     */
    internal suspend fun verified(
        relocatedTo: String? = null,
        fallback: (suspend (EventClock) -> Boolean)? = null,
        retryWhenUnchanged: Boolean = true,
        /** The position (in pixels) where this drop falls on the screen; if given, check the rough grid and then compare it with a small area of the screen around it (see [spotSettled]). */
        spot: Pair<Int, Int>? = null,
        action: suspend () -> Boolean,
    ): ActionResult {
        spill.lateSpill()?.let { return ActionResult.Failed("opened_elsewhere", spill.hintLateSpill(it.opened)) }
        val beforeTree = treeHash()
        val beforeFrame = frameSignature()
        val beforeSpot = spot?.let { (x, y) -> spotSignature(x, y) }
        // Only actions that may add up to the point need to remember the front-office name and input method boundary before the action, the rest of which is not read twice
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
        // Small changes that are not visible in the thick grid (check a check box): change around the dot, change in a while, change in the same way
        val settled = if (!changed && spot != null && beforeSpot != null) spotSettled(beforeSpot, spot) else false
        // Another one is opened from the moved task, and it is included in the calculation.
        val profile = spill.adoptFromAdopted(w)
        val spilled = spill.takeSpill(w)
        return ok(changed = changed || settled || spilled?.opened?.pulledBack == true, relocatedTo = relocatedTo, spill = spilled, inProfile = profile)
    }

    // - - On the main screen of the user - -

    /**
     * The system asked on the user screen which one, waiting for the user to choose: the job of the window that [taskId] asked, [packageName] its package, [app] asked which App,
     * [topBefore] The top task on the main screen before it came out, [agentTop] The top task on the ULTRON-PRO screen at that time, [since] the time it came out.
     * The selection box is never moved: if the screen is moved, it will be rebuilt according to the new screen, and some will be closed when rebuilt; ULTRON-PRO will not reopen it for other apps (the one who opens it must be the original app).
     */
    class UserPick(val taskId: Int, val packageName: String, val app: String?, val topBefore: Int, val agentTop: Int, val since: Long)

    /** After the user has finished selecting: The selected App needs to be processed by the user personally ([NeedsUser], stay on the home screen), and the rest has been done (the results will be reported in the next screen reading or action). */
    sealed interface PickResult {
        data object Settled : PickResult
        class NeedsUser(val taskId: Int, val packageName: String, val app: String?, val userId: Int) : PickResult
    }

    /** Sub-object "App is opened on the user main screen": Move back to the user selection for /, see [ScreenSpill]. */
    internal val spill = ScreenSpill(this)

    /** Waiting for the user to make a selection on the home screen; the task is stopped accordingly, and the user is asked to make a selection on the capsule. */
    val userPick: StateFlow<UserPick?> get() = spill.userPick

    /**
     * The task is adjusted before the next action of changing the screen: wait for the user to finish selecting on the home screen (keep staring at the home screen before selecting). After selecting, open the normal page on the home screen and move back to the ULTRON-PRO screen.
     * (Only move, it is still the original App that opens it); things that require the user to handle manually (password required, window cannot be read, such as payment, fingerprint) stay on the home screen and return to [PickResult.NeedsUser];
     * All the questions that are turned on on the ULTRON-PRO screen are included; if the user turns off the question, tell the truth. It is null when not waiting.
     */
    suspend fun awaitUserPick(): PickResult? = spill.awaitUserPick()

    /** The user clicks to continue after processing ([PickResult.NeedsUser]): if it is still on the main screen, move it back to the ULTRON-PRO screen and continue. If it is already closed, tell the truth. */
    suspend fun afterUserStep(r: PickResult.NeedsUser) = spill.afterUserStep(r)

    /** Compare fingerprints after the interface is stable (see [ChangeWait] for rules); return true immediately after confirming the change. */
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

    /** When the foreground is not the target App, nor the system page or system selector it calls up, return the current foreground package name and whether it is opened by the target App. */
    internal fun switchedTo(): AppSwitch.Switch? {
        val target = _target.value
        return AppSwitch.switchedTo(
            targetPackage,
            ScreenReader.topPackage(windows()),
            // The path that was moved from the user's main screen is also the target, App
            sameTask = {
                val top = runCatching { shell.topTaskId(displayId) }.getOrDefault(-1)
                top >= 0 && (target != null && target.taskId == top || top in spill.adopted)
            },
            partOfTask = chooserPackage?.let { systemPickers + it } ?: systemPickers,
            settingsPage = { it == settingsPackage },
            // The same App is loaded with two: the top one is replaced with the other user's one, which is also cut
            // Only when the target is another or this App has been listed
            otherCopy = {
                target != null && target.userId >= 0 && (target.userId != myUser || target.packageName in copiedPackages) && run {
                    val top = runCatching { shell.topTaskId(displayId) }.getOrDefault(-1)
                    top >= 0 && top != target.taskId && top !in spill.adopted && userOf(top).let { it >= 0 && it != target.userId }
                }
            },
        )
    }

    /**
     * When opening, the target App has not yet reached the foreground (the system first asks which one to open, and the startup is slow), and then it reaches the top: write down its task number,
     * The task service can be muted accordingly and check whether it has been moved.
     */
    internal suspend fun adoptTargetTask(): String? {
        val t = _target.value ?: return null
        if (t.taskId >= 0 || foregroundTaskPackage() != t.packageName) return null
        val task = runCatching { shell.topTaskId(displayId) }.getOrDefault(-1)
        if (task < 0) return null
        val user = userOf(task)
        _target.value = TargetApp(t.packageName, task, user)
        // The system asked which one was on: which one was on the paper
        return spill.inProfileOf(t.packageName, user)
    }

    /** The result of the action "Is it cut or not" is that it is on the user screen, App, [inProfile], and [ActionResult.Ok.inProfile]. */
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

    /** The copy that the user wants when opening the App (another copy); if the user wants the original copy, or the user is not opening the App this time, it is null. */
    @Volatile internal var requestedUser: Int? = null

    /**
     * When the target App has two copies installed (the other copy is listed, the other copy is requested, or the other copy is opened), which copy is on the ULTRON-PRO screen at this moment: (inProfile, the user it belongs to).
     * If only one copy is installed, if it is not at the top or cannot be read, it will be null; if only one copy of the App is installed, no further questions will be asked.
     */
    internal fun shownCopy(): Pair<String, Int>? {
        val t = _target.value ?: return null
        if (requestedUser == null && t.packageName !in copiedPackages && (t.userId < 0 || t.userId == myUser)) return null
        if (foregroundTaskPackage() != t.packageName) return null
        val user = userOf(runCatching { shell.topTaskId(displayId) }.getOrDefault(-1)).takeIf { it >= 0 } ?: return null
        return (if (user == myUser) OpenedElsewhere.MAIN_PROFILE else OpenedElsewhere.OTHER_PROFILE) to user
    }

    // ---------- Input box ----------
    // Numbering, search input box for FieldResolver.kt; write in box for ClipboardInput.kt; click, gesture, inject touch to TouchInjector.kt

    internal sealed interface Field {
        /** [tapped]: The given element itself is not an input box. The real input box appears (or is focused) after clicking it. */
        class Found(val node: AccessibilityNodeInfo, val tapped: Boolean = false, val relocatedTo: String? = null) : Field
        class Missing(val reason: String) : Field
    }

    /** Recognize the characteristics used in the same input box: type, resource ID, position size. */
    internal data class FieldShape(
        val pkg: String?, val windowId: Int, val cls: String?, val rid: String?, val rect: Rect,
    ) {
        companion object {
            fun of(n: AccessibilityNodeInfo) =
                FieldShape(n.packageName?.toString(), n.windowId, n.className?.toString(), n.viewIdResourceName,
                    Rect().also(n::getBoundsInScreen))
        }
    }

    /** [node] itself or the first one in the [MAX_ANCESTORS] layer that satisfies [test]. */
    internal fun ancestorOrSelf(node: AccessibilityNodeInfo, test: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo? =
        node.selfAndAncestors(MAX_ANCESTORS).firstOrNull(test)

    /** [node] itself or the first one below (breadth first, at most [MAX_DESCENDANTS]) that satisfies [test]. */
    internal fun descendant(node: AccessibilityNodeInfo, test: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo? =
        node.breadthFirst(MAX_DESCENDANTS).firstOrNull(test)

    // ---------- Screen ----------

    /** The coarse-grained brightness grid of the preview frame; null when there is no picture. */
    internal fun frameSignature(): IntArray? {
        val bmp = display.current?.frames?.value ?: return null
        return runCatching { FrameMath.lumaGrid(bmp.width, bmp.height, bmp::getPixel) }.getOrNull()
    }

    /** The small piece of picture around (x, y) on the screen (the preview frame is smaller than the screen, and the position is converted proportionally); it is null when there is no picture. */
    private fun spotSignature(x: Int, y: Int): IntArray? {
        val bmp = display.current?.frames?.value ?: return null
        return runCatching { FrameMath.spot(bmp.width, bmp.height, bmp::getPixel, x * bmp.width / screenWidth, y * bmp.height / screenHeight) }.getOrNull()
    }

    /** The two samples of [SPOT_SETTLE_MS] after the action are different from those before the action, but they are the same between the two times: the changes are retained, and the flashing of the cursor does not count. */
    private suspend fun spotSettled(before: IntArray, at: Pair<Int, Int>): Boolean {
        val first = spotSignature(at.first, at.second) ?: return false
        if (!FrameMath.spotDiffers(before, first)) return false
        delay(SPOT_SETTLE_MS)
        val second = spotSignature(at.first, at.second) ?: return false
        return FrameMath.spotSettled(before, first, second)
    }

    /** Whether the screen is completely black; this kind of frame may occur if the security window or virtual screen synthesis fails, and the cause cannot be determined by it alone. */
    internal fun frameBlack(): Boolean? {
        val bmp = display.current?.frames?.value ?: return null
        return runCatching { FrameMath.isBlack(bmp.width, bmp.height, bmp::getPixel) }.getOrNull()
    }

    // ---------- event clock ----------

    /** Record the time of the latest interface event on this screen. */
    internal class EventClock {
        internal val last = AtomicLong(SystemClock.uptimeMillis())
        fun mark() = last.set(SystemClock.uptimeMillis())
        fun quietForMs() = SystemClock.uptimeMillis() - last.get()

        /** Wait until there is no interface event in [quietMs] continuously; wait until true is returned within [capMs]. */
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

    /** Execute [block] during subscription to accessibility events of this screen; the subscription is established before the block and will not miss the first batch of events caused by the action. */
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
        /** The tasks that appear on the home screen within a certain period of time after the action starts are considered to be initiated by this action. */
        const val SPILL_WINDOW_MS = 6_000L
        /** Apps that pop up on the ULTRON-PRO screen within how long after the user clicks on the home screen are counted as clicked by the user. */
        const val USER_OPEN_WINDOW_MS = 3_000L
        /**
         * The width and height of the window must be at least as much as the main screen to be considered a full-screen page; smaller than this are dialog boxes and bottom pop-ups.
         * Keep it wider: the status bar, navigation bar, and hole-digging will make the full-screen App window smaller than the screen. The navigation bar is still on the side when the screen is horizontal.
         */
        const val FULL_SCREEN_SHARE = 0.8f
        /** The window that just popped up may still be in the opening animation: wait for so long and look again to confirm whether it is not the entire screen. */
        const val POPUP_SETTLE_MS = 300L
        const val MAX_USER_TAPS = 32
        /** After the user makes a selection in the selection box on the home screen, how long should the user wait for the selected App to come up? How often should the user wait for the selected App to be viewed. */
        const val PICK_WAIT_MS = 3_000L
        const val PICK_POLL_MS = 300L
        /** The items that pop up before the selection box is closed are also considered selected (you need to check whether the selection box is closed or not after a while). */
        const val PICK_SLACK_MS = 1_000L
        /** After the selected App is uploaded, wait at most this long to read its window and see if the user needs to handle it manually. */
        const val PICK_READ_MS = 2_000L
        val NO_APP_OPEN = ActionResult.Failed("no_app_open")
        const val NO_FOCUS = "no_focus"
        const val EDITOR_NOT_VISIBLE = "editor_not_visible"
        const val PER_USER_RANGE = 100_000
        /** User where ULTRON-PRO is located: The original App is here. */
        val myUser: Int get() = AppCopyReader.myUser
        const val COPY_NOT_FOUND = "copy_not_found"
        const val COPY_NOT_OPENED = "copy_not_opened"
        const val PASTE_UNAVAILABLE = "paste_unavailable"
        const val INPUT_NOT_SENT = "input_not_sent"
        const val HINT_PASTE_BLOCKED = "The clipboard could not be used safely right now. " +
            "Call hand_to_user so the user can type in this field."
        val IN_USE_BY_OTHER = ActionResult.Failed(APP_IN_USE_BY_OTHER_TASK)

        const val QUIET_MS = 500L

        /** When judging small changes at the click point, the interval between two samples is so long: the half-cycle of the cursor flashing is about 500 milliseconds, so the two times are likely to fall on opposite phases. */
        const val SPOT_SETTLE_MS = 450L

        /** The scrollable content that is gently scrolled in the stay takes up at least this much of the screen. */
        const val IDLE_MIN_AREA = 0.5

        /** While staying, scroll gently for at least this many pixels (anything less will not be visible). */
        const val IDLE_MIN_PX = 8

        /** The duration of rolling lightly while staying: slow enough, drag slowly, stop and then raise your hand. */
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
        /** After setting the alarm clock, wait for the next alarm clock of the system to change, and you can only watch it once for this long and this long. */
        const val ALARM_WAIT_MS = 3_000L
        const val ALARM_POLL_MS = 150L
        const val SYSTEM_ACTION_REQUEST = 0x5A
        /** The duration of dragging the scroll wheel: not shorter than the slow drag duration in the rhythm, and it has stopped when you let go. */
        const val WHEEL_DRAG_MS = 1_000L
        /** The duration of a quick swipe when dragging cannot move (like a human hand swiping a scroll wheel). */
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
        val SEARCH_WORDS = listOf("Search", "Search it", "Find", "search")
        const val HINT_READBACK_FROZEN = "The field keeps reporting the same text, so what was typed could not be read back; " +
            "but new text containing it appeared on the screen after typing (e.g. suggestions), so the app seems to have received it. Observe to check before submitting."
        const val HINT_SHARE_PICKER = "The system is asking which of the app's share screens to use (the screen lists them). " +
            "Tap the one the task needs (for a message, the one that sends to a contact or chat); do not share again."
        const val HINT_COLD_IGNORED = "coldIgnored: app has a task outside ULTRON-PRO's screen, so it was not restarted (that would wipe the user's state there). It was opened as-is; navigate back to its start screen yourself if needed."
        const val MAX_ANCESTORS = 8
        const val MAX_DESCENDANTS = 500

        // Suspended, touch exploration, hand recognition, accessibility focus, which are not changes in interface content
        const val IGNORED_EVENTS = AccessibilityEvent.TYPE_VIEW_HOVER_ENTER or AccessibilityEvent.TYPE_VIEW_HOVER_EXIT or
            AccessibilityEvent.TYPE_TOUCH_EXPLORATION_GESTURE_START or AccessibilityEvent.TYPE_TOUCH_EXPLORATION_GESTURE_END or
            AccessibilityEvent.TYPE_GESTURE_DETECTION_START or AccessibilityEvent.TYPE_GESTURE_DETECTION_END or
            AccessibilityEvent.TYPE_TOUCH_INTERACTION_START or AccessibilityEvent.TYPE_TOUCH_INTERACTION_END or
            AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUSED or AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUS_CLEARED
    }
}

/** Apps that can be opened on the desktop (package name, display name), excluding ULTRON-PRO itself; only use the package manager, without built-in assistants and accessibility. */
fun launchableApps(pm: android.content.pm.PackageManager, ownPackage: String): List<Pair<String, String>> {
    val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
    return pm.queryIntentActivities(launcher, 0)
        .map { it.activityInfo.packageName to it.loadLabel(pm).toString() }
        .filter { it.first != ownPackage }
        .distinctBy { it.first }
        .sortedBy { it.second }
}
