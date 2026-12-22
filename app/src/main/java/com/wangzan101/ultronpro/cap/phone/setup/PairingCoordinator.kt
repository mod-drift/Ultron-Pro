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
 * The whole process of pairing: find the pairing window, read the pairing code ([PairingCodeReader]) by yourself when it is open without any obstacles,
 * If it cannot be read, pop up the notification of the input box, hand the code to the built-in assistant [control], and display the result.
 * Follow the process, not the interface (the ULTRON-PRO interface is no longer in the foreground when the user looks at the pairing code in the system settings): Create a copy by [com.wangzan101.ultronpro.cap.phone.PhoneServices].
 */
class PairingCoordinator(context: Context, private val control: BuiltinShellControl) {
    private val app = context.applicationContext
    /** Actions such as pairing, retrying, and unpairing are also run here: they must be completed even when the interface is closed. */
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var watch: Job? = null
    private val deadline = SlidingDeadline(WINDOW_MS) { SystemClock.elapsedRealtime() }
    /** What is displayed on the notification at this moment; check it before reminding again. If it has been changed to something else (such as just filling in the code), the old one will not be played again. */
    @Volatile private var shown: PairingNotice? = null
    private val _repairing = MutableStateFlow(false)
    /** The user has requested "rematching" and the new pair has not yet started: the assistant has to wait for the new pair even if he is running. */
    val repairing: StateFlow<Boolean> = _repairing
    /**
     * The ‘symmetry’ is the only time that the [submit] has been able to get a new “symmetry” in the last two years.
     * The notification will no longer pop up an error or input box in the state before filling in the code, nor will the tracking end at this time, see [PairingNotice.follow].
     */
    @Volatile private var submitted = false
    /** Distinguish between the guide actually paired this time and the paired assistant reconnecting on its own. */
    @Volatile private var pairingAttempted = false

    fun startRepair() { _repairing.value = true }

    fun cancelRepair() { _repairing.value = false }

    /** Start with a matchup: the waiting for rematching (in case the old state in operation is pre-finished) and the waiting for the code ([submitted]) is over once the state is "working". */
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

    /** Start looking at the matching; if you are already looking, the time limit will be recalculated from now on [WINDOW_MS] instead of starting over again (to avoid being notified and starting from the beginning). */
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
                // The three were sent to combine by a coordinated process, not necessarily in the order of change (first "in the process of matching" may be later): each time, the value is the current.
                // Inverse reading by writing: pair to write "Pairing" and clear repairing and submitted
                combine(control.status, control.pairingDiscovery, _repairing) { _, _, _ ->
                    val pending = submitted
                    val r = _repairing.value
                    val status = control.status.value
                    // The engine retains the port to which the reply is received before the wrong state of the pair is published.
                    val discovery = control.pairingDiscovery.value
                    PairingNotice.follow(status, discovery, r, pending)
                }
                    .distinctUntilChanged()
                    .onEach { (notice, done) -> Log.i(TAG, "notice ${notice?.let { it::class.simpleName } ?: "none"} (discovery ${control.pairingDiscovery.value}, status ${control.status.value})${if (done) "; done" else ""}") }
                    .transformWhile { emit(it.first); !it.second }
                    // The change of status takes away the ejection and reminder that it is not yet in place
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

    /** Send [notice]; if no one pays attention to it, it will be played again after a while. There is an upper limit on the number of times. */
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
     * Not a 6 bit number refilled in place, not tried, returned to null; right away, replace it with "in pairing" before entering a box is rounded
     * Return this pairing (notify the other party to wait for it to finish before ending the broadcast, see [PairingCodeInput]).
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
        /** The pairing window is open for a limited time; if it has not been matched for so long since the last [begin], it will not be searched again, and it will start again next time [begin]. */
        const val WINDOW_MS = 10 * 60_000L
    }
}

/**
 * Notify the placement point of the input box. The system may freeze the ULTRON-PRO in the background: unfreeze it first when receiving the broadcast, and may freeze it immediately as soon as the broadcast ends.
 * Pairing stopped halfway. Therefore, wait until the pairing is completed (or at most [HOLD_MS]) before ending the broadcast. During this time, the process is considered to be processing the broadcast and will not be frozen in the background.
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
        /** The shortest 10 seconds are not completed, so leave a spare. Enough to find a pair of ports (5 seconds); the subsequent connection is frozen later, and the match is already recorded. */
        const val HOLD_MS = 8_000L
    }
}
