package com.wangzan101.ultronpro.core.device.shell

import kotlinx.coroutines.flow.StateFlow

/**
 * The current state of the built-in assistant (a privileged process pulled by the local "wireless debugging," computer, or SU as a shell).
 * The interface, settings page, and task entry are all just for it; Pairing, connecting, and watchdog implementations each write their results in one of these categories.
 */
sealed interface BuiltinShellStatus {
    /** If you haven't paired (or unpaired): you need to go through the guide once. */
    data object NotPaired : BuiltinShellStatus

    /** Paired, but wireless debugging is off: it will connect automatically when enabled. */
    data object WirelessDebuggingOff : BuiltinShellStatus

    /** Pairing, connecting, or starting the assistant. */
    data object Connecting : BuiltinShellStatus

    data object Running : BuiltinShellStatus

    /** Error: [reason] indicates which category it is, [fix] is a one-click fix and which path to take. */
    data class Failed(val reason: BuiltinShellFailure, val fix: BuiltinShellFix = reason.defaultFix) : BuiltinShellStatus
}

/** Failed category. Copywriting is at the interface layer; Here, only the different situations of "what users should do" are distinguished. */
enum class BuiltinShellFailure(val defaultFix: BuiltinShellFix, val duringPairing: Boolean) {
    /** The pairing code is incorrect or has expired. */
    WrongCode(BuiltinShellFix.RePair, duringPairing = true),
    /** The pairing window is closed before entering the code (no pairing port found). */
    PairingWindowClosed(BuiltinShellFix.RePair, duringPairing = true),
    /** No Wi-Fi connection: Wireless debugging cannot be turned on or cannot connect. */
    NoWifi(BuiltinShellFix.OpenWifi, duringPairing = false),
    /** ULTRON-PRO enabled wireless debugging for the user, but the system immediately shut down again: this Wi-Fi was not yet allowed for wireless debugging and required the user to manually turn it on and allow it. */
    WifiNotAllowed(BuiltinShellFix.OpenWirelessDebugging, duringPairing = false),
    /** Unable to connect to the local wireless debugging. */
    ConnectFailed(BuiltinShellFix.Retry, duringPairing = false),
    /** ADB target is not a local address: caller error, not a network failure that recovers itself. */
    NotLocal(BuiltinShellFix.Retry, duringPairing = false),
    /** Paired authorizations are no longer recognized (revoked by the system after too long unused, or deleted by the user in the system). */
    AuthorizationRevoked(BuiltinShellFix.RePair, duringPairing = false),
    /** The pairing key is stored but cannot be read: the device only recognizes that one and cannot be changed quietly; you have to pair again (only use a new key during pairing). */
    KeyUnreadable(BuiltinShellFix.RePair, duringPairing = false),
    /** It connected, but the assistant failed to start or hand over. */
    HelperStartFailed(BuiltinShellFix.Retry, duringPairing = false),
    /**
     * The assistant started via USB boot command stopped (most likely the phone had restarted), and since it hadn't been paired for wireless debugging, ULTRON-PRO wouldn't start on its own:
     * Run the start command again. Not to Wireless Debugging Introduction: Some phones simply don't have any usable wireless debugging at all.
     */
    UsbHelperStopped(BuiltinShellFix.RunUsbCommand, duringPairing = false),
    /** I enabled 'Root Startup,' but su refused: no longer asking yourself, waiting for the user to click retry (when retrying, su will prompt authorization again). */
    RootDenied(BuiltinShellFix.Retry, duringPairing = false),
    /** su no reply (authorization pop-up no one clicks): Wait for the user to click again again. */
    RootNoAnswer(BuiltinShellFix.Retry, duringPairing = false),
    /** I enabled "Root Boot," but the phone couldn't find SU (root removed): turn off this option or pair it for wireless debugging. */
    RootUnavailable(BuiltinShellFix.RePair, duringPairing = false),
    /** SU agreed, but couldn't switch to shell identity: this SU couldn't become an assistant and switched to wireless debugging or computers. */
    RootNoShellUid(BuiltinShellFix.RePair, duringPairing = false),
    /** Shizuku is not yet installed on the phone. */
    ShizukuNotInstalled(BuiltinShellFix.Retry, duringPairing = false),
    /** Shizuku installed but the service didn't run (for example, it wasn't activated after rebooting). */
    ShizukuNotRunning(BuiltinShellFix.Retry, duringPairing = false),
    /** Shizuku was running, but hadn't authorized ULTRON-PRO yet. */
    ShizukuPermissionNeeded(BuiltinShellFix.Retry, duringPairing = false),
    /** Shizuku summoned the assistant, but failed to bind or hand over the assistant. */
    ShizukuBindFailed(BuiltinShellFix.Retry, duringPairing = false),
    Unknown(BuiltinShellFix.Retry, duringPairing = false),
}

