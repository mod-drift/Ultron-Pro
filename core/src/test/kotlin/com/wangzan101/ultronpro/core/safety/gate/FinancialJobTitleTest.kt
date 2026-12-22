package com.wangzan101.ultronpro.core.safety.gate

import com.wangzan101.ultronpro.core.safety.gate.GateTarget
import com.wangzan101.ultronpro.core.safety.gate.IrrevAction
import com.wangzan101.ultronpro.core.screen.uistate.ScreenSnapshot
import com.wangzan101.ultronpro.core.screen.uistate.UiElement
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class FinancialJobTitleTest {
    private val detector = IrreversibleDetector
    private fun element(name: String, ref: String = "@e1", clickable: Boolean = true) =
        UiElement(ref, "button", name, 0, 0, listOf(100, 200, 900, 300), null, clickable, false, false)
    private fun screen(vararg elements: UiElement, id: String = "s1") =
        ScreenSnapshot(id, "com.example.jobs", elements.toList(), 1080, 2400)
    private fun args(value: String) = Json.parseToJsonElement(value).jsonObject

    @Test fun financialJobTitlesAreNotPaymentActions() {
        for (title in listOf(
            "Cross-border delivery system", "Payment system", "Payment process manager", "Payment process", "Payment process manager",
            "Payment staff", "Payment account", "Payment account", "Payment engineer", "Payment charge",
            "Payment Product Manager Beijing", "Payment Product Manager (Cross-Border)", "Payment Product Manager 20–40K·15 Salary",
        )) {
            assertNull(title, detector.matchName(title))
        }
    }

    @Test fun jobTitleClicksWorkForReferencesCoordinatesAndFallbackLabels() {
        val title = "Manager of cross-border payments"
        val s = screen(element(title))
        for (call in listOf(
            """{"ref":"@e1","snapshotId":"s1"}""",
            """{"x":500,"y":250}""",
            """{"x":500,"y":250,"target":"$title","text":"$title","seen":"$title"}""",
        )) assertNull(call, detector.classify(GateTarget.Tap, args(call), s, s))
        for (key in listOf("target", "text", "seen")) {
            assertNull(key, detector.classify(GateTarget.Tap, args("""{"x":500,"y":250,"$key":"$title"}"""), null))
        }
        val card = screen(element(""), element(title, "@e2", clickable = false))
        assertNull(detector.classify(GateTarget.Tap, args("""{"ref":"@e1","snapshotId":"s1"}"""), card))
    }

    @Test fun jobTitleDoesNotSupplyPaymentContext() {
        val title = element("Manager of cross-border payments", clickable = false)
        val salary = element("150-200 / days", "@e2", clickable = false).copy(bounds = listOf(100, 400, 900, 450))
        val s = screen(title, salary)
        assertNull(detector.paymentPage(s))
        assertFalse(detector.hasPayableAmount(s))
        assertNull(detector.matchName("Sure", screen(title)))
    }

    @Test fun explicitActionsAndOtherOccurrencesStillMatch() {
        for (label in listOf(
            "Pay", "Confirm payment", "Pay now", "Transfer to accountant", "Pay to manager", "Pay with Alipay", "Pay engineer",
            "Confirm payment product manager", "Confirm payment product manager", "Pay immediately specialist", "Please pay engineer", "Please pay engineer first",
            "Pay the engineer now", "Pay the engineer ¥100", "Pay the accountant (¥100)",
            "Pay product manager service fee", "Pay engineer salary", "Pay product manager payment", "Pay engineer payment",
        )) assertEquals(label, IrrevAction.pay, detector.matchName(label))
        assertEquals(IrrevAction.delete, detector.matchName("Delete Pay Product Manager"))
        assertEquals(IrrevAction.order, detector.matchName("Course for the Purchase of Products Manager"))
        assertEquals(IrrevAction.order, detector.matchName("Submission of orders"))
        assertEquals(IrrevAction.order, detector.matchName("Clearing accounting $100"))
        assertEquals(IrrevAction.submit, detector.matchName("Get in touch now"))
    }

    @Test fun jobTitleCannotHidePaymentResourceOrFreshPaymentButton() {
        val old = screen(element("Manager of cross-border payments"))
        val tap = args("""{"ref":"@e1","snapshotId":"s1"}""")
        val now = screen(element("Immediate payment"), id = "fresh")
        assertEquals(IrrevAction.pay, detector.classify(GateTarget.Tap, tap, old, now)?.action)
        val resource = screen(element("Manager of cross-border payments").copy(resourceId = "com.example:id/btn_pay"))
        assertEquals(IrrevAction.pay, detector.classify(GateTarget.Tap, tap, resource)?.action)
        val checkout = screen(element("Manager of cross-border payments"),
            element("Confirm payment", "@e2").copy(bounds = listOf(100, 800, 900, 900)))
        assertEquals(IrrevAction.pay, detector.classify(GateTarget.Tap,
            args("""{"ref":"@e2","snapshotId":"s1"}"""), checkout)?.action)
        assertEquals(IrrevAction.pay, detector.matchName("Sure", checkout))
    }

    @Test fun occupationFollowedByPaymentDetailsIsStillAPayment() {
        for (label in listOf("Paying engineers", "Payment for product manager (service fee)", "Commissioner for Payments - Costs", "Accounting for transfers")) {
            assertEquals(label, IrrevAction.pay, detector.matchName(label))
        }
        assertEquals(IrrevAction.order, detector.matchName("Accounting for settlements"))
    }
}
