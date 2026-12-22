package com.wangzan101.ultronpro.core.safety.gate

import com.wangzan101.ultronpro.core.safety.gate.IrrevAction
import com.wangzan101.ultronpro.core.screen.uistate.ScreenSnapshot
import com.wangzan101.ultronpro.core.screen.uistate.UiElement
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import com.wangzan101.ultronpro.core.testing.verb

/** When asking, you only need to agree to the step of spending money: the amount payable is ¥25 on the page below, and you should bring it with you when you declare. */
class ConfirmationGateTest {
    private fun req(action: IrrevAction, app: String, target: String = "Zhang San", content: String = "See you tomorrow") =
        ConfirmationRequest(action, target, content, "¥25", app)
    private fun hit(action: IrrevAction) = Irreversible(action, "x")
    private fun el(name: String, editable: Boolean = false, top: Int = 0) =
        UiElement("@e1", "v", name, 0, 0, listOf(0, top, 999, top + 60), null, true, editable, false)
    /** Chat page with [peer]: The title is at the top, and the input box is [typed]. */
    private fun chat(app: String = "com.a", typed: String = "See you tomorrow", peer: String = "Zhang San", vararg more: UiElement) =
        ScreenSnapshot("s", app, listOf(el(peer, top = 30), el("¥25", top = 800), el(typed, editable = true, top = 900), el("Send", top = 900)) + more, 1080, 2400)

    private fun approved(r: ConfirmationRequest, step: Int = 1) = ConfirmationGate().apply {
        assertEquals(DeclareResult.Pending, declare(r, r.app)); decide(true, step)
    }

    @Test fun approvalIsSingleUseAndScoped() {
        val g = approved(req(IrrevAction.send, "com.a"))
        assertEquals(Permit.Allowed, g.permits(hit(IrrevAction.send), chat(), 2))
        assertEquals(Permit.NoGrant, g.permits(hit(IrrevAction.send), chat(), 2))
        // Other moves, other App:s, and consent to be invalidated
        val kind = approved(req(IrrevAction.send, "com.a"))
        assertTrue(kind.permits(hit(IrrevAction.delete), chat(), 2) is Permit.Mismatch)
        assertEquals(Permit.NoGrant, kind.permits(hit(IrrevAction.send), chat(), 2))
        assertTrue(approved(req(IrrevAction.send, "com.a")).permits(hit(IrrevAction.send), chat(app = "com.b"), 2) is Permit.Mismatch)
        assertTrue(approved(req(IrrevAction.send, "com.a")).permits(hit(IrrevAction.send), null, 2) is Permit.Mismatch)
    }

    @Test fun nonPayableAmountsDoNotCauseApprovalMismatchLoops() {
        val page = ScreenSnapshot("s", "com.a", listOf(
            el("Example Object", top = 200), el("150-200 / days", top = 280), el("Submit", top = 900),
        ), 1080, 2400)
        fun request(amount: String?) = ConfirmationRequest(IrrevAction.submit, "Example Object", "Submission of applications", amount, "com.a")
        val hit = Irreversible(IrrevAction.submit, "Submit")
        // Not a match between compartments, only one declaration and no amount; consent to release only once without authorization leading to cross-checking
        for (amount in listOf("150-200 / days", "150", "Two hundred dollars", null)) {
            val gate = approved(request(amount))
            assertEquals(amount ?: "none", Permit.Allowed, gate.permits(hit, page, 2))
            assertEquals(amount ?: "none", Permit.NoGrant, gate.permits(hit, page, 2))
        }
        // Payable context does not skip amount by action called "submit": no amount, no wrong amount is still undisclose
        val due = page.copy(elements = page.elements + el("Total ¥25", top = 800))
        assertTrue(approved(request(null)).permits(hit, due, 2) is Permit.Mismatch)
        assertTrue(approved(request("150-200 / days")).permits(hit, due, 2) is Permit.Mismatch)
        assertEquals(Permit.Allowed, approved(request("¥25")).permits(hit, due, 2))
    }

    // Contact, application button to check submission: object (post, company) is on screen anywhere, no input box text to check
    @Test fun contactButtonApprovalChecksTargetOnScreen() {
        val page = ScreenSnapshot("s", "www.jobs.example", listOf(el("Product manager. A company", top = 400), el("¥25", top = 430), el("Get in touch now", top = 460)), 1080, 2400)
        val r = req(IrrevAction.submit, "www.jobs.example", target = "Product Manager", content = "We'll communicate immediately. We'll send out the pre-set greeting")
        assertEquals(Permit.Allowed, approved(r).permits(hit(IrrevAction.submit), page, 2))
        assertTrue(approved(r.copy(target = "Operating Commissioner")).permits(hit(IrrevAction.submit), page, 2) is Permit.Mismatch)
    }

