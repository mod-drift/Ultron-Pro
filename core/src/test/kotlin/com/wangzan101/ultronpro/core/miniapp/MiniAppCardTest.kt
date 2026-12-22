package com.wangzan101.ultronpro.core.miniapp

import com.wangzan101.ultronpro.core.miniapp.MiniAppSamples.LEDGER_JSON
import com.wangzan101.ultronpro.core.miniapp.MiniAppSamples.PRICE_WATCH_JSON
import com.wangzan101.ultronpro.core.prompt.Feedback
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneOffset

/** The business card of the mini application (design draft §10.1 miniapp_open with id) and interface file outline (§11.2). */
class MiniAppCardTest {
    private val at = 1_800_000_000_000L // 2027-01-15 08:00 UTC
    private fun entry(id: String, name: String, origin: AppOrigin = AppOrigin.Own, feeds: Map<String, FeedState> = emptyMap()) =
        MiniAppEntry(id, name, 3, at, at, at, origin, feeds = feeds)

    private val ledger = parseManifest(LEDGER_JSON).getOrThrow()

    private fun ledgerCard(origin: AppOrigin = AppOrigin.Own) = MiniAppCard.render(
        entry("ledger-3f9a", "Account books", origin, feeds = mapOf("bank" to FeedState(enabled = true))),
        ledger,
        counts = mapOf("entries" to 3),
        files = mapOf("ui/index.html" to 512L),
        outline = mapOf("ui/index.html" to listOf("ultronpro-form", "ultronpro-list")),
        zone = ZoneOffset.UTC,
    )

    @Test fun cardListsActionsAndCounts() {
        val card = ledgerCard()
        assertTrue(card, card.lines().first().startsWith("ledger-3f9a. Book of Accounts"))
        assertTrue(card, "2027-01-15 08:00" in card)
        assertTrue(card, "forUltronPro: ${ledger.forUltronPro}" in card)
        assertTrue(card, "entries 3 rows: amount money required, category enum(Eat.|Transport|Shopping|Other) default Other, note text, at time default now" in card)
        assertTrue(card, "add (amount*, category, note, at) insert entries " in card)
        assertTrue(card, "remove (_id*) delete entries to delete" in card)
        // Filter parameters with matching columns and comparators: only date < and <= are given a day away
        assertTrue(card, "summary (from: at > , to: at <=) aggregate entries = Summary" in card)
        assertTrue(card, "bank notification → add on Bank Deduction Notification Automatically Recorded" in card)
        assertTrue(card, "ui/index.html 512 B: ultronpro-form, ultronpro-list" in card)
        assertTrue(card, "uses: ai" in card)
        assertFalse(card, "origin" in card)
    }

    // It's also closed down: business cards are only available to users and where they can be opened; notification of access is also required for the notification category
    @Test fun feedsStillOffSayOnlyTheUserCanSwitchThemOnAndWhere() {
        val offNote = Feedback.format("miniapp.feeds_off_notification", "feeds" to "bank (Auto-recording of bank debit advice)")
        val off = MiniAppCard.render(entry("ledger-3f9a", "Account books"), ledger, mapOf("entries" to 0), emptyMap(), emptyMap(), ZoneOffset.UTC)
        assertTrue(off, offNote in off)
        assertFalse(ledgerCard(), "Data sources still off" in ledgerCard())

        val price = parseManifest(PRICE_WATCH_JSON).getOrThrow()
        val timed = MiniAppCard.render(entry("price-8c21", "Price stakeout"), price, emptyMap(), emptyMap(), emptyMap(), ZoneOffset.UTC)
        assertTrue(timed, Feedback.format("miniapp.feeds_off", "feeds" to "daily (reading current prices twice a day)") in timed)
        assertEquals(null, MiniAppCard.feedsOffNote(ledger.copy(feeds = emptyList()), emptyMap()))
    }

    @Test fun deferredActionsShowTheirParams() {
        val m = parseManifest(PRICE_WATCH_JSON).getOrThrow()
        val withAi = m.copy(
            uses = m.uses + setOf("ai", "script"),
            actions = m.actions + mapOf(
                "guess" to ActionDecl("guess the price", ActionKind.ai, prompt = "guess the price of {{name}}", params = listOf("name", "hint"), then = "record_price"),
                "tidy" to ActionDecl("organize", ActionKind.script, file = "scripts/tidy.py", writes = listOf("remove_product")),
                "check_one" to ActionDecl("Look at this", ActionKind.ask_ultronpro, goal = "Open {url} Look at the price of }", params = listOf("product", "name", "url")),
            ),
        )
        val card = MiniAppCard.render(entry("price-8c21", "Price stakeout"), withAi, mapOf("products" to 2, "prices" to 0), emptyMap(), emptyMap(), ZoneOffset.UTC)
        // The parameters cited in the template must be filled, and the optional entries not cited
        assertTrue(card, "check_now() ask_ultronpro now go see" in card)
        assertTrue(card, "check_one" in card)
        assertTrue(card, "guess (name*, hint) ai → record_price · bid" in card)
        assertTrue(card, "tidy() script2KT writes remove_product " in card)
        assertTrue(card, "prices 0 rows: product ref→products required, price money required, at time default now" in card)
        assertTrue(card, "daily schedule → record_price off read the current price twice a day" in card)
    }

    @Test fun foreignAppsSayWhoWroteTheText() {
        val card = ledgerCard(AppOrigin.Imported)
        assertTrue(card, "origin: imported" in card)
    }

    @Test fun outlineFindsComponentsAndFunctions() {
        val html = """
            <ultronpro-form action="add"></ultronpro-form>
            <ultronpro-list action="summary"></ultronpro-list>
            <ultronpro-form action="remove"></ultronpro-form>
            <script>
              function refresh() { load() }
              const total = (rows) => rows.length
              const asyncSum = async (rows) => 0
              const label = "const fake = 1"
              async function load() {}
            </script>
        """.trimIndent()
        assertEquals(listOf("ultronpro-form", "ultronpro-list", "refresh", "total", "asyncSum", "load"), MiniAppCard.outline(html))
    }
}
