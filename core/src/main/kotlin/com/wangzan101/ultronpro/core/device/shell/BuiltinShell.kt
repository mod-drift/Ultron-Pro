package com.wangzan101.ultronpro.core.device.shell

import kotlinx.coroutines.flow.StateFlow

/**
 * The status of the built-in assistant (the privileged process that is being pulled by the machine "wire debugging" or by a computer or su as shell) at this time.
 * The interface, settings page and task entry only look at it; the implementation of pairing, connection and watchdog each write the results as one of these types.
 */
sealed interface BuiltinShellStatus {
    /** Not paired yet (or unpaired): You need to go through the guidance. */
    data object NotPaired : BuiltinShellStatus

    /** Paired, but wireless debugging is turned off: it will automatically connect after turning it on. */
    data object WirelessDebuggingOff : BuiltinShellStatus

    /** Pairing, connecting or starting assistant. */
    data object Connecting : BuiltinShellStatus

    data object Running : BuiltinShellStatus

    /** An error occurred: [reason] indicates which category it is, and [fix] indicates which path to take for one-click repair. */
    data class Failed(val reason: BuiltinShellFailure, val fix: BuiltinShellFix = reason.defaultFix) : BuiltinShellStatus
}

/** The type of failure. The file is on the interface level; only the case is different from the one where the user should do something. */
enum class BuiltinShellFailure(val defaultFix: BuiltinShellFix, val duringPairing: Boolean) {
    /** The pairing code is incorrect or expired. */
    WrongCode(BuiltinShellFix.RePair, duringPairing = true),
    /** The pairing window was closed before filling in the code (the pairing port cannot be found). */
    PairingWindowClosed(BuiltinShellFix.RePair, duringPairing = true),
    /** Not connected to Wi-Fi: Wireless debugging cannot be turned on or cannot be connected. */
    NoWifi(BuiltinShellFix.OpenWifi, duringPairing = false),
    /** ULTRON-PRO turns on wireless debugging for the user, but the system turns it off immediately: This Wi-Fi has not yet been allowed for wireless debugging. The user needs to turn it on and allow it. */
    WifiNotAllowed(BuiltinShellFix.OpenWirelessDebugging, duringPairing = false),
    /** Unable to connect to the wireless debugging of this machine. */
    ConnectFailed(BuiltinShellFix.Retry, duringPairing = false),
    /** ADB is not the address of the machine itself: the caller is wrong, not the network failure that will recover itself. */
    NotLocal(BuiltinShellFix.Retry, duringPairing = false),
    /** The paired authorization is not recognized (it has been revoked by the system if it has not been used for a long time, or the user deleted it in the system). */
    AuthorizationRevoked(BuiltinShellFix.RePair, duringPairing = false),
    /** The key used for pairing is stored but cannot be read out: the device only recognizes that one and cannot change it quietly. It needs to be paired again (a new key is required when pairing). */
    KeyUnreadable(BuiltinShellFix.RePair, duringPairing = false),
    /** Connected, but the assistant failed to start or handover. */
    HelperStartFailed(BuiltinShellFix.Retry, duringPairing = false),
    /**
     * The assistant started by the USB startup command has stopped (mostly because the phone has been restarted), and the ULTRON-PRO has not been paired for wireless debugging, so the ULTRON-PRO cannot start by itself:
     * Run the startup command again. Do not refer to wireless debugging: Some mobile phones do not have wireless debugging available at all.
     */
    UsbHelperStopped(BuiltinShellFix.RunUsbCommand, duringPairing = false),
    /** The "root Start" was opened, and su refused: no more asking yourself, and then the user point is retried (su plays the authorization again when it retraces). */
    RootDenied(BuiltinShellFix.Retry, duringPairing = false),
    /** No reply from su (no one clicked on the authorization pop-up box): Wait for the user to click again and try again. */
    RootNoAnswer(BuiltinShellFix.Retry, duringPairing = false),
    /** Turning on "starting with root" and missing su on the phone: turn off this one or go and debugging it with wireless. */
    RootUnavailable(BuiltinShellFix.RePair, duringPairing = false),
    /** su agreed, but could not switch to shell identity: This kind of su cannot get an assistant, so use wireless debugging or computer instead. */
    RootNoShellUid(BuiltinShellFix.RePair, duringPairing = false),
    /** Shizuku is not installed on the phone yet. */
    ShizukuNotInstalled(BuiltinShellFix.Retry, duringPairing = false),
    /** Shizuku is installed but the service is not running (for example, it has not been activated after restarting). */
    ShizukuNotRunning(BuiltinShellFix.Retry, duringPairing = false),
    /** Shizuku is running and has not authorized ULTRON-PRO yet. */
    ShizukuPermissionNeeded(BuiltinShellFix.Retry, duringPairing = false),
    /** The assistant was called up by Shizuku, but could not be bound or handed over. */
    ShizukuBindFailed(BuiltinShellFix.Retry, duringPairing = false),
    Unknown(BuiltinShellFix.Retry, duringPairing = false),
}

