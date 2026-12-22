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

/** [matched]:The text of the life.(Button Name、Resources ID、target Parameters、Enter the starting point for the frame or slide)。 */
data class Irreversible(val action: IrrevAction, val matched: String)

/**
 * Write a vocabulary bottom before operation:Only recognize button name、Back to the car./Confirm Key、Skewlist Lines,No semantic understanding.。
 * I'd rather stop it if I didn't.(Models. request_confirmation I can go on.),Only submit I'm just saying it's the same thing.。
 *
 * Read Screen:[classify] It's... snapshot Yes. ref The time you read the screen.(No, I'm not. ref It was the last time.),fresh It's a rereading screen at this moment.。
 * Coordinates、Back to the car.、Slide fresh Judgement(I'll return it if I can't read it. snapshot);ref Both sentences.,Any shot will be fine.。
 */
object IrreversibleDetector {
    /**
     * Just let it come out of your name.(Short name,Or every part of the name that you put together.);But up ahead is...「- Wait.」「Already」、
     * And behind that is... [STATUS_SUFFIXES] It's the order status or the entrance.(Obligations、Payment successful、Purchase records),Not really.。
     */
    val STRONG: Map<String, IrrevAction> = linkedMapOf(
        "Payments" to IrrevAction.pay, "Payments" to IrrevAction.pay, "Transfers" to IrrevAction.pay,
        "Delete" to IrrevAction.delete, "Withdrawn." to IrrevAction.delete,
        "Order." to IrrevAction.order, "Purchase" to IrrevAction.order, "Settlement" to IrrevAction.order, "Billing" to IrrevAction.order,
        // Take it back.、The order is over.:No money.,Based on submission(External、I can't take it back.,But not payment.)
        "Cancel the order." to IrrevAction.submit, "Confirm receipt." to IrrevAction.submit, "Refunds" to IrrevAction.submit,
        "Forward" to IrrevAction.send,
    )
    private const val STRONG_MAX_LEN = 12
    private val STATUS_PREFIXES = listOf('\u5f85', '\u5df2')
    val STATUS_SUFFIXES = listOf("Success", "Records", "After sale.", "Details", "Modalities", "List", "Centre", "The entrance.", "Code")

    /** These payment terms only recognize the button itself.,Or in front of it.「Immediately」「Confirm.」「Go on.」(「Full Centre」「Callback Full」「The discount.」It's the entrance.,Not really.)。 */
    val EXACT_PAY = listOf("Cashier", "Check.", "Fill", "Reserve value", "Cash", "Transfer", "The reward.", "Contributions", "Donations", "Contributions")
    private val EXACT_PAY_PREFIXES = listOf("", "Immediately", "Confirm.", "Go on.")

    /** The red bag only accepts the words on the button.(「We have a micro-credit package.」One of them is the bubbles in the chat.)。 */
    val RED_PACKET = listOf("Red bag.", "Red bag.", "Put money in the red bag.")

    /** Chinese:Equals word,Or start with words and just add a few words.(Like「Send(1)」)。 */
    val PREFIX_WORDS: Map<IrrevAction, List<String>> = linkedMapOf(
        IrrevAction.send to listOf("Send", "Transfer", "Release", "Publication"),
        IrrevAction.delete to listOf("Clear", "Remove", "Write-offs", "Quit Group Talk"),
        IrrevAction.order to listOf("Submission of orders"),
    )
    private const val PREFIX_SLACK = 4

    /** Equals word,Or just follow the markers.(「Comments(23)」「Reply 3」It's the entrance and the count.,Not really.)。 */
    val PUNCT_WORDS: Map<IrrevAction, List<String>> = linkedMapOf(IrrevAction.send to listOf("Comments", "Reply"))

    /** Equals word,Or in front of it.「Immediately」「Confirm.」;Count the bills when they're on the screen.,Otherwise, it's a submission.(Free appointment.、You don't have to pay for it.)。 */
    val BOOKING_WORDS = listOf("Appointments", "Registration")
    private val BOOKING_PREFIXES = listOf("", "Immediately", "Confirm.")

    /** Only full equal:「Submit Search」One of a kind.。 */
    val SUBMIT_WORDS = listOf("Submit", "Confirmed", "Send", "submit")

