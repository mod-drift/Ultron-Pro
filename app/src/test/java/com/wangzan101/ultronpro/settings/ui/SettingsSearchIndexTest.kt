package com.wangzan101.ultronpro.settings.ui

import com.wangzan101.ultronpro.i18n.ResFileTexts
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

/**
 * Set which pages are registered for search: Each sub-page in the settings either registers search terms or indicates why it is not registered.
 * If you add a new [SettingsPage] and forget to register it, it will fail.
 */
class SettingsSearchIndexTest {
    private val entries = SettingsSearchIndex.entries

    @Test
    fun everySettingsPageIsSearchableOrExplicitlyLeftOut() {
        val indexed = entries.mapNotNull { (it.destination as? SettingsDestination.Page)?.takeIf { d -> d.item == null }?.page }.toSet()
        val leftOut = SettingsSearchIndex.unindexedPages.keys
        val missing = SettingsPage.entries.filter { it !in indexed && it !in leftOut }
        assertTrue("Sets the subpage without search entries and does not state the reasons for not registering: $missing", missing.isEmpty())
        val both = indexed intersect leftOut
        assertTrue("It's registered and it's not registered.: $both", both.isEmpty())
        for ((page, reason) in SettingsSearchIndex.unindexedPages) assertTrue("$page, write the reason for not registering", reason.isNotBlank())
    }

    @Test
    fun inPageItemsUseKnownFocusKeys() {
        val keyed = entries.mapNotNull { it.destination as? SettingsDestination.Page }.filter { it.item != null }
        val items = keyed.map { it.item!! }
        assertTrue("Unknown location identifier: ${items.filterNot { it in SettingsFocusKey.ALL }}", items.all { it in SettingsFocusKey.ALL })
        assertEquals("SettingsFocusKey has unindexed entries", SettingsFocusKey.ALL, items.toSet())
        val pairs = keyed.map { it.page to it.item }
        assertEquals("Repeated PID under the same subpage", pairs.distinct(), pairs)
    }

    @Test
    fun entryIdsAreUniqueAndStable() {
        val ids = entries.map { it.id }
        assertEquals(ids.distinct(), ids)
        assertTrue(ids.all { it.matches(Regex("[a-z_]+")) })
    }

    /** When the ability is not available, the corresponding entrance will not be displayed in the settings and will not appear in the search. */
    @Test
    fun entriesNeedingAMissingCapabilityAreHidden() {
        val none = SettingsSearchIndex.available(emptySet()).map { it.id }.toSet()
        val all = SettingsSearchIndex.available(SettingsRequirement.entries.toSet()).map { it.id }.toSet()
        assertEquals(entries.map { it.id }.toSet(), all)
        for (e in entries) assertEquals(e.id, e.requires == null, e.id in none)
        for (id in listOf(
            "developer", "run_stats", "root", "sandbox", "sandbox_network", "sandbox_usage", "sandbox_reset",
            "self_check", "mcp_servers", "personas", "memory", "skills",
            "usage", "voice_stt", "voice_tts", "call_mode", "voice_services", "image_model", "video_model",
            "live_task_updates", "shizuku", "helper",
        )) {
            assertFalse("$id should not have appeared unconditionally", id in none)
        }
        // The folders are in the cell phone operation. They're all in the form
        assertTrue("device_directories" in none)
        val devOnly = SettingsSearchIndex.available(setOf(SettingsRequirement.Developer)).map { it.id }
        assertTrue("developer" in devOnly && "run_stats" in devOnly && "root" !in devOnly)
        val modelOnly = SettingsSearchIndex.available(setOf(SettingsRequirement.ModelSubPages)).map { it.id }
        assertTrue("usage" in modelOnly && "voice_tts" in modelOnly && "live_task_updates" !in modelOnly)
    }

    /** In the 13 interface languages, each entry can be found according to the title and synonyms of the language; it does not rely on English keywords. */
    @Test
    fun everyEntryIsFoundByItsLocalizedTitleInEveryLanguage() {
        for ((folder, locale) in LANGUAGES) {
            val texts = ResFileTexts(folder, locale)
            val items = SettingsSearchIndex.resolve(entries) { texts.string(it, emptyArray()) }
            for (item in items) {
                assertTrue("$folder ${item.entry.id} is empty", item.title.isNotBlank())
                val hits = SettingsSearch.search(items, item.title)
                assertTrue("$folder: Search for \"${item.title}\"", hits.any { it.item.entry.id == item.entry.id })
                for (alias in item.aliases) {
                    assertTrue("$folder ${item.entry.id} is empty", alias.isNotBlank())
                    val aliasHits = SettingsSearch.search(items, alias)
                    assertTrue("$folder: Search for \"$alias\"", aliasHits.any { it.item.entry.id == item.entry.id })
                }
            }
        }
    }

