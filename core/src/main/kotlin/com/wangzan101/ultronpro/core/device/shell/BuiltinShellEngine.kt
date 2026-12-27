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

/** The platform capabilities the engine requires. Blocking calls are all executed on the IO scheduler. */
interface BuiltinShellPlatform {
    fun paired(): Boolean
    fun setPaired(paired: Boolean)
    /** Wireless debugging switches; If you can't read it, it's null (don't block the way down). */
    fun wirelessDebugging(): Boolean?
    fun wifiConnected(): Boolean
    suspend fun findPairingPorts(timeoutMs: Long): List<Int>
    /** Pair with a matching code; Failed throw [AdbPairingException]. */
    fun pair(port: Int, code: String)
    /** Supports the local adbd and the assistant (not waiting for handover); Failed throw [AdbConnectionException], the saved key cannot read the throw [AdbKeyUnreadableException]. */
    suspend fun launchHelper()
    /** Having the running assistant undo changes and exit; If not, then do nothing. */
    fun stopHelper()
    /** Delete pairing keys and exchange passwords; Also disable "Root Boot" (dispairing means stopping phone operation, and the watchdog no longer uses Su to reactivate the assistant). */
    fun forget()
    /** When not paired, the assistant was accepted (the computer started via USB): it stopped and told the user how to start again, not as if it was never set up. Persistence. */
    fun usbStarted(): Boolean
    fun setUsbStarted(on: Boolean)
    /** "Root boot" is available at this moment (user switch, presence of su, su's previous response); By default, there is no such path. */
    fun rootStart(): RootStart = RootStart.Off
    /**
     * When su starts the assistant as a shell (without waiting for handover), it returns su's reply: [SuAnswer.Granted] The assistant is already in place, handover is done by the engine, etc.;
     * The phone cannot find su as null. Failure throws an exception (assuming the reason is unknown).
     */
    suspend fun launchHelperAsRoot(): SuAnswer? = null
    /** Record su's reply, persist; null means forget the previous rejection (user clicked retry). */
    fun setRootAnswer(answer: SuAnswer?) {}
    /** The user explicitly clicked to retry after Root failed. Returning true means the platform has initiated asynchronous authorization, and the engine will be notified once completed. */
    fun requestRootStart(): Boolean = false
    /** The current installation, operation, and authorization status of Shizuku; Not available by default. */
    fun shizukuState(): ShizukuPlatformState = ShizukuPlatformState.Unavailable
    /** Shizuku reassigned his assistant (no waiting for handover); Returns null on success, returns the specific reason on failure. */
    suspend fun launchHelperViaShizuku(): BuiltinShellFailure? = BuiltinShellFailure.ShizukuNotRunning
    /** The ULTRON-PRO key on the `adb tcpip` port on this device has been trusted (user clicked "Allow USB Debugging"): when the port is on, ULTRON-PRO can act as an assistant on its own. Persistence. */
    fun localPortAuthorized(): Boolean = false
    fun setLocalPortAuthorized(on: Boolean) {}
    /** Starting the assistant via the local `adb tcpip` port (unequal handover); Failed throw [AdbConnectionException]. */
    suspend fun launchHelperViaLocalPort() {
        throw AdbConnectionException(AdbConnectionException.Reason.CONNECT_FAILED, "no local adb port")
    }
    /**
     * When the `adb tcpip` port on the device is open, remember the ULTRON-PRO key: the phone will pop "Allow USB debugging."
     * Returns true; Port is closed or no one is allowed to return false.
     */
    suspend fun authorizeLocalPort(): Boolean = false
}

/** Watchdog restart assistant interval: after the nth failure, wait for base·2^(n-1), capped [maxMs]; After [maxAttempts] consecutive failures, stop waiting for someone or to wait for the switch to change. */
data class Backoff(val baseMs: Long = 2_000, val maxMs: Long = 60_000, val maxAttempts: Int = 5) {
    fun delayAfter(failures: Int): Long? {
        if (failures >= maxAttempts) return null
        return (baseMs shl (failures - 1).coerceIn(0, 20)).coerceAtMost(maxMs)
    }
}

