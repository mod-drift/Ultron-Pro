package com.wangzan101.ultronpro

import android.app.Activity
import android.app.ActivityManager
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.os.Process
import com.wangzan101.ultronpro.calls.CallStandbyRecoveryJob
import com.wangzan101.ultronpro.cap.sandbox.RuntimePreparer
import com.wangzan101.ultronpro.mcp.McpService
import com.wangzan101.ultronpro.miniapp.NoticeFeedListener
import com.wangzan101.ultronpro.sandbox.SandboxService
import com.wangzan101.ultronpro.settings.ChatGptSignInService
import com.wangzan101.ultronpro.settings.FeatureFlags
import com.wangzan101.ultronpro.task.TaskService

/**
 * "Close ULTRON-PRO" after importing backup: The restored data will not take effect until the process is restarted. Put away the capsule here, stop tasks, computer connections, channels and several front-end services.
 * Turn off each task of ULTRON-PRO, dismiss notifications, and finally end the process. No mark is left, and the next time the user opens it, it will start normally.
 */
object UltronProRestart {
    private val handler = Handler(Looper.getMainLooper())

    /** Activity is passed when the interface is in the foreground (and this screen is turned off by the way). Pass [EXIT_DELAY_MS] to clear the notification again and end the process, leaving some time for the aftermath of the service stop to be completed. */
    fun closeForRestore(context: Context) {
        val app = context.applicationContext as UltronProApp
        stopAll(app)
        (context as? Activity)?.finishAndRemoveTask()
        // Each small application occupies its own task: if it remains in the recent task, it will be pushed to the front after the process ends, and the system will pull up ULTRON-PRO for it.
        runCatching { closeAllTasks(app.getSystemService(ActivityManager::class.java).appTasks) { it.finishAndRemoveTask() } }
        runCatching { app.getSystemService(NotificationManager::class.java)?.cancelAll() }
        handler.postDelayed({
            // When the service stops, another message "Task has been interrupted" may be sent; clean it up before leaving.
            runCatching { app.getSystemService(NotificationManager::class.java)?.cancelAll() }
            Process.killProcess(Process.myPid())
        }, EXIT_DELAY_MS)
    }

    private fun stopAll(app: UltronProApp) {
        // The floating layer is hung on the accessibility service and may still be alive before the end of the process: remove it on the spot first, don't wait for the process
        runCatching { app.capsule.stopNow() }
        CallStandbyRecoveryJob.reconcile(app, authorized = false)
        runCatching { RuntimePreparer.stop(app) }
        runCatching { app.channels.stopAll { app.stopService(Intent(app, it)) } }
        runCatching { if (FeatureFlags.get(app).proactive()) app.proactive.pause() }
        runCatching { NoticeFeedListener.release(app) }
        runCatching { app.mcp.stopServer() }
        runCatching { app.chatGptSignIn.cancel() }
        runCatching { app.stopService(Intent(app, TaskService::class.java)) }
        runCatching { app.stopService(Intent(app, McpService::class.java)) }
        runCatching { app.stopService(Intent(app, SandboxService::class.java)) }
        runCatching { app.stopService(Intent(app, ChatGptSignInService::class.java)) }
    }

    /** Leave some time for stopping the service and writing the dialogue; the user seems to click and close without any obvious pause. */
    private const val EXIT_DELAY_MS = 800L
}

/** Use [close] to close every task in the ULTRON-PRO grid ([tasks]). If a certain grid cannot be cleared (it is gone), then continue to close the following ones. */
internal fun <T> closeAllTasks(tasks: List<T>, close: (T) -> Unit) {
    tasks.forEach { runCatching { close(it) } }
}
