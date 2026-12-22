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
 * The process of re-opening the data is only effective when the ULTRON-PRO is back-up
 * Turn off each task of ULTRON-PRO, close notifications, and finally end the process. No mark is left, and the next time the user opens it, it will start normally.
 */
object UltronProRestart {
    private val handler = Handler(Looper.getMainLooper())

    /** Pass Activity when the interface is in the foreground (turn off this screen by the way). Pass [EXIT_DELAY_MS] to clear the notification again and end the process, leaving some time for the aftermath of the service stop to be completed. */
    fun closeForRestore(context: Context) {
        val app = context.applicationContext as UltronProApp
        stopAll(app)
        (context as? Activity)?.finishAndRemoveTask()
        // Small apps each have a single task: if you stay on the latest mission, it'll be at the top of the process, and the system will pull ULTRON-PRO back up for it
        runCatching { closeAllTasks(app.getSystemService(ActivityManager::class.java).appTasks) { it.finishAndRemoveTask() } }
        runCatching { app.getSystemService(NotificationManager::class.java)?.cancelAll() }
        handler.postDelayed({
            // The service stopped with another "mission interrupted" and then left
            runCatching { app.getSystemService(NotificationManager::class.java)?.cancelAll() }
            Process.killProcess(Process.myPid())
        }, EXIT_DELAY_MS)
    }

    private fun stopAll(app: UltronProApp) {
        // The float is attached to accessibility services and may be alive until the process is completed: take it off on the spot, and wait for the process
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

/** Use [close] to close every task ([tasks]) of ULTRON-PRO; if a certain grid cannot be closed (it is gone), then close the following ones. */
internal fun <T> closeAllTasks(tasks: List<T>, close: (T) -> Unit) {
    tasks.forEach { runCatching { close(it) } }
}
