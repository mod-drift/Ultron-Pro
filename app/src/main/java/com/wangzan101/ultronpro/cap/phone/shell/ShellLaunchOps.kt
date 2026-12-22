package com.wangzan101.ultronpro.cap.phone.shell

import com.wangzan101.ultronpro.diag.UltronProLog
import android.annotation.SuppressLint
import android.app.ActivityOptions
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.UserHandle
import android.os.UserManager
import android.view.Display
import com.wangzan101.ultronpro.core.screen.uistate.AppCopies
import com.wangzan101.ultronpro.cap.phone.shell.ShellService.Companion.TAG
import com.wangzan101.ultronpro.cap.phone.shell.ShellService.Companion.PER_USER_RANGE
import com.wangzan101.ultronpro.cap.phone.shell.ShellService.Companion.START_OK
import com.wangzan101.ultronpro.cap.phone.shell.ShellService.Companion.START_IN_USE_ON_MAIN
import com.wangzan101.ultronpro.cap.phone.shell.ShellService.Companion.START_NOT_FOUND
import com.wangzan101.ultronpro.cap.phone.shell.ShellService.Companion.START_ERROR
import com.wangzan101.ultronpro.cap.phone.shell.ShellService.Companion.START_OK_COLD_IGNORED
import com.wangzan101.ultronpro.cap.phone.shell.ShellService.Companion.START_INVALID_LINK
import com.wangzan101.ultronpro.cap.phone.shell.ShellService.Companion.START_IN_USE_BY_OTHER
import com.wangzan101.ultronpro.cap.phone.shell.ShellService.Companion.START_UNRESOLVED
import com.wangzan101.ultronpro.cap.phone.shell.ShellService.Companion.PROFILE_API_VISIBILITY_HIDDEN
import com.wangzan101.ultronpro.cap.phone.shell.ShellService.Companion.TASK_INFO
import com.wangzan101.ultronpro.cap.phone.shell.ShellService.Companion.USER_CURRENT
import com.wangzan101.ultronpro.cap.phone.shell.ShellService.Companion.sameCopy

// Assistant services: start-up applications, links and sharing, system actions, splits and multiple users, home page
/**
 * Call IActivityTaskManager.startActivityAsUser([ShellService.startActivityAsUser]) with the shell package name, with [options] (which screen it falls on).
 * If the system accepts (result >= 0), it is true; when it is rejected, record the result code ([what] indicates which time it was started) and return false. Thrown when the interface is unavailable, and the caller will fall back to another way.
 */
/**
 * Go to [displayId] to launch ActivityOptions. When the main screen is off, wake up the group where the ULTRON-PRO screen is located first (see [DisplayAwake.beforeUse]),
 * Otherwise, the app will fall on the sleeping screen and cannot be clicked after it is launched.
 */
internal fun ShellService.launchOptions(displayId: Int): ActivityOptions {
    awake.beforeUse(displayId)
    return ActivityOptions.makeBasic().setLaunchDisplayId(displayId)
}

internal fun ShellService.startAsShell(intent: Intent, resolvedType: String?, options: Bundle, userId: Int, what: String): Boolean {
    // (caller, callingPackage, callingFeatureId, intent, resolvedType, resultTo, resultWho,
    //  requestCode, flags, profilerInfo, options, userId)
    val result = startActivityAsUser.invoke(
        taskManager, null, ShellContext.SHELL_PACKAGE, null, intent, resolvedType, null, null,
        0, 0, null, options, userId,
    ) as Int
    if (result < 0) UltronProLog.w(TAG, "startActivityAsUser($what) -> $result")
    return result >= 0
}

/**
 * Occupancy check before startup: [onMain] is true (user is using it on the main screen) → [START_IN_USE_ON_MAIN]; [packages] on another screen of ULTRON-PRO
 * (When [userId] is not empty, only look at that user) → [START_IN_USE_BY_OTHER]; None of them are null.
 * [START_ERROR] when the task status cannot be clearly seen: It is better not to start than to risk disturbing the user.
 */
