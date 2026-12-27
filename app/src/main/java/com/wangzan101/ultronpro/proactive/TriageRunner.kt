package com.wangzan101.ultronpro.proactive

import com.wangzan101.ultronpro.core.proactive.NoticeInbox
import com.wangzan101.ultronpro.core.proactive.NoticeTriage
import com.wangzan101.ultronpro.core.proactive.ProactiveCall
import com.wangzan101.ultronpro.core.proactive.TargetedModel
import com.wangzan101.ultronpro.core.proactive.TriageConsent
import com.wangzan101.ultronpro.core.proactive.TriageCounts
import com.wangzan101.ultronpro.core.proactive.TriageGate
import com.wangzan101.ultronpro.core.proactive.TriageMark
import com.wangzan101.ultronpro.core.proactive.TriagePlan
import com.wangzan101.ultronpro.core.proactive.TriagePlanner
import com.wangzan101.ultronpro.core.proactive.TriageResult
import com.wangzan101.ultronpro.core.proactive.TriageTarget
import com.wangzan101.ultronpro.core.model.usage.ProactiveBudget
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Items that are determined to be used or located elsewhere in the app are all provided by UltronProApp via lambda: when determined, nothing is touched (service provider configuration, usage ledger).
 * [target] are the service providers and models currently used (no models built, just checking interfaces and doors); [model] Build the model, along with the target it uses
 * (For the same configuration, check for consent before sending the request); [busy] means "Running a task."
 */
class TriageHooks(
    val target: () -> TriageTarget?,
    /** Build the model. The parameter is which type of request to send this time (the reply limit is set accordingly). */
    val model: (ProactiveCall) -> TargetedModel?,
    val tokensToday: () -> Long,
    val callsToday: () -> Long,
    val usageVersion: () -> StateFlow<Long>,
    val busy: StateFlow<Boolean>,
)

enum class TriageStatus {
    Off,
    /** Detection is active, but active ability is not guarded: do nothing. */
    Paused,
    NoModel,
    NeedsConsent,
    /** If you can't connect to the model (or wait for a timeout with no response), pause for a while and try again; Keep the ones pending judgment. */
    Unreachable,
    Locked,
    /** There are tasks running, waiting for them to end. */
    Busy,
    /** Determine that token is used up today (or if the request was rejected, counted by token): continue tomorrow. */
    TokensUsedUp,
    /** Determine that the request count is used today: continue tomorrow. */
    CallsUsedUp,
    /** For those pending judgment, wait for the app to assemble a batch, or for notifications that have been judged to have new content, then wait for the cooldown to reach a certain point. */
    Waiting,
    Sending,
    Idle,
}

/**
 * Provides the interface with the current status and results of each item (press the notification key; The output time matches the result of this time, while the older record is the result of the previous cooldown), and several numbers.
 */
data class TriageState(
    val status: TriageStatus = TriageStatus.Off,
    val marks: Map<String, TriageMark> = emptyMap(),
    val counts: TriageCounts = TriageCounts(),
)

/**
 * Determined scheduling: Runs on the [ProactiveRuntime] serial coroutine, only alive during guard ([watch]).
 *
 * Power saving: no polling. Only check when the inbox changes, the lock screen status changes, [TriageHooks.busy] changes, or the external switch or budget ([[poke]) is checked ([[evaluate]);
 * Timing (notifications of passing or failing to pass or fail have cooldown to point) only occur when unlocked; cancel once you see it's locked, and check again after unlocking when it's locked. Requests that are being sent while locked are also canceled, and those batches remain pending judgment (not considered failures). They will be unlocked before re-sending.
 * Only one batch is released at a time, and each batch has only one app. No automatic retry: The batch that fails is marked as failed, paused for a period based on the number of consecutive failures, and updates during the pause period are not posted.
 * Only after the suspension is new content will new content be re-judged; If there is no new content, wait for the user to click "Try Again" ([retryFailed]) before posting again.
 * When the budget runs out (if the request is rejected or the ledger has reached the limit), the event quietly stops for the day.
 * The result only appears in memory ([TriagePlanner]); Logs ([log]) only record the category and number of results, not the notification text or reason.
 */
