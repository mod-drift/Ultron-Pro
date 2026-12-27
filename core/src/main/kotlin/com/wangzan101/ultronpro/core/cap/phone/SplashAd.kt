package com.wangzan101.ultronpro.core.cap.phone

import com.wangzan101.ultronpro.core.screen.uistate.ScreenPort
import com.wangzan101.ultronpro.core.screen.uistate.SkipNode
import com.wangzan101.ultronpro.core.screen.uistate.SkipScan
import com.wangzan101.ultronpro.core.screen.uistate.SplashMemory
import com.wangzan101.ultronpro.core.screen.uistate.VisibleTextLine
import com.wangzan101.ultronpro.core.screen.uistate.screenAttempt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Splash screen ads: The "Skip" button on the app screen during the first few seconds it opens. After opening the app and handing the interface over to the model, it locally recognizes it and clicks directly.
 * Saves one step in model calls and ad countdowns. Only during the first opening period, other "skips" (boot pages, video openings) are not under its control.
 *
 * Method (Android universal, brand not distinct): Do not read the entire tree; let the system search by word and control ID ([ScreenPort.skipScan]), only retrieve a few controlled components that hit the mark.
 * Recognition: Text or descriptions are similar to "Skip," "Skip 3," "3s Skip," "Skip Ad," or "Close Ad"; Or there are no text, and the ID has a small button with skip.
 * The buttons are small (less than half the screen width, one-eighth the screen height), and there aren't many elements on the entire page (only a few splash pages).
 * If you can't read the control tree (the ad is on the canvas or webpage), and the entire page is almost empty, use the local literacy to find the same character and click by position.
 */
object SplashAd {
    /** A key point of "skipping": pixel coordinates, [how] is the way to recognize (tree / OCR). */
    data class Target(val x: Int, val y: Int, val label: String, val how: String)

    private val SKIP_WORD = "(\u8df3\u8fc7|\u8df3\u904e|skip)"
    private val COUNT = "(\\d{1,2}(s|\u79d2|sec)?)"
    private val AD_WORD = "(\u5e7f\u544a|\u5ee3\u544a|ads?)"
    private val SKIP_TEXT = Regex("^$COUNT?$SKIP_WORD$AD_WORD?$COUNT?$", RegexOption.IGNORE_CASE)
    private val CLOSE_AD_TEXT = Regex("^$COUNT?(\u5173\u95ed|\u95dc\u9589|close)$AD_WORD$COUNT?$|^$COUNT(\u5173\u95ed|\u95dc\u9589|close)$", RegexOption.IGNORE_CASE)
    private val PUNCT = Regex("[\\s|\uff5c/()\uff08\uff09\\[\\]\u3010\u3011<>\u300a\u300b\u00b7\u2022:\uff1a,\uff0c.\u3002>\u00bb\u203a-]+")
    private val SKIP_ID = Regex("skip|splash_?close|ad_?close|close_?ad", RegexOption.IGNORE_CASE)

    /** Only recognize characters when the number of meaningful elements on the entire page does not exceed this number (control trees basically cannot read anything). */
    const val OCR_PAGE_ELEMENTS = 10

    fun isSkipText(raw: String): Boolean {
        val t = raw.replace(PUNCT, "").lowercase()
        if (t.isEmpty() || t.length > 12) return false
        return SKIP_TEXT.matches(t) || CLOSE_AD_TEXT.matches(t)
    }

    /**
     * Choose from the results of the targeted search; [pkg] is an app just opened; if it's not on the screen, don't click it. Don't check if the entire page is full: some ads are placed on the already loaded homepage,
     * Prevents misclicks by using the text (only "skip" with countdown / "ad") and small buttons.
     */
    fun pick(scan: SkipScan, pkg: String): SkipNode? {
        if (scan.packageName != pkg) return null
        return scan.nodes.firstOrNull { n ->
            small(n.bounds) && (isSkipText(n.text) || (n.text.isBlank() && n.id?.substringAfterLast('/')?.let(SKIP_ID::containsMatchIn) == true))
        }
    }

    /** Find by literacy results; The boundary of [lines] is 0–999, replaced by pixels. */
    fun findInText(lines: List<VisibleTextLine>, width: Int, height: Int): Target? =
        lines.firstOrNull { isSkipText(it.text) && it.bounds.size == 4 && small(it.bounds) }?.let { l ->
            Target(px((l.bounds[0] + l.bounds[2]) / 2, width), px((l.bounds[1] + l.bounds[3]) / 2, height), l.text, "ocr")
        }

