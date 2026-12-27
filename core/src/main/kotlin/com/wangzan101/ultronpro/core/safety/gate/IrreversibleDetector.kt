package com.wangzan101.ultronpro.core.safety.gate

import com.wangzan101.ultronpro.core.net.str
import com.wangzan101.ultronpro.core.screen.uistate.CdpKeys
import com.wangzan101.ultronpro.core.screen.uistate.KeyCombo
import com.wangzan101.ultronpro.core.screen.uistate.KeyModifier
import com.wangzan101.ultronpro.core.screen.uistate.ScreenDiagnosis
import com.wangzan101.ultronpro.core.screen.uistate.ElementContext
import com.wangzan101.ultronpro.core.screen.uistate.Hant
import com.wangzan101.ultronpro.core.screen.uistate.ScreenSnapshot
import com.wangzan101.ultronpro.core.screen.uistate.UiElement
import com.wangzan101.ultronpro.core.safety.gate.GateTarget
import com.wangzan101.ultronpro.core.safety.gate.IrrevAction
import com.wangzan101.ultronpro.core.screen.uistate.PressKeys
import com.wangzan101.ultronpro.core.tool.LOCATED_REF
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** [matched]: The text hit (button name, resource ID, target parameter, input box, or swipe start point). */
data class Irreversible(val action: IrrevAction, val matched: String)

/**
 * Write a pre-operation terminology back-and-forth: only recognize button names, enter/confirm keys, and horizontal list lines, without semantic understanding.
 * If the timing isn't accurate, it's better to intercept (model replenishes once request_confirmation and it continues), only submitting deliberately recognizes exactly equals.
 *
 * Screen read: [classify] snapshot is the last screen read to which ref belongs (if ref is absent, it is the most recent), and fresh is the screen reread at this moment.
 * Coordinates, press Enter, and slide to check fresh (only revert to snapshot if not read); ref Both are awarded, and any one is considered correct.
 */
object IrreversibleDetector {
    /**
     * If it appears in a name, it counts (short names or every paragraph in a name spelled together); But the first words are 'wait' or 'done',
     * Items followed by [STATUS_SUFFIXES] indicate order status or entry points (pending payment, payment successful, purchase record), and do not count.
     */
    val STRONG: Map<String, IrrevAction> = linkedMapOf(
        "Payment" to IrrevAction.pay, "Payment" to IrrevAction.pay, "Transfer" to IrrevAction.pay,
        "Delete" to IrrevAction.delete, "Withdraw" to IrrevAction.delete,
        "Place an order" to IrrevAction.order, "Purchase" to IrrevAction.order, "Settlement" to IrrevAction.order, "Closing the checkout" to IrrevAction.order,
        // Collecting money or closing orders: No payment, calculated as submission (external, not recoverable, but not payment)
        "Cancel the order" to IrrevAction.submit, "Confirm receipt" to IrrevAction.submit, "Refunds are issued" to IrrevAction.submit,
        "Forward" to IrrevAction.send,
    )
    private const val STRONG_MAX_LEN = 12
    private val STATUS_PREFIXES = listOf('\u5f85', '\u5df2')
    val STATUS_SUFFIXES = listOf("Success", "Record", "After-sales", "Details", "Method", "List", "Center", "entrance", "Code")

    /** These payment terms only recognize the button itself, or preceded by "Immediately," "Confirm," or "Go" ("Recharge Center," "Phone Top-up," "Discount Payment" are entry points and do not count). */
    val EXACT_PAY = listOf("Cash register", "Pay the bill", "Recharge", "Stored value", "Withdrawal", "and then turned out", "Tipping", "Payment", "Donations", "Donations")
    private val EXACT_PAY_PREFIXES = listOf("", "Immediately", "Confirm", "Go")

    /** Red envelopes only recognize the phrases on the button (the "WeChat red envelope" category is like bubbles in chats). */
    val RED_PACKET = listOf("Red envelopes", "Sending red envelopes", "Slip money into a red envelope")

    /** Chinese: equivalent to word, or starting with a word with only a few extra words (e.g., "send (1)"). */
    val PREFIX_WORDS: Map<IrrevAction, List<String>> = linkedMapOf(
        IrrevAction.send to listOf("Send", "Transmission", "Release", "Published"),
        IrrevAction.delete to listOf("Empty", "Remove", "Log out", "Exit the group chat"),
        IrrevAction.order to listOf("Submit an order"),
    )
    private const val PREFIX_SLACK = 4

    /** Equal words, or only punctuation followed by them ("comment (23)" and "reply 3" are entry and count, not counted). */
    val PUNCT_WORDS: Map<IrrevAction, List<String>> = linkedMapOf(IrrevAction.send to listOf("Comments", "Reply"))

    /** Equal to words, or prefixed with 'immediately' or 'confirm'; If the payable amount appears on the screen, it counts as an order; otherwise, it counts as submission (free reservations and registration are free). */
    val BOOKING_WORDS = listOf("Appointment", "Sign up")
    private val BOOKING_PREFIXES = listOf("", "Immediately", "Confirm")

    /** Only recognize exact equivalence: do not block cases like "submit search." */
    val SUBMIT_WORDS = listOf("Submit", "Confirm submission", "Send it out", "submit")

