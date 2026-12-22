package com.wangzan101.ultronpro.core.cap.web

import com.wangzan101.ultronpro.core.screen.uistate.KeyCombo
import com.wangzan101.ultronpro.core.screen.uistate.ActionResult
import com.wangzan101.ultronpro.core.screen.uistate.ScreenPort
import kotlinx.serialization.json.JsonObject
import com.wangzan101.ultronpro.core.screen.uistate.PageDialog

data class TabInfo(val tabId: String, val url: String, val title: String, val current: Boolean)

/**
 * [externalLink]: The page will jump to App (intent:/custom protocol/app store), there is no jump.
 * [settled]: When there are DevTools, it is true when the network is idle and the page is quiet after loading, and it is false when the upper limit is not quiet; it is null when there is no DevTools.
 * [netError]: The error code given by the browser when the main document is not opened (such as net::ERR_NAME_NOT_RESOLVED); if it is opened, it is null.
 * [upgradedFrom]: The original http URL when trying again using https after plaintext http is rejected.
 * [download]: The URL is actually a file. This time it is opened and turned into a download; its download record.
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
    /** The loading page pops up and is still waiting for a reply (the loading wait stops when it appears). */
    val dialog: PageDialog? = null,
)

/**
 * A paragraph of the whole page text; [links] and [images] are (text or description, address); [nextOffset] is the starting point of the next paragraph, and it is null after reading.
 * [quality] is the quality signal of reading the page (available when pressing [PageRead] to read); [netError] is the error code given by the browser when opening the URL in the background tag fails.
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

/** [file] Path to Sandbox /workspace/downloads/<Name>;[status] Yes done|failed|running。 */
data class DownloadInfo(val file: String, val bytes: Long, val mime: String?, val status: String, val error: String?)

/**
 * Result of web_keep_open: When [keep] is true, this page ([tabId], [url], [title], site [host]) will remain in the background and continue to run after the task is completed.
 * At most [hours] hours; [replaces] is another page of the site left at the moment (it will be closed when the task ends), not null. When [keep] is false, the remaining pages in this task are cancelled.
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

/** The current tab is the page the user is looking at in the ULTRON-PRO browser (borrowed): it is not closed with the task, and there is no need to keep it. */
class WebTabIsUsers(val tabId: String) : Exception("tab $tabId is the user's own page")

/** The result of web_site_mode: [host] The site of the current page, [mobile] Now use the mobile version, [reloaded] The current page has been reloaded according to the new version. */
data class SiteModeResult(val host: String, val mobile: Boolean, val reloaded: Boolean)

sealed interface EvalJs {
    /** [json] is the result of desensitization and truncation; [fresh]: This time, a new world for reading tags is created, and the ones that previously existed in the state are gone. */
    data class Ok(val json: String, val truncated: Boolean, val fresh: Boolean = false) : EvalJs

    /**
     * [error] is script_error|timeout|read_only (the script wants to change the page)|invalid_selector|blocked_network|blocked_navigation|
     * limit_exceeded|network_error|too_large|navigated(page changed document)|devtools_unavailable|no_tab_open.
     */
    data class Failed(val error: String, val message: String) : EvalJs
}

/** The condition of web_wait_for; [wire] is the way it is written in the tool parameters. */
enum class WaitKind(val wire: String) {
    TEXT_PRESENT("text_present"), TEXT_ABSENT("text_absent"), NETWORK_IDLE("network_idle"), URL_CONTAINS("url_contains");

    companion object {
        fun of(wire: String): WaitKind? = entries.firstOrNull { it.wire == wire }
    }
}

/** [met]: The condition is established within the time limit; [url] is the address at the end. */
data class WaitOutcome(val met: Boolean, val waitedMs: Long, val url: String?)

/** There is no DevTools session for the current tag (the system does not support it and cannot be connected): the tool result to be recorded using the network is devtools_unavailable. */
class DevtoolsUnavailable : Exception("devtools unavailable")

/** Web page tags: Add unique navigation, page reading, tags, download and upload to the same set of interfaces for mobile phone screen reading/operation. */
interface WebPort : ScreenPort {
    suspend fun navigate(url: String, newTab: Boolean): NavResult
    /** [scrollLazy]: Trigger the scrolling of lazy loading content before reading (the page will move); it is false when verifying and collecting evidence, and it will only read without scrolling. */
    suspend fun readPage(maxChars: Int, offset: Int, scrollLazy: Boolean = true): PageText

