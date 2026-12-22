package com.wangzan101.ultronpro.core.device.shell

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** The reason why wireless debugging is stopped for the user; after stopping, you have to wait until the Wi-Fi is changed, the user has opened it, clicked Retry, or the assistant is up before writing again. */
enum class AutoOnBlock {
    /** The system is open and immediately dialed back: this Wi-Fi is not yet allowed to debug the wireless (the system also asks the user if it should be allowed). */
    NotAllowedHere,
    /** The system does not allow writing (writing throws an exception or returns failure). */
    Refused,
    /** I opened [WirelessDebuggingAutoOn.MAX_WRITES] times for the user, but the assistant still didn’t get up. */
    GaveUp,
}

/** Do you want to turn on wireless debugging for the user at this moment? */
sealed interface AutoOnGate {
    data object Act : AutoOnGate
    /** Too close to the last write: wait for [ms] to come again. */
    data class Wait(val ms: Long) : AutoOnGate
    data class Skip(val reason: AutoOnSkip) : AutoOnGate
}

enum class AutoOnSkip {
    /** The user turned off the "Auto-Open Wire Debug" in ULTRON-PRO. */
    Declined,
    /** ULTRON-PRO is not authorized to modify system settings. */
    NoPermission,
    /** This phone does not have wireless debugging (Huawei EMUI/HarmonyOS has deleted the entry and cannot be opened even if written). */
    Unsupported,
    /** Not connected to Wi-Fi: The system will not turn on wireless debugging when there is no Wi-Fi (it will be dialed back if written). */
    NoWifi,
    /** Already stopped, see [AutoOnBlock]. */
    Blocked,
}

/**
 * When the built-in assistant wants to be started but wireless debugging is turned off, turn it on for the user (only on but not off). Once the assistant is up, wireless debugging is no longer needed.
 * But restarting it (after restarting the phone, after updating ULTRON-PRO, and the assistant is gone) requires wireless debugging; while the original Android version will turn it off when Wi-Fi is disconnected and after restarting.
 *
 * Only when the user does not turn "Auto-Open Wire Debug" on, and ULTRON-PRO holds its own authorization to change the system settings, linked to Wi-Fi.
 * Of course the assistant is not there when the assistant is started. It has already been paired and connected to run the command, and wireless debugging is required first, so only the App can directly write this method; if it cannot be done, it will not move, and the interface will still be opened manually.
 *
 * Dependence on the Andreau original behavior (AdbDebuggingManager treatment of `adb_wifi_enabled`):
 * - After the setting is written to 1, the system checks the current Wi-Fi: if there is no Wi-Fi connected, it immediately writes back to 0;
 *   This network (by BSSID) is not on the "Always allowed" list and is also written back to 0 immediately, while the user is asked if "can you debug the network with wireless debugging" (can you tick "Always allowed") and then ask for a "no" on the network?
 * If the user clicks Allow, the system will write back 1 and turn it on; if it refuses, it will remain closed.
 * - Network is in the list: keep 1, then start the wireless debugging service (the port is found as usual in the connection step).
 * So read it after writing [settleMs]: During this period of time when reading, if it is turned off, it will be treated as if the Wi-Fi is not allowed, stop ([AutoOnBlock.NotAllowedHere]),
 * No longer write repeatedly (the system pops up the box every time you write) until the Wi-Fi is changed, the user opens it manually, clicks retry, or the assistant comes up ([reset]).
 * Some systems deal with this item separately (descriptions are rejected and not effective), and stop and do not work with each other.
 * Press [gapAfter] to increase the gap between writing; even after writing [MAX_WRITES] times, the assistant does not get up and stops.
 */
