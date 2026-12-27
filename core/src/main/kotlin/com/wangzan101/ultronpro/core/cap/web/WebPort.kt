package com.wangzan101.ultronpro.core.cap.web

import com.wangzan101.ultronpro.core.screen.uistate.KeyCombo
import com.wangzan101.ultronpro.core.screen.uistate.ActionResult
import com.wangzan101.ultronpro.core.screen.uistate.ScreenPort
import kotlinx.serialization.json.JsonObject
import com.wangzan101.ultronpro.core.screen.uistate.PageDialog

data class TabInfo(val tabId: String, val url: String, val title: String, val current: Boolean)

/**
 * [externalLink]: The page should jump to the App (intent:/custom protocol/app store), no jump.
 * [settled]: When DevTools is available, after loading, if the network is idle and the page is quiet, it is true; if the cap is not quiet, it is false; No DevTools is null.
 * [netError]: Error code provided by the browser when the main document is not opened (e.g., net::ERR_NAME_NOT_RESOLVED); Enabled as null.
 * [upgradedFrom]: The original HTTP URL when retrying with HTTPS after plaintext HTTP is rejected.
 * [download]: The URL is actually a file, but this time opening it turns into downloading; Its download history.
 */
data class NavResult(
    val tab: TabInfo,
    val loaded: Boolean,
    val httpStatus: Int?,
    val newTab: Boolean,
    val externalLink: ExternalLink?,
    val settled: Boolean? = null,
    val netError: String? = null,
    val upgradedFrom: String? = null,
    val download: DownloadInfo? = null,
    /** The loading page popped up and was waiting for a reply (loading stopped when it appeared). */
    val dialog: PageDialog? = null,
)

/**
 * A paragraph of the entire main page; [links], [[images] is (text or description, address); [nextOffset] is the starting point of the next paragraph, reading as null.
 * [quality] is the quality signal for reading pages (read by [PageRead]); [netError] is an error code given by the browser when the URL fails to open in the backend tab.
 */
data class PageText(
    val url: String,
    val title: String,
    val text: String,
    val links: List<Pair<String, String>>,
    val images: List<Pair<String, String>>,
    val truncated: Boolean,
    val nextOffset: Int?,
    val quality: ReadQuality? = null,
    val netError: String? = null,
)

/** [file] is the sandbox path /workspace/downloads<Name>/; [status] is done|failed|running. */
data class DownloadInfo(val file: String, val bytes: Long, val mime: String?, val status: String, val error: String?)

/**
 * web_keep_open result: When [keep] is true, this page ([tabId], [[url], [title], and site [[host]) remains in the background and continues running after the task ends,
 * Up to [hours] hours; [replaces] is the site on another page left at this moment (it will be closed at the end of the task), not null. [keep] revokes the retention page in this task when set to false.
 */
data class KeepOpenResult(
    val keep: Boolean,
    val tabId: String?,
    val url: String?,
    val title: String?,
    val host: String?,
    val hours: Int,
    val replaces: String? = null,
)

/** The current tag is the page the user is viewing in the ULTRON-PRO browser (borrowed): it doesn't follow the quest and doesn't need to be kept. */
class WebTabIsUsers(val tabId: String) : Exception("tab $tabId is the user's own page")

/** web_site_mode result: [host] site on the current page, [mobile] now on mobile, [reloaded] current page reloaded with the new version. */
data class SiteModeResult(val host: String, val mobile: Boolean, val reloaded: Boolean)

sealed interface EvalJs {
    /** [json] is the result after desensitization and truncation; [fresh]: This time I created a new tag reading world; the ones that were previously in the state are gone. */
    data class Ok(val json: String, val truncated: Boolean, val fresh: Boolean = false) : EvalJs

    /**
     * [error] is script_error|timeout|read_only(script wants to modify the page)|invalid_selector|blocked_network|blocked_navigation|
     * limit_exceeded|network_error|too_large|navigated (page has changed documentation)|devtools_unavailable|no_tab_open.
     */
    data class Failed(val error: String, val message: String) : EvalJs
}

/** web_wait_for conditions; [wire] is the way to write it in the tool parameters. */
enum class WaitKind(val wire: String) {
    TEXT_PRESENT("text_present"), TEXT_ABSENT("text_absent"), NETWORK_IDLE("network_idle"), URL_CONTAINS("url_contains");

    companion object {
        fun of(wire: String): WaitKind? = entries.firstOrNull { it.wire == wire }
    }
}

/** [met]: The condition is valid within the time limit; [url] is the address at the end. */
data class WaitOutcome(val met: Boolean, val waitedMs: Long, val url: String?)

/** The current tag does not have a DevTools session (system not supported, cannot connect): the result of the tool to log via the network is devtools_unavailable. */
class DevtoolsUnavailable : Exception("devtools unavailable")

/** Web Tags: On the same interface for screen reading/operation on mobile phones, add unique web navigation, page reading, tags, downloads, and uploads. */
interface WebPort : ScreenPort {
    suspend fun navigate(url: String, newTab: Boolean): NavResult
    /** [scrollLazy]: Before reading, the lazy loading content is triggered once (the page will move); False during verification and forensic collection, read-only, no roll-up. */
    suspend fun readPage(maxChars: Int, offset: Int, scrollLazy: Boolean = true): PageText

