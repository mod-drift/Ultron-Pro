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
 * The risk of an action. [hit] is the result of irreversible judgment (no judgment or no hit is null); [screen] is the screen on which the judgment is based, which will be read only when used.
 * The tool can replace the implementation after declaring the risk itself, and the judgment and approval do not need to be changed.
 */
fun interface RiskJudge {
    fun assess(verb: Verb?, hit: Irreversible?, screen: () -> ScreenSnapshot?): Risk
}

/** Based on the existing irreversible judgment and screen reading signal classification; whether to spend money is judged by the action category and the amount payable on the screen, not by App. */
object ClassifiedRisk : RiskJudge {
    /** Change the actions of things on the interface; other writing operations (return, slide, open app, open URL) are just moving between interfaces. */
    private val CHANGE_VERBS = setOf(Verb.Tap, Verb.TypeText, Verb.ClearText, Verb.PressKey, Verb.Upload, Verb.Interact)

    /** This action will change things on the interface (not just moving between interfaces); irreversible and external actions are also made by these actions. */
    fun changesState(verb: Verb?): Boolean = verb in CHANGE_VERBS

    override fun assess(verb: Verb?, hit: Irreversible?, screen: () -> ScreenSnapshot?): Risk {
        val level = when (hit?.action) {
            null -> if (verb in CHANGE_VERBS) ActionRisk.Change else ActionRisk.Read
            IrrevAction.send, IrrevAction.submit -> ActionRisk.External
            IrrevAction.pay, IrrevAction.order, IrrevAction.delete -> ActionRisk.Irreversible
            IrrevAction.other -> ActionRisk.Unknown
        }
        if (hit == null) return Risk(level)
        // Payment is only made when the money is actually paid: payment categories (payments, transfers, capital, red bags) and sub-categories (orders, orders, closings) are always counted;
        // Unvisible confirmation requires the amount due (total, payment panel) on this screen; dispatch, submission (including free appointment registration, cancellation of orders, refunds),
        // The deletion (including the removal of one item from the shopping cart) was never expensive and did not count.
        val payment = when (hit.action) {
            IrrevAction.pay, IrrevAction.order -> true
            IrrevAction.send, IrrevAction.submit, IrrevAction.delete -> false
            IrrevAction.other -> screen()?.let(IrreversibleDetector::hasPayableAmount) == true
        }
        return Risk(level, payment)
    }

    /** Which element the action falls on: Find the numbered element by number, type in the focused input box, click on the coordinates to get the smallest element containing the point. */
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