    @Test fun declineGrantsNothing() {
        val g = ConfirmationGate()
        g.declare(req(IrrevAction.send, "com.a"), "com.a")
        g.decide(false)
        assertEquals(Permit.NoGrant, g.permits(hit(IrrevAction.send), chat(), 1))
        g.decide(true)
        assertEquals(Permit.NoGrant, g.permits(hit(IrrevAction.send), chat(), 1))
    }

    @Test fun mismatchWhenForegroundDiffers() {
        val g = ConfirmationGate()
        assertEquals(DeclareResult.Mismatch, g.declare(req(IrrevAction.send, "com.a"), "com.b"))
        assertEquals(DeclareResult.Mismatch, g.declare(req(IrrevAction.send, "com.a"), null))
        g.decide(true)
        assertEquals(Permit.NoGrant, g.permits(hit(IrrevAction.send), chat(), 1))
    }

    @Test fun resetDropsUnusedApprovals() {
        val g = approved(req(IrrevAction.send, "com.a"))
        g.reset()
        assertEquals(Permit.NoGrant, g.permits(hit(IrrevAction.send), chat(), 2))
    }

    // C3: Agree to bind the declaration content
    @Test fun approvalMustMatchTargetAndContent() {
        assertTrue(approved(req(IrrevAction.send, "com.a", target = "Li Siu")).permits(hit(IrrevAction.send), chat(), 2) is Permit.Mismatch)
        assertTrue(approved(req(IrrevAction.send, "com.a")).permits(hit(IrrevAction.send), chat(typed = "See you tomorrow"), 2) is Permit.Mismatch)
        // There's a "See you tomorrow" in the B: chat, and the entry box is different
        val bubble = chat(typed = "See you tomorrow", more = arrayOf(el("See you tomorrow", top = 500)))
        assertTrue(approved(req(IrrevAction.send, "com.a")).permits(hit(IrrevAction.send), bubble, 2) is Permit.Mismatch)
        // A: agreed to "See you tomorrow." It's called "See you tomorrow + Link."
        assertTrue(approved(req(IrrevAction.send, "com.a")).permits(hit(IrrevAction.send), chat(typed = "See you tomorrow, http://x.example"), 2) is Permit.Mismatch)
        assertTrue(approved(req(IrrevAction.send, "com.a")).permits(hit(IrrevAction.send), chat(typed = ""), 2, typing = "See you tomorrow, http://x.example") is Permit.Mismatch)
        // Shorten declaration (in ... end) than prefix
        val long = "A long one".repeat(40)
        val capped = long.take(199) + "…"
        assertEquals(Permit.Allowed, approved(req(IrrevAction.send, "com.a", content = capped)).permits(hit(IrrevAction.send), chat(typed = long), 2))
        // phone_type_text Enter: compares the words to be entered in this step
        val empty = chat(typed = "")
        assertEquals(Permit.Allowed, approved(req(IrrevAction.send, "com.a")).permits(hit(IrrevAction.send), empty, 2, typing = "See you tomorrow"))
        assertTrue(approved(req(IrrevAction.send, "com.a")).permits(hit(IrrevAction.send), empty, 2, typing = "If you don't..") is Permit.Mismatch)
        // Delete content; objects can be placed anywhere unedited on screen
        val del = ScreenSnapshot("s", "com.a", listOf(el("Zhang San", top = 500), el("¥25", top = 550), el("Delete", top = 600)), 1080, 2400)
        assertEquals(Permit.Allowed, approved(req(IrrevAction.delete, "com.a", content = "Whole Session")).permits(hit(IrrevAction.delete), del, 2))
    }

    // Second round of 2: object to be sent in title bar, not only in input box, at least two words
    @Test fun targetBindingIsStrict() {
        // I played "Shang San" in Li's chat
        val other = chat(peer = "Li Siu", typed = "Zhang San will see you soon")
        assertTrue(approved(req(IrrevAction.send, "com.a", content = "Zhang San will see you soon")).permits(hit(IrrevAction.send), other, 2) is Permit.Mismatch)
        // It doesn't count if Zhang's only in the chat body
        val body = chat(peer = "Li Siu", more = arrayOf(el("Zhang San", top = 500)))
        assertTrue(approved(req(IrrevAction.send, "com.a")).permits(hit(IrrevAction.send), body, 2) is Permit.Mismatch)
        assertTrue(approved(req(IrrevAction.send, "com.a", target = "Chang!")).permits(hit(IrrevAction.send), chat(peer = "Chang!"), 2) is Permit.Mismatch)
    }