internal inline fun ShellService.inUseCode(packages: Collection<String>, displayId: Int, userId: Int? = null, onMain: () -> Boolean): Int? = try {
    when {
        onMain() -> START_IN_USE_ON_MAIN
        onOtherOwnDisplay(packages, displayId, userId) -> START_IN_USE_BY_OTHER
        else -> null
    }
} catch (t: Throwable) {
    UltronProLog.e(TAG, "cannot inspect main-screen tasks", t)
    START_ERROR
}

/** Among these packages that can receive links or system actions, one has tasks on the home screen (see [ShellLinks.inUse] for rules). */
internal fun ShellService.linkInUseOnMain(packages: List<String>): Boolean =
    ShellLinks.inUse(packages, tasksOn(Display.DEFAULT_DISPLAY).flatMap(::packagesOf).toSet())

/**
 * Start [packageName] in the user share [userId] (see [startApp]); only look at this share (package name + user) for occupation.
 * [userId] is started as it was when ULTRON-PRO was used by its own user (USER_CURRENT, package manager's access); other users start by checking the access in that user's first contact
 * Start with that user again, and return to `am start --user` when the interface is unavailable.
 */
internal fun ShellService.start(displayId: Int, packageName: String, userId: Int): Int = synchronized(launchLock) {
    if (!ownDisplay(displayId)) return START_ERROR
    inUseCode(listOf(packageName), displayId, userId) { inUseOnMainScreen(packageName, userId) }?.let { return it }
    // The task left behind from the last task is still behind the main screen: move the whole thing back and continue on that page without opening another one and starting from the beginning.
    if (resumeKept(displayId, packageName, userId)) return START_OK
    val intent = launchIntent(packageName, userId) ?: return START_NOT_FOUND
    intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    val options = launchOptions(displayId).toBundle()
    // The other user's first path to the desktop opening the icon: some systems start with another "which one to open" and the desktop is not
    val component = intent.component
    if (userId != myUser && component != null && startAsLauncher(component, userId, options)) return START_OK
    val ok = try {
        startAsShell(intent, null, options, if (userId == myUser) USER_CURRENT else userId, "$packageName, user $userId")
    } catch (t: Throwable) {
        UltronProLog.w(TAG, "startActivityAsUser unavailable, falling back to am start", t)
        val component = intent.component?.flattenToShortString() ?: return START_NOT_FOUND
        val user = if (userId == myUser) emptyArray() else arrayOf("--user", "$userId")
        exec("am", "start", *user, "--display", "$displayId", "-n", component) == 0
    }
    if (ok) START_OK else START_ERROR
}

/**
 * Open the launch page [component] in another user [userId] like a desktop:ILauncherApps.startActivityAsUser(LauncherApps.startMainActivity
 * interface on the back), with the same [options] (boot into the ULTRON-PRO screen). On the system side, press the calling party to check whether that user can be accessed: the shell has cross-user permissions.
 * The package name also matches your uid. If the interface does not exist or is rejected (throws an error), false is returned, and the caller changes to startActivityAsUser.
 */
internal fun ShellService.startAsLauncher(component: ComponentName, userId: Int, options: Bundle): Boolean = try {
    val la = launcherApps ?: throw IllegalStateException("no launcherapps service")
    val user = UserHandle.getUserHandleForUid(userId * PER_USER_RANGE)
    // Andre 11 rises: (caller, callingPackage, callingFeatureId, component, sourceBounds, opts, user); sooner than ever
    val m = la.javaClass.methods.first { it.name == "startActivityAsUser" && it.parameterTypes.size in 6..7 && ComponentName::class.java in it.parameterTypes }
    val args: Array<Any?> = if (m.parameterTypes.size == 7) arrayOf(null, ShellContext.SHELL_PACKAGE, null, component, null, options, user)
    else arrayOf(null, ShellContext.SHELL_PACKAGE, component, null, options, user)
    m.invoke(la, *args)
    true
} catch (t: Throwable) {
    UltronProLog.w(TAG, "launcher-style start of ${component.flattenToShortString()} in user $userId failed", t)
    false
}

