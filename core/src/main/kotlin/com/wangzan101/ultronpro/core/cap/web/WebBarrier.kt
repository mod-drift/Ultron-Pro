package com.wangzan101.ultronpro.core.cap.web

import com.wangzan101.ultronpro.core.screen.uistate.ScreenCheck
import com.wangzan101.ultronpro.core.screen.uistate.ScreenDiagnosis
import com.wangzan101.ultronpro.core.screen.uistate.ScreenFacts
import com.wangzan101.ultronpro.core.screen.uistate.ScreenState
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.net.URI

/**
 * Facts collected from the webpage: [base] Same as the phone (visible text, password box, black frame...), plus the main document's HTTP status,
 * The address of the frame in the page (only counting cross-source ones), and the hostname of the current page.
 */
data class WebFacts(val base: ScreenFacts, val httpStatus: Int?, val frameUrls: List<String>, val host: String?)

/** Webpage Obstruction Determination: First, look at the unique signs of the webpage, then assign the same pattern as the phone [ScreenDiagnosis.classify]. */
object WebBarrier {
    private val RISK_STATUS = setOf(403, 429, 503)
    private val RISK_WORDS = listOf("Access is restricted", "Frequently", "Abnormal", "blocked", "too many requests")

    /** The framework host for the human-machine authentication service (recognized by domain extension). */
    private val CAPTCHA_HOSTS = listOf(
        "recaptcha.net", "hcaptcha.com", "challenges.cloudflare.com", "geetest.com", "arkoselabs.com", "funcaptcha.com",
    )
    /** Hostnames themselves are not specifically validated and are distinguished by paths (host, path prefix). */
    private val CAPTCHA_PATHS = listOf("google.com" to "/recaptcha", "gstatic.com" to "/recaptcha")
    private val CAPTCHA_HOST_WORDS = listOf("captcha")

    /**
     * The statement on the risk control interception page (the website feels the visit didn't look like a person or the environment is off) should appear alone (remove blank spaces during comparison, case-insensitive).
     * Only recognize when the page is short: pages with very long main text (articles discussing this kind of issue) do not count.
     */
    private val INTERSTITIAL_WORDS = listOf(
        "Access exception", "Exception access", "Access behavior abnormal", "Access exception", "Environmental anomaly", "There is an anomaly in the environment", "There are security risks", "Current access is at risk",
        "Frequent operations", "Operations are too frequent", "Visits are too frequent", "Requests are too frequent", "Frequent visits",
        "unusualtraffic", "unusualactivity", "suspiciousactivity", "automatedqueries", "automatedrequests", "checkingyourbrowser",
        "accesstemporarilyrestricted", "requestwasblocked", "requesthasbeenblocked",
    )
    /** If the title is only ("Security Notice," "Security Check"), the page must contain words like abnormal, verification, or frequent. */
    private val INTERSTITIAL_TITLES = listOf("Safety Tips", "Security check", "Safety warning", "securitycheck", "securitynotice", "securityverification")
    private val INTERSTITIAL_CUES = listOf("Abnormal", "Verification", "Frequently", "Risk", "unusual", "verify", "suspicious", "robot", "automated")
    /** The upper limit for calculating "page with few characters": the total number of visible characters (excluding spaces) and the number of lines. */
    private const val INTERSTITIAL_MAX_CHARS = 800
    private const val INTERSTITIAL_MAX_TEXTS = 40

    /** In interface responses, it means being blocked by risk control: Same category as [INTERSTITIAL_WORDS], plus commonly used interface usage. */
    private val API_RISK_WORDS = INTERSTITIAL_WORDS + listOf(
        "Environmental risks exist", "The account carries risks", "Request exception", "Access is restricted", "abnormal", "riskcontrol", "toomanyrequests", "ratelimit",
    )
    /** Only look at these fields (lowercase ratio) that respond to the top-level report information. */
    private val API_MESSAGE_KEYS = setOf("message", "msg", "errmsg", "errormsg", "error_msg", "errormessage", "error", "tip", "tips", "toast", "reason")
    private const val API_MESSAGE_MAX = 200

