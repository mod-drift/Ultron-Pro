package com.wangzan101.ultronpro.cap.phone.shell

import com.wangzan101.ultronpro.diag.UltronProLog
import android.annotation.SuppressLint
import android.app.ActivityManager
import android.content.AttributionSource
import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.content.pm.ProviderInfo
import android.os.Binder
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Looper
import android.os.Process
import android.util.Log
import com.wangzan101.ultronpro.core.device.shell.HelperHandoff
import com.wangzan101.ultronpro.core.device.shell.HelperRestorePolicy
import com.wangzan101.ultronpro.core.device.shell.PermissionCommands
import com.wangzan101.ultronpro.core.device.shell.RestoreCommands
import com.wangzan101.ultronpro.core.device.shell.RestoreWish
import java.io.File
import java.lang.reflect.Proxy
import kotlin.system.exitProcess

/**
 * Entry point to the built-in assistant process. ULTRON-PRO is launched as a shell through local wireless debugging (adbd's exec: service):
 * 'CLASSPATH=<base.apk> app_process /system/bin --nice-name=<Package name>:helper com.wangzan101.ultronpro.shell.HelperMain <Package name> <ULTRON-PRO's uid> <Signature fingerprint>',
 * One-time password reads one line from standard input (see [HelperHandoff.command]). This is the same script that starts when the computer runs the "Start with Computer" script via USB debugging, with the same commands and parameters
 * (see [HelperHandoff.usbScript]); Rooted phones are also created as shell `su 2000 -c` (see [HelperHandoff.rootCommand]).
 *
 * The logic of privilege is all in [ShellService]; Here, only the binder is handed over to ULTRON-PRO, and the process does not exit after the ULTRON-PRO process ends:
 * Removing the changes left by ULTRON-PRO and rehanding over when ULTRON-PRO is revived. ULTRON-PRO hasn't returned for a while after death, and when the wish it handed over ([RestoreWish]) is about to be raised,
 * Write its accessibility service back to the system list, then use the provider for handover to pull up its process (see [HelperRestorePolicy]).
 */
object HelperProcess {
    private const val TAG = "UltronProHelper"

    @JvmStatic
    fun main(args: Array<String>) {
        if (args.size < 3) {
            UltronProLog.e(TAG, "usage: HelperMain <package> <uid> <cert-sha256> (nonce on stdin)")
            exitProcess(2)
        }
        val packageName = args[0]
        val appUid = args[1].toIntOrNull() ?: exitProcess(2)
        val certPin = args[2]
        // Close after reading: Standard input is only used to pass passwords
        val launchNonce = runCatching { System.`in`.bufferedReader().readLine()?.trim() }.getOrNull()
        runCatching { System.`in`.close() }
        if (launchNonce.isNullOrEmpty()) {
            UltronProLog.e(TAG, "no nonce on stdin")
            exitProcess(2)
        }
        if (HelperHandoff.mustDropRoot(Process.myUid())) relaunchAsShell(packageName, appUid, certPin, launchNonce)
        // When ShellContext creates an ActivityThread, it must have a main thread Looper
        Looper.prepareMainLooper()
        val service = ShellService(allowedUid = appUid)
        // Last time, the app was killed in silent mode and couldn't be restored in time, so first restore the audio
        service.recoverMuted()
        val helper = Helper(service, packageName, appUid, certPin)
        helper.start(launchNonce)
        Looper.loop()
    }

    /**
     * Assistant with root (uid 0): adbd itself is wirelessly debugged when root is enabled on root (adb root, ROM is enabled for root debugging),
     * and Shizuku's root mode starting from UserService (see [ShellService.startShellHelper]). ULTRON-PRO only accepts assistants provided by the shell.
     * Binder recognizes the identity of the process when opening /dev/binder. Changing the uid in this process does not count: first downgrade to shell, then create a new assistant as a shell and pass the password to it.
     */
    private fun relaunchAsShell(packageName: String, appUid: Int, certPin: String, nonce: String): Nothing {
        try {
            android.system.Os.setgid(HelperHandoff.SHELL_UID)
            android.system.Os.setuid(HelperHandoff.SHELL_UID)
            val child = ProcessBuilder(HelperHandoff.helperArgs(packageName, appUid, certPin))
                .redirectOutput(File("/dev/null")).redirectError(File("/dev/null"))
                .start()
            child.outputStream.use { it.write(HelperHandoff.stdinLine(nonce)) }
        } catch (t: Throwable) {
            UltronProLog.e(TAG, "could not relaunch the helper as shell", t)
            exitProcess(1)
        }
        exitProcess(0)
    }

