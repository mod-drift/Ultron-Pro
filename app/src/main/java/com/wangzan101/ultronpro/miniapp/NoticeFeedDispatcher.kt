package com.wangzan101.ultronpro.miniapp

import com.wangzan101.ultronpro.diag.UltronProLog
import android.app.Notification
import android.content.Context
import android.os.Bundle
import android.service.notification.StatusBarNotification
import android.util.Log
import com.wangzan101.ultronpro.core.miniapp.ActionResult
import com.wangzan101.ultronpro.core.miniapp.FeedDecl
import com.wangzan101.ultronpro.core.miniapp.FeedState
import com.wangzan101.ultronpro.core.miniapp.Feeds
import com.wangzan101.ultronpro.core.miniapp.LocalMiniAppPort
import com.wangzan101.ultronpro.core.miniapp.MiniAppEntry
import com.wangzan101.ultronpro.core.miniapp.MiniAppManifest
import com.wangzan101.ultronpro.core.miniapp.NoticeHit
import com.wangzan101.ultronpro.core.model.Author
import com.wangzan101.ultronpro.core.model.Message
import com.wangzan101.ultronpro.core.model.ModelRole
import com.wangzan101.ultronpro.core.model.Part
import com.wangzan101.ultronpro.core.model.Role
import com.wangzan101.ultronpro.settings.ProviderStore
import com.wangzan101.ultronpro.settings.modelFor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.security.MessageDigest
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executor
import java.util.concurrent.FutureTask
import java.util.concurrent.SynchronousQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/**
 * Distribution of notification data sources (design draft §9.2): After receiving a notification listener, hand it over here and process it one by one in the background——
 * Select the open notification class data source according to the package name and regular rules → Get the parameters (name the group; write ai, and if there are still columns that are not fetched, use the lightweight model to extract them once, and fill in the optional ones) → Write through the then action,
 * Source note 'feed:<Data source id>', ask_ultronpro is not allowed.
 *
 * - [apps]: (mini-application id, current list, registration); empty when exited and there is no open notification data source. See only data sources for [FeedState.enabled].
 * - The same notification (the same key and the same text) will only be processed once; the most recent [SEEN_MAX] will be remembered and only stored in memory.
 * - The text of the notification is written by another app: first cut it to [MAX_TEXT] characters; the regular expression is limited to [matchBudgetMs] according to the rules (the regular expression in the list may be catastrophically backtracked, see [match]),
 * If it times out, it will be treated as a miss; if the model is asked to have a time limit of [extractTimeoutMs], it will be treated as if it has not been retrieved if it times out, does not receive a reply, or if the reply is not JSON: if the required fields are not complete, leave this item blank, and if it is complete, just write it down.
 *
 * [onPosted] Just put the notification into the queue and return it, without blocking the notification monitoring thread; when the queue is full, discard the earliest one (if there are too many at once, it is better to miss a few and not save memory).
 */
