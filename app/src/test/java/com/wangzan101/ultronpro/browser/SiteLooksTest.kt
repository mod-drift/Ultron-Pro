package com.wangzan101.ultronpro.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SiteLooksTest {
    @get:Rule val tmp = TemporaryFolder()
    private var now = 1_000L

    private fun store() = SiteLooks(tmp.root, clock = { now })

    @Test
    fun fallbackNameDropsWwwSubdomainsAndSuffix() {
        assertEquals("example", SiteNames.fallback("www.example.com"))
        assertEquals("example", SiteNames.fallback("shop.example.com"))
        assertEquals("example", SiteNames.fallback("mail.example.com.cn"))
        assertEquals("localhost", SiteNames.fallback("localhost"))
        assertEquals("192.168.1.1", SiteNames.fallback("192.168.1.1"))
    }

    @Test
    fun initialIsFirstCharacterUppercased() {
        assertEquals("E", SiteNames.initial("example"))
        assertEquals("Purchase", SiteNames.initial("Shopping"))
        assertEquals("?", SiteNames.initial(" "))
    }

    @Test
    fun tileColorIsStablePerHostAndFromThePalette() {
        val a = SiteTiles.color("shop.example.com")
        assertEquals(a, SiteTiles.color("shop.example.com"))
        assertEquals(SiteTiles.color("example.com"), SiteTiles.color("www.example.com"))
        assertTrue(a in SiteTiles.PALETTE)
        // Different host names are generally scattered into different colors
        val colors = (1..40).map { SiteTiles.color("site$it.example.com") }.toSet()
        assertTrue(colors.size >= 6)
    }

    @Test
    fun pickPrefersDeclaredNameThenTitlePart() {
        assertEquals("Shopping" to SiteNames.RANK_DECLARED, SiteNames.pick("Shopping", "- Anything", false))
        assertEquals("Shopping" to SiteNames.RANK_HOME_TITLE, SiteNames.pick(null, "- Everything's here", true))
        assertEquals("Shopping" to SiteNames.RANK_DECLARED, SiteNames.pick("Shopping", "Login - Shopping", false))
        assertEquals("12306 - Railway" to SiteNames.RANK_HOME_TITLE, SiteNames.pick(null, "12306 - Railway", true))
        assertNull(SiteNames.pick(null, "  ", true))
        assertEquals(SiteNames.MAX_LEN, SiteNames.pick("One, two, three, four, five, six, seven, eight, nine, nine, two, three, four, five", null, true)!!.first.length)
    }

    // Emoji occupies two units: when the cut point falls in the middle, no half is left (half a character on the interface), and one space is returned.
    @Test
    fun aSiteNameIsNotCutInsideAnEmoji() {
        assertEquals("Word".repeat(11) to SiteNames.RANK_DECLARED, SiteNames.pick("Word".repeat(11) + "The City of Mallery", null, false))
        // If the emoji completely falls within the upper limit, keep it as usual
        assertEquals("Word".repeat(10) + "🎉", SiteNames.pick("Word".repeat(10) + "The City of Mallery", null, false)!!.first)
    }

    @Test
    fun otherPagesTitlesDoNotNameTheSite() {
        // The title of the page, login, articles, which section is not known: unnamed
        assertNull(SiteNames.pick(null, "Example - Unified Login", false))
        assertNull(SiteNames.pick(" ", "Fresh mint toothpaste, twig, shopping", false))
        // Take the first paragraph of the same heading on the front page
        assertEquals("Example:" to SiteNames.RANK_HOME_TITLE, SiteNames.pick(null, "Example - Unified Login", true))
    }

    @Test
    fun namesFromOtherPagesTitlesSavedEarlierAreDropped() {
        tmp.root.resolve("browser_sites.json").writeText(
            """{"example.com":{"name":"Unified login","rank":1,"iconAt":5},"shop.example.com":{"name":"Shopping","rank":2}}""",
        )
        val s = store()
        assertEquals(SiteLook(null, 0, 5), s.entries.value["example.com"])
        assertEquals("example", s.face("m.example.com").name)
        assertEquals("Shopping", s.face("shop.example.com").name)
        // The name on the front page
        s.named("example.com", "Example:", SiteNames.RANK_HOME_TITLE)
        assertEquals("Example:", s.face("m.example.com").name)
    }

    @Test
    fun homePageIsRootPath() {
        assertTrue(SiteNames.isHomePage("https://example.com"))
        assertTrue(SiteNames.isHomePage("https://example.com/?from=x"))
        assertEquals(false, SiteNames.isHomePage("https://example.com/a"))
    }

    @Test
    fun parseReadsTheScriptResult() {
        assertEquals("Shopping" to "Home Page", SiteNames.parse("\"{\\\"site\\\":\\\"Shopping\\\",\\\"title\\\":\\\"Home Page\\\"}\""))
        assertEquals(null to "Home Page", SiteNames.parse("\"{\\\"site\\\":\\\"\\\",\\\"title\\\":\\\"Home Page\\\"}\""))
        assertNull(SiteNames.parse("null"))
        assertNull(SiteNames.parse(null))
    }

    @Test
    fun namesKeepTheMostReliableAndReachTheRegistrableDomain() {
        val s = store()
        s.named("shop.example.com", "Shopping Channel", SiteNames.RANK_HOME_TITLE)
        assertEquals("Shopping Channel", s.face("shop.example.com").name)
        assertEquals("Shopping Channel", s.face("m.example.com").name)
        s.named("example.com", "Shopping", SiteNames.RANK_DECLARED)
        // The title of the front page of another sub-domain does not rob a more reliable name on a registered domain name
        s.named("m.example.com", "Move Version", SiteNames.RANK_HOME_TITLE)
        assertEquals("Shopping", s.face("example.com").name)
        assertEquals("Move Version", s.face("m.example.com").name)
        //The host name itself: Change it if it is not worse than the original one
        s.named("shop.example.com", "Shopping City", SiteNames.RANK_DECLARED)
        s.named("shop.example.com", "Title of the front page", SiteNames.RANK_HOME_TITLE)
        assertEquals("Shopping City", s.face("shop.example.com").name)
        // It's saved
        assertEquals(s.entries.value, store().entries.value)
    }

    @Test
    fun faceFallsBackWhenNothingKnown() {
        val f = store().face("news.example.org")
        assertEquals("example", f.name)
        assertEquals("E", f.initial)
        assertEquals(SiteTiles.color("news.example.org"), f.color)
        assertNull(f.icon)
    }

    @Test
    fun iconsGoToHostAndToRegistrableOnlyWhenMissing() {
        val s = store()
        assertEquals(listOf("m.example.com", "example.com"), s.iconTargets("m.example.com"))
        s.iconFile("m.example.com").apply { parentFile?.mkdirs(); writeText("x") }
        s.iconSaved("m.example.com")
        s.iconSaved("example.com")
        assertEquals(listOf("shop.example.com"), s.iconTargets("shop.example.com"))
        // We've just saved it, we'll re-surveilve it after a while
        assertEquals(emptyList<String>(), s.iconTargets("example.com"))
        assertEquals(emptyList<String>(), s.iconTargets("m.example.com"))
        // Sub-domain names without their own icons are registered domain names
        val f = s.face("shop.example.com")
        assertEquals(s.iconFile("example.com"), f.icon)
        assertEquals(1_000L, f.iconAtMs)
        now = 1_000L + SiteLooks.ICON_REFRESH_MS
        assertEquals(listOf("m.example.com"), s.iconTargets("m.example.com"))
        s.iconSaved("shop.example.com")
        assertEquals(s.iconFile("shop.example.com"), s.face("shop.example.com").icon)
        assertNotEquals(f.iconAtMs, s.face("shop.example.com").iconAtMs)
    }

    @Test
    fun corruptFileStartsEmpty() {
        tmp.root.resolve("browser_sites.json").writeText("{not json")
        assertEquals(emptyMap<String, SiteLook>(), store().entries.value)
    }
}