    private class Helper(
        private val service: ShellService,
        private val packageName: String,
        private val appUid: Int,
        private val certPin: String,
    ) {
        private val context: Context = ShellContext.create()
        private val authority = HelperHandoff.authority(packageName)
        private val userId = appUid / PER_USER_RANGE
        /** Handoffs and ULTRON-PRO death handling are all arranged on this thread, with no interlocking or blocking of the main thread. */
        private val worker = Handler(HandlerThread("helper-handoff").apply { start() }.looper)
        /** Password for the next handover (replaced when ULTRON-PRO received it last time). */
        private var nonce: String? = null
        /** The ULTRON-PRO process handed us the token; Null means ULTRON-PRO is no longer available. */
        private var appToken: IBinder? = null
        private var retrying = false
        /** ULTRON-PRO's final wish; The assistant does nothing when he first gets up. */
        private var wish = RestoreWish.NONE
        private val restorePolicy = HelperRestorePolicy()
        /** Each time ULTRON-PRO dies, add one: during the wait, ULTRON-PRO returns and dies again, so the previous wait is nullified. */
        private var deaths = 0

        init {
            service.onRestoreWish = { flags ->
                worker.post {
                    val next = RestoreWish.fromFlags(flags)
                    if (next != wish) Log.i(TAG, "restore wish: $next")
                    wish = next
                }
            }
        }

        fun start(launchNonce: String) = worker.post {
            when (deliver(launchNonce)) {
                Outcome.Accepted -> {
                    // ULTRON-PRO accepted this one: all previously started (or residual) assistant instances should be gone
                    killOtherInstances()
                    watchUid()
                }
                Outcome.Rejected -> exitProcess(0)
                Outcome.Failed -> exitProcess(1)
            }
        }

        private enum class Outcome { Accepted, Rejected, Failed }

        /** ActivityManager uses ULTRON-PRO's provider (same as `content call`) to hand over the binder and self-reported uid/pid. */
        @SuppressLint("PrivateApi", "DiscouragedPrivateApi")
        private fun deliver(n: String?): Outcome {
            if (n == null) return Outcome.Rejected
            // The package name and uid may be occupied by other reinstalled apps: if the signature doesn't match, don't submit the binder, and undo the changes to exit
            if (!signedAsPinned()) {
                UltronProLog.e(TAG, "$packageName is missing or not signed with the pinned certificate; exiting")
                runCatching { service.releaseAll() }
                exitProcess(0)
            }
            val am = Class.forName("android.app.ActivityManager").getMethod("getService").invoke(null)!!
            val token = Binder()
            val holder = try {
                am.javaClass.getMethod(
                    "getContentProviderExternal", String::class.java, Int::class.javaPrimitiveType,
                    IBinder::class.java, String::class.java,
                ).invoke(am, authority, userId, token, TAG)
            } catch (t: Throwable) {
                UltronProLog.w(TAG, "getContentProviderExternal failed", t)
                return Outcome.Failed
            } ?: return Outcome.Failed
            try {
                // An authority with the same name can only belong to a package; Better to check and not hand over Binder to any app other than ULTRON-PRO
                val info = holder.javaClass.getField("info").get(holder) as? ProviderInfo
                if (info == null || info.packageName != packageName || info.applicationInfo?.uid != appUid) {
                    UltronProLog.e(TAG, "provider $authority does not belong to $packageName/$appUid")
                    return Outcome.Rejected
                }
                val provider = holder.javaClass.getField("provider").get(holder)!!
                val extras = Bundle().apply {
                    putString(HelperHandoff.KEY_NONCE, n)
                    putBinder(HelperHandoff.KEY_BINDER, service)
                    putInt(HelperHandoff.KEY_UID, Process.myUid())
                    putInt(HelperHandoff.KEY_PID, Process.myPid())
                    putString(HelperHandoff.KEY_APK, System.getProperty("java.class.path"))
                    restorePolicy.report(System.currentTimeMillis()).takeUnless { it.empty }?.let { r ->
                        putLong(HelperHandoff.KEY_RESTORED_AT, r.lastRestoredAtMs)
                        putInt(HelperHandoff.KEY_RESTORES, r.recent)
                        putLong(HelperHandoff.KEY_GAVE_UP_AT, r.gaveUpAtMs)
                    }
                }
                // Provider calls with AttributionSource have only been available since Android 12; Earlier systems couldn't be handed over
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
                    UltronProLog.w(TAG, "handoff needs Android 12+")
                    return Outcome.Failed
                }
                val call = provider.javaClass.methods.first {
                    it.name == "call" && it.parameterTypes.size == 5 && it.parameterTypes[0] == AttributionSource::class.java
                }
                val caller = AttributionSource.Builder(Process.myUid()).setPackageName(ShellContext.SHELL_PACKAGE).build()
                val result = call.invoke(provider, caller, authority, HelperHandoff.METHOD_ATTACH, null, extras) as Bundle?
                if (result?.getBoolean(HelperHandoff.KEY_ACCEPTED) != true) {
                    UltronProLog.w(TAG, "handoff rejected: ${result?.getString(HelperHandoff.KEY_REASON)}")
                    return Outcome.Rejected
                }
                val appBinder = result.getBinder(HelperHandoff.KEY_TOKEN) ?: return Outcome.Rejected
                nonce = result.getString(HelperHandoff.KEY_NEXT)
                appToken = appBinder
                try {
                    appBinder.linkToDeath({ worker.post { onAppDied(appBinder) } }, 0)
                } catch (t: Throwable) {
                    worker.post { onAppDied(appBinder) }
                }
                Log.i(TAG, "handed off to $packageName")
                return Outcome.Accepted
            } catch (t: Throwable) {
                UltronProLog.w(TAG, "handoff failed", t)
                return Outcome.Failed
            } finally {
                runCatching {
                    am.javaClass.getMethod(
                        "removeContentProviderExternalAsUser", String::class.java, IBinder::class.java, Int::class.javaPrimitiveType,
                    ).invoke(am, authority, token, userId)
                }
            }
        }

