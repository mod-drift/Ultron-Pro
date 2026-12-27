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

// Assistant services: app launch, links and sharing, system actions, alternate and multi-user, home pages
/**
 * Named with the shell package name IActivityTaskManager.startActivityAsUser([[ShellService.startActivityAsUser]), with [options] (which screen it falls on).
 * The system receives (result > = 0) as true; When rejecting, note the result code ([what] indicates which startup it was initiated), and return false. When the interface is unavailable, it is thrown and the caller returns to another path.
 */
/**
 * ActivityOptions for initiating to [displayId]. When the main screen is off, first wake up the group where the ULTRON-PRO screen is located (see [DisplayAwake.beforeUse]),
 * Otherwise, the app will fall on the sleeping screen and won't be able to tap after launching.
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
 * Pre-boot occupancy check: [onMain] is true (user uses it on the home screen)→ [START_IN_USE_ON_MAIN]; [packages] On another screen of the ULTRON-PRO
 * ([userId] When not empty, only look at the user list)→ [START_IN_USE_BY_OTHER]; None of them are null.
 * When the task status is unclear, it is [START_ERROR]: better not to start than to risk disturbing the user.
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

/** Among these packages that can receive links or system actions, one has a task on the home screen (see [ShellLinks.inUse]). */
internal fun ShellService.linkInUseOnMain(packages: List<String>): Boolean =
    ShellLinks.inUse(packages, tasksOn(Display.DEFAULT_DISPLAY).flatMap(::packagesOf).toSet())

/**
 * Start [1] (see [startApp]) in the [userId] user; Occupy only this one (package name + user).
 * [userId] is the original way when ULTRON-PRO is a user-installed user (USER_CURRENT, entry provided by the package manager); Other users first check the startup entry in that user list,
 * Then start with that user, and if the interface is unavailable, it will return `am start --user`.
 */
