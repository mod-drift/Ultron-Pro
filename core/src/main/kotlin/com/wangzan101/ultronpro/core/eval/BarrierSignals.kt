package com.wangzan101.ultronpro.core.eval

/**
 * Visible obstacles on the screen: login wall, bot verification with their respective words (login box, verification code entry, re-login button, ......).
 * Reviews only recognize the model's reported obstacles ([RunFacts.takeoverBarrier]) when such words really appear on the screen, not just listening to the model.
 */
object BarrierSignals {
    private val SIGNALS = mapOf(
        "login" to listOf(
            "Obtain the verification code", "Send the verification code", "SMS verification code", "Please enter your password", "Password login", "Verification code login", "Mobile number login", "Scan the QR code to log in",
            "Log in again", "Welcome to log in", "Log in to view", "sign in", "log in",
        ),
        "captcha" to listOf("Human-machine verification", "Security verification", "Slider verification", "Drag the slider", "Please complete the verification", "Verify that you are a real person", "captcha", "verify you are human", "not a robot"),
    )

    /** [texts] (Element text on one screen) contains the word [kind] for obstacles; The type of unrecognized obstacle is false. */
    fun shows(kind: String, texts: List<String>): Boolean {
        val words = SIGNALS[kind] ?: return false
        val text = texts.joinToString("\n").lowercase()
        return words.any { it in text }
    }
}