/**
 * Open [packageName] with a intent:ULTRON-PRO user who owns the package manager's access; other users check the user's startup page
 * (Hidden interface queryIntentActivitiesAsUser, if not, ask `cmd package query-activities --user`). If not found, it is null.
 */
@SuppressLint("PrivateApi")
internal fun ShellService.launchIntent(packageName: String, userId: Int): Intent? {
    if (userId == myUser) return context.packageManager.getLaunchIntentForPackage(packageName)
    val query = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setPackage(packageName)
    val found = try {
        val pm = context.packageManager
        val m = pm.javaClass.getMethod("queryIntentActivitiesAsUser", Intent::class.java, Int::class.javaPrimitiveType, Int::class.javaPrimitiveType)
        (m.invoke(pm, query, 0, userId) as List<*>).filterIsInstance<ResolveInfo>().map { it.activityInfo.packageName to it.activityInfo.name }
    } catch (t: Throwable) {
        UltronProLog.w(TAG, "queryIntentActivitiesAsUser failed, asking the package service", t)
        val args = ActivityQuery.args(Intent.ACTION_MAIN, category = Intent.CATEGORY_LAUNCHER, packageName = packageName, user = "$userId")
        sh(*args.toTypedArray()).takeIf { it.first == 0 }?.second?.let(ActivityQuery::parse)
    }
    val (pkg, cls) = found?.firstOrNull { it.first == packageName } ?: return null
    return Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setComponent(ComponentName(pkg, cls))
}

/** These packages contain tasks on another screen of ULTRON-PRO (not [displayId]): that is the App being used by other tasks. When [userId] is not empty, only look at that user. */
internal fun ShellService.onOtherOwnDisplay(packages: Collection<String>, displayId: Int, userId: Int? = null): Boolean {
    val others = synchronized(displays) { displays.keys.toSet() } - displayId
    if (others.isEmpty()) return false
    val displayField = TASK_INFO.getField("displayId")
    return allTasks().any { t -> displayField.getInt(t) in others && packages.any { isCopy(t, it, userId) } }
}

/** The task is the share of [packageName] in the user of [userId] (see [sameCopy] for rules). */
internal fun ShellService.isCopy(task: Any, packageName: String, userId: Int?): Boolean =
    sameCopy(packagesOf(task), runCatching { TASK_INFO.getField("userId").getInt(task) }.getOrNull(), packageName, userId)

/** [restartApp] acts on the share in the user [userId]: only see the tasks of this share, only end the process in this user, and the other copy installed in other users will not be moved. */
internal fun ShellService.restart(displayId: Int, packageName: String, userId: Int): Int = synchronized(launchLock) {
    // Screens (including the main screen) that are not built by yourself will not move, let alone end the process first.
    if (!ownDisplay(displayId)) return START_ERROR
    val decision = try {
        // The other task is using it on the other screen: never end its process
        if (onOtherOwnDisplay(listOf(packageName), displayId, userId)) return START_IN_USE_BY_OTHER
        // To start from the top: The last job left behind the main screen was left by ULTRON-PRO. Turn it off, not the user's status
        dropKept(packageName, userId)
        val displayField = TASK_INFO.getField("displayId")
        val taskDisplays = allTasks().filter { isCopy(it, packageName, userId) }.map { displayField.getInt(it) }
        ColdStart.decide(taskDisplays, displayId, inUseOnMainScreen(packageName, userId))
    } catch (t: Throwable) {
        UltronProLog.e(TAG, "cannot inspect tasks", t)
        return START_ERROR
    }
    if (launchIntent(packageName, userId) == null) return START_NOT_FOUND
    when (decision) {
        ColdStart.IN_USE -> START_IN_USE_ON_MAIN
        ColdStart.WARM -> start(displayId, packageName, userId).let { if (it == START_OK) START_OK_COLD_IGNORED else it }
        ColdStart.RESTART -> {
            val user = if (userId == myUser) "current" else "$userId"
            if (exec("am", "force-stop", "--user", user, packageName) != 0) return START_ERROR
            start(displayId, packageName, userId)
        }
    }
}

