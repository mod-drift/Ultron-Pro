package com.wangzan101.ultronpro.core.device.shell

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Reasons why wireless debugging stops for the user; After pausing, you have to wait until the Wi-Fi has been switched, the user has manually turned it on, clicked to retry, or the assistant has started before writing again. */
enum class AutoOnBlock {
    /** I wrote it to open it, and the system immediately dialed back to turn it off: this Wi-Fi is not yet allowed for wireless debugging (the system will also ask the user if it wants to allow it). */
    NotAllowedHere,
    /** The system does not allow writes (write throws exception or returns fail). */
    Refused,
    /** I opened it for the user [WirelessDebuggingAutoOn.MAX_WRITES] times in a row, but the assistant still wouldn't start. */
    GaveUp,
}

/** At this moment, should we enable wireless debugging for the user? */
sealed interface AutoOnGate {
    data object Act : AutoOnGate
    /** Writing too close to the last time: wait for [ms] before doing it. */
    data class Wait(val ms: Long) : AutoOnGate
    data class Skip(val reason: AutoOnSkip) : AutoOnGate
}

enum class AutoOnSkip {
    /** Users have turned off "Enable Wireless Debugging Automatically" in ULTRON-PRO. */
    Declined,
    /** ULTRON-PRO does not have authorization to modify system settings. */
    NoPermission,
    /** This phone does not have wireless debugging (Huawei EMUI/HarmonyOS has deleted the entry portal, so writing and opening it won't work). */
    Unsupported,
    /** No Wi-Fi connection: The system will not enable wireless debugging when Wi-Fi is not available (even if you write it, it will be dialed back). */
    NoWifi,
    /** It has stopped, see [AutoOnBlock]. */
    Blocked,
}

/**
 * When the built-in assistant is to start but wireless debugging is turned off, it is turned on for the user (only on and off). Once the assistant starts, wireless debugging is no longer needed,
 * But restarting it (after restarting the phone, after ULTRON-PRO updates, or when the assistant is gone) requires wireless debugging; The original Android version turns off Wi-Fi when disconnected or after rebooting.
 *
 * It only writes when the user has not turned off "Wireless Debugging Automatically," ULTRON-PRO holds the authorization to modify system settings, and is connected to Wi-Fi.
 * When the assistant starts, of course it's not there. Once paired, running commands requires wireless debugging first, so only the app can write this route directly; If you can't do it, don't move; the interface still offers manual opening.
 *
 * Dependent Android botel behavior (AdbDebuggingManager's handling of `adb_wifi_enabled`):
 * - After setting to 1, the system checks the current Wi-Fi: if not connected to Wi-Fi, it immediately writes back to 0;
 *   This network (according to BSSID) is not on the "Always Allow" list and immediately returns to 0, while a pop-up asks the user "Allow wireless debugging on this network" (you can check "Always Allow").
 *   The user clicks Allow, and the system writes back to 1 and opens it; Refusal means staying locked up forever.
 * - Network in the list: keep 1, then start wireless debugging service (port will be found as usual during the connection step).
 * So after finishing, I read [settleMs]: During this period, when I read that turning it off, just pretend this Wi-Fi hasn't been allowed yet and stop ([[AutoOnBlock.NotAllowedHere]),
 * No more rewriting (each time the system pops up a box), until you change Wi-Fi, turn it on manually, click retry, or activate the assistant ([reset]).
 * Some systems handle this item differently (write rejected, write invalid), and stop the same process, not digging into each other's implementations.
 * Write intervals between writes by pressing [gapAfter]; I wrote [MAX_WRITES] in a row, but the assistant didn't get up and stopped.
 */
class WirelessDebuggingAutoOn(
    /** Users should choose this option (without turning off "Enable Wireless Debugging automatically" in ULTRON-PRO). */
    private val wants: () -> Boolean,
    /** ULTRON-PRO holds the authorization to modify system settings itself. */
    private val canWrite: () -> Boolean,
    /** Wireless debugging switch for the system; Cannot read as null. */
    private val read: () -> Boolean?,
    /** Set the wireless debugging switch to 'On'; The system does not allow write-time returns false or throws exceptions. */
    private val write: () -> Boolean,
    /** Whether this phone has wireless debugging (see [WirelessDebuggingAvailability]). */
    private val usable: () -> Boolean = { true },
    private val now: () -> Long = System::currentTimeMillis,
    private val settleMs: Long = SETTLE_MS,
    private val pollMs: Long = POLL_MS,
) {
    private val _blocked = MutableStateFlow<AutoOnBlock?>(null)
    /** Reasons for stopping; No stops are null. A word about the settings page and status. */
    val blocked: StateFlow<AutoOnBlock?> = _blocked.asStateFlow()

    /** [AutoOnBlock.Refused] system reasons (write-thrown exceptions); Not null. Write before the [blocked] change. */
    @Volatile var refusal: String? = null
        private set

    /** Writing and waiting for system processing: During this period, switch changes are judged here; others should not follow suit. */
    @Volatile var writing = false
        private set

    private var writes = 0
    private var lastWriteAt = 0L

    @Synchronized
    fun gate(wifi: Boolean): AutoOnGate {
        if (_blocked.value == null && writes >= MAX_WRITES) _blocked.value = AutoOnBlock.GaveUp
        return decide(wants(), canWrite(), wifi, _blocked.value, writes, now() - lastWriteAt, usable())
    }

    /** Open the write and wait for the system to finish processing. Switch keeps on returning true; Rejected or dialed back returns false, and note the reason for stopping. */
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

    /** After switching to Wi-Fi, the user manually turns on wireless debugging or clicks retry, the assistant starts: recounting from the beginning. */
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
        /** After writing, check how long it takes to see if the system has called back; The original version handled settings changes immediately after receiving them, and would dial back within a few hundred milliseconds. */
        const val SETTLE_MS = 3_000L
        const val POLL_MS = 250L
        const val MAX_WRITES = 3
        const val BASE_GAP_MS = 10_000L
        const val MAX_GAP_MS = 5 * 60_000L

        /** After writing [writes] times, how long should the next time be at least waiting: the first time, 10 seconds, 20 seconds...... Cap for 5 minutes. */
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
