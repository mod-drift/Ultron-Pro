package com.wangzan101.ultronpro.cap.phone.a11y

import android.content.Intent
import android.os.SystemClock
import android.util.Log
import android.view.KeyEvent
import com.wangzan101.ultronpro.core.screen.uistate.ActionResult
import com.wangzan101.ultronpro.core.screen.uistate.AppWait
import com.wangzan101.ultronpro.core.screen.uistate.LaunchChooser
import com.wangzan101.ultronpro.cap.phone.shell.ShellService
import com.wangzan101.ultronpro.media.ShareableFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/**
 * Open App / Share / Link: Launch to the virtual screen, wait for it to go to the front end, and when the system asks which option to open, select which one.
 * Fields and methods sharing [AndroidScreen] are accessed by reference after [[screen].
 */
internal class AppOpening(private val screen: AndroidScreen) {

    suspend fun openApp(packageName: String, cold: Boolean): ActionResult = open(packageName, null, cold)

    /**
     * Open the one installed in another user [userId] (the caller first checked [appCopies]): before starting the built-in assistant, check again to see if that user can use it again,
     * It cannot be used as a copy_not_found; Occupancy and cold start are only considered in this one. [userId] is the value of ULTRON-PRO's own user when equal to [openApp].
     */
    suspend fun openAppCopy(packageName: String, userId: Int, cold: Boolean): ActionResult =
        open(packageName, userId.takeIf { it != AndroidScreen.myUser }, cold)

    /**
     * Wait for other tasks to release [packageName] (when the model opens it, wait is enabled): Releasing means it is no longer on the other screen, and there are no other tasks occupied in the occupancy register.
     * It only makes sense when doing parallel tasks; otherwise, there is no other task to compete with.
     */
    suspend fun awaitAppFree(packageName: String, userId: Int?, timeoutMs: Long): AppWait {
        if (!screen.checkOtherTasks) return AppWait.Unsupported
        val user = userId?.takeIf { it != AndroidScreen.myUser }
        return screen.awaitApp(packageName, user, timeoutMs) {
            withContext(Dispatchers.IO) { !onOtherDisplay(packageName, user) && screen.appFree(packageName, user) }
        }
    }

    /** This package (the [user] one) is currently open on another screen of the ULTRON-PRO (in the hands of another task). */
    internal fun onOtherDisplay(packageName: String, user: Int?): Boolean {
        val other = runCatching { if (user == null) screen.shell.displayOfPackage(packageName) else screen.shell.displayOfPackageInUser(packageName, user) }.getOrDefault(-1)
        return other >= 0 && other != screen.display.current?.displayId
    }

    /** [openApp] / [[openAppCopy] common part; [user] To be empty is the original portion. */
    internal suspend fun open(packageName: String, user: Int?, cold: Boolean): ActionResult = withContext(Dispatchers.IO) {
        // The same app cannot be on two screens at the same time: the system will move the entire task over, effectively taking it from another task. Loaded with two portions, each is considered its own
        if (screen.checkOtherTasks) {
            if (onOtherDisplay(packageName, user)) return@withContext AndroidScreen.IN_USE_BY_OTHER
            if (!(if (user == null) screen.reserve(packageName) else screen.reserveCopy(packageName, user))) return@withContext AndroidScreen.IN_USE_BY_OTHER
        }
        // The topmost window before opening: only the selection box that appears after opening it may be triggered by this opening (if not selected last time and reopened again, it remains the same selection box).
        val before = if (screen.hasDisplay) screen.topWindowPackage().takeIf { it != screen.chooserPackage } else null
        val id = screen.display.get().displayId
        // Image freshness is calculated from this startup: subsequent screenshots and only frames that have arrived after this one (see FrameFreshness)
        val startedAt = System.nanoTime()
        screen.beforeOpen(packageName, user)
        fun launch() = when {
            user != null -> screen.shell.startAppInUser(id, packageName, user, cold)
            cold -> screen.shell.restartApp(id, packageName)
            else -> screen.shell.startApp(id, packageName)
        }
        var code = launch()
        val retryUntil = SystemClock.uptimeMillis() + AndroidScreen.IN_USE_RETRY_MS
        while (code == ShellService.START_IN_USE_ON_MAIN && SystemClock.uptimeMillis() < retryUntil) {
            delay(AndroidScreen.IN_USE_POLL_MS)
            code = launch()
        }
        if (code != ShellService.START_OK && code != ShellService.START_OK_COLD_IGNORED) screen.notOpened(packageName, user)
        when (code) {
            ShellService.START_OK, ShellService.START_OK_COLD_IGNORED -> Unit
            ShellService.START_IN_USE_ON_MAIN -> return@withContext ActionResult.Failed("app_in_use_by_user")
            ShellService.START_IN_USE_BY_OTHER -> return@withContext AndroidScreen.IN_USE_BY_OTHER
            ShellService.START_NOT_FOUND -> return@withContext ActionResult.Failed("app_not_found")
            ShellService.START_USER_NOT_ALLOWED -> return@withContext ActionResult.Failed(AndroidScreen.COPY_NOT_FOUND)
            else -> return@withContext ActionResult.Failed("launch_failed")
        }
        // The same app may only return to an existing static page without a new frame; the old frame remains the current frame; Cold starts, another user, or app changes must wait for new frames.
        val needsNewFrame = cold || user != null || before != packageName
        awaitOpened(packageName, before, hint = if (code == ShellService.START_OK_COLD_IGNORED) AndroidScreen.HINT_COLD_IGNORED else null, user = user,
            launchedAt = if (needsNewFrame) startedAt else 0L)
    }