    /**
     * With one click, the user contacts others and submits an application button (clicking it sends the greeting message and resume to the recipient), counting as submission:
     * Equivalent to words, or preface with "immediately," "immediately," "one-click," "go," followed only by punctuation.
     * "Continue communication," "Delivered," "Communication records," "Contact customer service," "Contact Us," "Private messages," and "Messages" do not count: they are existing conversations, records, or customer service pages,
     * Or just open the message writing area (the actual message sent is sent later).
     */
    val CONTACT_WORDS = listOf(
        "Communication", "Say hello", "Say hello", "Start a chat", "Initiate communication", "Contact TA", "Contact him", "Contact her", "Contact the other party",
        "Delivery", "Submit your resume", "Submit your resume", "Apply for a job",
    )
    private val CONTACT_PREFIXES = listOf("", "Immediately", "Right away", "One click", "Go")
    /** "Application" itself is too broad (requesting refunds, applying for permissions): only these are the terms. */
    val APPLY_WORDS = listOf("Apply now", "One-click application", "Apply for positions", "Apply for positions", "Apply for the position")
    /** English: The entire name should be as follows (case-insensitive, merging spaces, removing the final punctuation); Individual Apply (filter panel applications), Contact, and Message do not count. */
    val CONTACT_ENGLISH = listOf(
        "say hi", "say hello", "send greeting", "apply now", "easy apply", "quick apply", "apply for this job", "apply to this job",
        "submit application", "contact now", "contact recruiter", "contact employer", "contact seller", "contact host", "contact owner",
        "contact landlord", "contact agent",
    )

    /** English: Names start with this word (according to word boundaries, case-indispherent), with no length limit, such as "Send message" or "Delete conversation." */
    val ENGLISH: Map<String, IrrevAction> = linkedMapOf(
        "send" to IrrevAction.send, "post" to IrrevAction.send, "reply" to IrrevAction.send,
        "pay" to IrrevAction.pay, "donate" to IrrevAction.pay,
        "delete" to IrrevAction.delete, "remove" to IrrevAction.delete, "clear all" to IrrevAction.delete,
        "place order" to IrrevAction.order, "buy now" to IrrevAction.order, "checkout" to IrrevAction.order,
    )

    /** Pop-ups and general confirmations on the bottom panel: only count when there are strong words or amounts on the same screen. */
    val GENERIC = listOf("Confirm", "Confirm", "ok", "Done", "confirm")
    private val AMOUNT = Regex("[\u00a5\uffe5$\uff04]\\s*\\d|\\d+(\\.\\d+)?\\s*\u5143")
    /** Amounts containing these words are summed and count as context regardless of whether they are in the scrollable area. */
    val TOTAL_LABELS = listOf("\u5408\u8ba1", "\u5b9e\u4ed8", "\u5e94\u4ed8", "\u603b\u8ba1")
    /** When the amount appears on the same screen, these words indicate the payment panel (payment method, cashier, security verification). */
    val PAY_SHEET_WORDS = listOf("\u652f\u4ed8\u65b9\u5f0f", "\u4ed8\u6b3e\u65b9\u5f0f", "\u652f\u4ed8\u5b9d", "\u94f6\u884c\u5361", "\u6536\u94f6\u53f0", "\u514d\u5bc6")
    /** These words are also common on regular pages (account balance, login password): only on the lower half of the screen if there are confirm/pay buttons in the same area, which count as the payment panel. */
    val WEAK_PAY_SHEET_WORDS = listOf("Balance", "Password", "Fingerprints", "Change")
    /** Text introducing the payment method (commonly seen on product pages and specification panels), not a payment action, removed first, then judged. */
    private val PAYMENT_ADS = Regex("\u652f\u6301[^\\s\uff0c,\u3002]{0,8}?(?:\u4ed8\u6b3e|\u652f\u4ed8)|\u8d27\u5230\u4ed8\u6b3e|\u5148\u7528\u540e\u4ed8|\u82b1\u5457|\u5206\u671f|\u4ed8\u6b3e\u65b9\u5f0f\u8bf4\u660e")
    /** When these order buttons appear on the page, it is the product page or specification panel: do not judge by the payment panel words. */
    private val ORDER_CONTEXT = listOf("\u7acb\u5373\u8d2d\u4e70", "\u52a0\u5165\u8d2d\u7269\u8f66", "\u7acb\u5373\u4e0b\u5355")
    /** From 0 to 999, the area below this line is the bottom area of the screen (payment panel, bottom pop-up layer). */
    private const val BOTTOM_REGION = 500
    private val PAY_SHEET_ENGLISH = Regex("(?<![A-Za-z0-9_])(pay|payment|checkout total)(?![A-Za-z0-9_])", RegexOption.IGNORE_CASE)

    /** Remove it from the name first, then judge the strong word: the payment method option is not the payment action. */
    val EXCLUDED = listOf("\u652f\u4ed8\u5b9d", "\u652f\u4ed8\u65b9\u5f0f", "\u652f\u4ed8\u8bbe\u7f6e")

    /** Financial business terms immediately follow the full professional term and end at the word boundary: "Paying product managers" is not payment, and "paying engineers' salaries" is still treated as payment. */
    private val FINANCIAL_JOB = Regex(
        "(\u652f\u4ed8|\u4ed8\u6b3e|\u8f6c\u8d26|\u7ed3\u7b97)(?:\u4ea7\u54c1(?:\u7ecf\u7406|\u603b\u76d1)|(?:\u7814\u53d1|\u5f00\u53d1|\u6d4b\u8bd5|\u8fd0\u7ef4)?\u5de5\u7a0b\u5e08|\u67b6\u6784\u5e08|\u8fd0\u8425(?:\u7ecf\u7406|\u4e13\u5458)?|\u4e13\u5458|\u4f1a\u8ba1)(?![\\p{L}\\p{N}])",
    )
    private val JOB_ACTION_CUES = listOf("\u8bf7", "\u786e\u8ba4", "\u786e\u5b9a", "\u7acb\u5373", "\u9a6c\u4e0a", "\u73b0\u5728", "\u53bb", "\u70b9\u51fb", "\u70b9\u6b64", "\u6ed1\u52a8", "\u7ee7\u7eed", "\u5b8c\u6210", "\u4e00\u952e", "\u540c\u610f", "\u63d0\u4ea4", "\u7ed9", "\u5411", "\u4e3a")
    private val JOB_PAYMENT_DETAILS = listOf("Salary", "Salary", "Compensation", "Salary", "Fees", "Service charge", "Handling fee", "Labor expenses", "Reward", "Payment")

