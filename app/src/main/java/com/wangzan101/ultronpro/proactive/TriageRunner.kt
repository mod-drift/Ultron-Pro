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
 * Everything that is used in the judgment and elsewhere in the App is given by UltronProApp through lambda: nothing is touched when the judgment is turned off (service provider configuration, usage ledger).
 * [target] is the service provider and model that will be used now (no model is built, the interface and door are checked); [model] builds the model, together with the target used to build it
 * (The same reading configuration, which was checked against it before sending the request); [busy] is "on a mission running".
 */
class TriageHooks(
    val target: () -> TriageTarget?,
    /** Build the model. The parameter is what kind of request to send this time (the upper limit of the reply is determined according to it). */
    val model: (ProactiveCall) -> TargetedModel?,
    val tokensToday: () -> Long,
    val callsToday: () -> Long,
    val usageVersion: () -> StateFlow<Long>,
    val busy: StateFlow<Boolean>,
)

enum class TriageStatus {
    Off,
    /** The judgment is on, but the active ability is not guarding: do nothing. */
    Paused,
    NoModel,
    NeedsConsent,
    /** If you cannot connect to the model (or there is no response until it times out), please wait for a while and try again; leave the ones to be determined. */
    Unreachable,
    Locked,
    /** There is a task running, wait for it to end. */
    Busy,
    /** Determine which Token has been used up today (or the request was rejected and counted as Token): continue tomorrow. */
    TokensUsedUp,
    /** Determine that the number of requests has been used up today: continue tomorrow. */
    CallsUsedUp,
    /** The ones that have yet to be judged are waiting for this app to collect a batch, or the notifications that have been judged have new content and are waiting for the cool down point. */
    Waiting,
    Sending,
    Idle,
}

/**
 * For the interface: the current status, the results of each item (press the notification button; the one that matches the sending time is the result this time, and the one older than the record is the result before cooling down), and several numbers.
 */
data class TriageState(
    val status: TriageStatus = TriageStatus.Off,
    val marks: Map<String, TriageMark> = emptyMap(),
    val counts: TriageCounts = TriageCounts(),
)

