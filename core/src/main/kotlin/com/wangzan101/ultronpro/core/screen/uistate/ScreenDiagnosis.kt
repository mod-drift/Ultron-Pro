package com.wangzan101.ultronpro.core.screen.uistate

enum class ScreenState(val wire: String) {
    NORMAL("normal"),
    /** No window or no readable elements. */
    BLANK("blank"),
    /** The interface kept changing and hadn't finished loading yet. */
    LOADING("loading"),
    /** Anti-screenshot pages with clear evidence and recognition. */
    PROTECTED("protected"),
    /** Images remain unavailable; Black pixels themselves cannot prove whether the screen is anti-screenshot or if the virtual screen has not been synthesized into content. */
    CAPTURE_UNAVAILABLE("capture_unavailable"),
    /** Pages that require users to personally handle login, verification codes, payments, etc. */
    NEEDS_HUMAN("needs_human"),
}

/**
 * [takeoverReason] is the reason recommended for hand_to_user; [cause] is a brief explanation of the basis for determination.
 * Exception: [ScreenDiagnosis.UNSUPPORTED_BROWSER] (Website refuses built-in browser) No need for people, state NORMAL, needsHuman false, route change.
 */
data class ScreenCheck(
    val state: ScreenState,
    val currentApp: String?,
    val needsHuman: Boolean,
    val takeoverReason: String? = null,
    val cause: String? = null,
)

/**
 * Facts collected by the port. [blackFrames] is the result of whether the screen is completely black each time the screen is quiet, in chronological order; If you can't get the image, it's empty.
 * [hasWindow] is an app window that can read the root node; [anyWindow] means there is an App window (even if the root node cannot read it).
 * [foregroundApp] is a foreground app that you can find when the window is unreadable by pressing the focus window or the topmost task; Not sure if it is null.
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
    /** There isn't a single app window on the screen (this is how it was when the virtual screen was first built). */
    const val NO_WINDOW = "no window"
    const val UNREADABLE_WINDOW = "unreadable window"
    const val DISPLAY_CAPTURE_UNAVAILABLE = "display_capture_unavailable"
    const val DISPLAY_CAPTURE = "display_capture"
    /** Webpage: The website does not support the built-in browser (requires switching browsers or downloading the app). */
    const val UNSUPPORTED_BROWSER = "unsupported_browser"

    private val CAPTCHA = listOf(
        "captcha", "Human-machine verification", "Security verification", "Slider verification", "Drag the slider", "Swipe right to finish", "Please complete the verification", "verify you are human", "not a robot",
    )
    private val PAYMENT = listOf(
        "Payment password", "Confirm payment", "Confirm payment", "Pay now", "Enter the password for payment", "payment password", "confirm payment", "pay now",
    )
    private val SMS_CODE = listOf(
        "Obtain the verification code", "Send the verification code", "SMS verification code", "get code", "send code", "verification code",
    )

    /** The first payment text on the screen (confirmation payment, payment password, etc.); Not null. */
    fun paymentText(texts: List<String>): String? {
        val text = Hant.fold(texts.joinToString("\n")).lowercase()
        return PAYMENT.firstOrNull { it in text }
    }

    fun classify(f: ScreenFacts): ScreenCheck {
        val text = Hant.fold(f.texts.joinToString("\n")).lowercase()
        fun hit(words: List<String>) = words.firstOrNull { it in text }
        fun human(reason: String, cause: String) = ScreenCheck(ScreenState.NEEDS_HUMAN, f.currentApp, true, reason, cause)

        // When switching pages, the screen may briefly go completely black: if the interface is still changing, press 'loading' to handle it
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
        // Both times during quiet periods, it was completely black, so I could only confirm that the screen was unusable. Black pixels cannot distinguish between safe windows and virtual screen compositing failures.
        // If the tree is sufficient, downgrade and run the controls; Only when the tree has no information does the user need to take over on their own screen.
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