        /** The ULTRON-PRO process is gone: the screen, mute, and clipboard changes it created were removed (just like when the service ended), and the assistant itself remained. */
        private fun onAppDied(token: IBinder) {
            if (appToken !== token) return
            appToken = null
            runCatching { service.releaseAll() }.onFailure { UltronProLog.w(TAG, "cleanup failed", it) }
            if (!installed()) {
                Log.i(TAG, "$packageName is gone; exiting")
                exitProcess(0)
            }
            Log.i(TAG, "$packageName died; waiting for it to come back")
            val death = ++deaths
            worker.postDelayed({ if (death == deaths) maybeRestore() }, HelperRestorePolicy.GRACE_MS)
        }

        /**
         * ULTRON-PRO has been dead for a while and hasn't returned: whether to pull or not depends on its final wish. If you pull, first write back to accessibility services (the system will remove it if forcibly stopped),
         * Then re-handover: When you take the ULTRON-PRO provider, the system will start the process (the provider is not restricted by background startup and does not display the interface).
         * Applications are created as usual, capsules and other services follow suit. The shell can take any App's provider (the same path used by the `content` command).
         */
        private fun maybeRestore() {
            val now = System.currentTimeMillis()
            when (val d = restorePolicy.decide(wish, appBack = appToken != null || retrying, now, forceStopped = forceStopped())) {
                HelperRestorePolicy.Decision.Restore -> Unit
                HelperRestorePolicy.Decision.AppBack -> return
                else -> {
                    Log.i(TAG, "not restoring $packageName: $d")
                    return
                }
            }
            Log.i(TAG, "restoring $packageName (${restorePolicy.report(now).recent} in the last window)")
            if (wish.accessibility) restoreAccessibility()
            retrying = true
            redeliver(0)
        }

        /** Forced stopping will be marked as stopped by the system; If a read fails, it does not guess and maintains the original exception recovery path. */
        private fun forceStopped(): Boolean = runCatching {
            val info = context.packageManager.getApplicationInfo(packageName, 0)
            info.flags and android.content.pm.ApplicationInfo.FLAG_STOPPED != 0
        }.getOrElse { t ->
            UltronProLog.w(TAG, "cannot read stopped state of $packageName", t)
            false
        }

        /** Add ULTRON-PRO's accessibility services back to the system list and turn on the main switch; Other services remain untouched. If you fail, just log and still pull ULTRON-PRO (it will fix itself after it starts). */
        private fun restoreAccessibility() {
            val me = PermissionCommands.accessibilityService(packageName)
            val current = service.runCommand(PermissionCommands.READ_ACCESSIBILITY).getString("output")
            for (cmd in RestoreCommands.accessibility(current, me)) {
                val r = service.runCommand(cmd)
                if (r.getInt("exitCode", -1) != 0) {
                    UltronProLog.w(TAG, "restore accessibility: '$cmd' failed: ${r.getString("output")?.trim()}")
                    return
                }
            }
            Log.i(TAG, "accessibility service of $packageName written back")
        }

        @SuppressLint("DiscouragedPrivateApi")
        private fun installed(): Boolean = runCatching {
            context.packageManager.javaClass.getMethod("getPackageUidAsUser", String::class.java, Int::class.javaPrimitiveType, Int::class.javaPrimitiveType)
                .invoke(context.packageManager, packageName, 0, userId)
            true
        }.getOrElse { t ->
            // Only withdraw when the bag is gone; When the reflection is unavailable, it cannot be clearly seen, so it is pretended to still exist
            val cause = (t as? java.lang.reflect.InvocationTargetException)?.targetException ?: t
            cause !is android.content.pm.PackageManager.NameNotFoundException
        }

