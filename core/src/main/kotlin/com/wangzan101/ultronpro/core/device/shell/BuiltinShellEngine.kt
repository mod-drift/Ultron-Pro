package com.wangzan101.ultronpro.core.device.shell

import com.wangzan101.ultronpro.core.device.adb.AdbConnectionException
import com.wangzan101.ultronpro.core.device.adb.AdbKeyUnreadableException
import com.wangzan101.ultronpro.core.device.adb.AdbPairingException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** Platform capabilities required by the engine. Blocking calls are executed on the IO scheduler. */
interface BuiltinShellPlatform {
    fun paired(): Boolean
    fun setPaired(paired: Boolean)
    /** Wireless debugging switch; if not read, it will be null (do not block going down). */
    fun wirelessDebugging(): Boolean?
    fun wifiConnected(): Boolean
    suspend fun findPairingPorts(timeoutMs: Long): List<Int>
    /** Pair with pairing code; throw [AdbPairingException] on failure. */
    fun pair(port: Int, code: String)
    /** Connect the local adbd and start the assistant (not waiting for handover); if it fails, [AdbConnectionException] will be thrown, and if the stored key cannot be read, [AdbKeyUnreadableException] will be thrown. */
    suspend fun launchHelper()
    /** Let the running assistant undo the changes and exit; otherwise, do nothing. */
    fun stopHelper()
    /** Delete the key pair and the interface order.;"Use root And then, turn it off.(Disable the match is to stop cell phone operations.,The doordogs are gone. su Get your assistant back.)。 */
    fun forget()
    /** When the assistant was closed before pairing (started from the computer via USB): when it stops, it will tell the user how to start again, instead of treating it as if it has never been set up. Persistence. */
    fun usbStarted(): Boolean
    fun setUsbStarted(on: Boolean)
    /** Whether or not to use "start with root" at this time (user switch, previous reply for su, su); this path is not available by default. */
    fun rootStart(): RootStart = RootStart.Off
    /**
     * Returning to su 's reply by su 's assistant (which varies from shell to shell): The assistant was already in the [SuAnswer.Granted], the connection was by engine, etc.;
     * If su cannot be found on the phone, it is null. An exception is thrown on failure (as if the reason is unknown).
     */
    suspend fun launchHelperAsRoot(): SuAnswer? = null
    /** Write the su response, lasting; null forgets the last rejection (user point-up retry). */
    fun setRootAnswer(answer: SuAnswer?) {}
    /** Retry after user explicitly clicks Root failed. Returning true indicates that the platform has initiated asynchronous authorization and will notify the engine upon completion. */
    fun requestRootStart(): Boolean = false
    /** The installation, running and authorization status of Shizuku at this moment; not available by default. */
    fun shizukuState(): ShizukuPlatformState = ShizukuPlatformState.Unavailable
    /** Call up the assistant via Shizuku (not waiting for handover); return null if successful, return specific reason if failed. */
    suspend fun launchHelperViaShizuku(): BuiltinShellFailure? = BuiltinShellFailure.ShizukuNotRunning
    /** The key to the current `adb tcpip` port is trusted (user clicked "permissive to debug USB"): ULTRON-PRO can help itself when the port is open. Lasting. */
    fun localPortAuthorized(): Boolean = false
    fun setLocalPortAuthorized(on: Boolean) {}
    /** Start the assistant through the local `adb tcpip` port (not waiting for handover); if it fails, [AdbConnectionException] will be thrown. */
    suspend fun launchHelperViaLocalPort() {
        throw AdbConnectionException(AdbConnectionException.Reason.CONNECT_FAILED, "no local adb port")
    }
    /**
     * This is a `adb tcpip` port that remembers the key to ULTRON-PRO when it is open: Handshot "Can USB be Debugged"?
     * Returns true if confirmed; returns false if the port is not open or no one is allowed.
     */
    suspend fun authorizeLocalPort(): Boolean = false
}

/** Interval of watchdog restart assistant: wait for base·2^(n-1) after nth failure, capped at [maxMs]; stop and wait for someone or switch change after [maxAttempts] consecutive failures. */
data class Backoff(val baseMs: Long = 2_000, val maxMs: Long = 60_000, val maxAttempts: Int = 5) {
    fun delayAfter(failures: Int): Long? {
        if (failures >= maxAttempts) return null
        return (baseMs shl (failures - 1).coerceIn(0, 20)).coerceAtMost(maxMs)
    }
}