    /** bounds have been reduced to 0–999. */
    private fun small(b: List<Int>): Boolean =
        b.size == 4 && (b[2] - b[0]) in 1..500 && (b[3] - b[1]) in 1..125

    private fun px(n: Int, size: Int) = if (size <= 1) 0 else (n * (size - 1) / 999.0).toInt()
}

/**
 * Open [pkg] and run it again: whenever the interface changes, search again (cheaper, doesn't read the entire tree; If there is no change, check every [POLL_MS]), if you get "Skip", click it, and if a second button comes in succession;
 * If it's already a normal page, or stop after waiting enough. Ports without direct lookup return directly.
 * Literacy (just over a second) can be placed nearby to run, without blocking search and clicking; A mistake in character recognition is considered not recognized and does not count as a failed attempt.
 */
object SplashAdSkipper {
    /** If you don't wait for the interface to change, at most check every other time (when the app first starts with a white screen, it almost never triggers an event; in this case, each check only takes a few milliseconds). */
    const val POLL_MS = 100L
    /** The two searches should be at least this long apart: when starting, events come in waves, and each time the search occupies the app's main thread. */
    const val MIN_GAP_MS = 40L
    /** How long after opening (or clicking) without ads is allowed to pass; Once the page is full (normal page), it is immediately released, so this only waits when the screen is still empty. */
    const val APPEAR_MS = 4_000L
    const val AFTER_TAP_MS = 1_200L
    /** Open it at a time, tap a few times. */
    const val MAX_TAPS = 3
    /** Normal page: With so many meaningful controls, just pretend there are no ads. */
    const val LOADED_ELEMENTS = 25
    /** It takes at most this long to open once. */
    const val MAX_MS = 5_000L
    /** After seeing the normal page, I kept looking for so long. */
    const val LINGER_MS = 600L
    /**
     * Counting the entire page controls takes at most this long; if you can't count them all, just treat the page as large (normal page). When counting, skip the lookup: Counting next to it will compete with the search's main thread,
     * Each search drags from tens of milliseconds to over a second (tested on real devices), so it's better to pause here for a short time.
     */
    const val COUNT_BUDGET_MS = 250L
    /** Every few rounds, check all words and control IDs; in other rounds, only the most common ones are checked. */
    const val THOROUGH_EVERY = 3
    /** After clicking, wait for the interface to respond for at most this long; If the same spot is still there, use the gesture to tap again. */
    const val TAP_SETTLE_MS = 500L

    /** It takes more than a second to recognize characters at a time: you can read the page so many times at once, and the page can be read for so long, so you can only recognize it when there's almost nothing there. */
    const val MAX_OCR = 2
    const val OCR_AFTER_SPARSE_MS = 1_000L
    const val OCR_TIMEOUT_MS = 1_500L

    data class Result(val tapped: List<SplashAd.Target>)

    /** After handing over the screen, you still watch the screen in the background for a long time (some ads only pop up after the homepage appears, for example, four or five seconds after opening). */
    const val WATCH_MS = 6_000L
    const val WATCH_POLL_MS = 200L
    const val WATCH_TAPS = 2

    /** The things you need to focus on ads: targeted search, clicking controls, clicking by coordinates, and then clicking and waiting. The ULTRON-PRO screen and the user's own screen each have their own portion. */
    interface Port {
        suspend fun skipScan(thorough: Boolean, ids: List<String>): SkipScan?
        val memory: SplashMemory
        suspend fun clickSkip(key: Int): Boolean
        suspend fun tap(x: Int, y: Int)
        suspend fun settle(ms: Long)
        /** The interface has changed. */
        fun changes(): Flow<Unit>
    }

    /**
     * Next time you need to check: the interface changes and you wake up (supplemented when you couldn't find [MIN_GAP_MS] last time), if it hasn't changed, wait at most [maxMs].
     * I listened to it since it was built, and I never missed any changes during the search.
     */
    class Waker(scope: CoroutineScope, changes: Flow<Unit>) {
        private val ch = Channel<Unit>(Channel.CONFLATED)
        private val job = scope.launch(start = CoroutineStart.UNDISPATCHED) { changes.collect { ch.trySend(Unit) } }
        private val clock = kotlin.time.TimeSource.Monotonic
        private var last = clock.markNow()

        suspend fun next(maxMs: Long) {
            withTimeoutOrNull(maxMs) { ch.receive() }
            val since = last.elapsedNow().inWholeMilliseconds
            if (since < MIN_GAP_MS) delay(MIN_GAP_MS - since)
            last = clock.markNow()
        }

