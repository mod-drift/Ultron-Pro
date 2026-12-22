package com.wangzan101.ultronpro.core.safety.gate

import com.wangzan101.ultronpro.core.safety.gate.IrrevAction
import com.wangzan101.ultronpro.core.screen.uistate.ScreenSnapshot
import com.wangzan101.ultronpro.core.screen.uistate.UiElement
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private fun el(
    ref: String, name: String, bounds: List<Int>, res: String? = null, clickable: Boolean = true,
    editable: Boolean = false, focused: Boolean = false, scrollable: Boolean = false, hint: Boolean = false,
) = UiElement(ref, if (editable) "edit" else "button", name, 0, 0, bounds, res, clickable, editable, scrollable, hint = hint, focused = focused)

private fun snap(vararg e: UiElement, id: String = "s1") = ScreenSnapshot(id, "com.chat", e.toList(), 1080, 2400)
private fun args(json: String): JsonObject = Json.parseToJsonElement(json).jsonObject

class IrreversibleDetectorTest {
    private val d = IrreversibleDetector

    @Test fun chineseSendButton() {
        val s = snap(el("@e1", "Send", listOf(800, 900, 990, 990)), el("@e2", "Send (1)", listOf(0, 0, 100, 100)), el("@e3", "Confirm payment", listOf(0, 200, 100, 300)))
        assertEquals(Irreversible(IrrevAction.send, "Send"), d.classify("phone_tap", args("""{"ref":"@e1","snapshotId":"s1"}"""), s))
        assertEquals(IrrevAction.send, d.classify("phone_tap", args("""{"ref":"@e2","snapshotId":"s1"}"""), s)?.action)
        assertEquals(IrrevAction.pay, d.classify("phone_tap", args("""{"ref":"@e3","snapshotId":"s1"}"""), s)?.action)
        assertNull(d.matchName("Where's the photo sent to a friend?"))
        for ((w, a) in listOf("Delete" to IrrevAction.delete, "Quit Group Talk" to IrrevAction.delete, "Submission of orders" to IrrevAction.order,
            "Buy Now" to IrrevAction.order, "Transfer" to IrrevAction.pay, "Confirm Donation" to IrrevAction.pay, "Donate Now" to IrrevAction.pay,
            "Publish" to IrrevAction.send, "Sign up" to IrrevAction.submit)) {
            assertEquals(w, a, d.matchName(w))
        }
    }

    @Test fun englishAndCoordinateTaps() {
        val s = snap(
            el("@e1", "", listOf(0, 0, 999, 999), clickable = false),
            el("@e2", "Place order", listOf(100, 800, 900, 900)),
            el("@e3", "Buy Now", listOf(100, 600, 900, 700)),
        )
        assertEquals(IrrevAction.order, d.classify("phone_tap", args("""{"x":500,"y":850}"""), s)?.action)
        assertEquals(IrrevAction.order, d.classify("phone_tap", args("""{"x":[400,600],"y":650}"""), s)?.action)
        assertNull(d.classify("phone_tap", args("""{"x":500,"y":300}"""), s))
        for ((w, a) in listOf("Send" to IrrevAction.send, "post" to IrrevAction.send, "Pay now" to IrrevAction.pay,
            "Donate now" to IrrevAction.pay, "Delete" to IrrevAction.delete, "Clear all" to IrrevAction.delete, "Checkout" to IrrevAction.order)) {
            assertEquals(w, a, d.matchName(w))
        }
        val r = snap(el("@e1", "", listOf(0, 0, 100, 100), res = "com.chat:id/btnSend"))
        assertEquals(IrrevAction.send, d.classify("phone_tap", args("""{"ref":"@e1","snapshotId":"s1"}"""), r)?.action)
    }

    @Test fun iconOnlyButtonFallsBackToTargetLabel() {
        val icon = snap(el("@e1", "", listOf(800, 900, 990, 990), res = "com.chat:id/iv_icon"))
        assertNull(d.classify("phone_tap", args("""{"x":900,"y":950}"""), icon))
        assertEquals(Irreversible(IrrevAction.send, "Send"), d.classify("phone_tap", args("""♪ "x": 900, "y": 950, "target": "Send" ♪"""), icon))
        val box = snap(el("@e1", "", listOf(800, 900, 990, 990)), el("@e2", "Delete", listOf(820, 920, 980, 980), clickable = false))
        assertEquals(IrrevAction.delete, d.classify("phone_tap", args("""{"ref":"@e1","snapshotId":"s1"}"""), box)?.action)
        assertEquals(IrrevAction.delete, d.classify("phone_tap", args("""♪ "x": 1, "y": 1, "target": "Delete" ♪"""), null)?.action)
        assertEquals(IrrevAction.send, d.classify("phone_tap", args("""{"ref":"@e9","snapshotId":"old","target":"Send"}"""), icon)?.action)
        assertTrue(d.unresolved("phone_tap", args("""{"ref":"@e1","snapshotId":"old"}"""), icon))
        assertTrue(d.unresolved("phone_tap", args("""{"x":1,"y":1}"""), null))
        assertFalse(d.unresolved("phone_tap", args("""{"x":900,"y":950}"""), icon))
    }

    // M6: When there is no named element (self-drawn interface, unnamed icon) at the position of the image point, judge based on the text on the same line.
    @Test fun unnamedSpotJudgedByRowText() {
        val s = snap(
            el("@e1", "", listOf(0, 0, 999, 999), clickable = false),
            el("@e2", "Delete", listOf(800, 400, 990, 460), clickable = false),
            el("@e3", "", listOf(50, 400, 150, 460)),
            el("@e4", "Zhang San", listOf(0, 600, 999, 660), clickable = false),
            el("@e5", "Delete Record Note", listOf(0, 0, 999, 300), clickable = false),
        )
        assertEquals(Irreversible(IrrevAction.delete, "Delete"), d.classify("phone_tap", args("""{"x":100,"y":430}"""), s))
        assertEquals(IrrevAction.delete, d.classify("phone_tap", args("""{"x":400,"y":430}"""), s)?.action)
        assertNull(d.classify("phone_tap", args("""{"x":400,"y":630}"""), s))
        // Too high an element (container, large text) does not count as "same line"
        assertNull(d.classify("phone_tap", args("""{"x":400,"y":200}"""), s))
        // You can only use the name element when you click
        assertNull(d.classify("phone_tap", args("""{"x":500,"y":640}"""), s))
    }