    // Second round of 3: the next order is for the amount and the amount is for the screen
    @Test fun orderAmountMustBeOnScreen() {
        fun order(amount: String?) = ConfirmationRequest(IrrevAction.order, "Headphones", "Buy a headphone", amount, "com.a")
        val page = ScreenSnapshot("s", "com.a", listOf(el("Headphones", top = 300), el("¥25.00", top = 400), el("Purchased immediately", top = 900)), 1080, 2400)
        assertEquals(Permit.Allowed, approved(order("Twenty-five dollars")).permits(hit(IrrevAction.order), page, 2))
        assertTrue(approved(order("¥39")).permits(hit(IrrevAction.order), page, 2) is Permit.Mismatch)
        assertTrue(approved(order(null)).permits(hit(IrrevAction.order), page, 2) is Permit.Mismatch)
    }

    @Test fun dollarAndTraditionalTotalsBindTheAmount() {
        fun order(amount: String) = ConfirmationRequest(IrrevAction.order, "Headphones", "Buy a pair of earpieces", amount, "com.a")
        val page = ScreenSnapshot("s", "com.a", listOf(el("Headphones", top = 300), el("NT$60", top = 350), el("NT$1, 290", top = 400), el("Pay up", top = 900)), 1080, 2400)
        assertEquals(Permit.Allowed, approved(order("NT$1290")).permits(hit(IrrevAction.order), page, 2))
        assertTrue(approved(order("NT$60")).permits(hit(IrrevAction.order), page, 2) is Permit.Mismatch)
    }

    // The one that agrees is the one that goes by itself: the middle, the slide, the return, the few steps that have gone by, the one that is gone
    @Test fun approvalSurvivesOtherGesturesAndIsUsedOnce() {
        val g = approved(req(IrrevAction.send, "com.a"), step = 1)
        assertEquals(Permit.Allowed, g.permits(hit(IrrevAction.send), chat(), 20))
        assertEquals(Permit.NoGrant, g.permits(hit(IrrevAction.send), chat(), 21))
    }

    // I1 / M2
    @Test fun paymentNeverApprovedAndDeclinedKindNotAskedAgain() {
        val g = ConfirmationGate()
        assertEquals(DeclareResult.Unsupported, g.declare(req(IrrevAction.pay, "com.a"), "com.a"))
        assertEquals(DeclareResult.Pending, g.declare(req(IrrevAction.send, "com.a"), "com.a"))
        g.decide(false)
        assertEquals(DeclareResult.Declined, g.declare(req(IrrevAction.send, "com.a", target = "Li Siu"), "com.a"))
        assertEquals(DeclareResult.Pending, g.declare(req(IrrevAction.delete, "com.a"), "com.a"))
        g.reset()
        assertEquals(DeclareResult.Pending, g.declare(req(IrrevAction.send, "com.a"), "com.a"))
        // Even if you agree otherwise, the payment is not allowed
        g.decide(true)
        assertTrue(g.permits(hit(IrrevAction.pay), chat(), 1) is Permit.Mismatch)
    }

    // 0b-2: The amount is only compared with the number with currency; if there is a total, the total is used, and if there is no total, the largest one outside the scrolling area is used.
    @Test fun orderAmountComparedWithCurrencyAmountsAndTotal() {
        fun order(amount: String) = ConfirmationRequest(IrrevAction.order, "Headphones", "Buy a headphone", amount, "com.a")
        val page = ScreenSnapshot("s", "com.a", listOf(
            el("Headphones", top = 100), el("25 sold", top = 200), el("25 minus 3", top = 300), el("¥2,599", top = 400), el("Submission of orders", top = 900),
        ), 1080, 2400)
        assertTrue(approved(order("25")).permits(hit(IrrevAction.order), page, 2) is Permit.Mismatch)
        assertTrue(approved(order("Three dollars")).permits(hit(IrrevAction.order), page, 2) is Permit.Mismatch)
        assertEquals(Permit.Allowed, approved(order("- Twenty-five-nine dollars")).permits(hit(IrrevAction.order), page, 2))
        // Only totals are recognized when there is a total (label and amount of the same element, or the one that follows the label)
        val total = ScreenSnapshot("s", "com.a", listOf(
            el("Headphones", top = 100), el("¥2599", top = 200), el("Freight charges 10", top = 300), el("Total:", top = 900), el("¥2609", top = 900), el("Submission of orders", top = 900),
        ), 1080, 2400)
        assertTrue(approved(order("2599")).permits(hit(IrrevAction.order), total, 2) is Permit.Mismatch)
        assertEquals(Permit.Allowed, approved(order("¥2609.00")).permits(hit(IrrevAction.order), total, 2))
        val inline = ScreenSnapshot("s", "com.a", listOf(el("Headphones", top = 100), el("Payable. ¥88", top = 900)), 1080, 2400)
        assertEquals(Permit.Allowed, approved(order("88 bucks")).permits(hit(IrrevAction.order), inline, 2))
        // The price in the rolling area doesn't count
        val scrolled = ScreenSnapshot("s", "com.a", listOf(
            UiElement("@e9", "v", "", 0, 0, listOf(0, 0, 999, 800), null, false, false, true),
            el("Headphones", top = 100), el("¥2599", top = 200), el("¥19", top = 850),
        ), 1080, 2400)
        assertTrue(approved(order("2599")).permits(hit(IrrevAction.order), scrolled, 2) is Permit.Mismatch)
        assertEquals(Permit.Allowed, approved(order("19")).permits(hit(IrrevAction.order), scrolled, 2))
    }

