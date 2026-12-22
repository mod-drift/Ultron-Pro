package com.wangzan101.ultronpro.cap.phone.shell

import com.wangzan101.ultronpro.diag.UltronProLog
import java.lang.reflect.Method

/**
 * Press the screen number to wake up the display group (power group) where a screen is located, and other groups will not move. Two usages:
 * - Main screen (DEFAULT_DISPLAY): For a screen to light the user before unlocking, see [DeviceUnlockInput.wake].
 * - ULTRON-PRO's own virtual screen (in a group): lock screen, main screen when off, the system put this group together, InputDispatcher as non-interactive,
 * Injected touches are silently discarded; pressing the screen to report user operations ([DisplayAwake]) cannot wake up the group that has fallen asleep, and waking up without a screen number only lights up the main screen.
 * Only the virtual screen group is awakened, and the main screen remains dark. See [DisplayAwake.beforeUse].
 *
 * AOSP is available on IPowerManager from Android 16 onwards
 * `wakeUpWithDisplayId(long time, int reason, String details, String opPackageName, int displayId)`
 * (Android 13–15 only has 4 parameters `wakeUp` without screen number, it only wakes up the default group), DEVICE_POWER is required, and the shell has it. The system does nothing while the group is awake.
 * The search is done by way of signature, not by system version: the manufacturer has ported it; no call was found and no false was called back.
 */
internal object DisplayWake {
    /** PowerManager.WAKE_REASON_APPLICATION (hidden constant) */
    const val WAKE_REASON_APPLICATION = 2
    private const val TAG = "UltronProShell"

    private val SIGNATURE = arrayOf<Class<*>>(Long::class.javaPrimitiveType!!, Int::class.javaPrimitiveType!!,
        String::class.java, String::class.java, Int::class.javaPrimitiveType!!)

    /** Wake-up method with screen number on IPowerManager; if not (old version, signature changed by the manufacturer), it is null. */
    fun method(cls: Class<*>): Method? = cls.methods.firstOrNull {
        it.name == "wakeUpWithDisplayId" && it.parameterTypes.contentEquals(SIGNATURE)
    }

    /**
     * Light the main screen before unlocking: First, walk through the wake with a screen number, but not leaving it out of the way is not the same as a screen (the old wakeUp of the manufacturer may have been otherwise processed, the one with the screen number is missing).
     * Press [mainOn] in [settleMs] to see if the main screen is really bright; if not, just go to [legacy] (WakeLock and other global wake-ups, no side effects when the screen is bright).
     */
    fun wakeMain(perDisplay: () -> Boolean, mainOn: () -> Boolean, legacy: () -> Boolean,
        sleep: (Long) -> Unit, settleMs: Long = MAIN_SETTLE_MS, pollMs: Long = MAIN_POLL_MS): Boolean {
        if (perDisplay()) {
            var waited = 0L
            while (true) {
                if (mainOn()) return true
                if (waited >= settleMs) break
                sleep(pollMs); waited += pollMs
            }
        }
        return legacy()
    }

    const val MAIN_SETTLE_MS = 400L
    const val MAIN_POLL_MS = 50L

    /** Use [method] to wake up the group where [displayId] is located; true if successful, false if there is no such method or if the call fails (no other wake-up will be returned). */
    fun wake(power: Any?, method: Method?, opPackageName: String, now: Long, displayId: Int): Boolean {
        if (power == null || method == null) return false
        return try {
            method.invoke(power, now, WAKE_REASON_APPLICATION, "ultronpro:wake", opPackageName, displayId)
            true
        } catch (t: Throwable) {
            UltronProLog.w(TAG, "wakeUpWithDisplayId($displayId) failed", t)
            false
        }
    }
}