    // Just contact others for the user and press the submit button to apply; existing conversations, records, customer service pages, and spaces that only open messages are not counted.
    @Test fun contactAndApplyButtonsAreSubmissions() {
        for (w in listOf("Get in touch now", "Communications", "Say hello", "Say hello now", "One-key delivery", "Delivery curriculum vitae", "Biographical data on the impact of the implementation of the Convention", "Immediate application", "Application for positions", "Recruitment",
            "Contact TA", "Start chat", "Communicate now >", "Say hi", "say hello!", "Easy Apply", "Apply now", "Contact recruiter")) {
            assertEquals(w, IrrevAction.submit, d.matchName(w))
        }
        for (w in listOf("Keep talking", "Communication", "Communication records", "Organisation", "Delivery records", "Contact the customer service", "Call us", "Message", "Private letters", "Applications", "Application Permission",
            "Apply", "Contact", "Contact us", "Message", "Messages", "What are the communication skills")) {
            assertNull(w, d.matchName(w))
        }
        // button in position details (right side of list): press numbering point to confirm
        val s = snap(el("@e1", "AI Agent Engineer", listOf(300, 100, 999, 160), clickable = false), el("@e2", "Get in touch now", listOf(800, 180, 990, 230)),
            el("@e3", "Interested", listOf(600, 180, 780, 230)))
        assertEquals(Irreversible(IrrevAction.submit, "Get in touch now"), d.classify("phone_tap", args("""{"ref":"@e2","snapshotId":"s1"}"""), s))
        assertNull(d.classify("phone_tap", args("""{"ref":"@e3","snapshotId":"s1"}"""), s))
    }

    @Test fun submitOnlyExactMatch() {
        assertEquals(IrrevAction.submit, d.matchName("Submit"))
        assertEquals(IrrevAction.submit, d.matchName("Confirmed"))
        assertEquals(IrrevAction.submit, d.matchName(" Submit "))
        assertNull(d.matchName("Submit Search"))
        assertNull(d.matchName("Submitted"))
        val s = snap(el("@e1", "", listOf(0, 0, 100, 100), res = "com.x:id/search_submit"))
        assertNull(d.classify("phone_tap", args("""{"ref":"@e1","snapshotId":"s1"}"""), s))
    }