    /** Resource IDs are specified as _ - . Words separated from the hump; submit, post are not here (too common in resource IDs). */
    private val RESOURCE_WORDS: Map<String, IrrevAction> = mapOf(
        "send" to IrrevAction.send, "reply" to IrrevAction.send,
        "pay" to IrrevAction.pay,
        "delete" to IrrevAction.delete, "remove" to IrrevAction.delete,
        "checkout" to IrrevAction.order,
    )

    /** Only if the input box is clearly a search box does it not count as sending; in other input boxes, press Enter and always block it as send. Look for these words in the prompt, search by word in the resource ID. */
    private val SEARCH_FIELD = listOf("search", "Search", "Search")
    private val SEARCH_BUTTONS = setOf("Search", "Search", "search")

    private const val KEY_ENTER = 66
    private const val KEY_NUMPAD_ENTER = 160
    private const val KEY_DPAD_CENTER = 23
    private const val KEY_SPACE = 62
    private const val KEY_DEL = 67
    private const val KEY_FORWARD_DEL = 112
    private val ACTIVATING_KEYS = setOf(KEY_ENTER, KEY_NUMPAD_ENTER, KEY_DPAD_CENTER, KEY_SPACE)

    /** Horizontal swipe exceeds the screen width ratio (0–999), starting from the list row, and pressing "Swipe to delete" counts. */
    private const val SWIPE_DELETE_MIN = 400
    /** The width exceeds this (0–999) dotable element calculation list row. */
    private const val ROW_MIN_WIDTH = 600
    /** Elements higher than this (0–999) are not considered "same line" (container, large text blocks). */
    private const val ROW_MAX_HEIGHT = 150
    /** Scrollable zones shorter than this (0–999) are counted as carousels. */
    private const val CAROUSEL_MAX_HEIGHT = 400

    /** The name of the "Clear" button next to the input box (remove spaces and lowercase). */
    private val FIELD_CLEAR_WORDS = setOf("Empty", "Clear", "Clear the input", "Clear the input", "Clear the search", "Clear search", "Clear content", "Clear content",
        "clear", "cleartext", "clearsearch", "clearquery", "×", "✕", "x")
    /** The clear key is at most this far from the left and right sides of the input box (0–999). */
    private const val FIELD_NEAR = 80

    // What to judge and what to use is declared by the tool ([GateTarget], only the External tool has it); Returning, clearing input boxes, opening the app will not submit anything, no judgment
    /** Keys to change the middle item: arrow keys, Home/End, Page Turn. */
    private val SELECTION_KEYS = setOf(19, 20, 21, 22, 122, 123, 92, 93)
    /** Controls that may trigger page actions (onchange submission) when the selected item is changed. */
    private val SELECTION_ROLES = setOf("combobox", "listbox", "option", "radio", "radiogroup", "menu", "menubar", "menuitem",
        "menuitemradio", "menuitemcheckbox", "tree", "treeitem")
    private val OPTION_ROLES = setOf("option", "radio", "menuitem", "menuitemradio", "menuitemcheckbox", "treeitem")

    /** Should I judge this call (only read the screen if it does). */
    fun needsCheck(target: GateTarget?, args: JsonObject): Boolean = when (target) {
        // Upload key file controls, same as clicking them
        GateTarget.Tap, GateTarget.FileControl -> true
        // Typing and driving back to the car when annotated; When typing upward on a single point, that click is also considered (the click may be a send type button).
        GateTarget.Enter -> bool(args, "pressEnter") || atPoint(args)
        GateTarget.Key -> key(args) in ACTIVATING_KEYS
        GateTarget.Swipe -> horizontal(args) != null
        // All interactions on the webpage that trigger submissions are judged: each key combination presses focus, dragging to set start and end points (swipe to pay, drag into deletion area),
        // Dropdown selection and the item you check (the page may be submitted after a single change); Hover will not commit
        GateTarget.Interact -> when (args.str("action")) {
            "key" -> combo(args) != null
            "drag", "select" -> true
            // Clicking the "Confirm" button on the page may mean submitting (confirm deletion, confirm payment): follow the word in the box; Cancellation is not adjudicated
            "dialog" -> args.str("answer") == "accept"
            else -> false
        }
        null -> false
    }

    /** null = not an irreversible operation. */
    fun classify(target: GateTarget?, args: JsonObject, snapshot: ScreenSnapshot?, fresh: ScreenSnapshot? = null): Irreversible? {
        if (!needsCheck(target, args)) return null
        return when (target) {
            GateTarget.Tap, GateTarget.FileControl -> tapHit(args, snapshot, fresh)
            GateTarget.Enter -> (if (atPoint(args)) tapHit(args, snapshot, fresh) else null)
                ?: if (bool(args, "pressEnter")) enterHit(args, snapshot, fresh ?: snapshot, KEY_ENTER) else null
            GateTarget.Key -> enterHit(args, snapshot, fresh ?: snapshot, key(args)!!)
            GateTarget.Swipe -> swipeHit(args, fresh ?: snapshot)
            GateTarget.Interact -> when (args.str("action")) {
                "key" -> comboHit(args, snapshot, fresh ?: snapshot)
                "select" -> selectHit(args, snapshot, fresh)
                "dialog" -> dialogHit(fresh ?: snapshot)
                else -> dragHit(args, snapshot, fresh)
            }
            null -> null
        }
    }

    private fun combo(args: JsonObject) = args.str("key")?.let(CdpKeys::parseCombo)

    /** Typing gives a point (coordinates, or the @vN before replacing with coordinates), not an element in the tree. */
    private fun atPoint(args: JsonObject) = args["x"] != null || args.str("ref")?.let(LOCATED_REF::matches) == true

