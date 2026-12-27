package com.wangzan101.ultronpro.core.safety.gate

import com.wangzan101.ultronpro.core.action.ConfirmChoice
import com.wangzan101.ultronpro.core.safety.gate.IrrevAction
import com.wangzan101.ultronpro.core.screen.uistate.Hant
import com.wangzan101.ultronpro.core.screen.uistate.ScreenSnapshot
import com.wangzan101.ultronpro.core.screen.uistate.UiElement
import java.math.BigDecimal
import kotlin.math.abs

/** a one-time costly operation for model application; Fields have been stripped of blank beginnings and tails, truncated, and displayed as this on the interface. [app] is the package name. */
data class ConfirmationRequest(val action: IrrevAction, val target: String, val content: String, val amount: String?, val app: String)

sealed interface DeclareResult {
    /** The declared app is inconsistent with the foreend (or cannot be read in the foreend) and is not handed over to the user. */
    data object Mismatch : DeclareResult
    /** In this task, users have already refused similar operations in the same app, so no further questions will be asked. */
    data object Declined : DeclareResult
    /** Payments don't go here, take over. */
    data object Unsupported : DeclareResult
    data object Pending : DeclareResult
}

sealed interface Permit {
    data object Allowed : Permit
    /** No agreement was given. */
    data object NoGrant : Permit
    /** There is consent, but it does not match this step (or has expired); This consent has been annulled. */
    data class Mismatch(val reason: String) : Permit
}

/**
 * The user agrees to a single action (paying, dialing, resetting and clearing): the matching operation it gives is approved.
 * Agree to bind the application content: the same frontend app, similar actions, and objects appear on the screen (in the title bar when sending), and the word to be sent must be equal to the declaration.
 * The amount declared in the payable context is displayed on the screen; The price, benefits, and range on the regular page are not amounts payable and do not participate in verification;
 * Next time you ask about the action, use it regardless of whether it's right or not. Moving the middle point elsewhere, sliding, or returning does not invalidate it (the agreement is on that step itself).
 * He could only agree this once; Valid only for one mission, at the start and end of the task [reset].
 * Exception: Confirmation that allows "All similar types in this task" (see [com.wangzan101.ultronpro.core.action.Risk.taskWide]) After the user selects this,
 * The next step of the same type ([[sameKind]) is not asked ([[allowsForTask]]), continuing until the task ends.
 * Task loops and interface answers may be on different threads, and read/write are locked.
 */
class ConfirmationGate {
    private var pending: ConfirmationRequest? = null
    private var grant: ConfirmationRequest? = null
    private val declined = mutableSetOf<Pair<IrrevAction, String>>()
    /** The one I'm asking about can I choose "All types allowed in this mission." */
    private var pendingTaskWide = false
    /** In this mission, users have agreed to the categories where "all types are allowed." */
    private val taskGrants = mutableSetOf<SameKind>()

    /** [taskWide]: This time, confirm whether to grant "All Likes in This Mission Allowed" (see [com.wangzan101.ultronpro.core.action.Risk.taskWide]). */
    @Synchronized fun declare(req: ConfirmationRequest, foregroundApp: String?, taskWide: Boolean = false): DeclareResult {
        if (req.action == IrrevAction.pay) return DeclareResult.Unsupported
        if (req.action to req.app in declined) return DeclareResult.Declined
        if (foregroundApp == null || foregroundApp != req.app) return DeclareResult.Mismatch
        pending = req
        pendingTaskWide = taskWide
        return DeclareResult.Pending
    }

    /** This step (the declaration required by the tool declaration) belongs to the category where the user has already agreed to "allow all types of the same type" in this task. */
    @Synchronized fun allowsForTask(ask: ConfirmationRequest): Boolean = sameKind(ask) in taskGrants

    /** [step] is the number of steps in the answer (agree not to expire by step count, parameters only match the caller). */
    fun decide(approved: Boolean, step: Int = 0) {
        decide(if (approved) ConfirmChoice.Once else ConfirmChoice.Deny, step)
    }

    /** One-time consent is recorded based on the user's choice. */
    @Synchronized fun decide(choice: ConfirmChoice, step: Int) {
        val req = pending ?: return
        pending = null
        if (!choice.approved) {
            declined += req.action to req.app
            return
        }
        // All types within this task are allowed: mark it as this type, no one-time approval (otherwise, if you don't use it this time, it will be saved for another step and not aligned).
        if (choice == ConfirmChoice.Task && pendingTaskWide) taskGrants += sameKind(req) else grant = req
    }

    /**
     * [screen] is a screen at this moment; [typing] is the text to enter and press Enter at this step (when type_text).
     * [seen] is the text found by revisiting the image and re-verifying: when there is no text in the reading screen (self-drawn interface), the object can be checked for it,
     * If the text to be sent cannot be read, it is not verified (the characters on the screen cannot be verified). If there is consent, it is used regardless of the outcome. Payments are never approved.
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
     * A step not on the screen (the tool declares it asks, such as the root command that will modify something): If you agree with this clause, only let it go if you declare it word for error.
     * If there is consent, it is used regardless of the outcome.
     */
    @Synchronized fun permitsExactly(ask: ConfirmationRequest, step: Int): Permit {
        val g = grant ?: return Permit.NoGrant
        grant = null
        return when {
            g != ask -> Permit.Mismatch("approved a different action than this one")
            else -> Permit.Allowed
        }
    }

