package com.wangzan101.ultronpro.cap.web

import com.wangzan101.ultronpro.core.cap.web.KEEP_OPEN_HOURS
import com.wangzan101.ultronpro.core.cap.web.KeptPageClose
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The external appearance of the page that remains in the background and continues to run after the task is: from which conversation, which round ([conversationId], [runId]), and the original words of that round [goal],
 * The site, address, title of the page, the time to leave and the time to automatically shut down (wall clock, milliseconds).
 */
data class KeptPage(
    val id: Long,
    val conversationId: String,
    val runId: String?,
    val goal: String,
    val host: String,
    val url: String?,
    val title: String?,
    val keptAt: Long,
    val closesAt: Long,
)

/** Who is the task that left the page: dialogue, running record number, original words. */
data class KeptOrigin(val conversationId: String, val runId: String?, val goal: String)

/**
 * Pure logic of keeping pages (without touching WebView): at most one page globally, keep the new one and close the old one first ([KeptPageClose.Replaced]); go to [closesAt][KeptPage.closesAt] and close it with [expireIfDue];
 * When closing, release the thing in your hand ([release]) and report to [onClosed] (written into the round of source dialogue). [H] is what really holds the page up (the label and its display).
 * Remember the page that was recently closed and the reason, and you can make it up even if the task round has not yet been written into the dialogue ([recordFor]). The time is given by the caller, and a fake clock is used in the test. Thread safe.
 */
class KeptPageSlot<H>(
    private val clock: () -> Long,
    private val release: (H) -> Unit,
    private val onClosed: (KeptPage, KeptPageClose) -> Unit = { _, _ -> },
    private val ttlMs: Long = KEEP_OPEN_HOURS * HOUR_MS,
) {
    private val _page = MutableStateFlow<KeptPage?>(null)
    /** The page left at the moment; not null. */
    val page: StateFlow<KeptPage?> = _page.asStateFlow()

    private var held: H? = null
    private var counter = 0L
    private var lastClosed: Pair<KeptPage, KeptPageClose>? = null

    /** Leave the page held by [handle]; if a page is already left, close it first. Return to the newly left page. */
    fun keep(handle: H, origin: KeptOrigin, host: String, url: String?, title: String?): KeptPage {
        close(KeptPageClose.Replaced)
        val now = clock()
        val p = synchronized(this) {
            held = handle
            KeptPage(++counter, origin.conversationId, origin.runId, origin.goal, host, url, title, now, now + ttlMs).also { _page.value = it }
        }
        return p
    }

    /** Close the remaining page; return false if there is no remaining page. */
    fun close(reason: KeptPageClose): Boolean {
        val (p, h) = synchronized(this) {
            val p = _page.value ?: return false
            val h = held
            held = null
            _page.value = null
            lastClosed = p to reason
            p to h
        }
        h?.let { runCatching { release(it) } }
        onClosed(p, reason)
        return true
    }

    /** Only close the [id] page while it is still there (the callbacks for crash and recycling will arrive late, so don’t close the wrong page that is left later). */
    fun closeIf(id: Long, reason: KeptPageClose): Boolean = if (_page.value?.id == id) close(reason) else false

    /** Close it when the time is up ([KeptPageClose.Expired]); return true when it is closed. */
    fun expireIfDue(): Boolean {
        val p = _page.value ?: return false
        return if (clock() >= p.closesAt) closeIf(p.id, KeptPageClose.Expired) else false
    }

    /** How long is left before automatic shutdown (milliseconds, not less than 0); if not left, it is null. */
    fun remainingMs(): Long? = _page.value?.let { (it.closesAt - clock()).coerceAtLeast(0) }

    @Synchronized
    fun handle(): H? = held

    /**
     * The remaining pages to be recorded in that round of running [runId]: (site, reason for shutdown); the reason is null when it is still retained, and it is null when there is no remaining page in this round.
     * The dialogue was only written in the round at the end of the mission. During this period, the page may have been closed (collapsed, pushed out by a new one), but it can still be found here.
     */
    @Synchronized
    fun recordFor(runId: String?): Pair<String, String?>? {
        if (runId == null) return null
        _page.value?.takeIf { it.runId == runId }?.let { return it.host to null }
        return lastClosed?.takeIf { it.first.runId == runId }?.let { (p, r) -> p.host to r.wire }
    }

    companion object {
        const val HOUR_MS = 3_600_000L
    }
}
