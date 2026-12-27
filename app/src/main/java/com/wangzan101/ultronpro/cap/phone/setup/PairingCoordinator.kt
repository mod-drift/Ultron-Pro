package com.wangzan101.ultronpro.cap.phone.setup

import com.wangzan101.ultronpro.diag.UltronProLog
import android.app.RemoteInput
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.util.Log
import com.wangzan101.ultronpro.cap.phone.a11y.ScreenAccessibility
import com.wangzan101.ultronpro.cap.phone.PhoneServices
import com.wangzan101.ultronpro.core.device.shell.BuiltinShellControl
import com.wangzan101.ultronpro.core.device.shell.BuiltinShellFailure
import com.wangzan101.ultronpro.core.device.shell.BuiltinShellStatus
import com.wangzan101.ultronpro.core.device.shell.PairingCode
import com.wangzan101.ultronpro.core.device.shell.PairingDiscovery
import com.wangzan101.ultronpro.cap.phone.shell.SystemIntents
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.transformWhile
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The entire pairing process: find the pairing window, read the matching code yourself when Barrier-Free is open ([PairingCodeReader]),
 * If you can't read it, pop up a notification with the input box, hand the code to the built-in assistant [control], and display the result.
 * Follow the process, not the interface (when the user checks the pairing code in system settings, the ULTRON-PRO interface is no longer in the foreground): create a copy by [com.wangzan101.ultronpro.cap.phone.PhoneServices].
 */
class PairingCoordinator(context: Context, private val control: BuiltinShellControl) {
    private val app = context.applicationContext
    /** Actions like pairing, retrying, and unpairing are also handled here: you have to finish them even when the interface is closed. */
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var watch: Job? = null
    private val deadline = SlidingDeadline(WINDOW_MS) { SystemClock.elapsedRealtime() }
    /** Displayed on the notification at this moment; Reminder again, check before checking: if you have already switched to another one (like just filled in a code), it won't play the old one. */
    @Volatile private var shown: PairingNotice? = null
    private val _repairing = MutableStateFlow(false)
    /** If the user clicks "rematch" and the new pairing hasn't started yet, the assistant will have to wait for the new pairing even if it's running. */
    val repairing: StateFlow<Boolean> = _repairing
    /**
     * After entering the code, before pairing starts (from [[submit] until [[pair] changes the status to "Pairing"): during this period, notifications will always be "Pairing."
     * Notifications no longer pop up errors or input boxes as they were before entering the code, nor do they end tracking at this point. See [PairingNotice.follow].
     */
    @Volatile private var submitted = false
    /** Distinguish between the actual paired wizard and the assistant that has already been paired and reconnects automatically. */
    @Volatile private var pairingAttempted = false

    fun startRepair() { _repairing.value = true }

    fun cancelRepair() { _repairing.value = false }

    /** Start pairing: Once the status changes to "Pairing," the waiting for re-pairing ends (to avoid being preemptively marked as complete by the old running state) and waiting after entering the code ([submitted]). */
    suspend fun pair(code: String, port: Int?) = coroutineScope {
        Log.i(TAG, "pairing with ${if (port != null) "port $port" else "the found port"}")
        pairingAttempted = true
        val job = launch(start = CoroutineStart.UNDISPATCHED) { control.startPairing(code, port) }
        _repairing.value = false
        submitted = false
        job.join()
        resumeDiscoveryAfterClosedWindow()
    }

    @Synchronized
    private fun resumeDiscoveryAfterClosedWindow() {
        if (watch?.isActive == true &&
            control.status.value == BuiltinShellStatus.Failed(BuiltinShellFailure.PairingWindowClosed) &&
            control.pairingDiscovery.value == PairingDiscovery.Idle
        ) {
            control.startDiscovery()
        }
    }

    /** Start watching the pairing; If you're already watching, reset the time limit from now [WINDOW_MS], without repeating it (to avoid the notification restarting from the beginning). */
    fun begin() = begin(discover = true)

