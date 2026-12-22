package com.wangzan101.ultronpro.miniapp

import com.wangzan101.ultronpro.core.miniapp.AppOrigin
import com.wangzan101.ultronpro.core.miniapp.FeedDecl
import com.wangzan101.ultronpro.core.miniapp.FeedOn
import com.wangzan101.ultronpro.core.miniapp.FeedState
import com.wangzan101.ultronpro.core.miniapp.JdbcOpener
import com.wangzan101.ultronpro.core.miniapp.MiniAppJson
import com.wangzan101.ultronpro.core.miniapp.MiniAppManifest
import com.wangzan101.ultronpro.core.miniapp.MiniAppSamples
import com.wangzan101.ultronpro.core.miniapp.MiniAppSaver
import com.wangzan101.ultronpro.core.miniapp.MiniAppStore
import com.wangzan101.ultronpro.core.miniapp.SaveOutcome
import com.wangzan101.ultronpro.core.miniapp.SaveRequest
import com.wangzan101.ultronpro.core.miniapp.ScheduleOn
import com.wangzan101.ultronpro.core.miniapp.WebCheckOn
import com.wangzan101.ultronpro.core.miniapp.parseManifest
import com.wangzan101.ultronpro.core.run.RunOrigin
import com.wangzan101.ultronpro.core.trigger.ConditionNotify
import com.wangzan101.ultronpro.core.trigger.TriggerDefinition
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.jsonObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.time.ZoneOffset
import kotlin.random.Random

/** Switch data source (design draft §9.1): real storage, scheduling and canceling plans are replaced by fake functions written down. */
class MiniAppFeedsTest {
    @get:Rule val tmp = TemporaryFolder()

    private val now = 1_800_000_000_000L
    private val store by lazy { MiniAppStore(tmp.root.resolve("miniapps"), JdbcOpener, { now }, Random(5)) }
    private val scheduled = mutableListOf<TriggerDefinition>()
    private val removed = mutableListOf<String>()
    private var ids = 0
    private val switch by lazy {
        FeedSwitch(store, conversationFor = { "conv-bound" }, schedule = { scheduled += it }, unschedule = { removed += it },
            planned = { scheduled.filter { it.id !in removed } }, zone = ZoneOffset.UTC, newId = { "feed-${++ids}" })
    }

    @After fun closeAll() = store.list().forEach { store.delete(it.id) }

    private fun priceWatch(): String {
        val m = parseManifest(MiniAppSamples.PRICE_WATCH_JSON).getOrThrow()
        val web = FeedDecl("cheaper", "I'll take a discount", FeedOn(webCheck = WebCheckOn("The price is below what you want", 60)), "record_price", goal = "It's a price")
        return store.create(m.copy(feeds = m.feeds + web), mapOf(m.ui to MiniAppSamples.PRICE_WATCH_HTML.toByteArray()), AppOrigin.Own, null).id
    }

    private fun parcel(): String {
        val m = parseManifest(MiniAppSamples.PARCEL_JSON).getOrThrow()
        return store.create(m, mapOf(m.ui to MiniAppSamples.PARCEL_HTML.toByteArray()), AppOrigin.Own, null).id
    }

    @Test fun scheduleFeedBecomesAPlanThatPassesTriggerChecks() {
        val app = priceWatch()
        assertTrue(switch.enable(app, "daily", emptyList()).isSuccess)

        val def = scheduled.single()
        // TriggerDefinition. Build it again: No drop
        val again = def.copy()
        assertEquals(def, again)
        assertEquals(app, def.miniappId)
        assertEquals("daily", def.miniappFeed)
        assertEquals("conv-bound", def.threadId)
        assertEquals(listOf("09:00", "21:00"), def.calendarClocks())
        assertTrue(def.goal.contains(app) && def.goal.contains("record_price"))
        assertEquals(FeedState(enabled = true, triggerId = def.id), store.entry(app)!!.feeds["daily"])
    }