object BuiltinShellFailures {
    fun ofPairing(reason: AdbPairingException.Reason) = when (reason) {
        AdbPairingException.Reason.WRONG_CODE -> BuiltinShellFailure.WrongCode
        // None of the pairing ports connect: the pairing window may have been closed (the port disappears along with the window)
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

    /** Watchdog tries again to see if it works: keys revoked, invalid address, no Wi-Fi, missing Shizuku/authorization waiting for user or switch changes. */
    fun retryable(f: BuiltinShellFailure) = f == BuiltinShellFailure.ConnectFailed ||
        f == BuiltinShellFailure.HelperStartFailed || f == BuiltinShellFailure.ShizukuBindFailed ||
        f == BuiltinShellFailure.Unknown
}

/**
 * Built-in assistant status with watchdog. [helper] Having a value means the assistant's binder is in hand (Running);
 * If not: ULTRON-PRO can start up itself (the user has enabled "root boot" and it works, or has paired it), then wait for [graceMs] (the active assistant will take over after the ULTRON-PRO process starts).
 * Another one: first go through su (see [BuiltinShellPlatform.rootStart]), if it doesn't work or if it's not open, then go through adbd; Retry with [backoff] if failed.
 * su Record when you refuse or don't reply, no longer ask yourself, and wait for the user to click retry.
 * When starting the assistant, turn off wireless debugging. If there is [autoOn], turn it on for the user first (see [[[1]] for conditions and stopping rules).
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

    /** Category and description of the most recent abnormal failure of pairing or connection (for diagnostic information, original text not anonymized); After ascending consecutively, the sky is cleared. */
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

    /** ULTRON-PRO self-working assistant: Shizuku ready, su, paired wireless debugging, or authorized native ports. */
    private fun selfStart(): Boolean = platform.shizukuState().ready || rootStart || adbStart()

    /** Via adbd: Wireless debugging has been installed, or the local `adb tcpip` port recognizes the ULTRON-PRO key. */
    private fun adbStart(): Boolean = platform.paired() || platform.localPortAuthorized()

    /** Collection coroutine access is only handled by assistants, preventing authorization requests from being requested twice simultaneously. */
    private var localPortAuthorization: Job? = null

