package com.wangzan101.ultronpro.core.safety.gate

import com.wangzan101.ultronpro.core.action.ConfirmChoice
import com.wangzan101.ultronpro.core.safety.gate.IrrevAction
import com.wangzan101.ultronpro.core.screen.uistate.Hant
import com.wangzan101.ultronpro.core.screen.uistate.ScreenSnapshot
import com.wangzan101.ultronpro.core.screen.uistate.UiElement
import java.math.BigDecimal
import kotlin.math.abs

/** A costly operation for model declaration; the fields have been blanked and truncated, and are displayed as such on the interface. [app] is the package name. */
data class ConfirmationRequest(val action: IrrevAction, val target: String, val content: String, val amount: String?, val app: String)

sealed interface DeclareResult {
    /** If the declared App is inconsistent with the frontend (or the frontend cannot be read), it will not be handed over to the user. */
    data object Mismatch : DeclareResult
    /** In this task, the user has already rejected similar operations in the same App, so no more questions will be asked. */
    data object Declined : DeclareResult
    /** Payment is not made here, but taken over. */
    data object Unsupported : DeclareResult
    data object Pending : DeclareResult
}

sealed interface Permit {
    data object Allowed : Permit
    /** No consent. */
    data object NoGrant : Permit
    /** There is consent, but it does not correspond to this step (or has expired); this consent has been invalidated. */
    data class Mismatch(val reason: String) : Permit
}

/**
 * User consent to a single operation (cost, dial, reset empty) asked for: release the matching operation it gave.
 * Agree to bind the declaration content: the same front-end App, similar actions, objects appear on the screen (in the title bar when sending), and the words to be sent when sending are equal to the declaration,
 * The amount declared in the payable context is on the screen; the prices, benefits and ranges on the ordinary page are not the payable amount and do not participate in the verification;
 * Use it regardless of whether it is correct or not for the operation you want to ask for next time. Clicking somewhere else in the middle, sliding, or returning will not invalidate it (it is the step itself that is agreed).
 * Can only be agreed this time; only valid within one task, [reset] at the beginning and end of the task.
 * The exception is that the user who can confirm "the same kind of job" (see [com.wangzan101.ultronpro.core.action.Risk.taskWide]) is able to do so, and the user who is able to do so is not allowed to do so
 * The next step of the same type ([sameKind]) is no longer asked ([allowsForTask]), and the same is done until the end of the task.
 * The task loop and interface response may be in different threads, and both reading and writing are locked.
 */
class ConfirmationGate {
    private var pending: ConfirmationRequest? = null
    private var grant: ConfirmationRequest? = null
    private val declined = mutableSetOf<Pair<IrrevAction, String>>()
    /** The question is whether the "all the same people in this mission" will be allowed to do so. */
    private var pendingTaskWide = false
    /** The group of people who were on the mission agreed to the "likes allowed" category. */
    private val taskGrants = mutableSetOf<SameKind>()

    /** [taskWide]: This confirmation is not granted to "all the same people in this mission" (see [com.wangzan101.ultronpro.core.action.Risk.taskWide]). */
    @Synchronized fun declare(req: ConfirmationRequest, foregroundApp: String?, taskWide: Boolean = false): DeclareResult {
        if (req.action == IrrevAction.pay) return DeclareResult.Unsupported
        if (req.action to req.app in declined) return DeclareResult.Declined
        if (foregroundApp == null || foregroundApp != req.app) return DeclareResult.Mismatch
        pending = req
        pendingTaskWide = taskWide
        return DeclareResult.Pending
    }

    /** This step (tool declaration for the declaration) is one of the types of "likely allowed" that users have agreed to on this mission. */
    @Synchronized fun allowsForTask(ask: ConfirmationRequest): Boolean = sameKind(ask) in taskGrants

    /** [step] is the step number of the answer (agreement does not expire according to the step number, the parameters are only consistent for the caller). */
    fun decide(approved: Boolean, step: Int = 0) {
        decide(if (approved) ConfirmChoice.Once else ConfirmChoice.Deny, step)
    }

    /** One-time agreement is recorded depending on the user ' s choice. */
    @Synchronized fun decide(choice: ConfirmChoice, step: Int) {
        val req = pending ?: return
        pending = null
        if (!choice.approved) {
            declined += req.action to req.app
            return
        }
        // The same type of person is allowed in this task: to be recorded in this category, without a single consent (or this release will not be used, and it will be left unmatched)
        if (choice == ConfirmChoice.Task && pendingTaskWide) taskGrants += sameKind(req) else grant = req
    }

