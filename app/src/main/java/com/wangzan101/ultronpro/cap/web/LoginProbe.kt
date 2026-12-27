package com.wangzan101.ultronpro.cap.web

import android.util.Log
import com.wangzan101.ultronpro.core.cap.web.WebUrlPolicy
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import java.net.URI
import java.util.concurrent.Executors

/** The login status shown on the page. */
enum class LoginState { SignedIn, SignedOut, Unknown }

/**
 * The page signs used to check login status are only visible in the account area at the top of the page (header, navigation bar, banner, or the top section of the page):
 * [url] Current address; [passwordVisible] The page has a visible password box; [account] Visible link and button text in the account area;
 * [avatars] Profile pictures visible in the account area (excluding comments, lists, and articles).
 */
data class LoginSignals(
    val url: String?,
    val passwordVisible: Boolean,
    val account: List<String>,
    val avatars: Int,
)

/**
 * General login status check, not specific websites:
 * - Logged in: In the account area, you can see links like "Log out" (the entire text is "it" or starts with it), or entry points like "Personal Center / My Account".
 *   And there is no visible login portal;
 * - Logged out: Visible password box, or visible "Login / Sign in" entry in the account area without account entry or avatar;
 * - The avatar is only used to negate "logged out"; the user cannot mark the status as logged in; No conclusion is drawn when the address is on the login page (single sign-on, during pass redirect).
 * The rest are [LoginState.Unknown]: the registration form remains unchanged.
 */
object LoginProbe {
    private val LOGIN_PATH = Regex("""(^|[/_.-])(log-?in|sign-?in|sign_in|logon|passport|sso|oauth|authorize|auth/login|account/login|user/login)([/_.?#-]|$)""", RegexOption.IGNORE_CASE)
    /** The entire text is only considered 'it' (it's too common; things starting with it usually mean something else, like 'exit full screen'). */
    private val LOGOUT_EXACT = setOf("\u9000\u51fa", "\u6ce8\u9500", "logout", "signout")
    /** The entire text is 'it' or begins with 'it' (followed by at most [LOGOUT_SLACK] characters). */
    private val LOGOUT = listOf("\u9000\u51fa\u767b\u5f55", "\u9000\u51fa\u8d26\u53f7", "\u5b89\u5168\u9000\u51fa", "\u6ce8\u9500\u767b\u5f55", "log out", "sign out", "log off")
    /** Messages containing these words are not exit links (such as account cancellation instructions or help pages). */
    private val NOT_LOGOUT = listOf("Explanation", "Help", "It should be known", "Agreement", "Account cancellation", "Cancel the account", "Cancel the account", "help", "how to", "delete account")
    private val SIGN_IN = listOf("Log in", "Log in", "Please log in", "Log in now", "Log in/register", "Register/Log In", "Login / Register", "Register / Log in", "log in", "login", "sign in", "signin", "sign in / register", "sign up / log in")
    private val ACCOUNT = listOf("Personal center", "My account", "My account", "Account settings", "Account settings", "my account", "your account", "account settings")
    /** A few more words after words like "exit" count (e.g., "Log out of Example" > "Log out of Example" do not count; sentences that are too long are considered sentences). */
    private const val LOGOUT_SLACK = 4

    fun classify(s: LoginSignals): LoginState {
        val texts = s.account.map(::norm)
        val logout = texts.any(::isLogout)
        val account = texts.any { t -> ACCOUNT.any { t == it || t.startsWith(it) } }
        val signIn = texts.any { it in SIGN_IN }
        // Login, single sign-on, and authorization pages are mostly in the middle of redirecting: no conclusions are made, registration forms remain unchanged
        if (loginUrl(s.url)) return LoginState.Unknown
        if (s.passwordVisible && !logout) return LoginState.SignedOut
        if ((logout || account) && !signIn && !s.passwordVisible) return LoginState.SignedIn
        if (signIn && !logout && !account && s.avatars == 0) return LoginState.SignedOut
        return LoginState.Unknown
    }

    private fun isLogout(t: String) =
        NOT_LOGOUT.none { t.contains(it) } &&
            (t in LOGOUT_EXACT || LOGOUT.any { w -> t == w || (t.startsWith(w) && t.length <= w.length + LOGOUT_SLACK) })

    /** Address is a login, single sign-on, or authorization page: recognized by path (login mentioned in the query thread does not count). */
    fun loginUrl(url: String?): Boolean {
        val path = url?.let { runCatching { URI(it.trim()).rawPath }.getOrNull() } ?: return false
        return LOGIN_PATH.containsMatchIn(path)
    }

