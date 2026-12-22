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

/** The approval conclusion before an action is executed. */
sealed interface Decision {
    /** No judgment required, or release after judgment (including the user’s consent during payment). */
    data object Clear : Decision
    /** Released, but cannot find which element the point is on: leaving traces in the running record. */
    data class Traced(val detail: String) : Decision
    /** Unable to find which element the point is on, this source is not a blind spot. */
    data object Unresolved : Decision
    /**
     * This step requires the user ' s consent this time (the cost, or [ask] is not a free time is a non-screened step for the tool statement).
     * When [ask] is present, the caller can ask someone on the spot (see [FollowUp.approve]).
     */
    data class Required(val hit: Irreversible, val ask: ConfirmationRequest? = null) : Decision
    /** There is consent, but it does not correspond to this step; that consent has been invalidated. */
    data class Mismatch(val hit: Irreversible, val reason: String) : Decision
    /** It costs money, but this run cannot ask the user next to the phone, so it is rejected directly. */
    data class Denied(val hit: Irreversible) : Decision
    /** Acts on ULTRON-PRO itself, does not do anything. */
    data object OwnApp : Decision
}

/**
 * Irreversible determination, approval and consent verification. In the entire code base, there are only determinations calling [IrreversibleDetector] and [ConfirmationGate.permits]
 * (Guaranteed by testing), each source only states the difference in [OriginPolicy]; whether to ask or not is determined by [ApprovalPolicy.decide] (payment and tool declarations require dialing, reset and clear questions).
 */
