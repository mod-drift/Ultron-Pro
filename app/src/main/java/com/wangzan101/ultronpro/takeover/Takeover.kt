package com.wangzan101.ultronpro.takeover

import com.wangzan101.ultronpro.core.tool.HandoverActivity
import com.wangzan101.ultronpro.core.agent.TaskState
import com.wangzan101.ultronpro.core.safety.gate.TargetAppRestoreFailed
import com.wangzan101.ultronpro.core.tool.HandBack
import com.wangzan101.ultronpro.core.tool.HandBackOutcome
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Take over the device capabilities and Agent actions to be used; implemented by the task service according to the current task. -1 when the task number is invalid. */
interface TakeoverPort {
    /** Agent The top task on the virtual screen. */
    suspend fun agentTopTask(): Int
    /** The task and package opened by launch_app. */
    suspend fun targetTask(): Int
    fun targetPackage(): String?
    suspend fun packageOf(taskId: Int): String?
    /** The screen where the task is located; the task is no longer there (the page is closed after completing it) is -1. */
    suspend fun displayOf(taskId: Int): Int
    suspend fun moveToMain(taskId: Int): Boolean
    suspend fun moveBack(taskId: Int): Boolean
    /** Move back to the target App. When the old task has disappeared, press the same App to restore it, and [TargetAppRestoreFailed] will be thrown if it cannot be restored. */
    suspend fun restoreTarget(): Boolean
    /** Turn or turn on the App sound. */
    fun setSound(packageName: String, on: Boolean)
    /** The user explicitly restores the sound; the implementation should be updated together with the automatic muting rules for this task. */
    fun unmute(packageName: String) = setSound(packageName, true)
    /** The user explicitly mutes again; realizes the determination of automatic muting (explicit intention takes precedence), and updates it together with the automatic muting rules of this task. */
    fun muteAgain(packageName: String) = setSound(packageName, false)
    /** Starts the operation of the package by counting users on the main screen; App is called when handed over to the user. */
    fun watchInput(packageName: String)
    /** The operation and page being counted at this moment; null when not counting. */
    suspend fun handoverActivity(): HandoverActivity?
    fun stopWatching()
    /** Return the takeover ending to the Agent loop. */
    suspend fun resume(result: HandBack)
    fun cancel()

    /**
     * When the current interface is a web page, take the current tab (the same page) to the home screen and give it to the user: true for success, false for failure; if the web interface is not null, follow the old path of moving tasks.
     * [key] is the number to wait for this time, and the button on the web page takeover interface carries it.
     */
    suspend fun showWeb(reason: String, key: Int): Boolean? = null

    /** Put the web tab back in the backstage and return the number of operations and page titles during the take-over; [loggedIn] records the current site as " User Login". */
    suspend fun returnWeb(loggedIn: Boolean): HandoverActivity? = null

    /** The web interface on the main screen is now occupied (pages are posted on the website): [showWeb] failed and the user was told to " finish it first" instead of "show it down." */
    fun webBusy(): Boolean = false
}

/**
 * The main screen is handed over to only one App user at a time: several tasks are asked to be taken over in a queue, only the top line is "I handle it".
 * What is queued is the [Takeover]; [changes] of each task, which changes every time it enters and exits the queue, and the task service redraws the notification accordingly.
 * The waiting time will not count for those at the back of the queue, and the waiting time will only start when the queue reaches the front (see [Takeover.reachedFront]).
 */
class TakeoverQueue {
    private val waiting = mutableListOf<Takeover>()
    private val _changes = MutableStateFlow(0)
    val changes: StateFlow<Int> = _changes.asStateFlow()

    @Synchronized fun join(owner: Takeover) {
        if (waiting.none { it === owner }) { waiting += owner; _changes.value++ }
    }

    fun leave(owner: Takeover) {
        val front = synchronized(this) {
            val wasFirst = waiting.firstOrNull() === owner
            if (!waiting.removeAll { it === owner }) return
            _changes.value++
            waiting.firstOrNull()?.takeIf { wasFirst }
        }
        front?.reachedFront()
    }