class NoticeFeedDispatcher(
    private val apps: () -> List<Triple<String, MiniAppManifest, MiniAppEntry>>,
    private val port: LocalMiniAppPort,
    private val extract: suspend (String) -> String?,
    private val scope: CoroutineScope,
    /** ULTRON-PRO's own package name: Notifications sent by yourself are not counted. */
    private val ownPackage: String? = null,
    private val log: (String) -> Unit = {},
    private val matchBudgetMs: Long = MATCH_BUDGET_MS,
    private val extractTimeoutMs: Long = EXTRACT_TIMEOUT_MS,
    /** Visible to VIPs (regex disabled); defaults to [log]. */
    private val warn: (String) -> Unit = log,
    /** Run the regular thread pool; change the test to one that can wait for it to finish. */
    private val matchers: Executor = MATCHERS,
) {
    private class Pending(val pkg: String, val key: String, val text: () -> String?)

    private val queue = Channel<Pending>(QUEUE_MAX, BufferOverflow.DROP_OLDEST)

    /** Notifications that have been processed (key + text summary), in order; only read and write in the coroutine of [queue]. */
    private val seen = LinkedHashSet<String>()

    /**
     * The following three items are recorded according to (mini-application id, data source id, regular) and are only read and written in the queue coroutine:
     * [stray] The match that was dropped after timeout and may still be running; [overruns] The number of consecutive timeouts (cleared after running on time);
     * [tooSlow] The connection has timed out [OVERRUNS_MAX] times, and there is no longer a match in this process.
     */
    private val stray = HashMap<String, FutureTask<*>>()
    private val overruns = HashMap<String, Int>()
    private val tooSlow = HashSet<String>()

    init {
        scope.launch {
            for (p in queue) {
                try {
                    handle(p)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // If one fails, it won't block the back.
                    log("notice feed failed: ${e.javaClass.simpleName}")
                }
            }
        }
    }

    /** A notice: [text] is the title plus line breaks plus text. */
    fun onPosted(pkg: String, key: String, text: String) = enqueue(Pending(pkg, key) { text })

    private fun enqueue(p: Pending) {
        if (p.pkg == ownPackage) return
        queue.trySend(p)
    }

    private suspend fun handle(p: Pending) {
        val text = p.text()?.take(MAX_TEXT)?.takeIf { it.isNotBlank() } ?: return
        val mark = p.key + "\u0000" + sha1(text)
        if (mark in seen) return
        var hit = false
        for ((id, manifest, entry) in apps()) {
            val feeds = manifest.feeds.mapNotNull { f ->
                entry.feeds[f.id]?.takeIf { it.enabled && f.on.notification != null }?.let { f to it }
            }
            for (pair in feeds) {
                val h = match(id, pair, p.pkg, text, manifest) ?: continue
                val (feed, state) = pair
                // The previous source may have waited for the model. Please confirm that this source is still the original configuration before sending the text of this notification.
                if (apps().none { (appId, current, enabled) ->
                        appId == id && enabled.version == entry.version && enabled.feeds[feed.id] == state && feed in current.feeds
                    }
                ) continue
                hit = true
                val full = complete(h, manifest, text) ?: continue
                val result = port.runNoticeFeed(id, entry.version, state, full)
                if (result is ActionResult.Rejected) log("notice feed ${feed.id} of $id rejected: ${result.code}")
            }
        }
        // Not a single data source hit is not recorded, so as not to occupy space.
        if (hit) remember(mark)
    }

    /**
     * A data source for this notification: Regularly runs on the thread [MATCHERS], and the maximum wait is [matchBudgetMs] from the start of that thread; if it times out, it will be a miss.
     * Android's regex runs in the native code and cannot be interrupted. When it times out, it can only be discarded. Therefore:
     * - The same regular pattern is still running when it was dropped last time. This time, no more threads will be opened (each regular thread can throw at most one unfinished thread), and it will be considered a miss;
     * - It will be deactivated (warn) in this process only after the connection times out [OVERRUNS_MAX] times. Occasionally a slow time (the phone is busy, the notification is particularly long) does not count; it will be cleared after running once on time.
     * Create another record with the regular rules changed (save a new version) and it will match as usual.
     */
    private fun match(appId: String, pair: Pair<FeedDecl, FeedState>, pkg: String, text: String, manifest: MiniAppManifest): NoticeHit? {
        val name = "notice feed ${pair.first.id} of $appId"
        val slow = appId + "\u0000" + pair.first.id + "\u0000" + pair.first.on.notification?.match
        if (slow in tooSlow) return null
        stray[slow]?.let { prev ->
            if (!prev.isDone) {
                log("$name: last match still running, skipped")
                return null
            }
            stray.remove(slow)
        }
        val started = CountDownLatch(1)
        val task = FutureTask {
            started.countDown()
            Feeds.matchNotice(listOf(pair), pkg, text, manifest).firstOrNull()
        }
        matchers.execute(task)
        return try {
            // Queuing before the thread is started does not count towards the time limit.
            started.await(START_WAIT_MS, TimeUnit.MILLISECONDS)
            task.get(matchBudgetMs, TimeUnit.MILLISECONDS).also { overruns.remove(slow) }
        } catch (_: TimeoutException) {
            // No cancel: isDone becomes true after canceling, and you can’t tell whether the thread is still running (it can’t interrupt the original regular pattern anyway)
            stray[slow] = task
            val n = (overruns[slow] ?: 0) + 1
            if (n >= OVERRUNS_MAX) {
                overruns.remove(slow)
                tooSlow += slow
                warn("$name: match ran over $matchBudgetMs ms $n times in a row, not used again")
            } else {
                overruns[slow] = n
                log("$name: match ran over $matchBudgetMs ms ($n)")
            }
            null
        } catch (e: ExecutionException) {
            log("$name: match failed: ${e.cause?.javaClass?.simpleName}")
            null
        }
    }

    /**
     * Parameters to be written: If ai is written and there are still columns that are not retrieved (both required and optional, [NoticeHit.missing]), the model will be asked to fill it in; if ai is not written, it will not be asked.
     * If all the required fields are not filled in, they are null (do not write this item); if all the required fields are filled in, only the optional fields are not filled in (the model is not returned, and the response is not JSON). Still write it, and the optional fields are left blank.
     */
    private suspend fun complete(hit: NoticeHit, manifest: MiniAppManifest, text: String): NoticeHit? {
        val asIs = hit.takeIf { it.complete }
        if (!hit.feed.ai || (hit.complete && hit.missing.isEmpty())) return asIs
        val action = manifest.actions[hit.feed.then] ?: return asIs
        val prompt = Feeds.extractPrompt(action, manifest, text)
        val reply = withTimeoutOrNull(extractTimeoutMs) { extract(prompt) } ?: run {
            log("notice feed ${hit.feed.id}: no extraction")
            return asIs
        }
        val extracted = Feeds.parseExtract(reply) ?: return asIs
        return Feeds.fillExtracted(hit, extracted, manifest).takeIf { it.complete }
    }

    private fun sha1(text: String): String =
        MessageDigest.getInstance("SHA-1").digest(text.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }

    private fun remember(mark: String) {
        seen.remove(mark)
        seen.add(mark)
        while (seen.size > SEEN_MAX) seen.remove(seen.first())
    }

    companion object {
        /** The text of the notification can only read this many words at most. */
        const val MAX_TEXT = 2_000
        /** How long can a data source regularizer run for a notification at most (calculated from the thread running the regularizer). The normal regex is at the millisecond level for 2,000 words, so relax it to avoid accidental damage when the phone is busy. */
        const val MATCH_BUDGET_MS = 1_000L
        /** It takes this many consecutive timeouts to deactivate a regular rule. */
        const val OVERRUNS_MAX = 3
        /** How long can you wait at most for the regular thread to get up? Once it is over, it will be counted into the time limit together with the queue. */
        private const val START_WAIT_MS = 5_000L
        /** Ask how long it takes to wait for the lightweight model to add parameters. */
        const val EXTRACT_TIMEOUT_MS = 30_000L
        /** Remember the number of notifications handled. */
        const val SEEN_MAX = 500
        /** There are at most this many notifications waiting to be processed. */
        private const val QUEUE_MAX = 64
        private const val TAG = "MiniAppNotice"

        /**
         * Run regular threads: open as many threads as you want and recycle them when idle; daemon threads, the one that is dropped after timeout does not prevent the process from exiting.
         * Normal priority: The lowest priority cannot be ranked when the phone is busy, and normal regularity will also be counted as timeout.
         */
        private val MATCHERS = ThreadPoolExecutor(0, Int.MAX_VALUE, 30L, TimeUnit.SECONDS, SynchronousQueue()) { r ->
            Thread(r, "miniapp-notice-match").apply {
                isDaemon = true
            }
        }

        @Volatile private var instance: NoticeFeedDispatcher? = null

        /**
         * The one in the process. It is built without reading the disk (the structure of the mini-application runtime is just to lay out the objects). Reading the registration, list, and querying the model are all done in the background.
         * When the main switch is turned off and there is no open notification data source, [apps] is left empty (design draft: notification distribution is not written when it is turned off);
         * Only small applications with open data sources are listed, and others are not read from the list.
         */
        fun get(context: Context): NoticeFeedDispatcher = instance ?: synchronized(this) {
            instance ?: run {
                val app = context.applicationContext
                NoticeFeedDispatcher(
                    apps = { feedApps(app) },
                    port = MiniApps.get(app).port,
                    extract = { prompt -> extractWithLightModel(app, prompt) },
                    scope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
                    ownPackage = app.packageName,
                    log = { Log.i(TAG, it) },
                    warn = { UltronProLog.w(TAG, it) },
                )
            }.also { instance = it }
        }

        /**
         * A message transferred from notification monitoring: Do not read your own notification; read the title and text in the background. Increase the monitoring thread, here only join the queue, no errors will be thrown out.
         */
        fun post(context: Context, sbn: StatusBarNotification) {
            val pkg = sbn.packageName ?: return
            if (pkg == context.packageName) return
            val extras = sbn.notification?.extras
            get(context).enqueue(Pending(pkg, sbn.key ?: return) { noticeText(extras) })
        }

        /** Title + line break + text (long text first); none of them are null. */
        internal fun noticeText(title: CharSequence?, big: CharSequence?, text: CharSequence?): String? {
            val body = big?.takeIf { it.isNotBlank() } ?: text
            return listOfNotNull(title, body).map { it.toString().trim() }.filter { it.isNotEmpty() }
                .joinToString("\n").takeIf { it.isNotEmpty() }
        }

        private fun noticeText(extras: Bundle?): String? = extras?.let {
            noticeText(
                it.getCharSequence(Notification.EXTRA_TITLE),
                it.getCharSequence(Notification.EXTRA_BIG_TEXT),
                it.getCharSequence(Notification.EXTRA_TEXT),
            )
        }

        private fun feedApps(app: Context): List<Triple<String, MiniAppManifest, MiniAppEntry>> =
            feedApps({ NoticeFeedListener.keepBound(app) }, { MiniApps.get(app).store.list() }, { MiniApps.get(app).store.manifest(it) })

        /**
         * Small applications to look at for notification distribution: [on] (not exited, with open notification data source) If not established, it will be empty, and the registration will not be read;
         * Otherwise lists applets and manifests that have open data sources.
         */
        internal fun feedApps(on: () -> Boolean, entries: () -> List<MiniAppEntry>,
            manifest: (String) -> MiniAppManifest): List<Triple<String, MiniAppManifest, MiniAppEntry>> {
            // First check whether there are any open notification data sources recorded in the memory (including exit): if not, just read and register each notification.
            if (!on()) return emptyList()
            return entries().filter { e -> e.feeds.values.any { it.enabled } }.mapNotNull { e ->
                // The list of a small application cannot be read and does not block other things.
                runCatching { Triple(e.id, manifest(e.id), e) }.getOrNull()
            }
        }

        /** Use the lightweight model (not equipped with the main model) to draw once; the notification has been wrapped in the prompt, and the entire paragraph is sent as a message. If there is no matching model, it will be null. */
        private suspend fun extractWithLightModel(app: Context, prompt: String): String? {
            val providers = ProviderStore.get(app)
            val model = providers.modelFor(ModelRole.Light) ?: providers.modelFor(ModelRole.Main) ?: return null
            val reply = model.complete("", listOf(Message(Role.User, listOf(Part.Text(prompt)), Author.UltronPro)), emptyList())
            return reply.parts.filterIsInstance<Part.Text>().joinToString("") { it.text }
        }
    }
}