/**
 * Users of this mobile phone can read the original Android UserInfo / UserProperties (hide interface reflection): tag, type, data group, whether it is running, quiet mode,
 * Whether to share media with the current user and hide it from other apps. The user list that cannot be read is null; the single item that cannot be read is left blank (calculated as unsatisfactory, see [AppCopies]).
 */
@SuppressLint("PrivateApi")
internal fun ShellService.users(): List<AppCopies.User>? {
    val um = runCatching { context.getSystemService(UserManager::class.java) }.getOrNull()
        ?: UserManager::class.java.getMethod("get", Context::class.java).invoke(null, context) as UserManager
    val list = (runCatching { um.javaClass.getMethod("getAliveUsers").invoke(um) }.getOrNull()
        ?: runCatching { um.javaClass.getMethod("getUsers").invoke(um) }.getOrNull()) as? List<*> ?: return null
    val info = Class.forName("android.content.pm.UserInfo")
    // System name for tag (the same UserInfo.flagsToString with system custom tags) used by the system; read dumpsys user when reflection is not working
    val flagsToString = runCatching { info.getMethod("flagsToString", Int::class.javaPrimitiveType) }.getOrNull()
    val dumped by lazy { sh("dumpsys", "user").takeIf { it.first == 0 }?.second?.let(AppCopies::parseDumpsys).orEmpty() }
    return list.filterNotNull().map { u ->
        val id = info.getField("id").getInt(u)
        val flags = info.getField("flags").getInt(u)
        val handle = UserHandle.getUserHandleForUid(id * PER_USER_RANGE)
        val props = runCatching { um.javaClass.getMethod("getUserProperties", UserHandle::class.java).invoke(um, handle) }.getOrNull()
        fun prop(name: String): Any? = props?.let { p -> runCatching { p.javaClass.getMethod(name).invoke(p) }.getOrNull() }
        val names = flagsToString?.let { m -> runCatching { (m.invoke(null, flags) as? String)?.let(::flagNames) }.getOrNull() }
            ?: dumped[id]?.flagNames
        val group = runCatching { info.getField("profileGroupId").getInt(u) }.getOrDefault(AppCopies.NO_PROFILE_GROUP)
        val running = runCatching { um.isUserRunning(handle) }.getOrDefault(false)
        AppCopies.User(
            id = id,
            flags = flags,
            type = runCatching { info.getField("userType").get(u) as? String }.getOrNull(),
            profileGroupId = group,
            running = running,
            unlocked = running && runCatching { um.isUserUnlocked(handle) }.getOrDefault(false),
            quiet = runCatching { um.isQuietModeEnabled(handle) }.getOrDefault(false),
            mediaShared = prop("isMediaSharedWithParent") as? Boolean,
            hidden = (prop("getProfileApiVisibility") as? Int)?.let { it == PROFILE_API_VISIBILITY_HIDDEN },
            flagNames = names,
            // parentId from dumpsys is a reference group (not written by itself or "not in the group"); read together
            parentId = group.takeIf { it != id && it != AppCopies.NO_PROFILE_GROUP } ?: if (flagsToString == null) dumped[id]?.parentId else null,
        )
    }
}

/** The result of flagsToString (such as "CLONED_PROFILE|FULL|INITIALIZED", some versions have curly brackets) is split into names. */
internal fun ShellService.flagNames(s: String): List<String> = s.trim('{', '}', ' ').split('|', ' ', ',').map(String::trim).filter(String::isNotEmpty)

/**
 * Opens the KK1KT compatibility self-check page ([SystemIntents.OWN_PAGE_CLASS]) as shell to this screen, the same path as [startApp]
 * (startActivityAsUser has setLaunchDisplayId, if not, return `am start --display`). That page is only for those with INTERACT_ACROSS_USERS_FULL
 * The caller is open (shell yes, normal App no); the start-up of shell is not restricted by the background start-up page. The package name must be ULTRON-PRO itself, and none of the other components will be open.
 */