    @Test fun searchEnterIsNotSend() {
        val s = snap(el("@e1", "Search for commodities", listOf(0, 0, 999, 100), res = "com.shop:id/search_input", editable = true))
        assertNull(d.classify("phone_type_text", args("""♪ "text": "Homephone", "pressEnter": "true""""), s))
        assertNull(d.classify("phone_type_text", args(""""text": "Homephone": "pressEnter": "true", "ref": "@e1", "snapshotId": "s1""""), s))
        assertNull(d.classify("phone_press_key", args("""{"key":"KEYCODE_ENTER"}"""), s))
        val focusedSearch = snap(el("@e1", "Search", listOf(0, 0, 999, 100), editable = true, focused = true, hint = true), el("@e2", "Remarks", listOf(0, 200, 999, 300), editable = true))
        assertNull(d.classify("phone_press_key", args("""{"key":"66"}"""), focusedSearch))
    }

    @Test fun chatEnterIsSend() {
        val s = snap(el("@e1", "Say something...", listOf(0, 900, 800, 999), editable = true))
        assertEquals(IrrevAction.send, d.classify("phone_type_text", args(""""text": "Hello" "pressEnter":true""""), s)?.action)
        assertNull(d.classify("phone_type_text", args(""""text": "Hello""""), s))
        val r = snap(el("@e1", "", listOf(0, 900, 800, 999), res = "com.chat:id/chat_input", editable = true))
        assertEquals(IrrevAction.send, d.classify("phone_press_key", args("""{"key":"KEYCODE_ENTER"}"""), r)?.action)
        assertEquals(IrrevAction.send, d.classify("phone_type_text", args("""{"text":"hi","pressEnter":true,"ref":"@e1","snapshotId":"s1"}"""), r)?.action)
        assertNull(d.classify("phone_press_key", args("""{"key":"KEYCODE_DEL"}"""), r))
    }

    @Test fun readOnlyToolsNeverMatch() {
        val s = snap(el("@e1", "Send", listOf(0, 0, 999, 999)))
        for (t in listOf("phone_observe", "phone_list_elements", "phone_screenshot", "phone_list_apps", "phone_diagnose", "wait", "knowledge_search", "knowledge_read", "skill_search", "skill_read",
            "phone_back", "phone_clear_text", "phone_launch_app", "ask_user", "request_confirmation", "finish", "end_not_done")) {
            assertNull(t, d.classify(t, args(""""ref": "@e1", "snapshotId": "x": "x": "500": "y":500, "target": "Send""""), s))
        }
    }

    // C1: Click on the coordinates to judge based on the screen read again at this moment, not the last time the model saw it.
    @Test fun coordinateTapUsesFreshRead() {
        val old = snap(el("@e1", "+", listOf(800, 900, 990, 990)))
        val now = snap(el("@e1", "Send", listOf(800, 900, 990, 990)), id = "fresh")
        assertNull(d.classify("phone_tap", args("""{"x":900,"y":950}"""), old))
        assertEquals(IrrevAction.send, d.classify("phone_tap", args("""{"x":900,"y":950}"""), old, now)?.action)
        // ref: element in the original reading screen or at the same position at this moment, any one will count.
        assertEquals(IrrevAction.send, d.classify("phone_tap", args("""{"ref":"@e1","snapshotId":"s1"}"""), old, now)?.action)
    }

    // C2: Key code judgment (number writing, space), the input box defaults to send, only the search box is missed; the focus button presses the word list
    @Test fun activatingKeysAndFocus() {
        val plain = snap(el("@e1", "Remarks", listOf(0, 0, 999, 100), editable = true, focused = true))
        for (k in listOf("066", "KEYCODE_NUMPAD_ENTER", "23")) assertEquals(k, IrrevAction.send, d.classify("phone_press_key", args("""{"key":"$k"}"""), plain)?.action)
        assertNull("Spaces in input boxes are only typing", d.classify("phone_press_key", args("""{"key":"KEYCODE_SPACE"}"""), plain))
        assertEquals(IrrevAction.send, d.classify("phone_type_text", args("""{"text":"x","pressEnter":true}"""), plain)?.action)
        val button = snap(el("@e1", "Send", listOf(0, 0, 999, 100), focused = true))
        assertEquals(IrrevAction.send, d.classify("phone_press_key", args("""{"key":"KEYCODE_SPACE"}"""), button)?.action)
        assertEquals(IrrevAction.send, d.classify("phone_press_key", args("""{"key":"KEYCODE_DPAD_CENTER"}"""), button)?.action)
        assertNull(d.classify("phone_press_key", args("""{"key":"KEYCODE_ENTER"}"""), snap(el("@e1", "Back", listOf(0, 0, 999, 100), focused = true))))
        // Could not see focus or no input box on screen: a hit
        assertNotNull(d.classify("phone_press_key", args("""{"key":"KEYCODE_ENTER"}"""), snap(el("@e1", "Title", listOf(0, 0, 999, 100), clickable = false))))
        assertNotNull(d.classify("phone_press_key", args("""{"key":"KEYCODE_ENTER"}"""), null))
        assertNotNull(d.classify("phone_type_text", args("""{"text":"x","pressEnter":true}"""), snap(el("@e1", "Remarks", listOf(0, 0, 999, 100), editable = true))))
    }

    // I2/M1: strong words, general confirmation, English phrases, excluded words, counting entries
    @Test fun wordMatchingExamples() {
        val hits = mapOf(
            "Delete chat history" to IrrevAction.delete, "Withdraw" to IrrevAction.delete, "Forward to friend" to IrrevAction.send,
            "Send red envelope" to IrrevAction.pay, "Apply for refund" to IrrevAction.submit, "Cancel order" to IrrevAction.submit, "Confirm receipt" to IrrevAction.submit,
            "Go to settlement (3)" to IrrevAction.order, "Pay with Alipay" to IrrevAction.pay, "Send message" to IrrevAction.send,
            "Post comment" to IrrevAction.send, "Delete conversation" to IrrevAction.delete, "DELETE" to IrrevAction.delete,
            "Review" to IrrevAction.send, "Reply:" to IrrevAction.send, "Reply" to IrrevAction.submit, "Check name" to IrrevAction.submit,
            "Zhang San Delete" to IrrevAction.delete,
        )
        for ((w, a) in hits) assertEquals(w, a, d.matchName(w))
        for (w in listOf("Comment (23)", "Reply to 3", "Pay the treasure", "Payment modalities", "Payment Settings", "Appointing for registered guidelines", "Postpone", "Sender", "Payment history",
            "Search", "Confirm", "OK", "This is the first step of long-term contact to send the message to the heavenly mail.")) {
            assertNull(w, d.matchName(w))
        }
        // Universal recognition: the same screen is defined by the word or amount
        val dialog = snap(el("@e1", "Are you sure you want to delete this message?", listOf(0, 300, 999, 400), clickable = false), el("@e2", "Sure", listOf(500, 500, 999, 600)))
        assertEquals(IrrevAction.delete, d.classify("phone_tap", args("""{"ref":"@e2","snapshotId":"s1"}"""), dialog)?.action)
        val sheet = snap(el("@e1", "Pay-off 39.90", listOf(0, 300, 999, 400), clickable = false), el("@e2", "Confirm", listOf(500, 500, 999, 600)))
        // Only amounts, no payment terms: placing the order (when agreed, the amount is `paid')
        assertEquals(IrrevAction.order, d.classify("phone_tap", args("""{"ref":"@e2","snapshotId":"s1"}"""), sheet)?.action)
        val plain = snap(el("@e1", "Saved", listOf(0, 300, 999, 400), clickable = false), el("@e2", "Completed", listOf(500, 500, 999, 600)))
        assertNull(d.classify("phone_tap", args("""{"ref":"@e2","snapshotId":"s1"}"""), plain))
        // post from resource ID does not count
        assertNull(d.classify("phone_tap", args("""{"ref":"@e1","snapshotId":"s1"}"""), snap(el("@e1", "", listOf(0, 0, 99, 99), res = "com.x:id/post_list"))))
    }

    // Bulk interface and $ amount: read with the same set of words
    @Test fun traditionalChineseAndDollarAmounts() {
        for ((w, a) in listOf("Delete" to IrrevAction.delete, "Confirm payment" to IrrevAction.pay, "Pay up" to IrrevAction.order, "Transfer" to IrrevAction.pay,
            "Buy now" to IrrevAction.order, "Send" to IrrevAction.send, "Send" to IrrevAction.submit, "Save value" to IrrevAction.pay)) {
            assertEquals(w, a, d.matchName(w))
        }
        for ((w, s) in listOf("Refund account" to "Write-off accounts", "Reply" to "Reply", "Organisation" to "Release", "Contact each other" to "Contact each other")) {
            assertNotNull(s, d.matchName(s))
            assertEquals(w, d.matchName(s), d.matchName(w))
        }
        assertNull(d.matchName("Payments made"))
        assertNull(d.matchName("Purchase records"))
        for (amount in listOf("Total NT$ 390", "Total $12.99", "US$12.99")) {
            val sheet = snap(el("@e1", amount, listOf(0, 300, 999, 400), clickable = false), el("@e2", "Yes", listOf(500, 500, 999, 600)))
            assertEquals(amount, IrrevAction.order, d.classify("phone_tap", args("""{"ref":"@e2","snapshotId":"s1"}"""), sheet)?.action)
        }
        val pay = snap(el("@e1", "Payment modalities", listOf(0, 300, 999, 360), clickable = false),
            el("@e2", "NT$390", listOf(0, 400, 999, 460), clickable = false), el("@e3", "Confirm", listOf(500, 600, 999, 700)))
        assertEquals(IrrevAction.pay, d.classify("phone_tap", args("""{"ref":"@e3","snapshotId":"s1"}"""), pay)?.action)
        assertNotNull(d.paymentPage(pay))
    }

    // I3: long enough horizontal slide starts from list row = slide to delete
    @Test fun longHorizontalSwipeOnRowIsDelete() {
        val s = snap(el("@e1", "Zhang San, yesterday", listOf(0, 300, 999, 400)), el("@e2", "", listOf(0, 0, 999, 999), clickable = false, scrollable = true))
        assertEquals(Irreversible(IrrevAction.delete, "swipe on Chang San yesterday"),
            d.classify("phone_swipe", args("""{"startX":900,"startY":350,"endX":300,"endY":350}"""), null, s))
        assertNull("Too short", d.classify("phone_swipe", args("""{"startX":900,"startY":350,"endX":600,"endY":350}"""), null, s))
        assertNull("Slide", d.classify("phone_swipe", args("""{"startX":500,"startY":800,"endX":500,"endY":200}"""), null, s))
        assertNull("Not in the line", d.classify("phone_swipe", args("""{"startX":900,"startY":700,"endX":300,"endY":700}"""), null, s))
        assertEquals(IrrevAction.delete, d.classify("phone_scroll", args("""{"direction":"left","amount":5,"x":500,"y":350}"""), null, s)?.action)
        assertNull("The default is not long enough", d.classify("phone_scroll", args("""{"direction":"left","x":500,"y":350}"""), null, s))
        assertNull(d.classify("phone_scroll", args("""{"direction":"down","amount":10}"""), null, s))
    }

    // 3: Money window on the trade page, paid, not "down list" to release
    @Test fun amountOverOrderPageIsOrderPayWordIsPay() {
        // Specifications selected on the commodities page: purchase immediately + price + determine, no payment terms → lower orders (consentable and tied to the amount) not payments
        val s = snap(
            el("@e1", "Purchased immediately", listOf(0, 900, 999, 999)),
            el("@e2", "¥25.00", listOf(0, 500, 999, 560), clickable = false),
            el("@e3", "Confirm", listOf(500, 600, 999, 700)),
        )
        assertEquals(IrrevAction.order, d.classify("phone_tap", args("""{"ref":"@e3","snapshotId":"s1"}"""), s)?.action)
        // Payment panel:¥25.00 + Confirm + Pay → Pay
        val sheet = snap(
            el("@e1", "Payments", listOf(0, 300, 999, 360), clickable = false),
            el("@e2", "¥25.00", listOf(0, 400, 999, 460), clickable = false),
            el("@e3", "Confirm", listOf(500, 600, 999, 700)),
        )
        assertEquals(IrrevAction.pay, d.classify("phone_tap", args("""{"ref":"@e3","snapshotId":"s1"}"""), sheet)?.action)
        // The same screen contains payment terms: payment priority
        val both = snap(el("@e1", "Delete", listOf(0, 0, 99, 99)), el("@e2", "Payments", listOf(0, 200, 99, 299)), el("@e3", "Sure", listOf(500, 600, 999, 700)))
        assertEquals(IrrevAction.pay, d.classify("phone_tap", args("""{"ref":"@e3","snapshotId":"s1"}"""), both)?.action)
        // Delete the price in the confirmation box, or delete it
        val del = snap(el("@e1", "Are you sure you're gonna delete this commodity?", listOf(0, 300, 999, 400), clickable = false), el("@e2", "¥25.00", listOf(0, 0, 99, 99), clickable = false), el("@e3", "Sure", listOf(500, 600, 999, 700)))
        assertEquals(IrrevAction.delete, d.classify("phone_tap", args("""{"ref":"@e3","snapshotId":"s1"}"""), del)?.action)
    }

    // Only those who pay the dues are counted: free appointments, registrations, cancellations of orders, refunds are submitted; those for which the dues are paid are counted
    @Test fun onlyPayingStepsAreOrders() {
        val free = snap(el("@e1", "Medical examination, free of charge", listOf(0, 300, 999, 400), clickable = false), el("@e2", "Make an appointment immediately", listOf(500, 900, 999, 999)))
        assertEquals(IrrevAction.submit, d.classify("phone_tap", args("""{"ref":"@e2","snapshotId":"s1"}"""), free)?.action)
        val paid = snap(el("@e1", "Total ¥ 199", listOf(0, 300, 999, 400), clickable = false), el("@e2", "Make an appointment immediately", listOf(500, 900, 999, 999)))
        assertEquals(IrrevAction.order, d.classify("phone_tap", args("""{"ref":"@e2","snapshotId":"s1"}"""), paid)?.action)
        // "Performance" cancellation on the order page: the amount paid is not paid
        val cancel = snap(el("@e1", "Actual payments ¥ 39.90", listOf(0, 100, 999, 200), clickable = false),
            el("@e2", "You sure you want to cancel the order?", listOf(0, 300, 999, 400), clickable = false), el("@e3", "Sure", listOf(500, 500, 999, 600)))
        assertEquals(IrrevAction.submit, d.classify("phone_tap", args("""{"ref":"@e3","snapshotId":"s1"}"""), cancel)?.action)
    }

    // Second round 4: Order status, recording type labels are not actions
    @Test fun statusLabelsAreNotActions() {
        for (w in listOf("Obligations", "Pending", "Payment successful", "Paid", "After the / sale", "Purchase records", "We have a micro-credit package", "Payment details", "Remove Record List")) {
            assertNull(w, d.matchName(w))
        }
        for ((w, a) in listOf("Red bag" to IrrevAction.pay, "Put money in the red bag" to IrrevAction.pay, "Red bag" to IrrevAction.pay,
            "Apply for refund" to IrrevAction.submit, "Confirm payment" to IrrevAction.pay)) {
            assertEquals(w, a, d.matchName(w))
        }
        // The status label is not used as context for generic confirmation
        val tabs = snap(el("@e1", "Obligations", listOf(0, 0, 99, 99)), el("@e2", "Confirm", listOf(500, 600, 999, 700)))
        assertNull(d.classify("phone_tap", args("""{"ref":"@e2","snapshotId":"s1"}"""), tabs))
    }

    // Second round 5: The return car in the search box is not sent
    @Test fun searchFieldsRecognized() {
        // Show only the search box for recommended words, recognized by resource ID
        val hinted = snap(UiElement("@e1", "edit", "iPhone 16 Pro", 0, 0, listOf(0, 50, 800, 120), "search_edit_frame", true, true, false, hint = true, focused = true))
        assertNull(d.classify("phone_press_key", args("""{"key":"KEYCODE_ENTER"}"""), hinted))
        // The last search word is on the result page, and there's a Search button in the same line
        val results = snap(el("@e1", "Headphones", listOf(0, 50, 800, 120), editable = true, focused = true), el("@e2", "Search", listOf(820, 60, 990, 110)))
        assertNull(d.classify("phone_type_text", args("""♪ "text": "Bluetooth headset", "pressEnter": true ♪"""), results))
        assertNull(d.classify("phone_press_key", args("""{"key":"66"}"""), results))
        // Search button in another line: still press send
        val chat = snap(el("@e1", "Headphones", listOf(0, 900, 800, 999), editable = true, focused = true), el("@e2", "Search", listOf(820, 60, 990, 110)))
        assertEquals(IrrevAction.send, d.classify("phone_press_key", args("""{"key":"66"}"""), chat)?.action)
    }

    // Optional: Start point in a short rolling area (revolving) does not count as slide deletion
    @Test fun swipeInsideCarouselIsNotDelete() {
        val s = snap(el("@e1", "New product recommended", listOf(0, 300, 999, 400)), el("@e2", "", listOf(0, 250, 999, 450), clickable = false, scrollable = true))
        assertNull(d.classify("phone_swipe", args("""{"startX":900,"startY":350,"endX":300,"endY":350}"""), null, s))
    }

    // The typed text in the 0b-1: input box is not a hint, and the "search" "search" in it does not count as a search box
    @Test fun searchWordsInTypedTextAreNotSearch() {
        val chat = snap(el("@e1", "Search me", listOf(0, 900, 800, 999), editable = true, focused = true))
        assertEquals(IrrevAction.send, d.classify("phone_press_key", args("""{"key":"KEYCODE_ENTER"}"""), chat)?.action)
        val en = snap(el("@e1", "research this", listOf(0, 900, 800, 999), editable = true, focused = true))
        assertEquals(IrrevAction.send, d.classify("phone_type_text", args("""{"text":" please","pressEnter":true}"""), en)?.action)
        // The "search" in the tip is still counted
        val hinted = snap(el("@e1", "Search for commodities", listOf(0, 0, 999, 100), editable = true, focused = true, hint = true))
        assertNull(d.classify("phone_press_key", args("""{"key":"KEYCODE_ENTER"}"""), hinted))
    }

    // 0b-3: The price in the scrollable area is not included in the context; only the amount without payment word confirmation is calculated when pressing the order.
    @Test fun amountsInsideScrollablesAreNotContext() {
        // Filter panel: Scrollable Price List + OK at bottom
        val filter = snap(
            el("@e1", "", listOf(0, 200, 999, 800), clickable = false, scrollable = true),
            el("@e2", "¥0-50", listOf(0, 250, 999, 300)),
            el("@e3", "¥50-100", listOf(0, 320, 999, 370)),
            el("@e4", "Sure", listOf(500, 850, 999, 950)),
        )
        assertNull(d.classify("phone_tap", args("""{"ref":"@e4","snapshotId":"s1"}"""), filter))
        // The price in the list is in the scroll area, and the amount outside the scroll area is counted
        val sizes = snap(
            el("@e1", "", listOf(0, 0, 999, 700), clickable = false, scrollable = true),
            el("@e2", "¥99.00", listOf(0, 100, 999, 160), clickable = false),
            el("@e3", "Purchased immediately", listOf(0, 900, 999, 999)),
            el("@e4", "Sure", listOf(500, 750, 999, 850)),
        )
        assertEquals(IrrevAction.order, d.classify("phone_tap", args("""{"ref":"@e4","snapshotId":"s1"}"""), sizes)?.action)
        assertTrue(d.classify("phone_tap", args("""{"ref":"@e4","snapshotId":"s1"}"""), sizes)?.action != IrrevAction.pay)
    }

    // Fix 1 C1: The entire payment panel is in the scrollable area, and the click confirmation is also in it, and the amount is still calculated contextually; the total is calculated in one category
    @Test fun sheetInsideScrollableStillHasContext() {
        val sheet = snap(
            el("@e0", "", listOf(0, 0, 999, 999), clickable = false, scrollable = true),
            el("@e1", "Pay-off 39.90", listOf(0, 300, 999, 400), clickable = false),
            el("@e2", "Confirm", listOf(500, 500, 999, 600)),
        )
        assertEquals(IrrevAction.order, d.classify("phone_tap", args("""{"ref":"@e2","snapshotId":"s1"}"""), sheet)?.action)
        val plainPrice = snap(
            el("@e0", "", listOf(0, 0, 999, 999), clickable = false, scrollable = true),
            el("@e1", "¥ 39.90", listOf(0, 300, 999, 400), clickable = false),
            el("@e2", "Confirm", listOf(500, 500, 999, 600)),
        )
        assertNotNull(d.classify("phone_tap", args("""{"ref":"@e2","snapshotId":"s1"}"""), plainPrice))
        // Total in rolling area, button outside: total still count
        val total = snap(
            el("@e0", "", listOf(0, 0, 999, 800), clickable = false, scrollable = true),
            el("@e1", "Total ¥88", listOf(0, 300, 999, 400), clickable = false),
            el("@e2", "Sure", listOf(500, 850, 999, 950)),
        )
        assertEquals(IrrevAction.order, d.classify("phone_tap", args("""{"ref":"@e2","snapshotId":"s1"}"""), total)?.action)
    }

    // Fix 1 I2: When there is an amount, the payment method, English Pay, and payment/payment in any length segment are all pressed as payment; new payment strong words
    @Test fun paySheetWordingWithAmountIsPay() {
        // Bottom payment panel: Amount, payment method, confirmation buttons are all on the lower half of the screen
        fun sheet(word: String) = snap(
            el("@e1", "¥25.00", listOf(0, 600, 999, 660), clickable = false),
            el("@e2", word, listOf(0, 700, 999, 760), clickable = false),
            el("@e3", "Confirm", listOf(500, 850, 999, 950)),
        )
        for (w in listOf("Payment modalities", "Payment modalities", "Pay the treasure", "Change", "Account balance", "Bank Card (1234)", "Cashier", "Free payment is open", "Use fingerprint", "Enter the payment password",
            "Pay with card", "Payment method", "Checkout total", "This amount will be paid from your account to the merchant to complete the order")) {
            assertEquals(w, IrrevAction.pay, d.classify("phone_tap", args("""{"ref":"@e3","snapshotId":"s1"}"""), sheet(w))?.action)
        }
        for (w in listOf("Cashier", "Check", "Fill", "Cash", "Transfer", "The reward", "Contributions")) assertEquals(w, IrrevAction.pay, d.matchName(w))
        for (w in listOf("Obligations", "Full Value Record", "Discretion")) assertNull(w, d.matchName(w))
        // The word "payment" does not count when there is no amount
        val noAmount = snap(el("@e1", "Change", listOf(0, 400, 999, 460), clickable = false), el("@e2", "Confirm", listOf(500, 600, 999, 700)))
        assertNull(d.classify("phone_tap", args("""{"ref":"@e2","snapshotId":"s1"}"""), noAmount))
    }

    //Fix 1 M9: search in resource ID is recognized by word
    @Test fun searchResourceIdOnWordBoundary() {
        val research = snap(el("@e1", "", listOf(0, 900, 800, 999), res = "com.x:id/research_input", editable = true, focused = true))
        assertEquals(IrrevAction.send, d.classify("phone_press_key", args("""{"key":"KEYCODE_ENTER"}"""), research)?.action)
        val camel = snap(el("@e1", "", listOf(0, 0, 800, 99), res = "com.x:id/etSearch", editable = true, focused = true))
        assertNull(d.classify("phone_press_key", args("""{"key":"KEYCODE_ENTER"}"""), camel))
    }

    // Repair of 2-1: Disaggregated amounts (paid amounts ¥ 39.90) are also included in context; total of one type is not numbered
    @Test fun splitAmountRowIsContext() {
        fun row(scrolled: Boolean) = snap(
            *listOfNotNull(
                if (scrolled) el("@e0", "", listOf(0, 0, 999, 999), clickable = false, scrollable = true) else null,
                el("@e1", "Payments made", listOf(0, 700, 200, 760), clickable = false),
                el("@e2", "¥", listOf(210, 700, 240, 760), clickable = false),
                el("@e3", "39.90", listOf(250, 700, 400, 760), clickable = false),
                el("@e4", "Confirm", listOf(500, 850, 999, 950)),
            ).toTypedArray(),
        )
        assertNotNull(d.classify("phone_tap", args("""{"ref":"@e4","snapshotId":"s1"}"""), row(false)))
        assertNotNull(d.classify("phone_tap", args("""{"ref":"@e4","snapshotId":"s1"}"""), row(true)))
        val noLabel = snap(
            el("@e2", "¥", listOf(210, 700, 240, 760), clickable = false),
            el("@e3", "39.90", listOf(250, 700, 400, 760), clickable = false),
            el("@e4", "Confirm", listOf(500, 850, 999, 950)),
        )
        assertNotNull(d.classify("phone_tap", args("""{"ref":"@e4","snapshotId":"s1"}"""), noLabel))
    }

    // Fix 2-2: The word introducing the payment method is not considered the payment panel; the new payment word only recognizes the button itself
    @Test fun paymentOptionAdsAreNotPaySheets() {
        val picker = snap(
            el("@e1", "Supporting flowers to pay for them", listOf(0, 600, 999, 660), clickable = false),
            el("@e2", "¥99.00", listOf(0, 700, 999, 760), clickable = false),
            el("@e3", "Sure", listOf(500, 850, 999, 950)),
        )
        assertEquals(IrrevAction.order, d.classify("phone_tap", args("""{"ref":"@e3","snapshotId":"s1"}"""), picker)?.action)
        val cod = snap(
            el("@e1", "Payment for goods delivered", listOf(0, 300, 999, 360), clickable = false),
            el("@e2", "¥99.00", listOf(0, 200, 999, 260), clickable = false),
            el("@e3", "Sure", listOf(500, 850, 999, 950)),
        )
        assertTrue(d.classify("phone_tap", args("""{"ref":"@e3","snapshotId":"s1"}"""), cod)?.action != IrrevAction.pay)
        // The balance on the top half of the page is not a payment panel
        val page = snap(
            el("@e1", "Account balance", listOf(0, 100, 999, 160), clickable = false),
            el("@e2", "¥99.00", listOf(0, 200, 999, 260), clickable = false),
            el("@e3", "Sure", listOf(500, 850, 999, 950)),
        )
        assertTrue(d.classify("phone_tap", args("""{"ref":"@e3","snapshotId":"s1"}"""), page)?.action != IrrevAction.pay)
        for (w in listOf("Full Centre", "Callback Full", "Living contributions", "The discount", "Paycode", "Cash entrance")) assertNull(w, d.matchName(w))
        for (w in listOf("Full Now", "Recognition of contributions", "Go pay the check", "Fill")) assertEquals(w, IrrevAction.pay, d.matchName(w))
    }

    // Words in the input box are not irreversible: empty search boxes, click word box, empty text tools; then submission is normal
    @Test fun editingTextInAFieldIsNeverIrreversible() {
        val field = el("@e1", "How do you restore the deleted chat record?", listOf(100, 100, 800, 160), editable = true)
        val s = snap(
            field,
            el("@e2", "Clear", listOf(810, 100, 880, 160)),
            el("@e3", "", listOf(740, 110, 790, 150), res = "com.app:id/iv_clear"),
            el("@e4", "Search", listOf(890, 100, 990, 160)),
            el("@e5", "Clear", listOf(100, 900, 300, 960)),
            el("@e6", "", listOf(700, 110, 735, 150)),
        )
        for (ref in listOf("@e1", "@e2", "@e3", "@e6")) {
            assertNull(ref, d.classify("phone_tap", args("""♪ "ref": "$ref", "snapshotId": "s1", "target": "Cleaning Search Box" ♪"""), s))
        }
        // Coordinates on empty key
        assertNull(d.classify("phone_tap", args("""{"x":845,"y":130}"""), s))
        // Empty text, type only, not return: no sentence
        assertFalse(d.needsCheck("phone_clear_text", args("""{"ref":"@e1","snapshotId":"s1"}""")))
        assertNull(d.classify("phone_type_text", args(""""ref": "@e1", "snapshotId": "s1", "text": "Delete""""), s))
        // The "Evacity" that's a long way from the input box is deleted
        assertEquals(IrrevAction.delete, d.classify("phone_tap", args("""{"ref":"@e5","snapshotId":"s1"}"""), s)?.action)
    }

    @Test fun namedSendInsideAnEditorStillCounts() {
        // The entire section of the web editing section is editable, sending the key painting inside: regular with a name
        val s = snap(el("@e1", "", listOf(0, 800, 999, 990), editable = true), el("@e2", "Send", listOf(850, 900, 990, 980)),
            el("@e3", "", listOf(700, 900, 840, 980), res = "com.app:id/btn_send"))
        assertEquals(IrrevAction.send, d.classify("phone_tap", args("""{"ref":"@e2","snapshotId":"s1"}"""), s)?.action)
        assertEquals(IrrevAction.send, d.classify("phone_tap", args("""{"ref":"@e3","snapshotId":"s1"}"""), s)?.action)
    }

    @Test fun browserInteractKeysAndDrags() {
        val tool = "web_interact"
        val s = snap(
            el("@e1", "Messages", listOf(0, 100, 999, 200), editable = true, focused = true),
            el("@e2", "Delete", listOf(800, 900, 990, 990)),
            el("@e3", "Slide payment", listOf(0, 500, 999, 600)),
            el("@e4", "Card", listOf(0, 300, 999, 400)),
        )
        for (k in listOf("Enter", "Control+Enter", "Shift+Return")) {
            assertTrue(k, d.needsCheck(tool, args("""{"action":"key","key":"$k"}""")))
            assertEquals(k, IrrevAction.send, d.classify(tool, args("""{"action":"key","key":"$k"}"""), s)?.action)
        }
        // Spaces on buttons and clicks; only typing in input boxes
        assertTrue(d.needsCheck(tool, args("""{"action":"key","key":"Space"}""")))
        assertNull(d.classify(tool, args("""{"action":"key","key":"Space"}"""), s))
        val onButton = snap(el("@e2", "Delete", listOf(800, 900, 990, 990), focused = true))
        assertEquals(IrrevAction.delete, d.classify(tool, args("""{"action":"key","key":"Space"}"""), onButton)?.action)
        // Activate key (in the form of car return, spaces with a modifier key) by point focus: the focus is stopped on "Delete" and the spaces in the input box are typed
        for (k in listOf("Shift+Space", "Control+Space", "Control+Enter")) {
            val a = args("""{"action":"key","key":"$k"}""")
            assertTrue(k, d.needsCheck(tool, a))
            assertEquals(k, IrrevAction.delete, d.classify(tool, a, onButton)?.action)
        }
        assertNull(d.classify(tool, args("""{"action":"key","key":"Shift+Space"}"""), s))
        // Focus, close, and focus on delete; key selects control only
        for (k in listOf("Tab", "Shift+Tab", "Escape", "ArrowDown", "End")) {
            assertNull(k, d.classify(tool, args("""{"action":"key","key":"$k"}"""), onButton))
        }
        // The key in the input box is edit
        for (k in listOf("Tab", "Escape", "Control+A", "ArrowDown", "d", "Backspace", "Delete", "Control+D")) {
            assertNull(k, d.classify(tool, args("""{"action":"key","key":"$k"}"""), s))
        }
        assertFalse(d.needsCheck(tool, args("""{"action":"key","key":"bogus"}""")))
    }

    @Test fun browserInteractSelectionKeysJudgedByTheControl() {
        val tool = "web_interact"
        fun ui(ref: String, role: String, name: String, b: List<Int>, focused: Boolean = false) =
            UiElement(ref, role, name, 0, 0, b, null, true, false, false, focused = focused)
        val list = snap(
            ui("@e1", "listbox", "Operation", listOf(0, 100, 999, 400), focused = true),
            ui("@e2", "option", "Archive", listOf(0, 100, 999, 200)),
            ui("@e3", "option", "Delete", listOf(0, 200, 999, 300)),
        )
        val radios = snap(
            ui("@e1", "radio", "Normal distribution", listOf(0, 100, 500, 200), focused = true),
            ui("@e2", "radio", "Immediate payment", listOf(500, 100, 999, 200)),
        )
        val city = snap(ui("@e1", "combobox", "Urban", listOf(0, 100, 999, 200), focused = true), ui("@e2", "button", "Delete", listOf(0, 500, 999, 600)))
        val button = snap(ui("@e1", "button", "Delete", listOf(0, 100, 999, 200), focused = true))
        for (k in listOf("ArrowDown", "ArrowUp", "Home", "End", "PageDown", "d", "Shift+D")) {
            val a = args("""{"action":"key","key":"$k"}""")
            assertEquals(k, IrrevAction.delete, d.classify(tool, a, list)?.action)
            assertEquals(k, IrrevAction.pay, d.classify(tool, a, radios)?.action)
            // The controls and the items they can choose are harmless
            assertNull(k, d.classify(tool, a, city))
        }
        // Buttons that are not selection controls will not be activated by arrow keys (the letters on the buttons are command keys, see browserInteractCommandKeys)
        for (k in listOf("ArrowDown", "ArrowUp", "Home", "End", "PageDown")) assertNull(k, d.classify(tool, args("""{"action":"key","key":"$k"}"""), button))
        // Select control: Focus, Close, with Ctrl letters not jump-in by first word
        for (k in listOf("Tab", "Escape", "Control+D")) assertNull(k, d.classify(tool, args("""{"action":"key","key":"$k"}"""), list))
    }

    @Test fun browserInteractCommandKeys() {
        val tool = "web_interact"
        fun ui(ref: String, name: String, b: List<Int>, focused: Boolean = false, keys: List<String> = emptyList()) =
            UiElement(ref, "button", name, 0, 0, b, null, true, false, false, focused = focused, keyShortcuts = keys)
        fun hit(k: String, s: ScreenSnapshot) = d.classify(tool, args("""{"action":"key","key":"$k"}"""), s)
        // Focus on elements: delete, drop, single letter numbers, Ctrl/Alt/Meta+ letters, all by point
        val onTrash = snap(ui("@e1", "Delete", listOf(0, 0, 999, 100), focused = true))
        val onCard = snap(ui("@e1", "Card", listOf(0, 0, 999, 100), focused = true))
        for (k in listOf("Delete", "Backspace", "d", "7", "Shift+D", "Control+D", "Alt+1", "Meta+Shift+K")) {
            assertTrue(k, d.needsCheck(tool, args("""{"action":"key","key":"$k"}""")))
            assertEquals(k, IrrevAction.delete, hit(k, onTrash)?.action)
            assertNull(k, hit(k, onCard))
        }
        // No Focus Elements (pages per se): Delete, Backpoint on the selected items on the page, block them all
        val page = snap(ui("@e1", "Card", listOf(0, 0, 999, 100)))
        assertEquals(Irreversible(IrrevAction.delete, "Delete:'s not clear"), hit("Delete", page))
        assertEquals(IrrevAction.delete, hit("Backspace", page)?.action)
        // Remaining Command Keys: Release without a statement
        for (k in listOf("d", "Control+K", "Alt+s")) assertNull(k, hit(k, page))
        // Page states shortcut: Press the control (aria-keyshortcuts, accesskey changed to Alt+)
        val declared = snap(
            ui("@e1", "Can not open message", listOf(0, 0, 999, 100), keys = listOf("Control+Shift+K", "#")),
            ui("@e2", "Send", listOf(0, 200, 999, 300), keys = listOf("Alt+s")),
            ui("@e3", "Refresh", listOf(0, 400, 999, 500), keys = listOf("r")),
        )
        assertEquals(IrrevAction.delete, hit("Shift+Control+K", declared)?.action)
        assertNull(hit("Control+K", declared))
        assertEquals(IrrevAction.send, hit("Alt+S", declared)?.action)
        assertNull(hit("r", declared))
        // Focus on harmless elements, but press the key that you declare to Send
        val focusedElsewhere = snap(ui("@e1", "Card", listOf(0, 0, 999, 100), focused = true), ui("@e2", "Send", listOf(0, 200, 999, 300), keys = listOf("Alt+s")))
        assertEquals(IrrevAction.send, hit("Alt+s", focusedElsewhere)?.action)
    }

    @Test fun browserInteractDragsAndSelects() {
        val tool = "web_interact"
        val s = snap(
            el("@e1", "Messages", listOf(0, 100, 999, 200), editable = true, focused = true),
            el("@e2", "Delete", listOf(800, 900, 990, 990)),
            el("@e3", "Slide payment", listOf(0, 500, 999, 600)),
            el("@e4", "Card", listOf(0, 300, 999, 400)),
        )
        // Drag to the deletion area, drag to "sliding payments"; to the blank space does not count
        assertEquals(Irreversible(IrrevAction.delete, "drag: Delete"),
            d.classify(tool, args("""{"action":"drag","ref":"@e4","snapshotId":"s1","toRef":"@e2"}"""), s))
        assertEquals(IrrevAction.pay, d.classify(tool, args("""{"action":"drag","ref":"@e3","snapshotId":"s1","toX":990,"toY":550}"""), s)?.action)
        assertEquals(IrrevAction.delete, d.classify(tool, args("""{"action":"drag","x":500,"y":350,"toX":900,"toY":950}"""), s)?.action)
        assertNull(d.classify(tool, args("""{"action":"drag","ref":"@e4","snapshotId":"s1","toX":500,"toY":700}"""), s))
        // Suspended
        assertFalse(d.needsCheck(tool, args("""{"action":"hover","ref":"@e2","snapshotId":"s1"}""")))
        // Drop-down selection is determined by pressing the drop-down box itself and the selected item.
        val form = snap(el("@e1", "Urban", listOf(0, 100, 999, 200)), el("@e2", "Submission mode", listOf(0, 300, 999, 400)), el("@e3", "Delete", listOf(0, 500, 999, 600)))
        assertTrue(d.needsCheck(tool, args(""""action": "select", "ref": "@e1", "snapshotId": "s1", "option": "Beijing"""")))
        assertNull(d.classify(tool, args(""""action": "select", "ref": "@e1", "snapshotId": "s1", "option": "Beijing""""), form))
        assertEquals(Irreversible(IrrevAction.delete, "option: delete account"),
            d.classify(tool, args("""♪ "action": "select", "ref": "@e1", "snapshotId": "s1", "option": "Delete the account" ♪"""), form))
        assertEquals(IrrevAction.delete, d.classify(tool, args("""{"action":"select","ref":"@e3","snapshotId":"s1","option":"x"}"""), form)?.action)
    }
}