    /** When compareing, remove the blank: "Please download the app to continue" and "Please download the app to continue" are recognized the same. */
    private val UNSUPPORTED_WORDS = listOf(
        "Please open it in your browser", "The current browser does not support it", "This browser is not supported", "Please download the app to continue", "browserisnotsupported", "browsernotsupported",
    )

    fun classify(f: WebFacts): ScreenCheck {
        // The same set of rules on the phone already determines the person to handle (password box, verification code wording, payment), and that is the standard
        val base = ScreenDiagnosis.classify(f.base)
        if (base.state == ScreenState.NEEDS_HUMAN) return base
        val text = f.base.texts.joinToString("\n").lowercase()
        val compact = text.filterNot(Char::isWhitespace)
        val app = f.base.currentApp ?: f.host
        if (f.httpStatus in RISK_STATUS) {
            RISK_WORDS.firstOrNull { it in text }?.let {
                return ScreenCheck(ScreenState.NEEDS_HUMAN, app, true, "access_blocked", "HTTP ${f.httpStatus} with text: $it")
            }
        }
        f.frameUrls.firstOrNull { captchaFrame(it, f.host) }?.let {
            return ScreenCheck(ScreenState.NEEDS_HUMAN, app, true, "captcha", "verification frame from ${WebUrlPolicy.host(it)}")
        }
        interstitial(f.base.texts, compact)?.let {
            return ScreenCheck(ScreenState.NEEDS_HUMAN, app, true, "access_blocked", "risk-control page: \"$it\"")
        }
        UNSUPPORTED_WORDS.firstOrNull { it in compact }?.let {
            return ScreenCheck(ScreenState.NORMAL, app, false, ScreenDiagnosis.UNSUPPORTED_BROWSER,
                "the site refuses this embedded browser (\"$it\"): switch route to the app if it is installed, or end_not_done")
        }
        return base
    }

    /** Short-term pages with risk control and interception pages; Not null. */
    private fun interstitial(texts: List<String>, compact: String): String? {
        if (texts.size > INTERSTITIAL_MAX_TEXTS || compact.length > INTERSTITIAL_MAX_CHARS) return null
        INTERSTITIAL_WORDS.firstOrNull { it in compact }?.let { return it }
        val title = INTERSTITIAL_TITLES.firstOrNull { it in compact } ?: return null
        return INTERSTITIAL_CUES.firstOrNull { it in compact }?.let { "$title … $it" }
    }

    /**
     * The interface response received by the page itself [body] is saying it was blocked by risk control: the JSON object's top-level information fields (message, msg, error...) There is such a saying.
     * Return to that statement (truncated); Not JSON, no such fields, or not specified as null.
     */
    fun apiRisk(body: String?): String? {
        val text = body?.trim()?.takeIf { it.startsWith("{") } ?: return null
        val o = runCatching { Json.parseToJsonElement(text) as? JsonObject }.getOrNull() ?: return null
        for ((k, v) in o) {
            if (k.lowercase() !in API_MESSAGE_KEYS) continue
            val s = (v as? JsonPrimitive)?.takeIf { it.isString }?.content ?: continue
            val compact = s.lowercase().filterNot(Char::isWhitespace)
            if (compact.length > API_MESSAGE_MAX) continue
            if (API_RISK_WORDS.any { it in compact }) return s.trim().take(API_MESSAGE_MAX)
        }
        return null
    }

    /** A cross-source framework (with different hostnames and pages) pointing to the human-machine authentication service. */
    private fun captchaFrame(url: String, pageHost: String?): Boolean {
        val h = WebUrlPolicy.host(url) ?: return false
        if (pageHost != null && h == pageHost.lowercase().removePrefix("www.")) return false
        fun under(d: String) = h == d || h.endsWith(".$d")
        val path = runCatching { URI(url.trim()).rawPath }.getOrNull().orEmpty()
        return CAPTCHA_HOSTS.any(::under) || CAPTCHA_PATHS.any { (d, p) -> under(d) && path.startsWith(p) } ||
            CAPTCHA_HOST_WORDS.any { it in h }
    }
}
