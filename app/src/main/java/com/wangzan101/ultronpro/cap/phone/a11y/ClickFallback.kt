package com.wangzan101.ultronpro.cap.phone.a11y

import com.wangzan101.ultronpro.core.safety.gate.IrreversibleDetector
import com.wangzan101.ultronpro.core.screen.uistate.Hant
import kotlin.math.hypot

/**
 *Purely logical criteria for clicking the bottom of the channel:
 * - [mayBeOutward]: Button text or resource ID does not add a second channel when performing external or irreversible actions such as sending, submitting, paying, deleting, confirming, etc., rather try only once;
 * - [pickTarget]: When there is no response when clicking on the coordinates, select a node with the smallest area and not exceeding the upper limit of the entire screen ratio among the pointable targets containing (x, y) to click.
 */
internal object ClickFallback {
    /** When checking coordinates for clickable nodes, the target area does not exceed the entire screen, and the height does not exceed the screen height (excluding full-screen or half-screen background containers). */
    const val MAX_AREA_SHARE = 0.35
    const val MAX_HEIGHT_SHARE = 0.50
    private const val MAX_BUTTON_LABEL_LEN = 24

    private val CONFIRM_WORDS = setOf(
        "Confirm", "OK", "Complete", "Okay", "Okay", "Allow", "Agree",
        "ok", "okay", "confirm", "done", "yes", "allow", "agree",
    )
    private val OUTWARD_ID_WORDS = setOf(
        "send", "submit", "pay", "payment", "checkout", "order",
        "delete", "remove", "confirm", "post", "publish", "reply",
    )

    /**
     * Switch button: Clicking the second channel again will turn it back to the newly opened state (favorite, follow, like, mute),
     * Or initiate repeatedly (answering, dialing). When only changing the color of the self-drawn icon, the screen difference is less than 3 blocks, and the tree remains unchanged, so it can only be blocked by name.
     */
    private val STATEFUL_CJK = setOf("Attention", "Subscriptions", "Collection", "- That's great", "Yeah", "Mute", "Answer", "Call", "Hang up")
    private val STATEFUL_EN = setOf(
        "follow", "following", "unfollow", "like", "liked", "favorite", "favourite",
        "subscribe", "subscribed", "mute", "muted",
    )
    private val ID_SPLIT = Regex("(?=[A-Z])|[/_\\-.:]+")

    /** Clickable candidates containing one point: [item] caller object, [left]/[top]/[right]/[bottom] are the pixel boundaries cropped to the screen. */
    data class Candidate<T>(
        val item: T,
        val left: Int,
        val top: Int,
        val right: Int,
        val bottom: Int,
        val label: String? = null,
        val resourceId: String? = null,
        val scrollable: Boolean = false,
        val webView: Boolean = false,
    ) {
        val width: Int get() = (right - left).coerceAtLeast(0)
        val height: Int get() = (bottom - top).coerceAtLeast(0)
        val area: Long get() = width.toLong() * height
        val centerX: Int get() = (left + right) / 2
        val centerY: Int get() = (top + bottom) / 2
        fun contains(x: Int, y: Int): Boolean = x in left until right && y in top until bottom
    }

    /**
     * Returns true when the name or resource ID is a send, submit, pay, delete, confirm button, or a switch button,
     * Do not automatically replenish the second channel: I would rather not click this time than click back to the newly opened state or initiate it again.
     * When [clickable] is true (default), [label] and the irreversible determination before the point (elementHit of IrreversibleDetector) check the same type of name:
     * The pointable node, its pointable ancestors, candidates, and unnamed pointable containers are connected by the words of the child nodes. At this time, the irreversible word does not look at the total length like there:
     * English buttons often carry objects(「Send message to …」),The name of the container is always the amount.("Since the payment is made. ¥1,299.00 (Including freight...)」)。
     * Passing false is the text that cannot be clicked in the clicked piece, and only searches within the words [MAX_BUTTON_LABEL_LEN].
     */
    fun mayBeOutward(label: String?, resourceId: String?, clickable: Boolean = true): Boolean {
        val trimmed = label?.trim().orEmpty()
        val short = trimmed.isNotEmpty() && trimmed.length <= MAX_BUTTON_LABEL_LEN
        if ((short || (clickable && trimmed.isNotEmpty())) && IrreversibleDetector.matchName(trimmed) != null) return true
        // Confirming words, whole string of English switches, Chinese switches by the equivalent of "12" and easily present in long text, all short
        if (short) {
            val norm = Hant.fold(trimmed).filterNot(Char::isWhitespace).lowercase().trimEnd { !it.isLetterOrDigit() }
            if (norm in CONFIRM_WORDS) return true
            if (STATEFUL_CJK.any { it in norm } || norm in STATEFUL_EN) return true
        }
        if (!resourceId.isNullOrBlank()) {
            val tail = resourceId.substringAfterLast('/')
            val words = tail.split(ID_SPLIT).map { it.lowercase() }.filter { it.isNotEmpty() }
            if (words.any { it in OUTWARD_ID_WORDS || it in STATEFUL_EN }) return true
        }
        return false
    }

    /**
     * Select the smallest clickable target that contains ([x], [y]), non-scrolling container, non-WebView, non-external action and not too large in size from the candidates;
     * When the areas are the same, select the one whose center is closest to ([x], [y]).
     */
    fun <T> pickTarget(
        x: Int,
        y: Int,
        screenWidth: Int,
        screenHeight: Int,
        candidates: Iterable<Candidate<T>>,
    ): T? {
        if (screenWidth <= 0 || screenHeight <= 0) return null
        val maxArea = (screenWidth.toLong() * screenHeight * MAX_AREA_SHARE).toLong()
        val maxHeight = (screenHeight * MAX_HEIGHT_SHARE).toInt()
        return candidates
            .filter { c ->
                !c.scrollable && !c.webView &&
                    c.width > 0 && c.height in 1..maxHeight &&
                    c.area in 1..maxArea &&
                    c.contains(x, y) &&
                    !mayBeOutward(c.label, c.resourceId)
            }
            .minWithOrNull(
                compareBy<Candidate<T>> { it.area }
                    .thenBy { hypot((it.centerX - x).toDouble(), (it.centerY - y).toDouble()) }
            )?.item
    }
}