class WirelessDebuggingAutoOn(
    /** The user wants this item (not shut down "Auto-Open Wire Debug" in ULTRON-PRO) */
    private val wants: () -> Boolean,
    /** ULTRON-PRO holds the authorization to modify system settings. */
    private val canWrite: () -> Boolean,
    /** The wireless debugging switch of the system; if not read, it is null. */
    private val read: () -> Boolean?,
    /** Write the wireless debugging switch to on; the system does not allow it to return false or throw an exception when writing. */
    private val write: () -> Boolean,
    /** Whether this phone has wireless debugging (see [WirelessDebuggingAvailability]). */
    private val usable: () -> Boolean = { true },
    private val now: () -> Long = System::currentTimeMillis,
    private val settleMs: Long = SETTLE_MS,
    private val pollMs: Long = POLL_MS,
) {
    private val _blocked = MutableStateFlow<AutoOnBlock?>(null)
    /** Reason for stopping; null if not stopped. Say something about the settings page and status. */
    val blocked: StateFlow<AutoOnBlock?> = _blocked.asStateFlow()

    /** [AutoOnBlock.Refused] The reason given by the system (write the exception thrown); if not null. Written before [blocked] changes. */
    @Volatile var refusal: String? = null
        private set

    /** Writing, waiting for system processing: Switch changes during this period are judged here, others should not follow suit. */
    @Volatile var writing = false
        private set

    private var writes = 0
    private var lastWriteAt = 0L

    @Synchronized
    fun gate(wifi: Boolean): AutoOnGate {
        if (_blocked.value == null && writes >= MAX_WRITES) _blocked.value = AutoOnBlock.GaveUp
        return decide(wants(), canWrite(), wifi, _blocked.value, writes, now() - lastWriteAt, usable())
    }

    /** Open for writing and wait for the system to finish processing. Returns true if the switch remains open; returns false if it is rejected or turned back, and notes the reason for stopping. */
    suspend fun turnOn(): Boolean {
        synchronized(this) {
            writing = true
            writes++
            lastWriteAt = now()
        }
        try {
            val written = runCatching(write)
            val accepted = written.getOrDefault(false)
            if (!accepted) refusal = written.exceptionOrNull()?.let { it.message ?: it.javaClass.simpleName }
            if (!accepted || read() == false) return false.also { block(if (accepted) AutoOnBlock.NotAllowedHere else AutoOnBlock.Refused) }
            var waited = 0L
            while (waited < settleMs) {
                delay(pollMs)
                waited += pollMs
                if (read() == false) return false.also { block(AutoOnBlock.NotAllowedHere) }
            }
            return true
        } finally {
            writing = false
        }
    }

    /** After changing the Wi-Fi, the user turned on wireless debugging or clicked Retry, and the assistant started: Calculate from scratch. */
    @Synchronized
    fun reset() {
        writes = 0
        lastWriteAt = 0L
        refusal = null
        _blocked.value = null
    }

    private fun block(reason: AutoOnBlock) {
        _blocked.value = reason
    }

    companion object {
        /** After writing, check how long it takes to see if it is dialed back by the system; the original version is processed immediately after receiving the setting change, and it will be dialed back within a few hundred milliseconds. */
        const val SETTLE_MS = 3_000L
        const val POLL_MS = 250L
        const val MAX_WRITES = 3
        const val BASE_GAP_MS = 10_000L
        const val MAX_GAP_MS = 5 * 60_000L

        /** After writing [writes] times, how long will it be before the next time: the first time does not vary, then 10 seconds, 20 seconds... capped at 5 minutes. */
        fun gapAfter(writes: Int): Long =
            if (writes <= 0) 0L else (BASE_GAP_MS shl (writes - 1).coerceAtMost(20)).coerceAtMost(MAX_GAP_MS)

        fun decide(wants: Boolean, canWrite: Boolean, wifi: Boolean, blocked: AutoOnBlock?, writes: Int, sinceLastMs: Long, usable: Boolean = true): AutoOnGate {
            if (!wants) return AutoOnGate.Skip(AutoOnSkip.Declined)
            if (!canWrite) return AutoOnGate.Skip(AutoOnSkip.NoPermission)
            if (!usable) return AutoOnGate.Skip(AutoOnSkip.Unsupported)
            if (blocked != null || writes >= MAX_WRITES) return AutoOnGate.Skip(AutoOnSkip.Blocked)
            if (!wifi) return AutoOnGate.Skip(AutoOnSkip.NoWifi)
            val gap = gapAfter(writes)
            return if (sinceLastMs < gap) AutoOnGate.Wait(gap - sinceLastMs) else AutoOnGate.Act
        }
    }
}
