package com.wangzan101.ultronpro.cap.phone.a11y

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.SystemClock
import com.wangzan101.ultronpro.cap.phone.a11y.AndroidScreen.Companion.ALARM_POLL_MS
import com.wangzan101.ultronpro.cap.phone.a11y.AndroidScreen.Companion.ALARM_WAIT_MS
import com.wangzan101.ultronpro.cap.phone.a11y.AndroidScreen.Companion.IN_USE_BY_OTHER
import com.wangzan101.ultronpro.cap.phone.a11y.AndroidScreen.Companion.LAUNCH_WAIT_MS
import com.wangzan101.ultronpro.cap.phone.a11y.AndroidScreen.Companion.POLL_MS
import com.wangzan101.ultronpro.cap.phone.a11y.AndroidScreen.Companion.SETTLE_CAP_MS
import com.wangzan101.ultronpro.cap.phone.a11y.AndroidScreen.Companion.SYSTEM_ACTION_REQUEST
import com.wangzan101.ultronpro.cap.phone.a11y.AndroidScreen.TargetApp
import com.wangzan101.ultronpro.cap.phone.shell.ShellService
import com.wangzan101.ultronpro.cap.phone.shell.SystemIntents
import com.wangzan101.ultronpro.core.device.access.AppAccessState
import com.wangzan101.ultronpro.core.screen.uistate.ActionResult
import com.wangzan101.ultronpro.core.screen.uistate.SystemAction
import com.wangzan101.ultronpro.core.screen.uistate.SystemActionResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/**
 * Open the link/settings page and perform system actions via Android standard intent: launch to the virtual screen, wait for it to come to the foreground, and verify who landed on it.
 * The fields and methods of shared [AndroidScreen] are accessed through [screen] (the method body is in `with(screen)`).
 */
internal class LinkAndSystemActions(private val screen: AndroidScreen) {

    /**
     * Open a link or settings page. Like [openApp], the screen is created for the first time; it is not opened when the user is using the app on the home screen.
     * The settings page is expected to fall in the package where the system settings are located, and the specified App falls in that App; falling elsewhere (system selector, jump page) will still be successful, with prompts.
     */
    suspend fun openLink(action: String?, uri: String?, packageName: String?): ActionResult = withContext(Dispatchers.IO) {
        with(screen) {
            // The application access border was specified for App; the list is not empty and a non-proscribed receiver is selected here
            val pinned = packageName ?: allowedLinkHandler(action, uri)
            val id = display.get().displayId
            val expected = pinned ?: settingsPackage.takeIf { action != null }
            if (checkOtherTasks && expected != null && !reserve(expected)) return@withContext IN_USE_BY_OTHER
            val before = ScreenReader.topPackage(windows())
            val beforeTree = treeHash()
            val startedAt = System.nanoTime()
            // Know in advance who opened it (the App, settings page, and only one link to the App are specified): Quiet before starting
            val early = expected ?: linkHandler(action, uri)
            early?.let { beforeOpen(it, null) }
            val code = shell.startView(id, action, uri, pinned)
            if (code != ShellService.START_OK) early?.let { notOpened(it, null) }
            when (code) {
                ShellService.START_OK -> Unit
                ShellService.START_IN_USE_ON_MAIN -> return@withContext ActionResult.Failed("app_in_use_by_user")
                ShellService.START_IN_USE_BY_OTHER -> return@withContext IN_USE_BY_OTHER
                ShellService.START_UNRESOLVED -> return@withContext ActionResult.Failed("link_unresolved")
                ShellService.START_INVALID_LINK -> return@withContext ActionResult.Failed("invalid_link")
                else -> return@withContext ActionResult.Failed("launch_failed")
            }
            // The link may be dropped on another App, the system selector or a new page with App, and the frame before startup cannot be turned over.
            frameGuardSince = startedAt
            fun landed(): Boolean {
                val top = ScreenReader.topPackage(windows())
                return if (expected != null) top == expected else top != null && (top != before || treeHash() != beforeTree)
            }
            val deadline = SystemClock.uptimeMillis() + LAUNCH_WAIT_MS
            while (!landed() && SystemClock.uptimeMillis() < deadline) delay(POLL_MS)
            waitStable(SETTLE_CAP_MS)
            val top = ScreenReader.topPackage(windows())
            val changed = top != before || treeHash() != beforeTree
            if (changed) awaitFrameAfter(startedAt) else frameGuardSince = null
            // App:, which is only seriously opening the link, does not target it when it falls on the system selector or elsewhere
            val opened = top?.takeIf { if (expected != null) it == expected else it !in systemPickers }
            if (opened != null) {
                // No prior information on who opened the link, and then took it; no access or withdrawal (other screens have been checked over the shell)
                if (checkOtherTasks) reserve(opened)
                targetPackage = opened
                requestedUser = null
                val task = shell.topTaskId(displayId)
                _target.value = TargetApp(opened, task, userOf(task))
            }
            ok(hint = if (expected != null && top != expected) hintLinkElsewhere(top, expected) else null)
        }
    }

