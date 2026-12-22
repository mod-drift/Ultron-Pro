package com.wangzan101.ultronpro.core.screen.uistate

enum class ScreenState(val wire: String) {
    NORMAL("normal"),
    /** No window or no readable elements. */
    BLANK("blank"),
    /** The interface is continuously changing and has not finished loading. */
    LOADING("loading"),
    /** Anti-screenshot page with clear basis. */
    PROTECTED("protected"),
    /** The screen continues to be unavailable; the black pixels themselves cannot prove that it is anti-screenshot or that the virtual screen has not synthesized the content. */
    CAPTURE_UNAVAILABLE("capture_unavailable"),
    /** Login, verification code, payment and other pages that need to be handled by the user personally. */
    NEEDS_HUMAN("needs_human"),
}

/**
 * [takeoverReason] is the reason recommended for hand_to_user; [cause] is a short description of the basis for the determination.
 * Exception: [ScreenDiagnosis.UNSUPPORTED_BROWSER] (the website rejects the built-in browser) does not require people, state is NORMAL, needsHuman is false, it is time to change the route.
 */
data class ScreenCheck(
    val state: ScreenState,
    val currentApp: String?,
    val needsHuman: Boolean,
    val takeoverReason: String? = null,
    val cause: String? = null,
)

/**
 * Facts collected by the port. [blackFrames] is the result of whether the screen is completely black every time the interface is quiet, in chronological order; it is empty when the screen is not available.
 * [hasWindow] is an App window with the root node that can be read; [anyWindow] is an App window (it does not count if the root node cannot be read).
 * [foregroundApp] is the foreground App that is known by pressing the focus window or the top task when the window cannot be read; it is null if it is not known.
 */
data class ScreenFacts(
    val currentApp: String?,
    val hasWindow: Boolean,
    val readableElements: Int,
    val changing: Boolean,
    val blackFrames: List<Boolean>,
    val texts: List<String>,
    val passwordField: Boolean,
    val anyWindow: Boolean = hasWindow,
    val foregroundApp: String? = null,
)

object ScreenDiagnosis {
    /** There is no App window on the screen (this was the case when the virtual screen was first built). */
    const val NO_WINDOW = "no window"
    const val UNREADABLE_WINDOW = "unreadable window"
    const val DISPLAY_CAPTURE_UNAVAILABLE = "display_capture_unavailable"
    const val DISPLAY_CAPTURE = "display_capture"
    /** Web page: The website does not support the built-in browser (requires changing browser or downloading App). */
    const val UNSUPPORTED_BROWSER = "unsupported_browser"

    private val CAPTCHA = listOf(
        "captcha", "human-machine verification", "security verification", "slider verification", "drag the slider", "swipe right to complete", "please complete verification", "verify you are human", "not a robot",
    )
    private val PAYMENT = listOf(
        "payment password", "confirm payment", "confirm payment", "pay now", "enter password to pay", "payment password", "confirm payment", "pay now",
    )
    private val SMS_CODE = listOf(
        "Get the message", "Get the message", "Get the message", "get code", "send code", "verification code",
    )

    /** The first payment word in the on-screen text (confirm payment, payment password, etc.); if not, it is null. */
    fun paymentText(texts: List<String>): String? {
        val text = Hant.fold(texts.joinToString("\n")).lowercase()
        return PAYMENT.firstOrNull { it in text }
    }

    fun classify(f: ScreenFacts): ScreenCheck {
        val text = Hant.fold(f.texts.joinToString("\n")).lowercase()
        fun hit(words: List<String>) = words.firstOrNull { it in text }
        fun human(reason: String, cause: String) = ScreenCheck(ScreenState.NEEDS_HUMAN, f.currentApp, true, reason, cause)

        // The image can also be black for short periods of time when page switching: the interface is still changing and pressing for loading
        if (f.changing && f.blackFrames.any { it }) {
            return ScreenCheck(ScreenState.LOADING, f.currentApp, false, cause = "black frame while the screen keeps changing")
        }
        val human = when {
            hit(CAPTCHA) != null -> "captcha" to "captcha text: ${hit(CAPTCHA)}"
            hit(PAYMENT) != null -> "payment" to "payment text: ${hit(PAYMENT)}"
            f.passwordField -> "login" to "password field"
            hit(SMS_CODE) != null -> "login" to "verification code text: ${hit(SMS_CODE)}"
            else -> null
        }
        // Both times of silence are completely black, which can only confirm that the screen cannot be used. Black pixels cannot differentiate between safe windows and virtual screen synthesis failures.
        // A downgraded control is available for trees; users are required to take over on their own screens only when the tree has no information.
        if ((f.hasWindow || f.anyWindow || f.foregroundApp != null) && f.blackFrames.size >= 2 && f.blackFrames.all { it }) {
            val needsHuman = human != null || f.readableElements == 0
            return ScreenCheck(
                ScreenState.CAPTURE_UNAVAILABLE,
                f.currentApp ?: f.foregroundApp,
                needsHuman,
                if (needsHuman) human?.first ?: DISPLAY_CAPTURE else null,
                "frames stay black; secure window and display rendering failure cannot be distinguished",
            )
        }
        human?.let { (reason, cause) -> return human(reason, cause) }
        // Event activity alone is not evidence that usable content is still loading:
        // animations, timers and video can keep emitting events indefinitely.
        if (f.changing && (!f.hasWindow || f.readableElements == 0)) {
            return ScreenCheck(ScreenState.LOADING, f.currentApp, false, cause = "screen keeps changing without readable content")
        }
        if (!f.hasWindow || f.readableElements == 0) {
            val cause = when {
                f.hasWindow -> "no readable elements"
                f.anyWindow || f.foregroundApp != null -> UNREADABLE_WINDOW
                else -> NO_WINDOW
            }
            return ScreenCheck(ScreenState.BLANK, f.currentApp ?: f.foregroundApp, false, cause = cause)
        }
        return ScreenCheck(ScreenState.NORMAL, f.currentApp, false)
    }
}