class ConfirmDecision(
    private val tools: ToolDispatcher,
    private val confirmations: ConfirmationGate?,
    private val approvals: ApprovalSettings = ApprovalSettings.ASK,
    private val risks: RiskJudge = ClassifiedRisk,
    private val recorder: ActionRecorder? = null,
    private val provenance: RunProvenance = RunProvenance(),
    /** The start of work is autonomous execution (no confirmation level): no payment is asked, and interface target guessing does not block actions; in the middle, it is replaced by autonomous viewing [ApprovalSettings.autonomous]. */
    private val autonomous: Boolean = false,
    /** ULTRON-PRO ' s own package name: The writing on it is done without any of its effects (without giving itself permission, changing the settings). */
    private val selfPackage: String? = null,
) {
    /**
     * The step just judged is the website or App (see [OutwardPacing.siteOf]) where it is located when performing external actions (send, submit: determine hit, release),
     * The execution entrance is thus separated from the last external action; it is not null. The rhythm is recognized (by the screen in the hands of the model, without separate reading) when it is performed autonomously.
     */
    var outwardSite: String? = null
        private set

    /** The judgment is placed after lock screen waiting: press the screen judgment re-read at this moment. */
    suspend fun judge(tool: String, args: JsonObject, origin: Origin): Decision {
        outwardSite = null
        val policy = origin.policy
        val target = tools.gateTarget(tool)
        // Where this step is given from the side of the interface; the parameters were replaced by the coordinates and text that it registered for the @vN found in the visual chart
        val aim = tools.interfaces.actionTarget(tools.declared(tool), args)
        val checked = aim.args
        // Write operations that are performed on yourself will not be performed, and autonomous mode is no exception.
        if (ownApp(tool, args, aim.aimed)) return Decision.OwnApp
        val auto = autonomous || approvals.autonomous()
        tools.approvalRisk(tool, checked)?.let { declared ->
            // Autonomy mode only allows for low-risk actions; identified risks are subject to the same procedures
            if (auto && !declared.mandatory) return Decision.Clear
            return approve(tool, checked, origin, null, declared, null, null, null, requireMandatory = true) ?: Decision.Clear
        }
        if (confirmations == null && !policy.judgeWithoutGate) return Decision.Clear
        val verb = tools.verb(tool)
        val typing = if (verb == Verb.TypeText) (args["text"] as? JsonPrimitive)?.contentOrNull else null
        // No reversible moves (general changes, inter-interface moves) free of charge, no questions asked
        if (!IrreversibleDetector.needsCheck(target, args)) return Decision.Clear
        val snap = aim.aimed
        val fresh = aim.now()
        if (ownApp(tool, args, fresh)) return Decision.OwnApp
        // Read the confirmed text (@vN only): The consent to pay (self-painting interface) when there is no text on the screen is the basis of its nuanced object
        val seen = aim.seen
        val hit = IrreversibleDetector.classify(target, checked, snap, fresh)
        val risk = risks.assess(verb, hit) { fresh ?: snap }
        outwardSite = outward(hit, fresh ?: snap)
        // Autonomy mode also stops a step that must be confirmed (payment, dispatch, deletion, etc.); common clicks and interface changes are implemented on an automatic basis
        if (auto && !risk.mandatory) return Decision.Clear
        approve(tool, checked, origin, hit, risk, fresh ?: snap, typing, seen, requireMandatory = true)?.let { return it }
        if (hit != null || !IrreversibleDetector.unresolved(target, checked, snap, fresh)) return Decision.Clear
        return if (policy.refuseUnresolved) Decision.Unresolved else Decision.Traced(unresolvedDetail(args, aim.readAgeMs, fresh != null))
    }

    /** The hit is the website or app on this screen when sending or submitting. */
    private fun outward(hit: Irreversible?, screen: ScreenSnapshot?): String? =
        if (hit?.action == IrrevAction.send || hit?.action == IrrevAction.submit) OutwardPacing.siteOf(screen?.packageName, screen?.web != null) else null

    /** The writing operation is performed on ULTRON-PRO itself: ULTRON-PRO is on the screen, or ULTRON-PRO (including its application details page) is to be opened. */
    private fun ownApp(tool: String, args: JsonObject, screen: ScreenSnapshot?): Boolean {
        val self = selfPackage ?: return false
        if (!tools.writesScreen(tool)) return false
        if (screen?.packageName == self) return true
        return listOf("package", "uri").any { k -> (args[k] as? JsonPrimitive)?.contentOrNull?.let { self in it } == true }
    }

    /** Judge by source; check the user’s one-time consent when spending money. Leave the behavior null. */
    private fun approve(
        tool: String, checked: JsonObject, origin: Origin, hit: Irreversible?, risk: Risk, screen: ScreenSnapshot?,
        typing: String?, seen: String?, requireMandatory: Boolean = false,
    ): Decision? {
        val policy = origin.policy
        // Unreversible (risk of instrument declaration): declaration is recorded as a declaration, otherwise the element that falls by action is recorded as "other "
        val asked = hit ?: risk.ask?.let { Irreversible(it.action, it.content) } ?: Irreversible(IrrevAction.other,
            screen?.let { ClassifiedRisk.target(tools.verb(tool), checked, it) }?.name?.trim()?.takeIf { it.isNotEmpty() } ?: tool)
        // Recording of external, expensive and undisclosed; changes on interface not recorded
        fun audit(decision: String) {
            if (decision != "allowed" || risk.level.outward || risk.payment) recorder?.approval(origin, tool, asked, risk, decision)
        }
        when (ApprovalPolicy.decide(risk, provenance, requireMandatory)) {
            Approval.Allow -> return null.also { audit("allowed") }
            Approval.Deny -> return Decision.Denied(asked).also { audit("denied") }
            Approval.Ask -> Unit
        }
        // Tool risks that are not on the screen (sending text messages, root, timing, etc.) Click one step to ask yourself: only the safe parameter summary is shown to the user.
        val ask = risk.ask ?: if (risk.mandatory && screen == null) {
            ConfirmationRequest(asked.action, asked.matched, summary(tool, checked), null, "ultronpro:$tool")
        } else null
        val required = Decision.Required(asked, ask)
        val gate = confirmations?.takeIf { policy.usesGrant } ?: return required.also { audit("required") }
        // The user selected the category "Same as permitted" (only Risk.taskWide is possible): no more questions
        if (risk.taskWide && risk.ask?.let(gate::allowsForTask) == true) return null.also { audit("allowed") }
        val permit = if (ask != null && screen == null) gate.permitsExactly(ask, origin.step) else gate.permits(asked, screen, origin.step, typing, listOfNotNull(seen))
        return when (val p = permit) {
            Permit.Allowed -> null.also { audit("allowed") }
            Permit.NoGrant -> required.also { audit("required") }
            is Permit.Mismatch -> Decision.Mismatch(asked, p.reason).also { audit("mismatch") }
        }
    }

    /** One-step summary on the approval card: only take the object class field, do not display the entire parameter as it is. */
    private fun summary(tool: String, args: JsonObject): String {
        val keys = listOf("kind", "op", "target", "to", "number", "host", "package", "id", "command", "goal", "text")
        val parts = keys.mapNotNull { k -> (args[k] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() } }
        return (listOf(tool) + parts).joinToString(" ").take(300)
    }

    /** Traces: Which number was clicked, how long ago the screen reading was, or the coordinates of the point. */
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
         * Prediction of not reading the screen (used for division of labor between large and small models): Click on the last screen reading, this step may be irreversible, or you may not know what you clicked (you can see it from the picture, but the element cannot be found);
         * This step is done by the main model.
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
