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
 * 1. The mobile operation assistant is unavailable → pause, wait for it to resume and the user clicks "Continue";
 * 2. The task is moved to the home screen (the user opened the App on the home screen) → paused, and the user clicks "Continue" before moving it back to the virtual screen;
 * ULTRON-PRO does not judge whether the user has finished using it, and avoids removing the app in front of the user's eyes. For unattended operations such as scheduled tasks, no one is waiting for "continue":
 * Waiting at most [resumeTimeoutMs] (see [resumeTimeoutFor]), ending with [UnattendedPauseException];
 * 3. The screen turns off or locks → Scheduled tasks and separately authorized WeChat tasks try to wake up/unlock, and other tasks are waiting to be unlocked; the screen will automatically continue after the screen is turned on and unlocked.
 * These three items are only checked when a mobile phone is used in this step (phone is true): steps on the web page and sandbox do not require an assistant and will not be moved to the home screen.
 * Do not touch the home screen (the web page is on the App's own private virtual screen), and start and continue as usual when the screen is turned off or locked.
 * In addition, the user touches the page that lends the task on the browser page ([onUserOnPage]) → No matter which screen is used, it stops first, and the user clicks "Continue" to continue.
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
    /** Instead, notify the user (with a status code without credentials) when waiting for the user to manually unlock, so that a reminder can be sent. */
    private val onRecoveryFailure: (String) -> Unit = {},
    /** The maximum length of time to wait for "Continue" (see [resumeTimeoutFor]); null No limit. */
    private val resumeTimeoutMs: Long? = null,
    /**
     * Although this step uses a mobile phone, it only reads and writes the hidden virtual screen of ULTRON-PRO and does not touch the main screen. It is allowed to proceed as usual when the phone is locked (without waking up or physically unlocking).
     * Turn on the "Do it on the virtual screen when the screen is locked" switch (all sources) before it is released; the default is false (the locked screen still needs to be unlocked).
     */
    private val allowVirtualDisplayWhileLocked: () -> Boolean = { false },
    private val moveBack: suspend () -> Boolean,
) {
    private val movedAway = MutableStateFlow(false)
    private val userOnPage = MutableStateFlow(false)
    private val resumes = MutableStateFlow(0)
    /** Whether the task has been completed at least once (the level is passed once): The unlock at the beginning does not count as "locking the screen midway". */
    private var hasPassed = false
    /** The click count at the moment when it is discovered that it has been moved: all subsequent clicks of "Continue" count, even if the Agent has not yet reached the gate. */
    @Volatile private var resumesAtMove = 0

    fun onTaskMovedAway() {
        if (!movedAway.value) resumesAtMove = resumes.value
        movedAway.value = true
    }

    /** It has been found that it has been moved but has not been moved back: the task service is immediately suspended accordingly, without waiting for the next tool to change the screen. */
    val movedAwayPending: Boolean get() = movedAway.value

    /**
     * The user touches the page assigned to the task on the browser page (he is operating, ULTRON-PRO cannot move at the same time): Stop before the next tool that will change the screen,
     * Wait for the user to click "Continue"; the task service will immediately display the pause accordingly.
     */
    fun onUserOnPage() { userOnPage.value = true }

    /** The user is operating on the lending page and has not clicked "Continue". */
    val userOnPagePending: Boolean get() = userOnPage.value

    /** The user clicked "Continue". It is only valid for pauses that started after clicking or are in progress; pauses that the user operates on the page are released on the spot. */
    fun resume() {
        resumes.update { it + 1 }
        userOnPage.value = false
    }

    /**
     * Returning true indicates that a lock screen cycle occurred during this waiting period (after the task has started): the caller accordingly cancels the prepared action of pressing the old screen.
     * Start by rereading the current screen. The first unlock at the start does not count.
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
                        // When unattended, you cannot wait indefinitely for the user to unlock it; you only recognize the refreshed system status and do not recognize the process as successful.
                        if (locked.value) {
                            // The local authorization task that has been started will not be killed or the credentials will be repeatedly injected: instead it will wait for the user to manually unlock it.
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

    /** The user is required to handle one step manually on the mobile phone, and click "Continue" when the process is completed (the interface counts as "I want you to handle it"). */
    suspend fun pauseForUser(why: String, setWaiting: (TaskState?) -> Unit) {
        val seen = resumes.value
        setWaiting(TaskState.Held(GateReason("paused", why, resumable = true, needsYou = true)))
        resumes.first { it != seen }
    }

    /**
     * [seen]: "Continue" after this click count counts; the default value is the current value (write it down first and then display the pause, and click immediately after displaying it).
     * Returning false means that no one clicked "Continue" until the upper limit was reached (this will only happen if the upper limit is set, see [resumeTimeoutFor]).
     */
    private suspend fun pauseUntilResume(why: String, setWaiting: (TaskState?) -> Unit, seen: Int = resumes.value): Boolean {
        setWaiting(TaskState.Held(paused(why)))
        suspend fun continued() = resumes.first { it != seen }
        val limit = resumeTimeoutMs ?: run { continued(); return true }
        return withTimeoutOrNull(limit) { continued() } != null
    }

    /** The reason for waiting for the upper limit is that the number of minutes is calculated according to the upper limit (less than one minute is counted as one minute). */
    private fun gaveUp() = tr(R.string.gate_moved_away_gave_up, ((resumeTimeoutMs ?: 0L) + 59_999) / 60_000)

    companion object {
        /** Lock or turn off the screen: Automatically continue after unlocking (recorded as waiting_unlock in the running record). */
        val LOCKED = GateReason("waiting_unlock")

        /** Pause, and the user clicks "Continue" before continuing (recorded as paused in the running record, with the reason). */
        fun paused(why: String) = GateReason("paused", why, resumable = true)

        /** Wait for the user to move their hands on the phone (for example, select one in the system selection box), and then automatically continue after the movement (recorded as waiting_user in the running record). */
        fun userStep(why: String) = GateReason("waiting_user", why, needsYou = true)

        /** The system asks the user to choose when asking which one of [app] to open on the user screen; it does not say the name when the name cannot be read. */
        fun pickCopy(app: String?) = app?.let { tr(R.string.gate_pick_app, it) } ?: tr(R.string.gate_pick_system)

        /** The sentence when the selected [app] needs to be handled by the user. */
        fun finishCopy(app: String?) = app?.let { tr(R.string.gate_finish_app, it) } ?: tr(R.string.gate_finish_unknown)

        val MOVED_AWAY: String get() = tr(R.string.gate_moved_away)
        val MOVE_BACK_FAILED: String get() = tr(R.string.gate_move_back_failed)
        val SHELL_DOWN: String get() = tr(R.string.gate_shell_down)
        /** The reason why the user paused while physically working on the page lent to the task on the browser page (how the interface recognizes this pause). */
        val USER_ON_PAGE: String get() = tr(R.string.gate_user_on_page)

        /** The maximum time it can take for an unattended run to wait for the user to click "Continue" is this long. */
        const val UNATTENDED_RESUME_TIMEOUT_MS = 10 * 60_000L

        /** There is an upper limit for "continuation" only when no one is present (scheduled tasks, subtasks), etc.; there is no limit for users who are present and can only be contacted. */
        fun resumeTimeoutFor(attendance: Attendance): Long? =
            if (attendance == Attendance.Unattended) UNATTENDED_RESUME_TIMEOUT_MS else null
    }
}

/** When no one is present, the operation stops and waits for the user, and no one comes when the upper limit is reached; the task service is transformed into a failed final state with results. */
internal class UnattendedPauseException(message: String) : Exception(message)

/** Unattended tasks cannot pass the system lock screen; the status code without credentials is retained, and the task service converts it to a failed final state with result notification. */
internal class UnattendedLockException(message: String, val status: String) : Exception("$message [$status]")