    /** Those who are not in the team (not waiting to take over) are also considered at the front: they will not block others, nor will they be blocked by others. */
    @Synchronized fun isFirst(owner: Any): Boolean = waiting.indexOfFirst { it === owner } <= 0

    /** [owner] There are still several tasks waiting for the user to process; -1 if not in the queue. */
    @Synchronized fun ahead(owner: Any): Int = waiting.indexOfFirst { it === owner }

    /** There are several tasks waiting for the user to process after [owner]. */
    @Synchronized fun behind(owner: Any): Int {
        val i = waiting.indexOfFirst { it === owner }
        return if (i < 0) 0 else waiting.size - 1 - i
    }
}

/**
 * The takeover status machine: Agent requests to take over, →, wait, →, →, →, →, →, →, →, →, →, →, →, →, →, →, →, →, →, →, →, →, →, →, →, →, →, →, →, →, →, →, →, →, →, →, →, →, →, →, →, →, →, →, →, →, →, →, →, →, →, →, →, →, →, →, →, →, →, →, →, →, →, →, →, →, →, →, →, →, →, →, →, →, →, →, →, →, →, →,
 * / "I'm done" moved back and returned to Agent; "jump" does not process direct return (App moves back on the main screen);
 * You can "can cancel" at any time and, when cancelled, App will remain in place.
 * Nobody asks for "I'm handling" to keep the mission and the scene, and reminds [TAKEOVER_WAIT_TIMEOUT_MS] every time, not to turn the waiting into a failure
 * There will be no timer after taking over. The timing runs on [scope], and [now] measures the takeover time; the test is replaced by virtual time.
 * Gives [queue] and other tasks to line up, and the ones behind are not "I'm handling."
 */