    /**
     * Perform system actions via Android standard intent (see [SystemIntents]). First check who will answer the question on ULTRON-PRO (capability test, no need to build a screen): If not, then it is not_supported;
     * When there are several, press [SystemIntents.choose] to directly specify one. Then let the built-in assistant boot to the ULTRON-PRO screen (set up the screen when using it for the first time), and stare at the home screen as usual before and after the action.
     * Alarm clocks and timers should be set quietly and then read the next alarm clock of the system to check; however, the App reports the truth when the interface is opened. The list of alarm clocks and new schedules should wait for that app to be at the top.
     */
    suspend fun systemAction(action: SystemAction): SystemActionResult = withContext(Dispatchers.IO) {
        with(screen) {
            val intent = SystemIntents.toIntent(SystemIntents.spec(action))
            val pm = a11y.packageManager
            val handlers = runCatching {
                pm.queryIntentActivities(intent, PackageManager.MATCH_DEFAULT_ONLY).map {
                    SystemIntents.Handler(it.activityInfo.packageName, it.activityInfo.name, (it.activityInfo.applicationInfo.flags and ApplicationInfo.FLAG_SYSTEM) != 0)
                }
            }.getOrDefault(emptyList())
            val default = defaultOf(pm, intent)
            // Who gets it here knows: Skips the disabled; all that can be taken is rejected
            val allowedHandlers = permitted(appAccess.current(), handlers) { it.packageName }
            val handler = SystemIntents.choose(allowedHandlers, default)
                ?: return@withContext SystemActionResult(ActionResult.Failed(SystemActionResult.NOT_SUPPORTED))
            val pkg = handler.packageName
            intent.component = android.content.ComponentName(pkg, handler.className)
            if (checkOtherTasks && !action.silent && !reserve(pkg)) return@withContext SystemActionResult(IN_USE_BY_OTHER, pkg)
            val alarms = a11y.getSystemService(AlarmManager::class.java)
            val alarmBefore = runCatching { alarms?.nextAlarmClock?.triggerTime }
            val id = display.get().displayId
            val topBefore = ScreenReader.topPackage(windows())
            val beforeTree = treeHash()
            val startedAt = System.nanoTime()
            val w = spill.armSpillWatch()
            // Permission to take over page request (set alarm) shell may not: prepare a startup as ULTRON-PRO
            val asUltronPro = PendingIntent.getActivity(a11y, SYSTEM_ACTION_REQUEST, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            // The setup is not open, not silent: the clock is ringing
            if (!action.silent) beforeOpen(pkg, null)
            val code = runCatching { shell.startSystemAction(id, intent, asUltronPro) }.getOrDefault(ShellService.START_ERROR)
            if (code != ShellService.START_OK && !action.silent) notOpened(pkg, null)
            when (code) {
                ShellService.START_OK -> Unit
                ShellService.START_IN_USE_ON_MAIN -> return@withContext SystemActionResult(ActionResult.Failed("app_in_use_by_user"), pkg)
                ShellService.START_IN_USE_BY_OTHER -> return@withContext SystemActionResult(IN_USE_BY_OTHER, pkg)
                ShellService.START_UNRESOLVED -> return@withContext SystemActionResult(ActionResult.Failed(SystemActionResult.NOT_SUPPORTED))
                else -> return@withContext SystemActionResult(ActionResult.Failed("launch_failed"), pkg)
            }
            if (!action.silent) frameGuardSince = startedAt
            fun top() = ScreenReader.topPackage(windows())
            var alarmAfter = alarmBefore.getOrNull()
            if (action is SystemAction.SetAlarm && alarmBefore.isSuccess) {
                // The clocks, Apps, are mostly written backstage and registered: when the next alarm clock changes, wait a little longer
                val deadline = SystemClock.uptimeMillis() + ALARM_WAIT_MS
                while (SystemClock.uptimeMillis() < deadline) {
                    alarmAfter = runCatching { alarms?.nextAlarmClock?.triggerTime }.getOrNull()
                    if (alarmAfter != alarmBefore.getOrNull()) break
                    delay(ALARM_POLL_MS)
                }
            } else if (!action.silent) {
                val deadline = SystemClock.uptimeMillis() + LAUNCH_WAIT_MS
                while (top() != pkg && SystemClock.uptimeMillis() < deadline) delay(POLL_MS)
            }
            waitStable(SETTLE_CAP_MS)
            val landed = top() == pkg
            // It was supposed to be set quietly, but there was a App interface on the screen
            val showing = action.silent && landed && topBefore != pkg
            if (!action.silent || showing) {
                val changed = top() != topBefore || treeHash() != beforeTree
                if (changed) awaitFrameAfter(startedAt) else frameGuardSince = null
            }
            if (landed && (!action.silent || showing)) {
                targetPackage = pkg
                requestedUser = null
                val task = runCatching { shell.topTaskId(displayId) }.getOrDefault(-1)
                _target.value = TargetApp(pkg, task, userOf(task))
            }
            val hint = if (!action.silent && !landed) hintNotInFront(top(), pkg) else null
            SystemActionResult(
                ok(hint = hint, spill = spill.takeSpill(w)), handledBy = pkg,
                nextAlarmBefore = alarmBefore.getOrNull(), nextAlarmAfter = alarmAfter, alarmReadable = alarmBefore.isSuccess, showing = showing,
            )
        }
    }

    /**
     * When the banned list is not empty and the link does not specify an App, who should open it: use the system default one that is not disabled, otherwise use the first one that is not disabled; reject all the ones that can be connected if they are disabled.
     * It is null when the list is empty or there is no App that can be connected (leave it to the system as usual, without checking it again).
     */
    private fun allowedLinkHandler(action: String?, uri: String?): String? {
        val access = screen.appAccess.current()
        if (access.blocked.isEmpty()) return null
        val intent = Intent(action ?: Intent.ACTION_VIEW).apply {
            uri?.let { data = android.net.Uri.parse(it) }
            addCategory(Intent.CATEGORY_DEFAULT)
        }
        val pm = screen.a11y.packageManager
        val candidates = runCatching { pm.queryIntentActivities(intent, PackageManager.MATCH_DEFAULT_ONLY).map { it.activityInfo.packageName }.distinct() }
            .getOrDefault(emptyList())
        if (candidates.isEmpty()) return null
        val allowed = permitted(access, candidates) { it }
        return defaultOf(pm, intent)?.takeIf { it in allowed } ?: allowed.first()
    }

    /** The ones that can be connected are those that are not disabled; if the list is empty, it will be returned as is; if all the ones that can be connected are disabled, the first rejection will be thrown. */
    private fun <T> permitted(access: AppAccessState, handlers: List<T>, pkg: (T) -> String): List<T> {
        if (access.blocked.isEmpty()) return handlers
        val allowed = handlers.filter { access.denial(pkg(it)) == null }
        if (handlers.isNotEmpty() && allowed.isEmpty()) access.denial(pkg(handlers.first()))?.let { throw it }
        return allowed
    }

    /** The default takeover package set by the system for this intent; if not read, it is null. */
    private fun defaultOf(pm: PackageManager, intent: Intent): String? =
        runCatching { pm.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.packageName }.getOrNull()

    /** It is not specified who opens the link of the App: the one directly determined by the system; if it needs to be asked by the user to choose (falling in the system selector) or it cannot be read, it will be null. */
    private fun linkHandler(action: String?, uri: String?): String? = runCatching {
        if (action != null || uri == null) return null
        val intent = Intent(Intent.ACTION_VIEW, android.net.Uri.parse(uri)).addCategory(Intent.CATEGORY_BROWSABLE)
        screen.a11y.packageManager.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.packageName
    }.getOrNull()?.takeIf { it !in screen.systemPickers }

    private fun hintLinkElsewhere(top: String?, expected: String) =
        "The link opened, but the screen shows ${top ?: "no app yet"} instead of $expected: a system chooser or a redirect page may have taken it. Observe before acting."

    private fun hintNotInFront(top: String?, expected: String) =
        "$expected took the action, but the screen shows ${top ?: "no app yet"}. Observe before acting."
}
