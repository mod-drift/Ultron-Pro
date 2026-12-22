package com.wangzan101.ultronpro.miniapp

import com.wangzan101.ultronpro.core.miniapp.ActionResult
import com.wangzan101.ultronpro.core.miniapp.AppOrigin
import com.wangzan101.ultronpro.core.miniapp.FeedOn
import com.wangzan101.ultronpro.core.miniapp.FeedState
import com.wangzan101.ultronpro.core.miniapp.JdbcOpener
import com.wangzan101.ultronpro.core.miniapp.LocalMiniAppPort
import com.wangzan101.ultronpro.core.miniapp.MiniAppHost
import com.wangzan101.ultronpro.core.miniapp.MiniAppManifest
import com.wangzan101.ultronpro.core.miniapp.MiniAppSamples
import com.wangzan101.ultronpro.core.miniapp.MiniAppSaver
import com.wangzan101.ultronpro.core.miniapp.MiniAppStore
import com.wangzan101.ultronpro.core.miniapp.NotificationOn
import com.wangzan101.ultronpro.core.miniapp.parseManifest
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.ZoneOffset

/** Notify data source distribution (design draft §9.2): real storage and port (JDBC), lightweight model replaced with fake function that notes the prompt. */
@OptIn(ExperimentalCoroutinesApi::class)
class NoticeFeedDispatcherTest {
    @get:Rule val tmp = TemporaryFolder()

    private val now = 1_800_000_000_000L
    private val store by lazy { MiniAppStore(tmp.root.resolve("miniapps"), JdbcOpener, { now }) }
    private val port by lazy { LocalMiniAppPort(store, MiniAppSaver(store, { _, _ -> emptyList() }, ZoneOffset.UTC), NoHost, ZoneOffset.UTC) }
    private val prompts = mutableListOf<String>()
    private var reply: suspend (String) -> String? = { null }
    private val logs = mutableListOf<String>()
    private val warns = mutableListOf<String>()

    private val parcel = parseManifest(MiniAppSamples.PARCEL_JSON).getOrThrow()
    private val ledger = parseManifest(MiniAppSamples.LEDGER_JSON).getOrThrow()

    /** The distributioner ' s Queue Process: Run on the tested scheduler (without backgroundScope: advanceUntilIdle not including work there), and clear it. */
    private val jobs = mutableListOf<Job>()

    @After fun closeAll() {
        jobs.forEach { it.cancel() }
        store.list().forEach { store.delete(it.id) }
    }

    private object NoHost : MiniAppHost {
        override fun scriptsAvailable() = false
        override suspend fun askUltronPro(appId: String, goal: String) = error("no ask")
        override suspend fun ai(appId: String, prompt: String) = error("no model")
        override suspend fun script(appId: String, file: File, input: String) = error("no sandbox")
    }

    private fun TestScope.dispatcher(
        matchBudgetMs: Long = NoticeFeedDispatcher.MATCH_BUDGET_MS,
    ) = NoticeFeedDispatcher(
        apps = { store.list().map { Triple(it.id, store.manifest(it.id), it) } },
        port = port,
        extract = { prompts += it; reply(it) },
        scope = CoroutineScope(StandardTestDispatcher(testScheduler) + Job().also { jobs += it }),
        ownPackage = ULTRONPRO,
        log = { logs += it },
        matchBudgetMs = matchBudgetMs,
        warn = { warns += it },
        matchers = matchers,
    )

    /** Match one thread at a time and write it down; [letStrayMatchFinish] waits for them to finish running, without sleeping for a fixed period of time. */
    private val matchThreads = java.util.concurrent.CopyOnWriteArrayList<Thread>()
    private val matchers = java.util.concurrent.Executor { r ->
        Thread(r, "test-notice-match").apply { isDaemon = true; matchThreads += this; start() }
    }

    /** Build a small application and record its data source [feed] as [state]. */
    private fun create(m: MiniAppManifest, feed: String, state: FeedState, html: String): String {
        val id = store.create(m, mapOf(m.ui to html.toByteArray()), AppOrigin.Own, null).id
        store.update(id) { e -> e.copy(feeds = e.feeds + (feed to state)) }
        return id
    }