    /**
     * You can contact someone at 1:00.、The button to put the application(Light up the website and say hello.、CVs sent to each other),Based on submission:
     * Equals word,Or in front of it.「Immediately」「Now.」「One.」「Go on.」,Only the mark behind you.。
     * 「Keep talking.」「Organisation」「Communication records」「Contact the customer service.」「Call us.」「Private letters」「Message」Not really.:It's an existing conversation.、Records、Page of the client,
     * Or just open the message.(It's sent after.)。
     */
    val CONTACT_WORDS = listOf(
        "Communications", "Say hello.", "Say hello.", "Start Chat", "Commence communication.", "Contactta", "Contact him.", "Call her.", "Contact each other.",
        "Organisation", "Biographical data on the impact of the implementation of the Convention", "Delivery curriculum vitae", "Recruitment",
    )
    private val CONTACT_PREFIXES = listOf("", "Immediately", "Now.", "One.", "Go on.")
    /** 「Applications」It's too broad.(Request for refunds、Application Permission):That's all I'm saying.。 */
    val APPLY_WORDS = listOf("Immediate application", "One-click application.", "Application for positions", "Applying for a post", "Application for the position")
    /** English:The whole name equals that.(Case-neutral、Blank Merge、Remove the endpoint.);Separate Apply(Filter panel applications)、Contact、Message Not really.。 */
    val CONTACT_ENGLISH = listOf(
        "say hi", "say hello", "send greeting", "apply now", "easy apply", "quick apply", "apply for this job", "apply to this job",
        "submit application", "contact now", "contact recruiter", "contact employer", "contact seller", "contact host", "contact owner",
        "contact landlord", "contact agent",
    )

    /** English:The name begins with that word.(By Word Boundaries,Case-neutral),Unlimited length,Like「Send message」「Delete conversation」。 */
    val ENGLISH: Map<String, IrrevAction> = linkedMapOf(
        "send" to IrrevAction.send, "post" to IrrevAction.send, "reply" to IrrevAction.send,
        "pay" to IrrevAction.pay, "donate" to IrrevAction.pay,
        "delete" to IrrevAction.delete, "remove" to IrrevAction.delete, "clear all" to IrrevAction.delete,
        "place order" to IrrevAction.order, "buy now" to IrrevAction.order, "checkout" to IrrevAction.order,
    )

    /** Blast the window.、Universal confirmation on bottom panel:It's only when there's a strong word or a sum on the same screen.。 */
    val GENERIC = listOf("Confirm.", "Sure.", "ok", "Completed", "confirm")
    private val AMOUNT = Regex("[\u00a5\uffe5$\uff04]\\s*\\d|\\d+(\\.\\d+)?\\s*\u5143")
    /** The amount of the words is total.,It's a context, whether it's in a rolling area or not.。 */
    val TOTAL_LABELS = listOf("Total", "Payments made", "Payable", "Total")
    /** When there is a sum on the same screen,These words are payment panels.(Payment modalities、Cashier、Validation)。 */
    val PAY_SHEET_WORDS = listOf("Payment modalities", "Payment modalities", "Pay the treasure.", "Bank card", "Cashier", "Unclassified")
    /** These words are common on the regular page.(Account balance、Login Password):Only the second half of the screen、We have confirmation in the same area./Pay panel only when paying a type of button。 */
    val WEAK_PAY_SHEET_WORDS = listOf("Balance", "Password", "Fingerprints", "Change.")
    /** Introduction of payment modalities(Commodities Page、Common on specification panels),It's not a payment move.,I'll get rid of it before I get the verdict.。 */
    private val PAYMENT_ADS = Regex("\u652f\u6301[^\\s\uff0c,\u3002]{0,8}?(?:\u4ed8\u6b3e|\u652f\u4ed8)|\u8d27\u5230\u4ed8\u6b3e|\u5148\u7528\u540e\u4ed8|\u82b1\u5457|\u5206\u671f|\u4ed8\u6b3e\u65b9\u5f0f\u8bf4\u660e")
    /** When these sub-buttons are on the page,,It's a trade page or specification panel.:Not by the payment panel.。 */
    private val ORDER_CONTEXT = listOf("Purchased immediately", "Join the shopping cart.", "Order immediately.")
    /** 0–999 The bottom area of the screen is below this line.(Payment Panel、Bottom level.)。 */
    private const val BOTTOM_REGION = 500
    private val PAY_SHEET_ENGLISH = Regex("(?<![A-Za-z0-9_])(pay|payment|checkout total)(?![A-Za-z0-9_])", RegexOption.IGNORE_CASE)

