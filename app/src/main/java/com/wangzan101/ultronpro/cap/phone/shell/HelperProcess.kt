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
 * Internal Assistant process entry. ULTRON-PRO started with the current wireless debugging (exec: service for adbd) as shell:
 * `CLASSPATH=<base.apk> app_process /system/bin --nice-name=<Package Name>:helper com.wangzan101.ultronpro.shell.HelperMain <Package Name> <UltronPro It's... uid> <Signing fingerprints>`,
 * One-time password reads a line from standard input (see [HelperHandoff.command]). The computer also runs from the USB debugging to "start with the computer" script, with the same command and parameters
 * (See [HelperHandoff.usbScript]); It is also used as a shell on a rooted phone via `su 2000 -c` (see [HelperHandoff.rootCommand]).
 *
 * The privilege logic is all in [ShellService]; here it is only responsible for handing over its Binder to ULTRON-PRO and not exiting after the ULTRON-PRO process ends:
 * Undo the changes left by ULTRON-PRO and re-transmit them when ULTRON-PRO starts up again. When ULTRON-PRO has not come back for a while after its death, and the wish ([RestoreWish]) it handed over to it is about to be restored,
 * Write its accessibility service back to the system list, and then pull up its process through the handover provider (see [HelperRestorePolicy]).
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
        // Close: standard input is used only for passwords
        val launchNonce = runCatching { System.`in`.bufferedReader().readLine()?.trim() }.getOrNull()
        runCatching { System.`in`.close() }
        if (launchNonce.isNullOrEmpty()) {
            UltronProLog.e(TAG, "no nonce on stdin")
            exitProcess(2)
        }
        if (HelperHandoff.mustDropRoot(Process.myUid())) relaunchAsShell(packageName, appUid, certPin, launchNonce)
        // ShellContext must have a main thread Looper when building its own ActivityThread
        Looper.prepareMainLooper()
        val service = ShellService(allowedUid = appUid)
        // For apps that were killed in mute mode last time and did not have time to recover, please return the sound first.
        service.recoverMuted()
        val helper = Helper(service, packageName, appUid, certPin)
        helper.start(launchNonce)
        Looper.loop()
    }

    /**
     * Assistant started by root (uid 0): adbd itself is started by wireless debugging when root (adb root, root debugging is enabled in ROM).
     * and root mode, which is transferred from UserService (see [ShellService.startShellHelper]). ULTRON-PRO only receives help from shell.
     * Binder recognizes the identity of the process when it opens /dev/binder. Changing the uid in this process does not count: first drop to shell, then start another assistant as shell and give it the password.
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
        /** Handover and ULTRON-PRO death processing are all arranged on this thread, without interleaving with each other or blocking the main thread. */
        private val worker = Handler(HandlerThread("helper-handoff").apply { start() }.looper)
        /** Password for next handover (reissued when ULTRON-PRO was accepted last time). */
        private var nonce: String? = null
        /** The token handed to us by the ULTRON-PRO process; null means ULTRON-PRO is not available now. */
        private var appToken: IBinder? = null
        private var retrying = false
        /** The last wish handed in by ULTRON-PRO; the assistant does nothing when it first wakes up. */
        private var wish = RestoreWish.NONE
        private val restorePolicy = HelperRestorePolicy()
        /** Every time ULTRON-PRO dies, add one: during the moment of waiting, ULTRON-PRO comes back and dies again, and the previous wait is invalid. */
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
                    // ULTRON-PRO accepted this one: all previous (or remaining) helper instances should go
                    killOtherInstances()
                    watchUid()
                }
                Outcome.Rejected -> exitProcess(0)
                Outcome.Failed -> exitProcess(1)
            }
        }

        private enum class Outcome { Accepted, Rejected, Failed }

        /** Get the provider of ULTRON-PRO via ActivityManager (same as `content call`), and hand over the Binder and self-reported uid/pid. */
        @SuppressLint("PrivateApi", "DiscouragedPrivateApi")
        private fun deliver(n: String?): Outcome {
            if (n == null) return Outcome.Rejected
            // Package name and uid may be occupied by other re-mounted App: signature not valid for Binder, unmodified exit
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
                // authority may only belong to one package; check that Binder is not handed over to ULTRON-PRO outside App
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
                // provider with AttributionSource only from Android 12; earlier systems cannot be handed over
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

        /** The ULTRON-PRO process is gone: the screen, mute, and clipboard changes it created are removed (the same as when the service ended), and the assistant itself remains. */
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
         * ULTRON-PRO is not back yet: it's the last thing it wants
         * Re-handover: When you take the provider of ULTRON-PRO, the system will start its process (the provider is not subject to background startup restrictions and does not display the interface).
         * The Application is created as usual, and capsules and other services follow. The shell can get the provider of any App (the same path used by the `content` command).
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

        /** If forced to stop, the system will record the stopped mark; no guess will be made when the read fails, and the original exception recovery path will be maintained. */
        private fun forceStopped(): Boolean = runCatching {
            val info = context.packageManager.getApplicationInfo(packageName, 0)
            info.flags and android.content.pm.ApplicationInfo.FLAG_STOPPED != 0
        }.getOrElse { t ->
            UltronProLog.w(TAG, "cannot read stopped state of $packageName", t)
            false
        }

        /** Add ULTRON-PRO accessibility back to the list of systems, open the total switch; no other service is moving. Failure is only to log and pull ULTRON-PRO (it will be repaired itself when it rises). */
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
            // The package is not available until the exit; the reflection is not visible when it is not available, as if it is still there
            val cause = (t as? java.lang.reflect.InvocationTargetException)?.targetException ?: t
            cause !is android.content.pm.PackageManager.NameNotFoundException
        }

        /**
         * Staring at the uid of ULTRON-PRO: when the process restarts (from non-existence to any state), the system will report once, and then hand over the Binder again.
         * The uid importance monitor of ActivityManager is used (PACKAGE_USAGE_STATS is required, the shell has it), and the callback is in the binder thread.
         * When the registration fails, ULTRON-PRO will take care of the situation: before the handover, a new assistant will be created through adbd, and this will be terminated after the new one is accepted.
         */
        @SuppressLint("PrivateApi", "DiscouragedPrivateApi")
        private fun watchUid() {
            runCatching {
                // Create a context for a ActivityManager: registration system with a shell package name to check permissions by the caller package name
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

        /** Re-interput; provider is not available for the time being, so try again a few times later, but not just wait for the next ULTRON-PRO to get up. */
        private fun redeliver(attempt: Int) {
            if (appToken != null) return
            when (deliver(nonce)) {
                Outcome.Accepted -> retrying = false
                // ULTRON-PRO does not recognize this assistant (has been reinstalled, unpaired, or has been replaced with a new one): Exit
                Outcome.Rejected -> exitProcess(0)
                Outcome.Failed -> {
                    retrying = attempt + 1 < RETRY_DELAYS_MS.size
                    if (retrying) worker.postDelayed({ redeliver(attempt + 1) }, RETRY_DELAYS_MS[attempt + 1])
                }
            }
        }

        /** The [packageName] that is now in the bag is still the same uid, the signature certificate fingerprint that was given by ULTRON-PRO at startup. It is not always consistent. */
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

        /** Only processes with the same uid and the same process name are recognized: other app_processes cannot be accidentally damaged. */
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