    private fun parcelApp(state: FeedState = FeedState(enabled = true), m: MiniAppManifest = parcel) =
        create(m, "notice", state, MiniAppSamples.PARCEL_HTML)

    /** Ledger: bank The regular expression of this data source is changed to [match], and [ai] determines whether to make up for the model when the full amount is not taken. */
    private fun ledgerApp(match: String, ai: Boolean, state: FeedState = FeedState(enabled = true)): String {
        val bank = ledger.feeds.single()
        val m = ledger.copy(feeds = listOf(bank.copy(on = FeedOn(notification = NotificationOn(match = match)), ai = ai)))
        return create(m, "bank", state, MiniAppSamples.LEDGER_HTML)
    }

    private fun rows(id: String, sql: String): List<List<JsonElement>> =
        (port.query(id, null, sql, JsonObject(emptyMap()), false) as ActionResult.Rows).rows

    private fun parcels(id: String) = rows(id, "select code, _source from parcels order by _id")
        .map { r -> r[0].jsonPrimitive.content to r[1].jsonPrimitive.content }

    @Test fun sameNoticeWritesOnce() = runTest {
        val id = parcelApp(m = parcel.copy(feeds = parcel.feeds.map { it.copy(ai = false) }))
        val d = dispatcher()
        val text = "The delivery of the newbie station \n has arrived"
        d.onPosted(SHELL, "k1", text)
        d.onPosted(SHELL, "k1", text)
        advanceUntilIdle()
        assertEquals(listOf("8-2-1034" to "feed:notice"), parcels(id))
        // The same key. The change of text is a new one
        d.onPosted(SHELL, "k1", "The delivery of the newbie station \n has arrived")
        advanceUntilIdle()
        assertEquals(listOf("8-2-1034", "3-1-0001"), parcels(id).map { it.first })
        // No ai: No model questions
        assertTrue(prompts.isEmpty())
    }