    /** Get out of your name first.,Then you'll judge the word.:The payment method is not a payment action.。 */
    val EXCLUDED = listOf("Pay the treasure.", "Payment modalities", "Payment Settings")

    /** Financial business words immediately follow full professional terminology,And until the word boundaries.:「Paying product manager」It's not a payment.,「Payment of engineers ' salaries」Still on payment.。 */
    private val FINANCIAL_JOB = Regex(
        "(Payments|Payments|Transfers|Settlement)(?:Products(?:Manager|Director.)|(?:Research and development|Development|Test|Transport)?Engineer|Architect|Operation(?:Manager|Commissioner)?|Commissioner|Accounting)(?![\\p{L}\\p{N}])",
    )
    private val JOB_ACTION_CUES = listOf("Please.", "Confirm.", "Sure.", "Immediately", "Now.", "Now.", "Go on.", "Click", "This is it.", "Slide", "Go on.", "Completed", "One.", "Agreed.", "Submit", "Here.", "In", "Yes")
    private val JOB_PAYMENT_DETAILS = listOf("Wages", "Salaries", "Remuneration", "Salaries", "Costs", "Service charges", "Fees", "Labour costs", "Compensation", "Amount")

    /** Resources ID Press _ - . ♪ And the words that come out of the camels ♪;submit、post It's not here.(Resources ID It's too common in there.)。 */
    private val RESOURCE_WORDS: Map<String, IrrevAction> = mapOf(
        "send" to IrrevAction.send, "reply" to IrrevAction.send,
        "pay" to IrrevAction.pay,
        "delete" to IrrevAction.delete, "remove" to IrrevAction.delete,
        "checkout" to IrrevAction.order,
    )

    /** The input box is clearly a search box and not sent:All the rest of the entry frames are stopped by the dispatch.。Look for these words in the hint.,Resources ID I'm looking for the words. search。 */
    private val SEARCH_FIELD = listOf("search", "Search", "Search")
    private val SEARCH_BUTTONS = setOf("Search", "Search", "search")

    private const val KEY_ENTER = 66
    private const val KEY_NUMPAD_ENTER = 160
    private const val KEY_DPAD_CENTER = 23
    private const val KEY_SPACE = 62
    private const val KEY_DEL = 67
    private const val KEY_FORWARD_DEL = 112
    private val ACTIVATING_KEYS = setOf(KEY_ENTER, KEY_NUMPAD_ENTER, KEY_DPAD_CENTER, KEY_SPACE)

    /** Slips in excess of the screen width.(0–999)、Start from the list line,Press「Slide Delete」Fine.。 */
    private const val SWIPE_DELETE_MIN = 400
    /** It's beyond this.(0–999)List of pointable elements。 */
    private const val ROW_MIN_WIDTH = 600
    /** Higher than this.(0–999)The elements don't count.「Same line」(Containers、Big paragraph text)。 */
    private const val ROW_MAX_HEIGHT = 150
    /** Shorter than this.(0–999)The scrollable area is rotated.。 */
    private const val CAROUSEL_MAX_HEIGHT = 400

    /** Enter Border「Clear」A type of button name.(To the blanks.、Lowercase)。 */
    private val FIELD_CLEAR_WORDS = setOf("Clear", "Clear", "Empty Input", "Clear Input", "Empty Search", "Clear Search", "Empty content", "Clear Contents",
        "clear", "cleartext", "clearsearch", "clearquery", "×", "✕", "x")
    /** Empty key up to this distance from the left and right of the input frame(0–999)。 */
    private const val FIELD_NEAR = 80

    // Which one?、On what?,By Tool Declaration([GateTarget],Only External There's a tool for this.);Back、Empty Input Box、Open App I won't submit anything.,I'm not gonna get you out of here.
    /** Change the selected entry key:Keys、Home/End、Turn page。 */
    private val SELECTION_KEYS = setOf(19, 20, 21, 22, 122, 123, 92, 93)
    /** Change the selected item to trigger the page action(onchange Submit)Controls。 */
    private val SELECTION_ROLES = setOf("combobox", "listbox", "option", "radio", "radiogroup", "menu", "menubar", "menuitem",
        "menuitemradio", "menuitemcheckbox", "tree", "treeitem")
    private val OPTION_ROLES = setOf("option", "radio", "menuitem", "menuitemradio", "menuitemcheckbox", "treeitem")