    /**
     * [screen] is the current screen; [typing] is the text to be entered in this step and press Enter (when type_text is used).
     * [seen] is the text found by looking at the picture and confirmed by clicking on it: when there is no text in the reading screen (self-drawn interface), the subject can check it.
     * If the character to be sent cannot be read, it will not be checked (the characters on the screen cannot be checked). Use it regardless of the consequences if you agree. Payments are never released.
     */
    @Synchronized fun permits(hit: Irreversible, screen: ScreenSnapshot?, step: Int, typing: String? = null, seen: List<String> = emptyList()): Permit {
        val g = grant ?: return Permit.NoGrant
        grant = null
        val r = g
        val reason = when {
            hit.action == IrrevAction.pay -> "payment is never approved here"
            hit.action != r.action -> "approved ${r.action.name} but this step is ${hit.action.name}"
            screen?.packageName == null || screen.packageName != r.app -> "approved in ${r.app} but the screen shows ${screen?.packageName ?: "unknown"}"
            !targetShown(r, screen) && !(textless(screen) && seenShows(r, seen)) -> "the target \"${r.target}\" is not shown " + (if (r.action == IrrevAction.send) "in the title area" else "on the screen")
            r.action == IrrevAction.send && !contentMatches(r.content, screen, typing) && !(textless(screen) && seenShows(r, seen)) -> "the text to send is not exactly what was approved"
            amountBinds(hit, screen) && !amountShown(r.amount, screen, hit.matched) -> "the approved amount ${r.amount ?: "(none)"} is not on the screen"
            else -> return Permit.Allowed
        }
        return Permit.Mismatch(reason)
    }

    /**
     * A step that is not on the screen (the tool states that it needs to be asked, such as the root command that will change things): This is what you agree with, and the report will be released only if it is word for word.
     * Use it regardless of the result if there is consent.
     */
    @Synchronized fun permitsExactly(ask: ConfirmationRequest, step: Int): Permit {
        val g = grant ?: return Permit.NoGrant
        grant = null
        return when {
            g != ask -> Permit.Mismatch("approved a different action than this one")
            else -> Permit.Allowed
        }
    }

    /** There is no element with words in the screen reader (self-drawn interface, canvas). */
    private fun textless(s: ScreenSnapshot) = s.elements.none { it.name.isNotBlank() }

    /** The declared object appears in the text (at least two words) confirmed by re-reading. */
    private fun seenShows(r: ConfirmationRequest, seen: List<String>): Boolean {
        val t = norm(r.target).take(MATCH_CHARS)
        return t.length >= 2 && seen.any { t in norm(it) }
    }

    /** There is an operation that has been agreed but has not been used. */
    val hasGrant: Boolean @Synchronized get() = grant != null

    /** The operation that the user agreed to but has not yet been used; if not, it is null. */
    val granted: ConfirmationRequest? @Synchronized get() = grant

    @Synchronized fun reset() {
        pending = null
        grant = null
        declined.clear()
        taskGrants.clear()
    }

    /**
     * The object must be in non-editable text on the screen (typing in the input box does not count), at least two words;
     * Only the title bar at the top of the screen (where the name of the object is spoken) is used for sending, and the rest is available anywhere on the action screen.
     */
    private fun targetShown(r: ConfirmationRequest, s: ScreenSnapshot): Boolean {
        val t = norm(r.target).take(MATCH_CHARS)
        if (t.length < 2) return false
        return s.elements.any { e ->
            !e.editable && t in norm(e.name) && (r.action != IrrevAction.send || (e.bounds.size == 4 && e.bounds[1] <= TITLE_BAND))
        }
    }

    /**
     * What you want to send is the agreed paragraph: when you click send, the word in an input box is equal to it, and when type_text is pressed, the word to be entered is equal to it.
     * The declaration is truncated (ending with ...) than the prefix.
     */
    private fun contentMatches(content: String, s: ScreenSnapshot, typing: String?): Boolean {
        val capped = content.endsWith("…")
        val c = norm(content.removeSuffix("…"))
        fun same(x: String) = norm(x).let { if (capped) it.startsWith(c) else it == c }
        if (typing != null) return same(typing)
        return s.elements.any { it.editable && !it.hint && same(it.name) }
    }

    /**
     * Whether the amount is involved in this verification, and the risk classification uses the same payable context. Make it clear that the amount of the order and instrument declaration always requires the amount;
     * Ordinary submission and deletion are only required when there is a total or payment panel on the screen. Avoid treating the range or treatment on the page as payment and repeatedly asking for rights.
     */
    private fun amountBinds(hit: Irreversible, s: ScreenSnapshot): Boolean = when (hit.action) {
        IrrevAction.order, IrrevAction.pay, IrrevAction.other -> true
        IrrevAction.send -> false
        IrrevAction.submit, IrrevAction.delete -> IrreversibleDetector.hasPayableAmount(s)
    }

