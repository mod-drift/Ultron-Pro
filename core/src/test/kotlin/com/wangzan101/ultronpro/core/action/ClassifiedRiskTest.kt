package com.wangzan101.ultronpro.core.action

import com.wangzan101.ultronpro.core.safety.gate.IrrevAction
import com.wangzan101.ultronpro.core.safety.gate.Irreversible
import com.wangzan101.ultronpro.core.screen.uistate.ScreenSnapshot
import com.wangzan101.ultronpro.core.screen.uistate.UiElement
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Test
import com.wangzan101.ultronpro.core.testing.verb

class ClassifiedRiskTest {
    private fun el(ref: String, role: String, name: String, b: List<Int>, editable: Boolean = false, secret: Boolean = false, focused: Boolean = false) =
        UiElement(ref, role, name, 0, 0, b, null, !editable, editable, false, focused = focused, secret = secret)
    private val screen = ScreenSnapshot("s1", "com.any", listOf(
        el("@e1", "Switch", "Privacy protection", listOf(0, 0, 999, 100)),
        el("@e2", "TextView", "Privacy policy", listOf(0, 100, 999, 200)),
        el("@e3", "Button", "Change Password", listOf(0, 200, 999, 300)),
        el("@e4", "EditText", "", listOf(0, 300, 999, 400), editable = true, secret = true, focused = true),
        el("@e5", "Button", "Uninstall", listOf(0, 400, 999, 500)),
        el("@e6", "Button", "Okay", listOf(0, 500, 999, 600)),
    ), 1080, 2400)
    private val shop = screen.copy(elements = screen.elements + el("@e7", "TextView", "Total ¥25", listOf(0, 600, 999, 700)))

    private fun assess(tool: String, hit: Irreversible? = null, on: ScreenSnapshot? = screen) = ClassifiedRisk.assess(verb(tool), hit) { on }

    @Test fun levelsFollowTheClassifier() {
        assertEquals(Risk(ActionRisk.Read), assess("phone_back"))
        assertEquals(Risk(ActionRisk.Read), assess("phone_scroll"))
        assertEquals(Risk(ActionRisk.Change), assess("phone_tap"))
        assertEquals(Risk(ActionRisk.External), assess("phone_tap", Irreversible(IrrevAction.send, "Send")))
        assertEquals(Risk(ActionRisk.External), assess("phone_tap", Irreversible(IrrevAction.submit, "Submit")))
        assertEquals(Risk(ActionRisk.Irreversible), assess("phone_tap", Irreversible(IrrevAction.delete, "Delete")))
        assertEquals(Risk(ActionRisk.Unknown), assess("phone_tap", Irreversible(IrrevAction.other, "Other")))
    }

    @Test fun onlySpendingMoneyIsPayment() {
        // Payment and placing an order means spending money
        assertEquals(Risk(ActionRisk.Irreversible, payment = true), assess("phone_tap", Irreversible(IrrevAction.pay, "Payments")))
        assertEquals(Risk(ActionRisk.Irreversible, payment = true), assess("phone_tap", Irreversible(IrrevAction.order, "Submission of orders")))
        // Invertable actions (deleted) when money is on screen; sent, submitted and released, no longer spent
        assertEquals(Risk(ActionRisk.External), assess("phone_tap", Irreversible(IrrevAction.submit, "Submit"), on = shop))
        // Account numbers, passwords, security settings, password frames, and things that can't be seen are not paid for
        for (tool in listOf("phone_tap", "phone_type_text")) assertEquals(false, assess(tool).payment)
        assertEquals(false, assess("phone_tap", Irreversible(IrrevAction.delete, "Write-off account number")).payment)
        assertEquals(false, assess("phone_tap", Irreversible(IrrevAction.send, "Send")).payment)
        // Amounts are not counted in input boxes (self-written); general changes that are irreversibly determined in impact do not depend on the amount
        val typed = screen.copy(elements = screen.elements + el("@e7", "EditText", "¥25", listOf(0, 600, 999, 700), editable = true))
        assertEquals(false, assess("phone_tap", Irreversible(IrrevAction.submit, "Submit"), on = typed).payment)
        assertEquals(Risk(ActionRisk.Change), assess("phone_tap", on = shop))
    }

    @Test fun arbitraryAmountsDoNotTurnOrdinaryActionsIntoPayments() {
        val salary = screen.copy(elements = screen.elements + listOf(
            el("@e7", "TextView", "150-200 / days", listOf(0, 600, 999, 660)),
            el("@e8", "Button", "Submit", listOf(0, 700, 999, 760)),
        ))
        // The amount is only page content, not the amount to be paid for this step; no transfer, connection or deletion to payment can be made between the sections
        assertEquals(Risk(ActionRisk.External), assess("phone_tap", Irreversible(IrrevAction.submit, "Submit"), on = salary))
        assertEquals(Risk(ActionRisk.External), assess("phone_tap", Irreversible(IrrevAction.submit, "Get in touch now"), on = salary))
        assertEquals(Risk(ActionRisk.Irreversible), assess("phone_tap", Irreversible(IrrevAction.delete, "Delete"), on = salary))
        // Submit release, no more value; aggregate, payment panel continues to upgrade deletion to payment; clear that the billing is not dependent on page amount
        assertEquals(false, assess("phone_tap", Irreversible(IrrevAction.submit, "Submit"), on = shop).payment)
        val unreadableTotal = screen.copy(elements = screen.elements + el("@e9", "TextView", "Total", listOf(0, 600, 999, 660)))
        assertEquals(false, assess("phone_tap", Irreversible(IrrevAction.submit, "Submit"), on = unreadableTotal).payment)
        val paySheet = salary.copy(elements = salary.elements + el("@e9", "TextView", "Payment modalities", listOf(0, 800, 999, 860)))
        assertEquals(false, assess("phone_tap", Irreversible(IrrevAction.submit, "Submit"), on = paySheet).payment)
        assertEquals(true, assess("phone_tap", Irreversible(IrrevAction.order, "Submission of orders"), on = salary).payment)
        assertEquals(true, assess("phone_tap", Irreversible(IrrevAction.pay, "Confirm transfer"), on = salary).payment)
    }

    @Test fun coordinateTapsUseTheSmallestElementThere() {
        assertEquals("Change Password", ClassifiedRisk.target(verb("phone_tap"), buildJsonObject { put("x", 500); put("y", 250) }, screen)?.name)
    }
}