    @Test
    fun chineseUiMatchesChineseTitlesAndNotEnglishKeys() {
        val items = SettingsSearchIndex.resolve(entries) { ResFileTexts.chinese.string(it, emptyArray()) }
        assertEquals("plans", SettingsSearch.search(items, "Time").first().item.entry.id)
        assertEquals("proxy", SettingsSearch.search(items, "Proxy").first().item.entry.id)
        assertEquals("appearance", SettingsSearch.search(items, "Dark").first().item.entry.id)
        // Token budget for each mission, showing that the cost of the mission is no longer an item
        assertTrue(entries.none { it.id == "task_token_budget" || it.id == "show_task_cost" })
        assertEquals("helper", SettingsSearch.search(items, "Wireless debugging").first().item.entry.id)
        assertEquals("helper", SettingsSearch.search(items, "Internal Assistant").first().item.entry.id)
        assertEquals("voice_tts", SettingsSearch.search(items, "Speak").first().item.entry.id)
        assertEquals("lock_screen_credential", SettingsSearch.search(items, "Lock Screen").first().item.entry.id)
        assertTrue(SettingsSearch.search(items, "Lock Screen").any { it.item.entry.id == "lock_screen_tasks" })
        assertTrue(SettingsSearch.search(items, "Scheduled").isEmpty())
        // Where is the subpage: Sandbox under "Advanced Zoo"
        val sandbox = items.single { it.entry.id == "sandbox" }
        assertTrue(sandbox.path.startsWith(ResFileTexts.chinese.strings.getValue("settings_advanced")))
    }

    /** After searching for autonomous mode and operation rhythm, open the phone to operate and locate it; pocket mode is no longer a setting and cannot be found. */
    @Test
    fun workItemsLiveInPhoneOpsAndModels() {
        for (key in listOf(SettingsFocusKey.AUTONOMOUS, SettingsFocusKey.OPERATING_PACE)) {
            val e = entries.single { it.id == key }
            assertEquals(key, SettingsDestination.Page(SettingsPage.PhoneOps, key), e.destination)
        }
        assertTrue(entries.none { it.id == "pocket_guard" })
    }

    /** After system permissions are searched, they will all fall into the row of the permissions page, and will no longer fall into the phone operation and function pages. */
    @Test
    fun permissionsLiveInPermissionsPage() {
        for (key in listOf(
            SettingsFocusKey.ACCESSIBILITY, SettingsFocusKey.PERM_NOTIFICATIONS, SettingsFocusKey.SCREEN_OFF_BATTERY,
            SettingsFocusKey.SCREEN_OFF_ALARM, SettingsFocusKey.PERM_NOTIFICATION_ACCESS, SettingsFocusKey.PERM_PHONE, SettingsFocusKey.PERM_CONTACTS,
        )) assertEquals(key, SettingsDestination.Page(SettingsPage.Permissions, key), entries.single { it.id == key }.destination)
    }

    /** The function in the sidebar is not in the settings; search is found as well, with the location " sidebar " , and does not write a group that is not found in the settings. */
    @Test
    fun sidebarFeaturesAreFoundUnderTheSidebar() {
        val sidebar = listOf("plans", "miniapps", "files", "recommendations")
        for (id in sidebar) {
            val e = entries.single { it.id == id }
            assertEquals(id, com.wangzan101.ultronpro.R.string.settings_path_sidebar, e.path.first())
        }
        assertTrue(entries.filter { it.id !in sidebar }.none { it.path.firstOrNull() == com.wangzan101.ultronpro.R.string.settings_path_sidebar })
    }

    /** The first page does not have a group name, nor does the search path: only the parent page (models, advanced, mobile phone operations) or the sidebar are included in the path. */
    @Test
    fun pathsNeverNameHomeGroups() {
        val groupNames = setOf("Capacity", "Remote", "Prefer", "System", "Data and privacy")
        for (e in entries) for (id in e.path) {
            val text = ResFileTexts.chinese.string(id, emptyArray())
            assertFalse("${e.id}: $text", text in groupNames)
        }
    }

    private companion object {
        val LANGUAGES = listOf(
            "values" to Locale.ENGLISH,
            "values-zh" to Locale.SIMPLIFIED_CHINESE,
            "values-b+zh+Hant" to Locale.TRADITIONAL_CHINESE,
            "values-ja" to Locale.JAPANESE,
            "values-ko" to Locale.KOREAN,
            "values-es" to Locale("es"),
            "values-pt" to Locale("pt"),
            "values-ru" to Locale("ru"),
            "values-tr" to Locale("tr"),
            "values-vi" to Locale("vi"),
            "values-in" to Locale("in"),
            "values-ar" to Locale("ar"),
            "values-fa" to Locale("fa"),
        )
    }
}