internal fun ShellService.startOwnPage(displayId: Int, intent: Intent): Int {
    val component = intent.component ?: return START_INVALID_LINK
    val mine = runCatching { context.packageManager.getPackagesForUid(allowedUid)?.toList() }.getOrNull().orEmpty()
    // Only ULTRON-PRO is transferred to this service; package name is rechecked (only class name is recognized if ULTRON-PRO 's package name cannot be traced)
    if (component.className != SystemIntents.OWN_PAGE_CLASS || (mine.isNotEmpty() && component.packageName !in mine)) return START_INVALID_LINK
    // Every time we start a page from the top: the old page is cleared with its mission. The new one must be on top of the ULTRON-PRO screen
    val page = Intent().setComponent(component).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
    val options = launchOptions(displayId).toBundle()
    val ok = try {
        startAsShell(page, null, options, USER_CURRENT, "own page")
    } catch (t: Throwable) {
        UltronProLog.w(TAG, "startActivityAsUser unavailable, falling back to am start", t)
        exec("am", "start", "--display", "$displayId", "--activity-clear-task", "-n", component.flattenToShortString()) == 0
    }
    return if (ok) START_OK else START_ERROR
}

/**
 * Pages that can receive [intent], (package name, complete class name). If the system interface cannot be found on this side, ask the system service instead (see [ActivityQuery]); if neither is possible, it will be null.
 * [type] is the data type of the intent (to be given separately in the command).
 */
internal fun ShellService.activitiesFor(intent: Intent, type: String?): List<Pair<String, String>>? = try {
    // It's not working without a page check
    context.packageManager.queryIntentActivities(intent, PackageManager.MATCH_DEFAULT_ONLY)
        .filter { it.activityInfo.exported }
        .map { it.activityInfo.packageName to it.activityInfo.name }
} catch (t: Throwable) {
    UltronProLog.w(TAG, "queryIntentActivities failed, asking the package service", t)
    val args = ActivityQuery.args(intent.action!!, type, intent.dataString, intent.categories?.firstOrNull(), intent.`package`)
    sh(*args.toTypedArray()).takeIf { it.first == 0 }?.second?.let(ActivityQuery::parse)
        .also { if (it == null) UltronProLog.e(TAG, "cannot resolve ${intent.action}") }
}

internal fun ShellService.packagesOf(task: Any): List<String> = listOf("baseActivity", "topActivity").mapNotNull {
    (TASK_INFO.getField(it).get(task) as? ComponentName)?.packageName
}

/** Implementation of [ShellService.startView]. */
internal fun ShellService.launchView(displayId: Int, action: String?, uri: String?, packageName: String?): Int = synchronized(launchLock) {
    if (!ownDisplay(displayId)) return START_ERROR
    ShellLinks.refuse(action, uri, packageName)?.let { return it }
    val intent = Intent(action ?: Intent.ACTION_VIEW).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    uri?.let { intent.data = Uri.parse(it) }
    packageName?.let { intent.setPackage(it) }
    // Web-based links to declared pages open without touching the internal pages of App
    if (action == null) intent.addCategory(Intent.CATEGORY_BROWSABLE)
    val candidates = activitiesFor(intent, null) ?: return START_ERROR
    if (candidates.isEmpty()) return START_UNRESOLVED
    val handlers = candidates.map { it.first }.distinct()
    inUseCode(handlers, displayId) { linkInUseOnMain(handlers) }?.let { return it }
    candidates.singleOrNull()?.let { (pkg, cls) -> intent.component = ComponentName(pkg, cls) }
    val options = launchOptions(displayId).toBundle()
    val ok = try {
        startAsShell(intent, null, options, USER_CURRENT, "link")
    } catch (t: Throwable) {
        UltronProLog.w(TAG, "startActivityAsUser unavailable, falling back to am start", t)
        val target = intent.component?.let { listOf("-n", it.flattenToShortString()) }
            ?: (listOf("-a", intent.action!!) + listOfNotNull(uri?.let { "-d" }, uri) + listOfNotNull(packageName?.let { "-p" }, packageName) +
                (if (action == null) listOf("-c", Intent.CATEGORY_BROWSABLE) else emptyList()))
        exec("am", "start", "--display", "$displayId", *target.toTypedArray()) == 0
    }
    if (ok) START_OK else START_ERROR
}

