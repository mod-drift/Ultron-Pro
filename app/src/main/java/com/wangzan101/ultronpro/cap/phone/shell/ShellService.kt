package com.wangzan101.ultronpro.cap.phone.shell

import com.wangzan101.ultronpro.diag.UltronProLog
import android.annotation.SuppressLint
import android.app.AppOpsManager
import android.content.ClipData
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.LocalSocket
import android.net.LocalSocketAddress
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.os.Binder
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.os.Parcel
import android.os.ParcelFileDescriptor
import android.os.Process
import android.os.SystemClock
import android.os.UserHandle
import android.util.Log
import android.view.Display
import android.view.KeyCharacterMap
import android.view.Surface
import com.wangzan101.ultronpro.core.device.shell.DevtoolsSocket
import com.wangzan101.ultronpro.core.device.shell.HelperHandoff
import com.wangzan101.ultronpro.core.device.shell.KeyInjection
import com.wangzan101.ultronpro.core.screen.uistate.AppCopies
import com.wangzan101.ultronpro.device.MainScreen
import java.io.File
import java.lang.reflect.Method
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.system.exitProcess
import com.wangzan101.ultronpro.shell.IUltronProShell

/**
 * Resident as a shell (uid 2000), holding the virtual screen of the Agent, running inside the built-in assistant process ([HelperMain]).
 * When the process ends, both the virtual screen and the apps on it are destroyed, so it must be persistent rather than a one-time command.
 *
 * Hidden interfaces are always called by reflection; if reflection fails, it returns to the shell command with the same effect.
 */