    @Test fun webCheckFeedBecomesAConditionPlan() {
        val app = priceWatch()
        assertTrue(switch.enable(app, "cheaper", emptyList()).isSuccess)
        val def = scheduled.single()
        assertEquals("The price is below what you want", def.conditionGoal)
        assertEquals(ConditionNotify.EachTimeMet, def.notifyWhen)
        assertEquals(60 * 60_000L, def.intervalMs)
    }

    @Test fun notificationEnableDoesNotSchedule() {
        val app = parcel()
        assertTrue(switch.enable(app, "notice", listOf("com.example.courier")).isSuccess)
        assertEquals(emptyList<TriggerDefinition>(), scheduled)
        assertEquals(FeedState(enabled = true, apps = listOf("com.example.courier")), store.entry(app)!!.feeds["notice"])
    }

    /** After rolling back to another version: open data sources are rearranged according to that version, and those that are not in that version are closed (bound applications remain). */
    @Test fun resyncReplansEnabledFeedsAndTurnsOffMissingOnes() {
        val app = priceWatch()
        switch.enable(app, "daily", emptyList())
        store.update(app) { it.copy(feeds = it.feeds + ("gone" to FeedState(enabled = true, apps = listOf("com.x"), triggerId = "t-old"))) }
        assertEquals(emptyList<String>(), switch.resync(app))
        assertEquals(listOf("feed-1", "t-old"), removed)
        val feeds = store.entry(app)!!.feeds
        assertEquals(FeedState(enabled = true, triggerId = "feed-2"), feeds["daily"])
        assertEquals(FeedState(enabled = false, apps = listOf("com.x")), feeds["gone"])
        assertEquals(listOf("feed-2"), scheduled.map { it.id }.filter { it !in removed })
    }

    /**
     * Saved a new version (Design Draft §11.3): Saved and rearranged through the callback of [MiniAppSaver] - press the new list to change the time when it is on.
     * Deleted items from the new list will be closed and unplanned, while newly added and unopened items will remain closed.
     */
    @Test fun savingANewVersionReplansEnabledFeeds() = runBlocking {
        val app = priceWatch()
        switch.enable(app, "daily", emptyList())
        switch.enable(app, "cheaper", emptyList())
        val saver = MiniAppSaver(store, { _, _ -> emptyList() }, ZoneOffset.UTC, onVersionChanged = { switch.resync(it) })
        val old = store.manifest(app)
        val daily = old.feeds.first { it.id == "daily" }
        val noon = FeedDecl("noon", "I'll write you a note at noon", FeedOn(schedule = ScheduleOn(dailyAt = listOf("12:00"))), "record_price", goal = "It's a price")
        val next = old.copy(feeds = listOf(daily.copy(on = FeedOn(schedule = ScheduleOn(dailyAt = listOf("08:00")))), noon))
        val json = MiniAppJson.encodeToJsonElement(MiniAppManifest.serializer(), next).jsonObject
        val out = saver.save(SaveRequest(app, 1, json, null, emptyList(), "In the morning", confirmDestructive = false, conversationId = null))
        assertTrue(out.toString(), out is SaveOutcome.Saved)

        assertEquals(setOf("feed-1", "feed-2"), removed.toSet())
        val live = scheduled.filter { it.id !in removed }
        assertEquals(listOf("daily"), live.map { it.miniappFeed })
        assertEquals(listOf("08:00"), live.single().calendarClocks())
        val feeds = store.entry(app)!!.feeds
        assertEquals(FeedState(enabled = true, triggerId = live.single().id), feeds["daily"])
        assertEquals(FeedState(enabled = false), feeds["cheaper"])
        assertFalse(feeds["noon"]?.enabled == true)
    }

