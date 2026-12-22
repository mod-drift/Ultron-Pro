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
 * Permanently accredited as shell (uid 2000), holding a virtual screen of Agent and running in the help-in-the-fact process ([HelperMain]).
 * When the process ends, the virtual screen and the App on it are destroyed together, so it must be permanent rather than a one-time command.
 *
 * Hidden interfaces will always be called by reflection. When reflection fails, it will fall back to the shell command with the same effect.
 */
class ShellService(
    /** Only accept calls from this uid (ULTRON-PRO). */
    internal val allowedUid: Int,
    /** The directory where the mute records are placed; the location where the shell identity can write. */
    stateDir: File = File("/data/local/tmp"),
) : IUltronProShell.Stub() {
    internal val context: Context = ShellContext.create()
    internal val displays = HashMap<Int, VirtualDisplay>()
    internal var orientationWatch: DisplayOrientationWatch? = null
    internal val requestedOrientations = ConcurrentHashMap<Int, Int>()
    /** The muted package → The PLAY_AUDIO mode before muting ("default" means it was not set originally), falls in [stateDir], and the process will be restarted next time after it is killed. */
    internal val muted = AudioMuteLedger(File(stateDir, "ultronpro_audio_mute_$allowedUid"))
    /** PLAY_AUDIO cannot be stopped, and the key ([AppAudioKey]) that changes the mute curve to the player → the player number that has been set; remove it when restoring PLAY_AUDIO. */
    internal val silencedPlayers = HashMap<String, MutableSet<Int>>()
    internal val callAudio = ShellCallAudio(context)
    // Bundle copies the nested PFD to reply, but does not turn off the server-side original. Close after writing the reply.
    // Otherwise, the audio circuit will never get EOF when the client shuts down the conduit.
    internal val returnedCallPipes = ThreadLocal<List<ParcelFileDescriptor>>()
    internal data class FilePolicyState(val session: String, val revision: Long, val policy: DeviceFilePolicy)
    internal val filePolicyLock = Any()
    @Volatile internal var filePolicy: FilePolicyState? = null
    /** The user where ULTRON-PRO is located: the original App is installed here; other users have another copy (clone, work information). */
    internal val myUser = allowedUid / PER_USER_RANGE

    // You cannot use getSystemService: the DisplayManager obtained in this way is tied to the system context, and the package name does not match the shell uid.
    @SuppressLint("PrivateApi")
    internal val displayManager: DisplayManager =
        DisplayManager::class.java.getDeclaredConstructor(Context::class.java)
            .apply { isAccessible = true }.newInstance(context)

    // Clipboard to access by shell package name (system only recognizes "no copying float" tags for clipboard from shell; read to read shell processes that cannot be accessed in ClipboardManager
    internal val clipboard = ShellClipboard(context)
    internal val clipLock = Any()
    /** The startup of another task cannot be inserted between the occupancy check and startup: when two tasks open the same App at the same time, only one can succeed. */
    internal val launchLock = Any()
    /** The clipboard of the previous setClipText user (null indicates that it was empty and that it was not to be replaced); [clipSaved] means no return for false. */
    internal var savedClip: ClipData? = null
    internal var clipSaved = false
    /** The last text put into ULTRON-PRO; this is used to determine whether the clipboard belongs to ULTRON-PRO before restoration (it will not move if the user copies something else in the middle). */
    internal var ourText: String? = null

    internal val taskManager: Any by lazy {
        Class.forName("android.app.ActivityTaskManager").getMethod("getService").invoke(null)!!
    }

    /** The 12-parameter version of IActivityTaskManager.startActivityAsUser; check it once and keep it (there are hundreds of methods in the Binder class). If it cannot be found, it will be thrown every time it is used, and the caller will fall back to another way. */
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
            // When the shell does not have ADD_TRUSTED_DISPLAY (some systems do not provide it): remove several items that are only available for trusted screens and build it again.
            // The screen returned without its own focus, and its logo was read on the page of the inspection, which reported "own 1KT no" and gave a hint that the main screen focus might be affected (Advice.FocusShared).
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

    /** A group of self-contained virtual screens never sleep, see [DisplayAwake]. */
    internal val awake by lazy {
        val timer = Executors.newSingleThreadScheduledExecutor { Thread(it, "ultronpro-display-awake").apply { isDaemon = true } }
        DisplayAwake(::pokeDisplay, { r ->
            val f = timer.scheduleWithFixedDelay(r, 0, DisplayAwake.PERIOD_MS, TimeUnit.MILLISECONDS)
            return@DisplayAwake { f.cancel(false) }
        }, wake = ::wakeOwnDisplay, mainOn = { mainScreen.on }, now = SystemClock::uptimeMillis, pause = SystemClock::sleep)
    }

    /** The main screen of the user is not bright (not the ULTRON-PRO virtual screen group), see [MainScreen]. */
    internal val mainScreen by lazy { MainScreen(context) }
    internal val screenOffFocus by lazy { if (Build.VERSION.SDK_INT >= 36) ScreenOffFocus(this) else null }

    /**
     * Only wake up the group where the TV0KT is based, the main screen is still, see [DisplayWake]. The main screen and others are not touched
     * If the system does not have an interface to wake up by screen number, it returns false. If it does not return, it will light up the global wake-up of the main screen.
     */
    internal fun wakeOwnDisplay(displayId: Int): Boolean =
        displayId > Display.DEFAULT_DISPLAY && ownDisplay(displayId) &&
            DisplayWake.wake(powerService, wakeWithDisplay, context.opPackageName, SystemClock.uptimeMillis(), displayId)

    /** system IPowerManager; not available as null. */
    @get:SuppressLint("PrivateApi")
    private val powerService: Any? by lazy {
        runCatching {
            val binder = Class.forName("android.os.ServiceManager").getMethod("getService", String::class.java).invoke(null, "power")
            Class.forName("android.os.IPowerManager\$Stub").getMethod("asInterface", android.os.IBinder::class.java).invoke(null, binder)!!
        }.onFailure { UltronProLog.w(TAG, "IPowerManager unavailable: ${it.message}") }.getOrNull()
    }

    /** IPowerManager and its method of reporting user operations on the screen; if not available, it is null (only remembered once, the screen is commonly used, but no one continues to light it up). */
    internal val userActivity: Pair<Any, Method>? by lazy {
        runCatching {
            val power = powerService ?: error("no IPowerManager")
            power to (DisplayAwake.userActivityMethod(power.javaClass) ?: error("no per-display userActivity"))
        }.onFailure { UltronProLog.w(TAG, "display keep-awake unavailable: ${it.message}") }.getOrNull()
    }

    /** The method to wake up by screen number on IPowerManager, see [DisplayWake]; if not, it is null. */
    private val wakeWithDisplay: Method? by lazy {
        powerService?.let { DisplayWake.method(it.javaClass) }.also { if (it == null) Log.i(TAG, "no wakeUpWithDisplayId: legacy main-screen wake, no per-display wake") }
    }

    override fun releaseDisplay(displayId: Int) {
        awake.stop(displayId)
        screenOffFocus?.remove(displayId)
        // The locks are only taken off, the wires are closed and the screens are outside the locks
        val (vd, watch) = synchronized(displays) {
            displays.remove(displayId) to (if (displays.isEmpty()) orientationWatch.also { orientationWatch = null } else null)
        }
        watch?.close()
        if (watch != null) requestedOrientations.clear()
        vd?.release()
    }

    /**
     * First confirm that the user is not using this App on the home screen: if it has visible tasks on the home screen, it will not be launched (return to [START_IN_USE_ON_MAIN]),
     * Otherwise, the system will move or interrupt the interface the user is looking at. Background tasks can be pulled onto the virtual screen.
     * Then parse the startup entry (some activities in the package are springboards, and direct startup will jump away immediately, leaving only empty tasks on the virtual screen),
     * Call IActivityTaskManager.startActivityAsUser with the shell package name, with ActivityOptions.setLaunchDisplayId.
     * Only view the original copy (the one in the user where ULTRON-PRO is located): When the user uses the copy installed in another user on the home screen, this copy will not be blocked.
     */
    override fun startApp(displayId: Int, packageName: String): Int = start(displayId, packageName, myUser)

    /** ILauncherApps (the system service behind LauncherApps); null if not available. */
    internal val launcherApps: Any? by lazy {
        runCatching {
            val binder = Class.forName("android.os.ServiceManager").getMethod("getService", String::class.java).invoke(null, "launcherapps")
            Class.forName("android.content.pm.ILauncherApps\$Stub").getMethod("asInterface", android.os.IBinder::class.java).invoke(null, binder)
        }.onFailure { UltronProLog.w(TAG, "launcherapps service unavailable", it) }.getOrNull()
    }

    /**
     * Only when all the tasks of this App are on the ULTRON-PRO screen, end the process and start it again (return to the initial page).
     * It will never end if there are tasks (user status) on other screens. It will start normally and return [START_OK_COLD_IGNORED];
     * Does not start when the user is using it on the home screen.
     */
    override fun restartApp(displayId: Int, packageName: String): Int = restart(displayId, packageName, myUser)

    /** Open in another user: Only those copies judged to be usable by [appCopyUsers] will be recognized (private spaces and other users will not be touched), see [AppCopies] for rules. */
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
     * Open a link or settings page. Press [ShellLinks] again on the shell side to check the link; if it cannot be parsed, [START_UNRESOLVED] will be returned.
     * The app that can open it will not start if there is a task on the home screen: a link with NEW_TASK may fall into that task and appear in front of the user.
     * When only one App can be opened, you can directly specify that page to avoid the system selecting another one.
     */
    override fun startView(displayId: Int, action: String?, uri: String?, packageName: String?): Int =
        launchView(displayId, action, uri, packageName)

    /**
     * Share text to [packageName]:ACTION_SEND text/plain with EXTRA_TEXT, only to this package. Pages that do not receive text sharing return [START_UNRESOLVED];
     * Like [startApp], it will not be started when the user is using it on the home screen. When there is only one shared page, you can specify it directly. When there are several pages, the system will ask which one to use.
     */
    override fun startShare(displayId: Int, packageName: String, text: String): Int = launchShare(displayId, packageName, text)

    /**
     * Share a workspace file to [packageName]: ACTION_SEND + EXTRA_STREAM, the content URI allows the other party to read, and only gives it to this package.
     * It does not collect this type of shared page and returns [START_UNRESOLVED]; it does not start when the user uses it on the home screen. Only the sharing page is opened, and the model clicked on that page is not posted.
     */
    override fun startShareFile(displayId: Int, packageName: String, uri: String, mime: String, text: String): Int =
        launchShareFile(displayId, packageName, uri, mime, text)

    /**
     * System action (see [SystemIntents]): only release those types of intents. If there is no page, return [START_UNRESOLVED]; the same as [startView],
     * The app taken over will not be launched if it has tasks on the home screen. Start as a shell first; if it fails (the page to be taken over requires permissions that the shell does not have, such as setting an alarm clock), issue ULTRON-PRO.
     * [asUltronPro]: Start as ULTRON-PRO (check ULTRON-PRO for permissions), check the screen and background startup by pressing the side (shell) from which it was issued, and it still falls on this screen.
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
     * Manual verification on real device (Android 14): Tasks can be moved in both directions between the virtual screen and the main screen. The tasks started by ULTRON-PRO are all root tasks.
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
     * Tasks left behind the home screen when the task ends: task number → key ([AppsAfterTask.keyOf]) and the noted moment. Move it back the next time ULTRON-PRO opens the same App ([resumeKept]).
     * After the user pulls it to the foreground, it belongs to the user and will no longer be moved or closed ([KeptTask.userTookOver]).
     * Only in memory: The assistant does not recognize it after restarting, and will still go to the startup entrance when opening it (the system will probably pull this background task over).
     */
    internal val kept = HashMap<Int, KeptTask>()

    /**
     * End of the task: Press [AppsAfterTask] to decide whether to keep each task on this screen, and move the remaining tasks to the back of the main screen, and then release this screen (with the screen
     * FLAG_DESTROY_CONTENT_ON_REMOVAL, the ones that have not been moved are turned off with the screen). Sequence: Determine whether to stay or leave → Move the ones that remain → Take another look at the ones that made a sound → Wait until they recede out of sight ([SettleBehind])
     * → Move the screen back while still visible → Release. The mute is restored by ULTRON-PRO after this, and the remaining apps will not suddenly make sounds during restoration.
     *
     * The method of moving to the end (all are original Android interfaces): first use WindowContainerTransaction.setHidden to hide the task,
     * Then moveRootTaskToDisplay to the home screen (the system always puts it at the top, and will not display it, take focus, or pause the page the user is using),
     * Then reorder to the end in the same transaction and unhide it. If it fails to hide or move itself, it will still be closed with the screen.
     *
     * Moving and finishing are done in [launchLock]; intermediate transitions (up to [SettleBehind.TIMEOUT_MS]) do not occupy the lock, and other tasks can still open the App.
     * During this period, any tasks that are brought to the screen by other tasks will no longer be taken care of; the remaining tasks will not be recorded in [kept] until the end, and [resumeKept] will not take them while waiting.
     */
    override fun finishDisplay(displayId: Int, keep: Array<String>?, close: Array<String>?): Bundle? {
        val sorting = synchronized(launchLock) {
            if (!ownDisplay(displayId)) return null
            sortAndMove(displayId, keep, close)
        }
        val settled = settleBehind(sorting.moved.mapTo(LinkedHashSet()) { it.task.id })
        return synchronized(launchLock) { closeOut(displayId, sorting, settled) }
    }

    /** The first paragraph of [finishDisplay]: the remaining ([moved]) has been moved to the home screen; [hidden] is unhidden after being moved. */
    internal class Sorting(
        val moved: MutableList<AppsAfterTask.Fate>,
        val closed: MutableList<String>,
        val notes: MutableSet<String>,
        val hidden: Set<Int>,
    )

    /** OK: Moved to the back of the home screen; HIDDEN: Moved, but the unhide was not completed and is still hidden; UNSUPPORTED: This system cannot be moved. */
    internal enum class Behind { OK, HIDDEN, UNSUPPORTED }

    internal val ownPackages: Set<String> by lazy {
        runCatching { context.packageManager.getPackagesForUid(allowedUid)?.toSet() }.getOrNull().orEmpty()
    }

    /** Record of main screen task: Agent starts watching before action, see [MainScreenWatch]. Only built (thread, task stack monitoring) when used for the first time. */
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

    /** The result of the latest key injection (the value of [KeyInjection]) is recorded in the injection entry of ShellInputOps.kt. */
    @Volatile internal var keyInjectResult = KeyInjection.UNKNOWN

    /** Before injecting keys, check whether the assistant has INJECT_EVENTS: some systems do not have it when the debugging security switch is turned off (#1107). */
    override fun keyInjectState(): Int {
        val r = keyInjectResult
        if (r != KeyInjection.UNKNOWN) return r
        val granted = runCatching {
            context.checkPermission(INJECT_EVENTS, Process.myPid(), Process.myUid()) == PackageManager.PERMISSION_GRANTED
        }.getOrDefault(true)
        return if (granted) KeyInjection.UNKNOWN else KeyInjection.NOT_GRANTED
    }

    // Keys, text, touch injections
    override fun injectKey(displayId: Int, keyCode: Int): Boolean = sendKey(displayId, keyCode)

    /** Ctrl+A / Ctrl+V on the own virtual screen, press and lift the modifier key at the same time; failure to release the modifier key will not judge the sent text as unsent. */
    override fun injectCtrlKey(displayId: Int, keyCode: Int): Int = sendCtrlKey(displayId, keyCode)

    override fun injectAsciiText(displayId: Int, taskId: Int, packageName: String, text: String): Int = sendAsciiText(displayId, taskId, packageName, text)

    override fun injectTap(displayId: Int, x: Int, y: Int): Boolean = sendTap(displayId, x, y)

    /**
     * One stroke of one finger: press, press [times] to move point by point, lift at the last point; each event is injected at its moment (the event time is that moment),
     * App sees the speed of the ULTRON-PRO schedule. Only the ULTRON-PRO screen is sent to the ULTRON-PRO itself. Pressing down did not inject successfully returns false (replacement of the caller to another route);
     * After pressing it, if the injection is not successful at any point halfway, continue to go down. Finally, be sure to lift it up again and do not keep pressing it with your finger.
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
     * `appops set <pkg> PLAY_AUDIO deny`; Record the original mode (drop the file at the same time) when muting for the first time, and restore it when canceling muting.
     * denyK instead of ignore:`ignore` just pressping the sound, App is still "playing" and still has audio focus, and will take away the sound of App (#483K/#228) that is playing at the front desk;
     * `deny` disables its audio, so it does not take focus. If it has not been set before, it will be restored to allow without writing default (see [AudioMuteLedger.restoreMode]).
     * If the command fails, false will be returned, and the original mode will not be recorded (the original value will not be changed if it cannot be read). Acts on the user where ULTRON-PRO is located (original share).
     */
    override fun setAudioMuted(packageName: String, muted: Boolean): Boolean = audioMuted(packageName, null, muted)

    /** With [setAudioMuted], the one that works with the [userId] user (diverse, job information); records are recorded separately by [AppAudioKey]. */
    override fun setAudioMutedInUser(packageName: String, userId: Int, muted: Boolean): Boolean {
        if (userId == myUser) return audioMuted(packageName, null, muted)
        return audioMuted(packageName, otherUser(userId) ?: return false, muted)
    }

    /** Restore the packages that could not be restored last time during startup (only the ones in the record are moved). */
    fun recoverMuted() {
        synchronized(muted) { muted.restoreAll(::writeRecorded) }
    }

    override fun getAudioMode(packageName: String): String? = audioMode(packageName, null)

    override fun getAudioModeInUser(packageName: String, userId: Int): String? {
        if (userId == myUser) return audioMode(packageName, null)
        return audioMode(packageName, otherUser(userId) ?: return null)
    }

    /** "default" (not set) is written as allow, the reason is the same as [AudioMuteLedger.restoreMode]. */
    override fun setAudioMode(packageName: String, mode: String): Boolean = audioMode(packageName, null, mode)

    override fun setAudioModeInUser(packageName: String, userId: Int, mode: String): Boolean {
        if (userId == myUser) return audioMode(packageName, null, mode)
        return audioMode(packageName, otherUser(userId) ?: return false, mode)
    }

    /**
     * In the App in [keys] (mute key, see [AppAudioKey]) and the App on the ULTRON-PRO screen [displayId], the one that is actually making sound at the moment (is playing and has not been muted for any reason,
     * See [AudiblePlayback] for rules). The system does not report the mute reason of the player (before Android 14) or is null when it cannot be read.
     */
    override fun audibleApps(displayId: Int, keys: Array<String>?): Array<String>? = try {
        audibleKeysOn(displayId, keys)
    } catch (t: Throwable) {
        UltronProLog.w(TAG, "cannot read audible apps", t)
        null
    }

    /** The second way when PLAY_AUDIO cannot be stopped: Set a mute curve for the player currently playing in this app; set at least one and return true. Remove it when restoring PLAY_AUDIO. */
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
     * The package (in the [userId] user) has a visible task on the main screen: the user is using it on the main screen. The silent tape is used, and it is silent, and it is silent
     * ULTRON-PRO will not be quiet. It will be better to use the silence than to use it when it is not visible.
     */
    override fun visibleOnMainScreen(packageName: String, userId: Int): Boolean =
        try {
            inUseOnMainScreen(packageName, userId)
        } catch (t: Throwable) {
            UltronProLog.e(TAG, "cannot inspect main-screen tasks", t)
            true
        }

    /**
     * It only works if you can read the user's clipboard: if you can't read it, you can't tell "unclear" or "informable but not visible" and you can't read it
     * Once overwritten, it cannot be restored. In this case, [CLIP_UNREADABLE] will be returned and the clipboard will remain as it is.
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
        // The process of the embedded assistant is not followed by the ULTRON-PRO, and the Binder may be taken: only ULTRON-PRO can call the interface method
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
     * This service is an in-house assistant to UserService at root: it is also root, and it is a root at Shizuku
     * In the entrance, the method when adbd is root is reduced to shell (see HelperProcess.relaunchAsShell). The handover is the same as wireless debugging.
     * This process cannot downgrade itself: Binder recognizes the identity when opening /dev/binder, and if the service is downgraded, it cannot be used again.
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

    /** The assistant process looks at the wish handed over by ULTRON-PRO (see [setRestoreWish]); after ULTRON-PRO dies, it decides whether to pull it up based on this. */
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
        // Only ULTRON-PRO own process debugging patches: other App pages are not here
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
            // What is handed over is the copied fd, this copy is turned off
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
        // The upper limit of injectStroke: points, number of milliseconds from pressing to lifting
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
        /** Cold startup was changed to normal start: App has a mission outside the screen of ULTRON-PRO. */
        const val START_OK_COLD_IGNORED = 4
        /** startView: No App can open this link. */
        const val START_UNRESOLVED = 5
        /** startView: The link is not allowed to be opened (see [ShellLinks]). */
        const val START_INVALID_LINK = 6
        /** This App is being used for other tasks on another screen of ULTRON-PRO. */
        const val START_IN_USE_BY_OTHER = 7
        /** startAppInUser: That user is not available (see [AppCopies]). */
        const val START_USER_NOT_ALLOWED = 8

        // Bundle of appCopyUsers
        const val KEY_COPY_USERS = "users"
        const val KEY_COPY_SUMMARY = "summary"
        // UserProperties.PROFILE_API_VISIBILITY_HIDDEN
        internal const val PROFILE_API_VISIBILITY_HIDDEN = 1

        //The result of setClipText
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
        // WindowConfiguration.ACTIVITY_TYPE_*: Desktop, recent tasks, assistant, etc. are other types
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
         * Flag used to create a virtual screen. When [trusted] is false, remove the items that rely on the trusted screen: some systems do not have a shell
         * ADD_TRUSTED_DISPLAY, bringing TRUSTED will be rejected by the system with SecurityException; OWN_DISPLAY_GROUP, ALWAYS_UNLOCKED
         * Same as OWN_FOCUS/STEAL_TOP_FOCUS_DISABLED only available for trusted screens. The remaining items have nothing to do with whether they are trustworthy or not, just as usual.
         */
        internal fun displayFlags(sdk: Int, trusted: Boolean, focusWindow: Boolean = false): Int {
            var flags = FLAG_PUBLIC or FLAG_OWN_CONTENT_ONLY or FLAG_SUPPORTS_TOUCH or
                FLAG_ROTATES_WITH_CONTENT or FLAG_DESTROY_CONTENT_ON_REMOVAL
            if (sdk >= Build.VERSION_CODES.TIRAMISU) {
                flags = flags or FLAG_TOUCH_FEEDBACK_DISABLED
                if (trusted) flags = flags or FLAG_TRUSTED or FLAG_OWN_DISPLAY_GROUP or FLAG_ALWAYS_UNLOCKED
            }
            // Only when OWN_FOCUS is launched on virtual screens, or when App or App opens their own new page, it becomes the "top-light screen" and then it is the first to start a new page
            //The focus window of the main screen is then cleared; STEAL_TOP_FOCUS_DISABLED (needs to have OWN_FOCUS and TRUSTED at the same time) so that it does not grab the focus of the main screen
            if (sdk >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE && trusted) {
                flags = flags or FLAG_OWN_FOCUS
                // Only temporary blank windows destroyed with bright screens can get top-level focus and the task screen remains isolated.
                if (!focusWindow) flags = flags or FLAG_STEAL_TOP_FOCUS_DISABLED
            }
            return flags
        }

        /**
         *Injection method. The key waits until the system decides who to vote to (WAIT_FOR_RESULT): When there is no window on the screen that can receive the key, the injection fails, and the caller will return to the shell command.
         * Or the failure of the report is no longer a "send or no" action; it is only waiting for the dispatch, not waiting for App to be processed, at most until the system's own injection is over.
         * Touching still does not wait (ASYNC): A stroke must be delivered point by point according to time, and waiting for delivery will disrupt the speed. [waitForFinish] (home screen unlock input) waits for the App to finish processing.
         */
        internal fun injectMode(key: Boolean, waitForFinish: Boolean): Int = when {
            waitForFinish -> INJECT_MODE_WAIT_FOR_FINISH
            key -> INJECT_MODE_WAIT_FOR_RESULT
            else -> INJECT_MODE_ASYNC
        }

        /**
         * A pair of press/lift: go [fallback] (shell command) only if the injection is not successful when the press is pressed; falling back after the press has been delivered will cause an extra complete click/key press.
         * At this time, only reissue is raised (retry once if failed).
         */
        internal inline fun sendPair(down: () -> Boolean, up: () -> Boolean, fallback: () -> Boolean): Boolean {
            if (!down()) return fallback()
            return up() || up()
        }

        /**
         * Is there a target uid for targeted injection? Directed injection overload (`injectInputEvent(event, mode, targetUid)`) is only available since Android 13.
         * Earlier, only non-directional injection was possible; the package name is missing or the uid resolves to negative (not installed), which is also considered non-directional.
         */
        internal fun resolveTargetUid(sdkInt: Int, packageName: String?, userId: Int, uidLookup: (String, Int) -> Int): Int? =
            if (sdkInt < 33 || packageName == null) null else uidLookup(packageName, userId).takeIf { it >= 0 }

        /** Only lack of permissions (SecurityException, such as the shell does not have ADD_TRUSTED_DISPLAY) is worth removing the trusted flag and trying again; other failures will still report an error. */
        internal fun retryWithoutTrust(t: Throwable): Boolean = t is SecurityException

        /** Injection is rejected by the system due to lack of permission: SecurityException is packaged in InvocationTargetException during reflection call, follow the cause to find it. */
        internal fun deniedByPermission(t: Throwable): Boolean = generateSequence(t) { it.cause }.any { it is SecurityException }

        // WindowManager.DISPLAY_IME_POLICY_LOCAL = 0, _FALLBACK_DISPLAY = 1, _HIDE = 2。
        // The real time (Anjo 14) measurement LOCAL: input method window after the virtual screen focus input box appears on the virtual screen, with the main screen focus unchanged and no HIDE required.
        internal const val IME_POLICY = 0

        // SystemUI engagement: Clipboard from shell does not show "repeated" floats (or otherwise will be loaded on the user's main screen)
        internal const val EXTRA_IS_SENSITIVE = "android.content.extra.IS_SENSITIVE" // ClipDescription.EXTRA_IS_SENSITIVE(API 33)
        internal const val EXTRA_SUPPRESS_CLIPBOARD_OVERLAY = "com.android.systemui.SUPPRESS_CLIPBOARD_OVERLAY"

        /**
         * A task (the package where the page is located [taskPackages], the user it belongs to [taskUser], if it cannot be read, it is null) is the share of [packageName] in the user of [userId].
         * When [userId] is empty, it does not matter which share it is; when the user of the task cannot read it, it counts (it is better to regard it as occupied than to risk disturbing the user).
         */
        internal fun sameCopy(taskPackages: Collection<String>, taskUser: Int?, packageName: String, userId: Int?): Boolean =
            packageName in taskPackages && (userId == null || taskUser == null || taskUser == userId)

        /** Parse `appops get <pkg> PLAY_AUDIO`: "PLAY_AUDIO: ignore; time=..." → "ignore"; not set → "default". */
        internal fun parsePlayAudioMode(output: String): String = AudioMuteLedger.parseSetMode(output) ?: "default"
    }
}
