package com.wangzan101.ultronpro.core.action

import com.wangzan101.ultronpro.core.safety.gate.ConfirmationGate
import com.wangzan101.ultronpro.core.safety.gate.ConfirmationRequest
import com.wangzan101.ultronpro.core.safety.gate.IrrevAction
import com.wangzan101.ultronpro.core.safety.gate.Irreversible
import com.wangzan101.ultronpro.core.safety.gate.IrreversibleDetector
import com.wangzan101.ultronpro.core.safety.gate.Permit
import com.wangzan101.ultronpro.core.screen.uistate.ScreenSnapshot
import com.wangzan101.ultronpro.core.screen.uistate.interfaces
import com.wangzan101.ultronpro.core.tool.ToolDispatcher
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import com.wangzan101.ultronpro.core.tool.Verb
import com.wangzan101.ultronpro.core.run.RunProvenance

/** Approval conclusion before executing a single action. */
sealed interface Decision {
    /** No judgment required, or approval approved (including the user's consent at the time of payment). */
    data object Clear : Decision
    /** Permission to proceed, but no point on which element it is located: traces left in the runtime. */
    data class Traced(val detail: String) : Decision
    /** If you can't find which element the point is, this source is not a blind spot. */
    data object Unresolved : Decision
    /**
     * This step requires the user's consent at this time (spending money, or [ask] is not empty when the tool declares the question is not on the screen), and it is not available.
     * Only when there is [ask] can you ask people on the spot (see [FollowUp.approve]).
     */
    data class Required(val hit: Irreversible, val ask: ConfirmationRequest? = null) : Decision
    /** There is agreement, but it does not align with this step; That consent has been annulled. */
    data class Mismatch(val hit: Irreversible, val reason: String) : Decision
    /** They had to pay money, but this time they could not ask the user next to their phone and directly refused. */
    data class Denied(val hit: Irreversible) : Decision
    /** It acts on ULTRON-PRO itself, but does not do it. */
    data object OwnApp : Decision
}

/**
 * Irreversible determination, approval, and consent verification. In the entire codebase, only here are the decisions that call [IrreversibleDetector] and [ConfirmationGate.permits]
 * (Tested and maintained), each source only states the differences in [OriginPolicy]; Ask or not is determined by [ApprovalPolicy.decide] (payment and tool declarations for dialing, reset, and clearing questions).
 */