    /**
     * Share text to [packageName]: just like [[openApp], only create the screen the first time you use it; if the user is on the home screen and don't open it, after opening it you wait for it to go to the foreground.
     * The system asked which one to open. This app does not accept text sharing as cannot_share. Only open the share page; whether to send or not is the model click on that page.
     */
    suspend fun shareText(packageName: String, text: String): ActionResult = withContext(Dispatchers.IO) {
        if (screen.checkOtherTasks) {
            val other = runCatching { screen.shell.displayOfPackage(packageName) }.getOrDefault(-1)
            if (other >= 0 && other != screen.display.current?.displayId) return@withContext AndroidScreen.IN_USE_BY_OTHER
            if (!screen.reserve(packageName)) return@withContext AndroidScreen.IN_USE_BY_OTHER
        }
        val before = if (screen.hasDisplay) screen.topWindowPackage().takeIf { it != screen.chooserPackage } else null
        val id = screen.display.get().displayId
        val startedAt = System.nanoTime()
        screen.beforeOpen(packageName, null)
        val code = runCatching { screen.shell.startShare(id, packageName, text) }.getOrDefault(ShellService.START_ERROR)
        if (code != ShellService.START_OK) screen.notOpened(packageName, null)
        when (code) {
            ShellService.START_OK -> Unit
            ShellService.START_IN_USE_ON_MAIN -> return@withContext ActionResult.Failed("app_in_use_by_user")
            ShellService.START_IN_USE_BY_OTHER -> return@withContext AndroidScreen.IN_USE_BY_OTHER
            ShellService.START_UNRESOLVED -> return@withContext ActionResult.Failed("cannot_share")
            else -> return@withContext ActionResult.Failed("launch_failed")
        }
        awaitOpened(packageName, before, hint = null, sharing = true, launchedAt = startedAt)
    }

    val canShareAudio: Boolean get() = screen.shareAudioFile != null
    val canShareImage: Boolean get() = screen.shareImageFile != null
    val canShareVideo: Boolean get() = screen.shareVideoFile != null

    /** Send the audio to the target app; see [shareFile]; Audio first changes from [AndroidScreen.shareAudioFile] to a content URI. */
    suspend fun shareAudio(packageName: String, path: String, text: String?): ActionResult =
        shareFile(screen.shareAudioFile, packageName, path, text)

    /** Same as [shareAudio], just hand the image to the target app. */
    suspend fun shareImage(packageName: String, path: String, text: String?): ActionResult =
        shareFile(screen.shareImageFile, packageName, path, text)

    /** Same as [shareAudio], but only hands the video over to the target app. */
    suspend fun shareVideo(packageName: String, path: String, text: String?): ActionResult =
        shareFile(screen.shareVideoFile, packageName, path, text)

