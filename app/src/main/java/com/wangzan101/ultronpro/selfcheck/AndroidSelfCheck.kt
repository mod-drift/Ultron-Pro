package com.wangzan101.ultronpro.selfcheck

import android.app.ActivityManager
import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ApplicationInfo
import android.graphics.Bitmap
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.util.DisplayMetrics
import android.view.Display
import androidx.core.content.ContextCompat
import androidx.webkit.WebViewAssetLoader
import androidx.webkit.WebViewCompat
import com.wangzan101.ultronpro.BuildConfig
import com.wangzan101.ultronpro.R
import com.wangzan101.ultronpro.i18n.AppLanguage
import com.wangzan101.ultronpro.i18n.tr
import com.wangzan101.ultronpro.cap.phone.PhoneServices
import com.wangzan101.ultronpro.cap.phone.a11y.AndroidScreen
import com.wangzan101.ultronpro.cap.phone.a11y.ScreenAccessibility
import com.wangzan101.ultronpro.cap.phone.a11y.SystemPickers
import com.wangzan101.ultronpro.cap.phone.display.AgentDisplay
import com.wangzan101.ultronpro.cap.phone.display.FrameMath
import com.wangzan101.ultronpro.cap.phone.display.LazyAgentDisplay
import com.wangzan101.ultronpro.cap.phone.setup.DeveloperSettings
import com.wangzan101.ultronpro.cap.phone.shell.ShellBinding
import com.wangzan101.ultronpro.cap.phone.shell.ShellService
import com.wangzan101.ultronpro.cap.sandbox.AndroidSandbox
import com.wangzan101.ultronpro.cap.sandbox.SandboxState
import com.wangzan101.ultronpro.cap.web.WebHost
import com.wangzan101.ultronpro.cap.web.WebScreen
import com.wangzan101.ultronpro.cap.web.WebTabPool
import com.wangzan101.ultronpro.core.cap.sandbox.CommandResult
import com.wangzan101.ultronpro.device.MainScreen
import com.wangzan101.ultronpro.core.cap.sandbox.SandboxStatus
import com.wangzan101.ultronpro.core.selfcheck.Advice
import com.wangzan101.ultronpro.core.selfcheck.CheckOutcome
import com.wangzan101.ultronpro.core.selfcheck.CheckStatus
import com.wangzan101.ultronpro.core.selfcheck.DeviceFacts
import com.wangzan101.ultronpro.core.selfcheck.SelfCheck
import com.wangzan101.ultronpro.core.selfcheck.SelfCheckDiagnostics
import com.wangzan101.ultronpro.core.selfcheck.SelfCheckPort
import com.wangzan101.ultronpro.core.device.shell.BuiltinShellStatus
import com.wangzan101.ultronpro.core.device.shell.KeyInjection
import com.wangzan101.ultronpro.core.device.shell.PhoneSetupFlow
import com.wangzan101.ultronpro.core.screen.uistate.ActionResult
import com.wangzan101.ultronpro.core.screen.uistate.ScreenSnapshot
import com.wangzan101.ultronpro.core.screen.uistate.UiElement
import com.wangzan101.ultronpro.core.screen.uistate.UiTreeNode
import com.wangzan101.ultronpro.settings.AccessibilityState
import com.wangzan101.ultronpro.settings.SystemStatus
import com.wangzan101.ultronpro.shell.IUltronProShell
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** For devices without a security lock, even if the sliding lock screen is displayed, isDeviceLocked remains false. */
internal fun screenOffReady(screenOn: Boolean, secure: Boolean, deviceLocked: Boolean): Boolean =
    !screenOn && (!secure || deviceLocked)

/**
 * Android implementation of compatibility self-check. The same set for running tasks on the phone: the assistant connection shared in the process ([PhoneServices.sharedShell]),
 * [AgentDisplay] Screen creation, [[AndroidScreen] Open page, read screen, tap, type, scroll, return; Webpages run through the built-in browser [WebScreen];
 * Sandbox Walk [AndroidSandbox]. Only touch ULTRON-PRO's own self-test page and system settings (only open, do not click), do not change settings, do not connect to the internet.
 * The facts in the report only state and numbers, not the package names, accounts, or user content of other apps.
 * [status] is the current system status on the interface (accessibility, notifications, built-in assistant).
 */
class AndroidSelfCheck(context: Context, private val status: () -> SystemStatus) : SelfCheckPort {
    private val app = context.applicationContext
    private val phone = PhoneServices.of(app)

    @Volatile private var connection: ShellBinding? = null
    @Volatile private var shell: IUltronProShell? = null
    @Volatile private var display: AgentDisplay? = null
    @Volatile private var screen: AndroidScreen? = null
    @Volatile private var web: Web? = null

    /** The top task on the main screen at the start; After that, check each node again and note down any changes you have. */
    private var mainBefore: Int? = null
    private val mainChanged = mutableListOf<String>()
    /** Virtual screens do not have their own focus: the home screen passively reports partial support according to known limits. */
    @Volatile private var focusShared = false

    private class Web(val host: WebHost, val pool: WebTabPool, val screen: WebScreen) {
        fun close() {
            runCatching { pool.closeAll(TASK) }
            runCatching { pool.close() }
            runCatching { host.close() }
        }
    }

    override suspend fun facts(): DeviceFacts = withContext(Dispatchers.IO) {
        val mem = ActivityManager.MemoryInfo().also { app.getSystemService(ActivityManager::class.java).getMemoryInfo(it) }
        val m = metrics()
        val st = status()
        val devPageMissing = DeveloperSettings.developerOptionsPageMissing(app.packageManager)
        val wirelessMissing = DeveloperSettings.wirelessDebuggingMissing(app.contentResolver)
        val d = com.wangzan101.ultronpro.device.DeviceProfiles.identity
        DeviceFacts(
            d.manufacturer, d.model, d.androidRelease, d.sdk, d.abis,
            mem.totalMem, m.widthPixels, m.heightPixels,
            wirelessDebugging = !wirelessMissing,
            appVersion = BuildConfig.VERSION_NAME, appBuild = BuildConfig.GIT_HASH,
            developerOptionsPage = !devPageMissing,
            phoneControlUnavailable = PhoneSetupFlow.unavailable(devPageMissing, wirelessMissing, st.builtinShell, st.helperRestart),
            rom = com.wangzan101.ultronpro.device.DeviceProfiles.current.rom,
        )
    }