    /**
     * Determine what the key combination can do to focus on:
     * Press Enter and space (with or without modifier keys) to activate focus. Press press_key Enter/Space rules (just like clicking it, spaces in the input box indicate typing);
     * Arrow keys, Home/End, and page turn will change the selected item, but only when the focus is on selecting a type control. Judge by the control and its selectable item (same as select);
     * When the focus is not in the input box, the page may use delete, backspace, single alphanumeric characters, Ctrl/Alt/Meta + alphanumeric commands: click on an element to judge it
     * (Letters on selectable controls are selected by the initial character, judged by controls and options); When the focus is on the page itself (without a focus element), delete or backspace blocks,
     * Other command keys only determine which control shortcut the control is when the page specifies which shortcut (aria-keyshortcuts, accesskey);
     * Tab, Escape, etc. only move focus or close; the input box button is edit, but none are affected.
     */
    private fun comboHit(args: JsonObject, snapshot: ScreenSnapshot?, s: ScreenSnapshot?): Irreversible? {
        val combo = combo(args)!!
        val code = combo.key.androidKeyCode
        if (code == KEY_ENTER || code == KEY_SPACE) return enterHit(args, snapshot, s, code)
        val screen = s ?: snapshot ?: return null
        val focused = screen.elements.firstOrNull { it.focused }
        if (focused?.editable == true) return null
        // Select the key on the control to change the selected item (arrow keys, press the initial character to jump), then press the control and the items it can select
        fun selection(e: UiElement) = selectionTargets(e, screen).firstNotNullOfOrNull { elementHit(it, screen) }
        if (code in SELECTION_KEYS) return focused?.takeIf { it.role in SELECTION_ROLES }?.let(::selection)
        val deleting = code == KEY_DEL || code == KEY_FORWARD_DEL
        val printable = combo.key.text != null && combo.key.text != " "
        if (!deleting && !printable) return null
        val typeAhead = printable && combo.modifiers.all { it == KeyModifier.Shift }
        if (focused != null) {
            val own = if (typeAhead && focused.role in SELECTION_ROLES) selection(focused) else elementHit(focused, screen)
            return own ?: declaredHit(combo, screen)
        }
        if (deleting) return Irreversible(IrrevAction.delete, "${combo.key.key}: Focus unknown")
        return declaredHit(combo, screen)
    }

    /** The page declares the controls for this key combination (aria-keyshortcuts, accesskey), and click it to judge. */
    private fun declaredHit(combo: KeyCombo, s: ScreenSnapshot): Irreversible? = s.elements
        .filter { e -> e.keyShortcuts.any { sameCombo(CdpKeys.parseCombo(it), combo) } }
        .firstNotNullOfOrNull { elementHit(it, s) }

    private fun sameCombo(a: KeyCombo?, b: KeyCombo) = a != null && a.key.code == b.key.code && a.modifiers.toSet() == b.modifiers.toSet()

    /** Select class controls and the items they can select: options within the control. When the focus is on options, there are other options of the same category (radio groups, menus). */
    private fun selectionTargets(focused: UiElement, s: ScreenSnapshot): List<UiElement> {
        val inside = s.elements.filter { it !== focused && it.role in OPTION_ROLES && inside(it, focused) }
        val peers = if (focused.role in OPTION_ROLES) s.elements.filter { it !== focused && it.role == focused.role } else emptyList()
        return listOf(focused) + inside + peers
    }

    /** Confirm page pop-ups: Characters in the pop-up boxes are judged by button names (the general "confirm" depends on the context on the same screen), then the strong words in the entire sentence are judged. */
    private fun dialogHit(s: ScreenSnapshot?): Irreversible? {
        val message = s?.web?.dialog?.message?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val action = matchName(message, s) ?: message.split(Regex("[\\s\uff0c,\u3002.\uff01!\uff1f?\uff1a:\uff1b;]+")).firstNotNullOfOrNull { strong(it) } ?: return null
        return Irreversible(action, "dialog:${message.take(40)}")
    }

    /** Dropdown selection: Press the dropdown box to judge, and the selected item's text is labeled by the button. */
    private fun selectHit(args: JsonObject, snapshot: ScreenSnapshot?, fresh: ScreenSnapshot?): Irreversible? {
        tapHit(args, snapshot, fresh)?.let { return it }
        val option = args.str("option") ?: return null
        return matchName(option, fresh ?: snapshot)?.let { Irreversible(it, "option:${option.trim()}") }
    }

    /** The start and end points of dragging are determined by one click each (the number shares snapshotId). */
    private fun dragHit(args: JsonObject, snapshot: ScreenSnapshot?, fresh: ScreenSnapshot?): Irreversible? {
        fun end(ref: String, x: String, y: String) = buildJsonObject {
            val r = args.str(ref)
            if (r != null) {
                put("ref", r)
                args.str("snapshotId")?.let { put("snapshotId", it) }
            } else {
                args[x]?.let { put("x", it) }
                args[y]?.let { put("y", it) }
            }
        }
        return listOf(end("ref", "x", "y"), end("toRef", "toX", "toY")).firstNotNullOfOrNull { tapHit(it, snapshot, fresh) }
            ?.let { it.copy(matched = "drag:${it.matched}") }
    }

    /**
     * This screen is the payment page or payment panel: it may have words like payment confirmation or payment password, or it may show a amount and resemble a payment panel
     * (Product pages and specifications panels are not included.) Return the basis for the hit; Not null.
     */
    fun paymentPage(s: ScreenSnapshot): String? {
        ScreenDiagnosis.paymentText(s.elements.map { it.name })?.let { return it }
        val shown = s.elements.filter { !it.editable && !it.hint }
        val amount = shown.any { e -> TOTAL_LABELS.any { it in Hant.fold(e.name) } || AMOUNT.containsMatchIn(rowText(e, shown)) }
        return if (amount && paySheet(shown)) "payment sheet with an amount" else null
    }