    /** The same open/occupy/wait process as [shareText]; The file first changes from [resolve] to a content URI (without this capability, it is null). Only open the share page, do not post. */
    private suspend fun shareFile(
        resolve: (suspend (path: String) -> ShareableFile?)?,
        packageName: String,
        path: String,
        text: String?,
    ): ActionResult = withContext(Dispatchers.IO) {
        val share = resolve?.invoke(path) ?: return@withContext ActionResult.Failed("unsupported")
        if (screen.checkOtherTasks) {
            val other = runCatching { screen.shell.displayOfPackage(packageName) }.getOrDefault(-1)
            if (other >= 0 && other != screen.display.current?.displayId) return@withContext AndroidScreen.IN_USE_BY_OTHER
            if (!screen.reserve(packageName)) return@withContext AndroidScreen.IN_USE_BY_OTHER
        }
        val before = if (screen.hasDisplay) screen.topWindowPackage().takeIf { it != screen.chooserPackage } else null
        val id = screen.display.get().displayId
        val startedAt = System.nanoTime()
        screen.beforeOpen(packageName, null)
        val code = runCatching { screen.shell.startShareFile(id, packageName, share.uri.toString(), share.mime, text.orEmpty()) }
            .getOrDefault(ShellService.START_ERROR)
        if (code != ShellService.START_OK) screen.notOpened(packageName, null)
        when (code) {
            ShellService.START_OK -> Unit
            ShellService.START_IN_USE_ON_MAIN -> return@withContext ActionResult.Failed("app_in_use_by_user")
            ShellService.START_IN_USE_BY_OTHER -> return@withContext AndroidScreen.IN_USE_BY_OTHER
            ShellService.START_UNRESOLVED -> return@withContext ActionResult.Failed("cannot_share")
            else -> return@withContext ActionResult.Failed("launch_failed")
        }
        awaitOpened(packageName, before, hint = null, sharing = true, launchedAt = startedAt)
    }

    /**
     * Open the ULTRON-PRO compatibility self-test page on the ULTRON-PRO screen ([intent] specifies the component; For compatibility self-check only). That page is only open to callers at the shell level,
     * Give it to the built-in assistant to launch directly to this screen as a shell (the assistant only recognizes this component); Shell startup is not restricted by the background startup page; ULTRON-PRO is the same whether it is in the foreground or not.
     * Then, just like [openApp], wait for it to reach the top of the ULTRON-PRO screen; Screen setup on first use.
     */
    suspend fun openOwnPage(intent: Intent): ActionResult = withContext(Dispatchers.IO) {
        val before = if (screen.hasDisplay) screen.topWindowPackage().takeIf { it != screen.chooserPackage } else null
        val id = screen.display.get().displayId
        val startedAt = System.nanoTime()
        when (runCatching { screen.shell.startSystemAction(id, intent, null) }.getOrDefault(ShellService.START_ERROR)) {
            ShellService.START_OK -> Unit
            ShellService.START_INVALID_LINK -> return@withContext ActionResult.Failed("own_page_not_allowed")
            else -> return@withContext ActionResult.Failed("launch_failed")
        }
        awaitOpened(screen.a11y.packageName, before, hint = null, launchedAt = if (before != screen.a11y.packageName) startedAt else 0L)
    }

