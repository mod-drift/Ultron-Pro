package com.wangzan101.ultronpro.core.action

import com.wangzan101.ultronpro.core.tool.StepTimer
import com.wangzan101.ultronpro.core.run.record.StepTiming
import com.wangzan101.ultronpro.core.tool.Risk
import com.wangzan101.ultronpro.core.safety.gate.ConfirmationGate
import com.wangzan101.ultronpro.core.safety.gate.Irreversible
import com.wangzan101.ultronpro.core.safety.gate.TargetAppRestoreFailed
import com.wangzan101.ultronpro.core.safety.guard.GuardVerdict
import com.wangzan101.ultronpro.core.safety.guard.OperationGuards
import com.wangzan101.ultronpro.core.safety.guard.PAGE_READ_VERBS
import com.wangzan101.ultronpro.core.safety.guard.GuardCode
import com.wangzan101.ultronpro.core.safety.guard.GuardScope
import com.wangzan101.ultronpro.core.safety.guard.elementsHash
import com.wangzan101.ultronpro.core.safety.guard.resultFingerprint
import com.wangzan101.ultronpro.core.model.Part
import com.wangzan101.ultronpro.core.run.record.Redactor
import com.wangzan101.ultronpro.core.run.record.RunEvent
import com.wangzan101.ultronpro.core.learn.replay.Anchors
import com.wangzan101.ultronpro.core.learn.replay.effectiveWrite
import com.wangzan101.ultronpro.core.screen.uistate.Described
import com.wangzan101.ultronpro.core.screen.uistate.ScreenSnapshot
import com.wangzan101.ultronpro.core.screen.uistate.interfaces
import com.wangzan101.ultronpro.core.tool.ActionPass
import com.wangzan101.ultronpro.core.tool.ToolDispatcher
import com.wangzan101.ultronpro.core.tool.ToolExecution
import com.wangzan101.ultronpro.core.tool.Verb
import com.wangzan101.ultronpro.core.tool.parseArgs
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import com.wangzan101.ultronpro.core.tool.SubActions
import com.wangzan101.ultronpro.core.safety.guard.OffScreenGuard
import com.wangzan101.ultronpro.core.run.RunProvenance
import com.wangzan101.ultronpro.core.run.SKIPPED_FOR_NEW_MESSAGE
import com.wangzan101.ultronpro.core.run.waitOrSteer
import com.wangzan101.ultronpro.core.tool.failCode
import com.wangzan101.ultronpro.core.capability.Paced

/**
 * The only execution entry for all actions that change the external world: [ToolDispatcher.execute] requires an [ActionPass], which is only available here.
 * Each source is in the same order: operation guard → lock screen/taken level (write operation) → irreversible determination and consent check (screen at the moment after pressing the level) →
 * Execution → Guard verification (failed fuse, screen change, reread) → running record. Intentional differences between origins are only written in [OriginPolicy].
 */
