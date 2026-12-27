package com.wangzan101.ultronpro.cap.phone.a11y

import com.wangzan101.ultronpro.device.SystemPackages
import com.wangzan101.ultronpro.diag.UltronProLog
import android.accounts.AccountManager
import android.content.ComponentName
import android.content.Intent
import android.content.pm.ActivityInfo
import android.graphics.Rect
import android.os.Bundle
import android.os.SystemClock
import android.util.Log
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityWindowInfo
import com.wangzan101.ultronpro.core.screen.uistate.LaunchChoice
import com.wangzan101.ultronpro.core.screen.uistate.LaunchChooser
import com.wangzan101.ultronpro.core.screen.uistate.OpenedElsewhere
import com.wangzan101.ultronpro.cap.phone.shell.MainScreenWatch
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Comprehensive handling of "Apps opened on the user's home screen": tracking tasks that pop up on the main screen before and after the action, moving apps opened on the main screen back to the ULTRON-PRO screen,
 * Or wait for users to finish selecting or manually handling on the home screen. Fields and methods sharing [AndroidScreen] are accessed by reference after [[screen].
 */
internal class ScreenSpill(private val screen: AndroidScreen) {

    /** Tracking of a single action: [since] At the moment it starts, [topBefore] the task at the top of the main screen, [agentTopBefore] the task at the top of the ULTRON-PRO screen,
     * [userActiveBefore] The user has just made a move on the home screen before the action begins. */
    internal class Watch(val since: Long, val topBefore: Int, val agentTopBefore: Int, val userActiveBefore: Boolean)

    /** Apps restored and options recognized (when the system asks which one to open). */
    internal class Spill(val opened: OpenedElsewhere, val chooser: LaunchChoice?)

    /** Tracking the most recent move; Cleared [AndroidScreen.SPILL_WINDOW_MS] after passing. */
    @Volatile internal var watch: Watch? = null

    /** Record the record of a sentence to a certain point: the same count is not judged twice. */
    @Volatile internal var consumed = 0L

    /** Tasks moved back from the user's home screen back to the ULTRON-PRO screen, and those opened from inside: those at the top count as the target app's opening, not as being cut off. */
    internal val adopted: MutableSet<Int> = java.util.concurrent.ConcurrentHashMap.newKeySet()

    internal val _userPick = MutableStateFlow<AndroidScreen.UserPick?>(null)
    /** Waiting for users to select on the home screen; The task stops accordingly, and the user is asked to select a capsule. */
    internal val userPick: StateFlow<AndroidScreen.UserPick?> = _userPick.asStateFlow()

    /** After the user finishes their tasks, they need to inform the model and report it to the next screen reading or action. */
    @Volatile internal var pendingReport: Spill? = null

    /** The moment the user clicks on the home screen and the package (only recorded in the short segment before and after the action). */
    internal val userTaps = java.util.concurrent.ConcurrentLinkedDeque<MainScreenSpill.Tap>()

    /** Count the interaction on the home screen at the start of the last action; If the count changes between two actions, it means the user has used their hands on the home screen (taps before the action cannot be obtained at the time point). */
    @Volatile internal var lastInteractions = -1L
    internal val spillScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    @Volatile internal var tapWatch: Job? = null
    @Volatile internal var tapWatchUntil = 0L

    /** Navigation evidence of users returning to the home screen desktop; Desktop apps parse by pressing HOME, so they don't get locked down. */
    internal val homeApps: Set<String> by lazy {
        val home = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        runCatching { screen.a11y.packageManager.queryIntentActivities(home, 0).map { it.activityInfo.packageName } }.getOrDefault(emptyList()).toSet()
    }

    /** Not counting the main screen itself, the ULTRON-PRO itself, and the desktop app. */
    internal val notSpills: Set<String> by lazy { homeApps + screen.a11y.packageName }

    /** Users open the app's system entry points themselves: desktop, system interface (notification bar, recent tasks). */
    internal val launchSurfaces: Set<String> by lazy { homeApps + SystemPackages.SYSTEM_UI }

    /** Is the last system startup opened by the user from the system entry [pkg]([MainScreenSpill.userLaunched]); If you can't read it, it's not a good idea. */
    internal fun userLaunched(pkg: String): Boolean {
        val dump = runCatching { screen.shell.runCommand("dumpsys activity starter").getString("output") }.getOrNull() ?: return false
        return MainScreenSpill.userLaunched(pkg, MainScreenSpill.lastStart(dump), launchSurfaces)
    }

    /** Before the action: Please have the built-in assistant focus on the main screen and note the task at the top of the two screens at this moment; Null (no stare) when there is no screen, takeover, or the assistant is not supported. */
    internal fun armSpillWatch(): Watch? {
        if (!screen.hasDisplay || screen.handedOver()) return null
        val count = ScreenAccessibility.mainInteractionCount()
        val userActiveBefore = MainScreenSpill.userActive(false, lastInteractions, count)
        lastInteractions = count
        val since = SystemClock.uptimeMillis()
        watchUserTaps(since + AndroidScreen.SPILL_WINDOW_MS)
        val top = runCatching { screen.shell.watchMainScreen(AndroidScreen.SPILL_WINDOW_MS.toInt()) }.getOrNull() ?: return null
        val agentTop = runCatching { screen.shell.topTaskId(screen.displayId) }.getOrDefault(-1)
        return Watch(since, top, agentTop, userActiveBefore).also { watch = it }
    }

    /** During tracking, note the user's taps on the main screen (ULTRON-PRO's own floating layer does not count); Stop when it's due. */
    internal fun watchUserTaps(until: Long) {
        tapWatchUntil = maxOf(tapWatchUntil, until)
        if (tapWatch?.isActive == true) return
        tapWatch = spillScope.launch(start = CoroutineStart.UNDISPATCHED) {
            val collecting = launch(start = CoroutineStart.UNDISPATCHED) {
                screen.a11y.eventsFor(Display.DEFAULT_DISPLAY).collect { e ->
                    val systemTouch = e.eventType == AccessibilityEvent.TYPE_TOUCH_INTERACTION_START
                    if (MainScreenSpill.isUserTap(e.eventType) &&
                        // The ULTRON-PRO float controls are not clicked by the user opening another app; System touch events do not have this package name ambiguity
                        (systemTouch || e.packageName?.toString() != screen.a11y.packageName)
                    ) {
                        // System touch events with actual occurrence times; Notification bars, desktops, and other non-sending controls that do not click event entries should also be omitted
                        val at = if (systemTouch) e.eventTime else SystemClock.uptimeMillis()
                        userTaps.addLast(MainScreenSpill.Tap(at, e.packageName?.toString()))
                        while (userTaps.size > AndroidScreen.MAX_USER_TAPS) userTaps.pollFirst()
                    }
                }
            }
            while (true) {
                val left = tapWatchUntil - SystemClock.uptimeMillis()
                if (left <= 0) break
                delay(left)
            }
            collecting.cancel()
        }
    }

    /**
     * After the action: Ask the built-in assistant which task will appear on the home screen after this action starts. Press [MainScreenSpill] to judge; Turn it on to the main screen and move back to the ULTRON-PRO screen,
     * Apps opened in the user's current app only report but never move. Not null.
     */
    internal suspend fun takeSpill(w: Watch?, userActiveBefore: Boolean = w?.userActiveBefore == true): Spill? {
        if (w == null || screen.handedOver()) return null
        val b = runCatching { screen.shell.mainArrivals(maxOf(w.since, consumed + 1)) }.getOrNull() ?: return null
        val arrivals = parseArrivals(b)
        arrivals.maxOfOrNull { it.at }?.let { consumed = maxOf(consumed, it) }
        var last: Spill? = null
        for (v in MainScreenSpill.decide(arrivals, w.since, AndroidScreen.SPILL_WINDOW_MS, w.topBefore, notSpills, userTaps.toList(), homeApps, userActiveBefore)) {
            val a = v.arrival
            val pkg = a.packageName ?: continue
            // Users open the desktop or notification bar from this action, and neither move nor report it
            if (v is MainScreenSpill.PullBack && userLaunched(pkg)) {
                Log.i(AndroidScreen.TAG, "task ${a.taskId} ($pkg) was opened by the user from a launch surface; leaving it on the main screen")
                continue
            }
            // On the screen that is not viewed from the app's access boundary on the user's home screen: the disabled screen is neither moved nor read
            screen.appAccess.current().denial(pkg)?.let { throw it }
            last = when (v) {
                // When the system asks which one to open, first press the selection box to process; Pop-ups (such as login verification and account confirmation) that users need to handle manually remain on the main screen and are not moved to the ULTRON-PRO screen
                is MainScreenSpill.PullBack -> leaveForUser(a, pkg, w) ?: leavePopup(a, pkg) ?: pullBack(a, pkg) ?: last
                is MainScreenSpill.InUse -> Spill(OpenedElsewhere(pkg, screen.appLabel(pkg), pulledBack = false, inProfile = inProfileOf(pkg, a.userId)), null)
            }
        }
        if (last != null) Log.i(AndroidScreen.TAG, "opened on the main screen after an action: ${last.opened}")
        return last
    }

    /**
     * Ask again when the tail of the previous action hasn't expired (that move was only activated after a while); If it expires, just clear it out.
     * After users select and process on the home screen, let's start with this one.
     */
    internal suspend fun lateSpill(): Spill? {
        pendingReport?.let { pendingReport = null; return it }
        val w = watch ?: return null
        // If the user moves the main screen again between the end of an action and the next screen read/action, you cannot use the pre-action frozen userActiveBefore=false to pull away the app just opened;
        // Here, we don't push lastInteractions to avoid losing the judgment of the next action by armSpillWatch.
        val userActive = MainScreenSpill.userActive(w.userActiveBefore, lastInteractions, ScreenAccessibility.mainInteractionCount())
        val spill = takeSpill(w, userActive)
        if (SystemClock.uptimeMillis() > w.since + AndroidScreen.SPILL_WINDOW_MS) watch = null
        return spill
    }

    /**
     * Pop-ups appearing on the main screen are ones that users must handle manually (such as login verification, account confirmation, payment confirmation), which remain on the user's screen.
     * Criteria: The system account login service page (a package with an account authenticator registered but no desktop icon) has a top-level window that is not full-screen (dialogs, pop-up at the bottom), has a password box inside the window, or the page itself does not enter recent tasks (excludeFromRecents).
     * When these windows are moved to the ULTRON-PRO screen, they disappear from view, and users cannot tap to confirm on the home screen. Not null.
     * noHistory doesn't count: Many apps have splash screens with it, and when you count it in, it treats regular apps as pop-ups.
     */
    internal suspend fun leavePopup(a: MainScreenSpill.Arrival, pkg: String): Spill? =
        if (needsUserWindow(a, pkg)) popup(a, pkg) else null

    /** Is the top-level window for this task on the main screen a popup that the user must handle manually? (See [leavePopup]). Wait up to two more [AndroidScreen.POPUP_SETTLE_MS]. */
    internal suspend fun needsUserWindow(a: MainScreenSpill.Arrival, pkg: String): Boolean {
        if (isAuthenticatorUi(pkg)) return true
        val activity = a.topActivity?.let {
            runCatching { screen.a11y.packageManager.getActivityInfo(ComponentName(pkg, it), 0) }.getOrNull()
        }
        if (activity != null && activity.flags and ActivityInfo.FLAG_EXCLUDE_FROM_RECENTS != 0) return true
        val metrics = screen.a11y.resources.displayMetrics
        // The window that just popped up might still be in the opening animation (smaller than the full screen). Wait until it stops and watch again, so you don't mistake a regular app for a pop-up
        var window = topWindowOf(pkg)
        if (window == null) {
            delay(AndroidScreen.POPUP_SETTLE_MS)
            window = topWindowOf(pkg) ?: return false
        }
        if (isNarrow(window, metrics)) {
            delay(AndroidScreen.POPUP_SETTLE_MS)
            val settled = topWindowOf(pkg) ?: return false
            if (isNarrow(settled, metrics)) return true
            window = settled
        }
        return ScreenReader.read(listOf(window), metrics.widthPixels, metrics.heightPixels).passwordField
    }

    internal fun topWindowOf(pkg: String): AccessibilityWindowInfo? =
        ScreenReader.contentWindows(screen.a11y.windowsOn(Display.DEFAULT_DISPLAY)).firstOrNull { it.root?.packageName?.toString() == pkg }

    /**
     * Is this package a system account login service: it registers an account authenticator (AccountManager.authenticatorTypes, platform data) but does not have a desktop icon
     * (No LAUNCHER entry). These packages don't have their own homepage; the only ones that appear on the main screen are account addition, login, verification, and verification codes—it's the user's responsibility itself.
     * The entire screen and no password box cannot be moved onto the ULTRON-PRO screen. Authenticator packages with desktop icons (such as chat apps syncing contacts, email apps, etc.) are not counted,
     * Their conversations, sharing, and letter pages were moved back as usual. Authenticator table reads every time: The newly installed authenticator can recognize this step, but only performs this step when a page appears on the main screen.
     */
    internal fun isAuthenticatorUi(pkg: String): Boolean {
        val authenticators = runCatching { AccountManager.get(screen.a11y).authenticatorTypes.mapNotNull { it.packageName }.toSet() }
            .getOrDefault(emptySet())
        if (pkg !in authenticators) return false
        // Packages with desktop icons are definitely visible to ULTRON-PRO (I checked the LAUNCHER in the list); If you can't find it, then it's considered none
        val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setPackage(pkg)
        val hasLauncher = runCatching { screen.a11y.packageManager.queryIntentActivities(launcher, 0).isNotEmpty() }.getOrDefault(true)
        return MainScreenSpill.authenticatorUi(pkg, authenticators, hasLauncher)
    }

    /** Windows don't cover the entire screen: dialog boxes, bottom pop-up layers, floating windows, and so on. */
    internal fun isNarrow(window: AccessibilityWindowInfo, metrics: android.util.DisplayMetrics): Boolean {
        val bounds = Rect()
        window.getBoundsInScreen(bounds)
        return bounds.width() < metrics.widthPixels * AndroidScreen.FULL_SCREEN_SHARE || bounds.height() < metrics.heightPixels * AndroidScreen.FULL_SCREEN_SHARE
    }

    internal suspend fun popup(a: MainScreenSpill.Arrival, pkg: String): Spill =
        Spill(OpenedElsewhere(pkg, screen.appLabel(pkg), pulledBack = false, inProfile = inProfileOf(pkg, a.userId), needsUser = true), null)

    /**
     * On the main screen, the system asks "Which one to open with?" (system selector, or options in the system package window matching two copies of the app;
     * The selection boxes for each system may not be the same as in the original): don't move, just let users choose on their own screen, note down tasks, and wait. Not null.
     */
    internal suspend fun leaveForUser(a: MainScreenSpill.Arrival, pkg: String, w: Watch): Spill? {
        val system = screen.isSystemPackage(pkg)
        val choice = if (system) mainChooser(pkg) else null
        if (MainScreenSpill.handling(system, pkg in screen.systemPickers, choice != null) != MainScreenSpill.Handling.LeaveForUser) return null
        val app = choice?.options?.firstOrNull()?.label ?: screen.appLabel(pkg)
        _userPick.value = AndroidScreen.UserPick(a.taskId, pkg, app, w.topBefore, w.agentTopBefore, a.at)
        return Spill(OpenedElsewhere(pkg, app, pulledBack = false, picker = true), choice)
    }

    /** Move tasks that were open on the main screen to the ULTRON-PRO screen (just move them, don't reopen them), and wait for them to move to the top; Cannot move to null. */
    internal suspend fun pullBack(a: MainScreenSpill.Arrival, pkg: String, byUser: Boolean = false): Spill? {
        if (!runCatching { screen.shell.moveTask(a.taskId, screen.displayId) }.getOrDefault(false)) {
            UltronProLog.w(AndroidScreen.TAG, "could not move task ${a.taskId} ($pkg) from the main screen")
            return null
        }
        adopted += a.taskId
        // You don't know which app will be opened in advance: move it back and then occupy it; If you can't get it, you won't withdraw
        if (screen.checkOtherTasks) screen.reserve(pkg)
        val deadline = SystemClock.uptimeMillis() + AndroidScreen.LAUNCH_WAIT_MS
        while (runCatching { screen.shell.topTaskId(screen.displayId) }.getOrDefault(-1) != a.taskId && SystemClock.uptimeMillis() < deadline) delay(AndroidScreen.POLL_MS)
        screen.waitStable(AndroidScreen.SETTLE_CAP_MS)
        val profile = if (screen.isSystemPackage(pkg)) null else inProfileOf(pkg, a.userId)
        return Spill(OpenedElsewhere(pkg, screen.appLabel(pkg), pulledBack = true, inProfile = profile, byUser = byUser), null)
    }

    /**
     * Is the system package window on the main screen asking which one to open? If you don't know which app it is asking for beforehand, just use the name of the app with two installed copies to check the options in the window
     * (Installing two copies of the same app is exactly the kind of question you might ask); Read only this system window; if not matched, it is null.
     */
    internal suspend fun mainChooser(pkg: String): LaunchChoice? {
        val w = ScreenReader.contentWindows(screen.a11y.windowsOn(Display.DEFAULT_DISPLAY)).firstOrNull { it.root?.packageName?.toString() == pkg } ?: return null
        val elements = ScreenReader.read(listOf(w), screen.display.width, screen.display.height).entries.map { it.element }
        for ((app, names) in screen.otherProfiles()) {
            val label = screen.appLabel(app) ?: continue
            LaunchChooser.options(label, elements, names)?.let { return LaunchChoice(pkg, it) }
        }
        return null
    }

    /**
     * The task precedes the next screen change: wait until the user finishes selecting on the home screen (keep staring at the screen before choosing). After selecting, open the regular page on the home screen and switch back to the ULTRON-PRO screen
     * (Just move, opening it still shows the original app); Items that require users to handle it personally (such as entering a password, which cannot be read by the window, such as payment or fingerprint) remain on the home screen and return [AndroidScreen.PickResult.NeedsUser];
     * Counting those on the ULTRON-PRO screen; If users close their questions, just tell them honestly. Not null when waiting.
     */
    suspend fun awaitUserPick(): AndroidScreen.PickResult? = withContext(Dispatchers.IO) {
        val p = _userPick.value ?: return@withContext null
        try {
            while (runCatching { screen.shell.displayOfTask(p.taskId) }.getOrDefault(-1) == Display.DEFAULT_DISPLAY) {
                runCatching { screen.shell.watchMainScreen(AndroidScreen.SPILL_WINDOW_MS.toInt()) }
                delay(AndroidScreen.PICK_POLL_MS)
            }
            val gone = SystemClock.uptimeMillis()
            runCatching { screen.shell.watchMainScreen(AndroidScreen.SPILL_WINDOW_MS.toInt()) }
            val deadline = gone + AndroidScreen.PICK_WAIT_MS
            while (true) {
                val arrivals = runCatching { screen.shell.mainArrivals(p.since) }.getOrNull()?.let(::parseArrivals).orEmpty()
                val opened = MainScreenSpill.picked(arrivals, p.taskId, gone, AndroidScreen.PICK_SLACK_MS, AndroidScreen.PICK_WAIT_MS, p.topBefore, notSpills, homeApps)
                arrivals.maxOfOrNull { it.at }?.let { consumed = maxOf(consumed, it) }
                if (opened != null) {
                    val pkg = opened.packageName!!
                    if (needsUser(pkg) || needsUserWindow(opened, pkg)) {
                        return@withContext AndroidScreen.PickResult.NeedsUser(opened.taskId, pkg, screen.appLabel(pkg) ?: p.app, opened.userId)
                    }
                    pendingReport = pullBack(opened, pkg)
                    return@withContext AndroidScreen.PickResult.Settled
                }
                // The selected app is open on the ULTRON-PRO screen (opened from that side)
                val top = runCatching { screen.shell.topTaskId(screen.displayId) }.getOrDefault(-1)
                if (top >= 0 && top != p.agentTop && top !in adopted) {
                    adopted += top
                    screen.waitStable(AndroidScreen.SETTLE_CAP_MS)
                    val pkg = runCatching { screen.shell.packageOfTask(top) }.getOrNull() ?: p.packageName
                    val profile = inProfileOf(pkg, runCatching { screen.shell.userOfTask(top) }.getOrDefault(-1))
                    pendingReport = Spill(OpenedElsewhere(pkg, screen.appLabel(pkg), pulledBack = true, inProfile = profile), null)
                    return@withContext AndroidScreen.PickResult.Settled
                }
                if (SystemClock.uptimeMillis() >= deadline) break
                delay(AndroidScreen.POLL_MS)
            }
            pendingReport = Spill(OpenedElsewhere(p.packageName, p.app, pulledBack = false, picker = true, closed = true), null)
            AndroidScreen.PickResult.Settled
        } finally {
            _userPick.value = null
        }
    }

    /** After the user finished handling ([AndroidScreen.PickResult.NeedsUser]), click continue: it still stays on the main screen, so move back to the ULTRON-PRO screen and continue. If it's already off, just say it honestly. */
    suspend fun afterUserStep(r: AndroidScreen.PickResult.NeedsUser) = withContext(Dispatchers.IO) {
        val still = runCatching { screen.shell.displayOfTask(r.taskId) }.getOrDefault(-1) == Display.DEFAULT_DISPLAY
        val moved = if (still) pullBack(MainScreenSpill.Arrival(r.taskId, r.packageName, r.userId, 0, Display.DEFAULT_DISPLAY, false, true, Display.DEFAULT_DISPLAY), r.packageName, byUser = true) else null
        pendingReport = moved ?: Spill(OpenedElsewhere(r.packageName, r.app, pulledBack = false, byUser = true), null)
    }

    /**
     * The app window on the main screen must be handled by the user themselves: if there is a password box, or if something cannot be read from the tree and the main screen is screenshotted, the system will report the screenshot window (screenshots will not be saved and will be discarded immediately).
     * Just check if there's something, not what is written inside.
     */
    internal suspend fun needsUser(pkg: String): Boolean {
        // What is read is the window on the user's home screen; the app access boundary is not visible: disabled windows are not read
        screen.appAccess.current().denial(pkg)?.let { throw it }
        // The window that just appears takes a while to read: if you can read the content (or see the password box), you can make a conclusion; if you still can't read it within the time limit, then check if it's screenshot protection
        val deadline = SystemClock.uptimeMillis() + AndroidScreen.PICK_READ_MS
        while (true) {
            val mine = ScreenReader.contentWindows(screen.a11y.windowsOn(Display.DEFAULT_DISPLAY)).filter { it.root?.packageName?.toString() == pkg }
            val r = mine.takeIf { it.isNotEmpty() }?.let { ScreenReader.read(it, screen.display.width, screen.display.height) }
            val readable = r?.entries?.any { it.element.meaningful } == true
            if (r?.passwordField == true || readable) return MainScreenSpill.needsUser(r?.passwordField == true, readable, secureWindow = false)
            if (SystemClock.uptimeMillis() >= deadline) {
                val shot = runCatching { screen.a11y.takeMainScreenshot() }.getOrNull()
                (shot as? ScreenAccessibility.MainShot.Ok)?.bitmap?.recycle()
                return MainScreenSpill.needsUser(passwordField = false, readable = false, secureWindow = shot is ScreenAccessibility.MainShot.Secure)
            }
            delay(AndroidScreen.POLL_MS * 2)
        }
    }

    /**
     * Before the action, the top of the ULTRON-PRO screen is the task that has been moved back (or opened from it); after the action, the top task switches to another task:
     * This one is also opened on that road, so count them together. The app with two copies of the app reported which one it opened.
     */
    internal suspend fun adoptFromAdopted(w: Watch?): String? {
        if (w == null || w.agentTopBefore !in adopted) return null
        val top = runCatching { screen.shell.topTaskId(screen.displayId) }.getOrDefault(-1)
        if (top < 0 || top == w.agentTopBefore || top in adopted || top == screen._target.value?.taskId) return null
        adopted += top
        val pkg = runCatching { screen.shell.packageOfTask(top) }.getOrNull() ?: return null
        return inProfileOf(pkg, runCatching { screen.shell.userOfTask(top) }.getOrDefault(-1))
    }

    /** Which one does the app open for two installs: the one used by the same user as ULTRON-PRO; Only one copy is loaded or not clearly null. */
    internal suspend fun inProfileOf(pkg: String, userId: Int): String? {
        if (userId < 0 || pkg !in screen.otherProfiles()) return null
        return if (userId == AndroidScreen.myUser) OpenedElsewhere.MAIN_PROFILE else OpenedElsewhere.OTHER_PROFILE
    }

    internal fun parseArrivals(b: Bundle): List<MainScreenSpill.Arrival> {
        val tasks = b.getIntArray(MainScreenWatch.KEY_TASK) ?: return emptyList()
        val packages = b.getStringArray(MainScreenWatch.KEY_PACKAGE)
        val users = b.getIntArray(MainScreenWatch.KEY_USER)
        val at = b.getLongArray(MainScreenWatch.KEY_AT)
        val from = b.getIntArray(MainScreenWatch.KEY_FROM)
        val same = b.getBooleanArray(MainScreenWatch.KEY_SAME_TASK)
        val standard = b.getBooleanArray(MainScreenWatch.KEY_STANDARD)
        val activity = b.getStringArray(MainScreenWatch.KEY_ACTIVITY)
        val now = b.getIntArray(MainScreenWatch.KEY_NOW)
        if (packages == null || users == null || at == null || from == null || same == null || standard == null || now == null) return emptyList()
        return tasks.indices.map { i ->
            MainScreenSpill.Arrival(tasks[i], packages[i], users[i], at[i], from[i], same[i], standard[i], now[i], activity?.getOrNull(i))
        }
    }

    internal fun hintLateSpill(o: OpenedElsewhere): String {
        val name = "${o.app ?: o.packageName} (${o.packageName})"
        val copy = when (o.inProfile) {
            OpenedElsewhere.OTHER_PROFILE -> " It is the other copy of the app (clone or other profile): if the user did not ask for that copy, go back and pick the other option."
            OpenedElsewhere.MAIN_PROFILE -> " It is the main copy of the app."
            else -> ""
        }
        return when {
            o.closed -> "The user closed the system's question on their screen without picking, so nothing was opened. Decide what to do next; do not simply repeat the action."
            o.byUser && !o.pulledBack -> "$name needed the user; they handled it on their own screen and tapped continue, and it has closed. Observe before acting."
            o.byUser -> "$name needed the user; they handled it on their own screen and tapped continue. It is now in front on ULTRON-PRO's screen. Observe before acting."
            o.needsUser && o.onUserScreen -> "It was $name: a popup on the user's screen that needs them (a sign-in, verification or confirmation step). " +
                "It was left there on purpose; do not repeat the action. Call hand_to_user so they can finish it, then observe before acting."
            o.pulledBack -> "It was $name, now in front on ULTRON-PRO's screen.$copy Observe before acting."
            else -> "It was $name, which the user is using on their own screen, so it was left there. " +
                "Do not repeat the previous action: call hand_to_user with reason other so the user can do that step there, or wait and try again later."
        }
    }
}