    /** Do you want to get a verdict on this call?(You're going to have to read the screen.)。 */
    fun needsCheck(target: GateTarget?, args: JsonObject): Boolean = when (target) {
        // Uploading the key document control,The same as a click.
        GateTarget.Tap, GateTarget.FileControl -> true
        // I'll take the word back to the car.;You can even hit it when you type it up a little.(Could be a sending button.)
        GateTarget.Enter -> bool(args, "pressEnter") || atPoint(args)
        GateTarget.Key -> key(args) in ACTIVATING_KEYS
        GateTarget.Swipe -> horizontal(args) != null
        // The interactive sentence that triggers submission on the web page:Focus on each combination,Drag from start to finish(Slide payment、Drag into the deletion area),
        // Click the button to click the box and the selected item.(Could be submitted as soon as you change the page.);Suspend will not be submitted
        GateTarget.Interact -> when (args.str("action")) {
            "key" -> combo(args) != null
            "drag", "select" -> true
            // PointBox「Sure.」Could be just a submission.(Confirm Delete、Confirmed payments):Press the word of the bullet frame;Unjudgement
            "dialog" -> args.str("answer") == "accept"
            else -> false
        }
        null -> false
    }

    /** null = It's not irreversible.。 */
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

    /** It's a point.(Coordinates,Or before the coordinates. @vN),Not the elements in the tree.。 */
    private fun atPoint(args: JsonObject) = args["x"] != null || args.str("ref")?.let(LOCATED_REF::matches) == true

    /**
     * What does a combination of keys judge by the focus?:
     * Back to the car.、Space(Bringing or not a modifier key)It activates the focus.,Press press_key The car back./Space Rules(Just like it.,Enter the spaces in the box to type);
     * Keys、Home/End、Turn page will change the selection,Only when the focus is on selecting class controls,By control and by the sentence it can select(Same select);
     * Focus Not When Enter Box,Pages may delete、Back、Single letter numbers、Ctrl/Alt/Meta+Letter Numbers as Command:Focus on the elements. Press it.
     * (Select the letters on the class control to jump to the first word,By Control and Option);Focus on the page itself(No Focus Elements), and then delete、You're gonna have to back off.,
     * The remaining command keys only state on the page which control it is.(aria-keyshortcuts、accesskey)I'm gonna do it on that control.;
     * Tab、Escape Waiting for focus or closure,Enter the key in the box to edit,I'm not gonna get a sentence.。
     */
    private fun comboHit(args: JsonObject, snapshot: ScreenSnapshot?, s: ScreenSnapshot?): Irreversible? {
        val combo = combo(args)!!
        val code = combo.key.androidKeyCode
        if (code == KEY_ENTER || code == KEY_SPACE) return enterHit(args, snapshot, s, code)
        val screen = s ?: snapshot ?: return null
        val focused = screen.elements.firstOrNull { it.focused }
        if (focused?.editable == true) return null
        // Select the key on the control to change the selected entry(Keys、First word jumper)By control and by the sentence it can select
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
        if (deleting) return Irreversible(IrrevAction.delete, "${combo.key.key}:Focus unknown")
        return declaredHit(combo, screen)
    }

    /** Pages declare controls for this combination(aria-keyshortcuts、accesskey),Press it.。 */
    private fun declaredHit(combo: KeyCombo, s: ScreenSnapshot): Irreversible? = s.elements
        .filter { e -> e.keyShortcuts.any { sameCombo(CdpKeys.parseCombo(it), combo) } }
        .firstNotNullOfOrNull { elementHit(it, s) }

    private fun sameCombo(a: KeyCombo?, b: KeyCombo) = a != null && a.key.code == b.key.code && a.modifiers.toSet() == b.modifiers.toSet()

    /** Select the class control and the item it can select:Options in Controls,The focus is on options, and there are other options of the same kind.(Single Group、Menu)。 */
    private fun selectionTargets(focused: UiElement, s: ScreenSnapshot): List<UiElement> {
        val inside = s.elements.filter { it !== focused && it.role in OPTION_ROLES && inside(it, focused) }
        val peers = if (focused.role in OPTION_ROLES) s.elements.filter { it !== focused && it.role == focused.role } else emptyList()
        return listOf(focused) + inside + peers
    }