        fun close() = job.cancel()
    }

    /**
     * Remember to tap the buttons you have discarded: when opening, take out the ID remembered by this app and hand it over to each lookup round; After clicking the button with the ID, the next search will still be in the same app,
     * That ID is missing, so even if you clicked it off, remember it. After clicking, I jumped to another app (I clicked on the ad) and forgot it.
     */
    internal class Recall(private val memory: SplashMemory, private val pkg: String) {
        private val known = memory.ids(pkg)
        private var pending: String? = null

        /** This round, check the IDs: remember, plus the ones you just clicked but haven't verified yet (if you don't check, you won't be able to tell if it's still there). */
        fun ids(): List<String> = pending?.let { (known + it).distinct() } ?: known

        fun tapped(node: SkipNode?) { pending = node?.id?.takeIf { it.contains(":id/") } }

        fun seen(scan: SkipScan) {
            val id = pending ?: return
            pending = null
            if (scan.packageName == pkg && scan.nodes.none { it.id == id }) memory.remember(pkg, id)
        }
    }

    fun port(screen: ScreenPort) = object : Port {
        override suspend fun skipScan(thorough: Boolean, ids: List<String>) = screen.skipScan(thorough, ids)
        override val memory get() = screen.splashMemory
        override suspend fun clickSkip(key: Int) = screen.clickSkip(key)
        override suspend fun tap(x: Int, y: Int) { screen.tapSkip(x, y) }
        override suspend fun settle(ms: Long) { screen.awaitChange(ms) }
        override fun changes() = screen.uiChanges()
    }

    fun watch(scope: CoroutineScope, screen: ScreenPort, pkg: String, onTap: (SplashAd.Target) -> Unit = {}): Job =
        watch(scope, port(screen), pkg, WATCH_MS, onTap)

