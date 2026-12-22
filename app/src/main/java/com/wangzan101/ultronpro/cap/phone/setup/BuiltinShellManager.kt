package com.wangzan101.ultronpro.cap.phone.setup

import com.wangzan101.ultronpro.diag.UltronProLog
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkRequest
import android.net.NetworkCapabilities
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.provider.Settings
import android.util.Log
import com.wangzan101.ultronpro.core.device.adb.AdbConnectPort
import com.wangzan101.ultronpro.core.device.adb.AdbConnection
import com.wangzan101.ultronpro.core.device.adb.ConnectCandidates
import com.wangzan101.ultronpro.core.device.adb.AdbPairing
import com.wangzan101.ultronpro.core.device.adb.AdbServiceTypes
import com.wangzan101.ultronpro.core.device.adb.AdbTls
import com.wangzan101.ultronpro.core.device.adb.LocalPortScan
import com.wangzan101.ultronpro.core.device.adb.NioPortScanner
import com.wangzan101.ultronpro.core.device.adb.PortCache
import com.wangzan101.ultronpro.core.device.shell.BuiltinShellEngine
import com.wangzan101.ultronpro.core.device.shell.BuiltinShellFailure
import com.wangzan101.ultronpro.core.device.shell.BuiltinShellPlatform
import com.wangzan101.ultronpro.core.device.shell.HelperHandoff
import com.wangzan101.ultronpro.core.device.shell.PermissionCommands
import com.wangzan101.ultronpro.core.device.shell.RecoveryCapability
import com.wangzan101.ultronpro.core.device.shell.RecoveryConsent
import com.wangzan101.ultronpro.core.device.shell.WirelessDebuggingAutoOn
import com.wangzan101.ultronpro.core.device.shell.ShellCommandRunner
import com.wangzan101.ultronpro.core.device.shell.ShizukuPlatformState
import com.wangzan101.ultronpro.core.device.shell.SuAnswer
import com.wangzan101.ultronpro.core.device.shell.SuProbe
import com.wangzan101.ultronpro.cap.phone.shell.HelperHub
import com.wangzan101.ultronpro.cap.phone.shell.adb.AndroidAdb
import com.wangzan101.ultronpro.cap.phone.shell.adb.NsdAdbServiceFinder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.net.Inet4Address
import java.util.concurrent.ExecutionException
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicReference

/**
 * Real implementation of built-in helpers: pairing, starting helper via local adbd or su, watchdog. Create a copy by [com.wangzan101.ultronpro.cap.phone.PhoneServices],
 * App starts with a [start] watcher; [hub] is the drop point for an assistant to deliver to Binder; [consent] is the user's choice for those capabilities ("Auto-Open Wireless Debug" to look at it).
 */
class BuiltinShellManager(context: Context, private val hub: HelperHub, private val consent: () -> RecoveryConsent) {
    private val app = context.applicationContext
    private var started = false

    private val _scanningPorts = MutableStateFlow(false)
    /** Searching for wireless debug ports (the guide page shows "in-house search..."). */
    val scanningPorts: StateFlow<Boolean> = _scanningPorts.asStateFlow()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** The two switches on the already KK0KT phone "Start mobile phone assistant with root" "permit ULTRON-PRO to execute the root command" are two; if you change, the doordog will try again as it has been. */
    val root = RootControl(app, scope) { engine.rootChanged() }

    /** Shizuku official API channel: check installation/operation/authorization and bind UserService. */
    val shizuku = ShizukuController(app, hub) { engine.shizukuChanged() }

    private val platform: AndroidPlatform by lazy {
        AndroidPlatform(
            app, hub, root, shizuku, scope,
            { lastConnectCandidates = it },
            { _scanningPorts.value = it },
            { lastHelperLaunchStage = it },
        )
    }

    /** The last time I looked for a connection port, each source gave me several candidates (for diagnostic information); this time the process has not connected yet, which is null. */
    @Volatile var lastConnectCandidates: ConnectCandidates? = null
        private set

    /** The final stage reached during the last start of the assistant; does not include password, address, command line or exception text. */
    @Volatile var lastHelperLaunchStage: String? = null
        private set