/** Implementation of [ShellService.startShare]. */
internal fun ShellService.launchShare(displayId: Int, packageName: String, text: String): Int = synchronized(launchLock) {
    if (!ownDisplay(displayId)) return START_ERROR
    val intent = ShareIntent.of(packageName, text)
    val candidates = activitiesFor(intent, ShareIntent.TYPE) ?: return START_ERROR
    if (candidates.isEmpty()) return START_UNRESOLVED
    inUseCode(listOf(packageName), displayId) { inUseOnMainScreen(packageName) }?.let { return it }
    candidates.singleOrNull()?.let { (pkg, cls) -> intent.component = ComponentName(pkg, cls) }
    val options = launchOptions(displayId).toBundle()
    val ok = try {
        startAsShell(intent, ShareIntent.TYPE, options, USER_CURRENT, "share")
    } catch (t: Throwable) {
        UltronProLog.w(TAG, "startActivityAsUser unavailable, falling back to am start", t)
        exec(*ShareIntent.amArgs(displayId, packageName, text, intent.component?.flattenToShortString()).toTypedArray()) == 0
    }
    if (ok) START_OK else START_ERROR
}

/** Implementation of [ShellService.startShareFile]. */
internal fun ShellService.launchShareFile(displayId: Int, packageName: String, uri: String, mime: String, text: String): Int = synchronized(launchLock) {
    if (!ownDisplay(displayId)) return START_ERROR
    val target = Uri.parse(uri)
    val intent = ShareIntent.ofFile(packageName, target, mime, text)
    val candidates = activitiesFor(intent, mime) ?: return START_ERROR
    if (candidates.isEmpty()) return START_UNRESOLVED
    inUseCode(listOf(packageName), displayId) { inUseOnMainScreen(packageName) }?.let { return it }
    candidates.singleOrNull()?.let { (pkg, cls) -> intent.component = ComponentName(pkg, cls) }
    val options = launchOptions(displayId).toBundle()
    val ok = try {
        startAsShell(intent, mime, options, USER_CURRENT, "share file")
    } catch (t: Throwable) {
        UltronProLog.w(TAG, "startActivityAsUser unavailable, falling back to am start", t)
        exec(*ShareIntent.amArgsFile(displayId, packageName, target, mime, text, intent.component?.flattenToShortString()).toTypedArray()) == 0
    }
    if (ok) START_OK else START_ERROR
}

/** Implementation of [ShellService.startSystemAction]. */
internal fun ShellService.launchSystemAction(displayId: Int, intent: Intent, asUltronPro: PendingIntent?): Int = synchronized(launchLock) {
    if (!ownDisplay(displayId)) return START_ERROR
    // ULTRON-PRO own compatible self-check page: Open directly to this screen as shell
    if (intent.component?.className == SystemIntents.OWN_PAGE_CLASS) return startOwnPage(displayId, intent)
    if (!SystemIntents.allowed(intent.action, intent.dataString)) return START_INVALID_LINK
    intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    val candidates = activitiesFor(intent, intent.type) ?: return START_ERROR
    if (candidates.isEmpty()) return START_UNRESOLVED
    val handlers = candidates.map { it.first }.distinct()
    inUseCode(handlers, displayId) { linkInUseOnMain(handlers) }?.let { return it }
    val options = launchOptions(displayId)
    val asShell = try {
        startAsShell(intent, intent.type, options.toBundle(), USER_CURRENT, "${intent.action}")
    } catch (t: Throwable) {
        UltronProLog.w(TAG, "startActivityAsUser(${intent.action}) refused as shell", t)
        false
    }
    if (asShell) return START_OK
    if (asUltronPro == null) return START_ERROR
    // Anzor 14 from PendingIntent sent a message to allow it to start the page from the backstage
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
        options.setPendingIntentBackgroundActivityStartMode(ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED)
    }
    return try {
        asUltronPro.send(context, 0, null, null, null, null, options.toBundle())
        START_OK
    } catch (t: Throwable) {
        UltronProLog.w(TAG, "sending ${intent.action} as ULTRON-PRO failed", t)
        START_ERROR
    }
}
