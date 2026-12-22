package com.wangzan101.ultronpro.browser

import org.junit.Rule
import com.wangzan101.ultronpro.i18n.ChineseTexts
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

class StartPageModelTest {
    @get:Rule val texts = ChineseTexts()

    private val zone = ZoneId.of("Asia/Shanghai")
    private fun at(y: Int, mo: Int, d: Int, h: Int, mi: Int) = LocalDateTime.of(y, mo, d, h, mi).atZone(zone).toInstant().toEpochMilli()
    private val name: (String) -> String = { if (it == "shop.example.com") "Shopping" else SiteNames.fallback(it) }

    @Test
    fun recentRowsShowSearchesAndPages() {
        val rows = StartPageModel.recentRows(
            listOf(
                RecentPage(AddressInput.search("Where are you going on weekends?"), "- Search", 3_000),
                RecentPage("https://shop.example.com/item/1", "Fresh mint toothpaste", 2_000),
                RecentPage("https://news.example.org/a", "", 1_000),
            ),
            name,
        )
        assertEquals(listOf("Search: Where to go on weekends", "Fresh mint toothpaste", "example"), rows.map { it.title })
        assertEquals(listOf("I'll do it", "Shopping", "example"), rows.map { it.subtitle })
        assertEquals(listOf(true, false, false), rows.map { it.search })
        assertEquals(listOf(null, "shop.example.com", "news.example.org"), rows.map { it.host })
    }

    @Test
    fun recentSearchesShowWhichEngineWasUsed() {
        val rows = StartPageModel.recentRows(
            listOf(
                RecentPage(SearchEngine.Google.searchUrl("Weather"), "", 2_000),
                RecentPage(SearchEngine.Bing.searchUrl("Weather"), "", 1_000),
            ),
            name,
        )
        assertEquals(listOf("Google", "I'll do it"), rows.map { it.subtitle })
        assertTrue(rows.all { it.search })
    }

    @Test
    fun suggestionsUseTheChosenEngine() {
        val s = StartPageModel.suggestions("Weekend", emptyList(), SearchEngine.Baidu)
        assertEquals(SearchEngine.Baidu.searchUrl("Weekend"), s[0].url)
        assertEquals("100 degrees", s[0].subtitle)
    }

    @Test
    fun customEngineRowsAndSuggestionsUseItsName() {
        val custom = CustomSearchEngine.create("Search inside the station", "https://s.example.com/?q=%s")!!
        val engines = SearchEngine.entries + custom
        val rows = StartPageModel.recentRows(listOf(RecentPage(custom.searchUrl("Weather"), "", 1_000)), name, engines)
        assertEquals(listOf("Search inside the station"), rows.map { it.subtitle })
        val s = StartPageModel.suggestions("Weather", rows, custom)
        assertEquals(custom.searchUrl("Weather"), s[0].url)
        assertEquals("Search inside the station", s[0].subtitle)
    }

    @Test
    fun recentRowsKeepOnlyTheNewestOfTheSameAddress() {
        val rows = StartPageModel.recentRows(
            listOf(
                RecentPage("https://a.example.com/x#top", "Old", 1_000),
                RecentPage("https://b.example.com/", "B", 2_000),
                RecentPage("https://a.example.com/x", "New", 3_000),
            ),
            name,
        )
        assertEquals(listOf("New", "B"), rows.map { it.title })
        assertEquals(3_000L, rows[0].openedAtMs)
    }

    @Test
    fun suggestionsStartWithSearchThenMatchingRecent() {
        val recent = StartPageModel.recentRows(
            listOf(
                RecentPage(AddressInput.search("Where are you going on weekends?"), "", 3_000),
                RecentPage("https://news.example.org/weekend", "- It's a weekend parent-child event", 2_000),
                RecentPage("https://shop.example.com/", "Shopping Home Page", 1_000),
            ),
            name,
        )
        val s = StartPageModel.suggestions("Weekend", recent)
        assertEquals(listOf("Search for \"Wordends\"", "Search: Where to go on weekends", "- It's a weekend parent-child event"), s.map { it.title })
        assertEquals(listOf("I'll do it", "Recent Open", "Recent Open"), s.map { it.subtitle })
        assertTrue(s[0].search)
        assertEquals(AddressInput.search("Weekend"), s[0].url)
    }

    @Test
    fun suggestionsMatchAddressIgnoringCase() {
        val recent = StartPageModel.recentRows(listOf(RecentPage("https://Shop.example.com/cart", "Shopping van", 1_000)), name)
        assertEquals(listOf("Search for \"SHOP\"", "Shopping van"),StartPageModel.suggestions("SHOP", recent).map { it.title })
    }

    @Test
    fun addressInputOpensDirectly() {
        val s = StartPageModel.suggestions("example.com", emptyList())
        assertEquals(1, s.size)
        assertEquals("https://example.com", s[0].url)
        assertEquals("Open Web site", s[0].subtitle)
        assertEquals(false, s[0].search)
        assertEquals(emptyList<Suggestion>(), StartPageModel.suggestions("  ", emptyList()))
    }

    @Test
    fun suggestionsCapRecentHits() {
        val recent = StartPageModel.recentRows((1..9).map { RecentPage("https://s$it.example.com/", "Page $it", it.toLong()) }, name)
        assertEquals(1 + StartPageModel.MAX_RECENT_SUGGESTIONS, StartPageModel.suggestions("Page", recent).size)
    }

    @Test
    fun relativeTime() {
        val now = at(2026, 10, 28, 11, 30)
        fun rel(t: Long) = StartPageModel.relativeTime(t, now, zone)
        assertEquals("Just now", rel(now - 20_000))
        assertEquals("10 minutes ago", rel(now - 10 * 60_000))
        assertEquals("Today, 09:05", rel(at(2026, 10, 28, 9, 5)))
        assertEquals("Today, 00:10", rel(at(2026, 10, 28, 0, 10)))
        assertEquals("Yesterday", rel(at(2026, 10, 27, 23, 50)))
        assertEquals("10 month 21 day", rel(at(2026, 10, 21, 8, 0)))
        assertEquals("2025 year 12 month 31 day", rel(at(2025, 12, 31, 8, 0)))
    }
}