    override suspend fun check(check: SelfCheck): CheckOutcome = when (check) {
        SelfCheck.DEVICE -> error("judged from facts()")
        SelfCheck.PERMISSIONS -> permissions()
        SelfCheck.HELPER -> helper()
        SelfCheck.VIRTUAL_DISPLAY -> virtualDisplay()
        SelfCheck.APP_LAUNCH -> appLaunch()
        SelfCheck.SCREEN_READING -> screenReading()
        SelfCheck.ACTIONS -> actions()
        SelfCheck.STAYS_ALIVE -> staysAlive()
        SelfCheck.MAIN_SCREEN -> mainScreen()
        SelfCheck.BROWSER -> browser()
        SelfCheck.SANDBOX -> sandbox()
        SelfCheck.APP_COPIES -> appCopies()
    }

    // ---------- Screen Off Self-Test (Manual Diagnosis) ----------

    /**
     * Manual diagnosis: After the main screen turns off (and locks the security lock is set), can the task set (built-in assistant, virtual screen, system settings, tree reading, screenshot, tapping) still work?
     * Using a real port but holding a PARTIAL wake-up key: no home screen activated, no task unlocked. After the monitor is on, the main screen lights up, the user returns to their phone,
     * If a mission starts, this self-check will be voided, and you will truthfully report 'interrupted.' Each segment of results is submitted to the interface via [report].
     */
    internal suspend fun checkScreenOff(taskBusy: () -> Boolean, report: (Int, CheckOutcome) -> Unit) {
        val displays = app.getSystemService(DisplayManager::class.java)
        val power = app.getSystemService(PowerManager::class.java)
        val keyguard = app.getSystemService(KeyguardManager::class.java)
        val mainScreen = MainScreen(app)
        val secure = keyguard.isDeviceSecure
        fun readyForCheck() = screenOffReady(mainScreen.on, secure, keyguard.isDeviceLocked)
        val armed = AtomicBoolean()
        val invalidated = AtomicBoolean()
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                // Creating a new virtual screen will also send a global SCREEN_ON. Judging by the actual state of the main screen, if the user has returned, the system will always be interrupted.
                if (armed.get() && (intent.action == Intent.ACTION_USER_PRESENT || !readyForCheck())) invalidated.set(true)
            }
        }
        val listener = object : DisplayManager.DisplayListener {
            override fun onDisplayAdded(displayId: Int) = Unit
            override fun onDisplayRemoved(displayId: Int) = Unit
            override fun onDisplayChanged(displayId: Int) {
                if (displayId == Display.DEFAULT_DISPLAY && armed.get() && !readyForCheck()) invalidated.set(true)
            }
        }
        val lock = power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "ULTRON-PRO:ScreenOffSelfCheck")
        fun valid() = !invalidated.get() && !taskBusy() && readyForCheck()
        val waitStage = if (secure) R.string.selfcheck_screen_off_lock else R.string.selfcheck_screen_off_no_lock
        val finalStage = R.string.selfcheck_screen_off_start
        var stage = waitStage
        var registeredReceiver = false
        var registeredListener = false
        var completed = false
        var firstProblem: Pair<Int, CheckOutcome>? = null
        fun reportStep(label: Int, outcome: CheckOutcome) {
            if (outcome.status != CheckStatus.Pass && firstProblem == null) firstProblem = label to outcome
            report(label, outcome)
        }
        try {
            ContextCompat.registerReceiver(app, receiver, IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_ON)
                addAction(Intent.ACTION_USER_PRESENT)
            }, ContextCompat.RECEIVER_NOT_EXPORTED)
            registeredReceiver = true
            displays.registerDisplayListener(listener, Handler(Looper.getMainLooper()))
            registeredListener = true
            lock.acquire(SCREEN_OFF_WAKE_LOCK_MS)
            // When the user presses the power button to turn off the screen, even if a security lock is set, they still have to wait for it to lock; If there are quests during the process, they won't start
            val ready = withTimeoutOrNull(SCREEN_OFF_READY_MS) {
                while (!readyForCheck() && !taskBusy()) delay(POLL_MS)
                !taskBusy()
            }
            if (ready != true) {
                reportStep(stage, CheckOutcome.fail(
                    if (taskBusy()) tr(R.string.selfcheck_task_running) else tr(R.string.selfcheck_advice_timeout),
                    Advice.TimedOut,
                ))
                return
            }
            armed.set(true)
            reportStep(stage, CheckOutcome.pass(tr(R.string.selfcheck_status_pass)))
            val finished = withTimeoutOrNull(SCREEN_OFF_STAGES_MS) {
                completed = runScreenOffStages(::valid, { stage = it }, ::reportStep)
                true
            }
            if (finished != true && valid()) reportStep(stage, CheckOutcome.fail(tr(R.string.selfcheck_advice_timeout), Advice.TimedOut))
        } catch (e: CancellationException) {
            throw e
        } catch (_: ScreenOffInterrupted) {
            // Home screen status changed: After releasing the virtual screen at the end, all reported as "interrupted"
        } catch (e: Exception) {
            reportStep(stage, CheckOutcome.fail(e.javaClass.simpleName, Advice.Error))
        } finally {
            try {
                release()
                withContext(Dispatchers.Main.immediate) {
                    if (armed.get() && !valid()) {
                        report(finalStage, CheckOutcome.fail(tr(R.string.selfcheck_screen_off_interrupted), Advice.MainScreenChanged))
                    } else {
                        val problem = firstProblem
                        if (problem != null) {
                            val (label, outcome) = problem
                            report(finalStage, outcome.copy(detail = tr(label)))
                        } else if (completed) {
                            report(finalStage, CheckOutcome.pass(tr(R.string.selfcheck_status_pass)))
                        }
                    }
                }
            } finally {
                if (registeredListener) displays.unregisterDisplayListener(listener)
                if (registeredReceiver) app.unregisterReceiver(receiver)
                if (lock.isHeld) lock.release()
            }
        }
    }

    /** The home screen state changes and the running phase is interrupted; The actual "interrupted" report is only sent after the virtual screen is released. */
    private class ScreenOffInterrupted : Exception()

    /**
     * The steps for the screen off self-test follow the same sequence as the normal self-test: Built-in Assistant → Virtual Screen → Open System Settings → Read Tree and Screenshot → Tap Search.
     * Check the home screen status before and after each step, interrupting immediately if it changes; Any step is taken before stopping.
     */
    private suspend fun runScreenOffStages(
        valid: () -> Boolean,
        starting: (Int) -> Unit,
        report: (Int, CheckOutcome) -> Unit,
    ): Boolean {
        fun verifyLock() {
            if (!valid()) throw ScreenOffInterrupted()
        }
        suspend fun step(label: Int, work: suspend () -> CheckOutcome): Boolean {
            starting(label)
            verifyLock()
            val outcome = work()
            verifyLock()
            report(label, outcome)
            return outcome.status == CheckStatus.Pass
        }
        if (!step(R.string.selfcheck_check_helper, ::helper)) return false
        if (!step(R.string.selfcheck_check_display, ::virtualDisplay)) return false
        val sh = checkNotNull(shell)
        val d = checkNotNull(display)
        val settings = SystemPickers.settingsPackage(app.packageManager)
        var deviceScreen: AndroidScreen? = null
        // Open System Settings (open only, do not click): the main screen is off, and Settings should be opened on the newly created virtual screen
        if (!step(R.string.selfcheck_check_launch) {
            val a11y = ScreenAccessibility.instance.value
            if (a11y == null || settings == null) {
                return@step CheckOutcome.fail("Settings or accessibility unavailable", Advice.LaunchFailed)
            }
            val s = AndroidScreen(a11y, sh, LazyAgentDisplay(d.width, d.height) { d }.also { it.get() })
            screen = s
            deviceScreen = s
            verifyLock()
            // Open on the newly created virtual screen; Do not go to force-stop system settings
            val opened = s.openApp(settings, cold = false)
            if (opened is ActionResult.Ok && poll(PAGE_WAIT_MS) {
                    verifyLock()
                    topPackage(sh, d.displayId) == settings
                }) CheckOutcome.pass("Settings opened on the virtual display")
            else CheckOutcome.fail("Settings: ${reason(opened)}", Advice.LaunchFailed)
        }) return false
        val s = checkNotNull(deviceScreen)
        val pkg = checkNotNull(settings)
        val treeReadable = step(R.string.selfcheck_check_reading) {
            var readFailure = R.string.selfcheck_screen_off_no_app_window
            val readable = poll(PAGE_WAIT_MS) {
                verifyLock()
                val snapshot = s.peek()
                val settingsWindow = selfCheckWindowContent(snapshot, pkg)
                readFailure = when {
                    !snapshot.hasWindow -> R.string.selfcheck_screen_off_no_app_window
                    settingsWindow == null && snapshot.windows.any {
                        it.type == "application" && it.packageName == null
                    } -> R.string.selfcheck_screen_off_no_root
                    settingsWindow == null -> R.string.selfcheck_screen_off_no_settings_window
                    else -> R.string.selfcheck_screen_off_no_elements
                }
                settingsWindow?.elements?.isNotEmpty() == true
            }
            if (readable) CheckOutcome.pass(tr(R.string.selfcheck_screen_off_tree_readable))
            else CheckOutcome.fail(tr(readFailure), Advice.ReadFailed)
        }
        val frameReadable = step(R.string.selfcheck_screen_off_capture) {
            val frame = awaitFrame(d)
                ?: return@step CheckOutcome.fail(tr(R.string.selfcheck_screen_off_no_frame), Advice.BlankFrames)
            val black = try { FrameMath.isBlack(frame.width, frame.height, frame::getPixel) }
                finally { frame.recycle() }
            if (black) CheckOutcome.fail(tr(R.string.selfcheck_screen_off_black_frame), Advice.BlankFrames)
            else CheckOutcome.pass(tr(R.string.selfcheck_screen_off_frame_readable))
        }
        if (!treeReadable || !frameReadable) return false
        return step(R.string.selfcheck_check_actions) {
            val window = selfCheckWindowContent(s.snapshot(), pkg)
                ?: return@step CheckOutcome.fail("Settings window is no longer readable", Advice.ReadFailed)
            // vivo settings assign clicks to the outer container with the same name as the search box.
            val searchLabel = window.elements.firstOrNull {
                it.editable && !it.secret && it.resourceId == VIVO_SEARCH_EDIT && it.name.isNotBlank()
            }?.name
            val search = window.elements.firstOrNull { element ->
                element.clickable && !element.editable && !element.secret &&
                    (element.resourceId?.substringAfterLast('/') in SETTINGS_SEARCH_IDS ||
                        element.name in SETTINGS_SEARCH_LABELS || element.name == searchLabel)
            } ?: return@step CheckOutcome.partial("Settings search button not identified", Advice.ActionFailed)
            verifyLock()
            if (s.tapRef(search.ref, window.snapshotId) !is ActionResult.Ok) {
                return@step CheckOutcome.fail("Settings search tap failed", Advice.ActionFailed)
            }
            val changed = poll(PAGE_WAIT_MS) {
                verifyLock()
                val target = topPackage(sh, d.displayId)
                target != null && systemPackage(target) &&
                    selfCheckWindowContent(s.peek(), target)?.elements.orEmpty().any { element ->
                        settingsSearchActivated(window.elements, element)
                    }
            }
            if (changed) CheckOutcome.pass("Tapping Settings search opened a search field")
            else CheckOutcome.fail("Settings search did not open", Advice.ActionFailed)
        }
    }

    // ---------- 2 Permissions ----------

    private fun permissions(): CheckOutcome {
        val s = status()
        val battery = runCatching { app.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(app.packageName) }.getOrNull()
        val detail = "accessibility " + when (s.accessibility) {
            AccessibilityState.On -> "on (bound)"
            AccessibilityState.EnabledNotRunning -> "enabled, not bound"
            AccessibilityState.Off -> "off"
        } + ", notifications " + (if (s.notificationsAllowed) "allowed" else "blocked") +
            ", battery " + when (battery) { true -> "unrestricted"; false -> "restricted"; null -> "unreadable" } +
            // Barrier control didn't run, and the last automatic restart failed due to system setup failure: bring the system as the reason
            (phone.recovery.accessibilityRepair.last.value?.takeIf { s.accessibility != AccessibilityState.On && !it.restarted }?.error
                ?.let { ", auto restart failed: $it" }.orEmpty())
        return when {
            s.accessibility == AccessibilityState.Off -> CheckOutcome.fail(detail, Advice.TurnOnAccessibility)
            s.accessibility == AccessibilityState.EnabledNotRunning -> CheckOutcome.fail(detail, Advice.RestartAccessibility)
            !s.notificationsAllowed -> CheckOutcome.partial(detail, Advice.AllowNotifications)
            battery == false -> CheckOutcome.partial(detail, Advice.AllowBattery)
            else -> CheckOutcome.pass(detail)
        }
    }

    // ---------- 3 Built-in Assistant ----------

    private var helperUid = -1

    private suspend fun helper(): CheckOutcome {
        val st = status().builtinShell
        // If you haven't matched before, don't connect (when connecting, you'll be prompted to set it up); If matched, the watchdog might be raising it, just wait a moment
        if (st == BuiltinShellStatus.NotPaired && !phone.shellControl.paired) return CheckOutcome.fail("not set up ($st)", Advice.SetUpPhoneControl)
        val conn = connection ?: phone.sharedShell.acquire().also { connection = it }
        val sh = withTimeoutOrNull(HELPER_WAIT_MS) { conn.shell.filterNotNull().first() }
            ?: return CheckOutcome.fail("not running (${phone.shellControl.status.value})", Advice.SetUpPhoneControl)
        shell = sh
        return withContext(Dispatchers.IO) {
            val uid = sh.identity().getOrNull(0) ?: -1
            helperUid = uid
            val path = when {
                uid == ROOT_UID -> "root"
                phone.shellControl.paired -> "paired wireless debugging"
                else -> "started from a computer (USB)"
            }
            val who = when (uid) { SHELL_UID -> "shell"; ROOT_UID -> "root"; else -> "uid $uid" }
            val times = List(LATENCY_CALLS) {
                val t0 = SystemClock.elapsedRealtimeNanos()
                sh.identity()
                (SystemClock.elapsedRealtimeNanos() - t0) / 1_000
            }.sorted()
            mainBefore = mainTop(sh)
            CheckOutcome.pass("running as $who, $path, round trip ${format(times[times.size / 2] / 1000.0)} ms")
        }
    }

    // ---------- 4 Virtual Screen ----------

    private suspend fun virtualDisplay(): CheckOutcome {
        val sh = shell ?: return CheckOutcome.fail("no helper", Advice.SetUpPhoneControl)
        val m = metrics()
        // Don't interrupt during screen creation: always note what you've built and release it at the end
        val made = withContext(NonCancellable + Dispatchers.IO) {
            runCatching { AgentDisplay(sh, m.widthPixels, m.heightPixels, m.densityDpi, app.getSystemService(DisplayManager::class.java)) }.onSuccess { display = it }
        }
        val d = made.getOrElse {
            // The assistant is still uid 0 (root-starting assistant is downgraded to shell but failed, see HelperHandoff.mustDropRoot): When creating a virtual screen on Android, you need to check that the package name belongs to the caller's uid. If there is no package under root, it definitely won't work
            if (helperUid == ROOT_UID) return CheckOutcome.fail("could not be created: Android does not allow a root (uid 0) helper to create virtual displays", Advice.RootHelper)
            return CheckOutcome.fail("could not be created (${it.javaClass.simpleName})", Advice.DisplayFailed)
        }
        val flags = runCatching { app.getSystemService(DisplayManager::class.java).getDisplay(d.displayId)?.flags }.getOrNull()
        val own = flags?.let { it and ownFocusFlag() != 0 }
        val detail = "created ${d.width}x${d.height}, own focus " + when (own) { true -> "yes"; false -> "no"; null -> "unknown" }
        focusShared = Build.VERSION.SDK_INT < DeviceFacts.OWN_FOCUS_SDK || own == false
        return when {
            Build.VERSION.SDK_INT < DeviceFacts.OWN_FOCUS_SDK -> CheckOutcome.partial("$detail (own focus needs Android 14)", Advice.FocusShared)
            own == false -> CheckOutcome.partial(detail, Advice.FocusShared)
            else -> CheckOutcome.pass(detail)
        }
    }

    /** The "Focus of Yourself" icon displayed on Android 14 and later; Constants are not publicly disclosed, so I first select them by name, but cannot get the original value. */
    private fun ownFocusFlag(): Int = runCatching { Display::class.java.getField("FLAG_OWN_FOCUS").getInt(null) }.getOrDefault(1 shl 11)

    // ---------- 5 Open Page ----------

    private suspend fun appLaunch(): CheckOutcome {
        val sh = shell ?: return CheckOutcome.fail("no helper", Advice.SetUpPhoneControl)
        val d = display ?: return CheckOutcome.fail("no display", Advice.DisplayFailed)
        val a11y = ScreenAccessibility.instance.value ?: return CheckOutcome.fail("accessibility service not connected", Advice.RestartAccessibility)
        val s = screen ?: AndroidScreen(a11y, sh, LazyAgentDisplay(d.width, d.height) { d }.also { it.get() }).also { screen = it }
        val own = s.openOwnPage(SelfCheckTargetActivity.intent(app))
        if (own !is ActionResult.Ok || topPackage(sh, d.displayId) != app.packageName) {
            return CheckOutcome.fail("ULTRON-PRO's test page did not open on its display (${reason(own)})", Advice.LaunchFailed)
        }
        sampleMain(sh, "test page")
        // Close the self-test page first, then open system settings: then start a new page from the beginning, without relying on the old page to go back to the beginning
        withContext(Dispatchers.Main) { SelfCheckTargetActivity.finishOpen() }
        val settings = SystemPickers.settingsPackage(app.packageManager)
        val settingsNote = if (settings == null) "no system Settings app found" else when (val r = s.openApp(settings, cold = false)) {
            is ActionResult.Failed -> if (r.reason == "app_in_use_by_user") SETTINGS_IN_USE else "Settings did not open (${r.reason})"
            is ActionResult.Ok -> {
                val onUltronPro = withContext(Dispatchers.IO) { topPackage(sh, d.displayId) } == settings
                val onMain = withContext(Dispatchers.IO) { mainTop(sh)?.let { runCatching { sh.packageOfTask(it) }.getOrNull() } } == settings
                sampleMain(sh, "Settings")
                // Just look without clicking: go back once and leave it
                s.back()
                when {
                    onMain -> SETTINGS_ON_MAIN
                    !onUltronPro -> "Settings did not come to the front of ULTRON-PRO's display"
                    else -> null
                }
            }
        }
        // The last few items are done on the self-check page: reopen and start over
        val again = s.openOwnPage(SelfCheckTargetActivity.intent(app))
        if (again !is ActionResult.Ok || !poll { withContext(Dispatchers.IO) { isTestPageOnTop(sh, d.displayId) } }) {
            return CheckOutcome.fail("ULTRON-PRO's test page did not reopen after Settings (${reason(again)})", Advice.LaunchFailed)
        }
        return when (settingsNote) {
            null -> CheckOutcome.pass("ULTRON-PRO's test page and Settings opened on its display")
            SETTINGS_ON_MAIN -> CheckOutcome.fail("test page ok; $settingsNote", Advice.OpenedOnMainScreen)
            SETTINGS_IN_USE -> CheckOutcome.partial("test page ok; $settingsNote", Advice.SettingsInUse)
            else -> CheckOutcome.partial("test page ok; $settingsNote", Advice.LaunchFailed)
        }
    }

    // ---------- 6 Screen Reading ----------

    private suspend fun screenReading(): CheckOutcome {
        val s = screen ?: return CheckOutcome.fail("no screen", Advice.LaunchFailed)
        val sh = shell ?: return CheckOutcome.fail("no helper", Advice.SetUpPhoneControl)
        val d = display ?: return CheckOutcome.fail("no display", Advice.DisplayFailed)
        s.waitStable(SETTLE_MS)
        // When the page first opens, the tree may not be complete yet: it only recognizes controls in ULTRON-PRO's own window, and at most it will take a while.
        // The system override window is not a new task; Complete system applications become top-level tasks and cannot be tolerated at the same time.
        suspend fun inspect(source: ScreenSnapshot) = readSelfCheckWindow(
            source, app.packageName, withContext(Dispatchers.IO) { topPackage(sh, d.displayId) }, EXPECTED, ::systemPackage,
        ) { key -> find(key) }
        var snap = s.snapshot()
        var inspected = inspect(snap)
        poll(PAGE_WAIT_MS) {
            snap = s.snapshot()
            inspected = inspect(snap)
            inspected.ready
        }
        val result = inspected
        if (!result.ready) {
            val wrongApp = if (result.wrongAppOnTop) "; another app is above ULTRON-PRO" else ""
            return CheckOutcome.fail(
                "missing ${result.missing.joinToString().ifEmpty { "none" }}; ${seen(result.content ?: snap)}$wrongApp",
                Advice.ReadFailed,
            )
        }
        val content = result.content ?: return CheckOutcome.fail("ULTRON-PRO's window is not readable", Advice.ReadFailed)
        val frame = awaitFrame(d) ?: return CheckOutcome.fail("tree ok; no screenshot from the display", Advice.BlankFrames)
        val blank = try {
            val grid = FrameMath.lumaGrid(frame.width, frame.height, frame::getPixel)
            FrameMath.isBlack(frame.width, frame.height, frame::getPixel) || grid.max() - grid.min() < BLANK_SPREAD
        } finally {
            frame.recycle()
        }
        if (blank) return CheckOutcome.fail("tree ok; screenshot is blank or black", Advice.BlankFrames)
        return CheckOutcome.pass("${content.elements.size} ULTRON-PRO-window elements, all expected found; screenshot not blank")
    }

    // ---------- 7 Actions ----------

    private suspend fun actions(): CheckOutcome {
        val s = screen ?: return CheckOutcome.fail("no screen", Advice.LaunchFailed)
        val sh = shell ?: return CheckOutcome.fail("no helper", Advice.SetUpPhoneControl)
        val d = display ?: return CheckOutcome.fail("no display", Advice.DisplayFailed)
        val ok = mutableListOf<String>()
        val bad = mutableListOf<String>()
        fun mark(name: String, passed: Boolean) { if (passed) ok += name else bad += name }
        // When the system override window exists, it only performs actions on ULTRON-PRO controls; The numbers still belong to the original snapshot and can be handed directly to the action port.
        fun own(source: ScreenSnapshot) = ownContent(source) ?: source.copy(elements = emptyList(), windows = emptyList())

        // Tap: Count plus one
        var snap = own(s.snapshot())
        val before = snap.find(COUNT)?.number()
        val button = snap.find(BUTTON)
        if (button != null && before != null) {
            s.tapRef(button.ref, snap.snapshotId)
            mark("tap", poll { own(s.peek()).find(COUNT)?.number() == before + 1 })
        } else mark("tap", false)

        // Typing: Type once in English and once in Chinese, then read back into the input box
        snap = own(s.snapshot())
        mark("type ASCII", snap.find(INPUT)?.let { typed(s, it, snap, ASCII) } == true)
        snap = own(s.snapshot())
        mark("type Chinese", snap.find(INPUT)?.let { typed(s, it, snap, CHINESE) } == true)

        // Scrolling: Visible lines have been replaced
        snap = own(s.snapshot())
        val rowsBefore = snap.rows()
        val list = snap.find(LIST)
        if (list != null && rowsBefore.isNotEmpty()) {
            s.scroll(list.ref, snap.snapshotId, down = true)
            mark("scroll", poll { own(s.peek()).rows().let { it.isNotEmpty() && it.first() != rowsBefore.first() } })
        } else mark("scroll", false)

        // Return: The self-test page leaves the top of the ULTRON-PRO screen. After typing, the input method usually still pops up; those few clicks are like closing the input method (which is the case on Android), and don't count toward the count
        val gone = BackPresses.until(
            tries = BACK_TRIES,
            maxPresses = BACK_MAX_PRESSES,
            keyboardUp = { withContext(Dispatchers.IO) { s.keyboardUp() } },
            press = { s.back() },
            left = { poll { withContext(Dispatchers.IO) { !isTestPageOnTop(sh, d.displayId) } } },
        )
        mark("back", gone)
        sampleMain(sh, "actions")

        // When the button (Back, Delete, Select All) is denied by the system for lacking injection permissions, state the reason truthfully, and the interface shows which switch to change in the developer options (#1107).
        val keyDenied = bad.isNotEmpty() &&
            withContext(Dispatchers.IO) { runCatching { sh.keyInjectState() }.getOrNull() } == KeyInjection.DENIED
        val detail = (ok.map { "$it ok" } + bad.map { "$it failed" }).joinToString(", ") +
            if (keyDenied) "; key presses refused by Android: helper lacks INJECT_EVENTS" else ""
        val advice = if (keyDenied) Advice.KeyInjectDenied else Advice.ActionFailed
        return when {
            bad.isEmpty() -> CheckOutcome.pass(detail)
            bad == listOf("type Chinese") -> CheckOutcome.partial(detail, advice)
            else -> CheckOutcome.fail(detail, advice)
        }
    }

    private suspend fun typed(s: AndroidScreen, field: UiElement, snap: ScreenSnapshot, text: String): Boolean {
        s.clearText(field.ref, snap.snapshotId)
        val fresh = ownContent(s.snapshot()) ?: return false
        val f = fresh.find(INPUT) ?: return false
        s.typeText(f.ref, fresh.snapshotId, text)
        return poll { ownContent(s.peek())?.find(INPUT)?.name?.let { SelfCheckText.contains(it, text) } == true }
    }

    // ---------- 8 is always moving ----------

    private suspend fun staysAlive(): CheckOutcome {
        val s = screen ?: return CheckOutcome.fail("no screen", Advice.LaunchFailed)
        val d = display ?: return CheckOutcome.fail("no display", Advice.DisplayFailed)
        if (s.openOwnPage(SelfCheckTargetActivity.intent(app)) !is ActionResult.Ok) {
            return CheckOutcome.fail("ULTRON-PRO's test page did not reopen", Advice.LaunchFailed)
        }
        val start = SystemClock.uptimeMillis()
        var lastChange = start
        var prev = frameHash(d)
        var lastTick = s.peek().find(TICK)?.number()
        var treeLostAt: Long? = null
        while (SystemClock.uptimeMillis() - start < ALIVE_MS) {
            delay(ALIVE_STEP_MS)
            val now = SystemClock.uptimeMillis()
            val h = frameHash(d)
            if (h != null && h != prev) lastChange = now
            prev = h
            if (now - lastChange > STALL_MS) {
                return CheckOutcome.fail("frames stopped after ${(lastChange - start + 500) / 1000} s", Advice.FramesStopped)
            }
            val tick = s.peek().find(TICK)?.number()
            if (tick == null || tick == lastTick) {
                if (treeLostAt == null) treeLostAt = now
            } else treeLostAt = null
            lastTick = tick
            treeLostAt?.let { lost ->
                if (now - lost > STALL_MS) return CheckOutcome.fail("tree stopped updating after ${(lost - start + 500) / 1000} s", Advice.FramesStopped)
            }
        }
        return CheckOutcome.pass("frames and tree kept changing for ${ALIVE_MS / 1000} s")
    }

    // ---------- 9 Main Screen ----------

    private suspend fun mainScreen(): CheckOutcome {
        val sh = shell ?: return CheckOutcome.fail("no helper", Advice.SetUpPhoneControl)
        val before = mainBefore ?: return CheckOutcome.fail("main screen was not readable at the start", Advice.Error)
        sampleMain(sh, "end")
        val who = if (withContext(Dispatchers.IO) { runCatching { sh.packageOfTask(before) }.getOrNull() } == app.packageName) "ULTRON-PRO" else "another app"
        return MainScreenOutcome.of(mainChanged.toList(), focusShared, who)
    }

    // ---------- 10 Built-in Browser ----------

    private suspend fun browser(): CheckOutcome {
        if (runCatching { WebViewCompat.getCurrentWebViewPackage(app) == null }.getOrDefault(true)) return CheckOutcome.fail("no WebView on this device", Advice.NoWebView)
        val m = metrics()
        // Just like the task, it is created in the main thread; Once completed, be sure to note it and close it when finishing. Visits not recorded in the website list (not provided to registry)
        val built = withContext(NonCancellable + Dispatchers.Main) {
            runCatching {
                val host = WebHost(app, m.widthPixels, m.heightPixels, m.densityDpi)
                try {
                    val loader = WebViewAssetLoader.Builder().addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(app)).build()
                    val pool = WebTabPool(app, host, assetLoaders = listOf(loader))
                    Web(host, pool, WebScreen(pool, TASK, host, SystemClock::uptimeMillis)).also { web = it }
                } catch (e: Exception) {
                    host.close()
                    throw e
                }
            }
        }
        val w = built.getOrElse { return CheckOutcome.fail("browser could not start (${it.javaClass.simpleName})", Advice.WebFailed) }
        val isArabic = AppLanguage.resources(app).configuration.locales[0].language == "ar"
        val pageUrl = if (isArabic) WEB_PAGE_AR else WEB_PAGE
        val clickedText = if (isArabic) WEB_CLICKED_AR else WEB_CLICKED
        val nav = w.screen.navigate(pageUrl, newTab = false)
        if (!nav.loaded) return CheckOutcome.fail("local page did not load (${nav.netError ?: "not loaded"})", Advice.WebFailed)
        val read = w.screen.readPage(MAX_CHARS, 0, scrollLazy = false).text
        if (!SelfCheckText.contains(read, WEB_MARKER)) return CheckOutcome.fail("page loaded but its text was not read", Advice.WebFailed)
        val snap = w.screen.snapshot()
        val button = snap.elements.firstOrNull { it.resourceId == WEB_BUTTON }
            ?: return CheckOutcome.fail("text read; button not found", Advice.WebFailed)
        w.screen.tapRef(button.ref, snap.snapshotId)
        val clicked = poll { SelfCheckText.contains(w.screen.readPage(MAX_CHARS, 0, scrollLazy = false).text, clickedText) }
        return if (clicked) CheckOutcome.pass("local page loaded, text read, button tap verified")
        else CheckOutcome.fail("text read; button tap did not change the page", Advice.WebFailed)
    }

    // ---------- 11 Sandbox ----------

    private suspend fun sandbox(): CheckOutcome {
        val state = SandboxState.get(app)
        when (val st = state.status.value) {
            is SandboxStatus.Unsupported -> return CheckOutcome.skipped("not supported on ${Build.SUPPORTED_ABIS.firstOrNull() ?: "this device"}", Advice.SandboxUnsupported)
            is SandboxStatus.Ready -> Unit
            // Not for self-test ready-installed environments (takes several minutes); The broken ones bring up the reasons they recorded
            is SandboxStatus.Broken -> return CheckOutcome.partial("runtime broken: ${st.reason}", Advice.SandboxNotPrepared)
            is SandboxStatus.Installing -> return CheckOutcome.partial("runtime preparing (${st.percent}%, ${st.step})", Advice.SandboxNotPrepared)
            SandboxStatus.NotInstalled -> return CheckOutcome.partial("runtime not prepared (NotInstalled)", Advice.SandboxNotPrepared)
        }
        val box = AndroidSandbox(app, state)
        // If the command error occurs (such as disconnection filtering failing installation and being rejected), record it truthfully; Cancel and throw it out as usual
        suspend fun run(argv: List<String>): Result<CommandResult> = try {
            Result.success(box.run(SANDBOX_WORKSPACE, argv, null, COMMAND_MS) {})
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
        val echo = run(listOf("sh", "-c", "echo ok"))
        val echoOk = echo.getOrNull()?.let { it.exitCode == 0 && it.output.trim() == "ok" } == true
        val py = run(listOf("python3", "-c", "print(1+1)"))
        val pyOk = py.getOrNull()?.let { it.exitCode == 0 && it.output.trim() == "2" } == true
        // If it fails, add the end of the output (coding, length limit): If exit code 0 does not output the expected content, you cannot see the reason by looking at the exit code alone
        fun what(r: Result<CommandResult>, ok: Boolean) = r.fold(
            {
                val head = if (it.timedOut) "timed out" else "exit ${it.exitCode}, ${it.durationMs} ms"
                val output = if (ok) "" else SelfCheckDiagnostics.tail(it.output)?.let { o -> ", output: $o" } ?: ", no output"
                head + output
            },
            { "error ${it.javaClass.simpleName}" },
        )
        val detail = "echo ${if (echoOk) "ok" else "failed"} (${what(echo, echoOk)}), python3 ${if (pyOk) "ok" else "failed"} (${what(py, pyOk)})"
        return when {
            echoOk && pyOk -> CheckOutcome.pass(detail)
            echoOk -> CheckOutcome.partial(detail, Advice.SandboxFailed)
            else -> CheckOutcome.fail(detail, Advice.SandboxFailed)
        }
    }

    // ---------- 12 Another App ----------

    private suspend fun appCopies(): CheckOutcome {
        val sh = shell ?: return CheckOutcome.fail("no helper", Advice.SetUpPhoneControl)
        val users = withContext(Dispatchers.IO) { runCatching { sh.appCopyUsers()?.getIntArray(ShellService.KEY_COPY_USERS) }.getOrNull() }
            ?: return CheckOutcome.partial("other users could not be read", Advice.Error)
        return CheckOutcome.pass("${users.size} usable other profile(s)")
    }

    // ---------- Wrapping ----------

    override suspend fun release() {
        withContext(NonCancellable) {
            withContext(Dispatchers.Main) {
                runCatching { SelfCheckTargetActivity.finishOpen() }
                web?.close()
                web = null
            }
            withContext(Dispatchers.IO) {
                display?.release()
                display = null
            }
            screen = null
            shell = null
            connection?.let {
                connection = null
                phone.sharedShell.release()
            }
        }
    }

    // ---------- Widgets ----------

    private fun metrics(): DisplayMetrics = DisplayMetrics().also {
        @Suppress("DEPRECATION")
        app.getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY).getRealMetrics(it)
    }

    /** Tasks at the top of the main screen; Cannot read as null. */
    private fun mainTop(sh: IUltronProShell): Int? = runCatching { sh.topTaskId(Display.DEFAULT_DISPLAY) }.getOrNull()?.takeIf { it >= 0 }

    private suspend fun sampleMain(sh: IUltronProShell, stage: String) {
        val before = mainBefore ?: return
        val now = withContext(Dispatchers.IO) { mainTop(sh) }
        if (now != before && stage !in mainChanged) mainChanged += stage
    }

    private fun topPackage(sh: IUltronProShell, displayId: Int): String? = runCatching {
        sh.topTaskId(displayId).takeIf { it >= 0 }?.let(sh::packageOfTask)
    }.getOrNull()

    private fun isTestPageOnTop(sh: IUltronProShell, displayId: Int): Boolean =
        runCatching { sh.topActivity(displayId) }.getOrNull()?.contains(SelfCheckTargetActivity::class.java.simpleName) == true

    private suspend fun awaitFrame(d: AgentDisplay): Bitmap? {
        repeat(FRAME_TRIES) {
            d.latestFrameBitmap()?.let { return it }
            delay(POLL_MS)
        }
        return null
    }

    /** Fingerprints in real-time footage (the smaller version); No image is null yet. */
    private fun frameHash(d: AgentDisplay): Int? {
        val bmp = d.frames.value ?: return null
        return runCatching {
            val px = IntArray(bmp.width * bmp.height)
            bmp.getPixels(px, 0, bmp.width, 0, 0, bmp.width, bmp.height)
            px.contentHashCode()
        }.getOrNull()
    }

    private suspend fun poll(timeoutMs: Long = VERIFY_MS, block: suspend () -> Boolean): Boolean {
        val end = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < end) {
            if (block()) return true
            delay(POLL_MS)
        }
        return block()
    }

    private fun ownContent(source: ScreenSnapshot): ScreenSnapshot? = selfCheckWindowContent(source, app.packageName)

    /**
     * A control on the self-test page: first click the resource ID (the screen reader gives a short name and also recognizes the full spelling ending), then press the text on the page (controls with text do not include the resource ID when reading).
     * Text is taken according to the app language just like the self-test page; When comparing, case and case are not distinguished or spaced spaces are ignored (see [SelfCheckText]).
     */
    private fun ScreenSnapshot.find(key: String): UiElement? =
        elements.firstOrNull { e -> e.resourceId?.let { it == key || it.endsWith("/$key") } == true }
            ?: elements.firstOrNull { e ->
                when (key) {
                    TITLE -> SelfCheckText.same(e.name, tr(R.string.selfcheck_target_title))
                    COUNT -> tapsText.matches(e.name)
                    BUTTON -> e.clickable && SelfCheckText.same(e.name, tr(R.string.selfcheck_target_button))
                    INPUT -> e.editable
                    TICK -> tickText.matches(e.name)
                    LIST -> e.scrollable
                    else -> false
                }
            }

    /** Visible rows on the self-check page (from top to bottom). */
    private fun ScreenSnapshot.rows(): List<String> =
        elements.filter { rowText.matches(it.name) }.sortedBy { it.centerY }.map { it.name }

    /**
     * When the screen reading does not find the self-test page, the report includes the "What you see" section: if it's the self-test page, write the package name and the first few controls; The system interface only records the package name, count, and type or ID of the control
     * (The system settings may have the user's name at the top, but no text should be written); Other apps don't even include the package name.
     */
    private fun seen(snap: ScreenSnapshot): String {
        val pkg = snap.packageName
        val n = snap.elements.size
        val first = snap.elements.take(SEEN_ELEMENTS)
        return when {
            pkg == app.packageName -> "saw ULTRON-PRO, $n elements: " + first.joinToString { (it.resourceId ?: it.name).take(SEEN_CHARS) }
            pkg == null -> "saw no readable window, $n elements"
            systemPackage(pkg) -> "saw $pkg, $n elements: " + first.joinToString { (it.resourceId ?: it.role).take(SEEN_CHARS) }
            else -> "saw another app, $n elements"
        }
    }

    private fun systemPackage(pkg: String): Boolean = pkg == SystemPickers.settingsPackage(app.packageManager) || runCatching {
        app.packageManager.getApplicationInfo(pkg, 0).flags and ApplicationInfo.FLAG_SYSTEM != 0
    }.getOrDefault(false)

    /** Text with a number ("clicked %d times", "Timed %d", "Line [[[2]]"): Retrieved by App language to recognize controls. */
    private fun numbered(res: Int) = SelfCheckText.Numbered(tr(res, SENTINEL), SENTINEL.toString())

    private val tapsText by lazy { numbered(R.string.selfcheck_target_taps) }
    private val tickText by lazy { numbered(R.string.selfcheck_target_tick) }
    private val rowText by lazy { numbered(R.string.selfcheck_target_row) }

    private fun UiElement.number(): Int? = Regex("\\d+").findAll(SelfCheckText.digitsToAscii(name)).lastOrNull()?.value?.toIntOrNull()

    private fun reason(r: ActionResult): String = (r as? ActionResult.Failed)?.reason ?: "not on top"

    private fun format(ms: Double) = String.format(java.util.Locale.ROOT, "%.1f", ms)

    private companion object {
        const val TASK = "self-check"
        const val SANDBOX_WORKSPACE = "self-check"
        const val SHELL_UID = 2000
        const val ROOT_UID = 0
        const val HELPER_WAIT_MS = 10_000L
        const val LATENCY_CALLS = 5
        const val SETTLE_MS = 2_000L
        const val VERIFY_MS = 2_000L
        const val POLL_MS = 100L
        const val FRAME_TRIES = 20
        const val BLANK_SPREAD = 8
        const val BACK_TRIES = 2
        /** Including the retracted input method, this is the maximum number of presses. */
        const val BACK_MAX_PRESSES = 5
        const val ALIVE_MS = 15_000L
        const val ALIVE_STEP_MS = 500L
        /** The screen hasn't changed at all for so long, so it's basically stopped (the numbers on the page jump every 250 milliseconds). */
        const val STALL_MS = 3_000L
        const val COMMAND_MS = 8_000L
        const val MAX_CHARS = 4_000
        const val SETTINGS_IN_USE = "Settings is open on the main screen, so it was not opened"
        const val SETTINGS_ON_MAIN = "Settings opened on the main screen"
        /** Identify system-set search entries: by the end of the resource ID or by the entry name (in Chinese and English). */
        val SETTINGS_SEARCH_IDS = setOf("search", "search_icon", "search_action_bar_title", "search_button")
        val SETTINGS_SEARCH_LABELS = setOf("Search", "Search settings", "Search Settings", "Search", "Search settings", "Search", "Search settings")
        /** Screen Off Self-Test: Wake lock limit (do not light the main screen), timeout for screen lock to be turned off, total budget for each stage. */
        const val SCREEN_OFF_WAKE_LOCK_MS = 90_000L
        const val SCREEN_OFF_READY_MS = 45_000L
        const val SCREEN_OFF_STAGES_MS = 35_000L

        const val COUNT = "selfcheck_count"
        const val BUTTON = "selfcheck_button"
        const val INPUT = "selfcheck_input"
        const val TICK = "selfcheck_tick"
        const val LIST = "selfcheck_list"
        const val TITLE = "selfcheck_title"
        val EXPECTED = listOf(TITLE, COUNT, BUTTON, INPUT, TICK, LIST)
        const val ASCII = "ULTRON-PRO 123"
        const val CHINESE = "Hello ULTRON-PRO"
        const val SENTINEL = 987_654_321
        /** The screen reading item and other self-check pages have appeared for this long. */
        const val PAGE_WAIT_MS = 5_000L
        const val SEEN_ELEMENTS = 5
        const val SEEN_CHARS = 24

        const val WEB_PAGE = "https://appassets.androidplatform.net/assets/selfcheck/page.html"
        const val WEB_PAGE_AR = "https://appassets.androidplatform.net/assets/selfcheck/page-ar.html"
        const val WEB_MARKER = "SELFCHECK-READ-OK"
        const val WEB_BUTTON = "#selfcheck-button"
        const val WEB_CLICKED = "Clicked 1"
        const val WEB_CLICKED_AR = "عدد النقرات: 1"
    }
}