/**
 * Determined scheduling: Run on the [ProactiveRuntime] serial coroutine, and only live during the watch period ([watch]).
 *
 * Power saving: no polling. Only read it again ([evaluate]) when the inbox has changed, the lock screen status has changed, [TriageHooks.busy] has changed, external switches or budgets have been changed ([poke]);
 * Timing (cooling down point for notifications of approval, approval or failure) is only available when unlocked. It will be canceled as soon as it is locked. When it is locked, it will be viewed after unlocking. The request being sent while locked is also cancelled, and that batch is still to be judged (not counted as a failure), and will be sent again after unlocking.
 * Only one batch is sent at a time, and there is only one App for each batch. No automatic retry: The failed batch will be recorded as failed, and the period will be paused according to the number of consecutive failures. Updates during the pause period will not be sent.
 * The decision is to be taken after the suspension of the new content; without it, the user point "tried again" ([retryFailed]) will be sent again.
 * When the budget is used up (the request is rejected, or the account book has reached the upper limit), it will stop quietly for the day.
 * The results are only in memory ([TriagePlanner]); the log ([log]) only records the result category and number, not the notification text and reasons.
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
    /** and summarize the common request slot (one request at a time); not one request is for yourself. */
    private val slot: RequestSlot = RequestSlot(),
) {
    private val mutable = MutableStateFlow(TriageState())
    val state: StateFlow<TriageState> = mutable.asStateFlow()

    private var host: CoroutineScope? = null
    private var readLocked: () -> Boolean = { true }
    private var timer: Job? = null
    private var inFlight: Job? = null

    /**
     * When the model cannot be connected (the network is unreachable or the agent is unreachable), or when it is connected but there is no response until it times out, the whole thing will stop for a while, not just the few notifications in this batch: this has nothing to do with the content of the notification.
     * If you only cool down by session, each new session will be connected again (new sessions are not included in the cooldown). If there are too many sessions, the session will be reconnected and the number of requests will be wasted.
     * The longer the pause is, the longer it fails to connect several times in a row ([TriagePlanner.failureHoldMs]). They are all cleared if they are classified into a batch, the user clicks retry, changes the service provider or model, and restarts monitoring.
     * The batch that is not connected is still to be judged and is not considered a failure; the batch that times out is considered a failure (it may be a problem with this batch itself, it is not automatically resent, and the user can try again manually).
     */
    private var unreachable = 0
    private var unreachableUntilMs = 0L
    /** Which model of which company is used when stopping: it will not stop if it is changed. Recognize by provider id and model name (same as agreed), without looking at the display name or object comparison. */
    private var unreachableTarget: TriageConsent? = null

    private fun reachableAgain() {
        unreachable = 0
        unreachableUntilMs = 0L
        unreachableTarget = null
    }

    /** Test to see if the timing (batch gathering or cooling to point) is on. */
    internal val timerActive: Boolean get() = timer?.isActive == true
    internal val requestActive: Boolean get() = inFlight?.isActive == true

    /**
     * It keeps running during the watch; when it is canceled (the lock screen does not cancel it, the function is turned off, and the ULTRON-PRO is turned off to cancel it), the timing and request are cancelled, and the batch being sent is still pending.
     * [readLocked] reads the lock screen status from the system each time (also reads it before sending the request, not just the old value of [locked]).
     */
    suspend fun watch(locked: StateFlow<Boolean>, readLocked: () -> Boolean) {
        var mine: CoroutineScope? = null
        try {
            coroutineScope {
                mine = this
                // What was left behind by the last guard (its final turn may not have been yet) does not count: that batch is still to be judged
                timer?.cancel()
                timer = null
                inFlight?.cancel()
                inFlight = null
                slot.release(this@TriageRunner)
                planner.abort()
                // Restart guard ( switch off, turn on, return to the front desk): Last time, the guard stopped because it wasn't connected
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
            // When you stop and immediately start guarding again, the new one may have taken over: only take care of your own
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

    /** Switches, consents, budgets, etc. changed: look again. To be adjusted in the serial coroutine. */
    fun poke() {
        if (host != null) evaluate() else publish(if (on()) TriageStatus.Paused else TriageStatus.Off)
    }

    /**
     * The App that is no longer in collection (disabled in the "Application Access"): the one that is being sent is cancelled (as is the case; the records are then removed from the inbox and no more is sent)
     *Watch it again. To increase the serial coroutine, after removing the record from the inbox.
     */
    fun dropApps(keep: (String) -> Boolean) {
        val pkg = planner.inFlightApp ?: return
        if (keep(pkg)) return
        stopRequest()
        poke()
    }

    /** "Try again to fail: just once. You have to try again. */
    fun retryFailed() {
        planner.retryFailed(clock())
        // Users wait for the results: the ones that don't even stop, try again
        reachableAgain()
        poke()
    }

    /** The user has changed the budget: the request that was rejected today will no longer be recognized, and the budget will be recalculated according to the ledger. */
    fun budgetChanged() {
        planner.clearBudgetLatch()
        poke()
    }

    /** When the active ability is turned off: the results are cleared together (live and die together with the inbox). */
    fun clear() {
        stopRequest()
        timer?.cancel()
        timer = null
        planner.clear()
        publish(if (on()) TriageStatus.Paused else TriageStatus.Off)
    }

    /**
     * Take a look at what to do now. The external tools used (model configuration, usage ledger) cannot bring down the watcher even if they throw an exception (it is in the same job as the lock screen watcher):
     * Write down the category and treat it as if you are doing nothing this time.
     */
    private fun evaluate() {
        try {
            evaluateOrThrow()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log("triage evaluate failed: ${e.javaClass.simpleName}")
            // A batch of them has been opened and the request has not been sent: the failure is to keep it "in the process"
            if (inFlight == null && planner.inFlightNow) planner.fail(clock())
            // The request that has been made is still pending: reading the error in the configuration does not mean it should stop (it has already been calculated and has to be sent again). Only this time it is not new.
            // But only keep it when the screen is really not locked: the lock screen status cannot be read, or it is locked, or it is still stopped - it is a hard rule not to lock the screen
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
        // Not connected to the model, stopping: look at it at point (bells are dialed back, the rest is longer than the longest; the service provider or model is not stopped)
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
            // Summarize it's being sent: when it's finished, let's go over it again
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
        // The agreement was given to this model of the family: to the target for the model, and again when we return
        val consented = consent()
        // The model-building (to decrypt Key) error calculation failed without leaving it open: otherwise every one of them will make another error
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
        // The configuration may change after the door check: the model is not built on the agreed one, but not on the issue (business as usual, until confirmed by the user)
        if (!consented.covers(built.target)) {
            planner.abort()
            log("triage not sent: target is not the consented one")
            return publish(TriageStatus.NeedsConsent)
        }
        val model = built.model
        val lang = language()
        publish(TriageStatus.Sending)
        // Write down the job first and then start running: compare it with inFlight in the request body
        val job = scope.launch(start = CoroutineStart.LAZY) {
            // Throwing it here will bring down the guards: it's just a failure to read back
            val result = try {
                NoticeTriage(model, lang).triage(items)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                log("triage request failed: ${e.javaClass.simpleName}")
                TriageResult.Failed()
            }
            // It's not the one that's going to be working
            if (inFlight !== coroutineContext.job) return@launch
            inFlight = null
            slot.release(this@TriageRunner)
            // And it's the same when it comes to results: when an accident happens, it's when the batch fails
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
                        // Not linked: This batch is not related to the contents of this batch, as is the case. Other failures are recorded in this batch
                        if (result.unreachable) planner.abort() else planner.fail(now)
                        // Not even or until the clock goes off: the whole stop and try again (see unreachable)
                        if (result.unreachable || result.unanswered) {
                            unreachable++
                            unreachableUntilMs = now + TriagePlanner.failureHoldMs(unreachable)
                            unreachableTarget = TriageConsent.of(built.target)
                        }
                    }
                    TriageResult.BudgetExhausted -> planner.budgetExhausted(now)
                }
                // The words that failed were the one that was not read
                val why = (result as? TriageResult.Failed)
                    ?.let { if (it.unreachable) " unreachable" else if (it.unanswered) " unanswered" else if (it.unreadable) " unreadable" else "" }.orEmpty()
                log("triage batch: ${result.javaClass.simpleName}$why, ${items.size} items")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                log("triage apply failed: ${e.javaClass.simpleName}")
                if (planner.inFlightNow) planner.fail(clock())
            }
            // See if you have anything to send, then you'll have to wait for it
            evaluate()
            slot.wakeOthers(this@TriageRunner)
        }
        slot.take(this)
        inFlight = job
        job.start()
    }

    /** Determine whether the share ([ProactiveBudget.TRIAGE_SHARE_PERCENT]%) is still there; the rest of the entire share is reserved for other uses of the active ability. */
    private fun budgetLeft(): Boolean = triageExhausted() == null

    private fun triageExhausted(): ProactiveBudget.Limit? =
        ProactiveBudget.triageExhausted(hooks.tokensToday(), hooks.callsToday(), budgetLimit())

    /**
     *Which item is the reason for the stop? First, check which portion is used; which portion is still available but was rejected when requesting (remember that day, the entire portion was used for other purposes). Check which item of the entire portion has been used;
     * I can’t even tell (the ledger hasn’t kept up yet) that it is calculated by Token.
     */
    private fun budgetStatus(): TriageStatus {
        val limit = triageExhausted()
            ?: ProactiveBudget.exhausted(hooks.tokensToday(), hooks.callsToday(), budgetLimit())
            ?: ProactiveBudget.Limit.Tokens
        return if (limit == ProactiveBudget.Limit.Calls) TriageStatus.CallsUsedUp else TriageStatus.TokensUsedUp
    }

    /** Cancel the request being sent (lock screen, turn off, change service provider): that batch is still to be determined. */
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
