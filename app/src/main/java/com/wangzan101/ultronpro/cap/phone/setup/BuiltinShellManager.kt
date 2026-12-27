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
 * True implementation of built-in assistants: pairing, on-site ADBD or SU assistants, watchdogs. Create a copy from [com.wangzan101.ultronpro.cap.phone.PhoneServices],
 * When the app starts, [start] starts looking at the assistant; [hub] is the landing point where the assistant handed over the binder; [consent] refers to the user's selection of certain capabilities ("Automatically enable wireless debugging" as a reference).
 */
class BuiltinShellManager(context: Context, private val hub: HelperHub, private val consent: () -> RecoveryConsent) {
    private val app = context.applicationContext
    private var started = false

    private val _scanningPorts = MutableStateFlow(false)
    /** Scanning local machine to find wireless debug ports (the boot page shows "Searching locally..."). */
    val scanningPorts: StateFlow<Boolean> = _scanningPorts.asStateFlow()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** On a rooted phone, toggle "Start Mobile Assistant with root" and "Allow ULTRON-PRO to execute root commands"; If it changes, let the watchdog try again according to the new situation. */
    val root = RootControl(app, scope) { engine.rootChanged() }

    /** Shizuku Official API Channel: Check installation/operation/authorization and bind UserService. */
    val shizuku = ShizukuController(app, hub) { engine.shizukuChanged() }

    private val platform: AndroidPlatform by lazy {
        AndroidPlatform(
            app, hub, root, shizuku, scope,
            { lastConnectCandidates = it },
            { _scanningPorts.value = it },
            { lastHelperLaunchStage = it },
        )
    }

    /** When searching for the connection port most recently, each source gave several candidates (for diagnostic information); This process has not been connected to null yet. */
    @Volatile var lastConnectCandidates: ConnectCandidates? = null
        private set

    /** The most recent startup assistant has reached the definitive stage; Does not include passwords, addresses, command lines, or exception texts. */
    @Volatile var lastHelperLaunchStage: String? = null
        private set

    /** Enable wireless debugging for users when starting the assistant: only the app writes system settings itself (no other connections are available when launching the assistant). */
    val wirelessAutoOn: WirelessDebuggingAutoOn by lazy {
        WirelessDebuggingAutoOn(
            wants = { consent().wants(RecoveryCapability.AutoWirelessDebugging) },
            canWrite = { app.checkSelfPermission(PermissionCommands.WRITE_SECURE_SETTINGS) == PackageManager.PERMISSION_GRANTED },
            usable = { !DeveloperSettings.wirelessDebuggingMissing(app.contentResolver) },
            read = platform::wirelessDebugging,
            write = { DeveloperSettings.writeWirelessDebuggingOn(app.contentResolver) },
        )
    }

    /** Pair client + watchdog. */
    val engine: BuiltinShellEngine by lazy {
        BuiltinShellEngine(
            platform, hub.shell, scope, Dispatchers.IO, autoOn = wirelessAutoOn,
        )
    }

    /**
     * For recovery and authorization switches: the assistant runs through it (the assistant connected via USB can also be used);
     * No, just connect each command to the paired ADBD once and disconnect after running.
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

    /** "Start on computer" script: follow the assistant to rewrite it. */
    val usbScript = UsbStartScript(app, hub)

    /** Some people want to use an assistant but don't: a watchdog (only after pairing), and scripts ready for the computer. */
    fun need() {
        engine.need()
        usbScript.refresh()
    }

    /** Refresh Shizuku status; Notify the engine immediately if there are any changes. */
    fun refreshShizuku(): ShizukuPlatformState {
        val before = shizuku.state.value
        val after = shizuku.refresh()
        if (after != before) engine.shizukuChanged()
        return after
    }

    /** Refresh Shizuku's status in the background thread; Notify the engine immediately if there are any changes. */
    fun refreshShizukuAsync() {
        scope.launch(Dispatchers.IO) { refreshShizuku() }
    }