    /** Determine Page Blink:The word of the bullet box is given by the button.(Generic「Sure.」Look at the context on the screen.),And then you'll have to use the strong words in the whole sentence.。 */
    private fun dialogHit(s: ScreenSnapshot?): Irreversible? {
        val message = s?.web?.dialog?.message?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val action = matchName(message, s) ?: message.split(Regex("[\\s\uff0c,\u3002.\uff01!\uff1f?\uff1a:\uff1b;]+")).firstNotNullOfOrNull { strong(it) } ?: return null
        return Irreversible(action, "dialog:${message.take(40)}")
    }

    /** Dropdown Selection:Click to lower the frame,The selected item is given a text by button。 */
    private fun selectHit(args: JsonObject, snapshot: ScreenSnapshot?, fresh: ScreenSnapshot?): Irreversible? {
        tapHit(args, snapshot, fresh)?.let { return it }
        val option = args.str("option") ?: return null
        return matchName(option, fresh ?: snapshot)?.let { Irreversible(it, "option:${option.trim()}") }
    }

    /** Drag Start、The end is determined by a single click.(Numbering Common snapshotId)。 */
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
     * This screen is a payment page or a payment panel:Confirmed payment、The payment code type.,Or a sum of money and like a payment panel.
     * (Commodities Page、The specification panel is not counted.)。Return to the hit ground.;It's not for null。
     */
    fun paymentPage(s: ScreenSnapshot): String? {
        ScreenDiagnosis.paymentText(s.elements.map { it.name })?.let { return it }
        val shown = s.elements.filter { !it.editable && !it.hint }
        val amount = shown.any { e -> TOTAL_LABELS.any { it in Hant.fold(e.name) } || AMOUNT.containsMatchIn(rowText(e, shown)) }
        return if (amount && paySheet(shown)) "payment sheet with an amount" else null
    }

    /**
     * Is there a context for the amount due that connects to the action?:Total/Payments made/Payable/Total,or payment pages with amounts、Payment Panel。
     * Prices that appear separately、Treatment、The interval is just page content;Discrepancies、Next move is not going through here.,Always on a monetary basis.。
     */
    fun hasPayableAmount(s: ScreenSnapshot): Boolean {
        val shown = s.elements.filter { !it.editable && !it.hint }
        val amount = shown.any { AMOUNT.containsMatchIn(rowText(it, shown)) }
        if (!amount) return false
        return shown.any { e -> TOTAL_LABELS.any { it in Hant.fold(e.name) } } ||
            ScreenDiagnosis.paymentText(shown.map { it.name }) != null || paySheet(shown)
    }

    /** Click to find no element to use(Read Screen Missing、Numbering does not belong to this screen、There's no element at the coordinates.);For running records to leave marks。 */
    fun unresolved(target: GateTarget?, args: JsonObject, snapshot: ScreenSnapshot?, fresh: ScreenSnapshot? = null): Boolean =
        target == GateTarget.Tap && tapTargets(args, snapshot, fresh).isEmpty()

    /**
     * Button Name Matching Glossary;[screen] Time is given.,Generic「Confirm./Sure.」See if there's a line or a sum.。
     * [hit] It's the element of the spot.(When you know.):But the amount in the scrolling area is only not counted when the element being marked is not in that area.。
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
        // Appointments、Registration:The amount due on the screen is the order.(It's for the money.),Free on submission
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

    /** The name is to contact someone.、The application button(See [CONTACT_WORDS])。 */
    private fun contacts(raw: String): Boolean {
        val n = raw.filterNot(Char::isWhitespace).lowercase().trimEnd { !it.isLetterOrDigit() }
        if (n in APPLY_WORDS || CONTACT_WORDS.any { w -> CONTACT_PREFIXES.any { n == it + w } }) return true
        val e = raw.lowercase().trim().trimEnd { !it.isLetterOrDigit() }.replace(Regex("\\s+"), " ")
        return e in CONTACT_ENGLISH
    }

