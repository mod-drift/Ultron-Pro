package com.wangzan101.ultronpro.cap.phone.a11y

import com.wangzan101.ultronpro.device.SystemPackages
import android.content.Intent
import android.content.pm.PackageManager
import android.os.SystemClock
import android.view.Display
import com.wangzan101.ultronpro.core.screen.uistate.ActionResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/**
 * Apps currently open on the user's screen: by default, the entire task is moved into the ULTRON-PRO screen to continue (stays on the user's page, not reopened);
 * When unable to move, revert and open the same app on the ULTRON-PRO screen as usual (as before). After finishing, move [present] back to the user's screen and place it at the top.
 */
internal class UserAppHandoff(private val screen: AndroidScreen) {
    /** Tasks taken from the user screen; [present] Just move it. */
    @Volatile private var adopted: Int = -1

    /** Only the current default desktop is recognized: apps like Settings are also labeled as HOME (boot bottom page), and listing them all treats them as desktops. */
    private fun launchers(): Set<String> = setOfNotNull(
        screen.a11y.packageManager.resolveActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), PackageManager.MATCH_DEFAULT_ONLY)
            ?.activityInfo?.packageName,
        "android",
    )

    suspend fun adopt(): ActionResult = withContext(Dispatchers.IO) {
        val shell = screen.shell
        val task = runCatching { shell.topTaskId(Display.DEFAULT_DISPLAY) }.getOrDefault(-1)
        val pkg = if (task >= 0) runCatching { shell.packageOfTask(task) }.getOrNull() else null
        if (pkg == null || pkg == screen.a11y.packageName || pkg in launchers() || pkg == SystemPackages.SYSTEM_UI) {
            return@withContext ActionResult.Failed(NO_USER_APP,
                "The user's screen shows no app right now (home screen, ULTRON-PRO itself, or nothing readable). Ask which app they mean, then open it with phone_launch_app.")
        }
        if (screen.checkOtherTasks && !screen.reserve(pkg)) return@withContext AndroidScreen.IN_USE_BY_OTHER
        screen.ensureDisplay()
        val id = screen.display.get().displayId
        val moved = runCatching { shell.moveTask(task, id) }.getOrDefault(false)
        if (!moved) {
            // Can't move (system won't allow it, task just disappeared): Revert to today's method and open the same app on the ULTRON-PRO screen
            return@withContext when (val r = screen.openApp(pkg, false)) {
                is ActionResult.Ok -> r.copy(hint = "Could not take over the user's own window, so $pkg was opened fresh on ULTRON-PRO's screen; it may not be on the page the user was on.")
                else -> r
            }
        }
        val deadline = SystemClock.uptimeMillis() + AndroidScreen.LAUNCH_WAIT_MS
        while (runCatching { shell.topTaskId(id) }.getOrDefault(-1) != task && SystemClock.uptimeMillis() < deadline) delay(AndroidScreen.POLL_MS)
        screen.waitStable(AndroidScreen.SETTLE_CAP_MS)
        adopted = task
        screen.targetPackage = pkg
        screen._target.value = AndroidScreen.TargetApp(pkg, task, screen.userOf(task))
        ActionResult.Ok(changed = true, hint = "Took over ${screen.appLabel(pkg) ?: pkg} ($pkg) from the user's screen, on the page they had open. " +
            "When done, ask the user whether to put it back on their screen; if yes, call phone_present_to_user.")
    }

    suspend fun present(): ActionResult = withContext(Dispatchers.IO) {
        val target = screen._target.value
        val task = target?.taskId?.takeIf { it >= 0 } ?: adopted.takeIf { it >= 0 }
            ?: return@withContext ActionResult.Failed(NOTHING_TO_PRESENT, "No app is open on ULTRON-PRO's screen to hand over.")
        // First, let go of the target to prevent the guard who "moved the target" from pulling it back
        screen._target.value = null
        screen.targetPackage = null
        if (!runCatching { screen.shell.moveTask(task, Display.DEFAULT_DISPLAY) }.getOrDefault(false)) {
            screen._target.value = target
            screen.targetPackage = target?.packageName
            return@withContext ActionResult.Failed(PRESENT_FAILED, "Android did not move the app to the user's screen. It stays on ULTRON-PRO's screen; tell the user to open it from recent apps.")
        }
        adopted = -1
        ActionResult.Ok(changed = true, hint = "${target?.packageName ?: "The app"} is now in front on the user's screen. Further screen actions need phone_launch_app or phone_take_user_app again.")
    }

    companion object {
        const val NO_USER_APP = "no_user_app"
        const val NOTHING_TO_PRESENT = "nothing_to_present"
        const val PRESENT_FAILED = "present_failed"
    }
}