    @Test fun enablingAgainReplacesTheOldPlan() {
        val app = priceWatch()
        switch.enable(app, "daily", emptyList())
        switch.enable(app, "daily", emptyList())
        assertEquals(listOf("feed-1"), removed)
        assertEquals("feed-2", store.entry(app)!!.feeds["daily"]!!.triggerId)
    }

    @Test fun unknownFeedOrAppFailsWithoutScheduling() {
        val app = priceWatch()
        assertTrue(switch.enable(app, "nope", emptyList()).isFailure)
        assertTrue(switch.enable("missing-0000", "daily", emptyList()).isFailure)
        assertEquals(emptyList<TriggerDefinition>(), scheduled)
    }

    @Test fun noBoundConversationFailsWithoutScheduling() {
        val app = priceWatch()
        val s = FeedSwitch(store, { null }, { scheduled += it }, { removed += it }, { scheduled }, ZoneOffset.UTC, { "x" })
        assertTrue(s.enable(app, "daily", emptyList()).isFailure)
        assertEquals(emptyList<TriggerDefinition>(), scheduled)
    }

    @Test fun disableRemovesThePlanAndKeepsTheBinding() {
        val app = parcel()
        switch.enable(app, "notice", listOf("com.example.courier"))
        switch.disable(app, "notice")
        assertEquals(FeedState(enabled = false, apps = listOf("com.example.courier")), store.entry(app)!!.feeds["notice"])

        val watch = priceWatch()
        switch.enable(watch, "daily", emptyList())
        switch.disable(watch, "daily")
        assertEquals(listOf("feed-1"), removed)
        val state = store.entry(watch)!!.feeds["daily"]!!
        assertFalse(state.enabled)
        assertNull(state.triggerId)
    }

    @Test fun removeAllDropsEveryPlanOfTheAppEvenOnesTheIndexLostTrackOf() {
        val app = priceWatch()
        switch.enable(app, "daily", emptyList())
        switch.enable(app, "cheaper", emptyList())
        // The other little app is still on the table
        val other = priceWatch()
        switch.enable(other, "daily", emptyList())
        // One missing from the register (e.g., the old version is broken): the miniappId that was planned, too
        store.update(app) { it.copy(feeds = it.feeds - "cheaper") }

        switch.removeAll(app)
        assertEquals(setOf("feed-1", "feed-2"), removed.toSet())
        assertTrue(store.entry(app)!!.feeds.values.none { it.enabled || it.triggerId != null })

        // Even if the apps are deleted, they'll be removed
        switch.enable(app, "daily", emptyList())
        store.delete(app)
        switch.removeAll(app)
        assertTrue("feed-4" in removed)
        assertFalse("feed-3" in removed)
    }

    @Test fun indexGoesToPresentSourcesAndFeedRunsOnly() {
        // §10.2: The user is present at the source; the data source is given to the Run; time, sub job, condition check is not given
        assertTrue(MiniApps.indexWanted(RunOrigin.Ui, null, conditionCheck = false))
        assertTrue(MiniApps.indexWanted(RunOrigin.Channel, null, conditionCheck = false))
        assertTrue(MiniApps.indexWanted(RunOrigin.Mcp, null, conditionCheck = false))
        assertTrue(MiniApps.indexWanted(RunOrigin.Trigger, "ledger-3f9a", conditionCheck = false))
        assertFalse(MiniApps.indexWanted(RunOrigin.Trigger, null, conditionCheck = false))
        assertFalse(MiniApps.indexWanted(RunOrigin.Child, null, conditionCheck = false))
        assertFalse(MiniApps.indexWanted(RunOrigin.Trigger, "ledger-3f9a", conditionCheck = true))
    }

    @Test fun taskGetsMiniAppToolsUnlessItIsAConditionCheck() {
        // Conditions check read-only, condition-only, not small applications; the rest (in-sec, time)
        assertFalse(MiniApps.toolsWanted(conditionCheck = true))
        assertTrue(MiniApps.toolsWanted(conditionCheck = false))
    }
}