    /**
     * In [scope], focus on [ms]: the interface changes and you do a cheap targeted lookup. When you see 'Skip', click and adjust [onTap].
     * Switch to another app, if the screen is gone, if you have clicked enough, or if the port error occurs when searching or tapping (for example, the front end is replaced with a disabled app), it stops. When on the ULTRON-PRO screen, the model may also be operating, and when the ad is on the page, it can't be clicked elsewhere.
     */
    fun watch(scope: CoroutineScope, port: Port, pkg: String, ms: Long, onTap: (SplashAd.Target) -> Unit = {}): Job = scope.launch {
        val clock = kotlin.time.TimeSource.Monotonic.markNow()
        var round = 0
        val tapped = mutableListOf<SplashAd.Target>()
        val wake = Waker(this, port.changes())
        val recall = Recall(port.memory, pkg)
        try { while (clock.elapsedNow().inWholeMilliseconds < ms && tapped.size < WATCH_TAPS) {
            val scan = port.skipScan(thorough = round++ % THOROUGH_EVERY == 0, ids = recall.ids()) ?: break
            recall.seen(scan)
            if (scan.packageName != null && scan.packageName != pkg) break
            val node = SplashAd.pick(scan, pkg)
            if (node == null) { wake.next(WATCH_POLL_MS); continue }
            val t = SplashAd.Target(node.centerX, node.centerY, node.text.ifBlank { node.id.orEmpty() }, "watch")
            // The first time you use the accessibility click, and the second time at the same spot, use real gestures
            if (tapped.none { it.x == t.x && it.y == t.y }) {
                if (!port.clickSkip(node.key)) port.tap(t.x, t.y)
            } else port.tap(t.x, t.y)
            recall.tapped(node)
            tapped += t
            onTap(t)
            port.settle(TAP_SETTLE_MS)
        } } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Exception) {
            // When the backend is watching, errors that occur without calling are triggered: stop as if switching apps, and don't throw them outside the scope
        } finally { wake.close() }
    }

    suspend fun run(screen: ScreenPort, pkg: String, log: ((String) -> Unit)? = null): Result {
        // The literacy assistant next to me doesn't follow this call, etc.: even if canceled, you have to wait for it to finish reading, so you can't let the ending drag you down
        val side = CoroutineScope(currentCoroutineContext().minusKey(Job) + SupervisorJob())
        try {
            return skip(screen, pkg, side, log)
        } finally {
            side.cancel()
        }
    }

    private suspend fun skip(screen: ScreenPort, pkg: String, side: CoroutineScope, log: ((String) -> Unit)?): Result {
        val tapped = mutableListOf<SplashAd.Target>()
        val clock = kotlin.time.TimeSource.Monotonic.markNow()
        fun now() = clock.elapsedNow().inWholeMilliseconds
        // Number of controls on the entire page counted in the previous round; It hasn't been counted to -1 yet
        var n = -1
        var ocr: Deferred<List<VisibleTextLine>?>? = null
        var ocrLeft = MAX_OCR
        var waitUntil = APPEAR_MS
        var sparseSince: Long? = null
        var round = 0
        var loadedAt: Long? = null
        val wake = Waker(side, screen.uiChanges())
        val recall = Recall(screen.splashMemory, pkg)
        while (tapped.size < MAX_TAPS && now() < MAX_MS && now() < waitUntil) {
            val at = now()
            val scan = screen.skipScan(thorough = round++ % THOROUGH_EVERY == 0, ids = recall.ids()) ?: return Result(tapped)
            recall.seen(scan)
            log?.invoke("t=$at scanMs=${now() - at} pkg=${scan.packageName} n=$n ids=${recall.ids().size} hits=${scan.nodes.map { it.text + "#" + it.id?.substringAfterLast('/') }}")
            val sameApp = scan.packageName == null || scan.packageName == pkg
            // After clicking it, it jumps to another app (ad landing page) and no longer looks at it
            if (!sameApp && tapped.isNotEmpty()) break
            val node = SplashAd.pick(scan, pkg)
            var target = node?.let { SplashAd.Target(it.centerX, it.centerY, it.text.ifBlank { it.id.orEmpty() }, "a11y") }
            if (target == null) {
                // Only count the entire page of controls (check and count, not searching for the app's main thread). When full, the page is normal. The trees on the splash screen are small and can be counted all at once;
                // If the count is slow, it means the page is large and should be treated as normal (don't wait for it to finish counting; let it close on its own).
                if (loadedAt == null) {
                    val counting = side.async { screen.pageContent(LOADED_ELEMENTS) }
                    n = withTimeoutOrNull(COUNT_BUDGET_MS) { counting.await() ?: -1 } ?: LOADED_ELEMENTS.also { log?.invoke("count slow at ${now()}") }
                    // The normal page appears: then use cheap search tools to check for a short while, and some ads appear immediately on the homepage
                    if (sameApp && n >= LOADED_ELEMENTS) loadedAt = now()
                }
                if (loadedAt != null && now() - loadedAt >= LINGER_MS) break
                // The window can read but almost nothing (the ad is painted on the canvas or webpage, but the control tree can't read): read the words on the side once. If the window still can't read, it's usually a white screen and you can't recognize it
                sparseSince = if (scan.packageName == pkg && n in 0..SplashAd.OCR_PAGE_ELEMENTS) sparseSince ?: at else null
                val pending = ocr
                if (pending != null && pending.isCompleted) {
                    ocr = null
                    target = pending.await()?.let { SplashAd.findInText(it, scan.width, scan.height) }
                    log?.invoke("ocr done at ${now()} -> $target")
                } else if (pending == null && ocrLeft > 0 && sparseSince != null && at - sparseSince >= OCR_AFTER_SPARSE_MS) {
                    ocrLeft--
                    sparseSince = null
                    log?.invoke("ocr at $at")
                    // To learn characters, wait until the screen quiets down; when the screen is moving, wait a few dozen seconds; when the time comes, give up; Mistakes are pretended not to be recognized (cancellations and app access denials are still tossed out)
                    ocr = side.async { withTimeoutOrNull(OCR_TIMEOUT_MS) { screenAttempt { screen.readVisibleText() } } }
                }
                if (target == null) { wake.next(POLL_MS); continue }
            }
            val t = target ?: continue
            val before = tapped.count { it.x == t.x && it.y == t.y }
            // Tapped twice at the same spot with no response (the button doesn't recognize clicks, only waiting for the countdown), so I didn't click again
            if (before >= 2) break
            // The first time you use the Barrier-Free Click (fastest), and the second time at the same spot, switch to real gestures
            if (node != null && before == 0) {
                if (!screen.clickSkip(node.key)) screen.tapSkip(t.x, t.y)
            } else screen.tapSkip(t.x, t.y)
            recall.tapped(node)
            tapped += t
            log?.invoke("tap $t at ${now()}")
            ocr?.cancel()
            ocr = null
            n = -1
            loadedAt = null
            screen.awaitChange(TAP_SETTLE_MS)
            waitUntil = now() + AFTER_TAP_MS
            sparseSince = null
        }
        return Result(tapped)
    }
}