    /** Turn on wireless debugging for the user when you want to start the assistant: only the app itself writes the system settings (no other connections are available when you want to start the assistant). */
    val wirelessAutoOn: WirelessDebuggingAutoOn by lazy {
        WirelessDebuggingAutoOn(
            wants = { consent().wants(RecoveryCapability.AutoWirelessDebugging) },
            canWrite = { app.checkSelfPermission(PermissionCommands.WRITE_SECURE_SETTINGS) == PackageManager.PERMISSION_GRANTED },
            usable = { !DeveloperSettings.wirelessDebuggingMissing(app.contentResolver) },
            read = platform::wirelessDebugging,
            write = { DeveloperSettings.writeWirelessDebuggingOn(app.contentResolver) },
        )
    }

    /** Pairing client + watchdog. */
    val engine: BuiltinShellEngine by lazy {
        BuiltinShellEngine(
            platform, hub.shell, scope, Dispatchers.IO, autoOn = wirelessAutoOn,
        )
    }

    /**
     * Recovery and authorization switches are used: the assistant can be run through it (the assistant can be used on the computer via USB without a paired connection);
     * Instead of connecting to the paired adbd separately for each command, it will be disconnected after running.
     */
    val commandRunner = ShellCommandRunner { command ->
        withContext(Dispatchers.IO) {
            if (hub.shell.value == null && engine.shizukuStart) {
                engine.need()
                withTimeoutOrNull(SHIZUKU_COMMAND_WAIT_MS) { hub.shell.first { it != null } }
            }
            val running = hub.shell.value
            if (running != null) {
                running.runCommand(command)?.getString("output").orEmpty()
            } else {
                platform.connect().use { it.exec(command).readText() }
            }
        }
    }

    /** The script "Start with Computer": Is the assistant rewriting it? */
    val usbScript = UsbStartScript(app, hub)

    /** Someone wants to use an assistant but doesn’t have one: a watchdog needs to be paired (it must be paired), and the script is also ready for the computer. */
    fun need() {
        engine.need()
        usbScript.refresh()
    }

    /** Refresh Shizuku status; notify the engine immediately if there are changes. */
    fun refreshShizuku(): ShizukuPlatformState {
        val before = shizuku.state.value
        val after = shizuku.refresh()
        if (after != before) engine.shizukuChanged()
        return after
    }

    /** Refresh Shizuku status in the background thread; notify the engine immediately if there are changes. */
    fun refreshShizukuAsync() {
        scope.launch(Dispatchers.IO) { refreshShizuku() }
    }

    /** The user fills in the wireless debugging port on the boot page: bring it with you the next time you connect (only use this once, it will be cached when connected), and then try again. */
    suspend fun connectWithPort(port: Int) {
        platform.manualPort.set(port)
        engine.retry()
    }