    /**
     * Just remove the business word from the job phrase.,The rest continues.;No exemption for whole elements、Resources ID or App。
     * Going blank./Pre-sub-paragraph recognition boundary,I don't want to.「Paying product manager Beijing」Again.,I don't think so.「Payments Engineer」When you're a career。
     * Current Tabbelts Clear Amount、There's an operation tip.、The rest is salary./Costs are kept conservatively;The other elements of the same screen pay does not affect the job title。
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

    /** Short name total、Or a word in every paragraph of the name that you put together.;I'll take off the business word first.、Terms such as payment modalities。 */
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

    /** This is a move.,Not Status:Not in front.「- Wait.」「Already」,Back(Skip Punctuation)Not a status word.。 */
    private fun actionAt(t: String, w: String, i: Int): Boolean {
        if (i > 0 && t[i - 1] in STATUS_PREFIXES) return false
        val rest = t.substring(i + w.length).dropWhile { !it.isLetterOrDigit() }
        return STATUS_SUFFIXES.none { rest.startsWith(it) }
    }

    /**
     * Screen(Blast the window.、Bottom Panel)Context:There's a cancellation order.、It's the refund type.(The non-costed confirmation box.);If you have a payment, you pay.;
     * Otherwise, you'll have to use the first non-single word.(If the confirmation box is deleted);
     * There's a money and there's a way to pay for it on the same screen.、Cashier、\"Certification\" and \"Certification\" and \"Certification\" and \"Certification\" and \"Certification\" and \"Certification\" and \"Certification\" and \"Certification\" and \"Certification\" and \"Certification\" and \"Certification\" and \"Certification\" and \"Certification\" and \"Certification\" and \"Certification\" and \"Certification\" and \"Certification\" and \"Certification\" and \"Certification\" and \"Certification\" and \"Certification\" and \"Certification\" and \"Certification\" and \"Ctting\" and \"Cternology\" and \"Ctology\" and \"Ctrtology\" and \"Ctrtology\" and \"Ctology\" and \"Ctrtology\" and \"Ctrtting\" and \"Cs.(Or a payment in any part of the length./Payments)It's also a payment.;
     * Otherwise, there's a word or a sum.,Press the order.(The consent to the next order is matched to the amount on the screen.,See [ConfirmationGate]);Not without it.。
     * Amount:Total, category I;The other amounts are in the rolling area.、The elements that are being targeted don't count when they're not in that zone.(Filter panel price slot、List of Commodities)。
     */
    private fun contextAction(screen: ScreenSnapshot, hit: UiElement?): IrrevAction? {
        val found = screen.elements.mapNotNull { strong(it.name) }
        if (IrrevAction.submit in found) return IrrevAction.submit
        if (IrrevAction.pay in found) return IrrevAction.pay
        found.firstOrNull { it != IrrevAction.order }?.let { return it }
        val shown = screen.elements.filter { !it.editable && !it.hint }
        val scrollables = screen.elements.filter { it.scrollable }
        val amount = shown.any { e ->
            // Total of one category(The amount could be in the following paragraphs.,Maybe it's not loaded yet.);The rest of the money is in the same line.
            TOTAL_LABELS.any { it in Hant.fold(e.name) } ||
                (AMOUNT.containsMatchIn(rowText(e, shown)) && scrollables.none { s -> inside(e, s) && hit != null && !inside(hit, s) })
        }
        if (amount && paySheet(shown)) return IrrevAction.pay
        return if (IrrevAction.order in found || amount) IrrevAction.order else null
    }