internal data class SelfCheckWindowRead(
    val content: ScreenSnapshot?,
    val missing: List<String>,
    val wrongAppOnTop: Boolean,
) {
    val ready: Boolean get() = content != null && missing.isEmpty() && !wrongAppOnTop
}

/**
 * Narrow the merged screen reading results to ULTRON-PRO's own application window, then check the controls. Only when ULTRON-PRO is still the top-level task,
 * Only the system application coverage window does not affect self-test; A complete system application has its own top-level tasks, so it can still be considered a cutoff.
 */
internal fun readSelfCheckWindow(
    screen: ScreenSnapshot,
    packageName: String,
    topTaskPackage: String?,
    expected: List<String>,
    isSystemPackage: (String) -> Boolean,
    find: ScreenSnapshot.(String) -> UiElement?,
): SelfCheckWindowRead {
    val content = selfCheckWindowContent(screen, packageName)
    val missing = expected.filter { key -> content?.let { it.find(key) } == null }
    val top = screen.packageName
    val wrongApp = when {
        topTaskPackage != null && topTaskPackage != packageName -> true
        top == null || top == packageName -> false
        !isSystemPackage(top) -> true
        // If task ownership is not read, the system window cannot be recognized as an overlay and will fail.
        else -> topTaskPackage != packageName
    }
    return SelfCheckWindowRead(content, missing, wrongApp)
}