    /**
     * web_read_page reading: with mass signal, collapsible list blocks; [PageRead.url] When enabled, open it in the temporary background tab and close it after reading, leaving the current tab untouched.
     * Background read time does not support URL throwing [UnsupportedOperationException].
     */
    suspend fun read(req: PageRead): PageText =
        if (req.url == null) readPage(req.maxChars, req.offset, req.lazy) else throw UnsupportedOperationException("background reads are not available")
    /**
     * Read script: Run read-only in the read world of the current tag's real page [script] (see [ReadScriptProtocol]), upper limit [timeoutMs];
     * [args] is a parameter of the site command (args in the script). Multiple calls to shared state on the same label and the same document.
     * DevTools cannot use the Times devtools_unavailable and does not revert other methods.
     */
    suspend fun evaluate(script: String, timeoutMs: Long, args: JsonObject? = null): EvalJs
    suspend fun tabs(): List<TabInfo>
    suspend fun switchTab(tabId: String): TabInfo?
    suspend fun closeTab(tabId: String): Boolean
    /** Before the download function is connected, throw [UnsupportedOperationException], and the tool result is downloads_unavailable. */
    suspend fun downloads(): List<DownloadInfo>
    suspend fun upload(ref: String, snapshotId: String, paths: List<String>): ActionResult
    suspend fun historyBack(): ActionResult
    /**
     * Change the site to the current tab to the mobile or desktop version (default desktop version), remember by site, and reload the current page.
     * Unopened webpages are null; Time-throwing [UnsupportedOperationException] is not supported.
     */
    suspend fun setSiteMode(mobile: Boolean): SiteModeResult? = throw UnsupportedOperationException("site mode is not available")

    /**
     * After the task ends, the current tag is left and the task continues running (if [keep] is false, the page in this task is revoked). By default, all tags are turned off at the end of a task; The page left behind is at most preserved
     * [KeepOpenResult.hours] hours, leaving only one page globally. Unopened webpages are null; The current tag is tossed when the user's own page is [WebTabIsUsers];
     * Time-throwing [UnsupportedOperationException] is not supported.
     */
    suspend fun keepOpen(keep: Boolean, reason: String): KeepOpenResult? = throw UnsupportedOperationException("keeping a page open is not available")

    /** The version used by the current tag: `mobile` or `desktop`; Unopened webpage or unknown to null. */
    suspend fun siteMode(): String? = null

    /**
     * In the isolated world of the current tagged real page, run [code] (async function body), and the call of `ultronpro.*` returns to ULTRON-PRO via [bridge]; Upper limit [timeoutMs].
     * DevTools cannot use the Times devtools_unavailable and does not revert other methods.
     */
    suspend fun runScript(code: String, timeoutMs: Long, bridge: ScriptBridge): ScriptRun =
        ScriptRun.Failed(DEVTOOLS_UNAVAILABLE, "Page scripts need the page's DevTools connection, which is not available here.")

    // web_interact: actions requiring a DevTools session; If you can't connect, return to devtools_unavailable and stop pretending
    suspend fun hover(at: WebPoint): ActionResult = ActionResult.Failed(DEVTOOLS_UNAVAILABLE)
    suspend fun drag(from: WebPoint, to: WebPoint, steps: Int): ActionResult = ActionResult.Failed(DEVTOOLS_UNAVAILABLE)
    /** Select one from the native dropdown box; [option] is the display text or value of the option. */
    suspend fun selectOption(ref: String, snapshotId: String, option: String): ActionResult = ActionResult.Failed(DEVTOOLS_UNAVAILABLE)
    /** Respond to the page pop-up on the current tag waiting for replies (see [PageDialogs]); [text] Only pop-ups are given to input boxes. No pop-up no_dialog. */
    suspend fun answerDialog(accept: Boolean, text: String?): ActionResult = ActionResult.Failed(NO_DIALOG)
    /** Press the key combination once on the current focus. */
    suspend fun pressCombo(combo: KeyCombo): ActionResult = ActionResult.Failed(DEVTOOLS_UNAVAILABLE)
    /** The XHR/fetch response recorded in the current tag (without body), with the old one coming first. Throw [DevtoolsUnavailable] when DevTools is not available. */
    suspend fun captures(urlContains: String?, method: String?, sinceLastAction: Boolean): List<CapturedResponse> = throw DevtoolsUnavailable()

    /** Take a response, and include it when you can take the body text (JSON/text, not too large); Not null in the record. Throw [DevtoolsUnavailable] when DevTools is not available. */
    suspend fun capture(id: String): CapturedResponse? = throw DevtoolsUnavailable()

    /** and [kind] is established, up to [timeoutMs]. Depends on network conditions; throw [DevtoolsUnavailable] without DevTools. */
    suspend fun waitFor(kind: WaitKind, value: String?, timeoutMs: Long): WaitOutcome = throw DevtoolsUnavailable()

}

/** web_interact Landing point: Reading screen number or view pixel coordinates. */
sealed interface WebPoint {
    data class Ref(val ref: String, val snapshotId: String) : WebPoint
    data class Xy(val x: Int, val y: Int) : WebPoint
}

const val DEVTOOLS_UNAVAILABLE = "devtools_unavailable"
const val NO_DIALOG = "no_dialog"
/** There was a pop-up on the page waiting for a reply: "Do nothing else, reply first." */
const val DIALOG_OPEN = "dialog_open"

/** The current tag is being handed over to the user for processing (taking over); Returns a non-ActionResult method with it, and the tool result is handed_over. */
class WebTabHandedOver(val tabId: String) : Exception("tab $tabId is with the user")

/** The current tab has a pop-up hanging (page freezes): To read the page and open a URL, use it to report it. The tool result is dialog_open. */
class WebDialogOpen(val tabId: String) : Exception("tab $tabId has a page dialog open")

/** The tag's rendering process crashed (or was reclaimed by the system), and the tag has been destroyed; Returns a non-ActionResult method with it, and the tool result is tab_crashed. */
class WebTabCrashed(val tabId: String) : Exception("tab $tabId crashed")