class ShellService(
    /** Only accepts calls from this uid (ULTRON-PRO). */
    internal val allowedUid: Int,
    /** Directory for mute record play; The location where shell identities can be written. */
    stateDir: File = File("/data/local/tmp"),
) : IUltronProShell.Stub() {
    internal val context: Context = ShellContext.create()
    internal val displays = HashMap<Int, VirtualDisplay>()
    internal var orientationWatch: DisplayOrientationWatch? = null
    internal val requestedOrientations = ConcurrentHashMap<Int, Int>()
    /** Muted packets → the PLAY_AUDIO mode before muting ("default" means not set before), falls under [stateDir], and after the process is killed, it resumes on the next startup. */
    internal val muted = AudioMuteLedger(File(stateDir, "ultronpro_audio_mute_$allowedUid"))
    /** PLAY_AUDIO Keys that cannot block or change to apply a mute curve to the player ([AppAudioKey]) → The player number that has been applied; Remove PLAY_AUDIO when restoring it. */
    internal val silencedPlayers = HashMap<String, MutableSet<Int>>()
    internal val callAudio = ShellCallAudio(context)
    // Bundle copies nested PFDs to reply, but does not disable server originals. After finishing replying, close it,
    // Otherwise, when the client closes the pipeline, the audio thread will never receive the EOF.
    internal val returnedCallPipes = ThreadLocal<List<ParcelFileDescriptor>>()
    internal data class FilePolicyState(val session: String, val revision: Long, val policy: DeviceFilePolicy)
    internal val filePolicyLock = Any()
    @Volatile internal var filePolicy: FilePolicyState? = null
    /** Users with ULTRON-PRO: The original app was installed here; Other users have another copy (alternate account, work profile). */
    internal val myUser = allowedUid / PER_USER_RANGE

    // You can't use getSystemService: the DisplayManager you get is bound to the system context, and the package name doesn't match the shell uid
    @SuppressLint("PrivateApi")
    internal val displayManager: DisplayManager =
        DisplayManager::class.java.getDeclaredConstructor(Context::class.java)
            .apply { isAccessible = true }.newInstance(context)

    // The clipboard must be accessed by shell package name (the system only recognizes the "No Copied Floating Layer" mark for clipboards from the shell); Read Settings queries that bypass the shell process in ClipboardManager that cannot be reached
    internal val clipboard = ShellClipboard(context)
    internal val clipLock = Any()
    /** You cannot insert the start of another task between checking occupancy and startup: when two tasks run the same app simultaneously, only one can succeed. */
    internal val launchLock = Any()
    /** setClipText: The user's clipboard before (null means it was originally empty; unreadable clipboards will not be replaced); [clipSaved] is false to indicate no restore. */
    internal var savedClip: ClipData? = null
    internal var clipSaved = false
    /** The text ULTRON-PRO puts at the end; Before restore, it was determined whether the clipboard was still ULTRON-PRO (the user copied something else midway and left it untouched). */
    internal var ourText: String? = null

    internal val taskManager: Any by lazy {
        Class.forName("android.app.ActivityTaskManager").getMethod("getService").invoke(null)!!
    }

    /** IActivityTaskManager.startActivityAsUser with 12 parameters; Check once and keep it (there are hundreds of methods for the Binder class). If you can't find it, discard each time you use it, and the caller returns to another route. */
    internal val startActivityAsUser: Method by lazy {
        taskManager.javaClass.methods.first { it.name == "startActivityAsUser" && it.parameterTypes.size == 12 }
    }

    override fun createDisplay(surface: Surface, width: Int, height: Int, dpi: Int): Int = try {
        createVirtualDisplay(surface, width, height, dpi, trusted = true)
    } catch (t: Throwable) {
        if (!retryWithoutTrust(t)) {
            UltronProLog.e(TAG, "createDisplay failed", t)
            -1
        } else {
            // If the shell does not have ADD_TRUSTED_DISPLAY (some systems do not): remove the items available only for trusted screens and rebuild.
            // After being returned, this screen has no focus. The self-check page reads its logo and shows "own focus no" and a warning that the main screen's focus may be affected (Advice.FocusShared).
            UltronProLog.w(TAG, "createDisplay without trusted display flags, retrying", t)
            try {
                createVirtualDisplay(surface, width, height, dpi, trusted = false)
            } catch (t: Throwable) {
                UltronProLog.e(TAG, "createDisplay failed", t)
                -1
            }
        }
    }

    override fun resizeDisplay(displayId: Int, surface: Surface, width: Int, height: Int, dpi: Int): Boolean = synchronized(displays) {
        val vd = displays[displayId] ?: return@synchronized false
        if (width !in 1..4096 || height !in 1..4096 || dpi !in 72..1000 || !surface.isValid) return@synchronized false
        val old = android.util.DisplayMetrics().also { vd.display.getRealMetrics(it) }
        val oldMode = vd.display.mode
        val oldSurface = vd.surface
        try {
            vd.resize(width, height, dpi)
            vd.surface = surface
            oldSurface?.release()
            true
        } catch (e: Exception) {
            runCatching { vd.resize(oldMode.physicalWidth, oldMode.physicalHeight, old.densityDpi); vd.surface = oldSurface }
            UltronProLog.w(TAG, "resizeDisplay failed", e)
            false
        }
    }

    /** A set of virtual screens that never sleep, see [DisplayAwake]. */
    internal val awake by lazy {
        val timer = Executors.newSingleThreadScheduledExecutor { Thread(it, "ultronpro-display-awake").apply { isDaemon = true } }
        DisplayAwake(::pokeDisplay, { r ->
            val f = timer.scheduleWithFixedDelay(r, 0, DisplayAwake.PERIOD_MS, TimeUnit.MILLISECONDS)
            return@DisplayAwake { f.cancel(false) }
        }, wake = ::wakeOwnDisplay, mainOn = { mainScreen.on }, now = SystemClock::uptimeMillis, pause = SystemClock::sleep)
    }

    /** Whether the user's home screen is lit (excluding the ULTRON-PRO virtual screen group), see [MainScreen]. */
    internal val mainScreen by lazy { MainScreen(context) }
    internal val screenOffFocus by lazy { if (Build.VERSION.SDK_INT >= 36) ScreenOffFocus(this) else null }

    /**
     * Only wake up the group where the ULTRON-PRO virtual screen resides; the main screen remains unmoved, see [DisplayWake]. The main screen does not touch others' screens;
     * If the system does not have an interface to wake up by screen number, it returns false; if not returned, the main screen will be illuminated for global wake-up.
     */
    internal fun wakeOwnDisplay(displayId: Int): Boolean =
        displayId > Display.DEFAULT_DISPLAY && ownDisplay(displayId) &&
            DisplayWake.wake(powerService, wakeWithDisplay, context.opPackageName, SystemClock.uptimeMillis(), displayId)

    /** System IPowerManager; Cannot be obtained as null. */
    @get:SuppressLint("PrivateApi")
    private val powerService: Any? by lazy {
        runCatching {
            val binder = Class.forName("android.os.ServiceManager").getMethod("getService", String::class.java).invoke(null, "power")
            Class.forName("android.os.IPowerManager\$Stub").getMethod("asInterface", android.os.IBinder::class.java).invoke(null, binder)!!
        }.onFailure { UltronProLog.w(TAG, "IPowerManager unavailable: ${it.message}") }.getOrNull()
    }

    /** IPowerManager and its methods for reporting user operations on screens; If you can't get it, it's null (only remembered once, the screen still uses it, but no one refreshes it). */
    internal val userActivity: Pair<Any, Method>? by lazy {
        runCatching {
            val power = powerService ?: error("no IPowerManager")
            power to (DisplayAwake.userActivityMethod(power.javaClass) ?: error("no per-display userActivity"))
        }.onFailure { UltronProLog.w(TAG, "display keep-awake unavailable: ${it.message}") }.getOrNull()
    }

    /** For the method of waking up by screen number on IPowerManager, see [DisplayWake]; Not null. */
    private val wakeWithDisplay: Method? by lazy {
        powerService?.let { DisplayWake.method(it.javaClass) }.also { if (it == null) Log.i(TAG, "no wakeUpWithDisplayId: legacy main-screen wake, no per-display wake") }
    }

    override fun releaseDisplay(displayId: Int) {
        awake.stop(displayId)
        screenOffFocus?.remove(displayId)
        // Only remove the lock from the lock, close the binder, and place the screen outside the lock
        val (vd, watch) = synchronized(displays) {
            displays.remove(displayId) to (if (displays.isEmpty()) orientationWatch.also { orientationWatch = null } else null)
        }
        watch?.close()
        if (watch != null) requestedOrientations.clear()
        vd?.release()
    }

    /**
     * First, confirm that the user is not using this app on the home screen: if there are visible tasks on the home screen, it will not start (return [START_IN_USE_ON_MAIN]),
     * Otherwise, the system will move or interrupt the interface the user is currently viewing. Background tasks can be pulled onto the virtual screen.
     * Then parse the startup entry (some Activities in the package act as stepping stones; launching them directly will immediately leave the task and only leave an empty task on the virtual screen).
     * Call IActivityTaskManager.startActivityAsUser with the shell package name, including ActivityOptions.setLaunchDisplayId.
     * Only the original portion (the user where ULTRON-PRO is located): when the user uses the portion installed in another user's home screen, this portion is not blocked.
     */
    override fun startApp(displayId: Int, packageName: String): Int = start(displayId, packageName, myUser)

    /** ILauncherApps (the system service behind LauncherApps); Cannot be obtained as null. */
    internal val launcherApps: Any? by lazy {
        runCatching {
            val binder = Class.forName("android.os.ServiceManager").getMethod("getService", String::class.java).invoke(null, "launcherapps")
            Class.forName("android.content.pm.ILauncherApps\$Stub").getMethod("asInterface", android.os.IBinder::class.java).invoke(null, binder)
        }.onFailure { UltronProLog.w(TAG, "launcherapps service unavailable", it) }.getOrNull()
    }

    /**
     * Only when the app's tasks are entirely on the ULTRON-PRO screen does the process end and restart (return to the initial page).
     * If there is still a task (user status) on another screen, it never ends; instead, it starts normally and returns [START_OK_COLD_IGNORED];
     * It does not start when the user is using it on the home screen.
     */
    override fun restartApp(displayId: Int, packageName: String): Int = restart(displayId, packageName, myUser)

    /** Open in another user: only recognize the [appCopyUsers] that are considered usable (private spaces and other users' users are strictly prohibited). The rules are shown in [AppCopies]. */
    override fun startAppInUser(displayId: Int, packageName: String, userId: Int, cold: Boolean): Int {
        if (userId == myUser) return if (cold) restartApp(displayId, packageName) else startApp(displayId, packageName)
        if (!ownDisplay(displayId)) return START_ERROR
        val usable = try {
            users()?.let { AppCopies.usable(myUser, it) }
        } catch (t: Throwable) {
            UltronProLog.e(TAG, "cannot read users", t)
            null
        } ?: return START_ERROR
        if (userId !in usable) {
            UltronProLog.w(TAG, "refused to start $packageName in user $userId")
            return START_USER_NOT_ALLOWED
        }
        return if (cold) restart(displayId, packageName, userId) else start(displayId, packageName, userId)
    }

    override fun appCopyUsers(): Bundle? = try {
        users()?.let { users ->
            Bundle().apply {
                putIntArray(KEY_COPY_USERS, AppCopies.usable(myUser, users).toIntArray())
                putString(KEY_COPY_SUMMARY, AppCopies.summary(myUser, users))
            }
        }
    } catch (t: Throwable) {
        UltronProLog.e(TAG, "appCopyUsers failed", t)
        null
    }

    /**
     * Open the link or settings page. On the shell side, click [ShellLinks] again to check for links; Parsing failed to return [START_UNRESOLVED].
     * Apps that can open it won't launch if there is a task on the home screen: links with NEW_TASK might fall into that task and appear before the user.
     * When only one app can be opened, you can directly specify that page to avoid the system selecting it separately.
     */
    override fun startView(displayId: Int, action: String?, uri: String?, packageName: String?): Int =
        launchView(displayId, action, uri, packageName)

    /**
     * Share text to [packageName]: ACTION_SEND text/plain with EXTRA_TEXT and only hand it to this package. It does not accept text sharing pages and returns [START_UNRESOLVED];
     * Like [startApp], it does not start when the user is using it on the home screen. If there is only one shared page, specify directly; if there are several, the system asks which one to use.
     */
    override fun startShare(displayId: Int, packageName: String, text: String): Int = launchShare(displayId, packageName, text)

    /**
     * Share a workspace file with [packageName]:ACTION_SEND + EXTRA_STREAM, the content URI allows the recipient to read it, and only this package is handed over.
     * It does not accept pages sharing this type and returns [START_UNRESOLVED]; It does not start when the user is using it on the home screen. Only open the share page; whether to send or not is the model click on that page.
     */
    override fun startShareFile(displayId: Int, packageName: String, uri: String, mime: String, text: String): Int =
        launchShareFile(displayId, packageName, uri, mime, text)

    /**
     * System actions (see [SystemIntents]): Only allow those few intents. No page returns [START_UNRESOLVED]; Just like [startView],
     * The app you took over won't launch when you have tasks on the home screen. Start as a shell first; If it fails (the page requiring permissions the shell does not have, such as setting an alarm), send ULTRON-PRO to the correct settings
     * [asULTRON-PRO]: Started as ULTRON-PRO (permissions checked by ULTRON-PRO), screen and background startup can be checked by the sending shell (shell), and the screen remains on this screen.
     */
    override fun startSystemAction(displayId: Int, intent: Intent, asUltronPro: android.app.PendingIntent?): Int =
        launchSystemAction(displayId, intent, asUltronPro)

    override fun displayOfTask(taskId: Int): Int = try {
        task(taskId)?.let { TASK_INFO.getField("displayId").getInt(it) } ?: -1
    } catch (t: Throwable) {
        UltronProLog.e(TAG, "displayOfTask failed", t)
        -1
    }

    override fun displayOfPackage(packageName: String): Int = try {
        val ours = synchronized(displays) { displays.keys.toSet() }
        val displayField = TASK_INFO.getField("displayId")
        allTasks().filter { packageName in packagesOf(it) }.map { displayField.getInt(it) }.firstOrNull { it in ours } ?: -1
    } catch (t: Throwable) {
        UltronProLog.e(TAG, "displayOfPackage failed", t)
        -1
    }

    override fun displayOfPackageInUser(packageName: String, userId: Int): Int = try {
        val ours = synchronized(displays) { displays.keys.toSet() }
        val displayField = TASK_INFO.getField("displayId")
        allTasks().filter { isCopy(it, packageName, userId) }.map { displayField.getInt(it) }.firstOrNull { it in ours } ?: -1
    } catch (t: Throwable) {
        UltronProLog.e(TAG, "displayOfPackageInUser failed", t)
        -1
    }

    override fun packageOfTask(taskId: Int): String? = try {
        task(taskId)?.let { t ->
            listOf("topActivity", "baseActivity").firstNotNullOfOrNull { (TASK_INFO.getField(it).get(t) as? ComponentName)?.packageName }
        }
    } catch (t: Throwable) {
        UltronProLog.e(TAG, "packageOfTask failed", t)
        null
    }

    override fun findTaskForPackage(packageName: String, userId: Int, displayId: Int): IntArray? = try {
        val user = TASK_INFO.getField("userId")
        val display = TASK_INFO.getField("displayId")
        val appUser = userId.takeIf { it >= 0 } ?: myUser
        val current = allTasks().asSequence()
            .filter { user.getInt(it) == appUser && packageName in packagesOf(it) }
            .minByOrNull {
                when (display.getInt(it)) {
                    displayId -> 0
                    Display.DEFAULT_DISPLAY -> 1
                    else -> 2
                }
            }
        if (current == null) intArrayOf()
        else intArrayOf(TASK_INFO.getField("taskId").getInt(current), display.getInt(current))
    } catch (e: Exception) {
        UltronProLog.w(TAG, "findTaskForPackage failed", e)
        null
    }

    override fun topTaskId(displayId: Int): Int = try {
        tasksOn(displayId).firstOrNull()?.let { TASK_INFO.getField("taskId").getInt(it) } ?: -1
    } catch (t: Throwable) {
        UltronProLog.e(TAG, "topTaskId failed", t)
        -1
    }

    override fun topActivity(displayId: Int): String? = try {
        if (!ownDisplay(displayId)) null else tasksOn(displayId).firstOrNull()?.let {
            (TASK_INFO.getField("topActivity").get(it) as? ComponentName)?.className
        }
    } catch (t: Throwable) {
        UltronProLog.e(TAG, "topActivity failed", t)
        null
    }

    /**
     * IActivityTaskManager.moveRootTaskToDisplay(taskId, displayId), which is the call behind `am display move-stack`.
     * Manual verification on real device (Android 14): Tasks can be moved bidirectionally between the virtual screen and the main screen. All tasks initiated by ULTRON-PRO are root tasks.
     */
    override fun moveTask(taskId: Int, displayId: Int): Boolean = try {
        taskManager.javaClass.getMethod("moveRootTaskToDisplay", Int::class.java, Int::class.java)
            .invoke(taskManager, taskId, displayId)
        true
    } catch (t: Throwable) {
        UltronProLog.w(TAG, "moveRootTaskToDisplay unavailable, falling back to am", t)
        exec("am", "display", "move-stack", "$taskId", "$displayId") == 0
    }

    /**
     * Tasks left behind the main screen at the end of the task: Task number → key ([AppsAfterTask.keyOf]) and the recorded moment. Next time ULTRON-PRO opens the same app, move it back ([[resumeKept]).
     * After that, the user pulls it to the foreground and no longer moves or closes it ([KeptTask.userTookOver]).
     * Only in memory: the assistant doesn't recognize it after rebooting, but when opened, it still goes through the startup portal (the system usually pulls this background task over).
     */
    internal val kept = HashMap<Int, KeptTask>()

    /**
     * Task End: Press [AppsAfterTask] to decide whether to keep or remove each task on this screen. Move the remaining ones to the back of the main screen, then release this screen (the screen is on
     * FLAG_DESTROY_CONTENT_ON_REMOVAL, if you haven't moved it, turn it off on the screen). Order: Decide whether to leave or keep → What is left behind→ Take another look at the one who makes a sound→ Wait until they retreat and disappear ([SettleBehind])
     * → Still visible, move it back to this screen → release. Mute is then restored by ULTRON-PRO, so the remaining app won't suddenly make noise during reset.
     *
     * To move it to the end (both are the original Android interfaces): first use WindowContainerTransaction.setHidden to hide the task,
     * Then move moveRootTaskToDisplay to the home screen (the system always places it at the top; if hidden, it won't show, focus, or pause the user's active page),
     * Then reorder to the end of the same transaction and unhide. If hiding or moving itself fails, the screen will still turn off as usual.
     *
     * Moving and finishing are done in [launchLock]; Intermediate transitions (at most [[SettleBehind.TIMEOUT_MS]) don't occupy the lock, and other tasks can still open the app as usual.
     * During this period, if another task is brought to its screen, no longer careful; Remaining tasks are also recorded at the end of the [kept], and [resumeKept] won't take them while waiting.
     */
    override fun finishDisplay(displayId: Int, keep: Array<String>?, close: Array<String>?): Bundle? {
        val sorting = synchronized(launchLock) {
            if (!ownDisplay(displayId)) return null
            sortAndMove(displayId, keep, close)
        }
        val settled = settleBehind(sorting.moved.mapTo(LinkedHashSet()) { it.task.id })
        return synchronized(launchLock) { closeOut(displayId, sorting, settled) }
    }

    /** [finishDisplay] First paragraph: The remaining ([moved]) has been moved to the main screen; [[hidden] This is something that was unhidden after moving over. */
    internal class Sorting(
        val moved: MutableList<AppsAfterTask.Fate>,
        val closed: MutableList<String>,
        val notes: MutableSet<String>,
        val hidden: Set<Int>,
    )

    /** OK: Moved to the very end of the main screen; HIDDEN: Moved over, but the cancellation of the hide was not done, still hidden; UNSUPPORTED: This system cannot be moved. */
    internal enum class Behind { OK, HIDDEN, UNSUPPORTED }

    internal val ownPackages: Set<String> by lazy {
        runCatching { context.packageManager.getPackagesForUid(allowedUid)?.toSet() }.getOrNull().orEmpty()
    }

    /** Home screen task record: Agent starts watching before action, see [MainScreenWatch]. The first time I used it was Cai Jian (thread and task stack listening). */
    internal val mainWatch by lazy { MainScreenWatch({ taskManager }, ::taskRows) }

    override fun watchMainScreen(windowMs: Int): Int = try {
        mainWatch.watch(windowMs)
    } catch (t: Throwable) {
        UltronProLog.e(TAG, "watchMainScreen failed", t)
        -1
    }

    override fun mainArrivals(sinceUptimeMs: Long): Bundle? = try {
        mainWatch.arrivals(sinceUptimeMs)
    } catch (t: Throwable) {
        UltronProLog.e(TAG, "mainArrivals failed", t)
        null
    }

    override fun userOfTask(taskId: Int): Int = try {
        task(taskId)?.let { TASK_INFO.getField("userId").getInt(it) } ?: -1
    } catch (t: Throwable) {
        UltronProLog.e(TAG, "userOfTask failed", t)
        -1
    }

    /** The result of the most recent key injection (the value of [KeyInjection]) is recorded in the injection entry of ShellInputOps.kt. */
    @Volatile internal var keyInjectResult = KeyInjection.UNKNOWN

    /** Before injecting a key, check if the assistant has it. INJECT_EVENTS: Some systems have the shell missing the debug safety switch when it is turned off (#1107). */
    override fun keyInjectState(): Int {
        val r = keyInjectResult
        if (r != KeyInjection.UNKNOWN) return r
        val granted = runCatching {
            context.checkPermission(INJECT_EVENTS, Process.myPid(), Process.myUid()) == PackageManager.PERMISSION_GRANTED
        }.getOrDefault(true)
        return if (granted) KeyInjection.UNKNOWN else KeyInjection.NOT_GRANTED
    }

    // For key, text, and touch injection, see ShellInputOps.kt
    override fun injectKey(displayId: Int, keyCode: Int): Boolean = sendKey(displayId, keyCode)

    /** Hold Ctrl+A / Ctrl+V on your own virtual screen, and simultaneously send modifier keys to press and lift; Releasing the modifier key fails to mark an already sent body as unsent. */
    override fun injectCtrlKey(displayId: Int, keyCode: Int): Int = sendCtrlKey(displayId, keyCode)

    override fun injectAsciiText(displayId: Int, taskId: Int, packageName: String, text: String): Int = sendAsciiText(displayId, taskId, packageName, text)

    override fun injectTap(displayId: Int, x: Int, y: Int): Boolean = sendTap(displayId, x, y)

    /**
     * A stroke of one finger: press, press [times] to move point by point, lift at the last point; Each event is only injected at its moment (the event time is that moment),
     * The speed shown by the app is the speed at which the ULTRON-PRO is arranged. Only send to ULTRON-PRO's own screen. Pressing failed injection returned false (caller should take another route);
     * After pressing it, if any point in the middle isn't successfully injected, it will continue downward, and finally, the re-release will be lifted without holding your finger all the time.
     */
    override fun injectStroke(displayId: Int, xs: IntArray, ys: IntArray, times: LongArray): Boolean = sendStroke(displayId, xs, ys, times)

    override fun injectTouchEvent(
        displayId: Int,
        action: Int,
        downTime: Long,
        eventTime: Long,
        pointerIds: IntArray?,
        xs: FloatArray?,
        ys: FloatArray?,
    ): Boolean = sendTouchEvent(displayId, action, downTime, eventTime, pointerIds, xs, ys)

    override fun listUsers(): String? = sh("pm", "list", "users").takeIf { it.first == 0 }?.second

    override fun listPackages(userId: Int): String? =
        sh("pm", "list", "packages", "--user", "$userId").takeIf { it.first == 0 }?.second

    override fun isSystemPackage(packageName: String): Boolean = try {
        val flags = context.packageManager.getApplicationInfo(packageName, 0).flags
        flags and (android.content.pm.ApplicationInfo.FLAG_SYSTEM or android.content.pm.ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0
    } catch (_: PackageManager.NameNotFoundException) {
        false
    }

    /**
     * `appops set <pkg> PLAY_AUDIO deny`; Record the original mode (download files simultaneously) when first muted; resume when unmuted.
     * Using deny instead of ignore: `ignore` just suppresses the sound, so the app remains "playing" and still holds audio focus, which steals the voice from the app currently playing in the foreground (#483/#228);
     * `deny` This prevents its audio from playing, so it loses focus. Restore the previously unset set to allow, without writing default (see [AudioMuteLedger.restoreMode]).
     * Command failure returns false, and the original mode is not recorded (if the original value cannot be read, it will not be changed). Applied to the user where ULTRON-PRO is located (the original version).
     */
    override fun setAudioMuted(packageName: String, muted: Boolean): Boolean = audioMuted(packageName, null, muted)

    /** Same as [setAudioMuted], which acts on the user (alternate account, work profile) of the [userId] user; Records are recorded separately by [AppAudioKey]. */
    override fun setAudioMutedInUser(packageName: String, userId: Int, muted: Boolean): Boolean {
        if (userId == myUser) return audioMuted(packageName, null, muted)
        return audioMuted(packageName, otherUser(userId) ?: return false, muted)
    }

    /** At startup, restore the package that was not restored last time (only the records are affected). */
    fun recoverMuted() {
        synchronized(muted) { muted.restoreAll(::writeRecorded) }
    }

    override fun getAudioMode(packageName: String): String? = audioMode(packageName, null)

    override fun getAudioModeInUser(packageName: String, userId: Int): String? {
        if (userId == myUser) return audioMode(packageName, null)
        return audioMode(packageName, otherUser(userId) ?: return null)
    }

    /** "default" (never set) is written with allow, for the same reason as [AudioMuteLedger.restoreMode]. */
    override fun setAudioMode(packageName: String, mode: String): Boolean = audioMode(packageName, null, mode)

    override fun setAudioModeInUser(packageName: String, userId: Int, mode: String): Boolean {
        if (userId == myUser) return audioMode(packageName, null, mode)
        return audioMode(packageName, otherUser(userId) ?: return false, mode)
    }

    /**
     * [keys] (Mute button, see [AppAudioKey]) in the App and the app on the ULTRON-PRO screen [displayId], the sound is actually playing (playing and not muted for any reason,
     * Rules see [AudiblePlayback]). The system does not report the player mute reason (Android 14 or earlier) or if it cannot be read, it is null.
     */
    override fun audibleApps(displayId: Int, keys: Array<String>?): Array<String>? = try {
        audibleKeysOn(displayId, keys)
    } catch (t: Throwable) {
        UltronProLog.w(TAG, "cannot read audible apps", t)
        null
    }

    /** PLAY_AUDIO The second option when you can't stop it: apply a mute curve to the player currently playing this app; At least one returned true. Remove PLAY_AUDIO when restoring it. */
    override fun silencePlayers(packageName: String, userId: Int): Boolean {
        val user = if (userId == myUser) null else otherUser(userId) ?: return false
        return try {
            silenceApp(packageName, user)
        } catch (t: Throwable) {
            UltronProLog.w(TAG, "cannot silence players", t)
            false
        }
    }

    /**
     * The package (from [[[0] in that user) has visible tasks on the home screen: the user is using it on the home screen. Silent press functions as a package. At this point, the user's hand also loses its sound,
     * ULTRON-PRO does not stop it accordingly. When the main screen is unclear, pressing "In use" means it's better not to be quiet than to quiet the user who is currently using it.
     */
    override fun visibleOnMainScreen(packageName: String, userId: Int): Boolean =
        try {
            inUseOnMainScreen(packageName, userId)
        } catch (t: Throwable) {
            UltronProLog.e(TAG, "cannot inspect main-screen tasks", t)
            true
        }

    /**
     * Only if it can read the user's original clipboard will it be activated: if it can't be read, it can't tell the difference between 'originally empty' and 'content but not visible',
     * Once overwritten, you can't restore it. At this point, it returns to [CLIP_UNREADABLE], and the clipboard remains unchanged.
     */
    override fun setClipText(text: String): Int = putClipText(text)

    override fun restoreClip(): Boolean = restoreSavedClip()

    override fun savedClipText(): String? = savedClipTextNow()

    override fun readClipText(): String? = runCatching {
        if (!canReadClipboard()) return@runCatching null
        clipboard.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)?.toString()
    }.getOrNull()

    override fun restoreClipText(original: String, ours: String): Boolean = restoreClipTextTo(original, ours)

    private val systemAudio by lazy { ShellSystemAudio(context) }

    override fun recordSystemAudio(seconds: Int, info: Bundle): android.os.ParcelFileDescriptor? = try {
        val (fd, meta) = systemAudio.open(seconds)
        info.putAll(meta)
        fd
    } catch (t: Throwable) {
        UltronProLog.w(TAG, "recordSystemAudio failed", t)
        info.putString("error", t.message ?: t.javaClass.simpleName)
        null
    }

    public override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
        // The built-in assistant process does not end with ULTRON-PRO, and the binder may be taken by others: only ULTRON-PRO can call interface methods
        if (code in FIRST_CALL_TRANSACTION..LAST_CALL_TRANSACTION &&
            Binder.getCallingUid() != allowedUid
        ) {
            throw SecurityException("caller ${Binder.getCallingUid()} is not allowed")
        }
        try {
            return super.onTransact(code, data, reply, flags)
        } finally {
            returnedCallPipes.get()?.let { pipes ->
                returnedCallPipes.remove()
                pipes.forEach { runCatching { it.close() } }
            }
        }
    }

    override fun setDeviceFilePolicy(protocol: Int, session: String?, revision: Long, enabled: Boolean): Bundle = asCallAudioShell {
        synchronized(filePolicyLock) {
            fun reply(status: String) = Bundle().apply {
                putString("status", status); putInt("protocol", DEVICE_FILE_POLICY_PROTOCOL)
                putString("session", session); putLong("revision", revision)
            }
            if (protocol != DEVICE_FILE_POLICY_PROTOCOL || session.isNullOrBlank() || session.length > 64 || revision < 0)
                return@synchronized reply("invalid")
            val previous = filePolicy?.takeIf { it.session == session }
            if (previous != null && revision <= previous.revision) {
                return@synchronized reply(if (revision == previous.revision && enabled == previous.policy.enabled) "ok" else "stale_policy")
            }
            filePolicy = FilePolicyState(session, revision, DeviceFilePolicy(myUser, enabled))
            reply("ok")
        }
    }

    override fun listFiles(afterName: String?, limit: Int): Bundle = deviceFileCall { ShellFiles.list(afterName, limit, it) }

    override fun searchFiles(name: String?, extension: String?, modifiedAfter: Long, modifiedBefore: Long,
        maxResults: Int, maxEntries: Int, timeoutMs: Int,
    ): Bundle = deviceFileCall { ShellFiles.search(name, extension, modifiedAfter, modifiedBefore, maxResults, maxEntries, timeoutMs, it) }

    override fun openFile(name: String?): Bundle = deviceFileCall { ShellFiles.open(name, it) }

    override fun probeCallAudio(mode: Int): Bundle = asCallAudioShell { callAudio.probe(mode) }

    override fun openCallAudio(mode: Int, owner: IBinder): Bundle = asCallAudioShell {
        callAudio.open(mode, owner).also { result ->
            if (result.getBoolean("ready")) {
                val down = result.getParcelable<ParcelFileDescriptor>("downlink")
                val up = result.getParcelable<ParcelFileDescriptor>("uplink")
                returnedCallPipes.set(listOfNotNull(down, up))
            }
        }
    }

    override fun stopCallAudio(owner: IBinder) = asCallAudioShell { callAudio.stop(owner) }

    override fun flushCallAudio(owner: IBinder): Boolean = asCallAudioShell { callAudio.flush(owner) }

    override fun callAudioStats(owner: IBinder): Bundle = asCallAudioShell { callAudio.stats(owner) }

    override fun identity(): IntArray = intArrayOf(Process.myUid(), Process.myPid())

    /**
     * This service is rooted (in Shizuku's root mode, UserService follows Shizuku as uid 0) and starts a built-in assistant: it is also root,
     * In the entry, the approach of using adbd as root is reduced to shell restart (see HelperProcess.relaunchAsShell), and the handover is the same as for wireless debugging.
     * This process cannot reduce it itself: Binder recognizes the identity when opening /dev/binder, and once downgraded, the service can no longer be used.
     */
    override fun startShellHelper(apkPath: String, packageName: String, appUid: Int, certPin: String, nonce: String): Boolean {
        if (!HelperHandoff.mustDropRoot(Process.myUid())) return false
        return try {
            val p = ProcessBuilder(HelperHandoff.helperArgs(packageName, appUid, certPin))
                .apply { environment()["CLASSPATH"] = apkPath }
                .redirectOutput(File("/dev/null")).redirectError(File("/dev/null"))
                .start()
            p.outputStream.use { it.write(HelperHandoff.stdinLine(nonce)) }
            true
        } catch (t: Throwable) {
            UltronProLog.w(TAG, "could not start a shell helper", t)
            false
        }
    }

    override fun runSystemCommand(displayId: Int, command: String): Bundle {
        if (!ownDisplay(displayId)) return commandResult(-1, "No task display is active.")
        return exec(command, displayId)
    }

    override fun runCommand(command: String): Bundle = exec(command, null)

    /** Assistant process reviewing ULTRON-PRO's wishes (see [setRestoreWish]); After ULTRON-PRO's death, decisions were made based on whether to revive it. */
    @Volatile var onRestoreWish: ((Int) -> Unit)? = null

    override fun setRestoreWish(flags: Int) {
        onRestoreWish?.invoke(flags)
    }

    internal val deviceUnlock by lazy { DeviceUnlockInput(context,
        inject = { inject(it, Display.DEFAULT_DISPLAY, waitForFinish = true) },
        injectTo = { event, uid -> injectTo(event, Display.DEFAULT_DISPLAY, uid) },
        command = { exec(*it.toTypedArray()) == 0 },
        wakeMain = { DisplayWake.wake(powerService, wakeWithDisplay, context.opPackageName, SystemClock.uptimeMillis(), Display.DEFAULT_DISPLAY) }) }

    override fun wakeDevice(): Boolean = deviceUnlock.wake()
    override fun dismissDeviceKeyguard(): Boolean = deviceUnlock.dismiss()
    override fun revealDeviceCredential(): Boolean = deviceUnlock.reveal()
    override fun revealDeviceCredentialTap(x: Int, y: Int): Boolean = deviceUnlock.tap(x, y)
    override fun enterDeviceCredential(kind: Int, credential: ByteArray, clear: Int): Boolean = deviceUnlock.enter(kind, credential, clear)

    override fun openDevtoolsSocket(name: String): ParcelFileDescriptor? {
        val pid = DevtoolsSocket.pidOf(name) ?: return null
        // Only connects to ULTRON-PRO's own debug sockets: other apps' web pages don't go through here
        val uid = runCatching { DevtoolsSocket.procUid(File("/proc/$pid/status").readText()) }.getOrNull()
        if (uid != allowedUid) {
            UltronProLog.w(TAG, "devtools socket refused: pid $pid is not ULTRON-PRO's (uid $uid)")
            return null
        }
        val socket = LocalSocket()
        return try {
            socket.connect(LocalSocketAddress(name, LocalSocketAddress.Namespace.ABSTRACT))
            ParcelFileDescriptor.dup(socket.fileDescriptor)
        } catch (e: Exception) {
            UltronProLog.w(TAG, "devtools socket $name: ${e.message}")
            null
        } finally {
            // The one handed over is the copied FD; close this one
            runCatching { socket.close() }
        }
    }

    override fun releaseAll() {
        synchronized(filePolicyLock) { filePolicy = null }
        asCallAudioShell { callAudio.stopAll() }
        restoreClip()
        synchronized(muted) { muted.packages() }.forEach { key ->
            AppAudioKey.parse(key)?.let { (pkg, user) -> audioMuted(pkg, user, false) } ?: synchronized(muted) { muted.remove(key) }
        }
        awake.stopAll()
        screenOffFocus?.clear()
        val (all, watch) = synchronized(displays) {
            displays.values.toList().also { displays.clear() } to orientationWatch.also { orientationWatch = null }
        }
        watch?.close()
        all.forEach { it.release() }
    }

    override fun destroy() {
        releaseAll()
        exitProcess(0)
    }

    companion object {
        internal const val TAG = "UltronProShell"
        internal const val INJECT_EVENTS = "android.permission.INJECT_EVENTS"
        internal const val MAX_TASKS = 100
        internal const val TAP_MS = 50L
        // injectStroke Upper limit for one stroke: points, milliseconds from pressing to lifting
        internal const val STROKE_MAX_POINTS = 1_024
        internal const val STROKE_MAX_MS = 10_000L
        internal const val CMD_TIMEOUT_S = 10L
        internal const val COMMAND_OUTPUT_MAX = 64 * 1024
        internal const val READER_JOIN_MS = 1_000L
        internal val MODE_RE = Regex("[a-z_]+")
        internal const val PER_USER_RANGE = 100_000

        const val START_OK = 0
        const val START_IN_USE_ON_MAIN = 1
        const val START_NOT_FOUND = 2
        const val START_ERROR = 3
        /** Cold start has been changed to normal startup: apps have tasks outside the ULTRON-PRO screen. */
        const val START_OK_COLD_IGNORED = 4
        /** startView: No app can open this link. */
        const val START_UNRESOLVED = 5
        /** startView: Link not allowed to open (see [ShellLinks]). */
        const val START_INVALID_LINK = 6
        /** This app is on another screen of the ULTRON-PRO for other tasks. */
        const val START_IN_USE_BY_OTHER = 7
        /** startAppInUser: That user is not available (see [AppCopies]). */
        const val START_USER_NOT_ALLOWED = 8

        // appCopyUsers' Bundle
        const val KEY_COPY_USERS = "users"
        const val KEY_COPY_SUMMARY = "summary"
        // UserProperties.PROFILE_API_VISIBILITY_HIDDEN
        internal const val PROFILE_API_VISIBILITY_HIDDEN = 1

        // The result of setClipText
        const val CLIP_SET = 0
        const val CLIP_UNREADABLE = 1
        const val CLIP_FAILED = 2
        internal const val CLIP_LABEL = "ULTRON-PRO"
        // This name is hidden in AppOpsManager
        internal const val OPSTR_READ_CLIPBOARD = "android:read_clipboard"
        internal const val READ_CLIPBOARD_IN_BACKGROUND = "android.permission.READ_CLIPBOARD_IN_BACKGROUND"

        internal val TASK_INFO: Class<*> by lazy { Class.forName("android.app.TaskInfo") }
        internal val WCT: Class<*> by lazy { Class.forName("android.window.WindowContainerTransaction") }
        internal const val INJECT_MODE_ASYNC = 0 // InputManager.INJECT_INPUT_EVENT_MODE_ASYNC
        internal const val INJECT_MODE_WAIT_FOR_RESULT = 1 // InputManager.INJECT_INPUT_EVENT_MODE_WAIT_FOR_RESULT
        internal const val INJECT_MODE_WAIT_FOR_FINISH = 2 // InputManager.INJECT_INPUT_EVENT_MODE_WAIT_FOR_FINISH
        internal const val VIRTUAL_KEYBOARD = -1 // KeyCharacterMap.VIRTUAL_KEYBOARD
        internal const val USER_CURRENT = -2 // UserHandle.USER_CURRENT
        // WindowConfiguration.ACTIVITY_TYPE_*: Desktop, recent tasks, assistants, etc. are different types
        internal const val ACTIVITY_TYPE_UNDEFINED = 0
        internal const val ACTIVITY_TYPE_STANDARD = 1

        // DisplayManager.VIRTUAL_DISPLAY_FLAG_* (some are hidden constants)
        internal const val FLAG_PUBLIC = 1 shl 0
        internal const val FLAG_OWN_CONTENT_ONLY = 1 shl 3
        internal const val FLAG_SUPPORTS_TOUCH = 1 shl 6
        internal const val FLAG_ROTATES_WITH_CONTENT = 1 shl 7
        internal const val FLAG_DESTROY_CONTENT_ON_REMOVAL = 1 shl 8
        internal const val FLAG_TRUSTED = 1 shl 10
        internal const val FLAG_OWN_DISPLAY_GROUP = 1 shl 11
        internal const val FLAG_ALWAYS_UNLOCKED = 1 shl 12
        internal const val FLAG_TOUCH_FEEDBACK_DISABLED = 1 shl 13
        internal const val FLAG_OWN_FOCUS = 1 shl 14
        internal const val FLAG_STEAL_TOP_FOCUS_DISABLED = 1 shl 16

        /**
         * Logo for creating virtual screens. If [trusted] is false, remove the dependencies on trusted screens: some systems do not have the shell
         * ADD_TRUSTED_DISPLAY, adding TRUSTED will be rejected by the system with a SecurityException; OWN_DISPLAY_GROUP、ALWAYS_UNLOCKED
         * Like OWN_FOCUS/STEAL_TOP_FOCUS_DISABLED, it is only available for trusted screens. The remaining items are unrelated to credibility and remain unchanged.
         */
        internal fun displayFlags(sdk: Int, trusted: Boolean, focusWindow: Boolean = false): Int {
            var flags = FLAG_PUBLIC or FLAG_OWN_CONTENT_ONLY or FLAG_SUPPORTS_TOUCH or
                FLAG_ROTATES_WITH_CONTENT or FLAG_DESTROY_CONTENT_ON_REMOVAL
            if (sdk >= Build.VERSION_CODES.TIRAMISU) {
                flags = flags or FLAG_TOUCH_FEEDBACK_DISABLED
                if (trusted) flags = flags or FLAG_TRUSTED or FLAG_OWN_DISPLAY_GROUP or FLAG_ALWAYS_UNLOCKED
            }
            // When only OWN_FOCUS is available, launching an app on the virtual screen or opening a new page on its own makes it the "topmost focal screen."
            // The focus window on the main screen is cleared accordingly; STEAL_TOP_FOCUS_DISABLED (must also have OWN_FOCUS and TRUSTED) so it doesn't overshadow the main screen's focus
            if (sdk >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE && trusted) {
                flags = flags or FLAG_OWN_FOCUS
                // Only temporary blank windows that vanish with the screen can gain top-level focus, while the task screen remains isolated.
                if (!focusWindow) flags = flags or FLAG_STEAL_TOP_FOCUS_DISABLED
            }
            return flags
        }

        /**
         * Injection method. When the system determines who to cast the key to (WAIT_FOR_RESULT): No window on the screen to connect to the key, the injection failed, and the caller will return to the shell command
         * or report that the action failed, no longer "just sending it counts as success"; Just wait for distribution, not for the app to finish, and at most until the system times out for its own injection.
         * Touch as usual (ASYNC): Each stroke must be delivered point by point over time; waiting for distribution will cause the speed to be disrupted. [waitForFinish] (Home screen unlock input) and other apps have been processed.
         */
        internal fun injectMode(key: Boolean, waitForFinish: Boolean): Int = when {
            waitForFinish -> INJECT_MODE_WAIT_FOR_FINISH
            key -> INJECT_MODE_WAIT_FOR_RESULT
            else -> INJECT_MODE_ASYNC
        }

        /**
         * A pair of press/lift: only moves when pressing fails to inject [fallback] (shell command); Pressing delivered and then returning it results in one extra full click/keystroke,
         * At this time, only the re-release is used (failing and retrying once).
         */
        internal inline fun sendPair(down: () -> Boolean, up: () -> Boolean, fallback: () -> Boolean): Boolean {
            if (!down()) return fallback()
            return up() || up()
        }

        /**
         * Whether there is a target uid for directional injection. Directed injection overloading only appears starting from Android 13 (`injectInputEvent(event, mode, targetUid)`),
         * Earlier, it was only possible to use non-directional injection; Package name missing or UID resolution negative (unloaded) is also considered non-targetable.
         */
        internal fun resolveTargetUid(sdkInt: Int, packageName: String?, userId: Int, uidLookup: (String, Int) -> Int): Int? =
            if (sdkInt < 33 || packageName == null) null else uidLookup(packageName, userId).takeIf { it >= 0 }

        /** Only missing permissions (SecurityException, e.g., shell missing ADD_TRUSTED_DISPLAY) is worth removing the trusted flag and trying again; Other failures still report errors. */
        internal fun retryWithoutTrust(t: Throwable): Boolean = t is SecurityException

        /** Injection is denied by the system due to lack of privileges: during a reflection call, SecurityException is wrapped in InvocationTargetException, and search for it by cause. */
        internal fun deniedByPermission(t: Throwable): Boolean = generateSequence(t) { it.cause }.any { it is SecurityException }

        // WindowManager.DISPLAY_IME_POLICY_LOCAL = 0, _FALLBACK_DISPLAY = 1, _HIDE = 2。
        // Real device (Android 14) test LOCAL: After focusing on the input box on the virtual screen, the input method window appears on the virtual screen, while the home screen focus remains unchanged, no need to hide.
        internal const val IME_POLICY = 0

        // SystemUI convention: When the clipboard from the shell is tapped, it will not show the "Copied" superlayer (otherwise it will pop up on the user's home screen).
        internal const val EXTRA_IS_SENSITIVE = "android.content.extra.IS_SENSITIVE" // ClipDescription.EXTRA_IS_SENSITIVE(API 33)
        internal const val EXTRA_SUPPRESS_CLIPBOARD_OVERLAY = "com.android.systemui.SUPPRESS_CLIPBOARD_OVERLAY"

        /**
         * A task (package [taskPackages] where the page is located, user [[taskUser], not read as null) is the one in the user [packageName] in [userId].
         * [userId] When empty, no part is distinguished; If the user of the task cannot read it, it counts as (better to treat it as occupation than risk disturbing the user).
         */
        internal fun sameCopy(taskPackages: Collection<String>, taskUser: Int?, packageName: String, userId: Int?): Boolean =
            packageName in taskPackages && (userId == null || taskUser == null || taskUser == userId)

        /** Explanation `appops get <pkg> PLAY_AUDIO`:"PLAY_AUDIO: ignore; time=..." → "ignore"; → "default" not set. */
        internal fun parsePlayAudioMode(output: String): String = AudioMuteLedger.parseSetMode(output) ?: "default"
    }
}