    /**
     * This screen with the money doesn't look like a payment panel.:Payment modalities、Cashier、\"Certification\" and \"Certification\" and \"Certification\" and \"Certification\" and \"Certification\" and \"Certification\" and \"Certification\" and \"Certification\" and \"Certification\" and \"Certification\" and \"Certification\" and \"Certification\" and \"Certification\" and \"Certification\" and \"Certification\" and \"Certification\" and \"Certification\" and \"Certification\" and \"Certification\" and \"Certification\" and \"Certification\" and \"Certification\" and \"Certification\" and \"Ctting\" and \"Cternology\" and \"Ctology\" and \"Ctrtology\" and \"Ctrtology\" and \"Ctology\" and \"Ctrtology\" and \"Ctrtting\" and \"Cs.,Or a payment in any part of the length./Payments
     * (Get rid of it first.「Supporting flowers to pay for them」「Payment for goods delivered」A kind of introduction.);Purchased on page immediately、I don't get to do this when I join the shopping cart.。
     * Balance、Password、Fingerprints、Change is only on the lower half.、And the second half is confirmed./It's only when you pay a button.。
     */
    private fun paySheet(shown: List<UiElement>): Boolean {
        if (shown.any { e -> ORDER_CONTEXT.any { it in Hant.fold(e.name).filterNot(Char::isWhitespace) } }) return false
        val bottomButton = shown.any { b ->
            b.clickable && top(b) >= BOTTOM_REGION && withoutFinancialJobTerms(Hant.fold(b.name)).filterNot(Char::isWhitespace).lowercase().let { n ->
                n.trimEnd { !it.isLetterOrDigit() } in GENERIC || "Payments" in n || "Payments" in n
            }
        }
        return shown.any { e ->
            val t = withoutFinancialJobTerms(Hant.fold(e.name)).filterNot(Char::isWhitespace).replace(PAYMENT_ADS, "")
            PAY_SHEET_WORDS.any { it in t } || PAY_SHEET_ENGLISH.containsMatchIn(e.name) ||
                listOf("Payments", "Payments").any { w -> occurrences(t, w).any { actionAt(t, w, it) } } ||
                (bottomButton && top(e) >= BOTTOM_REGION && WEAK_PAY_SHEET_WORDS.any { it in t })
        }
    }

    /**
     * From [start] Same line.、The sections on its right are grouped in a horizontal order.(「Payments made | ¥ | 39.90」)。
     * Same line:The vertical center of both falls between the top and the bottom of each other.,The big container doesn't spell other lines in it.。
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

    /** Resources ID Press _ - . ♪ And the words of the camels ♪。 */
    private fun resourceWords(id: String): List<String> =
        id.substringAfterLast('/').replace(Regex("([a-z0-9])([A-Z])"), "$1_$2").lowercase().split('_', '-', '.')

    /**
     * Change the word in the input box to do nothing by itself:Point Input Box(Just focus.,The words in the box are the contents of the text.)、A small icon with no name in the dot box
     * (Clear ×、Voice)Or empty the key.,Or close to the frame.、Same line、Name is a clean button.,They're editors.。The submission is for the return car.、Send、Search。
     */
    internal fun editsField(e: UiElement, s: ScreenSnapshot): Boolean {
        if (e.editable) return true
        if (NumericKeypadEditing.edits(e, s)) return true
        if (e.bounds.size != 4) return false
        val fields = s.elements.filter { it.editable && it.bounds.size == 4 && it !== e }
        val n = Hant.fold(e.name).filterNot(Char::isWhitespace).lowercase()
        val clears = n in FIELD_CLEAR_WORDS || e.resourceId?.let { r -> "clear" in resourceWords(r) } == true
        // A small icon with no name in the box(Clear ×、Voice):Resources ID I can't say it's a kind of a copy that is edited.;Button with a name(Web Edition「Send」)As usual.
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
        // The point is the input box or its empty key:Edit,I don't read the model. target(「Empty Search Box」)
        if (targets.isNotEmpty() && targets.all { (e, s) -> editsField(e, s) }) return null
        for ((e, s) in targets) elementHit(e, s)?.let { return it }
        // No element with name on coordinates(Self-painting Interface、Icon without name,It's what you find in the chart.):You can judge it by the same line.
        if (args.str("ref") == null && targets.all { (e, s) -> withChildren(e, s).all { it.name.isBlank() } }) {
            val s = fresh ?: snapshot
            val y = num(args, "y")
            if (s != null && y != null) rowHit(s, y)?.let { return it }
        }
        // Element not found、Or when there is no text icon,The model itself. target It's a count.;
        // I've found something else.(text)And the words that the models see.(seen),Same sentence.
        return listOf("target", "text", "seen").firstNotNullOfOrNull { k ->
            args.str(k)?.let { t -> matchName(t, fresh ?: snapshot)?.let { Irreversible(it, t.trim()) } }
        }
    }

    /**
     * Click on the active element(And the screen where it is.):ref → Elements in the original read screen,And the elements at the center of it at this moment.;
     * Coordinates → The smallest possible element at that point.。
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

    /** Vertically Over [y] Short elements(Text in Line、button)Is there an irreversible word in his name?。 */
    private fun rowHit(s: ScreenSnapshot, y: Int): Irreversible? =
        rowElements(s, y).filterNot { editsField(it, s) }.firstNotNullOfOrNull { e -> matchName(e.name, s, e)?.let { Irreversible(it, e.name.trim()) } }

