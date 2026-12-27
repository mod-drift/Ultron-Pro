package com.wangzan101.ultronpro.cap.sandbox

import com.wangzan101.ultronpro.diag.UltronProLog
import android.content.Context
import android.content.Intent
import android.util.Log
import com.wangzan101.ultronpro.core.cap.sandbox.SandboxStatus
import com.wangzan101.ultronpro.sandbox.SandboxService
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Prepare the runtime environment in the background: when the app starts, after ULTRON-PRO upgrade, after reset, when tasks are needed but not ready, and also reinstall packages left uninstalled during the upgrade.
 * Invisible to users, only one low-priority neutral notification ([SandboxForeground]) during preparation).
 */
object RuntimePreparer {
    private const val TAG = "RuntimePreparer"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    @Volatile private var job: Job? = null
    /** This process has failed before: the app no longer retries automatically when it starts, and the task only retries when it takes ([ensure] retryed). */
    @Volatile private var failed = false

    /** Ongoing preparations; Not null. */
    val current: Job? get() = job?.takeIf { it.isActive }

    /** Start as soon as preparation is needed, return to the current preparation (if you are already preparing, return to the same item); No need to return null. */
    @Synchronized
    fun ensure(context: Context, retryFailed: Boolean = false): Job? {
        current?.let { return it }
        val app = context.applicationContext
        val state = SandboxState.get(app)
        if (!needsWork(
                state.status.value, state.installedVersion, BundledRuntime.VERSION,
                skipBroken = failed && !retryFailed, pendingPackages = state.pendingPackageRestore.isFile,
            )
        ) return null
        val j = scope.launch {
            try {
                RootfsInstaller.create(app).install { _, _ -> }
                failed = false
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                failed = true
                UltronProLog.w(TAG, "runtime preparation failed", e)
            }
        }
        job = j
        // Foreground services ensure processes are not recycled during preparation and display neutral notifications; In the background, the system does not allow the startup of front-end services, so it only prepares within the process
        try {
            SandboxForeground.start(app)
        } catch (e: Exception) {
            Log.i(TAG, "preparing without the foreground notification: $e")
        }
        return j
    }

    /** When closing ULTRON-PRO after importing backups, call: cancel unpacking and remove the preparation notification; The progress file is still retained by the installer according to atomic write rules and can be prepared again the next time it is opened. */
    @Synchronized
    fun stop(context: Context) {
        job?.cancel()
        job = null
        context.applicationContext.stopService(Intent(context.applicationContext, SandboxService::class.java))
    }

    /** Should you prepare: uninstalled, outdated, buggy, or need to reinstall the package after connecting to the internet. */
    internal fun needsWork(
        status: SandboxStatus, installed: String?, bundled: String, skipBroken: Boolean, pendingPackages: Boolean = false,
    ): Boolean = when (status) {
        is SandboxStatus.Unsupported, is SandboxStatus.Installing -> false
        is SandboxStatus.Ready -> installed != bundled || (status.network && pendingPackages)
        SandboxStatus.NotInstalled -> true
        is SandboxStatus.Broken -> !skipBroken
    }
}