    @Synchronized
    fun start() {
        if (started || Build.VERSION.SDK_INT < MIN_SDK) return
        started = true
        usbScript.start()
        root.refresh()
        refreshShizukuAsync()
        val e = engine
        // Try connecting back as soon as the wireless debugging is open; turn the state off into "wire debugging is off"
        app.contentResolver.registerContentObserver(
            DeveloperSettings.wirelessDebuggingUri, false,
            object : ContentObserver(Handler(Looper.getMainLooper())) {
                override fun onChange(selfChange: Boolean) = e.wirelessDebuggingChanged()
            },
        )
        // If you're stuck without Wi-Fi or without a wire debugging, try it again
        runCatching {
            app.getSystemService(ConnectivityManager::class.java).registerNetworkCallback(
                NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                    .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET).build(),
                object : ConnectivityManager.NetworkCallback() {
                    override fun onAvailable(network: Network) = e.wifiAvailable()
                },
            )
        }
        e.start()
        shizuku.start(refreshNow = false)
    }

    private class AndroidPlatform(
        private val app: Context,
        private val hub: HelperHub,
        private val root: RootControl,
        private val shizuku: ShizukuController,
        private val scope: CoroutineScope,
        private val candidates: (ConnectCandidates) -> Unit,
        private val scanning: (Boolean) -> Unit,
        private val launchStage: (String) -> Unit,
    ) : BuiltinShellPlatform {
        /** The port filled in by the user will be taken away from the next connection. */
        val manualPort = AtomicReference<Int?>(null)
        private val scan = LocalPortScan(NioPortScanner(), ::localHosts, { LocalPortScan.parseRange(portRangeText()) })
        private val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        private val finder = NsdAdbServiceFinder(app)
        private val portCache = object : PortCache {
            override fun load() = prefs.getInt("port", 0).takeIf { it > 0 }
            override fun save(port: Int) { prefs.edit().putInt("port", port).apply() }
        }

        override fun paired() = Build.VERSION.SDK_INT >= MIN_SDK && prefs.getBoolean("paired", false)

        override fun setPaired(paired: Boolean) {
            prefs.edit().putBoolean("paired", paired).apply()
        }

        override fun rootStart() = root.rootStart()

        override fun setRootAnswer(answer: SuAnswer?) = root.setStartAnswer(answer)

        override fun requestRootStart(): Boolean {
            root.requestStart()
            return true
        }

        override fun shizukuState(): ShizukuPlatformState = shizuku.state.value

        override suspend fun launchHelperViaShizuku(): BuiltinShellFailure? {
            shizuku.launchHelper()?.let { return it }
            dropRootShizukuHelper()
            return null
        }

        /**
         * UserService is uid 0 in Shizuku mode and cannot build virtual screens (see [HelperHandoff.mustDropRoot]).
         * Ask it to create a built-in assistant: This assistant is the same as when adbd is root. It first drops to the shell and then starts again, and is handed over by the provider (the password, APK, and signature are still checked).
         * If it is transferred, let go of the Shizuku one; if it is not completed or transferred, just use the root one.
         */
        private suspend fun dropRootShizukuHelper() {
            val bound = withTimeoutOrNull(HANDOFF_WAIT_MS) { hub.shell.first { it != null } } ?: return
            val uid = runCatching { bound.identity()[0] }.getOrNull() ?: return
            if (!HelperHandoff.mustDropRoot(uid)) return
            // One of the built-in assistants (which itself was reduced to shell); the hand-overs were made before it was ready -- the first time it might have been too late to hand over Binder.
            repeat(HANDOFF_ATTEMPTS) { attempt ->
                val started = runCatching {
                    bound.startShellHelper(app.applicationInfo.sourceDir, app.packageName, Process.myUid(), ownCertPin(app), hub.issueLaunchNonce())
                }.getOrDefault(false)
                if (!started) {
                    UltronProLog.w(TAG, "shizuku runs as root and could not start a shell helper; keeping the root one")
                    launchStage("shizuku_root_shell_start_failed")
                    return
                }
                if (withTimeoutOrNull(HANDOFF_WAIT_MS) { hub.shell.first { it != null && it !== bound } } != null) {
                    Log.i(TAG, "shizuku runs as root: switched to a shell helper")
                    launchStage("shizuku_root_shell_switched")
                    shizuku.stopHelper()
                    return
                }
                UltronProLog.w(TAG, "shell helper from shizuku root did not hand off (attempt ${attempt + 1})")
            }
            // Both times, the diagnosis shows whether it's not coming up or going over time, and the phone page can be used to suggest that it is debugging
            launchStage("shizuku_root_shell_handoff_timeout")
            UltronProLog.w(TAG, "shell helper from shizuku root did not hand off; keeping the root one")
        }

        /**
         * The long run. su Here. shell I'm the same assistant.:`su 2000 -c '<id -u; Same command as wireless debugging.>'`. Read it first 2000(su I promised. I cut it. shell)
         * Only then write the password into the standard input; the handover check is exactly the same as the wireless debugging (shell identity, APK, password, signature fingerprint).
         * After the handover reaches (or times out) and then closes the standard input, sh will exit after reading to the end; the assistant will not be affected in the session started by setsid.
         */
        override suspend fun launchHelperAsRoot(): SuAnswer? {
            val su = RootShell.su() ?: return null.also { root.suGone() }
            val command = HelperHandoff.rootCommand(app.applicationInfo.sourceDir, app.packageName, Process.myUid(), ownCertPin(app))
            val p = RootShell.start(SuProbe.shellArgs(su, command))
            val before = hub.shell.value
            try {
                val uid = try {
                    runInterruptible { RootShell.readUid(p, ROOT_ASK_MS) }
                } catch (e: TimeoutException) {
                    return SuAnswer.NoAnswer
                } catch (e: ExecutionException) {
                    return SuAnswer.Denied
                }
                when (uid) {
                    null -> return SuAnswer.Denied
                    HelperHandoff.SHELL_UID -> Unit
                    else -> return SuAnswer.WrongUid
                }
                p.outputStream.apply {
                    write(HelperHandoff.stdinLine(hub.issueLaunchNonce()))
                    flush()
                }
                withTimeoutOrNull(HANDOFF_WAIT_MS) { hub.shell.first { s -> s != null && s !== before } }
                return SuAnswer.Granted
            } finally {
                runCatching { p.outputStream.close() }
                if (!p.waitFor(2, TimeUnit.SECONDS)) p.destroy()
            }
        }

        override fun localPortAuthorized() = prefs.getBoolean(KEY_LOCAL_PORT, false)

        override fun setLocalPortAuthorized(on: Boolean) {
            prefs.edit().putBoolean(KEY_LOCAL_PORT, on).apply()
        }

        override suspend fun launchHelperViaLocalPort() {
            val tls = AndroidAdb.tls(AndroidAdb.identity(app))
            launchOver { AdbConnection.open(LOCALHOST, AdbConnectPort.TCPIP_PORT, tls, timeoutMs = LOCAL_PORT_TIMEOUT_MS) }
        }

        override suspend fun authorizeLocalPort(): Boolean = runCatching {
            val tls = AndroidAdb.tls(AndroidAdb.pairingIdentity(app))
            AdbConnection.open(LOCALHOST, AdbConnectPort.TCPIP_PORT, tls, timeoutMs = LOCAL_PORT_TIMEOUT_MS, offerKey = true).close()
            Log.i(PAIRING_TAG, "local adb port accepted our key")
            true
        }.getOrElse {
            Log.i(PAIRING_TAG, "local adb port not authorized: ${it.message}")
            false
        }

        override fun usbStarted() = prefs.getBoolean("usbStarted", false)

        override fun setUsbStarted(on: Boolean) {
            prefs.edit().putBoolean("usbStarted", on).apply()
        }

        // This one doesn't read out of time
        override fun wirelessDebugging(): Boolean? =
            Settings.Global.getString(app.contentResolver, DeveloperSettings.ADB_WIFI_ENABLED)?.let { it == "1" }

        override fun wifiConnected(): Boolean = runCatching {
            val cm = app.getSystemService(ConnectivityManager::class.java)
            @Suppress("DEPRECATION")
            cm.allNetworks.any { cm.getNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true }
        }.getOrDefault(true)

        override suspend fun findPairingPorts(timeoutMs: Long): List<Int> =
            finder.findPorts(AdbServiceTypes.PAIRING, timeoutMs)
                .also { Log.i(PAIRING_TAG, if (it.isNotEmpty()) "found pairing ports $it" else "no pairing window within $timeoutMs ms") }

        override fun pair(port: Int, code: String) {
            AdbPairing(AndroidAdb.tls(AndroidAdb.pairingIdentity(app))).pair(LOCALHOST, port, code)
        }

        override suspend fun launchHelper() {
            launchStage("preparing")
            val tls = AndroidAdb.tls(AndroidAdb.identity(app))
            launchOver { connect(tls) }
        }

        /** After getting a connection to adbd, start the assistant: wireless debugging is shared with the local adb tcpip port. */
        private suspend fun launchOver(open: suspend () -> AdbConnection) {
            // Check ULTRON-PRO signatures before each hand-over
            val command = HelperHandoff.command(app.applicationInfo.sourceDir, app.packageName, Process.myUid(), ownCertPin(app))
            launchStage("adb_connecting")
            val connection = open()
            launchStage("adb_connected")
            // The flow of sh is always waiting; the delivery is then turned off (or overtime), and the transfer results are still judged by the engine from HelperHub
            val before = hub.shell.value
            connection.use {
                val stream = it.exec(command)
                launchStage("exec_opened")
                stream.write(HelperHandoff.stdinLine(hub.issueLaunchNonce()))
                launchStage("launch_nonce_written")
                val handedOff = withTimeoutOrNull(HANDOFF_WAIT_MS) { hub.shell.first { s -> s != null && s !== before } }
                launchStage(if (handedOff != null) "handoff_received" else "handoff_timeout")
            }
        }

        suspend fun connect(tls: AdbTls = AndroidAdb.tls(AndroidAdb.identity(app))): AdbConnection =
            AdbConnectPort(
                ::tlsPort, finder, portCache, report = candidates, scan = scan, manual = { manualPort.getAndSet(null) }, scanning = scanning,
            ).connect { host, port -> AdbConnection.open(host, port, tls) }

        /** When scanning ports, only scan the machine itself: 127.0.0.1 and the IPv4 address on Wi-Fi. */
        private fun localHosts(): List<String> = listOf(LOCALHOST) + runCatching {
            val cm = app.getSystemService(ConnectivityManager::class.java)
            @Suppress("DEPRECATION")
            cm.allNetworks.filter { cm.getNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true }
                .flatMap { cm.getLinkProperties(it)?.linkAddresses.orEmpty() }
                .mapNotNull { (it.address as? Inet4Address)?.hostAddress }
        }.getOrDefault(emptyList())

        /** The range of temporary ports allocated by the system; some systems do not allow the app to read, and if it cannot be read, it scans the default section. */
        private fun portRangeText(): String? = runCatching { File(PORT_RANGE_FILE).readText() }.getOrNull()

        override fun stopHelper() {
            val remaining = hub.shell.value
            hub.detachShizuku(remaining)
            val unbind = shizuku.prepareStop()
            if (unbind || remaining != null) {
                scope.launch(Dispatchers.IO) {
                    if (unbind) shizuku.unbindService()
                    // destroy will cause the helper process to exit on the spot, and this call will most likely end with DeadObjectException
                    if (remaining != null) runCatching { remaining.destroy() }
                }
            }
        }

        override fun forget() {
            root.turnOffStart()
            hub.forget()
            AndroidAdb.forget(app)
            prefs.edit().remove("port").remove(KEY_LOCAL_PORT).apply()
        }

        @SuppressLint("PrivateApi")
        private fun tlsPort(): Int? = runCatching {
            Class.forName("android.os.SystemProperties").getMethod("get", String::class.java)
                .invoke(null, TLS_PORT_PROPERTY) as String?
        }.getOrNull()?.trim()?.toIntOrNull()
    }

    companion object {
        /** Built-in helper enabled as of Android 12; older systems use compatibility path without newer screen flags. */
        const val MIN_SDK = Build.VERSION_CODES.S
        private const val PREFS = "builtin_shell"
        private const val SHIZUKU_COMMAND_WAIT_MS = 5_000L
        /** Use the same one as the other parts of pairing (PairingCoordinator, PairingCodeReader). You can read the pairing process by pressing one command. */
        private const val PAIRING_TAG = "UltronProPairing"
        private const val TAG = "UltronProBuiltinShell"
        /** Android original adbd writes the wireless debugging connection port in this system property; if it cannot be read, it relies on cache, mDNS, scanning the local port and the port filled in by the user. */
        private const val TLS_PORT_PROPERTY = "service.adb.tls.port"
        private const val LOCALHOST = AdbConnectPort.LOCALHOST
        private const val KEY_LOCAL_PORT = "localPortAuthorized"
        private const val LOCAL_PORT_TIMEOUT_MS = 3_000
        private const val PORT_RANGE_FILE = "/proc/sys/net/ipv4/ip_local_port_range"
        private const val HANDOFF_WAIT_MS = 15_000L
        /** The root assistant can be started a few times at most when it is downgraded to the shell assistant; it can be started again before handover to avoid one-time slowdown. */
        private const val HANDOFF_ATTEMPTS = 2
        /** The watchdog waits for su to answer when su starts up as an assistant (as soon as authorized; give the user a moment to play the authorization box). */
        private const val ROOT_ASK_MS = 45_000L
    }
}