    /**
     * After startup issuance: wait for [packageName] to reach the top of the ULTRON-PRO screen, or the system will first ask which one to open ([before] is the package containing the top window before startup).
     * [sharing]: This time it's sharing (when the app has several sharing pages, the system asks which one to use; the options may not include the app name). The top window switched to a system package also counts as a question.
     */
    internal suspend fun awaitOpened(
        packageName: String, before: String?, hint: String?, sharing: Boolean = false, user: Int? = null, launchedAt: Long = 0L,
    ): ActionResult {
        val beforeTree = screen.treeHash()
        screen.targetPackage = packageName
        screen.chooserPackage = null
        screen.requestedUser = user
        // All return paths (including system selectors) are protected from the wait window to the top, not only the last successful path blocking old frames.
        // Static pages in the same app can be removed without waiting for a new frame, but this cannot be used to clear protection that has not been lifted by the previous frame.
        if (launchedAt > 0) screen.frameGuardSince = launchedAt
        // Only if the original page is indeed still on the page can the original static frame be used again after failure; You must wait for a new frame even when cutting or switching pages.
        fun clearGuardIfUnchanged() {
            val now = screen.foregroundTaskPackage() ?: ScreenReader.topPackage(screen.windows())
            if (now == before && screen.treeHash() == beforeTree) screen.frameGuardSince = null
        }
        // Open: The top task on the ULTRON-PRO screen is this (if you can't get a task, return to the top window accessible to read); When a task is specified, it must be the user's task
        fun launched(): Boolean = (screen.foregroundTaskPackage()?.let { it == packageName } ?: (ScreenReader.topPackage(screen.windows()) == packageName)) &&
            (user == null || screen.userOf(runCatching { screen.shell.topTaskId(screen.displayId) }.getOrDefault(-1)).let { it < 0 || it == user })
        fun picker(): String? = if (sharing) screen.systemPickerOf(packageName, before) else null
        val deadline = SystemClock.uptimeMillis() + AndroidScreen.LAUNCH_WAIT_MS
        // The system first asks which app won't go to the foreground when opened: when it sees the selection box, it stops waiting and waiting
        while (!launched() && screen.chooserOf(packageName, before) == null && picker() == null && SystemClock.uptimeMillis() < deadline) delay(AndroidScreen.POLL_MS)
        screen.waitStable(AndroidScreen.SETTLE_CAP_MS)
        val onTop = launched()
        val task = if (onTop) screen.shell.topTaskId(screen.displayId) else -1
        screen._target.value = AndroidScreen.TargetApp(packageName, task, if (task >= 0) screen.userOf(task) else user ?: -1)
        if (!onTop && user != null) {
            // You want another one, but the system first asks which one to open: you click each option one by one, identify which one you open, and don't let the model guess
            if (chooserTargets(packageName, before) != null) return resolveCopyChooser(packageName, user, before, hint)
                .also { if (it is ActionResult.Failed) clearGuardIfUnchanged() }
            // The one that comes out directly is the other copy of the app: the one that fails and doesn't treat it as the desired one
            if (screen.foregroundTaskPackage() == packageName) return copyNotOpened(user, screen.userOf(runCatching { screen.shell.topTaskId(screen.displayId) }.getOrDefault(-1)))
                .also { clearGuardIfUnchanged() }
        }
        // The system asks which one to open (two copies installed in the app, etc.): count as open, wait for the model to choose; After selecting an app, go to the front end, and then recognize it as usual for subsequent actions.
        // System windows (permission boxes) covered when the app is at the top do not count
        if (!onTop) screen.chooserOf(packageName, before)?.let { first ->
            // The first time I encountered it, I asked how many portions I had packed so I could mark which one was the other
            if (screen.profiles == null) screen.otherProfiles()
            val choice = screen.chooserOf(packageName, before) ?: first
            screen.chooserPackage = choice.packageName
            return screen.ok().copy(chooser = choice, appSwitched = null, switchedByTarget = false)
        }
        // When sharing, the system asks which page you use from this app: It's also open, wait for the model to choose
        if (!onTop) picker()?.let { pkg ->
            screen.chooserPackage = pkg
            return screen.ok(hint = AndroidScreen.HINT_SHARE_PICKER).copy(appSwitched = null, switchedByTarget = false)
        }
        // If you don't open it, just tell the truth, and clearly state what is at the top at this moment; if not, it won't be reported as successful
        if (!onTop) {
            clearGuardIfUnchanged()
            val now = screen.foregroundTaskPackage() ?: ScreenReader.topPackage(screen.windows())
            // You want another copy, but at the top is another copy from this app
            val copy = if (user != null && now == packageName) " (a different copy of the app)" else ""
            return ActionResult.Failed("app_not_in_front", hint = now?.let { "In the foreground now: $it$copy." } ?: "Nothing came to the foreground.")
        }
        // Tree stabilization is just the window at the top; the image may not be composited yet: wait for the first frame after this startup; If you can't wait, keep blocking the old frame,
        // Do not leave the previous screen's afterimage in the buffer as if the current opened image is handed over to the model (issue #253)
        if (launchedAt > 0) screen.awaitFrameAfter(launchedAt)
        // It opened, but the window of another package was covered (permission popup, account selector): honestly, who it was? It was still opened
        val cover = ScreenReader.topPackage(screen.windows())?.takeIf { it != packageName }
        return screen.ok(hint = hint).let { if (cover != null) it.copy(coveredBy = cover, appSwitched = null, switchedByTarget = false) else it }
    }

