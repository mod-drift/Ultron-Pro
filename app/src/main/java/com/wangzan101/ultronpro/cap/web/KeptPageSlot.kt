package com.wangzan101.ultronpro.cap.web

import com.wangzan101.ultronpro.core.cap.web.KEEP_OPEN_HOURS
import com.wangzan101.ultronpro.core.cap.web.KeptPageClose
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * After the task ends, the page left running in the backend looks like it looks like it appears externally: from which round of dialogue ([[conversationId], [[runId]), and the original words of that round [[goal]].
 * The page's site, address, title, the moment it is left and the moment it automatically closes (wall clock, milliseconds).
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

/** Who is the task of leaving pages: conversation, run record number, original quote. */
data class KeptOrigin(val conversationId: String, val runId: String?, val goal: String)

/**
 * Pure logic for leaving pages (without WebView): up to one page globally, keep new ones before closing old ones ([KeptPageClose.Replaced]); Turn off [[closesAt][KeptPage.closesAt] by [expireIfDue];
 * When closing it, drop what you are holding ([release]) and report to [onClosed] (the round of the source dialogue). [H] is what truly supports the page (tags and their display).
 * Remember the most recently closed page and the reason. If the quest round hasn't been written into the dialogue yet ([recordFor]), you can also add it. Time is given by the caller, and a fake clock is used in testing. Thread safety.
 */
class KeptPageSlot<H>(
    private val clock: () -> Long,
    private val release: (H) -> Unit,
    private val onClosed: (KeptPage, KeptPageClose) -> Unit = { _, _ -> },
    private val ttlMs: Long = KEEP_OPEN_HOURS * HOUR_MS,
) {
    private val _page = MutableStateFlow<KeptPage?>(null)
    /** The page left at this moment; Not null. */
    val page: StateFlow<KeptPage?> = _page.asStateFlow()

    private var held: H? = null
    private var counter = 0L
    private var lastClosed: Pair<KeptPage, KeptPageClose>? = null

    /** Leaving pages that are [handle] supported; Close it when you have already left one page. Return to the newly left page. */
    fun keep(handle: H, origin: KeptOrigin, host: String, url: String?, title: String?): KeptPage {
        close(KeptPageClose.Replaced)
        val now = clock()
        val p = synchronized(this) {
            held = handle
            KeptPage(++counter, origin.conversationId, origin.runId, origin.goal, host, url, title, now, now + ttlMs).also { _page.value = it }
        }
        return p
    }

    /** Close the page you retained; Returns false for non-retained items. */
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

    /** Only close the [id] page while it is still available (crashes or recalled callbacks are delayed, so don't accidentally close the later saved page). */
    fun closeIf(id: Long, reason: KeptPageClose): Boolean = if (_page.value?.id == id) close(reason) else false

    /** When the time comes, turn it off ([KeptPageClose.Expired]); Returns true when turned off. */
    fun expireIfDue(): Boolean {
        val p = _page.value ?: return false
        return if (clock() >= p.closesAt) closeIf(p.id, KeptPageClose.Expired) else false
    }

    /** How long is left to automatically shut down (milliseconds, not less than 0); Items not kept are null. */
    fun remainingMs(): Long? = _page.value?.let { (it.closesAt - clock()).coerceAtLeast(0) }

    @Synchronized
    fun handle(): H? = held

    /**
     * Pages to note during the run of [runId]: (site, reason for closing); When still retained, the reason is null; this round no page is null.
     * The quest is only written in the dialogue at the end, during which the page may have already closed (crashed, replaced by a new leftover), but it can still be provided here.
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