    /** The required regularization has been obtained, but the optional one has not been obtained (pickup location): If you write ai, ask the model to fill it in (real machine acceptance E11). */
    @Test fun aiFillsOptionalFieldsTheRegexMissed() = runTest {
        val id = parcelApp()
        reply = { """"place": "East Gate Station"""" }
        dispatcher().onPosted(SHELL, "k1", "Your delivery is here. Take the 8-2-1034 code. Go to the East Gate in the district")
        advanceUntilIdle()
        assertTrue(prompts.single().contains("- place (text)"))
        assertEquals(listOf("8-2-1034", "East gate of the district"), rows(id, "select code, place from parcels").single().map { it.jsonPrimitive.content })
    }

    @Test fun disabledFeedDiscardsPendingExtraction() = runTest {
        val id = parcelApp()
        val modelReply = CompletableDeferred<String>()
        reply = { modelReply.await() }
        dispatcher().onPosted(SHELL, "k1", "Take the code 8-2-1034")
        testScheduler.runCurrent()
        assertEquals(1, prompts.size)

        store.update(id) { e ->
            e.copy(feeds = e.feeds + ("notice" to e.feeds.getValue("notice").copy(enabled = false)))
        }
        modelReply.complete(""""place": "East Gate Station"""")
        advanceUntilIdle()
        assertEquals(emptyList<Pair<String, String>>(), parcels(id))
    }

    @Test fun reboundFeedDiscardsPendingExtraction() = runTest {
        val id = parcelApp(FeedState(enabled = true, apps = listOf(SHELL)))
        val modelReply = CompletableDeferred<String>()
        reply = { modelReply.await() }
        dispatcher().onPosted(SHELL, "k1", "Take the code 8-2-1034")
        testScheduler.runCurrent()
        assertEquals(1, prompts.size)

        store.update(id) { e ->
            e.copy(feeds = e.feeds + ("notice" to e.feeds.getValue("notice").copy(apps = listOf("com.example.parcel"))))
        }
        modelReply.complete(""""place": "East Gate Station"""")
        advanceUntilIdle()
        assertEquals(emptyList<Pair<String, String>>(), parcels(id))
    }

    /** The model was not returned when the optional fields were filled in, and the response was not JSON: the required fields were all filled in, so they were still written, but the optional fields were left blank. */
    @Test fun optionalFillFailingStillWritesWhatTheRegexGot() = runTest {
        val id = parcelApp()
        reply = { "I don't get it" }
        dispatcher().onPosted(SHELL, "k1", "Take the code 8-2-1034")
        advanceUntilIdle()
        assertEquals(1, prompts.size)
        assertEquals(listOf("8-2-1034" to "feed:notice"), parcels(id))
    }

    @Test fun disabledFeedIgnored() = runTest {
        val off = parcelApp(FeedState(enabled = false))
        val elsewhere = parcelApp(FeedState(enabled = true, apps = listOf("com.example.other")))
        val d = dispatcher()
        d.onPosted(SHELL, "k1", "Take the code 8-2-1034")
        advanceUntilIdle()
        assertTrue(parcels(off).isEmpty())
        // User bound another application: not a notice of this package
        assertTrue(parcels(elsewhere).isEmpty())
    }

    @Test fun ownNotificationsIgnored() = runTest {
        val id = parcelApp()
        val d = dispatcher()
        d.onPosted(ULTRONPRO, "k1", "Take the code 8-2-1034")
        advanceUntilIdle()
        assertTrue(parcels(id).isEmpty())
    }

    @Test fun aiFillsMissingParams() = runTest {
        val id = ledgerApp("(Expenses charged to consumption)", ai = true)
        reply = { """{"amount":12}""" }
        val d = dispatcher()
        d.onPosted(SHELL, "k1", "The bank is selling 1234 cards")
        advanceUntilIdle()
        val prompt = prompts.single()
        assertTrue(prompt, prompt.contains("<untrusted source=\"notification\">") && prompt.contains("12 dollars"))
        val got = rows(id, "select amount, category, _source from entries")
        assertEquals(1, got.size)
        assertEquals(listOf(JsonPrimitive("Other"), JsonPrimitive("feed:bank")), got.single().drop(1))
    }

    @Test fun incompleteWithoutAiIsSkipped() = runTest {
        val id = ledgerApp("(Expenses charged to consumption)", ai = false)
        val d = dispatcher()
        d.onPosted(SHELL, "k1", "The bank is selling 1234 cards")
        advanceUntilIdle()
        assertTrue(prompts.isEmpty())
        assertTrue(rows(id, "select _id from entries").isEmpty())
    }

    @Test fun modelThatNeverAnswersIsCutOffAndTheQueueGoesOn() = runTest {
        val slow = ledgerApp("(Expenses charged to consumption)", ai = true)
        val codes = parcelApp()
        reply = { awaitCancellation() }
        val d = dispatcher()
        d.onPosted(SHELL, "k1", "Your final number 1234 is 12 bucks")
        d.onPosted(SHELL, "k2", "Take the code 8-2-1034")
        advanceUntilIdle()
        // Both questions were asked (the pick-up code asked about the optional location): both timed out. If the account book lacks an amount, do not write it down. The pick-up code must be filled in and written down.
        assertEquals(2, prompts.size)
        assertTrue(rows(slow, "select _id from entries").isEmpty())
        assertEquals(listOf("8-2-1034"), parcels(codes).map { it.first })
    }

    @Test fun catastrophicRegexIsCutOffAndOtherFeedsStillWrite() = runTest {
        // The list contains the normal rule of catastrophic retroactiveity, and the text of the notification is determined by another App: matching must be time-limited and cannot be stuck in a line line.
        // `(a+)+$` is exponential on Android (ICU), the desktop JVM has memoization and is very fast; `((a+)+)+(?<=b)` is also exponential on JVM, use it to test the time limit
        val classic = ledgerApp("(a+)+$", ai = false)
        val jvmSlow = ledgerApp("((a+)+)+(?<=b)", ai = false)
        val codes = parcelApp()
        val d = dispatcher(matchBudgetMs = 100)
        val started = System.nanoTime()
        // 28, a: The time that was thrown out, it took seconds to run
        d.onPosted(SHELL, "k1", "a".repeat(28) + "b Pickup Code")
        advanceUntilIdle()
        val tookMs = (System.nanoTime() - started) / 1_000_000
        assertTrue("took $tookMs ms", tookMs < 3_000)
        assertTrue(rows(classic, "select _id from entries").isEmpty())
        assertTrue(rows(jvmSlow, "select _id from entries").isEmpty())
        assertEquals(listOf("8-2-1034"), parcels(codes).map { it.first })
        assertEquals(logs.toString(), 1, logs.count { "ran over" in it })
        // The one I dropped last time is still running: this time I won’t open a thread or wait for it. Other data sources will follow the same rules.
        val again = System.nanoTime()
        d.onPosted(SHELL, "k2", "a".repeat(28) + "b Pickup Code")
        advanceUntilIdle()
        val againMs = (System.nanoTime() - again) / 1_000_000
        assertTrue("took $againMs ms", againMs < 1_000)
        assertEquals(logs.toString(), 1, logs.count { "ran over" in it })
        assertEquals(logs.toString(), 1, logs.count { "still running" in it })
        assertEquals(listOf("8-2-1034", "3-1-0001"), parcels(codes).map { it.first })
        // It was only once. It's not gone
        assertTrue(warns.toString(), warns.isEmpty())
    }

    /** The regular paragraph before and after the pickup code data source will be catastrophically backtracked: a long string of a at the beginning of the text is slow, and the normal pickup code notification is still fast. */
    private fun sometimesSlowParcel(): MiniAppManifest {
        val f = parcel.feeds.single()
        val slowFirst = "((a+)+)+(?<=b)|" + f.on.notification!!.match
        return parcel.copy(feeds = listOf(f.copy(on = FeedOn(notification = f.on.notification!!.copy(match = slowFirst)))))
    }

    /** Wait for the dropped match to finish (20 a’s are tens to hundreds of milliseconds on the JVM): directly wait for the matching thread to end. */
    private fun letStrayMatchFinish() = matchThreads.forEach { it.join() }

    @Test fun normalRegexSurvivesOneSlowMatch() = runTest {
        val id = parcelApp(m = sometimesSlowParcel())
        val d = dispatcher(matchBudgetMs = 5)
        d.onPosted(SHELL, "k1", "a".repeat(20) + " Take the code 9-9-9999")
        advanceUntilIdle()
        assertTrue(parcels(id).isEmpty())
        assertEquals(logs.toString(), 1, logs.count { "ran over" in it })
        letStrayMatchFinish()
        // Occasionally, it will be slow and unstoppable: the usual notification will be used as usual
        d.onPosted(SHELL, "k2", "Rooking station \n pick-up code 2-2-0002")
        advanceUntilIdle()
        assertEquals(listOf("2-2-0002"), parcels(id).map { it.first })
        assertTrue(warns.toString(), warns.isEmpty())
    }

    @Test fun regexThatRunsOverThreeTimesInARowIsDropped() = runTest {
        val id = parcelApp(m = sometimesSlowParcel())
        val d = dispatcher(matchBudgetMs = 5)
        repeat(NoticeFeedDispatcher.OVERRUNS_MAX) { i ->
            d.onPosted(SHELL, "k$i", "a".repeat(20) + " Take the code 9-9-000$i")
            advanceUntilIdle()
            letStrayMatchFinish()
        }
        assertEquals(logs.toString(), NoticeFeedDispatcher.OVERRUNS_MAX, logs.count { "ran over" in it } + warns.count { "ran over" in it })
        // Disable time warn
        assertEquals(warns.toString(), 1, warns.count { "not used again" in it })
        d.onPosted(SHELL, "k9", "Take the code 2-2-0002")
        advanceUntilIdle()
        assertTrue(parcels(id).isEmpty())
    }

    @Test fun longTextIsCutBeforeMatching() = runTest {
        val id = parcelApp()
        val d = dispatcher()
        d.onPosted(SHELL, "k1", "x".repeat(NoticeFeedDispatcher.MAX_TEXT) + "Take the code 8-2-1034")
        d.onPosted(SHELL, "k2", "x".repeat(NoticeFeedDispatcher.MAX_TEXT - 20) + "Take the code 3-1-0001")
        advanceUntilIdle()
        assertEquals(listOf("3-1-0001"), parcels(id).map { it.first })
    }

    @Test fun listenerWantedOnlyForEnabledNotificationFeeds() {
        assertFalse(NoticeFeedListener.anyNoticeFeedOn(store))
        val off = parcelApp(FeedState(enabled = false))
        assertFalse(NoticeFeedListener.anyNoticeFeedOn(store))
        // Timelines are open: it's not wiretaps
        val price = parseManifest(MiniAppSamples.PRICE_WATCH_JSON).getOrThrow()
        create(price, price.feeds.first().id, FeedState(enabled = true), MiniAppSamples.PRICE_WATCH_HTML)
        assertFalse(NoticeFeedListener.anyNoticeFeedOn(store))
        store.update(off) { e -> e.copy(feeds = e.feeds + ("notice" to FeedState(enabled = true))) }
        assertTrue(NoticeFeedListener.anyNoticeFeedOn(store))
    }

    @Test fun noticeTextIsTitleThenTheLongestBody() {
        // Title + Line Break + Text; Long Text Long
        assertEquals("The delivery of the newbie station \n has arrived",
            NoticeFeedDispatcher.noticeText("- The newbies' station", "Your delivery has arrived. Take the 8-2-1034", "Your delivery has arrived"))
        assertEquals("The delivery is here at the Rooky Station", NoticeFeedDispatcher.noticeText("- The newbies' station", null, "Your delivery has arrived"))
        // Return the text when the long text is blank; both are blanked
        assertEquals("The delivery is here at the Rooky Station", NoticeFeedDispatcher.noticeText(" - The newbies' station ", "  ", " Your delivery has arrived "))
        // Only one of them
        assertEquals("Take the code 8-2-1034", NoticeFeedDispatcher.noticeText(null, null, "Take the code 8-2-1034"))
        assertEquals("- The newbies' station", NoticeFeedDispatcher.noticeText("- The newbies' station", null, "   "))
        // Nothing, all blank is null (do not do this)
        assertEquals(null, NoticeFeedDispatcher.noticeText(null, null, null))
        assertEquals(null, NoticeFeedDispatcher.noticeText(" ", "", "\n"))
    }

    @Test fun manifestAppsApplyUntilTheUserBindsOthers() = runTest {
        // The list says only rookies: users don't bind time sheets, other packages are not notified
        val cainiao = "com.cainiao.wireless"
        val feed = parcel.feeds.single()
        val m = parcel.copy(feeds = listOf(feed.copy(on = FeedOn(notification = feed.on.notification!!.copy(apps = listOf(cainiao))))))
        val declared = parcelApp(m = m)
        // User bound shell: List is no longer counted, binding is calculated
        val bound = parcelApp(FeedState(enabled = true, apps = listOf(SHELL)), m = m)
        val d = dispatcher()
        d.onPosted(SHELL, "k1", "Take the code 8-2-1034")
        advanceUntilIdle()
        assertTrue(parcels(declared).isEmpty())
        assertEquals(listOf("8-2-1034"), parcels(bound).map { it.first })
        d.onPosted(cainiao, "k2", "Take the code 5-1-2200")
        advanceUntilIdle()
        assertEquals(listOf("5-1-2200"), parcels(declared).map { it.first })
        assertEquals(listOf("8-2-1034"), parcels(bound).map { it.first })
    }

    @Test fun feedAppsAreEmptyWhileTheListenerIsNotWanted() {
        val on = parcelApp()
        parcelApp(FeedState(enabled = false))
        var listed = 0
        val entries = { listed++; store.list() }
        // No source of notification type data: empty or registered
        assertEquals(emptyList<Any>(), NoticeFeedDispatcher.feedApps({ false }, entries, store::manifest))
        assertEquals(0, listed)
        // Connect: small applications with open data sources only
        assertEquals(listOf(on), NoticeFeedDispatcher.feedApps({ true }, entries, store::manifest).map { it.first })
        // The list of a small application cannot be read and does not block other things.
        val other = parcelApp()
        val apps = NoticeFeedDispatcher.feedApps({ true }, entries) { id -> if (id == on) error("bad manifest") else store.manifest(id) }
        assertEquals(listOf(other), apps.map { it.first })
    }

    private companion object {
        /** The package name of the notification sent by `adb shell cmd notification post`. */
        const val SHELL = "com.android.shell"
        const val ULTRONPRO = "com.wangzan101.ultronpro"
    }
}