enum class BuiltinShellFix {
    /** Reconnect using the paired key. */
    Retry,
    /** Restarting the pairing step. */
    RePair,
    /** Go to the system's Wi-Fi settings. */
    OpenWifi,
    /** Go to Developer Options and manually enable wireless debugging. */
    OpenWirelessDebugging,
    /** Run the USB boot command again (the interface will provide the command and copy button). */
    RunUsbCommand,
}

/**
 * After the assistant stops, what it relies on to get back up depends on how it was last started. Where to attract users when stopped, the success page, and the settings page—all depend on it.
 */
enum class HelperRestart {
    /** It hasn't been set up yet. */
    None,
    /** Paired wireless debugging: ULTRON-PRO reboots itself through it; After restarting the phone, just turn on wireless debugging (if you can enable it for the user, you don't even need to do this step). */
    Wireless,
    /**
     * Wireless debugging started using only USB boot commands but never paired: ULTRON-PRO won't start on its own; if it stops (for example, after the phone restarts), you have to run the command again.
     * Some phones don't have available wireless debugging and have to take this route, so they won't prompt you to enable wireless debugging at this time.
     */
    UsbCommand,
    /**
     * I used a USB boot command to activate it, and the command also opened the `adb tcpip` port on the device, and the ULTRON-PRO key was also recognized: until the next reboot,
     * The assistant stopped, ULTRON-PRO was updated, and ULTRON-PRO started its own assistant through this port; After rebooting, the port is closed, then run the command again.
     */
    LocalPort,
    /** Assistant from Shizuku: No wireless debugging or computer commands required. */
    Shizuku,
}

/** Find the result of the pairing port (local mDNS) published by the 'Pair Device Using Pairing Code' window. */
sealed interface PairingDiscovery {
    data object Idle : PairingDiscovery
    data object Searching : PairingDiscovery
    data class Found(val port: Int, internal val otherPorts: List<Int> = emptyList()) : PairingDiscovery
}

/**
 * Built-in assistant interface interface. Responsible for pairing (mDNS port finding, 6-digit code), connecting to local adbd, pulling up and watching the assistant;
 * All results are reflected through [status], and the action itself does not throw exceptions.
 */
interface BuiltinShellControl {
    val status: StateFlow<BuiltinShellStatus>
    val pairingDiscovery: StateFlow<PairingDiscovery>

    /** Paired with wireless debugging (ULTRON-PRO can independently run assistants and commands through it). The assistant may also be connected via USB on the computer, so running it does not mean it is paired. */
    val paired: Boolean get() = status.value != BuiltinShellStatus.NotPaired

    /** After the assistant stops, what does it rely on to get back up (see [HelperRestart]). */
    val restart: HelperRestart get() = when {
        status.value == BuiltinShellStatus.Failed(BuiltinShellFailure.UsbHelperStopped) -> HelperRestart.UsbCommand
        paired -> HelperRestart.Wireless
        else -> HelperRestart.None
    }

    /** The user has enabled "Root Boot" and it can now be used: Watchdog first starts the assistant (the interface says "Rooting" while connecting). */
    val rootStart: Boolean get() = false

    /** At this moment, prioritize Shizuku as the assistant (Shizuku is ready). */
    val shizukuStart: Boolean get() = false

    /** Start searching for pairing ports (the user is opening the pairing window). Repeated calls are harmless: if you're still searching, start retiming from that point. */
    fun startDiscovery()
    fun stopDiscovery()

    /** Use a 6-digit pairing code to pair successfully, then connect and start the assistant. Use the found paired port when [port] is empty. */
    suspend fun startPairing(code: String, port: Int? = null)

    /** Reconnect and start the assistant using the paired key. */
    suspend fun retry()

    /** Delete paired keys, disable the assistant, or revoke the assistant's authorization for ULTRON-PRO; The subsequent status is [BuiltinShellStatus.NotPaired]. */
    suspend fun unpair()
}

/** Pairing code: 6 digits. Users may include spaces, horizontal lines, or full-width numbers, all standardized accordingly; Returns null if not a 6-digit number. */
object PairingCode {
    const val LENGTH = 6

    /** The input method can display various horizontal lines: half-width, full-width, hyphens, short lines, and long lines. */
    private const val DASHES = "-－‐‑–—"

    fun normalize(input: String): String? {
        val digits = input.filterNot { it.isWhitespace() || it in DASHES }
            .map { c -> if (c in '\uff10'..'\uff19') '0' + (c - '\uff10') else c }
            .joinToString("")
        return digits.takeIf { it.length == LENGTH && it.all { c -> c in '0'..'9' } }
    }

    /** Manually entered port: 1–65535. */
    fun port(input: String): Int? = input.trim().toIntOrNull()?.takeIf { it in 1..65535 }
}