object BuiltinShellFailures {
    fun ofPairing(reason: AdbPairingException.Reason) = when (reason) {
        AdbPairingException.Reason.WRONG_CODE -> BuiltinShellFailure.WrongCode
        // All the matching ports are not connected: the matching windows may have closed (ports disappear with windows)
        AdbPairingException.Reason.CONNECT_FAILED -> BuiltinShellFailure.PairingWindowClosed
        AdbPairingException.Reason.TLS_FAILED, AdbPairingException.Reason.PROTOCOL -> BuiltinShellFailure.Unknown
        AdbPairingException.Reason.NOT_LOCAL -> BuiltinShellFailure.NotLocal
    }

    fun ofConnection(reason: AdbConnectionException.Reason) = when (reason) {
        AdbConnectionException.Reason.UNAUTHORIZED -> BuiltinShellFailure.AuthorizationRevoked
        AdbConnectionException.Reason.NOT_LOCAL -> BuiltinShellFailure.NotLocal
        AdbConnectionException.Reason.CONNECT_FAILED,
        AdbConnectionException.Reason.TLS_FAILED,
        AdbConnectionException.Reason.PROTOCOL -> BuiltinShellFailure.ConnectFailed
    }

    /** It is useless to try again by the watchdog: the key is revoked, the address is illegal, there is no Wi-Fi, and Shizuku/authorization is missing. It needs to wait for the user or switch to change. */
    fun retryable(f: BuiltinShellFailure) = f == BuiltinShellFailure.ConnectFailed ||
        f == BuiltinShellFailure.HelperStartFailed || f == BuiltinShellFailure.ShizukuBindFailed ||
        f == BuiltinShellFailure.Unknown
}

/**
 * Built-in assistant status and watchdog. [helper] If the value is there, the assistant’s Binder is at hand (Running);
 * Not a time.:UltronPro I can get up.(User has opened "Use" root Start it up. It works.,Or a match.)Just wait. [graceMs](The living assistant will be here. UltronPro You'll be able to turn yourself in when you get up.),
 * Start another one: first go through su (see [BuiltinShellPlatform.rootStart]), if it doesn’t work or it’s not opened, go through adbd; if it fails, press [backoff] to try again.
 * su writes down when it refuses or does not reply, and does not ask for more questions, waiting for the user point to try again.
 * When you want to start the assistant, wireless debugging is turned off. If there is [autoOn], it will be turned on for the user first (see [WirelessDebuggingAutoOn] for conditions and stopping rules).
 */
