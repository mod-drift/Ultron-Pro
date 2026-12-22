package com.wangzan101.ultronpro.task

import com.wangzan101.ultronpro.R
import com.wangzan101.ultronpro.i18n.tr
import com.wangzan101.ultronpro.core.agent.GateReason
import com.wangzan101.ultronpro.core.agent.TaskState
import com.wangzan101.ultronpro.core.run.Attendance
import com.wangzan101.ultronpro.core.safety.gate.TargetAppRestoreFailed
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withTimeoutOrNull

/**
 * AgentLoop calls [pass] before every tool that changes the screen. Check in order:
 * 1. Mobile phone operator does not have to pause until it recovers and the user point "continues"
 * 2. The task was moved to the main screen (the user opened this App on the main screen) and suspended until the user point "continues" before moving it back to the virtual screen;
 *    ULTRON-PRO does not judge itself whether the user is running out of use and avoids removing App from the user's eyes. Timed jobs like this one, which is not present, are not "continue":
 * Wait at most [resumeTimeoutMs] (see [resumeTimeoutFor]), and end with [UnattendedPauseException];
 * 3. The screen turns off or locks → Scheduled tasks and separately authorized WeChat tasks try to wake up/unlock, and other tasks wait for unlocking; the screen will automatically continue after turning on and unlocking.
 * These three items are only checked when a mobile phone is used in this step (phone is true): steps on the web page and sandbox do not require an assistant and will not be moved to the home screen.
 * And you don't touch the main screen (on the App's own private virtual screen), and you turn off the screen, lock it up and continue.
 * Also, users have hand-held the page ([onUserOnPage]) on the browser page, which is lent to the task, and stop either screen and keep the user point "continue" before doing it.
 * The steps that do not touch the interface (model reasoning, screen reading) do not pass through here and proceed as usual.
 */
