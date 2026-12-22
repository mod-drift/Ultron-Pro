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
 * Prepare the running environment in the background: when the App starts, after ULTRON-PRO is upgraded, after reset, when the task is to be used but is not ready yet, packages that were not installed during the upgrade will also be reinstalled.
 * Invisible to the user, only has a low priority neutral notification during preparation ([SandboxForeground]).
 */
object RuntimePreparer {
    private const val TAG = "RuntimePreparer"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    @Volatile private var job: Job? = null
    /** Preparation has failed in this process: App will no longer automatically retry when it starts, and the task will take time (retryFailed of [ensure]) before trying again. */
    @Volatile private var failed = false

    /** Preparation in progress; not null. */
    val current: Job? get() = job?.takeIf { it.isActive }

    /** Start when preparation is needed and return this preparation (return the one if it is already being prepared); there is no need to return null. */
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
        // The front desk service allows the process not to be recovered during preparation and display neutral notification; the back desk service is prepared only in process when the system does not allow the front desk service to start
        try {
            SandboxForeground.start(app)
        } catch (e: Exception) {
            Log.i(TAG, "preparing without the foreground notification: $e")
        }
        return j
    }

    /** When closing ULTRON-PRO after importing the backup: cancel the unpacking and remove the preparation notification; the progress file is still retained by the installer according to atomic writing rules, and can be prepared again next time it is opened. */
    @Synchronized
    fun stop(context: Context) {
        job?.cancel()
        job = null
        context.applicationContext.stopService(Intent(context.applicationContext, SandboxService::class.java))
    }

    /** Do you need to prepare: it is not installed, the version is out of date, there is an error, or you need to reinstall the software package after connecting to the Internet. */
    internal fun needsWork(
        status: SandboxStatus, installed: String?, bundled: String, skipBroken: Boolean, pendingPackages: Boolean = false,
    ): Boolean = when (status) {
        is SandboxStatus.Unsupported, is SandboxStatus.Installing -> false
        is SandboxStatus.Ready -> installed != bundled || (status.network && pendingPackages)
        SandboxStatus.NotInstalled -> true
        is SandboxStatus.Broken -> !skipBroken
    }
}
