package com.wangzan101.ultronpro.task

import android.content.Context
import android.os.PowerManager
import com.wangzan101.ultronpro.core.agent.TaskState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

interface WakeLockPort {
    fun acquire()
    fun release()
}

/**
 * The screen does not go out when the task is running: hold the screen wake lock, do not change any system settings, and do not change the brightness.
 * After the screen is turned off, the system will discard the injected touch and then lock it, so the screen cannot be turned off automatically while the Agent is working;
 * However, the screen does not have to be fully bright when the user is not operating. It will still dim when the system times out (see [ScreenWakeLock]).
 *
 * Only held when Running (including waiting for another task to finish an App) and waiting for the virtual screen behind other tasks. The screen does not need to be on for Agent when waiting to take over/answer/continue/unlock.
 * Hold on. [GRACE_MS](Most users are about to process,Don't let the screen go out in front of him.)Released after release,Repossessed as the mission continues to run.
 * End, failure, and cancellation are released immediately. The lock follows the process: ULTRON-PRO is automatically recovered by the system when it exits abnormally, and no persistent recovery is required.
 * The user can still turn off the screen by pressing the power button (without ACQUIRE_CAUSES_WAKEUP). At this time, the gate will wait for the task to be unlocked.
 *
 * The CPU lock ([CpuWakeLock]) of the task uses the same set of rules, except keepThroughEnd: from the start to the end of the task (the results are delivered and the ledger is recorded),
 * Let go after the grace period has passed when you are processing it, so as not to let a task waiting for an answer keep up the CPU all night.
 */
class KeepAwake(
    private val lock: WakeLockPort,
    private val scope: CoroutineScope,
    /** When the final state (and Idle before running) is reached, it will be held until [close]: the CPU lock will be held until the results are delivered and the scheduled ledger is recorded; the screen lock is not used. */
    private val keepThroughEnd: Boolean = false,
) {
    private var held = false
    private var pendingRelease: Job? = null
    private var closed = false

    @Synchronized
    fun onState(state: TaskState) {
        if (closed) return
        when (state) {
            is TaskState.Running -> hold()
            // (a) The virtual screens that are placed behind the other tasks: are still working, are not you handling them, and are still in possession;
            // If you let go after the break, the screen could be out on the spot as soon as the mission is over and the screen is dry.
            // Waiting for cell phone seats is not a good time: waiting for a call from you, not holding the screen for another assignment; when you get a seat, you unblock the normal unlock
            is TaskState.Held -> if (state.reason.queued) hold() else releaseLater()
            TaskState.Idle, is TaskState.Succeeded, is TaskState.Failed, TaskState.Cancelled -> if (keepThroughEnd) hold() else release()
            else -> releaseLater()
        }
    }

    private fun hold() {
        pendingRelease?.cancel()
        pendingRelease = null
        if (!held) {
            lock.acquire()
            held = true
        }
    }

    private fun releaseLater() {
        if (held && pendingRelease == null) {
            pendingRelease = scope.launch {
                delay(GRACE_MS)
                synchronized(this@KeepAwake) {
                    pendingRelease = null
                    release()
                }
            }
        }
    }

    @Synchronized
    fun release() {
        pendingRelease?.cancel()
        pendingRelease = null
        if (held) {
            lock.release()
            held = false
        }
    }

    /** Task ends: Release and ignore any state reached afterward (late release in the bypass coroutine cannot retake the lock). */
    @Synchronized
    fun close() {
        closed = true
        release()
    }

    companion object {
        const val GRACE_MS = 30_000L
    }
}

/**
 * Several tasks share one screen lock: each task gets a [lease], which is obtained when the first one is held and released when the last one is released.
 * Remember whether you took each copy. Repeated acquisition or release will not be counted.
 */
class SharedWakeLock(private val lock: WakeLockPort) {
    private var count = 0

    fun lease(): WakeLockPort = object : WakeLockPort {
        private var held = false

        override fun acquire() {
            synchronized(this@SharedWakeLock) {
                if (held) return
                held = true
                if (count++ == 0) lock.acquire()
            }
        }

        override fun release() {
            synchronized(this@SharedWakeLock) {
                if (!held) return
                held = false
                if (--count == 0) lock.release()
            }
        }
    }
}

/**
 * SCREEN_DIM_WAKE_LOCK for screen lock: The screen remains on, and the system dims it as usual when the user does not touch the phone for a period of time.
 * It returns to the original brightness as soon as the user touches it. The system brightness is not changed or brightened. When dimming, the screen is still open and interactive.
 * The injected touch is still delivered; the Agent operates another virtual display, and the input there is not affected by the brightness of the main screen.
 * This type of lock has been marked as deprecated (FLAG_KEEP_SCREEN_ON for windows is recommended), but ULTRON-PRO does not have its own window when running tasks in the background.
 * Such locks held by the front-end service are still valid.
 */
class ScreenWakeLock(context: Context) : WakeLockPort {
    private val lock = context.getSystemService(PowerManager::class.java)
        .newWakeLock(LEVEL, "ULTRON-PRO:task")
        .apply { setReferenceCounted(false) }

    override fun acquire() = lock.acquire(MAX_HOLD_MS)
    override fun release() { if (lock.isHeld) lock.release() }

    companion object {
        /** Keep the screen bright but allow the system to dim by timeout. */
        @Suppress("DEPRECATION")
        const val LEVEL = PowerManager.SCREEN_DIM_WAKE_LOCK

        /** The upper limit is used to prevent which path is missing from the release; it is normally released by the task status. */
        private const val MAX_HOLD_MS = 6 * 60 * 60 * 1000L
    }
}

/**
 *CPU wake lock (PARTIAL_WAKE_LOCK): Turn off the screen and allow the network and inference of the task to continue in Doze without lighting up the screen.
 * Like the screen lock, [SharedWakeLock] is divided into one copy for each task and is taken and placed according to the task status (see keepThroughEnd of [KeepAwake]);
 * [MAX_HOLD_MS] just missed the release date.
 */
class CpuWakeLock(context: Context, tag: String) : WakeLockPort {
    private val lock = context.getSystemService(PowerManager::class.java)
        .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, tag)
        .apply { setReferenceCounted(false) }

    override fun acquire() = lock.acquire(MAX_HOLD_MS)
    override fun release() { if (lock.isHeld) lock.release() }

    companion object {
        private const val MAX_HOLD_MS = 6 * 60 * 60 * 1000L
    }
}

/**
 * Scheduled dispatch to CPU wake-up between task service takeovers. After the alarm clock broadcast ends, the system will no longer support the CPU for the App.
 * The onStartCommand of the front-end service and the task getting its share of the CPU lock are all after this: the dispatcher ([TaskService.startTrigger]) gets it first,
 * The service will be released after processing this startup (starting, queuing, or unable to start due to exit); when the service does not start, it will be automatically released at [HANDOFF_MS].
 * There is only one distribution window to support, so the whole process is not counted: if it comes twice in a row, the deadline will be pushed back.
 */
internal object TriggerHandoffWake {
    private var lock: PowerManager.WakeLock? = null

    @Synchronized fun hold(context: Context) {
        val l = lock ?: context.applicationContext.getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "ULTRON-PRO:trigger-handoff")
            .apply { setReferenceCounted(false) }.also { lock = it }
        l.acquire(HANDOFF_MS)
    }

    @Synchronized fun release() { lock?.takeIf { it.isHeld }?.release() }

    const val HANDOFF_MS = 60_000L
}
