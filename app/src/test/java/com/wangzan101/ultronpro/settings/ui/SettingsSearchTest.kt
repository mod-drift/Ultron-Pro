package com.wangzan101.ultronpro.settings.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Set the matching, sorting and highlighting of the search: only look at the title, location and synonyms that have been changed to the current language, regardless of the interface. */
class SettingsSearchTest {
    private fun item(id: String, title: String, path: String = "", aliases: List<String> = emptyList()) =
        SettingsSearchItem(SettingsSearchEntry(id, SettingsDestination.Models, 0), title, path, aliases)

    private val sample = listOf(
        item("plans", "Scheduled tasks", "Capabilities"),
        item("during_work", "Task running", "Preferences"),
        item("sandbox", "Files & computing environment", "Advanced › Runtime"),
        item("files", "Files", "Capabilities"),
        item("checklists", "Saved checklists", "Data › Saved tasks"),
    )

    private fun ids(query: String, items: List<SettingsSearchItem> = sample) =
        SettingsSearch.search(items, query).map { it.item.entry.id }

    @Test
    fun blankOrUnknownQueryFindsNothing() {
        assertTrue(ids("").isEmpty())
        assertTrue(ids("   ").isEmpty())
        assertTrue(ids("nonexistent").isEmpty())
    }

    @Test
    fun everyWordMustMatchTitleOrPath() {
        assertEquals(listOf("sandbox"), ids("files runtime"))
        assertEquals(listOf("checklists"), ids("checklists data"))
        assertTrue(ids("files preferences").isEmpty())
    }

    @Test
    fun matchingIgnoresCase() {
        assertEquals(listOf("plans"), ids("SCHEDULED"))
    }

    /** The beginning of the title > the beginning of a certain word in the title > the middle of the title > only in the current position; at the same time, the shorter title comes first, and then according to the registration order. */
    @Test
    fun titleMatchesRankAbovePathMatches() {
        assertEquals(listOf("files", "sandbox"), ids("files"))
        assertEquals(listOf("during_work", "plans", "checklists"), ids("task"))
        assertEquals(listOf("files", "plans"), ids("capab"))
    }

    @Test
    fun latinAccentsAreOptionalButOtherScriptsAreKept() {
        val vi = listOf(item("lang", "Ngôn ngữ và giao diện"), item("about", "Giới thiệu ULTRON-PRO"))
        assertEquals(listOf("lang"), ids("ngon ngu", vi))
        assertEquals(listOf("lang"), ids("Ngôn", vi))
        assertEquals(listOf("d"), ids("duong", listOf(item("d", "Đường dẫn"))))
        assertEquals(listOf("dev"), ids("ileri", listOf(item("dev", "İleri düzey"))))
        // Korean should not be able to match the letters "sing" with "sing."
        assertEquals(listOf("a"), ids("설", listOf(item("a", "설정"), item("b", "선택"))))
    }

    @Test
    fun highlightsEveryMatchedWordInTitleAndPath() {
        val hit = SettingsSearch.search(sample, "comp run").single()
        assertEquals("sandbox", hit.item.entry.id)
        assertEquals(listOf(8..11), hit.titleMatches)
        assertEquals(listOf(11..13), hit.pathMatches)
    }

    @Test
    fun overlappingHighlightsAreMerged() {
        val hit = SettingsSearch.search(listOf(item("a", "Saved checklists")), "check checklists").single()
        assertEquals(listOf(6..15), hit.titleMatches)
        assertTrue(hit.pathMatches.isEmpty())
    }

    @Test
    fun foldingKeepsLengthSoRangesPointIntoTheOriginalText() {
        for (text in listOf("Ngôn ngữ và giao diện", "İleri düzey", "Configure Threads", "Поиск в настройках", "ابحث في الإعدادات", "설정")) {
            assertEquals(text.length, SettingsSearch.fold(text).length)
        }
    }

    @Test
    fun aliasMatchesRankBelowTitleAndPathWithoutSpuriousHighlights() {
        val items = listOf(
            item("alias_only", "Appearance", "Preferences › Language", aliases = listOf("Always dark")),
            item("path_hit", "Accent color", "Dark theme"),
            item("title_hit", "Dark mode", "Preferences"),
        )
        val hits = SettingsSearch.search(items, "dark")
        assertEquals(listOf("title_hit", "path_hit", "alias_only"), hits.map { it.item.entry.id })
        val aliasHit = hits.last()
        assertTrue(aliasHit.titleMatches.isEmpty())
        assertTrue(aliasHit.pathMatches.isEmpty())
    }
}