    /**
     * The number of declared amounts is only the sum of the currency (T/, Yuan, $) on the screen, which is not counted as "25 sold" or "25 less 3"; the entry box and the hint do not count
     * Amounts next to discounts, reductions, deductions, freight, coupons, red envelopes, and saved (or with a negative sign) are not counted.
     * When there is total/actual payment/payable/total: each total outside the scrollable area must be equal to the declared amount; when they are all in the scrollable area, look at the one closest to the button;
     * It will not be released when the total words and the amount cannot be read (the following paragraphs on the same line cannot be read when spelled together).
     * When there is no total, it must be equal to the largest amount outside the scrollable area. Applications without numbers will not be allowed.
     */
    private fun amountShown(amount: String?, s: ScreenSnapshot, button: String): Boolean {
        val declared = amount?.let { currencyFree(it) }?.let { NUMBER.find(it)?.value }?.toBigDecimalOrNull() ?: return false
        fun same(x: BigDecimal) = x.compareTo(declared) == 0
        val shown = s.elements.filter { !it.editable && !it.hint }
        val scrollables = s.elements.filter { it.scrollable }
        fun outside(e: UiElement) = scrollables.none { inside(e, it) }
        val labels = shown.filter { e -> TOTAL_LABELS.any { it in Hant.fold(e.name) } }
        if (labels.isNotEmpty()) {
            val totals = labels.map { it to totalOf(it, shown) }
            if (totals.any { it.second == null }) return false
            val out = totals.filter { outside(it.first) }
            if (out.isNotEmpty()) return out.all { same(it.second!!) }
            val b = shown.firstOrNull { it.name.trim() == button }
            val near = totals.minByOrNull { (e, _) -> if (b == null) -top(e) else abs(centerY(e) - centerY(b)) }!!
            return same(near.second!!)
        }
        val largest = shown.filter(::outside).flatMap { amounts(it.name) }.maxOrNull() ?: return false
        return same(largest)
    }

    /** The amount behind the total label: first look at it by itself, and then put together the paragraphs on the right side of the same line in horizontal order to look at it. */
    private fun totalOf(label: UiElement, shown: List<UiElement>): BigDecimal? {
        fun after(text: String) = TOTAL_LABELS.mapNotNull { w -> text.indexOf(w).takeIf { it >= 0 }?.let { text.substring(it + w.length) } }
            .firstNotNullOfOrNull { amounts(it).firstOrNull() }
        return after(Hant.fold(label.name)) ?: after(Hant.fold(IrreversibleDetector.rowText(label, shown)))
    }

    private fun currencyFree(t: String) = t.replace(THOUSANDS, "")

    /** For the amount with currency, remove the words next to discount or with a negative sign. */
    private fun amounts(name: String): List<BigDecimal> {
        val t = currencyFree(Hant.fold(name))
        return CURRENCY.findAll(t).filter { m ->
            val before = t.substring(maxOf(0, m.range.first - DISCOUNT_WINDOW), m.range.first)
            DISCOUNTS.none { it in before } && !before.trimEnd().endsWith("-")
        }.mapNotNull { m -> m.groupValues[1].ifEmpty { m.groupValues[2] }.toBigDecimalOrNull() }.toList()
    }

    private fun top(e: UiElement) = if (e.bounds.size == 4) e.bounds[1] else 0
    private fun centerY(e: UiElement) = if (e.bounds.size == 4) (e.bounds[1] + e.bounds[3]) / 2 else 0

    private fun inside(c: UiElement, p: UiElement): Boolean {
        val a = c.bounds; val b = p.bounds
        return a.size == 4 && b.size == 4 && a[0] >= b[0] && a[1] >= b[1] && a[2] <= b[2] && a[3] <= b[3]
    }


    private fun norm(s: String) = s.filterNot { it.isWhitespace() }.lowercase()

    /** "Same": same action, same App (or capability), same object; content does not count (each file name, text can be different). */
    data class SameKind(val action: IrrevAction, val app: String, val target: String)

    companion object {
        fun sameKind(r: ConfirmationRequest) = SameKind(r.action, r.app, r.target.trim())

        const val MATCH_CHARS = 20
        /** The sending object should be above this line (0–999): about 15% of the title bar at the top of the screen. */
        const val TITLE_BAND = 150
        private val NUMBER = Regex("\\d+(\\.\\d+)?")
        private val CURRENCY = Regex("[¥￥$＄]\\s*(\\d+(?:\\.\\d+)?)|(\\d+(?:\\.\\d+)?)\\s*Dollar")
        private val THOUSANDS = Regex("(?<=\\d),(?=\\d{3}(?!\\d))")
        private val TOTAL_LABELS = IrreversibleDetector.TOTAL_LABELS
        private val DISCOUNTS = listOf("Preferential", "Less", "Credit", "Freight", "Tickets", "Red bag", "Province")
        private const val DISCOUNT_WINDOW = 4
    }
}