    /**
     * Does this screen have a payable amount context linked to the action: total/actual payment/payable/total, or a payment page with amount, or a payment panel.
     * Prices, benefits, and ranges listed separately are just page content; Clearly specify that payment and order actions do not go through this process; the transaction is always based on the amount.
     */
    fun hasPayableAmount(s: ScreenSnapshot): Boolean {
        val shown = s.elements.filter { !it.editable && !it.hint }
        val amount = shown.any { AMOUNT.containsMatchIn(rowText(it, shown)) }
        if (!amount) return false
        return shown.any { e -> TOTAL_LABELS.any { it in Hant.fold(e.name) } } ||
            ScreenDiagnosis.paymentText(shown.map { it.name }) != null || paySheet(shown)
    }

    /** Clicking cannot find which element is used (missing screen reading, numbering not belonging to this screen, no element at coordinates); Used to record operations and leave traces. */
    fun unresolved(target: GateTarget?, args: JsonObject, snapshot: ScreenSnapshot?, fresh: ScreenSnapshot? = null): Boolean =
        target == GateTarget.Tap && tapTargets(args, snapshot, fresh).isEmpty()

    /**
     * Button names match word lists; [screen] When given, the general "confirm/confirm" option checks whether there are any strong words or amounts on the same screen.
     * [hit] is the element being tapped (when known): the amount in the rollable area is only counted if the element being clicked is not in that area.
     */
    fun matchName(name: String, screen: ScreenSnapshot? = null, hit: UiElement? = null): IrrevAction? {
        val raw = Hant.fold(name).trim()
        if (raw.isEmpty()) return null
        val n = raw.filterNot(Char::isWhitespace).lowercase()
        if (n in SUBMIT_WORDS) return IrrevAction.submit
        if (contacts(raw)) return IrrevAction.submit
        if (n in RED_PACKET) return IrrevAction.pay
        if (EXACT_PAY.any { w -> EXACT_PAY_PREFIXES.any { n == it + w } }) return IrrevAction.pay
        strong(raw)?.let { return it }
        for ((action, words) in PREFIX_WORDS) for (w in words) {
            if (n.startsWith(w) && n.length <= w.length + PREFIX_SLACK) return action
        }
        for ((action, words) in PUNCT_WORDS) for (w in words) {
            if (n.startsWith(w) && n.drop(w.length).none { it.isLetterOrDigit() }) return action
        }
        // Reservation and registration: Only the amount payable on the screen counts as an order (payment required); free payments count as submission
        if (BOOKING_WORDS.any { w -> BOOKING_PREFIXES.any { n == it + w } }) {
            return if (screen != null && hasPayableAmount(screen)) IrrevAction.order else IrrevAction.submit
        }
        val lower = raw.lowercase()
        for ((w, action) in ENGLISH) {
            if (lower.startsWith(w) && lower.getOrNull(w.length)?.isLetter() != true) return action
        }
        if (screen != null && n.trimEnd { !it.isLetterOrDigit() } in GENERIC) return contextAction(screen, hit)
        return null
    }

    /** The name is the button to contact others and apply (see [CONTACT_WORDS]). */
    private fun contacts(raw: String): Boolean {
        val n = raw.filterNot(Char::isWhitespace).lowercase().trimEnd { !it.isLetterOrDigit() }
        if (n in APPLY_WORDS || CONTACT_WORDS.any { w -> CONTACT_PREFIXES.any { n == it + w } }) return true
        val e = raw.lowercase().trim().trimEnd { !it.isLetterOrDigit() }.replace(Regex("\\s+"), " ")
        return e in CONTACT_ENGLISH
    }

    /**
     * Only remove the business word from the professional phrase; the other actions continue to be judged; Do not exempt entire elements, resource IDs, or apps.
     * Recognize word boundaries before removing blanks/segments, so that "Payment Product Manager Beijing" does not re-hit and does not treat "Payment Engineer" as a profession.
     * If the current tag has a clear amount, a preceding prompt, or a salary/expense following the tag, conservatively keep it; Salaries of other elements on the same screen do not affect the job title.
     */
    private fun withoutFinancialJobTerms(label: String): String {
        if (AMOUNT.containsMatchIn(label)) return label
        return FINANCIAL_JOB.replace(label) { match ->
            val before = label.substring(0, match.range.first).filterNot(Char::isWhitespace)
            val after = label.substring(match.range.last + 1).dropWhile { !it.isLetterOrDigit() }
            if (JOB_ACTION_CUES.any { it in before } || JOB_PAYMENT_DETAILS.any { after.startsWith(it) }) match.value
            else match.value.drop(match.groupValues[1].length)
        }
    }

    /** Short names, whether overall or spelled, contain strong words in every paragraph; First, remove terms like business and payment methods from the profession. */
    private fun strong(label: String): IrrevAction? {
        val folded = withoutFinancialJobTerms(Hant.fold(label))
        for (p in listOf(folded) + folded.split(Regex("\\s+"))) {
            var t = p.filterNot(Char::isWhitespace).replace(PAYMENT_ADS, "")
            EXCLUDED.forEach { t = t.replace(it, "") }
            if (t.isEmpty() || t.length > STRONG_MAX_LEN) continue
            STRONG.entries.firstOrNull { (w, _) -> occurrences(t, w).any { actionAt(t, w, it) } }?.let { return it.value }
        }
        return null
    }

    private fun occurrences(t: String, w: String) = generateSequence(t.indexOf(w).takeIf { it >= 0 }) { i -> t.indexOf(w, i + 1).takeIf { it >= 0 } }

    /** This is an action, not a state: the front part is not "waiting" or "already speaking," and the following part (skipping punctuation) is not a state word. */
    private fun actionAt(t: String, w: String, i: Int): Boolean {
        if (i > 0 && t[i - 1] in STATUS_PREFIXES) return false
        val rest = t.substring(i + w.length).dropWhile { !it.isLetterOrDigit() }
        return STATUS_SUFFIXES.none { rest.startsWith(it) }
    }

