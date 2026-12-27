package com.wangzan101.ultronpro.cap.phone.shell

import com.wangzan101.ultronpro.diag.UltronProLog
import java.lang.reflect.Method

/**
 * Wake up the display group (power group) where one screen is located by the screen number; the other groups remain untouched. Two uses:
 * - Main screen (DEFAULT_DISPLAY): The screen that lights up the user before unlocking, see [DeviceUnlockInput.wake].
 * - ULTRON-PRO's own virtual screen (self-contained group): when the lock screen and main screen are off, the system puts these groups to sleep, and InputDispatcher treats them as non-interactive,
 *   The infused touch is silently discarded; Pressing the screen report user action ([DisplayAwake]) cannot wake a group that has already fallen asleep; wake-up without a screen number only lights up the main screen.
 *   Only wake up the virtual screen group, keeping the home screen black. See [DisplayAwake.beforeUse].
 *
 * AOSP has been available on IPowerManager starting from Android 16
 * `wakeUpWithDisplayId(long time, int reason, String details, String opPackageName, int displayId)`
 * (Android 13–15 only has 4 parameter [`wakeUp`] without screen numbers, which only wakes the default group). To DEVICE_POWER, the shell has it. When the group is awake, the system does nothing.
 * Do not judge by system version, only sign by method: If the vendor ports it, use it; Not found, call failed returned false.
 */
internal object DisplayWake {
    /** PowerManager.WAKE_REASON_APPLICATION (hidden constants) */
    const val WAKE_REASON_APPLICATION = 2
    private const val TAG = "UltronProShell"

    private val SIGNATURE = arrayOf<Class<*>>(Long::class.javaPrimitiveType!!, Int::class.javaPrimitiveType!!,
        String::class.java, String::class.java, Int::class.javaPrimitiveType!!)

    /** Wake-up methods with screen numbers on IPowerManager; No (old version, vendor changed signature) is null. */
    fun method(cls: Class<*>): Method? = cls.methods.firstOrNull {
        it.name == "wakeUpWithDisplayId" && it.parameterTypes.contentEquals(SIGNATURE)
    }

    /**
     * Before unlocking, light on the main screen: first use the wake-up mode with the screen number, but if it doesn't throw an error, it doesn't mean the screen is on (the manufacturer's old wakeUp might handle this differently; the one with the screen number didn't connect).
     * Press [[mainOn] inside [settleMs] to see if the home screen is truly lit; If not lit, proceed as usual [legacy] (WakeLock waits for global wake; when the screen is lit, there are no side effects).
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

    /** Use [method] to wake up the group where [displayId] is located; Success true, no method or call failure false (no other wake-up call). */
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