    private fun norm(t: String) = t.trim().lowercase().replace(Regex("\\s+"), " ")

    /** Parse the result of [SCRIPT] returned by evaluateJavascript (a JSON string literal); Cannot read as null. */
    fun parse(raw: String?): LoginSignals? {
        val inner = runCatching { (Json.parseToJsonElement(raw ?: return null) as? JsonPrimitive)?.contentOrNull }.getOrNull() ?: return null
        val o = runCatching { Json.parseToJsonElement(inner) as? JsonObject }.getOrNull() ?: return null
        return LoginSignals(
            url = (o["url"] as? JsonPrimitive)?.contentOrNull,
            passwordVisible = (o["pw"] as? JsonPrimitive)?.booleanOrNull == true,
            account = (o["account"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content },
            avatars = (o["avatars"] as? JsonPrimitive)?.intOrNull ?: 0,
        )
    }

    /**
     * Read-only scripts that collect signs within the main page framework: read-only DOM, no page changes, no requests sent. Navigate up to [SCAN_BUDGET] elements in document order;
     * The account area is in the header/navigation/banner, or the top edge is within the top 160 pixels of the page; Comments, list items, and avatars in articles do not count.
     */
    val SCRIPT = """(function(){try{
var out={url:location.href,pw:false,account:[],avatars:0},budget=$SCAN_BUDGET;
function vis(e){var r=e.getBoundingClientRect();if(r.width<2||r.height<2)return null;var c=getComputedStyle(e);return c.display!=='none'&&c.visibility!=='hidden'&&+c.opacity>0.05?r:null;}
function top(e,r){return r.top+scrollY<160||!!e.closest('header,nav,[role=banner],[role=navigation]');}
var w=document.createTreeWalker(document.body||document.documentElement,NodeFilter.SHOW_ELEMENT),e,n=0;
while((e=w.nextNode())&&n++<budget){var t=e.tagName,r;
if(t==='INPUT'){var y=(e.getAttribute('type')||'').toLowerCase();if(y==='password'&&!out.pw&&vis(e))out.pw=true;if(y!=='submit'&&y!=='button')continue;}
if(t==='A'||t==='BUTTON'||t==='INPUT'||e.getAttribute('role')==='button'||e.getAttribute('role')==='link'||e.getAttribute('role')==='menuitem'){
if(out.account.length>=60)continue;var s=String(e.innerText||e.value||e.getAttribute('aria-label')||e.getAttribute('title')||'').replace(/\s+/g,' ').trim();
if(s&&s.length<=24&&(r=vis(e))&&top(e,r))out.account.push(s);continue;}
if(t==='IMG'&&out.avatars<3){var k=(e.className&&typeof e.className==='string'?e.className:'')+' '+(e.getAttribute('alt')||'')+' '+(e.getAttribute('src')||'');
if(/avatar|\u5934\u50cf/i.test(k)&&(r=vis(e))&&top(e,r)&&!e.closest('article,li,[class*=comment],[class*=list],[class*=feed]'))out.avatars++;}}
return JSON.stringify(out);}catch(x){return null;}})()"""

    private const val SCAN_BUDGET = 4000
    private const val TAG = "UltronProLoginProbe"
    /** Parsing, judgment, and writing the registration table are all placed on it and do not occupy the main thread. */
    private val worker = Executors.newSingleThreadExecutor { r -> Thread(r, "ultronpro-login-probe").apply { isDaemon = true } }

    /**
     * Main thread call: Check the login status on the current page [tab] (scripts run within the page), parse and judge on the background thread, and callbacks (site hostname, status) are also in the background thread.
     * Tags are no longer available, still loading, cannot be read, and when loading is done by another website, no callback occurs.
     */
    fun probe(tab: WebTab, onResult: (String, LoginState) -> Unit) {
        if (tab.destroyed || tab.crashed || tab.loading) return
        val host = tab.view.url?.takeIf { it.startsWith("http") }?.let(WebUrlPolicy::host) ?: return
        tab.view.evaluateJavascript(SCRIPT) { raw ->
            worker.execute {
                val signals = parse(raw) ?: return@execute
                if (signals.url?.let(WebUrlPolicy::host) != host) return@execute
                val state = classify(signals)
                Log.i(TAG, "login probe $host: $state")
                onResult(host, state)
            }
        }
    }
}