    /**
     * The reading method of web_read_page: with quality signal, folded list block; [PageRead.url] is opened in the temporary background tag when given, closed after reading, and the current tag is not moved.
     * When background reading is not supported, [UnsupportedOperationException] is thrown for url.
     */
    suspend fun read(req: PageRead): PageText =
        if (req.url == null) readPage(req.maxChars, req.offset, req.lazy) else throw UnsupportedOperationException("background reads are not available")
    /**
     * Read script: Run KK0KL, upper limit [timeoutMs], in the world of reading on the current real page of the label;
     * [args] are the parameters of the site command (args in the script). Several calls on the same document with the same tag share state.
     * If DevTools cannot be used, it will be reported as devtools_unavailable and other methods will not be returned.
     */
    suspend fun evaluate(script: String, timeoutMs: Long, args: JsonObject? = null): EvalJs
    suspend fun tabs(): List<TabInfo>
    suspend fun switchTab(tabId: String): TabInfo?
    suspend fun closeTab(tabId: String): Boolean
    /** [UnsupportedOperationException] is thrown when the download function is not connected, and the tool result is downloads_unavailable. */
    suspend fun downloads(): List<DownloadInfo>
    suspend fun upload(ref: String, snapshotId: String, paths: List<String>): ActionResult
    suspend fun historyBack(): ActionResult
    /**
     * The site of the current label changes to the mobile version or desktop version of the web page (default desktop version), remembers by site, and reloads the current page.
     * If the web page is not opened, it is null; if it is not supported, [UnsupportedOperationException] will be thrown.
     */
    suspend fun setSiteMode(mobile: Boolean): SiteModeResult? = throw UnsupportedOperationException("site mode is not available")

    /**
     * After the task ends, leave the current label and continue running (when [keep] is false, cancel the remaining page in this task). By default, all tabs are closed at the end of the task; the remaining page will be
     * [KeepOpenResult.hours] hours, with only one page left in the world. The unopened web page is null; currently the tag is to be thrown [WebTabIsUsers] when the user has its own page;
     * Throws [UnsupportedOperationException] when not supported.
     */
    suspend fun keepOpen(keep: Boolean, reason: String): KeepOpenResult? = throw UnsupportedOperationException("keeping a page open is not available")

    /** The version used by the current label at the moment: `mobile` or `desktop`; if there is no open web page or it is not known, it is null. */
    suspend fun siteMode(): String? = null

    /**
     * Runs KK0KL, `ultronpro.*` callback from [bridge] back to ULTRON-PRO; cap [timeoutMs] in the world of isolation on the current label real page.
     * If DevTools cannot be used, it will be reported as devtools_unavailable and other methods will not be returned.
     */
    suspend fun runScript(code: String, timeoutMs: Long, bridge: ScriptBridge): ScriptRun =
        ScriptRun.Failed(DEVTOOLS_UNAVAILABLE, "Page scripts need the page's DevTools connection, which is not available here.")

    // web_interact: An action that requires a DevTools session; returns devtools_unavailable when the connection is not available, and does not pretend to do it.
    suspend fun hover(at: WebPoint): ActionResult = ActionResult.Failed(DEVTOOLS_UNAVAILABLE)
    suspend fun drag(from: WebPoint, to: WebPoint, steps: Int): ActionResult = ActionResult.Failed(DEVTOOLS_UNAVAILABLE)
    /** Select an item in the native drop-down box; [option] is the display text or value of the option. */
    suspend fun selectOption(ref: String, snapshotId: String, option: String): ActionResult = ActionResult.Failed(DEVTOOLS_UNAVAILABLE)
    /** Page box to answer the second-rate response to the current tab (see [PageDialogs]); [text] only for input frames. No bullet box to no_dialog. */
    suspend fun answerDialog(accept: Boolean, text: String?): ActionResult = ActionResult.Failed(NO_DIALOG)
    /** Press the key combination once for the current focus. */
    suspend fun pressCombo(combo: KeyCombo): ActionResult = ActionResult.Failed(DEVTOOLS_UNAVAILABLE)
    /** The XHR/fetch response recorded by the current tag (without body), old one first. [DevtoolsUnavailable] is thrown when there are no DevTools. */
    suspend fun captures(urlContains: String?, method: String?, sinceLastAction: Boolean): List<CapturedResponse> = throw DevtoolsUnavailable()

    /** Get a response, bring it if you can get the body (JSON/text, not too big); if not in the record, it will be null. [DevtoolsUnavailable] is thrown when there are no DevTools. */
    suspend fun capture(id: String): CapturedResponse? = throw DevtoolsUnavailable()

    /** Wait until [kind] is established, at most [timeoutMs]. Depending on the network conditions, [DevtoolsUnavailable] will be thrown when there is no DevTools. */
    suspend fun waitFor(kind: WaitKind, value: String?, timeoutMs: Long): WaitOutcome = throw DevtoolsUnavailable()

}

/** The landing point of web_interact: reading screen number, or view pixel coordinates. */
sealed interface WebPoint {
    data class Ref(val ref: String, val snapshotId: String) : WebPoint
    data class Xy(val x: Int, val y: Int) : WebPoint
}

const val DEVTOOLS_UNAVAILABLE = "devtools_unavailable"
const val NO_DIALOG = "no_dialog"
/** There is a pop-up box on the page waiting for a reply: do not do any other actions, reply first. */
const val DIALOG_OPEN = "dialog_open"

/** The current label is being handed over to the user for processing (taking over); use this method to report non-ActionResult, and the tool result is handed_over. */
class WebTabHandedOver(val tabId: String) : Exception("tab $tabId is with the user")

/** The page pop-up box on the current label is hanging (the page is stopped): Use this method to read the page and open the URL. The tool result is dialog_open. */
class WebDialogOpen(val tabId: String) : Exception("tab $tabId has a page dialog open")

/** The rendering process of the label collapses (or is systematically recycled), the tag is destroyed; the return of non-ActionResult methods is reported using it, and the tool result is tab_crashed. */
class WebTabCrashed(val tabId: String) : Exception("tab $tabId crashed")