internal fun ShellService.start(displayId: Int, packageName: String, userId: Int): Int = synchronized(launchLock) {
    if (!ownDisplay(displayId)) return START_ERROR
    inUseCode(listOf(packageName), displayId, userId) { inUseOnMainScreen(packageName, userId) }?.let { return it }
    // The quest left from the last time is still behind the main screen: move the whole thing back, continue on that page, don't start a new one, start over
    if (resumeKept(displayId, packageName, userId)) return START_OK
    val intent = launchIntent(packageName, userId) ?: return START_NOT_FOUND
    intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    val options = launchOptions(displayId).toBundle()
    // Another user first takes the path to open the desktop icon: some systems first display "Which one to open with" when starting a program, but not the desktop path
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
 * Open another copy of the start page in user [[userId], just like on the desktop: ILauncherApps.startActivityAsUser(LauncherApps.startMainActivity
 * The rear interface), with the same [options] (the screen that boots to ULTRON-PRO). The system checks whether it can touch that user by calling it: the shell has cross-user permissions,
 * The package name also matches its own UID. If the interface is missing or rejected (thrown by error) and returns false, the caller switches to startActivityAsUser.
 */
internal fun ShellService.startAsLauncher(component: ComponentName, userId: Int, options: Bundle): Boolean = try {
    val la = launcherApps ?: throw IllegalStateException("no launcherapps service")
    val user = UserHandle.getUserHandleForUid(userId * PER_USER_RANGE)
    // From Android 11: (caller, callingPackage, callingFeatureId, component, sourceBounds, opts, user); Earlier, there was no callingFeatureId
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
 * Open intent:ULTRON-PRO for [packageName] and enter the package manager within its own user; Check that user's homepage in other users
 * (Hide the queryIntentActivitiesAsUser interface; if not possible, ask `cmd package query-activities --user`). Not found as null.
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

/** These packages contain tasks on another screen of ULTRON-PRO (not [displayId]): those are apps used by other tasks. [userId] When not empty, only look at the user list. */
internal fun ShellService.onOtherOwnDisplay(packages: Collection<String>, displayId: Int, userId: Int? = null): Boolean {
    val others = synchronized(displays) { displays.keys.toSet() } - displayId
    if (others.isEmpty()) return false
    val displayField = TASK_INFO.getField("displayId")
    return allTasks().any { t -> displayField.getInt(t) in others && packages.any { isCopy(t, it, userId) } }
}

/** The task is the [packageName] in the [userId] user (see rules in [sameCopy]). */
internal fun ShellService.isCopy(task: Any, packageName: String, userId: Int?): Boolean =
    sameCopy(packagesOf(task), runCatching { TASK_INFO.getField("userId").getInt(task) }.getOrNull(), packageName, userId)

/** [restartApp] works on the part of the user in the [userId]: only the tasks in that user, only the processes in that user, and the other in other users remain unchanged. */
internal fun ShellService.restart(displayId: Int, packageName: String, userId: Int): Int = synchronized(launchLock) {
    // Screens you didn't create yourself (including the main screen) should be left untouched, and the process must not be terminated first
    if (!ownDisplay(displayId)) return START_ERROR
    val decision = try {
        // Other tasks are being used on another screen of the ULTRON-PRO: never ending its process
        if (onOtherOwnDisplay(listOf(packageName), displayId, userId)) return START_IN_USE_BY_OTHER
        // Start from the beginning: the last task left behind the main screen was left by ULTRON-PRO itself. Close it first, so it doesn't count as a user's status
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
 * Users of this phone can read (hide interface reflections) by using the Android default UserInfo / UserProperties: tags, types, data groups, whether running, silent mode,
 * Whether to share media with the current user and whether to hide it from other apps. User list cannot be read as null; Leave blanks for items that cannot be read (count as not satisfactory, see [AppCopies]).
 */
@SuppressLint("PrivateApi")
internal fun ShellService.users(): List<AppCopies.User>? {
    val um = runCatching { context.getSystemService(UserManager::class.java) }.getOrNull()
        ?: UserManager::class.java.getMethod("get", Context::class.java).invoke(null, context) as UserManager
    val list = (runCatching { um.javaClass.getMethod("getAliveUsers").invoke(um) }.getOrNull()
        ?: runCatching { um.javaClass.getMethod("getUsers").invoke(um) }.getOrNull()) as? List<*> ?: return null
    val info = Class.forName("android.content.pm.UserInfo")
    // The system gives the tag its own name (the same UserInfo.flagsToString used by dumpsys user, including the system-defined tag); If reflection fails, read dumpsys user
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
            // The parentId in dumpsys is the data group (written only when not itself or "not in the group"); Read it and bring it along with you
            parentId = group.takeIf { it != id && it != AppCopies.NO_PROFILE_GROUP } ?: if (flagsToString == null) dumped[id]?.parentId else null,
        )
    }
}

/** The result of flagsToString (e.g., "CLONED_PROFILE|). FULL| INITIALIZED", some versions use curly brackets) to split into a name. */
internal fun ShellService.flagNames(s: String): List<String> = s.trim('{', '}', ' ').split('|', ' ', ',').map(String::trim).filter(String::isNotEmpty)

/**
 * As a shell, open the ULTRON-PRO compatibility self-check page ([SystemIntents.OWN_PAGE_CLASS]) to this screen, taking the same path as [startApp].
 * (startActivityAsUser with setLaunchDisplayId, if not possible, returns `am start --display`). That page only applies to those holding INTERACT_ACROSS_USERS_FULL
 * Caller side open (shell available, regular apps do not); Shell startup is not restricted by background startup pages. The package name must be ULTRON-PRO's own; no other components should be opened.
 */
internal fun ShellService.startOwnPage(displayId: Int, intent: Intent): Int {
    val component = intent.component ?: return START_INVALID_LINK
    val mine = runCatching { context.packageManager.getPackagesForUid(allowedUid)?.toList() }.getOrNull().orEmpty()
    // Only ULTRON-PRO can access this service; Package name verification again (if ULTRON-PRO package name cannot be found, only the class name is recognized)
    if (component.className != SystemIntents.OWN_PAGE_CLASS || (mine.isNotEmpty() && component.packageName !in mine)) return START_INVALID_LINK
    // Each time, you open a page from the beginning: the old page and its tasks are cleared, and the new one is always at the top of the ULTRON-PRO screen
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
 * Pages that can accept [intent], (package name, full class name). If the system interface cannot be found on this side, it should instead ask the system service (see [ActivityQuery]); If none work, it is null.
 * [type] is the data type of intent (to be provided separately in the command).
 */
internal fun ShellService.activitiesFor(intent: Intent, type: String?): List<Pair<String, String>>? = try {
    // Pages that haven't been exported can be found but won't launch (when searching with package names, they will mix in, like Taobao's search results pages): Assume no one has taken it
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

/** [ShellService.startView] implementation. */
internal fun ShellService.launchView(displayId: Int, action: String?, uri: String?, packageName: String?): Int = synchronized(launchLock) {
    if (!ownDisplay(displayId)) return START_ERROR
    ShellLinks.refuse(action, uri, packageName)?.let { return it }
    val intent = Intent(action ?: Intent.ACTION_VIEW).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    uri?.let { intent.data = Uri.parse(it) }
    packageName?.let { intent.setPackage(it) }
    // Web-based links are only handed over to pages that declare that they can be accessed from the link and do not touch the app's internal pages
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

/** [ShellService.startShare] implementation. */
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

/** [ShellService.startShareFile] implementation. */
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

/** [ShellService.startSystemAction] implementation. */
internal fun ShellService.launchSystemAction(displayId: Int, intent: Intent, asUltronPro: PendingIntent?): Int = synchronized(launchLock) {
    if (!ownDisplay(displayId)) return START_ERROR
    // ULTRON-PRO's own compatibility self-check page: open directly to this screen as a shell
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
    // Starting from Android 14, the sender of a PendingIntent must explicitly state that it is allowed to launch the page from the background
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