class Takeover(
    private val port: TakeoverPort,
    private val scope: CoroutineScope,
    private val queue: TakeoverQueue? = null,
    private val remind: () -> Unit = {},
    private val now: () -> Long = System::currentTimeMillis,
) {
    enum class Stage { None, Waiting, HandedOver }
    enum class Problem { MoveToMainFailed, MoveBackFailed, WebBusy }

    private val _stage = MutableStateFlow(Stage.None)
    val stage: StateFlow<Stage> = _stage.asStateFlow()
    private val _problem = MutableStateFlow<Problem?>(null)
    /** The reason for the latest move failure, it will be cleared after the next success. */
    val problem: StateFlow<Problem?> = _problem.asStateFlow()

    /** App is on the user's hand (main screen): it's not on the virtual screen at this point, it's not "taken by the user." */
    val handedOver: Boolean get() = _stage.value == Stage.HandedOver

    private val mutex = Mutex()
    /** The current wait, and the one that has been handed back; the same state cannot be re-entered when it is released again before the cycle goes down. */
    @Volatile private var current: TaskState.WaitingTakeover? = null
    @Volatile private var answered: TaskState.WaitingTakeover? = null
    /** How many times to wait; the notification button carries it, if the clicked one is left over from the last wait, it will not count. */
    @Volatile var waitKey = 0
        private set
    /** What is handed over to the user is the web page label (not the task of moving it to the home screen). */
    private var handedWeb = false
    /** Move the task and its package to the home screen. */
    private var handed = -1
    private var handedPackage: String? = null
    private var handedAt = 0L
    private var timer: Job? = null

    fun onState(state: TaskState) {
        when (state) {
            is TaskState.WaitingTakeover -> if (state !== answered && _stage.value == Stage.None) {
                current = state
                queue?.join(this)
                waitKey++
                _problem.value = null
                _stage.value = Stage.Waiting
                // I'm waiting for the next mission to take over. Users are not busy yet
                if (queue == null || queue.isFirst(this)) armTimer(state)
            }
            // The loop stops there while waiting for the takeover, and no other status is released; the other is to return and go down, or the mission is over
            else -> {
                stopTimer()
                if (_stage.value == Stage.HandedOver) port.stopWatching()
                current = null
                answered = null
                handedWeb = false
                queue?.leave(this)
                handed = -1
                handedPackage = null
                _stage.value = Stage.None
                _problem.value = null
            }
        }
    }

    /** "I'll handle it." */
    suspend fun handOver(key: Int? = null): Boolean = mutex.withLock {
        if (_stage.value != Stage.Waiting || !keyMatches(key)) return false
        if (queue != null && !queue.isFirst(this)) return false
        // Mark before moving: The "screwed" monitor may have seen it just after the move was completed
        _stage.value = Stage.HandedOver
        // Web interface: take the same label to the front, do not move the task, do not move the sound
        when (port.showWeb(current?.reason ?: "other", waitKey)) {
            true -> {
                handedWeb = true
                stopTimer()
                handedAt = now()
                _problem.value = null
                return true
            }
            false -> {
                _stage.value = Stage.Waiting
                _problem.value = if (port.webBusy()) Problem.WebBusy else Problem.MoveToMainFailed
                return false
            }
            null -> Unit
        }
        // Moves the top of the virtual screen: App always leaves the login, payment pages on another task
        val id = port.agentTopTask().takeIf { it >= 0 } ?: port.targetTask()
        if (id >= 0) {
            if (!port.moveToMain(id)) {
                _stage.value = Stage.Waiting
                _problem.value = Problem.MoveToMainFailed
                return false
            }
            handed = id
            handedPackage = port.packageOf(id) ?: port.targetPackage()
        }
        stopTimer()
        handedAt = now()
        _problem.value = null
        handedPackage?.let {
            port.setSound(it, true)
            port.watchInput(it)
        }
        true
    }

    /** "Agent": Read screen check and continue. */
    suspend fun handBack(key: Int? = null): Boolean = giveBack(HandBack(HandBackOutcome.complete), key)

    /** "I'm done myself": Agent no longer works, only verifys the results and ends. */
    suspend fun finishedMyself(key: Int? = null): Boolean = giveBack(HandBack(HandBackOutcome.complete, userFinished = true), key)

    /**
     * The floating layer recovery sound only takes over the App that is actually handed over to the user; it returns false when waiting for takeover, web page takeover or no target package.
     * Let the caller take the normal mobile audio path. Returning true indicates that this takeover path has been processed, but does not mean that the shell write operation must be successful.
     */
    @Synchronized
    fun unmute(): Boolean {
        if (_stage.value != Stage.HandedOver || handedWeb) return false
        val packageName = handedPackage ?: return false
        port.unmute(packageName)
        return true
    }

    /** The floating layer mutes the sound; the conditions are the same as routing [unmute]. */
    @Synchronized
    fun muteBack(): Boolean {
        if (_stage.value != Stage.HandedOver || handedWeb) return false
        val packageName = handedPackage ?: return false
        port.muteAgain(packageName)
        return true
    }

    /** The package handed over to the user (not the web page); the rest of the status is null. The sound switch of the floating layer is keyed accordingly. */
    val handedOverPackage: String? get() = handedPackage.takeIf { _stage.value == Stage.HandedOver && !handedWeb }

    /** " Skip": do not process, tell Agent that no return has occurred; if App moves back on the main screen, it will not be done. */
    suspend fun skip(key: Int? = null): Boolean = giveBack(HandBack(HandBackOutcome.skipped), key)

    /**
     * The web-based take-over interface is the system return key = "Play it first": the label is put back in the backstage and the task is back in the backstage waiting for the take-over (notification is still available, I can do more "I'm handling") and the site is still in the backstage
     * Waiting will reset the interval reminder. Only valid if already taken over.
     */
    suspend fun putAside(key: Int? = null): Boolean = mutex.withLock {
        if (_stage.value != Stage.HandedOver || !handedWeb || !keyMatches(key)) return false
        port.returnWeb(loggedIn = false)
        handedWeb = false
        _stage.value = Stage.Waiting
        current?.let(::armTimer)
        true
    }

    /** "Undo the job": App will remain on the main screen and not be removed from the user's face; web tab will be returned to the backstage (the task label will then be turned off). */
    suspend fun cancel() = mutex.withLock {
        stopTimer()
        if (handedWeb) {
            port.returnWeb(loggedIn = false)
            handedWeb = false
        }
        if (_stage.value == Stage.HandedOver) port.stopWatching()
        handed = -1
        handedPackage = null
        _stage.value = Stage.None
        _problem.value = null
        queue?.leave(this)
        port.cancel()
    }

    /** If the key (button in the application) is not brought, it will always be recognized; if it is brought, it must be the current waiting time. */
    private fun keyMatches(key: Int?) = key == null || key == waitKey

    private suspend fun giveBack(result: HandBack, key: Int?): Boolean = mutex.withLock {
        if (!keyMatches(key)) false else giveBackLocked(result)
    }

    private suspend fun giveBackLocked(given: HandBack): Boolean {
        val from = _stage.value
        if (from == Stage.None) return false
        var result = given
        if (from == Stage.HandedOver && handedWeb) {
            // Submitting (completed or done by myself) will be counted as the user has logged in on this website; skipping will not be counted.
            val done = result.outcome == HandBackOutcome.complete
            val activity = port.returnWeb(loggedIn = done)
            if (done) result = result.copy(durationMs = now() - handedAt, inputCount = activity?.inputCount, stoppedAt = activity?.stoppedAt, url = activity?.url)
            handedWeb = false
        } else if (from == Stage.HandedOver) {
            //Which page you are on should be viewed before moving back: it will no longer be on the home screen after moving back.
            if (result.outcome == HandBackOutcome.complete) {
                val activity = port.handoverActivity()
                result = result.copy(durationMs = now() - handedAt, inputCount = activity?.inputCount, stoppedAt = activity?.stoppedAt)
            }
            //Other pages handed over may be closed after completion; the target of launch_app must be restored even if the task number is changed.
            val target = port.targetTask()
            if (handed >= 0 && handed != target && port.displayOf(handed) == MAIN_DISPLAY && !port.moveBack(handed)) {
                _problem.value = Problem.MoveBackFailed
                return false
            }
            try {
                if (target >= 0 && !port.restoreTarget()) {
                    _problem.value = Problem.MoveBackFailed
                    return false
                }
            } catch (e: TargetAppRestoreFailed) {
                result = result.copy(appReturnFailure = e.message)
            }
            port.stopWatching()
            setOfNotNull(handedPackage, port.targetPackage()).forEach { port.setSound(it, false) }
            handed = -1
            handedPackage = null
        }
        stopTimer()
        _problem.value = null
        _stage.value = Stage.None
        answered = current
        queue?.leave(this)
        port.resume(result)
        return true
    }

    /** After the previous takeover is processed, it’s this one’s turn: reminder at intervals from now on. */
    internal fun reachedFront() {
        val waiting = current
        if (_stage.value == Stage.Waiting && waiting != null && timer == null) armTimer(waiting)
    }

    private fun armTimer(state: TaskState.WaitingTakeover) {
        timer?.cancel()
        timer = scope.launch {
            while (true) {
                delay(TAKEOVER_WAIT_TIMEOUT_MS)
                val waiting = mutex.withLock {
                    // The next time you wait, you will not be reminded.
                    _stage.value == Stage.Waiting && current === state
                }
                if (!waiting) break
                remind()
            }
        }
    }

    private fun stopTimer() {
        timer?.cancel()
        timer = null
    }

    companion object {
        private const val MAIN_DISPLAY = 0
        /** The time has not yet elapsed for the "I'm handling" to repeat the alarm; the task will not fail because of the wait. */
        const val TAKEOVER_WAIT_TIMEOUT_MS = 15 * 60_000L
    }
}
