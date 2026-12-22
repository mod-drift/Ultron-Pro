package com.wangzan101.ultronpro.core.eval

/**
 * Visible obstacles on the screen: login wall, respective words for human-machine verification (login box, verification code input, re-login button...).
 * The reviewer only recognizes the barriers reported by the model ([RunFacts.takeoverBarrier]) when such words are actually on the screen, not just what the model says.
 */
object BarrierSignals {
    private val SIGNALS = mapOf(
        "login" to listOf(
            "Get the mail", "Send the mail", "Get the short message", "Get the mail", "Go to the mail", "Go to the mail", "Register the machine number", "Go to the mail",
            "Log in again", "Welcome to log in", "View after logging in", "sign in", "log in",
        ),
        "captcha" to listOf("human-computer verification", "security verification", "slider verification", "drag slider", "please complete verification", "verify you are a real person", "captcha", "verify you are human", "not a robot"),
    )

    /** [texts] (a screen of element text) contains the word [kind] for obstacles; the type of obstacle that is not recognized is false. */
    fun shows(kind: String, texts: List<String>): Boolean {
        val words = SIGNALS[kind] ?: return false
        val text = texts.joinToString("\n").lowercase()
        return words.any { it in text }
    }
}