    /**
     * The assistant is connected via USB on the computer (unpaired, never authorized to the local port): when the command opens the local port, it lets the user recognize the ULTRON-PRO key right next to the phone,
     * If the assistant stops and ULTRON-PRO updates, ULTRON-PRO can start the assistant via this port on its own. If the port is not opened, nothing is done.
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
        // The assistant that the computer once started might still be alive, waiting for it to take over
        platform.usbStarted() -> BuiltinShellStatus.Connecting
        else -> idleStatus()
    }

    /**
     * ULTRON-PRO can't start on its own and doesn't have an assistant in hand: unpaired, not rooted, and the computer hasn't started but installed Shizuku. Shizuku is missing at the time;
     * Otherwise, check root, computer startup, or unpaired.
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

    /** Start watching the assistant: disconnect and restart. Adjust only when the function is enabled. */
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
                    // No pairing, no root or Shizuku used, and it came: the computer was connected via USB. Write it down, and only after it stops will you know how to prompt
                    if (!platform.paired() && platform.rootStart() == RootStart.Off && !shizukuStart) {
                        platform.setUsbStarted(true)
                        askLocalPort()
                    }
                    _status.value = BuiltinShellStatus.Running
                } else if (!selfStart()) {
                    // When the app first launches, the active assistant will take over on its own; It might be that it breaks while using it and is being replaced with a new one to hand it over:
                    // Everyone should wait a bit before saying it stopped, so the interface doesn't flash "Stopped."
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

    /** Some want to use an assistant but don't: no re-start, no scheduled retry, no immediate retry. */
    fun need() {
        if (helper.value != null || !selfStart()) return
        synchronized(this) { if (retryJob?.isActive == true) return }
        if (launchLock.isLocked) return
        schedule(0)
    }

    /**
     * The switch for "start with root" or the response to su changed (users opened, closed, or reauthorized in settings or boot): if the assistant is not present, try again under new conditions;
     * ULTRON-PRO can't get up on its own, so it adjusts the status accordingly.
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

    /** Shizuku's status or authorization changes: if there is an assistant, it stays running; Otherwise, immediately try the new state or change the status as it is. */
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
     * The wireless debugging switch changed: as soon as it was turned on, I tried it from scratch. When closing, only change the status and don't immediately open it for the user (the user might have closed it themselves). Wait until you need to use the assistant to do so.
     * ULTRON-PRO itself does not move when writing this switch: the system may immediately dial back, as the writing side judges.
     */
    fun wirelessDebuggingChanged() {
        // After su Assistant does not look at wireless debugging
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
     * Once connected to Wi-Fi: previously stuck on "No Wi-Fi," I immediately tried again (no internet access; When enabling wireless debugging for users,
     * If it gets stuck on wireless debugging and is turned off (including the previous network not allowed), try again immediately. Once you switch networks, rejection from the previous network no longer counts.
     */
    fun wifiAvailable() {
        autoOn?.reset()
        val s = _status.value
        val off = s == BuiltinShellStatus.WirelessDebuggingOff || s == BuiltinShellStatus.Failed(BuiltinShellFailure.WifiNotAllowed)
        if (s != BuiltinShellStatus.Failed(BuiltinShellFailure.NoWifi) && !(autoOn != null && off)) return
        synchronized(this) { failures = 0 }
        schedule(0)
    }

    /** Status displayed when wireless debugging is off: If the system just dialed back on this Wi-Fi, just report it truthfully; otherwise, it is turned off. */
    private fun offStatus(): BuiltinShellStatus =
        if (autoOn?.blocked?.value == AutoOnBlock.NotAllowedHere) BuiltinShellStatus.Failed(BuiltinShellFailure.WifiNotAllowed)
        else BuiltinShellStatus.WirelessDebuggingOff

    /** Wireless Debugging Off: Turn it on if it can be opened for the user; if it is on and not dialed back, return to true and then connect; Otherwise, the written state returns false. */
    private suspend fun turnOnWirelessDebugging(): Boolean {
        val auto = autoOn ?: return false.also { _status.value = offStatus() }
        when (val g = auto.gate(platform.wifiConnected())) {
            AutoOnGate.Act -> {
                _status.value = BuiltinShellStatus.Connecting
                if (withContext(io) { auto.turnOn() }) return true
            }
            // Too close to the last time: I'll try again when the time comes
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

    /** Serve as an assistant once. Hold on to the whole section [launchLock]. */
    private suspend fun launchOnce(): Unit = launchLock.withLock { launchSteps() }

    private suspend fun launchSteps() {
        synchronized(this) { pendingImmediate = false }
        if (helper.value != null) return
        // Shizuku is ready, so go first; If that doesn't work, you can still use root or adbd, then continue on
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
        // First, root: no pairing required, no Wi-Fi needed; If it doesn't work, I pair and then proceed with wireless debugging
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
        // Native adb tcpip port: no pairing required, no Wi-Fi required; If the port is not opened (usually rebooted) and not paired, have the user plug in and run the command again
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

    /** Reported failure; Watch Dog tries again by pressing [backoff] to queue for the next time. */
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

    /** Shizuku started as an assistant and waited for the handover. */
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

    /** After su initiates one assistant and waits for handover; Write down su's reply (refuse or reply, then stop asking yourself). */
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

    /** Initiate an assistant once via the adb tcpip port on the machine and wait for handover. If the key is not recognized (the user revokes USB debugging authorization), the path is forgotten. */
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
            // If you enter the wrong pairing code and return to the pairing step (refresh the guide page and reopen the pairing box): try again, and after reopening the pairing box, change the port;
            // Find the port you just answered before; the input box in the notification won't disappear; replace it when you find a new one
            val answered = (_discovery.value as? PairingDiscovery.Found)
                ?.takeIf { _status.value == BuiltinShellStatus.Failed(BuiltinShellFailure.WrongCode) }
            // Still searching, starting over: users are back to matching, and the search time limit starts now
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

    // Wait until the last search was logged out and the system was monitoring before checking, including the background search canceled during matching.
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

    /** Tried candidate ports one by one, but none connected, tried to find the paired port again; If you can't match it, throw it out. */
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
        // When the user sees the su rejection and no reply, they click to retry: the platform will explicitly request again; if not authorized, su will not be asked automatically
        val s = _status.value
        if (s is BuiltinShellStatus.Failed && s.reason in ROOT_ASKABLE) {
            if (platform.requestRootStart()) {
                _status.value = BuiltinShellStatus.Connecting
                return
            }
            platform.setRootAnswer(null)
        }
        // User clicks retry: Previous rejections when enabling wireless debugging for the user no longer count (the system will ask again on networks that are not allowed).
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
                // Forget about "computer startup": when the assistant stops, it means no settings are set; if not prompted, run commands
                platform.setUsbStarted(false)
                runCatching { platform.stopHelper() }
                platform.forget()
            }
            platform.setPaired(false)
            _status.value = BuiltinShellStatus.NotPaired
        }
    }

    private companion object {
        /** Clicking retry will ask about several types of su failures again. */
        val ROOT_ASKABLE = setOf(BuiltinShellFailure.RootDenied, BuiltinShellFailure.RootNoAnswer, BuiltinShellFailure.RootNoShellUid)
    }
}