class TaskGate(
    private val locked: StateFlow<Boolean>,
    private val shellAvailable: StateFlow<Boolean>,
    /** Synchronously re-read the system lock screen status before writing operations to avoid releasing the screen-off broadcast before it is processed. */
    private val refreshLocked: (() -> Unit)? = null,
    /** Called when an unattended task encounters a locked screen; returns to the unlocked state, and must be refreshed according to the system status [locked] before returning. */
    private val unattendedUnlock: (suspend () -> String)? = null,
    /** A message to the user if unlocking fails; the parameter is the status code of the unlocking process (without credentials). */
    private val unlockFailureMessage: (String) -> String = { tr(R.string.device_local_unlock_failed) },
    /** The task of local authorization (unlock authorization stored on the local machine): after the unlock fails, it is allowed to wait for the user to manually unlock, instead of ending the failure. */
    private val recoverUnlockFailure: () -> Boolean = { false },
    /** Switch to a message (with a status code without credentials) when waiting for the user to manually unlock, so that a reminder can be sent. */
    private val onRecoveryFailure: (String) -> Unit = {},
    /** The most important thing is to wait until the next two days, and how long will the "continue" wait? */
    private val resumeTimeoutMs: Long? = null,
    /**
     * Although this step uses a mobile phone, it can only read and write the hidden virtual screen of ULTRON-PRO without touching the main screen. It is allowed to proceed as usual when the phone is locked (without waking up or physically unlocking).
     * Only when the "Clock Up" switch (all sources) is released; the default false (the lock still waiting to be unlocked) is released.
     */
    private val allowVirtualDisplayWhileLocked: () -> Boolean = { false },
    private val moveBack: suspend () -> Boolean,
) {
    private val movedAway = MutableStateFlow(false)
    private val userOnPage = MutableStateFlow(false)
    private val resumes = MutableStateFlow(0)
    /** The mission has at least one step (one pass): the break-in of the lock at the start is not a "stop-block" */
    private var hasPassed = false
    /** The number of hits that were removed from the moment was found: the "continue" count after the point, even if Agent has not reached gate. */
    @Volatile private var resumesAtMove = 0

    fun onTaskMovedAway() {
        if (!movedAway.value) resumesAtMove = resumes.value
        movedAway.value = true
    }

    /** It has been found that it has been moved but has not been moved back: the task service is immediately paused accordingly, without waiting for the next tool to change the screen. */
    val movedAwayPending: Boolean get() = movedAway.value

    /**
     * The user touches the page assigned to the task on the browser page (he is operating, ULTRON-PRO cannot move at the same time): Stop before the next tool that will change the screen,
     * The user point "continues" is then shown as a pause immediately.
     */
    fun onUserOnPage() { userOnPage.value = true }

    /** The user is operating on the borrowed page without having ordered "continue". */
    val userOnPagePending: Boolean get() = userOnPage.value

    /** User clicks "Continue". Only after the click, or is in progress, is the pause active; the type of pause that the user operates on the page is lifted on the spot. */
    fun resume() {
        resumes.update { it + 1 }
        userOnPage.value = false
    }

    /**
     * Returning true indicates that a lock screen cycle occurred during this waiting period (after the task has started): the caller accordingly cancels the action prepared by pressing the old screen.
     * Reread the current screen first. The first unlock at the start does not count.
     */
    suspend fun pass(phone: () -> Boolean = { true }, setWaiting: (TaskState?) -> Unit): Boolean {
        var recoveredMidRun = false
        while (true) {
            refreshLocked?.invoke()
            val onPhone = phone()
            when {
                userOnPage.value -> {
                    setWaiting(TaskState.Held(paused(USER_ON_PAGE)))
                    userOnPage.first { !it }
                }
                onPhone && !shellAvailable.value -> {
                    pauseUntilResume(SHELL_DOWN, setWaiting)
                }
                onPhone && movedAway.value -> {
                    if (!pauseUntilResume(MOVED_AWAY, setWaiting, seen = resumesAtMove)) throw UnattendedPauseException(gaveUp())
                    try {
                        while (shellAvailable.value && !moveBack()) {
                            if (!pauseUntilResume(MOVE_BACK_FAILED, setWaiting)) throw UnattendedPauseException(gaveUp())
                        }
                    } catch (e: TargetAppRestoreFailed) {
                        movedAway.value = false
                        setWaiting(null)
                        throw e
                    }
                    if (shellAvailable.value) movedAway.value = false
                }
                onPhone && locked.value && !allowVirtualDisplayWhileLocked() -> {
                    recoveredMidRun = recoveredMidRun || hasPassed
                    setWaiting(TaskState.Held(LOCKED))
                    if (unattendedUnlock == null) {
                        locked.first { !it }
                    } else {
                        val status = try { unattendedUnlock.invoke() }
                        catch (e: CancellationException) { throw e }
                        catch (_: Exception) { refreshLocked?.invoke(); "internal_error" }
                        // Untimely timeless users cannot wait indefinitely to unlock the lock; only the updated system state is recognized, and the process claims success.
                        if (locked.value) {
                            // The local mandates that have been initiated do not kill or repeat the evidence: turn to the user to unlock the lock manually
                            if (!hasPassed || !recoverUnlockFailure()) throw UnattendedLockException(unlockFailureMessage(status), status)
                            onRecoveryFailure(status)
                            locked.first { !it }
                        }
                    }
                }
                else -> {
                    hasPassed = true
                    setWaiting(null)
                    return recoveredMidRun
                }
            }
        }
    }

    /** If you want to take a step to the phone, you have to take a step to the phone and take a step to "go ahead." */
    suspend fun pauseForUser(why: String, setWaiting: (TaskState?) -> Unit) {
        val seen = resumes.value
        setWaiting(TaskState.Held(GateReason("paused", why, resumable = true, needsYou = true)))
        resumes.first { it != seen }
    }

    /**
     * [seen]: Count from this click to continue; default to take the current value (note it and show it to pause and count it as soon as you have counted).
     * Returns false which means that no one will "continue" until the ceiling is set (only the run with the ceiling will do so, see [resumeTimeoutFor]).
     */
    private suspend fun pauseUntilResume(why: String, setWaiting: (TaskState?) -> Unit, seen: Int = resumes.value): Boolean {
        setWaiting(TaskState.Held(paused(why)))
        suspend fun continued() = resumes.first { it != seen }
        val limit = resumeTimeoutMs ?: run { continued(); return true }
        return withTimeoutOrNull(limit) { continued() } != null
    }

    /** The reason for waiting until the upper limit, the number of minutes is calculated according to the upper limit (less than one minute is counted as one minute). */
    private fun gaveUp() = tr(R.string.gate_moved_away_gave_up, ((resumeTimeoutMs ?: 0L) + 59_999) / 60_000)

    companion object {
        /** Lock screen or turn off screen: automatically continue after unlocking (recorded as waiting_unlock in the running record). */
        val LOCKED = GateReason("waiting_unlock")

        /** Pause,The user point "go on" and do it again.(In the running log paused,Take the reason.)。 */
        fun paused(why: String) = GateReason("paused", why, resumable = true)

        /** Wait for the user to move their hands on the phone (for example, select one in the system selection box), and then automatically continue (recorded as waiting_user in the running record). */
        fun userStep(why: String) = GateReason("waiting_user", why, needsYou = true)

        /** The sentence that the system asks the user to choose when asking which [app] to open on the user screen; the name is not said when the name cannot be read. */
        fun pickCopy(app: String?) = app?.let { tr(R.string.gate_pick_app, it) } ?: tr(R.string.gate_pick_system)

        /** The sentence when the selected [app] needs to be handled by the user. */
        fun finishCopy(app: String?) = app?.let { tr(R.string.gate_finish_app, it) } ?: tr(R.string.gate_finish_unknown)

        val MOVED_AWAY: String get() = tr(R.string.gate_moved_away)
        val MOVE_BACK_FAILED: String get() = tr(R.string.gate_move_back_failed)
        val SHELL_DOWN: String get() = tr(R.string.gate_shell_down)
        /** The reason why the user paused while manually working on the page lent to the task on the browser page (this is how the interface recognizes this pause). */
        val USER_ON_PAGE: String get() = tr(R.string.gate_user_on_page)

        /** The user points "continue" for as long as they are not present at the run as they are. */
        const val UNATTENDED_RESUME_TIMEOUT_MS = 10 * 60_000L

        /** Only unattended operations (scheduled, sub-tasks) and so on have a maximum limit; users are present and contact is unlimited. */
        fun resumeTimeoutFor(attendance: Attendance): Long? =
            if (attendance == Attendance.Unattended) UNATTENDED_RESUME_TIMEOUT_MS else null
    }
}

/** When no one is present, the operation stops and waits for the user, and no one comes until the upper limit is reached; the task service is converted to a failed final state with results. */
internal class UnattendedPauseException(message: String) : Exception(message)

/** Unattended tasks cannot pass the system lock screen; the status code without credentials is retained, and the task service converts it to a failed final state with result notification. */
internal class UnattendedLockException(message: String, val status: String) : Exception("$message [$status]")