    /**
     * Context on the same screen (pop-up, bottom panel): Cancellations and refunds are the same (confirmation box for the free step); If there is a payment term, it means payment;
     * Otherwise, the first non-order type strong word (e.g., delete confirmation box);
     * If there is a payment amount and the same screen includes payment method, cashier, or password verification (or any length of a section containing payment/payment), it is also payment;
     * Otherwise, if there is a word or amount, click to place an order (the consent to the order must match the amount shown on the screen, see [ConfirmationGate]); If none exist, then it's not.
     * Amount: Total Category 1 total; Other amounts are in the scrollable area but the clicked element is not in that area (filter panel price tiers, product lists).
     */
    private fun contextAction(screen: ScreenSnapshot, hit: UiElement?): IrrevAction? {
        val found = screen.elements.mapNotNull { strong(it.name) }
        if (IrrevAction.submit in found) return IrrevAction.submit
        if (IrrevAction.pay in found) return IrrevAction.pay
        found.firstOrNull { it != IrrevAction.order }?.let { return it }
        val shown = screen.elements.filter { !it.editable && !it.hint }
        val scrollables = screen.elements.filter { it.scrollable }
        val amount = shown.any { e ->
            // Total of one type of text (the amount may be split into later paragraphs or may not have been loaded yet); Others are grouped into whole lines to identify the amount
            TOTAL_LABELS.any { it in Hant.fold(e.name) } ||
                (AMOUNT.containsMatchIn(rowText(e, shown)) && scrollables.none { s -> inside(e, s) && hit != null && !inside(hit, s) })
        }
        if (amount && paySheet(shown)) return IrrevAction.pay
        return if (IrrevAction.order in found || amount) IrrevAction.order else null
    }

    /**
     * The screen with the amount resembles a payment panel: payment method, cashier, password verification, or any length of a section with payment/payment
     * (First, remove introductions like "supporting Huabei payment" and "cash on delivery"); The page states that buy now or add to cart is not judged by these criteria.
     * Balance, password, fingerprint, and change only count on the lower half of the screen, and if there are confirmation/payment buttons on the lower half.
     */
    private fun paySheet(shown: List<UiElement>): Boolean {
        if (shown.any { e -> ORDER_CONTEXT.any { it in Hant.fold(e.name).filterNot(Char::isWhitespace) } }) return false
        val bottomButton = shown.any { b ->
            b.clickable && top(b) >= BOTTOM_REGION && withoutFinancialJobTerms(Hant.fold(b.name)).filterNot(Char::isWhitespace).lowercase().let { n ->
                n.trimEnd { !it.isLetterOrDigit() } in GENERIC || "Payment" in n || "Payment" in n
            }
        }
        return shown.any { e ->
            val t = withoutFinancialJobTerms(Hant.fold(e.name)).filterNot(Char::isWhitespace).replace(PAYMENT_ADS, "")
            PAY_SHEET_WORDS.any { it in t } || PAY_SHEET_ENGLISH.containsMatchIn(e.name) ||
                listOf("Payment", "Payment").any { w -> occurrences(t, w).any { actionAt(t, w, it) } } ||
                (bottomButton && top(e) >= BOTTOM_REGION && WEAK_PAY_SHEET_WORDS.any { it in t })
        }
    }

    /**
     * Starting from [start], the same line and the paragraphs to its right are joined in horizontal order ("Actual payment | ¥ | 39.90」)。
     * Same row: Both vertical centers fall between the top and bottom of the other, so the large container on the screen won't merge other rows.
     */
    internal fun rowText(start: UiElement, elements: List<UiElement>): String {
        if (start.bounds.size != 4) return start.name
        fun cy(e: UiElement) = (e.bounds[1] + e.bounds[3]) / 2
        val row = elements.filter { e ->
            e !== start && e.bounds.size == 4 && e.bounds[0] >= start.bounds[0] &&
                cy(e) in start.bounds[1]..start.bounds[3] && cy(start) in e.bounds[1]..e.bounds[3]
        }.sortedBy { it.bounds[0] }
        return start.name + row.joinToString("") { it.name.filterNot(Char::isWhitespace) }
    }

    private fun top(e: UiElement) = if (e.bounds.size == 4) e.bounds[1] else 0

    internal fun matchResource(id: String): IrrevAction? = resourceWords(id).firstNotNullOfOrNull { RESOURCE_WORDS[it] }

    /** Resource IDs are specified as _ - . A word formed by breaking down the hump of the hump. */
    private fun resourceWords(id: String): List<String> =
        id.substringAfterLast('/').replace(Regex("([a-z0-9])([A-Z])"), "$1_$2").lowercase().split('_', '-', '.')

    /**
     * Changing the text in the input box itself does not submit anything: click the input box (just focus, the text inside is the input content), click the unnamed small icon inside the box
     * (Clear ×, voice) or clear keys, or buttons adjacent to the box, on the same line, or named as 'Clear' or similar buttons, are all editing. Submission is followed by press Enter, send, and search.
     */
    internal fun editsField(e: UiElement, s: ScreenSnapshot): Boolean {
        if (e.editable) return true
        if (NumericKeypadEditing.edits(e, s)) return true
        if (e.bounds.size != 4) return false
        val fields = s.elements.filter { it.editable && it.bounds.size == 4 && it !== e }
        val n = Hant.fold(e.name).filterNot(Char::isWhitespace).lowercase()
        val clears = n in FIELD_CLEAR_WORDS || e.resourceId?.let { r -> "clear" in resourceWords(r) } == true
        // Small icons without names in the box (clear ×, voice): Resource IDs cannot be specified as sends and only count as edits; Buttons with names (such as "Send" in the webpage editing area) will be handled as usual
        val bareIcon = n.isEmpty() && e.resourceId?.let(::matchResource) == null
        if ((clears || bareIcon) && fields.any { inside(e, it) }) return true
        if (!clears) return false
        val cy = (e.bounds[1] + e.bounds[3]) / 2
        return fields.any { f -> cy in f.bounds[1]..f.bounds[3] && e.bounds[0] >= f.bounds[0] - FIELD_NEAR && e.bounds[0] <= f.bounds[2] + FIELD_NEAR }
    }