internal class TriageRunner(
    private val inbox: NoticeInbox,
    private val hooks: TriageHooks,
    private val on: () -> Boolean,
    private val consent: () -> TriageConsent?,
    private val budgetLimit: () -> Long,
    private val language: () -> String,
    private val clock: () -> Long = System::currentTimeMillis,
    private val planner: TriagePlanner = TriagePlanner(),
    private val log: (String) -> Unit = {},
    /** Request bits shared with induction (only one backend request sent at a time); If you don't give it, you're the one yourself. */
    private val slot: RequestSlot = RequestSlot(),
) {
    private val mutable = MutableStateFlow(TriageState())
    val state: StateFlow<TriageState> = mutable.asStateFlow()

    private var host: CoroutineScope? = null
    private var readLocked: () -> Boolean = { true }
    private var timer: Job? = null
    private var inFlight: Job? = null

    /**
     * If the model cannot connect (network or proxy connection), or if you connect but wait for a timeout with no response, the entire notification will pause for a while, not just the notifications in this batch: this is unrelated to the content of the notifications.
     * If you only follow the cooldown of each session, each new session will reconnect (the new session is not on cooldown). If you keep reconnecting, you just waste the number of requests.
     * If you can't connect several times in a row, the longer you stay ([TriagePlanner.failureHoldMs]). Batch judgment, users clicking to retry, switching service providers or models, starting guard again—all are eliminated.
     * The batch that didn't make it to the company remained as usual and was not considered a failure; The timeout batch is considered failed (possibly due to the issue itself; since it is not automatically resent, users can try again manually).
     */
    private var unreachable = 0
    private var unreachableUntilMs = 0L
    /** When stopping, use the same model from the manufacturer: once changed, it stops again. Recognize by service provider ID and model name (same as consent), without looking at display names or objects. */
    private var unreachableTarget: TriageConsent? = null

    private fun reachableAgain() {
        unreachable = 0
        unreachableUntilMs = 0L
        unreachableTarget = null
    }

    /** Test whether the timing (to complete the batch or cool down to the point) is on. */
    internal val timerActive: Boolean get() = timer?.isActive == true
    internal val requestActive: Boolean get() = inFlight?.isActive == true

    /**
     * Running continuously during guarding; When canceled (the lock screen does not cancel it, only when the function is turned off or ULTRON-PRO is closed), the timing and requests are canceled, and the batch currently being sent remains unresolved.
     * [readLocked] Read the lock screen from the system once each time (also read before sending a request, not just looking at the old value of [locked].
     */
    suspend fun watch(locked: StateFlow<Boolean>, readLocked: () -> Boolean) {
        var mine: CoroutineScope? = null
        try {
            coroutineScope {
                mine = this
                // The last batch left by the guards (which may not have been finished yet) does not count: that batch remains to be determined
                timer?.cancel()
                timer = null
                inFlight?.cancel()
                inFlight = null
                slot.release(this@TriageRunner)
                planner.abort()
                // Restarting guard (switch on and off, back to front desk): The last time it stopped because it couldn't connect, it stopped again
                reachableAgain()
                host = this
                slot.listen(this@TriageRunner) { evaluate() }
                this@TriageRunner.readLocked = readLocked
                launch { inbox.state.collect { evaluate() } }
                launch { locked.collect { evaluate() } }
                launch { hooks.busy.collect { evaluate() } }
                awaitCancellation()
            }
        } finally {
            // When the guard stops and immediately resumes, the new one may have taken over: only cleaning up his own
            if (host === mine) {
                host = null
                timer = null
                inFlight = null
                planner.abort()
                publish(if (on()) TriageStatus.Paused else TriageStatus.Off)
                slot.unlisten(this)
                slot.release(this)
                slot.wakeOthers(this)
            }
        }
    }

    /** Switches, agreements, budgets, and so on have changed: review them again. Adjust the serial coroutine upward. */
    fun poke() {
        if (host != null) evaluate() else publish(if (on()) TriageStatus.Paused else TriageStatus.Off)
    }

    /**
     * Apps you no longer accept (disabled in "App Access"): Cancel the batch that is currently being released (as usual, pending decision; The record is then removed from the inbox and no longer sent),
     * Watch it again. To upgrade the serial coroutine, after removing records from the inbox.
     */
    fun dropApps(keep: (String) -> Boolean) {
        val pkg = planner.inFlightApp ?: return
        if (keep(pkg)) return
        stopRequest()
        poke()
    }

    /** "If the judgment fails, try again": Each tap only counts as one more attempt. Adjust the serial coroutine upward. */
    fun retryFailed() {
        planner.retryFailed(clock())
        // Users are waiting for results: those that can't connect and are stuck won't stop and will try again immediately
        reachableAgain()
        poke()
    }

    /** The user changed the budget: no longer recognizes the time the request was rejected today, and recalculates according to the ledger. */
    fun budgetChanged() {
        planner.clearBudgetLatch()
        poke()
    }

    /** When active ability is turned off: the result is cleared together (along with the inbox). */
    fun clear() {
        stopRequest()
        timer?.cancel()
        timer = null
        planner.clear()
        publish(if (on()) TriageStatus.Paused else TriageStatus.Off)
    }

    /**
     * Take a look at what to do now. External items used (model configuration, usage ledger) throw exceptions but cannot defeat the guard (it is part of the same task as the lock screen guardian):
     * Write down the categories and treat it as if you are doing nothing this time.
     */
    private fun evaluate() {
        try {
            evaluateOrThrow()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log("triage evaluate failed: ${e.javaClass.simpleName}")
            // Opened a batch but requested but not sent: count this batch as a failure, so you don't get stuck at "Sending in progress"
            if (inFlight == null && planner.inFlightNow) planner.fail(clock())
            // Requests already being sent are not active: reading the configuration error does not mean it should stop (if stopped, it has already calculated the money and will have to send again later). But this time, no new updates will be released.
            // But it only stays on when the screen is truly unlocked: if the lock screen status cannot be read or locked, it will stop as usual—locking the screen not sending messages is a hard rule
            val unlocked = try { !readLocked() } catch (e: CancellationException) { throw e } catch (e: Exception) { false }
            if (inFlight != null && unlocked) publish(TriageStatus.Sending) else stopAndPublish(TriageStatus.Idle)
        }
    }

    private fun evaluateOrThrow() {
        val scope = host ?: return
        timer?.cancel()
        timer = null
        val now = clock()
        planner.sync(inbox.state.value, now)
        if (!on()) return stopAndPublish(TriageStatus.Off)
        if (readLocked()) return stopAndPublish(TriageStatus.Locked)
        when (TriageGate.of(true, consent(), hooks.target())) {
            TriageGate.NoModel -> return stopAndPublish(TriageStatus.NoModel)
            TriageGate.NeedsConsent -> return stopAndPublish(TriageStatus.NeedsConsent)
            else -> {}
        }
        // Unable to connect to the model, stopped: check again at the right time (the clock has been dialed back, and the remaining ones longer than the longest level do not count; Changed service providers or models and no longer stopped)
        if (unreachable > 0 && unreachableTarget?.isFor(hooks.target()) != true) reachableAgain()
        val offlineFor = unreachableUntilMs - now
        if (unreachable > 0 && offlineFor > 0 && offlineFor <= TriagePlanner.BACKOFF_MS.last()) {
            timer = scope.launch {
                delay(offlineFor)
                timer = null
                evaluate()
            }
            return publish(TriageStatus.Unreachable)
        }
        when (val plan = planner.plan(unlocked = true, busy = hooks.busy.value, budgetLeft = budgetLeft(), nowMs = now)) {
            // Summary is being sent over: wait until it finishes (after it finishes, it will ask me to watch it again)
            is TriagePlan.Send -> if (slot.heldByOther(this)) publish(TriageStatus.Waiting) else send(scope, plan.packageName)
            is TriagePlan.WaitUntil -> {
                timer = scope.launch {
                    delay((plan.atMs - now).coerceAtLeast(0))
                    timer = null
                    evaluate()
                }
                publish(TriageStatus.Waiting)
            }
            is TriagePlan.Idle -> publish(when (plan.why) {
                TriagePlan.Why.Locked -> TriageStatus.Locked
                TriagePlan.Why.Nothing -> TriageStatus.Idle
                TriagePlan.Why.BudgetUsedUp -> budgetStatus()
                TriagePlan.Why.Busy -> TriageStatus.Busy
                TriagePlan.Why.InFlight -> TriageStatus.Sending
            })
        }
    }

    private fun send(scope: CoroutineScope, packageName: String) {
        val items = planner.begin(packageName)
        if (items.isEmpty()) return publish(TriageStatus.Idle)
        // Consent is given to this model: to the target used to build the model again, and to return again
        val consented = consent()
        // When building the model (to decrypt the key), if there is an error, count this batch as failure, leaving no judgment: otherwise, every time it comes up, another error occurs
        val built = try {
            hooks.model(ProactiveCall.Triage)
        } catch (e: Exception) {
            planner.fail(clock())
            log("triage model unavailable: ${e.javaClass.simpleName}")
            return publish(TriageStatus.Idle)
        }
        if (built == null || consented == null) {
            planner.abort()
            return publish(TriageStatus.NoModel)
        }
        // After checking at the entrance, the configuration may have changed: if the model is built using something not approved before, it won't be posted (still pending judgment, waiting for user confirmation).
        if (!consented.covers(built.target)) {
            planner.abort()
            log("triage not sent: target is not the consented one")
            return publish(TriageStatus.NeedsConsent)
        }
        val model = built.model
        val lang = language()
        publish(TriageStatus.Sending)
        // Note the assignment before starting: compare the request body with inFlight
        val job = scope.launch(start = CoroutineStart.LAZY) {
            // Throwing it out here will bring down the entire guard (lock screen and summary included): any accidents during reply reading only count as failures for this group
            val result = try {
                NoticeTriage(model, lang).triage(items)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                log("triage request failed: ${e.javaClass.simpleName}")
                TriageResult.Failed()
            }
            // It's no longer the one being posted (canceled, but the model has returned; A new batch may already be being issued): Nothing is being moved
            if (inFlight !== coroutineContext.job) return@launch
            inFlight = null
            slot.release(this@TriageRunner)
            // The same applies to results: if something goes wrong, just treat it as a failure
            try {
                val now = clock()
                planner.sync(inbox.state.value, now)
                val stillConsented = runCatching { on() && consent() == consented && consented.covers(hooks.target()) }.getOrDefault(false)
                if (!stillConsented) {
                    planner.abort()
                    log("triage result dropped: consent or switch changed")
                } else when (result) {
                    is TriageResult.Judged -> {
                        planner.finish(result.verdicts, now)
                        reachableAgain()
                    }
                    is TriageResult.Failed -> {
                        // Not connected: Unrelated to this batch's content; this batch remains pending judgment. Other failures are recorded in this batch
                        if (result.unreachable) planner.abort() else planner.fail(now)
                        // If you don't connect or wait for timeout and no response: pause for a while and try again (see unreachable)
                        if (result.unreachable || result.unanswered) {
                            unreachable++
                            unreachableUntilMs = now + TriagePlanner.failureHoldMs(unreachable)
                            unreachableTarget = TriageConsent.of(built.target)
                        }
                    }
                    TriageResult.BudgetExhausted -> planner.budgetExhausted(now)
                }
                // For failure, specify which type (not connected / reply is hard to read), only these few words, no content
                val why = (result as? TriageResult.Failed)
                    ?.let { if (it.unreachable) " unreachable" else if (it.unanswered) " unanswered" else if (it.unreadable) " unreadable" else "" }.orEmpty()
                log("triage batch: ${result.javaClass.simpleName}$why, ${items.size} items")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                log("triage apply failed: ${e.javaClass.simpleName}")
                if (planner.inFlightNow) planner.fail(clock())
            }
            // First, check if you have anything left to post (determine first), then call for a summary of what you are waiting for
            evaluate()
            slot.wakeOthers(this@TriageRunner)
        }
        slot.take(this)
        inFlight = job
        job.start()
    }

    /** Determine whether that ([ProactiveBudget.TRIAGE_SHARE_PERCENT]%) still exists; The rest of the entire portion is reserved for other uses of proactive abilities. */
    private fun budgetLeft(): Boolean = triageExhausted() == null

    private fun triageExhausted(): ProactiveBudget.Limit? =
        ProactiveBudget.triageExhausted(hooks.tokensToday(), hooks.callsToday(), budgetLimit())

    /**
     * Which item did you stop for: first look at the judgment version; That portion still had but was refused upon request (remember that day, use up the whole portion for other purposes); check which item in the whole portion was used;
     * I can't tell (the ledger hasn't caught up yet) that it's counted by token.
     */
    private fun budgetStatus(): TriageStatus {
        val limit = triageExhausted()
            ?: ProactiveBudget.exhausted(hooks.tokensToday(), hooks.callsToday(), budgetLimit())
            ?: ProactiveBudget.Limit.Tokens
        return if (limit == ProactiveBudget.Limit.Calls) TriageStatus.CallsUsedUp else TriageStatus.TokensUsedUp
    }

    /** Cancel ongoing requests (lock screen, close, switch providers): which batch remains to be determined. */
    private fun stopRequest() {
        val job = inFlight ?: return
        inFlight = null
        job.cancel()
        planner.abort()
        log("triage request cancelled")
        slot.release(this)
        slot.wakeOthers(this)
    }

    private fun stopAndPublish(status: TriageStatus) {
        stopRequest()
        publish(status)
    }

    private fun publish(status: TriageStatus) {
        mutable.value = TriageState(status, planner.marks(), planner.counts())
    }
}