    /**
     * I want the other copy from user [user], but the system asks which one to open on the ULTRON-PRO screen (the options might have exactly the same name, so it's hard to tell which one is which):
     * Click the options one by one, wait for them to open, and read the user belonging to the top task; The one you want is opened. Or just press back once to send it back to the background (that might be the task the user has in hand,
     * Don't end it), open it again, and click the next one. Tried it all but still failed. copy_not_opened it was a real failure, tell me which one you got the ticket; Don't take the wrong share as success.
     */
    internal suspend fun resolveCopyChooser(packageName: String, user: Int, before: String?, hint: String?): ActionResult {
        fun topTask() = runCatching { screen.shell.topTaskId(screen.displayId) }.getOrDefault(-1)
        suspend fun opened(): ActionResult? {
            if (screen.foregroundTaskPackage() != packageName) return null
            val task = topTask()
            if (screen.userOf(task) != user) return null
            screen._target.value = AndroidScreen.TargetApp(packageName, task, user)
            return screen.ok(hint = hint)
        }
        var tried = 0
        var shown: Int? = null
        while (true) {
            val targets = chooserTargets(packageName, before) ?: break
            if (tried >= targets.size) break
            val (x, y) = targets[tried++]
            if (!runCatching { screen.shell.injectTap(screen.displayId, x, y) }.getOrDefault(false)) break
            val deadline = SystemClock.uptimeMillis() + AndroidScreen.LAUNCH_WAIT_MS
            while (screen.foregroundTaskPackage() != packageName && SystemClock.uptimeMillis() < deadline) delay(AndroidScreen.POLL_MS)
            screen.waitStable(AndroidScreen.SETTLE_CAP_MS)
            if (screen.foregroundTaskPackage() != packageName) break
            opened()?.let { return it }
            shown = screen.userOf(topTask())
            Log.i(AndroidScreen.TAG, "chooser option $tried opened user $shown, not the requested $user")
            screen.injectKey(KeyEvent.KEYCODE_BACK)
            screen.waitStable(AndroidScreen.SETTLE_CAP_MS)
            if (tried >= targets.size) break
            if (runCatching { screen.shell.startAppInUser(screen.displayId, packageName, user, false) }.getOrDefault(ShellService.START_ERROR) != ShellService.START_OK) break
            val until = SystemClock.uptimeMillis() + AndroidScreen.LAUNCH_WAIT_MS
            while (chooserTargets(packageName, before) == null && SystemClock.uptimeMillis() < until) {
                // This time, he directly ordered the requested portion
                opened()?.let { return it }
                delay(AndroidScreen.POLL_MS)
            }
        }
        return copyNotOpened(user, shown)
    }

    /** The one I asked for [user] was not opened; [shown] is the user who opened the copy (if not opened or unread, it is null / negative). */
    internal fun copyNotOpened(user: Int, shown: Int?): ActionResult.Failed {
        val what = when {
            shown == null || shown < 0 -> "Nothing from the app came to the front."
            shown == AndroidScreen.myUser -> "The main app opened instead (user $shown)."
            else -> "The copy in user $shown opened instead."
        }
        return ActionResult.Failed(AndroidScreen.COPY_NOT_OPENED, "$what Requested: the copy in user $user.")
    }

    /** When the system asks which option to open on the ULTRON-PRO screen, the center point (screen pixels, same option in order); Not asking for null. Recognition is the same as [chooserOf]. */
    internal fun chooserTargets(packageName: String, before: String?): List<Pair<Int, Int>>? {
        val w = ScreenReader.contentWindows(screen.windows()).firstOrNull { it.root != null } ?: return null
        val pkg = w.root?.packageName?.toString() ?: return null
        if (pkg == packageName || pkg == before || !screen.isSystemPackage(pkg)) return null
        val label = screen.appLabel(packageName) ?: return null
        val entries = ScreenReader.read(listOf(w), screen.screenWidth, screen.screenHeight).entries
        val picked = LaunchChooser.optionIndices(label, entries.map { it.element }) ?: return null
        return picked.map { i -> android.graphics.Rect().also(entries[i].node::getBoundsInScreen).let { it.centerX() to it.centerY() } }
    }
}