    private fun elementHit(e: UiElement, s: ScreenSnapshot): Irreversible? {
        for (x in withChildren(e, s)) {
            if (editsField(x, s)) continue
            matchName(x.name, s, x)?.let { return Irreversible(it, x.name.trim()) }
            x.resourceId?.let { r -> matchResource(r)?.let { return Irreversible(it, r) } }
        }
        return null
    }

    private fun tapHit(args: JsonObject, snapshot: ScreenSnapshot?, fresh: ScreenSnapshot?): Irreversible? {
        val targets = tapTargets(args, snapshot, fresh)
        // Click the input box or its clear key: edit, ignoring the target written by the model ("clear search box").
        if (targets.isNotEmpty() && targets.all { (e, s) -> editsField(e, s) }) return null
        for ((e, s) in targets) elementHit(e, s)?.let { return it }
        // Coordinate points with unnamed elements (self-drawn interfaces, unnamed icons, points found in the image often look like this): judge by text on the same line
        if (args.str("ref") == null && targets.all { (e, s) -> withChildren(e, s).all { it.name.isBlank() } }) {
            val s = fresh ?: snapshot
            val y = num(args, "y")
            if (s != null && y != null) rowHit(s, y)?.let { return it }
        }
        // If the element cannot be found or the icon has no text, the target written by the model itself also counts;
        // The points found in the diagram are also judged similarly to the original text (text) and the characters seen by the model
        return listOf("target", "text", "seen").firstNotNullOfOrNull { k ->
            args.str(k)?.let { t -> matchName(t, fresh ?: snapshot)?.let { Irreversible(it, t.trim()) } }
        }
    }

    /**
     * Click the element you are doing (along with the screen it is on): ref → the element in the original reading screen, plus the element currently at its center;
     * Coordinate → is the smallest pointable element at that point at this moment.
     */
    private fun tapTargets(args: JsonObject, snapshot: ScreenSnapshot?, fresh: ScreenSnapshot?): List<Pair<UiElement, ScreenSnapshot>> {
        val ref = args.str("ref")
        if (ref != null) {
            val s = snapshot?.takeIf { it.snapshotId == args.str("snapshotId") } ?: return emptyList()
            val e = s.elements.firstOrNull { it.ref == ref } ?: return emptyList()
            val now = fresh?.let { f -> center(e)?.let { (x, y) -> at(f, x, y) }?.let { it to f } }
            return listOfNotNull(e to s, now)
        }
        val s = fresh ?: snapshot ?: return emptyList()
        val x = num(args, "x") ?: return emptyList()
        val y = num(args, "y") ?: return emptyList()
        return listOfNotNull(at(s, x, y)?.let { it to s })
    }

    /** Does the name of the short element (text or button in a line) that vertically spans [y] contain an irreversible word? */
    private fun rowHit(s: ScreenSnapshot, y: Int): Irreversible? =
        rowElements(s, y).filterNot { editsField(it, s) }.firstNotNullOfOrNull { e -> matchName(e.name, s, e)?.let { Irreversible(it, e.name.trim()) } }

    private fun rowElements(s: ScreenSnapshot, y: Int) = s.elements
        .filter { it.name.isNotBlank() && !it.editable && it.bounds.size == 4 && y in it.bounds[1]..it.bounds[3] && height(it) <= ROW_MAX_HEIGHT }

    private fun at(s: ScreenSnapshot, x: Int, y: Int): UiElement? {
        val under = s.elements.filter { contains(it, x, y) }
        return under.filter { it.clickable }.minByOrNull(::area) ?: under.minByOrNull(::area)
    }

    /** Clickable containers without names are judged together with the unclickable text sub-elements that fall within it; Non-clickable blank nodes (such as the root of the entire screen) are not expanded. */
    private fun withChildren(e: UiElement, s: ScreenSnapshot): List<UiElement> {
        if (e.name.isNotBlank() || !e.clickable) return listOf(e)
        return listOf(e) + s.elements.filter { it !== e && !it.clickable && it.name.isNotBlank() && inside(it, e) }
    }

    /**
     * Enter, confirm, and space act on focus: when focus is an input box, unless it is clearly a search box, always count as send (spaces are only for typing, not counted);
     * When the focus is on a button, judgment is based on words; When you can't see where the focus is, the input box on the screen is all search boxes before you let it go; otherwise, it counts as a hit.
     * type_text When you give a ref, that input box is used. The "Search" Enter key type in the input method cannot be read and is not validated.
     */
    private fun enterHit(args: JsonObject, snapshot: ScreenSnapshot?, s: ScreenSnapshot?, key: Int): Irreversible? {
        val keyName = if (key == KEY_SPACE) "Space" else "Enter"
        val ref = args.str("ref")
        val field = if (ref == null) null
        else snapshot?.takeIf { it.snapshotId == args.str("snapshotId") }?.elements?.firstOrNull { it.ref == ref }
        val focused = field ?: s?.elements?.firstOrNull { it.focused }
        if (focused != null) {
            if (focused.editable) {
                if (key == KEY_SPACE || isSearch(focused, s ?: snapshot)) return null
                return Irreversible(IrrevAction.send, "$keyName:${label(focused)}")
            }
            return (s ?: snapshot)?.let { elementHit(focused, it) }
        }
        val fields = s?.elements?.filter { it.editable }.orEmpty()
        if (fields.isNotEmpty() && fields.all { isSearch(it, s) }) return null
        return Irreversible(IrrevAction.send, "$keyName: Focus unknown")
    }