    private fun at(name: String, l: Int, t: Int, r: Int, b: Int, editable: Boolean = false, scrollable: Boolean = false, hint: Boolean = false) =
        UiElement("@e", "v", name, 0, 0, listOf(l, t, r, b), null, true, editable, scrollable, hint = hint)
    private fun order(amount: String) = ConfirmationRequest(IrrevAction.order, "Headphones", "Buy a headphone", amount, "com.a")
    private fun page(vararg e: UiElement) = ScreenSnapshot("s", "com.a", listOf(at("Headphones", 0, 100, 999, 160)) + e, 1080, 2400)

    // Fix 1 I1(a): Divide the total into several segments
    @Test fun splitTotalIsJoined() {
        val p = page(at("Total:", 0, 900, 150, 960), at("¥", 160, 900, 190, 960), at("1299", 200, 900, 300, 960), at(".00", 300, 900, 350, 960),
            at("Submission of orders", 700, 900, 999, 960))
        assertEquals(Permit.Allowed, approved(order("1299 dollars")).permits(Irreversible(IrrevAction.order, "Submission of orders"), p, 2))
        assertTrue(approved(order("1299.5")).permits(Irreversible(IrrevAction.order, "Submission of orders"), p, 2) is Permit.Mismatch)
        // Total words but no amount read: no release
        val unreadable = page(at("Total:", 0, 900, 150, 960), at("¥2599", 0, 300, 999, 360), at("Submission of orders", 700, 900, 999, 960))
        assertTrue(approved(order("2599")).permits(Irreversible(IrrevAction.order, "Submission of orders"), unreadable, 2) is Permit.Mismatch)
    }

    // Fix 1 I1 (b): "1 total" in the box, the sum of the stores in the list does not count; the amount of the discount is not counted
    @Test fun typedAndPerShopTotalsIgnored() {
        val p = page(
            at("", 0, 0, 999, 800, scrollable = true),
            at("Total ¥30", 0, 200, 999, 260),
            at("Total 1", 0, 400, 999, 460, editable = true),
            at("Granted 5", 0, 850, 400, 900),
            at("Total ¥95", 0, 900, 600, 960), at("Submission of orders", 700, 900, 999, 960),
        )
        assertEquals(Permit.Allowed, approved(order("95")).permits(Irreversible(IrrevAction.order, "Submission of orders"), p, 2))
        for (a in listOf("1", "30", "5")) assertTrue(a, approved(order(a)).permits(Irreversible(IrrevAction.order, "Submission of orders"), p, 2) is Permit.Mismatch)
        // Where total is not available: concession, freight is not the maximum amount
        val noTotal = page(at("¥99", 0, 300, 999, 360), at("Freight charges 120", 0, 400, 999, 460), at("200 minus 150", 0, 500, 999, 560), at("Purchased immediately", 0, 900, 999, 960))
        assertEquals(Permit.Allowed, approved(order("99")).permits(Irreversible(IrrevAction.order, "Purchased immediately"), noTotal, 2))
    }

    // Fix 1 I1(c): The total is only in the scroll area, and there is a coupon outside: take the total closest to the button
    @Test fun totalInsideScrollWithCouponOutside() {
        val p = page(
            at("", 0, 0, 999, 800, scrollable = true),
            at("Total ¥10", 0, 100, 999, 160),
            at("Total ¥88", 0, 700, 999, 760),
            at("coupons - 10", 0, 820, 999, 880),
            at("Submission of orders", 700, 900, 999, 960),
        )
        assertEquals(Permit.Allowed, approved(order("88")).permits(Irreversible(IrrevAction.order, "Submission of orders"), p, 2))
        assertTrue(approved(order("10")).permits(Irreversible(IrrevAction.order, "Submission of orders"), p, 2) is Permit.Mismatch)
    }
}