    /** There isn't a single text element on the reading screen (self-drawn interface, canvas). */
    private fun textless(s: ScreenSnapshot) = s.elements.none { it.name.isNotBlank() }

    /** The declared object appears in the text (at least two words) confirmed by the re-examination. */
    private fun seenShows(r: ConfirmationRequest, seen: List<String>): Boolean {
        val t = norm(r.target).take(MATCH_CHARS)
        return t.length >= 2 && seen.any { t in norm(it) }
    }

    /** There was an operation that had already been agreed upon but not yet used. */
    val hasGrant: Boolean @Synchronized get() = grant != null

    /** the action the user agreed to but hadn't been used yet; Not null. */
    val granted: ConfirmationRequest? @Synchronized get() = grant

    @Synchronized fun reset() {
        pending = null
        grant = null
        declined.clear()
        taskGrants.clear()
    }

    /**
     * The target must be in the non-editable text on the screen (the input box does not count), with at least two characters;
     * When sending, only the title bar at the top of the screen (where the chat person's name is located) is recognized; anywhere else on the action screen works.
     */
    private fun targetShown(r: ConfirmationRequest, s: ScreenSnapshot): Boolean {
        val t = norm(r.target).take(MATCH_CHARS)
        if (t.length < 2) return false
        return s.elements.any { e ->
            !e.editable && t in norm(e.name) && (r.action != IrrevAction.send || (e.bounds.size == 4 && e.bounds[1] <= TITLE_BAND))
        }
    }

    /**
     * What you need to send is the agreement message: when you click send, the word in a certain input box is equal to it; type_text press enter, the word you want to enter is equal to it.
     * The declaration was shortened (to ... End) is a prefix for the prefix.
     */
    private fun contentMatches(content: String, s: ScreenSnapshot, typing: String?): Boolean {
        val capped = content.endsWith("…")
        val c = norm(content.removeSuffix("…"))
        fun same(x: String) = norm(x).let { if (capped) it.startsWith(c) else it == c }
        if (typing != null) return same(typing)
        return s.elements.any { it.editable && !it.hint && same(it.name) }
    }

    /**
     * Whether the amount participates in this reconciliation uses the same payable context as risk classification. Clearly state that the amount action for placing orders and declaring the tool always requires the amount;
     * Normal submission and deletion are only required when there is a total or payment panel on the screen, avoiding treating the range or benefits on the page as payment and repeatedly claiming rights.
     */
    private fun amountBinds(hit: Irreversible, s: ScreenSnapshot): Boolean = when (hit.action) {
        IrrevAction.order, IrrevAction.pay, IrrevAction.other -> true
        IrrevAction.send -> false
        IrrevAction.submit, IrrevAction.delete -> IrreversibleDetector.hasPayableAmount(s)
    }

    /**
     * The declared amount only corresponds to the number of coins displayed on the screen (¥/¥, yuan, $): "25 units sold" or "3 off for purchases over 25"; Input boxes and prompts do not count;
     * Amounts immediately adjacent to discounts, reductions, deductions, shipping fees, coupons, red envelopes, or amounts saved (or marked with a negative sign) are not counted.
     * When there is total/actual payment/payable/total: each total outside the rolling area must equal the declared amount; When all are in the scroll area, look at the one closest to the button;
     * If the word 'total' cannot be read or the amount (or if several paragraphs after the same line are not read together), it will not be released.
     * If there is no total, it must equal the largest amount outside the scrollable area. No entry is allowed without numbers in the declaration.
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

    /** Total the amount after the tag: first look at it, then arrange the paragraphs on the right side of the same row in horizontal order. */
    private fun totalOf(label: UiElement, shown: List<UiElement>): BigDecimal? {
        fun after(text: String) = TOTAL_LABELS.mapNotNull { w -> text.indexOf(w).takeIf { it >= 0 }?.let { text.substring(it + w.length) } }
            .firstNotNullOfOrNull { amounts(it).firstOrNull() }
        return after(Hant.fold(label.name)) ?: after(Hant.fold(IrreversibleDetector.rowText(label, shown)))
    }

    private fun currencyFree(t: String) = t.replace(THOUSANDS, "")

    /** For amounts with currency, remove the word 'promotion' or 'minus' sign. */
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

    /** "Same type": the same action, the same app (or ability), the same object; Content does not count (the file name and message sent can vary each time). */
    data class SameKind(val action: IrrevAction, val app: String, val target: String)

    companion object {
        fun sameKind(r: ConfirmationRequest) = SameKind(r.action, r.app, r.target.trim())

        const val MATCH_CHARS = 20
        /** Send objects above this line (0–999): about 15% of the title bar at the top of the screen. */
        const val TITLE_BAND = 150
        private val NUMBER = Regex("\\d+(\\.\\d+)?")
        private val CURRENCY = Regex("[\u00a5\uffe5$\uff04]\\s*(\\d+(?:\\.\\d+)?)|(\\d+(?:\\.\\d+)?)\\s*\u5143")
        private val THOUSANDS = Regex("(?<=\\d),(?=\\d{3}(?!\\d))")
        private val TOTAL_LABELS = IrreversibleDetector.TOTAL_LABELS
        private val DISCOUNTS = listOf("\u4f18\u60e0", "\u51cf", "\u62b5\u6263", "\u8fd0\u8d39", "\u5238", "\u7ea2\u5305", "\u5df2\u7701")
        private const val DISCOUNT_WINDOW = 4
    }
}