    @Synchronized
    private fun begin(discover: Boolean) {
        deadline.extend()
        if (discover) control.startDiscovery()
        if (watch?.isActive == true) {
            Log.i(TAG, "already watching; deadline extended")
            return
        }
        Log.i(TAG, "watching for pairing (status ${control.status.value}, accessibility ${ScreenAccessibility.instance.value != null})")
        pairingAttempted = false
        watch = scope.launch {
            val reader = launch { PairingCodeReader.run(app, control, this@PairingCoordinator) }
            val notices = launch {
                // Each of the three items is sent into the combine by a coroutine, and the order of delivery may not be the order of change (the "pairing" changed first may arrive later): each time is calculated based on the current value.
                // Read in reverse order by write: pair first writes "pairing," then clears repairing and submitted
                combine(control.status, control.pairingDiscovery, _repairing) { _, _, _ ->
                    val pending = submitted
                    val r = _repairing.value
                    val status = control.status.value
                    // Before publishing the status of a pairing code error, the engine reserves the port where the reply is received.
                    val discovery = control.pairingDiscovery.value
                    PairingNotice.follow(status, discovery, r, pending)
                }
                    .distinctUntilChanged()
                    .onEach { (notice, done) -> Log.i(TAG, "notice ${notice?.let { it::class.simpleName } ?: "none"} (discovery ${control.pairingDiscovery.value}, status ${control.status.value})${if (done) "; done" else ""}") }
                    .transformWhile { emit(it.first); !it.second }
                    // Once the state changes, you can discard any pop-ups or reminders that haven't reached the right time
                    .collectLatest { notice ->
                        if (notice == null) return@collectLatest
                        post(notice)
                        if (notice == PairingNotice.Done && pairingAttempted) returnFromSettings()
                    }
            }
            if (!deadline.await(notices)) {
                Log.i(TAG, "stopped watching: no pairing within ${WINDOW_MS / 60_000} min")
                notices.cancel()
                cancelNotice()
            }
            reader.cancel()
            control.stopDiscovery()
        }
    }

    private suspend fun returnFromSettings(): Unit = withContext(Dispatchers.Main.immediate) {
        val service = ScreenAccessibility.instance.value ?: return@withContext
        if (!DeveloperOptionsNavigator.awaitSettingsAfterPairing(service)) return@withContext
        runCatching {
            service.startActivity(Intent().setClassName(service, SystemIntents.MAIN_PAGE_CLASS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }.onFailure { UltronProLog.w(TAG, "could not return to ULTRON-PRO after pairing", it) }
    }

    /** Issue [notice]; If no one pays attention, play again after a while, with a limit on the number of times. */
    private suspend fun post(notice: PairingNotice) {
        delay(PairingNotice.delayBefore(notice, autoRead = ScreenAccessibility.instance.value != null))
        show(notice)
        var sent = 0
        while (true) {
            delay(PairingNotice.realertAfter(notice, sent) ?: return)
            if (shown != notice) return
            show(notice)
            sent++
        }
    }

    private fun show(notice: PairingNotice) {
        Log.i(TAG, "show notification ${notice::class.simpleName}")
        shown = notice
        PairingNotifier.show(app, notice)
    }

    private fun cancelNotice() {
        shown = null
        PairingNotifier.cancel(app)
    }

    @Synchronized
    fun end(keepRepairing: Boolean = false) {
        if (watch?.isActive == true) Log.i(TAG, "stopped watching")
        watch?.cancel()
        watch = null
        if (!keepRepairing) _repairing.value = false
        control.stopDiscovery()
        cancelNotice()
    }

    /**
     * The code entered in the notification or guide page. If it's not a 6-digit number, it prompts you to refill it on the spot, don't try, and return null; If yes, immediately switch to "Pairing" to avoid the input box spinning in circles,
     * Return to this pairing (notify the other side to wait for it to finish before ending the broadcast, see [PairingCodeInput]).
     */
    fun submit(raw: String, port: Int?): Job? {
        val code = PairingCode.normalize(raw)
        if (code == null) {
            Log.i(TAG, "entered code is not 6 digits")
            show(PairingNotice.EnterCode(port, PhoneSetupCopy.NOTIFY_CODE_INVALID))
            return null
        }
        submitted = true
        begin(discover = false)
        show(PairingNotice.Working)
        return scope.launch { pair(code, port) }
    }

    private companion object {
        const val TAG = "UltronProPairing"
        /** The pairing window is open for a limited time; If it hasn't been matched for so long since the last [begin], don't look again; next time [begin] will start again. */
        const val WINDOW_MS = 10 * 60_000L
    }
}

/**
 * Drop point of the notification input box. The system may freeze the ULTRON-PRO in the background: when receiving a broadcast, it first unfreezes; once the broadcast ends, it may freeze immediately,
 * The pairing stopped halfway. So wait until pairing is complete (or at most [HOLD_MS]) before ending the broadcast. During this time, the process is considered processing the broadcast and will not be frozen as a background event.
 */
open class PairingCodeInput : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val code = RemoteInput.getResultsFromIntent(intent)?.getCharSequence(PairingNotifier.KEY_CODE)?.toString() ?: return
        val port = intent.getIntExtra(PairingNotifier.EXTRA_PORT, -1).takeIf { it > 0 }
        val pairing = PhoneServices.of(context).pairing
        val job = pairing.submit(code, port) ?: return
        val pending = goAsync()
        pairing.scope.launch {
            try {
                withTimeoutOrNull(HOLD_MS) { job.join() }
            } finally {
                pending.finish()
            }
        }
    }

    private companion object {
        /** If the broadcast does not end within 10 seconds, it is considered unresponsive and leaves room for the broadcast. Enough to find the pairing port (5 seconds) before pairing; The subsequent connection freeze only happened a little later, and the pairing was already recorded. */
        const val HOLD_MS = 8_000L
    }
}