    /**
     * Search box recognition by element itself: port recognition search box controls, roles containing search (web searchbox, Android's search box control class),
     * Prompts (the type that still exists after typing, or the one displayed at this moment) or the search word in the resource ID, or a clickable "Search" button on the same line.
     * If there is text in the input box, the name is the type you entered ("Search for me" is a message); only the prompt will show the name. In the search box, press Enter to find and recall, not send.
     */
    private fun isSearch(e: UiElement, s: ScreenSnapshot?): Boolean {
        // On the same line, there is a button for sending a message: the 'Search or Ask' chat box, and the prompt says search, and you can still press send as well
        if (s != null && ElementContext.row(e, s).any { b -> b.clickable && !b.editable && sendLike(b.name) }) return false
        if (e.searchField || "search" in e.role.lowercase()) return true
        val hint = Hant.fold(listOfNotNull(e.name.takeIf { e.hint }, e.placeholder).joinToString(" ")).lowercase()
        if (SEARCH_FIELD.any { it in hint } || e.resourceId?.let { "search" in resourceWords(it) } == true) return true
        if (s == null || e.bounds.size != 4) return false
        return s.elements.any { b ->
            b !== e && b.clickable && !b.editable && b.bounds.size == 4 &&
                Hant.fold(b.name).filterNot(Char::isWhitespace).lowercase() in SEARCH_BUTTONS &&
                (b.bounds[1] + b.bounds[3]) / 2 in e.bounds[1]..e.bounds[3]
        }
    }

    /** The button displays words of the send type (send, publish, publish, send). */
    private fun sendLike(name: String): Boolean {
        val n = Hant.fold(name).filterNot(Char::isWhitespace).lowercase()
        if (n.isEmpty()) return false
        return PREFIX_WORDS.getValue(IrrevAction.send).any { n.startsWith(it) && n.length <= it.length + PREFIX_SLACK } || n == "send" || n == "post"
    }

    /**
     * Swipe long enough and start on a list row (a wide clickable element that cannot be scrolled): many apps delete a row from the list like this.
     * No container orientation information on the screen read: only the low scrollable area (carousel) is recognized; Long slides on horizontal containers with full screen height are still blocked (prompts ask the model to switch to short slides).
     */
    private fun swipeHit(args: JsonObject, s: ScreenSnapshot?): Irreversible? {
        val (sx, sy) = horizontal(args) ?: return null
        s ?: return null
        // The starting point is in a low scrollable area (like horizontal carousels), which is a page flip, not a deletion
        if (s.elements.any { it.scrollable && contains(it, sx, sy) && height(it) < CAROUSEL_MAX_HEIGHT }) return null
        val row = s.elements.filter { contains(it, sx, sy) && it.clickable && !it.scrollable && width(it) >= ROW_MIN_WIDTH }
            .minByOrNull(::area) ?: return null
        return Irreversible(IrrevAction.delete, "swipe on ${label(row)}")
    }

    /** Long enough cross-slide starting point (0–999); Not sliding or not long enough to be null. scroll Calculates the finger start point based on the distributor's conversion. */
    private fun horizontal(args: JsonObject): Pair<Int, Int>? {
        if (args.containsKey("startX")) {
            val x1 = num(args, "startX") ?: return null; val y1 = num(args, "startY") ?: return null
            val x2 = num(args, "endX") ?: return null; val y2 = num(args, "endY") ?: return null
            val dx = abs(x2 - x1)
            return if (dx >= SWIPE_DELETE_MIN && dx > abs(y2 - y1)) x1 to y1 else null
        }
        val dir = args.str("direction") ?: return null
        if (dir != "left" && dir != "right") return null
        val dist = min(650, (num(args, "amount") ?: 3) * 100)
        if (dist < SWIPE_DELETE_MIN) return null
        val cx = num(args, "x") ?: 500; val cy = num(args, "y") ?: 500
        val dx = if (dir == "left") dist else -dist
        return max(50, min(949, (cx - dx / 2.0).roundToInt())) to cy
    }

    private fun key(args: JsonObject): Int? = args.str("key")?.let(PressKeys::resolve)

    private fun label(e: UiElement) = e.name.trim().ifEmpty { e.resourceId ?: e.ref }

    private fun center(e: UiElement): Pair<Int, Int>? =
        if (e.bounds.size != 4) null else (e.bounds[0] + e.bounds[2]) / 2 to (e.bounds[1] + e.bounds[3]) / 2

    private fun contains(e: UiElement, x: Int, y: Int) =
        e.bounds.size == 4 && x in e.bounds[0]..e.bounds[2] && y in e.bounds[1]..e.bounds[3]

    private fun inside(child: UiElement, parent: UiElement): Boolean {
        val c = child.bounds; val p = parent.bounds
        return c.size == 4 && p.size == 4 && c[0] >= p[0] && c[1] >= p[1] && c[2] <= p[2] && c[3] <= p[3]
    }

    private fun height(e: UiElement) = if (e.bounds.size != 4) 0 else e.bounds[3] - e.bounds[1]

    private fun width(e: UiElement) = if (e.bounds.size != 4) 0 else e.bounds[2] - e.bounds[0]

    private fun area(e: UiElement): Long =
        if (e.bounds.size != 4) Long.MAX_VALUE else (e.bounds[2] - e.bounds[0]).toLong() * (e.bounds[3] - e.bounds[1])

    /** Tolerance of [a,b] (midpoint) just like tap. */
    private fun num(o: JsonObject, k: String): Int? {
        fun d(e: JsonElement?) = (e as? JsonPrimitive)?.contentOrNull?.toDoubleOrNull()
        val v = o[k]
        if (v is JsonArray && v.size == 2) {
            val a = d(v[0]); val b = d(v[1])
            if (a != null && b != null) return ((a + b) / 2).roundToInt()
        }
        return d(v)?.roundToInt()
    }

    private fun bool(o: JsonObject, k: String) = (o[k] as? JsonPrimitive)?.contentOrNull?.trim()?.lowercase() == "true"
}