class ActionExecutor(
    private val tools: ToolDispatcher,
    private val guards: OperationGuards,
    confirmations: ConfirmationGate?,
    private val gate: suspend () -> Unit,
    val recorder: ActionRecorder,
    /** The guard of the tool that does not move the screen; no null. */
    private val offScreen: OffScreenGuard? = null,
    approvals: ApprovalSettings = ApprovalSettings.ASK,
    provenance: RunProvenance = RunProvenance(),
    selfPackage: String? = null,
    autonomous: Boolean = false,
    /** The interval between two consecutive external actions (send, submit) on the same website or App (see [OutwardPacing]); the default is not equal. */
    private val pacing: OutwardPacing = OutwardPacing.Off,
    private val onScreenAction: ((Verb?, JsonObject, ToolExecution) -> Unit)? = null,
) {
    private val decision = ConfirmDecision(tools, confirmations, approvals, recorder = recorder, provenance = provenance, selfPackage = selfPackage, autonomous = autonomous)
    private val pass = ActionPass()

    /** Equipped with a confirmation level (payment can be made after the user agrees). */
    val confirms: Boolean = confirmations != null

    /** The conclusion that the guard of the tool that does not move the screen has stopped; if it has not stopped, it is null. */
    val offScreenStop: GuardVerdict? get() = offScreen?.stop

    suspend fun run(call: Part.ToolCall, origin: Origin, followUp: FollowUp = FollowUp.NONE): ActionOutcome =
        run(call, origin, followUp, reads = null)

    /** [reads]: The range of reads counted individually in one call of the page script (when the source requires isolation); actions there are still counted according to tasks. */
    private suspend fun run(call: Part.ToolCall, origin: Origin, followUp: FollowUp, reads: GuardScope?): ActionOutcome {
        val control = tools.manualControl ?: return runAutomatic(call, origin, followUp, reads)
        return try { control.plan(tools) { runAutomatic(call, origin, followUp, reads) } }
        catch (e: com.wangzan101.ultronpro.core.run.ManualControl.Interrupted) {
            val content = buildJsonObject {
                put("ok", false); put("error", com.wangzan101.ultronpro.core.run.ManualControl.CHANGED)
                put("message", e.message); put("executed", false)
            }
            if (origin.policy.recordsRefusal) followUp.refused(content)
            recorder.result(origin.step, call.name, tools.verb(call.name), content, content, null, null, 0, origin.policy.source, call.id)
            ActionOutcome.Refused(com.wangzan101.ultronpro.core.run.ManualControl.CHANGED, content, emptyList())
        }
    }

    private suspend fun runAutomatic(call: Part.ToolCall, origin: Origin, followUp: FollowUp, reads: GuardScope?): ActionOutcome {
        val args = parseArgs(call.argsJson)
        //Tools that do not move the screen (sandbox type): do not enter the screen guard, and are managed by their respective guards.
        val offScreen = tools.offScreen(call.name)
        val verb = tools.verb(call.name)
        // The numbering of the other screen: the one that is not written, the one that is not recorded, the one that is used, the one that is given to the distributor is the one that should be used
        if (tools.misaimed(call.name, args) != null) {
            return ran(Step(call, args, origin, emptyList(), writing = false, offScreen, verb, null, followUp, reads))
        }
        // Subsequent levels and judgments will be based on the screen called this time (until the end of this call)
        tools.aim(call.name, args)
        try {
            return aimed(call, origin, followUp, reads, args, offScreen, verb)
        } catch (e: com.wangzan101.ultronpro.core.device.access.AppAccessDenied) {
            val content = buildJsonObject {
                put("ok", false); put("error", e.code); put("message", e.message); put("retryable", false)
                e.packageName?.let { put("package", it) }
            }
            // One step: as a result of this tool call, send it to the model to change course or to describe to the user; batch and scripts are processed by Refused itself
            if (origin.policy.recordsRefusal) followUp.refused(content)
            recorder.result(origin.step, call.name, verb, content, content, null, null, 0, origin.policy.source, call.id)
            return ActionOutcome.Refused(e.code, content, emptyList())
        } finally {
            // Success is recorded by the distributor; only this level is closed
            tools.release(false)
        }
    }

    private suspend fun aimed(
        given: Part.ToolCall, origin: Origin, followUp: FollowUp, reads: GuardScope?, givenArgs: JsonObject, offScreen: Boolean, verb: Verb?,
    ): ActionOutcome {
        // The target by description is changed to the number on the screen at the moment: the subsequent determination, approval, execution and numbering are identical; no or no one is found and is not the only one who does not
        var call = given
        var args = givenArgs
        var note: JsonObject? = null
        tools.interfaces.checkAppAccess(tools.declared(call.name))
        when (val d = tools.interfaces.described(tools.declared(call.name), args)) {
            is Described.Failed -> return ran(Step(call, args, origin, emptyList(), writing = false, offScreen, verb, null, followUp, reads, preset = d.result))
            is Described.Resolved -> { args = d.args; call = call.copy(argsJson = d.args.toString()); note = d.note }
            null -> Unit
        }
        val policy = origin.policy
        // No guard conclusion before execution (one repeat is not per se stagnant, see OperationGuards): guards have stopped to stop
        val before = emptyList<GuardVerdict>()
        if (guards.stop != null) return refuse("guard_stopped", origin, before)
        val writing = tools.writesScreen(call.name)
        if (writing && !policy.gatedByCaller) try {
            gate()
        } catch (_: com.wangzan101.ultronpro.core.safety.gate.ScreenRecoveryRequired) {
            // Lock screen while waiting: this step presses the screen in front of the lock screen and does not do it; lets the model reread the current screen to decide
            val notice = ToolExecution(buildJsonObject {
                put("ok", false); put("error", "screen_changed_during_lock"); put("executed", false)
                put("message", "The phone locked and was unlocked while the task was running. This pending action was not executed. Read the current screen and verify whether the previous action already completed before taking another action.")
            })
            return ran(Step(call, args, origin, before, writing = false, offScreen, verb, null, followUp, reads, preset = notice))
        } catch (e: TargetAppRestoreFailed) {
            val failure = ToolExecution(buildJsonObject {
                put("ok", false); put("error", TargetAppRestoreFailed.CODE); put("message", e.message)
                put("package", e.packageName); put("executed", false); put("recoverable", true); put("counts_as_failure", false)
            })
            return ran(Step(call, args, origin, before, writing = false, offScreen, verb, null, followUp, reads, preset = failure))
        }
        // Not executed without available consent, and without taking into account failed melting
        var d = decision.judge(call.name, args, origin)
        // Not on the screen, the tool declares the step to ask (dial, reset and clear): if the caller asks, ask the person on the spot, and if you agree, press Agree this time and judge again;
        // You can't ask anyone. You can't ask them
        val declared = if (d is Decision.Required || d is Decision.Denied) tools.approvalRisk(call.name, args) else null
        val ask = (d as? Decision.Required)?.ask
        if (ask != null) {
            val hit = Irreversible(ask.action, ask.content)
            val answer = followUp.approve(ask, declared?.taskWide ?: false)
                ?: return declined(call, args, origin, before, hit, ToolExecution(Refusals.unavailable()), followUp, "approval_unavailable")
            if (answer.content["ok"] != JsonPrimitive(true)) return declined(call, args, origin, before, hit, answer, followUp,
                if (answer.content["error"] == JsonPrimitive("approval_unavailable")) "approval_unavailable" else "confirmation_declined")
            d = decision.judge(call.name, args, origin)
        }
        when (d) {
            is Decision.Required -> return blocked(call, args, origin, before, d.hit, null, followUp)
            is Decision.Mismatch -> return blocked(call, args, origin, before, d.hit, d.reason, followUp)
            is Decision.Denied -> return approvalUnavailable(call, args, origin, before, d.hit, followUp)
            Decision.Unresolved -> return refuse("target_unresolved", origin, before)
            Decision.OwnApp -> return ownApp(call, args, origin, before, followUp)
            else -> Unit
        }
        // External action: the last time you were on the same website, App
        val site = decision.outwardSite
        val paced = site?.let { pacing.waitBefore(it, recorder.now()) }?.takeIf { it > 0 } ?: 0L
        // When the interval is over, the user inserts the sentence: let the model read the sentence. The interval starts with the last count, and the rest of the rest of the period is completed
        if (paced > 0 && waitOrSteer { delay(paced) } == null) {
            return ran(Step(call, args, origin, before, writing = false, offScreen, verb, null, followUp, reads, preset = failCode(SKIPPED_FOR_NEW_MESSAGE)))
        }
        // Change screen action: stop at the rhythm of the screen's ability (App in AppDwell) and stop here at one step, every step in a series;
        // Combining actions is not going to stop, and every step of the way is going to stop here. When the screen is up, the user in the stop does not say anything
        val screenPaced = writing && !offScreen && !tools.composite(call.name)
        val dwelt = if (screenPaced) tools.beforeWrite(call.name, outward = site != null) else Paced.NONE
        dwelt.stop?.let { stop ->
            return ran(Step(call, args, origin, before, writing = false, offScreen, verb, null, followUp, reads, preset = stop, pacedMs = paced + dwelt.waitMs))
        }
        if (writing) guards.noteAction()
        val step = Step(call, args, origin, before, writing, offScreen, verb, (d as? Decision.Traced)?.detail, followUp, reads, note = note,
            pacedMs = paced + dwelt.waitMs, idleScrolls = dwelt.idleScrolls, outward = site != null)
        // Once the action is done, it is done and recorded: scripts are timed out, mission cancelled, they can't be held in the middle, missing the record
        // The ability to tell the screen by acting externally (page page limit is only available for viewing, see PageDwell)
        site?.let(tools::outwardStart)
        var done = false
        try {
            val outcome = if (!policy.finishOnceStarted) ran(step) else {
                // Obtain the execution right in the cancelable area first, and then protect the script actions and records; it cannot wait for manual handover in NonCancellable.
                suspend fun finishAction() = withContext(NonCancellable) { ran(step) }
                tools.withScreenControl(call.name, successful = {
                    it is ActionOutcome.Ran && it.exec.content["ok"] != JsonPrimitive(false)
                }) { finishAction() }
            }
            if (screenPaced && outcome is ActionOutcome.Ran) tools.afterWrite(call.name, outcome.exec.content)
            if (site != null && outcome is ActionOutcome.Ran && outcome.exec.content["ok"] != JsonPrimitive(false)) {
                done = true
                pacing.noteDone(site, recorder.now())
            }
            return outcome
        } finally {
            site?.let { tools.outwardEnd(it, done) }
        }
    }

    private class Step(
        val call: Part.ToolCall, val args: JsonObject, val origin: Origin, val before: List<GuardVerdict>, val writing: Boolean,
        val offScreen: Boolean, val verb: Verb?, val traced: String?, val followUp: FollowUp, val reads: GuardScope?,
        /** The result without giving it to the tool (the target cannot be found according to the description). */
        val preset: ToolExecution? = null,
        /** Attached is a description of the result (who matched according to the description). */
        val note: JsonObject? = null,
        /** How long to wait for the interval of external actions and the rhythm of this screen before execution; the wait for this call is included. */
        val pacedMs: Long = 0,
        /** Roll a few times during the pause before execution; only enter the running record. */
        val idleScrolls: Int = 0,
        /** Irreversible judgment is recognized as an external action (send, submit); recorded in this activity. */
        val outward: Boolean = false,
    )

    private suspend fun ran(s: Step): ActionOutcome {
        val call = s.call
        val policy = s.origin.policy
        val n = s.origin.step
        // Every move in the page script comes back through here, and the same goes through the entire entrance; reading in the script is counted only in the same call
        val subVerdicts = mutableListOf<GuardVerdict>()
        val sub = if (tools.composite(call.name)) {
            val script = Origin.Script(n)
            val window = if (script.policy.isolatedReads) GuardScope(canStop = false) else null
            SubActions { c ->
                val o = run(c, script, FollowUp.NONE, window)
                subVerdicts += o.before
                if (o is ActionOutcome.Ran) subVerdicts += o.after
                o.execution()
            }
        } else null
        val started = recorder.now()
        // Re-stated action: Recording the location of the pre-implementation account, and then rereading it (with the screen on the screen) before the answer
        val changes = tools.declaredRisk(call.name) != Risk.Read && (s.offScreen || ClassifiedRisk.changesState(s.verb))
        val mark = tools.ledgerMark()
        // How long does it take to get the interface, type, screen, screen, screenshot, read, action itself? (ports go through; scripts are all in each step, no double counting)
        val timer = StepTimer()
        val raw = (s.preset ?: offScreen?.exhausted(call.name)?.let { ToolExecution(it) } ?: withContext(timer) { execute(s, sub) })
            .let { r -> s.note?.let { r.with(content = JsonObject(r.content + it)) } ?: r }
            .let { r -> if (s.pacedMs > 0) r.with(waitMs = r.waitMs + s.pacedMs) else r }
            .let { r -> if (s.idleScrolls > 0) r.with(record = JsonObject(r.record + ("idleScrolls" to JsonPrimitive(s.idleScrolls)))) else r }
        // I've been unable to report it, and I haven't said anything about the change of interface: I don't have to read it again before I answer
        val failed = raw.content["ok"] == JsonPrimitive(false) && raw.changed != true
        if (changes && s.preset == null && !failed) recorder.noteChange(mark)
        val durationMs = recorder.now() - started
        val resolved = s.followUp.resolve(raw) ?: return ActionOutcome.Cancelled(s.before)
        tools.interfaces.checkAppAccess(tools.declared(call.name), after = true)

        val after = subVerdicts.toMutableList()
        after += if (s.offScreen) offScreen?.result(call.name, s.args, resolved.content).orEmpty() else guards.result(call.name, resolved.content)
        // The actual effects of the action are recorded first (no effect, change of location), then the next image is not duplicated by fingerprints
        (resolved.content["effect"] as? JsonObject)?.takeIf { !s.offScreen }?.let { effect ->
            val kind = (effect["kind"] as? JsonPrimitive)?.content ?: return@let
            after += guards.effect(kind, (effect["treeBlind"] as? JsonPrimitive)?.booleanOrNull == true)
        }
        val elements = resolved.screenElements ?: resolved.content["elements"] as? JsonArray
        val beforeFrameProgress = guards.progressVersion
        elementsHash(elements)?.let { after += guards.frame("$n:${call.id}", it) }
        if (guards.progressVersion != beforeFrameProgress) after.removeAll { it.code == GuardCode.NoProgress }
        if (!s.offScreen) {
            if (s.verb in PAGE_READ_VERBS) {
                // Read what you haven't read since the last change (new screen, page change, scripts give new results) does not count as reread
                val fp = elementsHash(elements) ?: resultFingerprint(resolved.content)
                val beforeReadProgress = guards.progressVersion
                after += if (s.reads != null) guards.read(call.name, guards.firstSeen(fp, s.reads), s.reads, fp)
                else guards.read(call.name, guards.firstSeen(fp), fingerprint = fp)
                if (guards.progressVersion != beforeReadProgress) after.removeAll { it.code == GuardCode.NoProgress }
            } else if (s.writing && resolved.changed != false && resolved.content["ok"] == JsonPrimitive(true)) {
                guards.pageChanged()
            }
        }
        val (exec, content) = s.followUp.present(resolved, s.before + after)

        if (!s.offScreen) onScreenAction?.invoke(s.verb, s.args, exec)

        // Image: Models are stored in the order in which they are used by the caller; substep interface is not stored until changed; no return is available
        val picture = if (policy.frames == Frames.Caller && s.verb != Verb.ViewPastScreens && !s.offScreen) exec.image ?: exec.frame else null
        val shotId = when (policy.frames) {
            Frames.Caller -> picture?.let { recorder.nextShot() }
            Frames.WhenChanged -> (exec.image ?: exec.frame)?.takeIf { exec.changed != false }?.let(recorder::saveFrame)
            Frames.None -> null
        }
        recorder.result(n, call.name, s.verb, content, exec.record, exec.changed, shotId, durationMs, policy.source, call.id, exec.waitMs,
            timing = StepTiming(
                settleMs = timer.settleMs, typeMs = timer.typeMs, paceMs = exec.waitMs,
                readMs = timer.ms(StepTimer.Part.Read), shotMs = timer.ms(StepTimer.Part.Shot),
                ocrMs = timer.ms(StepTimer.Part.Ocr), gestureMs = timer.ms(StepTimer.Part.Gesture),
            ))
        if (recorder.savesScreens) exec.playback?.let { capture ->
            val beforeId = capture.before?.let(recorder::saveFrame)
            val afterId = capture.after?.let(recorder::saveFrame)
            recorder.event(RunEvent.TaskPlayback(recorder.now(), n, call.name, call.id, beforeId, afterId,
                capture.mark, exec.content["ok"] == JsonPrimitive(true), policy.source))
        }
        ActivityRecord.of(tools, call.name, s.args, exec, n, policy.source, call.id, recorder.now(), s.outward)?.let(recorder::event)
        if (policy.frames == Frames.WhenChanged && shotId != null) recorder.event(RunEvent.Media(recorder.now(), shotId, n, RunEvent.placeLabel(exec.place)))
        val seen = if (policy.routeTargets) routeTarget(call, s.verb, s.origin, exec) else null
        s.traced?.let { recorder.event(RunEvent.State(recorder.now(), "gate_unresolved", "${call.name} $it")) }
        return ActionOutcome.Ran(exec, s.before, after, content, durationMs, shotId.takeIf { picture != null }, picture, seen)
    }

    private suspend fun execute(s: Step, sub: SubActions?): ToolExecution {
        val call = if (s.offScreen && offScreen != null) offScreen.capTimeout(s.call, s.args) else s.call
        val cap = s.origin.policy.actionCapMs
        // Each single-step action has a total time limit (see [OriginPolicy.actionCapMs]); actions in containers are time-limited and no longer covered in the outer layer (see [AgentTool.boundedInside])
        if (tools.boundedInside(call.name)) return tools.execute(call, pass, s.origin.step, sub)
        return withTimeoutOrNull(cap) { tools.execute(call, pass, s.origin.step, sub) } ?: ToolExecution(buildJsonObject {
            put("ok", false); put("error", "action_timeout"); put("message", "the action did not finish within ${cap / 1000} s; read the screen before going on")
        })
    }

    /**
     * When playback is on, remember the target elements and the front and rear anchor points of the route (read one more screen after the action and return to it).
     * The target cannot be obtained, but the action takes effect: the route cannot be missing steps, mark incomplete, and the entire route will not be recorded.
     */
    private suspend fun routeTarget(call: Part.ToolCall, verb: Verb?, origin: Origin, exec: ToolExecution): ScreenSnapshot? {
        if (!tools.captureTargets || tools.index[call.name]?.routable != true) return null
        // Only if the port says "not a password box" explicitly
        val secret = (exec.content["secret"] as? JsonPrimitive)?.booleanOrNull != false
        val args = Redactor.args(verb, call.argsJson, secret)
        val effective = effectiveWrite(verb, exec.content)
        val source = origin.policy.source
        val none = Anchors(null, emptyList())
        val ui = tools.interfaces
        val captured = ui.lastActionTarget()
        if (captured == null) {
            if (effective) recorder.event(RunEvent.ActionTarget(recorder.now(), origin.step, call.name, args, null, none, none, true,
                callId = call.id, source = source, incomplete = true))
            return null
        }
        val seen = if (effective) ui.peek() else null
        val after = seen?.let(ui::anchorsAfter) ?: none
        recorder.event(RunEvent.ActionTarget(recorder.now(), origin.step, call.name, args, captured.first, captured.second, after, effective,
            callId = call.id, protected = ui.lastActionProtected(), source = source))
        return seen
    }

    /** Effect on ULTRON-PRO itself: Do not do it; the model will receive instructions as usual and record them in the running record. */
    private fun ownApp(call: Part.ToolCall, args: JsonObject, origin: Origin, before: List<GuardVerdict>, followUp: FollowUp): ActionOutcome {
        val content = Refusals.content(Refusals.OWN_APP, origin.policy.refusals, before, null, null)
        if (origin.policy.recordsRefusal) {
            followUp.refused(content)
            recorder.result(origin.step, call.name, tools.verb(call.name), content, tools.portRecord(call.name, args), null, null, 0, origin.policy.source, call.id)
        }
        return ActionOutcome.Refused(Refusals.OWN_APP, content, before)
    }

    private fun refuse(code: String, origin: Origin, before: List<GuardVerdict>) =
        ActionOutcome.Refused(code, Refusals.content(code, origin.policy.refusals, before, null, null), before)

    private fun approvalUnavailable(
        call: Part.ToolCall, args: JsonObject, origin: Origin, before: List<GuardVerdict>, hit: Irreversible, followUp: FollowUp,
    ): ActionOutcome {
        val code = "approval_unavailable"
        val content = Refusals.content(code, origin.policy.refusals, before, hit, null)
        if (origin.policy.recordsRefusal) {
            followUp.refused(content)
            recorder.result(origin.step, call.name, tools.verb(call.name), content, tools.portRecord(call.name, args), null, null, 0, origin.policy.source, call.id)
        }
        return ActionOutcome.Refused(code, content, before, hit)
    }

    /** The step to be asked is not agreed (the user does not agree, or no one can ask): [answer] This is the result. Record it as if you were stopped. */
    private fun declined(
        call: Part.ToolCall, args: JsonObject, origin: Origin, before: List<GuardVerdict>, hit: Irreversible, answer: ToolExecution, followUp: FollowUp,
        code: String,
    ): ActionOutcome {
        recorder.confirmation(hit, if (code == "confirmation_declined") "declined" else "denied")
        if (origin.policy.recordsRefusal) {
            followUp.refused(answer.content)
            recorder.result(origin.step, call.name, tools.verb(call.name), answer.content, tools.portRecord(call.name, args), null, null, 0, origin.policy.source, call.id)
        }
        return ActionOutcome.Refused(code, answer.content, before, hit)
    }

    private fun blocked(
        call: Part.ToolCall, args: JsonObject, origin: Origin, before: List<GuardVerdict>, hit: Irreversible, reason: String?, followUp: FollowUp,
    ): ActionOutcome {
        recorder.confirmation(hit, if (reason != null) "mismatch" else "required")
        val code = if (reason != null) "confirmation_mismatch" else "confirmation_required"
        val content = Refusals.content(code, origin.policy.refusals, before, hit, reason)
        if (origin.policy.recordsRefusal) {
            followUp.refused(content)
            recorder.result(origin.step, call.name, tools.verb(call.name), content, tools.portRecord(call.name, args), null, null, 0, origin.policy.source, call.id)
        }
        return ActionOutcome.Refused(code, content, before, hit)
    }
}
