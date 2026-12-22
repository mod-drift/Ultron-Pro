package com.wangzan101.ultronpro.cap.web

import android.webkit.WebSettings
import com.wangzan101.ultronpro.core.cap.web.PageText
import com.wangzan101.ultronpro.core.cap.web.PageDigest
import com.wangzan101.ultronpro.core.cap.web.PageRead
import com.wangzan101.ultronpro.core.cap.web.WebBarrier
import com.wangzan101.ultronpro.core.cap.web.WebDialogOpen
import com.wangzan101.ultronpro.core.cap.web.WebTabCrashed
import com.wangzan101.ultronpro.core.cap.web.WebUrlPolicy
import com.wangzan101.ultronpro.core.cap.web.SettlePolicy
import com.wangzan101.ultronpro.core.cap.web.segment
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import com.wangzan101.ultronpro.cap.web.WebScreen.Companion.QUIET_MS
import com.wangzan101.ultronpro.cap.web.WebScreen.Companion.CAP_MS
import com.wangzan101.ultronpro.cap.web.WebScreen.Companion.CONTENT_POLL_MS
import com.wangzan101.ultronpro.cap.web.WebScreen.Companion.CONTENT_STABLE_POLLS
import com.wangzan101.ultronpro.cap.web.WebScreen.Companion.CONTENT_EMPTY_POLLS
import com.wangzan101.ultronpro.cap.web.WebScreen.Companion.CONTENT_CAP_MS
import com.wangzan101.ultronpro.cap.web.WebScreen.Companion.CONTENT_AFTER_SCROLL_CAP_MS
import com.wangzan101.ultronpro.cap.web.WebScreen.Companion.BACKGROUND_READS
import com.wangzan101.ultronpro.cap.web.WebScreen.Companion.backgroundReads
import com.wangzan101.ultronpro.cap.web.WebScreen.Companion.BACKGROUND_CRASHED
import com.wangzan101.ultronpro.cap.web.WebScreen.Companion.BACKGROUND_DOWNLOAD
import com.wangzan101.ultronpro.cap.web.WebScreen.Companion.BACKGROUND_DIALOG
import com.wangzan101.ultronpro.cap.web.WebScreen.Companion.NO_POOL
import com.wangzan101.ultronpro.cap.web.WebScreen.Companion.NAVIGATE_TIMEOUT_MS
import com.wangzan101.ultronpro.cap.web.WebScreen.Companion.CLEARTEXT

// Web screen: extract text and background by tab
/**
 * Wait for the text to be stable before reading the first paragraph ([PageRead.lazy] and offset is 0), scroll a few screens to trigger lazy loading, wait again, and scroll back to the original position after reading;
 * The following segments will not roll if they are not equal. How to spell the text, how to fold it, and how to judge the quality [PageDigest].
 */
internal suspend fun WebScreen.digestTab(tab: WebTab, req: PageRead): PageText {
    val s = script(tab)
    val first = req.lazy && req.offset == 0
    var lazy: String? = null
    try {
        if (first) {
            contentStable(tab, CONTENT_CAP_MS)
            lazy = s.startLazy()
            if (lazy != null) contentStable(tab, CONTENT_AFTER_SCROLL_CAP_MS)
        }
        val raw = s.digest()
        if (tab.crashed) throw WebTabCrashed(tab.id)
        raw ?: return PageText(url(tab).orEmpty(), title(tab), "", emptyList(), emptyList(), false, null)
        val d = PageDigest.parse(raw)
        val r = PageDigest.render(d, req.unfold)
        val status = tab.httpErrorStatus
        val pageUrl = d.url.ifEmpty { url(tab).orEmpty() }
        val check = WebBarrier.classify(PageDigest.barrierFacts(d, status, WebUrlPolicy.host(pageUrl)))
        val seg = req.segment(r.text)
        return PageText(
            url = pageUrl, title = d.title, text = seg.text, links = r.links, images = d.images,
            truncated = seg.truncated, nextOffset = seg.nextOffset,
            quality = PageDigest.quality(d, r, check, status),
        )
    } finally {
        lazy?.let { s.endLazy(it) }
    }
}

/** The text (length, abstract) is considered stable only if it remains unchanged several times in a row, at most [capMs]. */
internal suspend fun WebScreen.contentStable(tab: WebTab, capMs: Long): Boolean = SettlePolicy.contentStable(
    clock, { if (tab.crashed) null else script(tab).contentSample() }, CONTENT_POLL_MS, CONTENT_STABLE_POLLS, CONTENT_EMPTY_POLLS, capMs,
)

/**
 * Open [url] in the temporary background tag to read a paragraph, and close it after reading (it will also close if an error occurs or cancels). At most [BACKGROUND_READS] simultaneously (all processes).
 * If it cannot be opened, becomes a download, or crashes, it will be recorded in [PageText.netError].
 */
internal suspend fun WebScreen.readInBackground(req: PageRead, url: String): PageText {
    val pool = pool ?: throw UnsupportedOperationException(NO_POOL)
    val task = taskId!!
    return backgroundReads.withPermit {
        val tab = withContext(Dispatchers.Main) {
            pool.openBackground(task, host.width, host.height).also {
                // Read the data by web site for this moment: the main document is asked about the server (WebTab.load) every time it is loaded, the price of the page script is added, the inventory is also drawn
                // It is also possible to get an old copy that does not indicate the validity period, and the data source writes the old price into the database as the current price. Close the temporary tag after reading it, and the entire page will not be cached and will only be downloaded once.
                it.view.settings.cacheMode = WebSettings.LOAD_NO_CACHE
            }
        }
        fun failed(error: String) = PageText(url, "", "", emptyList(), emptyList(), false, null, netError = error)
        try {
            tab.load(url, NAVIGATE_TIMEOUT_MS)
            if (!tab.crashed && tab.mainFrameError?.contains(CLEARTEXT) == true && url.startsWith("http://", ignoreCase = true)) {
                tab.load("https://" + url.substring("http://".length), NAVIGATE_TIMEOUT_MS)
            }
            when {
                tab.crashed -> failed(BACKGROUND_CRASHED)
                tab.loadBecameDownload -> failed(BACKGROUND_DOWNLOAD)
                tab.mainFrameError != null -> failed(tab.mainFrameError!!)
                else -> {
                    if (tab.lastLoadFinished) awaitQuiet(tab, QUIET_MS, CAP_MS)
                    // & Close with the current tab: Do not read the page when it is loaded with the JS dialog (page script does not reply at this time); temporary tabs are off immediately, as is the case
                    try { dialogGuard(tab); digestTab(tab, req) } catch (e: WebTabCrashed) { failed(BACKGROUND_CRASHED) } catch (e: WebDialogOpen) { failed(BACKGROUND_DIALOG) }
                }
            }
        } finally {
            withContext(NonCancellable + Dispatchers.Main) { pool.close(tab.id) }
        }
    }
}