class BuiltinShellEngine(
    private val platform: BuiltinShellPlatform,
    private val helper: StateFlow<Any?>,
    private val scope: CoroutineScope,
    private val io: CoroutineDispatcher,
    private val backoff: Backoff = Backoff(),
    private val graceMs: Long = 3_000,
    private val handoffTimeoutMs: Long = 15_000,
    private val discoveryTimeoutMs: Long = 10 * 60_000L,
    private val pairingPortTimeoutMs: Long = 5_000,
    private val autoOn: WirelessDebuggingAutoOn? = null,
) : BuiltinShellControl {
    private val _status = MutableStateFlow(initialStatus())
    override val status: StateFlow<BuiltinShellStatus> = _status.asStateFlow()
    private val _discovery = MutableStateFlow<PairingDiscovery>(PairingDiscovery.Idle)
    override val pairingDiscovery: StateFlow<PairingDiscovery> = _discovery.asStateFlow()

    /** The exception category and description of the latest pairing or connection failure (for diagnostic information, the original text is not desensitized); cleared after connection. */
    @Volatile var lastError: String? = null
        private set

    private val launchLock = Mutex()
    private var failures = 0
    private var retryJob: Job? = null
    private val pairingLock = Mutex()
    private val discoveryLock = Mutex()
    private var discoveryJob: Job? = null
    private var pendingImmediate = false
    private var started = false

    override val paired: Boolean get() = platform.paired()

    override val shizukuStart: Boolean
        get() = platform.shizukuState().ready

    override val restart: HelperRestart get() = when {
        platform.shizukuState().ready || (!platform.paired() && platform.shizukuState().installed) -> HelperRestart.Shizuku
        platform.paired() -> HelperRestart.Wireless
        platform.localPortAuthorized() -> HelperRestart.LocalPort
        platform.usbStarted() -> HelperRestart.UsbCommand
        else -> HelperRestart.None
    }

    override val rootStart: Boolean get() = platform.rootStart() == RootStart.Ready

    /** ULTRON-PRO self-starting assistant: Shizuku ready, su, paired wireless debugging or authorized local port. */
    private fun selfStart(): Boolean = platform.shizukuState().ready || rootStart || adbStart()

    /** Obtained via adbd: Wireless debugging has been configured, or the `adb tcpip` port of this machine has recognized the ULTRON-PRO key. */
    private fun adbStart(): Boolean = platform.paired() || platform.localPortAuthorized()

    /** Only accessed by the collection coroutine handed over by the assistant to prevent two handovers from requesting authorization at the same time. */
    private var localPortAuthorization: Job? = null

    /**
     * The assistant is generated from the computer via USB (not paired, not authorized to the local port): when the local port is opened in the command, let it recognize the ULTRON-PRO key while the user is next to the phone.
     * In the future, if the assistant is stopped and ULTRON-PRO is updated, ULTRON-PRO will be able to start the assistant via this port. If the port is not open, nothing will be done.
     */
    private fun askLocalPort() {
        if (localPortAuthorization?.isCompleted == false || platform.paired() || platform.localPortAuthorized()) return
        if (platform.rootStart() != RootStart.Off) return
        localPortAuthorization = scope.launch {
            val ok = runCatching { withContext(io) { platform.authorizeLocalPort() } }.getOrDefault(false)
            if (ok) platform.setLocalPortAuthorized(true)
        }
    }

    private fun initialStatus(): BuiltinShellStatus = when {
        helper.value != null -> BuiltinShellStatus.Running
        selfStart() -> BuiltinShellStatus.Connecting
        // The computer's assistant may be alive. Wait for him to turn over
        platform.usbStarted() -> BuiltinShellStatus.Connecting
        else -> idleStatus()
    }

    /**
     * The status of ULTRON-PRO when it cannot get up on its own and there is no assistant in hand: not paired, root is not used, the computer has not started up but Shizuku is installed. What step is missing in Shizuku?
     * Otherwise, it depends on root, computer startup or not paired.
     */
    private fun idleStatus(): BuiltinShellStatus =
        if (!platform.paired() && platform.rootStart() == RootStart.Off && !platform.usbStarted() && platform.shizukuState().installed) {
            BuiltinShellStatus.Failed(platform.shizukuState().failure())
        } else {
            wirelessOrRootIdleStatus()
        }

    private fun wirelessOrRootIdleStatus(): BuiltinShellStatus {
        platform.rootStart().failure?.let { return BuiltinShellStatus.Failed(it) }
        return if (platform.usbStarted()) BuiltinShellStatus.Failed(BuiltinShellFailure.UsbHelperStopped) else BuiltinShellStatus.NotPaired
    }

    /** Start looking at the assistant: Restart when disconnected. Only called when the function is turned on. */
    @Synchronized
    fun start() {
        if (started) return
        started = true
        var first = true
        scope.launch {
            helper.collect { h ->
                if (h != null) {
                    synchronized(this@BuiltinShellEngine) { failures = 0; retryJob?.cancel(); pendingImmediate = false }
                    lastError = null
                    autoOn?.reset()
                    // It's not a match, it's no use, it's a root or Shizuku, it's a computer. It stops to know how to hint
                    if (!platform.paired() && platform.rootStart() == RootStart.Off && !shizukuStart) {
                        platform.setUsbStarted(true)
                        askLocalPort()
                    }
                    _status.value = BuiltinShellStatus.Running
                } else if (!selfStart()) {
                    // The assistant that is still alive when the App first starts will be handed over by itself; if it breaks after using it, it may be replaced by a new one:
                    // We'll wait till it stops before the interface stops
                    if (platform.usbStarted()) {
                        _status.value = BuiltinShellStatus.Connecting
                        schedule(graceMs)
                    } else {
                        _status.value = idleStatus()
                    }
                } else {
                    if (_status.value == BuiltinShellStatus.Running) _status.value = BuiltinShellStatus.Connecting
                    val alreadyImmediate = synchronized(this@BuiltinShellEngine) { pendingImmediate && retryJob?.isActive == true }
                    if (!alreadyImmediate) {
                        schedule(if (first) (if (shizukuStart) 0L else graceMs) else backoff.baseMs)
                    }
                }
                first = false
            }
        }
    }

    /** Some people need help without: they don't get up, they don't get focused, they get up once. */
    fun need() {
        if (helper.value != null || !selfStart()) return
        synchronized(this) { if (retryJob?.isActive == true) return }
        if (launchLock.isLocked) return
        schedule(0)
    }

    /**
     * The answer to the switch "start with root" or to the su has changed (user opens, turns off, reauthorizes): without the assistant, try again from the beginning as new as it is;
     * ULTRON-PRO can't get up and change it.
     */
    fun rootChanged() {
        if (helper.value != null) return
        synchronized(this) {
            failures = 0
            retryJob?.cancel()
            retryJob = null
            pendingImmediate = false
        }
        if (selfStart()) schedule(0) else _status.value = idleStatus()
    }

    /** Shizuku status or authorization has changed: keep running if there is an assistant; otherwise, try the new status immediately or change the status accordingly. */
    fun shizukuChanged() {
        synchronized(this) {
            failures = 0
            retryJob?.cancel()
            retryJob = null
            pendingImmediate = false
        }
        if (helper.value != null) return
        if (selfStart()) schedule(0) else _status.value = idleStatus()
    }

    /**
     * The wireless debugging switch has changed: Just turn it on and try again from the beginning. When it is turned off, it only changes the status, and does not turn it on for the user immediately (the user may turn it off by himself), but wait until he wants to use the assistant.
     * ULTRON-PRO does not move when it is writing this switch: the system may turn it back immediately, depending on the writing side.
     */
    fun wirelessDebuggingChanged() {
        // Wireless debugging without su starter assistant
        if (helper.value != null || !platform.paired() || rootStart) return
        if (autoOn?.writing == true) return
        if (platform.wirelessDebugging() == false) {
            if (!shizukuStart) _status.value = offStatus()
            return
        }
        autoOn?.reset()
        synchronized(this) { failures = 0 }
        schedule(0)
    }

    /**
     * The first time that the Wi-Fi: was connected, it was stuck in "without Wi-Fi" and then it was tried again (without Internet access); when it was possible to open the wireless debugging for users, it was possible to create a new system of online access to the Internet
     * If the wireless debugging is stuck and turned off (including the previous network is not allowed), try again immediately. If you change networks, rejections on the previous network no longer count.
     */
    fun wifiAvailable() {
        autoOn?.reset()
        val s = _status.value
        val off = s == BuiltinShellStatus.WirelessDebuggingOff || s == BuiltinShellStatus.Failed(BuiltinShellFailure.WifiNotAllowed)
        if (s != BuiltinShellStatus.Failed(BuiltinShellFailure.NoWifi) && !(autoOn != null && off)) return
        synchronized(this) { failures = 0 }
        schedule(0)
    }

    /** The status displayed when wireless debugging is turned off: If this Wi-Fi has just been dialed back by the system, tell the truth, otherwise it is turned off. */
    private fun offStatus(): BuiltinShellStatus =
        if (autoOn?.blocked?.value == AutoOnBlock.NotAllowedHere) BuiltinShellStatus.Failed(BuiltinShellFailure.WifiNotAllowed)
        else BuiltinShellStatus.WirelessDebuggingOff

    /** Wireless debugging is turned off: if it can be turned on for the user, it will be turned on. If it is turned back on, it will return true and then connect; otherwise, it will return false after writing the status. */
    private suspend fun turnOnWirelessDebugging(): Boolean {
        val auto = autoOn ?: return false.also { _status.value = offStatus() }
        when (val g = auto.gate(platform.wifiConnected())) {
            AutoOnGate.Act -> {
                _status.value = BuiltinShellStatus.Connecting
                if (withContext(io) { auto.turnOn() }) return true
            }
            // It's too close to the last one: one more time
            is AutoOnGate.Wait -> synchronized(this) {
                retryJob = scope.launch {
                    delay(g.ms)
                    launchOnce()
                }
            }
            is AutoOnGate.Skip -> Unit
        }
        _status.value = offStatus()
        return false
    }

    @Synchronized
    private fun schedule(delayMs: Long) {
        pendingImmediate = delayMs == 0L
        retryJob?.cancel()
        retryJob = scope.launch {
            delay(delayMs)
            launchOnce()
        }
    }

    /** Start an assistant. Hold [launchLock] throughout. */
    private suspend fun launchOnce(): Unit = launchLock.withLock { launchSteps() }

    private suspend fun launchSteps() {
        synchronized(this) { pendingImmediate = false }
        if (helper.value != null) return
        // Shizuku is ready to go; when it's not, there's root or adbd, and then go down
        if (platform.shizukuState().ready) {
            _status.value = BuiltinShellStatus.Connecting
            val failure = attemptShizuku()
            if (failure == null) {
                lastError = null
                _status.value = BuiltinShellStatus.Running
                return
            }
            if (!rootStart && !adbStart()) {
                failed(failure)
                return
            }
        }
        // root: is not paired, no Wi-Fi; when it's not paired, then you go wirelessly debugged
        if (rootStart) {
            _status.value = BuiltinShellStatus.Connecting
            val failure = attemptRoot()
            if (failure == null) {
                lastError = null
                _status.value = BuiltinShellStatus.Running
                return
            }
            if (!adbStart()) {
                failed(failure)
                return
            }
        }
        // Host adb tcpip port: No pairing, no Wi-Fi; no port (mostly restarted) and no match to run the user plug-in again
        if (platform.localPortAuthorized()) {
            _status.value = BuiltinShellStatus.Connecting
            val failure = attemptLocalPort()
            if (failure == null) {
                lastError = null
                _status.value = BuiltinShellStatus.Running
                return
            }
            if (!platform.paired()) {
                failed(failure)
                return
            }
        }
        if (!platform.paired()) {
            _status.value = idleStatus()
            return
        }
        if (platform.wirelessDebugging() == false && !turnOnWirelessDebugging()) return
        _status.value = BuiltinShellStatus.Connecting
        val failure = attempt()
        if (failure == null) {
            lastError = null
            _status.value = BuiltinShellStatus.Running
            return
        }
        failed(failure)
    }

    /** Report failure; the watchdog will try again by itself. If useful, press [backoff] to schedule the next time. */
    private fun failed(failure: BuiltinShellFailure) {
        _status.value = BuiltinShellStatus.Failed(failure)
        val next = synchronized(this) { ++failures }
        if (BuiltinShellFailures.retryable(failure)) backoff.delayAfter(next)?.let { d ->
            synchronized(this) {
                retryJob = scope.launch {
                    delay(d)
                    launchOnce()
                }
            }
        }
    }

    /** Call up an assistant via Shizuku and wait for handover. */
    private suspend fun attemptShizuku(): BuiltinShellFailure? {
        val failure = try {
            withContext(io) { platform.launchHelperViaShizuku() }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            lastError = describe(e)
            return BuiltinShellFailure.ShizukuBindFailed
        }
        if (failure != null) {
            lastError = "shizuku: ${failure.name}"
            return failure
        }
        if (withTimeoutOrNull(handoffTimeoutMs) { helper.first { it != null } } != null) return null
        runCatching { platform.stopHelper() }
        lastError = "helper handoff timed out (shizuku)"
        return BuiltinShellFailure.ShizukuBindFailed
    }

    /** su takes up the assistant and waits for the handover; su's reply is recorded (rejected, not asked on its own). */
    private suspend fun attemptRoot(): BuiltinShellFailure? {
        val answer = try {
            withContext(io) { platform.launchHelperAsRoot() }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            lastError = describe(e)
            return BuiltinShellFailure.Unknown
        } ?: return BuiltinShellFailure.RootUnavailable.also { lastError = "su not found" }
        platform.setRootAnswer(answer)
        return when (answer) {
            SuAnswer.Granted ->
                if (withTimeoutOrNull(handoffTimeoutMs) { helper.first { it != null } } != null) null
                else BuiltinShellFailure.HelperStartFailed.also { lastError = "helper handoff timed out (root)" }
            SuAnswer.Denied -> BuiltinShellFailure.RootDenied.also { lastError = "su denied" }
            SuAnswer.NoAnswer -> BuiltinShellFailure.RootNoAnswer.also { lastError = "su did not answer" }
            SuAnswer.WrongUid -> BuiltinShellFailure.RootNoShellUid.also { lastError = "su cannot switch to the shell uid" }
        }
    }

    /** Start the assistant via the local adb tcpip port and wait for handover. If the key is no longer recognized (the user has revoked the USB debugging authorization), forget this path. */
    private suspend fun attemptLocalPort(): BuiltinShellFailure? = try {
        withContext(io) { platform.launchHelperViaLocalPort() }
        if (withTimeoutOrNull(handoffTimeoutMs) { helper.first { it != null } } != null) null
        else BuiltinShellFailure.HelperStartFailed.also { lastError = "helper handoff timed out (local port)" }
    } catch (e: CancellationException) {
        throw e
    } catch (e: AdbConnectionException) {
        lastError = "local port: " + describe(e)
        if (e.reason == AdbConnectionException.Reason.UNAUTHORIZED) platform.setLocalPortAuthorized(false)
        if (e.reason == AdbConnectionException.Reason.UNAUTHORIZED || e.reason == AdbConnectionException.Reason.CONNECT_FAILED) {
            BuiltinShellFailure.UsbHelperStopped
        } else {
            BuiltinShellFailures.ofConnection(e.reason)
        }
    } catch (e: Exception) {
        lastError = "local port: " + describe(e)
        BuiltinShellFailure.Unknown
    }

    private suspend fun attempt(): BuiltinShellFailure? = try {
        withContext(io) { platform.launchHelper() }
        if (withTimeoutOrNull(handoffTimeoutMs) { helper.first { it != null } } != null) null
        else BuiltinShellFailure.HelperStartFailed.also { lastError = "helper handoff timed out" }
    } catch (e: CancellationException) {
        throw e
    } catch (e: AdbConnectionException) {
        lastError = describe(e)
        val f = BuiltinShellFailures.ofConnection(e.reason)
        if (f == BuiltinShellFailure.ConnectFailed && !platform.wifiConnected()) BuiltinShellFailure.NoWifi else f
    } catch (e: AdbKeyUnreadableException) {
        lastError = describe(e)
        BuiltinShellFailure.KeyUnreadable
    } catch (e: Exception) {
        lastError = describe(e)
        BuiltinShellFailure.Unknown
    }

    private fun describe(e: Exception): String =
        e.javaClass.simpleName + ((e as? AdbConnectionException)?.reason?.let { "($it)" } ?: (e as? AdbPairingException)?.reason?.let { "($it)" } ?: "") +
            (e.message?.let { ": " + it.take(200) } ?: "")

    override fun startDiscovery() {
        synchronized(this) {
            if (pairingLock.isLocked) return
            // The pairing is wrong and returns to this step (upped guide page, reset matching frame): re-check as usual, and re-open the frame and replace the port;
            // Keep the port you just answered before you find it. The input frame in the notice doesn't disappear
            val answered = (_discovery.value as? PairingDiscovery.Found)
                ?.takeIf { _status.value == BuiltinShellStatus.Failed(BuiltinShellFailure.WrongCode) }
            // And looking for and starting over: the user is back on the matchmaking thing, and the time frame is now
            discoveryJob?.cancel()
            if (answered == null) _discovery.value = PairingDiscovery.Searching
            discoveryJob = scope.launch {
                val ports = findPairingPorts(discoveryTimeoutMs)
                synchronized(this@BuiltinShellEngine) {
                    ensureActive()
                    _discovery.value = ports.firstOrNull()?.let { PairingDiscovery.Found(it, ports.drop(1)) }
                        ?: answered ?: PairingDiscovery.Idle
                }
            }
        }
    }

    // Checked after the last search for write-off system listening, including back-office searches cancelled during matchmaking.
    private suspend fun findPairingPorts(timeoutMs: Long): List<Int> = discoveryLock.withLock {
        withContext(io) { platform.findPairingPorts(timeoutMs) }
    }

    override fun stopDiscovery() {
        synchronized(this) {
            discoveryJob?.cancel()
            discoveryJob = null
            _discovery.value = PairingDiscovery.Idle
        }
    }

    override suspend fun startPairing(code: String, port: Int?) {
        if (!pairingLock.tryLock()) return
        try {
            val previousStatus = _status.getAndUpdate { BuiltinShellStatus.Connecting }
            val candidates = synchronized(this) {
                val found = _discovery.value as? PairingDiscovery.Found
                stopDiscovery()
                listOfNotNull(port, found?.port) + found?.otherPorts.orEmpty()
            }
            try {
                pairWithFallback(code, candidates)
            } catch (e: CancellationException) {
                _status.compareAndSet(BuiltinShellStatus.Connecting, previousStatus)
                throw e
            } catch (e: Exception) {
                val wrongCode = e as? WrongCodeAtPort
                val error = wrongCode?.error ?: e
                lastError = describe(error)
                val failure = (error as? AdbPairingException)?.let { BuiltinShellFailures.ofPairing(it.reason) }
                    ?: BuiltinShellFailure.Unknown
                synchronized(this) {
                    if (wrongCode != null) _discovery.value = PairingDiscovery.Found(wrongCode.port)
                    _status.value = BuiltinShellStatus.Failed(failure)
                }
                return
            }
            platform.setPaired(true)
            retry()
        } finally {
            pairingLock.unlock()
        }
    }

    private class WrongCodeAtPort(val port: Int, val error: AdbPairingException) : Exception(error)

    /** Try the candidate ports in sequence, and if unable to connect, try to find the matching port again; if not, it will be thrown. */
    private suspend fun pairWithFallback(code: String, candidates: List<Int>): Unit = withContext(io) {
        val tried = HashSet<Int>()
        var connectionFailure: AdbPairingException? = null
        fun tryPorts(ports: List<Int>): Boolean {
            for (port in ports) {
                ensureActive()
                if (port !in 1..65535 || !tried.add(port)) continue
                try {
                    platform.pair(port, code)
                    return true
                } catch (e: AdbPairingException) {
                    when (e.reason) {
                        AdbPairingException.Reason.WRONG_CODE -> throw WrongCodeAtPort(port, e)
                        AdbPairingException.Reason.CONNECT_FAILED -> connectionFailure = e
                        else -> throw e
                    }
                }
            }
            return false
        }
        if (tryPorts(candidates)) return@withContext
        if (tryPorts(findPairingPorts(pairingPortTimeoutMs))) return@withContext
        throw connectionFailure ?: AdbPairingException(AdbPairingException.Reason.CONNECT_FAILED, "pairing port not found")
    }

    override suspend fun retry() {
        synchronized(this) {
            failures = 0
            retryJob?.cancel()
            retryJob = null
            pendingImmediate = false
        }
        // Users have looked at su rejected, unresponded tip points and retry: request explicitly again by platform, not automatically asked about su without authorization status
        val s = _status.value
        if (s is BuiltinShellStatus.Failed && s.reason in ROOT_ASKABLE) {
            if (platform.requestRootStart()) {
                _status.value = BuiltinShellStatus.Connecting
                return
            }
            platform.setRootAnswer(null)
        }
        // User dot retry: Refusals before opening wireless debugging for users are no longer counted (not allowed on-line systems will be asked again)
        autoOn?.reset()
        if (helper.value != null) {
            _status.value = BuiltinShellStatus.Running
            return
        }
        launchOnce()
    }

    override suspend fun unpair() {
        synchronized(this) {
            retryJob?.cancel()
            retryJob = null
            pendingImmediate = false
        }
        launchLock.withLock {
            withContext(io) {
                // Forget "computers" for a second: the assistant stopped without setting up, without hinting, and running
                platform.setUsbStarted(false)
                runCatching { platform.stopHelper() }
                platform.forget()
            }
            platform.setPaired(false)
            _status.value = BuiltinShellStatus.NotPaired
        }
    }

    private companion object {
        /** Click Retry and you will be asked about su’s various failures. */
        val ROOT_ASKABLE = setOf(BuiltinShellFailure.RootDenied, BuiltinShellFailure.RootNoAnswer, BuiltinShellFailure.RootNoShellUid)
    }
}