    /** The user entered the wireless debugging port on the boot page: bring it on the next connection (only this time, and once connected, it is recorded as cached), then retry. */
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
        // Wireless debugging is activated and immediately tries to reconnect; When turned off, the status immediately changes to "Wireless Debugging Off"
        app.contentResolver.registerContentObserver(
            DeveloperSettings.wirelessDebuggingUri, false,
            object : ContentObserver(Handler(Looper.getMainLooper())) {
                override fun onChange(selfChange: Boolean) = e.wirelessDebuggingChanged()
            },
        )
        // If stuck on "No Wi-Fi" or wireless debugging is turned off, connect to any Wi-Fi (no need to access the internet) and try again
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
        /** The port entered by the user will be removed on the next connection. */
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
         * In Shizuku's root mode, UserService is uid 0 and cannot create virtual screens (see [HelperHandoff.mustDropRoot]).
         * Ask it to create a built-in assistant: that assistant and adbd are just like when rooted, first downgrade to shell before rebooting, then switch to the provider (verify password, APK, and signature as before).
         * When the handover is complete, let go of Shizuku's one; If you haven't started or transferred anything, just use the root one as usual.
         */
        private suspend fun dropRootShizukuHelper() {
            val bound = withTimeoutOrNull(HANDOFF_WAIT_MS) { hub.shell.first { it != null } } ?: return
            val uid = runCatching { bound.identity()[0] }.getOrNull() ?: return
            if (!HelperHandoff.mustDropRoot(uid)) return
            // Built-in assistant (which then downgrades itself to shell); The handover didn't even happen and started again—the first time might have been because Binder wasn't handed over in time.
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
            // Neither time: diagnostics can tell if the device won't wake up or if the handover time is over, and the call message page can prompt switching to wireless debugging
            launchStage("shizuku_root_shell_handoff_timeout")
            UltronProLog.w(TAG, "shell helper from shizuku root did not hand off; keeping the root one")
        }

        /**
         * Su creates the same assistant as a shell: 'su 2000 -c '<id -u; same command as wireless debugging>''. Read up to 2000 first (su agreed, also switched to shell)
         * Only then did he write the password into standard input; Handover verification and wireless debugging are exactly the same (shell identity, APK, password, signature fingerprint).
         * When the handover reaches (or times out), turn off standard input, and exit sh after reading until the end; Assistants are unaffected in new sessions started by setsid.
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

        // If this item is not written, read null: if you can't see clearly, don't block it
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

        /** After obtaining a connection to adbd, the assistant begins: wireless debugging and sharing the local adb tcpip port. */
        private suspend fun launchOver(open: suspend () -> AdbConnection) {
            // Assistants verify ULTRON-PRO's signature before each handover
            val command = HelperHandoff.command(app.applicationInfo.sourceDir, app.packageName, Process.myUid(), ownCertPin(app))
            launchStage("adb_connecting")
            val connection = open()
            launchStage("adb_connected")
            // Stream with sh on, just keep waiting; Handover is closed only after the time out is reached, and the handover result is still determined by the engine from HelperHub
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

        /** When scanning ports, only scan the local machine itself: 127.0.0.1 and IPv4 addresses on Wi-Fi. */
        private fun localHosts(): List<String> = listOf(LOCALHOST) + runCatching {
            val cm = app.getSystemService(ConnectivityManager::class.java)
            @Suppress("DEPRECATION")
            cm.allNetworks.filter { cm.getNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true }
                .flatMap { cm.getLinkProperties(it)?.linkAddresses.orEmpty() }
                .mapNotNull { (it.address as? Inet4Address)?.hostAddress }
        }.getOrDefault(emptyList())

        /** The range of temporary ports allocated by the system; Some systems don't allow apps to read it; if it can't, it scans the default segment. */
        private fun portRangeText(): String? = runCatching { File(PORT_RANGE_FILE).readText() }.getOrNull()

        override fun stopHelper() {
            val remaining = hub.shell.value
            hub.detachShizuku(remaining)
            val unbind = shizuku.prepareStop()
            if (unbind || remaining != null) {
                scope.launch(Dispatchers.IO) {
                    if (unbind) shizuku.unbindService()
                    // Destroy causes the assistant process to exit on the spot, and this call usually ends with a DeadObjectException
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
        /** Built-in assistants are enabled starting from Android 12; The old system uses a compatible path without the newer screen logo. */
        const val MIN_SDK = Build.VERSION_CODES.S
        private const val PREFS = "builtin_shell"
        private const val SHIZUKU_COMMAND_WAIT_MS = 5_000L
        /** Use the same one for pairing the other locations (PairingCoordinator, PairingCodeReader), and with one command, you can view the entire pairing process. */
        private const val PAIRING_TAG = "UltronProPairing"
        private const val TAG = "UltronProBuiltinShell"
        /** The original Android adbd writes the wireless debugging connection port in this system properties; If unreadable, rely on cache, mDNS, local ports, and user-filled ports. */
        private const val TLS_PORT_PROPERTY = "service.adb.tls.port"
        private const val LOCALHOST = AdbConnectPort.LOCALHOST
        private const val KEY_LOCAL_PORT = "localPortAuthorized"
        private const val LOCAL_PORT_TIMEOUT_MS = 3_000
        private const val PORT_RANGE_FILE = "/proc/sys/net/ipv4/ip_local_port_range"
        private const val HANDOFF_WAIT_MS = 15_000L
        /** How many times can the root assistant be relegated to a shell assistant; Before the handover could be done again, avoiding the slow one-time process. */
        private const val HANDOFF_ATTEMPTS = 2
        /** When the watchdog is activated by the assistant, wait for the su to reply (if authorized, reply immediately; Give the user a moment when the authorization box pops up). */
        private const val ROOT_ASK_MS = 45_000L
    }
}