private const val VIVO_SEARCH_EDIT = "vigour_search_edit"

/** Some settings include a search box on the homepage. After tapping, you should see a new box, or the original search box has indeed gained focus. */
internal fun settingsSearchActivated(before: List<UiElement>, field: UiElement): Boolean {
    if (!field.editable || field.secret || !(field.searchField || field.focused)) return false
    val previous = before.filter { it.editable && it.resourceId == field.resourceId && it.name == field.name }
    return previous.isEmpty() || (field.focused && field.resourceId == VIVO_SEARCH_EDIT &&
        previous.none { it.focused || it.secret })
}

/** The original snapshot number remains unchanged, with only the elements and window tree narrowed to the app window of the specified app. */
internal fun selfCheckWindowContent(screen: ScreenSnapshot, packageName: String): ScreenSnapshot? {
    val ownWindows = screen.windows.filter { it.type == "application" && it.packageName == packageName }
    if (ownWindows.isEmpty()) return null
    val refs = buildSet {
        fun visit(nodes: List<UiTreeNode>) {
            for (node in nodes) {
                node.ref?.let(::add)
                visit(node.children)
            }
        }
        ownWindows.forEach { visit(it.nodes) }
    }
    return screen.copy(
        packageName = packageName,
        elements = screen.elements.filter { it.ref in refs },
        windows = ownWindows,
    )
}