        /**
         * Monitor ULTRON-PRO's uid: When the process restarts (from nonexistent to any state), the system will report once, and then the binder will be passed again.
         * I used ActivityManager's uid importance monitoring (to PACKAGE_USAGE_STATS, the shell has it), and the callback was in the binder thread.
         * If registration fails, ULTRON-PRO will cover for you: if you can't wait for the handover, adbd will create a new assistant, and once the new one is accepted, this will be closed.
         */
        @SuppressLint("PrivateApi", "DiscouragedPrivateApi")
        private fun watchUid() {
            runCatching {
                // Create an ActivityManager using the shell package name's context: During registration, the system verifies permissions by the caller's package name
                val manager = ActivityManager::class.java.getDeclaredConstructor(Context::class.java, Handler::class.java)
                    .apply { isAccessible = true }.newInstance(context, worker)
                val listenerClass = Class.forName("android.app.ActivityManager\$OnUidImportanceListener")
                val listener = Proxy.newProxyInstance(HelperProcess::class.java.classLoader, arrayOf(listenerClass)) { proxy, method, a ->
                    when (method.name) {
                        "onUidImportance" -> { onUidImportance(a[0] as Int, a[1] as Int); null }
                        "hashCode" -> System.identityHashCode(proxy)
                        "equals" -> proxy === a?.getOrNull(0)
                        "toString" -> "UltronProHelperUidListener"
                        else -> null
                    }
                }
                ActivityManager::class.java.getMethod("addOnUidImportanceListener", listenerClass, Int::class.javaPrimitiveType)
                    .invoke(manager, listener, ActivityManager.RunningAppProcessInfo.IMPORTANCE_CACHED)
            }.onFailure { UltronProLog.w(TAG, "cannot watch $packageName; relying on the app to restart the helper", it) }
        }

        private fun onUidImportance(uid: Int, importance: Int) {
            if (uid != appUid || importance == ActivityManager.RunningAppProcessInfo.IMPORTANCE_GONE) return
            worker.post { if (appToken == null && !retrying) redeliver(0) }
        }

        /** Re-handover; The provider is temporarily unavailable. Try again after a while; if it still doesn't work, wait for the next ULTRON-PRO launch. */
        private fun redeliver(attempt: Int) {
            if (appToken != null) return
            when (deliver(nonce)) {
                Outcome.Accepted -> retrying = false
                // ULTRON-PRO no longer recognizes this assistant (reinstalled, unpaired, or replaced with a new one): exit
                Outcome.Rejected -> exitProcess(0)
                Outcome.Failed -> {
                    retrying = attempt + 1 < RETRY_DELAYS_MS.size
                    if (retrying) worker.postDelayed({ redeliver(attempt + 1) }, RETRY_DELAYS_MS[attempt + 1])
                }
            }
        }

        /** The currently installed [packageName] still uses this UID, and the signature certificate fingerprint matches the one provided by ULTRON-PRO at startup. If you can't see clearly, you treat it as inconsistent. */
        @SuppressLint("DiscouragedPrivateApi")
        private fun signedAsPinned(): Boolean = runCatching {
            val pm = context.packageManager
            val flags = PackageManager.GET_SIGNING_CERTIFICATES
            val info = if (userId == 0) pm.getPackageInfo(packageName, flags)
            else pm.javaClass.getMethod("getPackageInfoAsUser", String::class.java, Int::class.javaPrimitiveType, Int::class.javaPrimitiveType)
                .invoke(pm, packageName, flags, userId) as PackageInfo
            val signers = info.signingInfo?.apkContentsSigners?.map { it.toByteArray() }
            info.applicationInfo?.uid == appUid && HelperHandoff.certPin(signers) == certPin
        }.getOrElse { t ->
            UltronProLog.w(TAG, "cannot read signing info of $packageName", t)
            false
        }

        /** Only processes with identical process names with the same uid are recognized: other app_process cannot be accidentally damaged. */
        private fun killOtherInstances() {
            val me = Process.myPid()
            val name = HelperHandoff.processName(packageName)
            File("/proc").listFiles()?.forEach { dir ->
                val pid = dir.name.toIntOrNull() ?: return@forEach
                if (pid == me) return@forEach
                val cmdline = runCatching { File(dir, "cmdline").readBytes() }.getOrNull() ?: return@forEach
                val argv0 = String(cmdline.takeWhile { it != 0.toByte() }.toByteArray())
                if (argv0 == name) {
                    Log.i(TAG, "stopping older helper $pid")
                    Process.killProcess(pid)
                }
            }
        }

        companion object {
            private const val PER_USER_RANGE = 100_000
            private val RETRY_DELAYS_MS = longArrayOf(0, 1_000, 3_000, 10_000)
        }
    }
}