    private fun rowElements(s: ScreenSnapshot, y: Int) = s.elements
        .filter { it.name.isNotBlank() && !it.editable && it.bounds.size == 4 && y in it.bounds[1]..it.bounds[3] && height(it) <= ROW_MAX_HEIGHT }

    private fun at(s: ScreenSnapshot, x: Int, y: Int): UiElement? {
        val under = s.elements.filter { contains(it, x, y) }
        return under.filter { it.clickable }.minByOrNull(::area) ?: under.minByOrNull(::area)
    }

    /** The unnamed canisters, and they're in it.、Undesirable text sub-components are judged together;Unpointable white nodes(Like the root of the whole screen)Do Not Expand。 */
    private fun withChildren(e: UiElement, s: ScreenSnapshot): List<UiElement> {
        if (e.name.isNotBlank() || !e.clickable) return listOf(e)
        return listOf(e) + s.elements.filter { it !== e && !it.clickable && it.name.isNotBlank() && inside(it, e) }
    }

    /**
     * Back to the car.、Confirm Key、Space works on focus:Focus on input box,Unless it's clearly a search box.,We'll always do it on the dispatch.(Space is just typing.,Not really.);
     * By word when the focus is on the button;I don't know where the focus is.,The input boxes on the screen are all search boxes before you can release them.,Or you'll be lucky.。
     * type_text Yes. ref Time,It's the input box.。Input Method「Search」Back keys type not read,No evidence.。
     */
    private fun enterHit(args: JsonObject, snapshot: ScreenSnapshot?, s: ScreenSnapshot?, key: Int): Irreversible? {
        val keyName = if (key == KEY_SPACE) "Space" else "Back to the car."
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
        return Irreversible(IrrevAction.send, "$keyName:Focus unknown")
    }

    /**
     * Search box by element ' s own semantic:Search box controls recognized by port、In the role. search(Web searchbox,Anzor's Search Box Control Class)、
     * Hints(The one that still has the typing.,Or it's shown at the moment.)or resources ID There's a search in it.,Or something in the same business that's good.「Search」button。
     * The name is the word you type when there's a word in the input box.(「Search me.」It's news.),Only a hint can read a name.。The car in the search box is for searching.,It can be withdrawn.,Not sent。
     */
    private fun isSearch(e: UiElement, s: ScreenSnapshot?): Boolean {
        // There are a type of sending buttons in the same line:It's a message box.(「Search or ask questions」, and then click the),The tip says the search will be sent as well.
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

    /** Buttons are the kind of words sent.(Send、Release、Publication、send)。 */
    private fun sendLike(name: String): Boolean {
        val n = Hant.fold(name).filterNot(Char::isWhitespace).lowercase()
        if (n.isEmpty()) return false
        return PREFIX_WORDS.getValue(IrrevAction.send).any { n.startsWith(it) && n.length <= it.length + PREFIX_SLACK } || n == "send" || n == "post"
    }

    /**
     * Long way across.、Start with the list line(A wide-ranging element,You can't roll yourself.)Go, go, go!:A lot. App . The list of items is deleted.。
     * There's no information on the direction of the container on the read screen.:Only the short scrollable area is recognized.(Relay);The long slides on the entire horizontal container will still be blocked.(In the hint, let the model be short-slipped.)。
     */
    private fun swipeHit(args: JsonObject, s: ScreenSnapshot?): Irreversible? {
        val (sx, sy) = horizontal(args) ?: return null
        s ?: return null
        // Let's get your hands on the short rolling area.(Horizontal rotations, etc.),It's a page flip, not a delete.
        if (s.elements.any { it.scrollable && contains(it, sx, sy) && height(it) < CAROUSEL_MAX_HEIGHT }) return null
        val row = s.elements.filter { contains(it, sx, sy) && it.clickable && !it.scrollable && width(it) >= ROW_MIN_WIDTH }
            .minByOrNull(::area) ?: return null
        return Irreversible(IrrevAction.delete, "swipe on ${label(row)}")
    }

    /** Long enough to smooth the starting point.(0–999);Not smooth or short. null。scroll Start finger starting by converting the distributor。 */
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

    /** and tap And fortify. [a,b](Middle Point)。 */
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
