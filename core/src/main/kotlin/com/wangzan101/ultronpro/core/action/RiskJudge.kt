package com.wangzan101.ultronpro.core.action

import com.wangzan101.ultronpro.core.safety.gate.IrrevAction
import com.wangzan101.ultronpro.core.safety.gate.Irreversible
import com.wangzan101.ultronpro.core.safety.gate.IrreversibleDetector
import com.wangzan101.ultronpro.core.screen.uistate.ScreenSnapshot
import com.wangzan101.ultronpro.core.screen.uistate.UiElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import com.wangzan101.ultronpro.core.tool.Verb

/**
 * One action is risky. [hit] is the result of an irreversible judgment (no judgment or miss is null); [screen] is the screen on which the judgment is based, and it is only read when needed.
 * After declaring risks in the tool, you can replace the implementation; decisions and approvals do not need to be changed.
 */
fun interface RiskJudge {
    fun assess(verb: Verb?, hit: Irreversible?, screen: () -> ScreenSnapshot?): Risk
}

/** Classification based on existing irreversible determination and screen reading signals; Whether you spend money depends on the action category and the amount payable on the screen, not by the app. */
object ClassifiedRisk : RiskJudge {
    /** Changed the actions of objects on the interface; Other write operations (back, swipe, open app, open URL) are just moving between interfaces. */
    private val CHANGE_VERBS = setOf(Verb.Tap, Verb.TypeText, Verb.ClearText, Verb.PressKey, Verb.Upload, Verb.Interact)

    /** This action changes things on the interface (not just moving between interfaces); Irreversible, outward actions are also performed by these actions. */
    fun changesState(verb: Verb?): Boolean = verb in CHANGE_VERBS

    override fun assess(verb: Verb?, hit: Irreversible?, screen: () -> ScreenSnapshot?): Risk {
        val level = when (hit?.action) {
            null -> if (verb in CHANGE_VERBS) ActionRisk.Change else ActionRisk.Read
            IrrevAction.send, IrrevAction.submit -> ActionRisk.External
            IrrevAction.pay, IrrevAction.order, IrrevAction.delete -> ActionRisk.Irreversible
            IrrevAction.other -> ActionRisk.Unknown
        }
        if (hit == null) return Risk(level)
        // Only those who truly put in the money count as payment: payments (payments, transfers, top-ups, red envelopes) and order placements (placing orders, submitting orders, closing bills) always count;
        // If it's hard to see, confirm that the payable amount (total, payment panel) must appear on this screen to count; Send and submit (including free appointment registration, order cancellation, and refund),
        // Deleting (including removing items from the cart) never costs money, so it doesn't count.
        val payment = when (hit.action) {
            IrrevAction.pay, IrrevAction.order -> true
            IrrevAction.send, IrrevAction.submit, IrrevAction.delete -> false
            IrrevAction.other -> screen()?.let(IrreversibleDetector::hasPayableAmount) == true
        }
        return Risk(level, payment)
    }

    /** Which element does the action land on: find the numbered element by number, type in the input box with focus, and click the coordinates to select the smallest element containing that point. */
    fun target(verb: Verb?, args: JsonObject, s: ScreenSnapshot): UiElement? {
        fun str(k: String) = (args[k] as? JsonPrimitive)?.contentOrNull
        str("ref")?.let { ref -> return s.elements.firstOrNull { it.ref == ref } }
        if (verb == Verb.TypeText || verb == Verb.ClearText) return s.elements.firstOrNull { it.focused && it.editable }
        val x = str("x")?.toDoubleOrNull() ?: return null
        val y = str("y")?.toDoubleOrNull() ?: return null
        return s.elements.filter { e -> e.bounds.size == 4 && x >= e.bounds[0] && x <= e.bounds[2] && y >= e.bounds[1] && y <= e.bounds[3] }
            .minByOrNull { (it.bounds[2] - it.bounds[0]).toLong() * (it.bounds[3] - it.bounds[1]) }
    }
}
