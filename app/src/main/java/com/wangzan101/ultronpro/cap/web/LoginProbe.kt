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

/** The login status seen on the page. */
enum class LoginState { SignedIn, SignedOut, Unknown }

/**
 * To determine the page signs used to determine the login status, only take what is visible in the account area at the top of the page (header, navigation bar, banner, or the top section of the page):
 * [url] Current address; [passwordVisible] There is a visible password box on the page; [account] Visible links and button text in the account area;
 * [avatars] Avatars visible in the account area (comments, lists, and articles are not counted).
 */
data class LoginSignals(
    val url: String?,
    val passwordVisible: Boolean,
    val account: List<String>,
    val avatars: Int,
)

/**
 * General login status judgment, does not recognize specific websites:
 * - Login:"Exit login" is visible in the account area. / log out"A link of the kind(The whole text is it, or it starts with it.),Or "Personal Center." / my account* The entrances *,
 * And there is no visible login entrance;
 * - Exited: a password box can be seen or a "entry to / sign in" entry can be seen in the account area, and no account entry or face;
 * - The headpiece is used only to deny that it has been "retired" and cannot be considered as already registered; the address is like a login page (one-point login, pass on) without drawing any conclusions.
 * The rest are [LoginState.Unknown]: the registration form does not move.
 */
object LoginProbe {
    private val LOGIN_PATH = Regex("""(^|[/_.-])(log-?in|sign-?in|sign_in|logon|passport|sso|oauth|authorize|auth/login|account/login|user/login)([/_.?#-]|$)""", RegexOption.IGNORE_CASE)
    /** The whole text is the word (too common, most of it begins with other meanings, such as "out of full screen"). */
    private val LOGOUT_EXACT = setOf("Quit", "Write-offs", "logout", "signout")
    /** The entire text is it, or starts with it (followed by at most [LOGOUT_SLACK] words). */
    private val LOGOUT = listOf("Exit Login", "Exit Account", "Safe exit", "Log-out", "log out", "sign out", "log off")
    /** Those with these words are not exit links (instructions for canceling accounts, help pages). */
    private val NOT_LOGOUT = listOf("Annotations", "Help", "Information", "Agreements", "Account write-off", "Write-off account number", "Write-off accounts", "help", "how to", "delete account")
    private val SIGN_IN = listOf("Login", "Login", "Please log in", "Login Now", "Login / registration", "Register / login", "Login / registration", "Register / login", "log in", "login", "sign in", "signin", "sign in / register", "sign up / log in")
    private val ACCOUNT = listOf("Personal centre", "My account number", "My account", "Account Settings", "Account Settings", "my account", "your account", "account settings")
    /** After the word "exit," it's a few more words.(Like "out of login" >」「Log out of Example* Not really *,It's too long a sentence.)。 */
    private const val LOGOUT_SLACK = 4

    fun classify(s: LoginSignals): LoginState {
        val texts = s.account.map(::norm)
        val logout = texts.any(::isLogout)
        val account = texts.any { t -> ACCOUNT.any { t == it || t.startsWith(it) } }
        val signIn = texts.any { it in SIGN_IN }
        // Login, single-point login, authorization pages mostly on the way: no conclusion, no registration form
        if (loginUrl(s.url)) return LoginState.Unknown
        if (s.passwordVisible && !logout) return LoginState.SignedOut
        if ((logout || account) && !signIn && !s.passwordVisible) return LoginState.SignedIn
        if (signIn && !logout && !account && s.avatars == 0) return LoginState.SignedOut
        return LoginState.Unknown
    }

    private fun isLogout(t: String) =
        NOT_LOGOUT.none { t.contains(it) } &&
            (t in LOGOUT_EXACT || LOGOUT.any { w -> t == w || (t.startsWith(w) && t.length <= w.length + LOGOUT_SLACK) })

    /** The address is login, single sign-on or authorization page: identified by path (login mentioned in the query string does not count). */
    fun loginUrl(url: String?): Boolean {
        val path = url?.let { runCatching { URI(it.trim()).rawPath }.getOrNull() } ?: return false
        return LOGIN_PATH.containsMatchIn(path)
    }

    private fun norm(t: String) = t.trim().lowercase().replace(Regex("\\s+"), " ")

    /** Parse [SCRIPT] The result returned by evaluateJavascript (a JSON string literal); if not read, it will be null. */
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
     * A read-only script that collects signs in the main frame of the page: only reads the DOM, does not change the page, and does not send requests. Go at most [SCAN_BUDGET] elements in document order;
     * The account area is in the header/navigation/banner, or the top edge is within the top 160 pixels of the page; avatars in comments, list items, and articles are not counted.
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
if(/avatar|Head/i.test(k)&&(r=vis(e))&&top(e,r)&&!e.closest('article,li,[class*=comment],[class*=list],[class*=feed]'))out.avatars++;}}
return JSON.stringify(out);}catch(x){return null;}})()"""

    private const val SCAN_BUDGET = 4000
    private const val TAG = "UltronProLoginProbe"
    /** Parsing, judgment and writing the registration table are all placed on it, and it does not occupy the main thread. */
    private val worker = Executors.newSingleThreadExecutor { r -> Thread(r, "ultronpro-login-probe").apply { isDaemon = true } }

    /**
     * Main thread adjustment: Take a look at the login status on the [tab] current page (the script runs on the page), parsing and judgment are done on the background thread, and callbacks (site host name, status) are also on the background thread.
     * There is no callback when the tag is no longer available, is still loading, cannot be read, or has been moved to another website while reading.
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
