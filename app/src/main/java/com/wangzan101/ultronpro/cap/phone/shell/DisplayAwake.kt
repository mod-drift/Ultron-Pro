package com.wangzan101.ultronpro.cap.phone.shell

import java.lang.reflect.Method

/**
 * Keeps the TV0KT virtual screen on. The screen with OWN_DISPLAY_GROUP (a trusted screen from Andrey 13) is built as a display group with its own symmetric clock;
 * The injected input does not count as a user operation. If left alone, the screen will go to sleep when the screen time is up: the screen is no longer synthesized, the screenshot remains unchanged, and there is no response when clicking.
 * When the screen is on, it reports a user operation every [PERIOD_MS] (much shorter than the shortest screen-off time allowed by the system), and stops when the screen is released.
 * If [poke] fails to report (the system does not have an interface for reporting on the screen), do not try again. Screen shots are commonly used.
 *
 * When the screen is locked or the home screen is turned off, the system will put this group to sleep and report that the user operation cannot wake it up, and the injected touches will be discarded (#1058). When the home screen is off:
 * In each round, press the screen number first to wake up only this group ([wake], see [DisplayWake]; the system does nothing when the group is awake), and before injecting or starting up this screen,
 * [beforeUse]: Wake up the first time you use the home screen after it goes off and wait for it to recover [SETTLE_MS]. The home screen remains black.
 * When the system does not have an interface to wake up according to the screen number, [wake] returns false and remains as is. If not used, global wake-up will light up the main screen.
 */
internal class DisplayAwake(
    /** Report a user operation for this screen; return false if it cannot be reported. */
    private val poke: (Int) -> Boolean,
    /** Run once immediately and every [PERIOD_MS] thereafter; return method to stop it. */
    private val repeat: (Runnable) -> () -> Unit,
    /** Only wake up the group where this screen is located; if there is no such way, return false. */
    private val wake: (Int) -> Boolean = { false },
    /** Whether the main screen (DEFAULT_DISPLAY) is on, see [com.wangzan101.ultronpro.device.MainScreen]. */
    private val mainOn: () -> Boolean = { true },
    private val now: () -> Long = { 0L },
    private val pause: (Long) -> Unit = {},
) {
    private val running = HashMap<Int, () -> Unit>()
    /** The moment when each screen is first awakened after the main screen is turned off; it is cleared when the main screen is turned on. Same lock as [running]. */
    private val woken = HashMap<Int, Long>()
    @Volatile private var unavailable = false

    fun start(displayId: Int) {
        if (unavailable) return
        val cancel = repeat(Runnable {
            if (!mainOn()) wakeGroup(displayId) else synchronized(running) { woken.clear() }
            if (!poke(displayId)) giveUp()
        })
        synchronized(running) { running.put(displayId, cancel) }?.invoke()
        // giveUp may have run before registration: one stop
        if (unavailable) stopAll()
    }

    /** Inject input into [displayId] and call it before starting the App. It’s not that the screens that are being kept alive (the main screen, other people’s screens, and screens that are not in a group) do nothing. */
    fun beforeUse(displayId: Int) {
        if (displayId <= DEFAULT_DISPLAY || synchronized(running) { displayId !in running }) return
        if (mainOn()) { synchronized(running) { woken.clear() }; return }
        val at = synchronized(running) { woken[displayId] } ?: (if (wakeGroup(displayId)) now() else return)
        val left = at + SETTLE_MS - now()
        if (left > 0) pause(left)
    }

    private fun wakeGroup(displayId: Int): Boolean {
        if (!wake(displayId)) return false
        val t = now()
        synchronized(running) { if (displayId in running) woken.putIfAbsent(displayId, t) }
        return true
    }

    fun stop(displayId: Int) {
        synchronized(running) { woken.remove(displayId); running.remove(displayId) }?.invoke()
    }

    fun stopAll() {
        synchronized(running) { woken.clear(); running.values.toList().also { running.clear() } }.forEach { it() }
    }

    private fun giveUp() {
        unavailable = true
        stopAll()
    }

    companion object {
        const val PERIOD_MS = 4_000L
        /** The time to wait for this set of screens to resume receiving input after waking up (issue measured 300–450 ms). */
        const val SETTLE_MS = 500L
        private const val DEFAULT_DISPLAY = 0
        // PowerManager.USER_ACTIVITY_EVENT_TOUCH
        const val EVENT_TOUCH = 2
        // Display.DEFAULT_DISPLAY_GROUP (hidden constant)
        private const val DEFAULT_DISPLAY_GROUP = 0

        /**
         * Whether to replace the screen: Only when it really becomes a group. Reporting to the default group (the group where the main screen is located) will keep the main screen of the user intact.
         * If [groupId] cannot be read, it will be null. In this case, it depends on whether [ownGroupFlag] is included or not when creating the screen.
         */
        fun needed(flags: Int, ownGroupFlag: Int, groupId: Int?): Boolean =
            flags and ownGroupFlag != 0 && groupId != DEFAULT_DISPLAY_GROUP

        /**
         * The overload of `userActivity(int displayId, long time, int event, int flags)` (from Android 12) in IPowerManager that reports user operations on the screen;
         * Only old reloads without screen numbers that report to the default group null: will keep the main screen of the user intact.
         */
        fun userActivityMethod(cls: Class<*>): Method? = cls.methods.firstOrNull {
            it.name == "userActivity" && it.parameterTypes.contentEquals(PER_DISPLAY)
        }

        private val PER_DISPLAY = arrayOf<Class<*>>(Int::class.javaPrimitiveType!!, Long::class.javaPrimitiveType!!, Int::class.javaPrimitiveType!!, Int::class.javaPrimitiveType!!)
    }
}
