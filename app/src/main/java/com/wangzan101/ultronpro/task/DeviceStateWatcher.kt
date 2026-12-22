package com.wangzan101.ultronpro.task

import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.view.Display
import com.wangzan101.ultronpro.device.MainScreen
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * Device state: Whether the main screen is not operational (screw or lock) and whether the Agent App task has been moved to the main screen by the user.
 * The system will discard the injections after they are out, so the switch is also handled by the "lockscreen".
 */
class DeviceStateWatcher(
    context: Context,
    private val topTaskId: (displayId: Int) -> Int,
) {
    private val appContext = context.applicationContext
    private val mainScreen = MainScreen(appContext)
    private val keyguard = appContext.getSystemService(KeyguardManager::class.java)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val lock = LockState({ LockState.Reading(mainScreen.on, keyguard.isKeyguardLocked, keyguard.isDeviceLocked) }, scope)
    val locked: StateFlow<Boolean> = lock.locked

    // The state itself is read from the system every time, not in the order of broadcasting
    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            lock.refresh()
        }
    }

    init {
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_USER_PRESENT)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            appContext.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            appContext.registerReceiver(receiver, filter)
        }
        lock.refresh() // Changes before and after registration
    }

    /** Other display groups (the virtual screen of ULTRON-PRO, the side screen) were awake, and the main screen was destroyed without SCREEN_OFF, and the main screen was replaced by a change in its own state. */
    private val unwatchMain = mainScreen.watch { lock.refresh() }

    /**
     * Poll the top task of the two screens: [taskId] is not at the top of the virtual screen but is at the top of the main screen, which means it was moved by the user.
     * Each time you move, it is only once, and then it's moved back. This round is skipped when the query failed (shell is disconnected).
     */
    fun taskMovedAway(displayId: Int, taskId: Int): Flow<Unit> = flow {
        var away = false
        while (true) {
            val now = runCatching {
                isMovedAway(topTaskId(displayId), topTaskId(Display.DEFAULT_DISPLAY), taskId)
            }.getOrNull()
            if (now != null) {
                if (now && !away) emit(Unit)
                away = now
            }
            delay(POLL_MS)
        }
    }

    /** This process will reread immediately after waking up/unlocking, without waiting for the next system broadcast. */
    fun refresh() = lock.refresh()

    fun close() {
        runCatching { appContext.unregisterReceiver(receiver) }
        unwatchMain()
        scope.cancel()
    }

    companion object {
        const val POLL_MS = 500L

        internal fun isMovedAway(agentTop: Int, mainTop: Int, taskId: Int) =
            taskId >= 0 && agentTop != taskId && mainTop == taskId
    }
}

/**
 * Whether the home screen is inoperable (screen off or locked). The broadcast comes and is read again; but when unlocking, the system sends USER_PRESENT first,
 * [android.app.KeyguardManager.isKeyguardLocked] will not change until the lock interface is actually back
 * There will be no radio broadcasts after that. So if anyone is watching this state and last read is "locked" (which is also one of the locks), they will be able to get a better picture of the situation
 * Reread [DeviceStateWatcher.POLL_MS] every time until unlocked. Also reread when the screen is off: SCREEN_ON / USER_PRESENT
 * The leak is on part ROM, and if nothing happens after the radio is out of the loop, the mission will be stopped forever "when you unlock your cell phone" (#638).
 * The polling criterion uses [Reading.locked] (= screen off or deviceLocked) instead of keyguardLocked: the lock screen interface on some ROMs
 * Exit before the device is unlocked (keyguardLocked has changed to false, deviceLocked is still true). If you only look at keyguardLocked, polling will stop in advance.
 * The mission was stuck in #590T1KT #627.
 */
internal class LockState(private val read: () -> Reading, scope: CoroutineScope) {
    data class Reading(val interactive: Boolean, val keyguardLocked: Boolean, val deviceLocked: Boolean) {
        /**
         * Use [android.app.KeyguardManager.isDeviceLocked] to determine the lock screen (whether the device is really locked by PIN/pattern/password),
         * instead of [android.app.KeyguardManager.isKeyguardLocked]. The latter will still report true after some ROMs (such as HyperOS) are unlocked.
         * The mission was stopped until you unlocked your cell phone (#590). The slide unlock (without proof) was not "locked" and the mission could slip itself.
         * [keyguardLocked] is still reserved and is only used to determine whether the lock screen interface is still exiting (whether to continue polling and rereading).
         */
        val locked get() = !interactive || deviceLocked
    }

    @Volatile private var last = read()
    private val _locked = MutableStateFlow(last.locked)
    val locked: StateFlow<Boolean> = _locked.asStateFlow()

    fun refresh() {
        last = read()
        _locked.value = last.locked
    }

    init {
        scope.launch {
            _locked.subscriptionCount.map { it > 0 }.distinctUntilChanged().collectLatest { watched ->
                if (watched) {
                    refresh() // Subscriptions are reread from the beginning, so do not allow the unsealed old value (leaked bright screen /) to live for an additional round of queries
                    while (watched) {
                        delay(DeviceStateWatcher.POLL_MS)
                        if (last.locked) refresh()
                    }
                }
            }
        }
    }
}