enum class BuiltinShellFix {
    /** Connect again with the paired key. */
    Retry,
    /** Go through the pairing step again. */
    RePair,
    /** Go to system Wi-Fi settings. */
    OpenWifi,
    /** Go to developer options and turn on wireless debugging yourself. */
    OpenWirelessDebugging,
    /** Run the USB boot command again (the interface gives the command and copy button). */
    RunUsbCommand,
}

/**
 * What the assistant relies on to get up again after it stops depends on how it got up last time. It all depends on where to redirect users when stopped, what to say about the success page and settings page.
 */
enum class HelperRestart {
    /** Not set yet. */
    None,
    /** Paired wireless debugging: ULTRON-PRO can be used again by itself; just turn on wireless debugging after the phone restarts (you don’t even need this step if it can be turned on for the user). */
    Wireless,
    /**
     * Only using the USB startup command and not pairing for wireless debugging: ULTRON-PRO cannot start by itself, and if it stops (for example, after the phone is restarted), the command must be run again.
     * Some mobile phones do not have wireless debugging available and can only take this route, so there is no prompt to turn on wireless debugging at this time.
     */
    UsbCommand,
    /**
     * Used USB startup command, the command incidentally opened the `adb tcpip` port of the machine, and the key of ULTRON-PRO was also recognized: before the next restart,
     * If the assistant is stopped and ULTRON-PRO is updated, ULTRON-PRO will start the assistant through this port by itself; after restarting, the port will be closed and the command will be run again.
     */
    LocalPort,
    /** Via Shizuku Assistant: No wireless debugging or computer commands required. */
    Shizuku,
}

/** The results of the matching port (local mDNS) published by the "Use pairing device" window are available. */
sealed interface PairingDiscovery {
    data object Idle : PairingDiscovery
    data object Searching : PairingDiscovery
    data class Found(val port: Int, internal val otherPorts: List<Int> = emptyList()) : PairingDiscovery
}

/**
 * Built-in assistant interface to the interface. Responsible for pairing (mDNS port search, 6-digit code), connecting to local adbd, pulling up and watching the assistant;
 * All results are reflected through [status], and the action itself does not throw exceptions.
 */
interface BuiltinShellControl {
    val status: StateFlow<BuiltinShellStatus>
    val pairingDiscovery: StateFlow<PairingDiscovery>

    /** Paired with wireless debugging (ULTRON-PRO can start the assistant and run commands through it by itself). The assistant may also be connected to the computer via USB, so running it does not mean it has been paired. */
    val paired: Boolean get() = status.value != BuiltinShellStatus.NotPaired

    /** How to get the assistant up again after it stops (see [HelperRestart]). */
    val restart: HelperRestart get() = when {
        status.value == BuiltinShellStatus.Failed(BuiltinShellFailure.UsbHelperStopped) -> HelperRestart.UsbCommand
        paired -> HelperRestart.Wireless
        else -> HelperRestart.None
    }

    /** Users have opened "start with root" and can use it now: Watchdogs go first through su to start up assistant (the interface says it is started with root when the status is connected). */
    val rootStart: Boolean get() = false

    /** At this moment, give priority to Shizuku to get the assistant (Shizuku is ready). */
    val shizukuStart: Boolean get() = false

    /** Start looking for the pairing port (the user is opening the pairing window). There is no harm in calling it repeatedly: if you are still looking, just restart the timer from this point on. */
    fun startDiscovery()
    fun stopDiscovery()

    /** Use the 6-digit pairing code to pair, then connect and start the assistant after success. When [port] is empty, the found paired port is used. */
    suspend fun startPairing(code: String, port: Int? = null)

    /** Reconnect and launch the assistant with the paired key. */
    suspend fun retry()

    /** Delete the pairing key, stop the assistant, and revoke the authorization of the assistant to ULTRON-PRO; the status after that is [BuiltinShellStatus.NotPaired]. */
    suspend fun unpair()
}

/** Pairing code: 6 digits. Users may include spaces, dashes or full-width numbers, which will be normalized; if the number is not 6 digits, null will be returned. */
object PairingCode {
    const val LENGTH = 6

    /** Various horizontal lines that may be typed by the input method: half-width, full-width, hyphen, short horizontal line, long horizontal line. */
    private const val DASHES = "-－‐‑–—"

    fun normalize(input: String): String? {
        val digits = input.filterNot { it.isWhitespace() || it in DASHES }
            .map { c -> if (c in '０'..'９') '0' + (c - '０') else c }
            .joinToString("")
        return digits.takeIf { it.length == LENGTH && it.all { c -> c in '0'..'9' } }
    }

    /** Manually entered port: 1–65535. */
    fun port(input: String): Int? = input.trim().toIntOrNull()?.takeIf { it in 1..65535 }
}