class ConfirmDecision(
    private val tools: ToolDispatcher,
    private val confirmations: ConfirmationGate?,
    private val approvals: ApprovalSettings = ApprovalSettings.ASK,
    private val risks: RiskJudge = ClassifiedRisk,
    private val recorder: ActionRecorder? = null,
    private val provenance: RunProvenance = RunProvenance(),
    /** Starting work is autonomously executed (no confirmation checkpoint): payment is not asked, and interface target guessing does not block actions; Switched to self-viewing midway [ApprovalSettings.autonomous]. */
    private val autonomous: Boolean = false,
    /** ULTRON-PRO's own package name: do not perform any write operations on it (do not click to approve or change settings yourself). */
    private val selfPackage: String? = null,
) {
    /**
     * The newly identified step is the website or app it is located on when the external action (sending, submitting: actions to be taken after determining hit and release) (see [OutwardPacing.siteOf]),
     * The execution entry point is thus separated from the previous external action; Not null. During autonomous execution, it also recognizes (judges by the screen in the model's hand, without reading another screen), so the rhythm does not break because of this.
     */
    var outwardSite: String? = null
        private set

    /** Decision placed after locking the screen to wait: reread the screen judgment at this moment. */
    suspend fun judge(tool: String, args: JsonObject, origin: Origin): Decision {
        outwardSite = null
        if (autonomous || approvals.autonomous()) {
            val target = tools.gateTarget(tool)
            if (IrreversibleDetector.needsCheck(target, args)) {
                val aim = tools.interfaces.actionTarget(tools.declared(tool), args)
                outwardSite = outward(IrreversibleDetector.classify(target, aim.args, aim.aimed), aim.aimed)
            }
            return Decision.Clear
        }
        val policy = origin.policy
        val target = tools.gateTarget(tool)
        // Where this step falls is determined by the interface side; When you click the @vN found in the image, the parameter has been changed to the coordinates it registered and the text you are looking for
        val aim = tools.interfaces.actionTarget(tools.declared(tool), args)
        val checked = aim.args
        if (ownApp(tool, args, aim.aimed)) return Decision.OwnApp
        tools.approvalRisk(tool, checked)?.let { declared ->
            return approve(tool, checked, origin, null, declared, null, null, null) ?: Decision.Clear
        }
        if (confirmations == null && !policy.judgeWithoutGate) return Decision.Clear
        val verb = tools.verb(tool)
        val typing = if (verb == Verb.TypeText) (args["text"] as? JsonPrimitive)?.contentOrNull else null
        // Actions without the word 'irreversible' (general changes or switching between interfaces) cost nothing, no need to ask
        if (!IrreversibleDetector.needsCheck(target, args)) return Decision.Clear
        val snap = aim.aimed
        val fresh = aim.now()
        if (ownApp(tool, args, fresh)) return Decision.OwnApp
        // Re-check and confirm the text (only @vN available): When there is no text on the screen (self-drawn interface), pay consent to verify the object
        val seen = aim.seen
        val hit = IrreversibleDetector.classify(target, checked, snap, fresh)
        val risk = risks.assess(verb, hit) { fresh ?: snap }
        outwardSite = outward(hit, fresh ?: snap)
        approve(tool, checked, origin, hit, risk, fresh ?: snap, typing, seen)?.let { return it }
        if (hit != null || !IrreversibleDetector.unresolved(target, checked, snap, fresh)) return Decision.Clear
        return if (policy.refuseUnresolved) Decision.Unresolved else Decision.Traced(unresolvedDetail(args, aim.readAgeMs, fresh != null))
    }

    /** The hit is the website or app on the screen at the time of sending or submitting. */
    private fun outward(hit: Irreversible?, screen: ScreenSnapshot?): String? =
        if (hit?.action == IrrevAction.send || hit?.action == IrrevAction.submit) OutwardPacing.siteOf(screen?.packageName, screen?.web != null) else null

    /** Write operations apply to ULTRON-PRO itself: ULTRON-PRO is on the screen, or you want to open ULTRON-PRO (including its application detail page). */
    private fun ownApp(tool: String, args: JsonObject, screen: ScreenSnapshot?): Boolean {
        val self = selfPackage ?: return false
        if (!tools.writesScreen(tool)) return false
        if (screen?.packageName == self) return true
        return listOf("package", "uri").any { k -> (args[k] as? JsonPrimitive)?.contentOrNull?.let { self in it } == true }
    }

    /** Judged by source; Verify the user's one-time consent before spending money. Release is null. */
    private fun approve(
        tool: String, checked: JsonObject, origin: Origin, hit: Irreversible?, risk: Risk, screen: ScreenSnapshot?,
        typing: String?, seen: String?,
    ): Decision? {
        val policy = origin.policy
        // No hit and irreversible judgment (risk declared by the tool itself): If there is a declaration, record it as a declaration; otherwise, record it as "Other" depending on the element that the action lands.
        val asked = hit ?: risk.ask?.let { Irreversible(it.action, it.content) } ?: Irreversible(IrrevAction.other,
            screen?.let { ClassifiedRisk.target(tools.verb(tool), checked, it) }?.name?.trim()?.takeIf { it.isNotEmpty() } ?: tool)
        // Record externally, expenses, and uncleared passages; Changes to the interface are not recorded
        fun audit(decision: String) {
            if (decision != "allowed" || risk.level.outward || risk.payment) recorder?.approval(origin, tool, asked, risk, decision)
        }
        when (ApprovalPolicy.decide(risk, provenance)) {
            Approval.Allow -> return null.also { audit("allowed") }
            Approval.Deny -> return Decision.Denied(asked).also { audit("denied") }
            Approval.Ask -> Unit
        }
        val required = Decision.Required(asked, risk.ask)
        val gate = confirmations?.takeIf { policy.usesGrant } ?: return required.also { audit("required") }
        // The user has selected the "All Similar Types" category in this task (only Risk.taskWide is possible): No further question
        if (risk.taskWide && risk.ask?.let(gate::allowsForTask) == true) return null.also { audit("allowed") }
        val permit = risk.ask?.let { gate.permitsExactly(it, origin.step) } ?: gate.permits(asked, screen, origin.step, typing, listOfNotNull(seen))
        return when (val p = permit) {
            Permit.Allowed -> null.also { audit("allowed") }
            Permit.NoGrant -> required.also { audit("required") }
            is Permit.Mismatch -> Decision.Mismatch(asked, p.reason).also { audit("mismatch") }
        }
    }

    /** Trace: Which serial number was clicked, how long ago was the screen reading, or the coordinates of the tap. */
    private fun unresolvedDetail(args: JsonObject, readAgeMs: Long?, freshRead: Boolean): String {
        fun arg(k: String) = args[k]?.let { (it as? JsonPrimitive)?.contentOrNull ?: it.toString() }
        val ref = arg("ref")
        return if (ref != null) {
            val sid = arg("snapshotId")
            "ref=$ref snapshotId=$sid age=${readAgeMs?.let { "${it}ms" } ?: "unknown"}"
        } else "x=${arg("x")},y=${arg("y")} freshRead=$freshRead"
    }

    companion object {
        /**
         * Prediction of not reading the screen (for dividing tasks between large and small models): following the previous screen read, this step may be irreversible, or you may not know what you clicked (found by looking at the image, unable to find the element);
         * This step is handed over to the main model.
         */
        fun mayBeIrreversible(tools: ToolDispatcher, tool: String, args: JsonObject): Boolean {
            val target = tools.gateTarget(tool)
            if (!IrreversibleDetector.needsCheck(target, args)) return false
            val aim = tools.interfaces.actionTarget(tools.declared(tool), args)
            val checked = aim.args
            val snap = aim.aimed
            return aim.bySight || IrreversibleDetector.classify(target, checked, snap) != null ||
                IrreversibleDetector.unresolved(target, checked, snap)
        }
    }
}
