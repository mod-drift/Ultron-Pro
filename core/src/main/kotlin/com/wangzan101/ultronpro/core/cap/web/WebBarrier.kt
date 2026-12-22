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
 * Facts collected on the web page: [base] Same as mobile phone (visible text, password box, black frame...), plus main document HTTP status,
 * The address of the frame in the page (only cross-origin) and the host name of the current page.
 */
data class WebFacts(val base: ScreenFacts, val httpStatus: Int?, val frameUrls: List<String>, val host: String?)

/** Web page obstacle determination: first look at the unique signs of the web page, and then fall into the same set as the mobile phone [ScreenDiagnosis.classify]. */
object WebBarrier {
    private val RISK_STATUS = setOf(403, 429, 503)
    private val RISK_WORDS = listOf("Access restricted", "Frequent", "Unusual", "blocked", "too many requests")

    /** The framework host of the human-computer verification service (identified by domain name suffix). */
    private val CAPTCHA_HOSTS = listOf(
        "recaptcha.net", "hcaptcha.com", "challenges.cloudflare.com", "geetest.com", "arkoselabs.com", "funcaptcha.com",
    )
    /** The host name itself is not specifically verified and is distinguished by the path (host, path prefix). */
    private val CAPTCHA_PATHS = listOf("google.com" to "/recaptcha", "gstatic.com" to "/recaptcha")
    private val CAPTCHA_HOST_WORDS = listOf("captcha")

    /**
     * The statement on the risk control interception page (the website feels that this visit does not look like a human and the environment is wrong), even if it appears alone (remove the blank space during comparison, regardless of case).
     * Only recognize pages with few words: pages with long text (articles about this type of issue) are not counted.
     */
    private val INTERSTITIAL_WORDS = listOf(
        "Access abnormal", "Unusual access", "Access behaviour abnormal", "Access to the site is unusual", "Environmental anomalies", "There's an anomaly in the environment", "Security risks exist", "Current visit risk",
        "Operation frequency", "It's too often", "Visits were too frequent", "I've been asking too often", "Frequent visits",
        "unusualtraffic", "unusualactivity", "suspiciousactivity", "automatedqueries", "automatedrequests", "checkingyourbrowser",
        "accesstemporarilyrestricted", "requestwasblocked", "requesthasbeenblocked",
    )
    /** The title is "Security Alert" and there are words on the same page that are unusual, authentic, frequent. */
    private val INTERSTITIAL_TITLES = listOf("Security Hint", "Security checks", "Security Warning", "securitycheck", "securitynotice", "securityverification")
    private val INTERSTITIAL_CUES = listOf("Unusual", "Authentication", "Frequent", "Risk", "unusual", "verify", "suspicious", "robot", "automated")
    /** Counts the limit for "pages with few words": the total number of words (to remove blanks), the number of bars in the visible text. */
    private const val INTERSTITIAL_MAX_CHARS = 800
    private const val INTERSTITIAL_MAX_TEXTS = 40

    /** The statement in the interface response indicating that it was blocked by risk control: the same type as [INTERSTITIAL_WORDS], plus the commonly used writing methods for interfaces. */
    private val API_RISK_WORDS = INTERSTITIAL_WORDS + listOf(
        "Environment risk exists", "Account risk exists", "Request exception", "Access restricted", "abnormal", "riskcontrol", "toomanyrequests", "ratelimit",
    )
    /** Only look at these fields (lowercase ratio) in response to the top-level report information. */
    private val API_MESSAGE_KEYS = setOf("message", "msg", "errmsg", "errormsg", "error_msg", "errormessage", "error", "tip", "tips", "toast", "reason")
    private const val API_MESSAGE_MAX = 200

    /** The following is a list of the most recent examples of the new Apps that have been created: */
    private val UNSUPPORTED_WORDS = listOf(
        "Please read this review", "Not support this review", "Not support this review", "Please read the app", "browserisnotsupported", "browsernotsupported",
    )

    fun classify(f: WebFacts): ScreenCheck {
        // The same rules for the cell phone have been issued for VIP processing (cipher frames, authentication codes, payment), whichever is the case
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

    /** The statement of the risk control interception page on a page with few words; not null. */
    private fun interstitial(texts: List<String>, compact: String): String? {
        if (texts.size > INTERSTITIAL_MAX_TEXTS || compact.length > INTERSTITIAL_MAX_CHARS) return null
        INTERSTITIAL_WORDS.firstOrNull { it in compact }?.let { return it }
        val title = INTERSTITIAL_TITLES.firstOrNull { it in compact } ?: return null
        return INTERSTITIAL_CUES.firstOrNull { it in compact }?.let { "$title … $it" }
    }

    /**
     * Does the interface response [body] received by the page itself say that it was blocked by risk control: there are such statements in the fields (message, msg, error...) of the top-level information reported in the JSON object.
     * Return the statement (truncated); it is not JSON, does not have such fields, or is not mentioned as null.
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

    /** A framework that is cross-origin (different host names and pages) and points to the human-machine authentication service. */
    private fun captchaFrame(url: String, pageHost: String?): Boolean {
        val h = WebUrlPolicy.host(url) ?: return false
        if (pageHost != null && h == pageHost.lowercase().removePrefix("www.")) return false
        fun under(d: String) = h == d || h.endsWith(".$d")
        val path = runCatching { URI(url.trim()).rawPath }.getOrNull().orEmpty()
        return CAPTCHA_HOSTS.any(::under) || CAPTCHA_PATHS.any { (d, p) -> under(d) && path.startsWith(p) } ||
            CAPTCHA_HOST_WORDS.any { it in h }
    }
}
