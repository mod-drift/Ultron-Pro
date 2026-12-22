package com.wangzan101.ultronpro.browser.ui

import com.wangzan101.ultronpro.ChineseUi
import com.wangzan101.ultronpro.R
import com.wangzan101.ultronpro.i18n.tr
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.longClick
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.wangzan101.ultronpro.browser.AddressInput
import com.wangzan101.ultronpro.browser.BrowserPage
import com.wangzan101.ultronpro.browser.BrowserTab
import com.wangzan101.ultronpro.browser.FavoriteSite
import com.wangzan101.ultronpro.browser.PageBookmark
import com.wangzan101.ultronpro.browser.FindState
import com.wangzan101.ultronpro.browser.RecentItem
import com.wangzan101.ultronpro.browser.RecentPage
import com.wangzan101.ultronpro.browser.SearchEngine
import com.wangzan101.ultronpro.browser.SiteLook
import com.wangzan101.ultronpro.browser.SiteLooks
import com.wangzan101.ultronpro.browser.StartPageModel
import com.wangzan101.ultronpro.settings.Prerequisites
import com.wangzan101.ultronpro.ui.theme.UltronProTheme
import com.wangzan101.ultronpro.ui.theme.UltronProType
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import com.wangzan101.ultronpro.voice.ui.nameOf

/** The sidebar entry for browsers; sections of the opening page (search, common website, organization, recent opening), the top and toolbars of the page, the "more" panel, the "to KK0KT login" banner. */
@RunWith(AndroidJUnit4::class)
class BrowserScreenTest {
    @get:Rule(order = Int.MIN_VALUE) val chinese = ChineseUi()

    @get:Rule val compose = createComposeRule()

    private val calls = mutableListOf<String>()
    private val looks = mapOf("shop.example.com" to SiteLook("Shopping", 3, null), "example.org" to SiteLook("Public information", 3, null))
    private val face = { host: String -> SiteLooks.faceOf(host, looks) { null } }
    private val sites = listOf(FavoriteSite("shop.example.com", true), FavoriteSite("news.example.org", false))
    private val recent = StartPageModel.recentRows(
        listOf(
            RecentPage(AddressInput.search("Where are you going on weekends?"), "", 3_000),
            RecentPage("https://docs.example.net/guide", "Guide for the use of", 2_000),
        ),
        nameOf = { face(it).name },
    )

    private fun start() {
        compose.setContent {
            UltronProTheme {
                BrowserStart(
                    sites, recent, face,
                    onBack = { calls += "back" },
                    onSubmit = { calls += "submit $it" },
                    onOpenUrl = { calls += "open $it" },
                    onOpenSite = { calls += "site ${it.host}" },
                    onRemoveSite = { calls += "remove ${it.host}" },
                    onAddHint = { calls += "add" },
                    tabsCount = 2,
                    onMenu = { calls += "menu" },
                    onHistory = { calls += "history" },
                    now = 3_000,
                )
            }
        }
    }

    @Test
    fun startPageShowsSearchSitesAndRecent() {
        start()
        compose.onNodeWithText(BROWSER_SEARCH_HINT).assertIsDisplayed()
        compose.onNodeWithText(tr(R.string.browser_engine_note, SearchEngine.Bing.displayName)).assertIsDisplayed()
        compose.onNodeWithText("Common website").assertIsDisplayed()
        compose.onNodeWithText(BROWSER_LOGIN_LEGEND).assertIsDisplayed()
        compose.onAllNodesWithTag("browser-site-logged-in", useUnmergedTree = true).fetchSemanticsNodes().let { assertEquals(1, it.size) }
        compose.onNodeWithText("Recent Open").assertIsDisplayed()
        compose.onNodeWithText("Search: Where to go on weekends").assertIsDisplayed()
        compose.onNodeWithText("Guide for the use of").performClick()
        compose.onNodeWithText("All").performClick()
        compose.onNodeWithText("Add").performClick()
        assertEquals(listOf("open https://docs.example.net/guide", "history", "add"), calls)
    }

    @Test
    fun engineNoteOpensTheEnginePicker() {
        start()
        compose.onNodeWithTag("browser-engine").performClick()
        compose.onNodeWithTag("browser-engine-picker").assertIsDisplayed()
        compose.onNodeWithText("Google").assertIsDisplayed()
    }

    @Test
    fun typingShowsSuggestions() {
        start()
        compose.onNodeWithTag("browser-search").performTextInput("Weekend")
        compose.onNodeWithTag("browser-suggestions").assertIsDisplayed()
        compose.onNodeWithText("Search for \"Wordends\"").assertIsDisplayed()
        compose.onNodeWithText("Search: Where to go on weekends").performClick()
        assertEquals(listOf("open ${AddressInput.search("Where are you going on weekends?")}"), calls)
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun keyboardGoAndEnterSubmitTheSearch() {
        start()
        compose.onNodeWithTag("browser-search").performTextInput("weather")
        compose.onNodeWithTag("browser-search").performImeAction()
        compose.onNodeWithTag("browser-search").performTextInput("Weather")
        compose.onNodeWithTag("browser-search").performKeyInput { pressKey(Key.Enter) }
        assertEquals(listOf("submit weather", "submit Weather"), calls)
    }

    @Test
    fun editModeRemovesAndFinishes() {
        start()
        compose.onNodeWithText("Collapse").performClick()
        compose.onNodeWithText("Collapse common websites").assertIsDisplayed()
        compose.onNodeWithContentDescription("Remove Shopping", useUnmergedTree = true).performClick()
        compose.onNodeWithText("Completed").performClick()
        compose.onNodeWithText("Browser").assertIsDisplayed()
        assertEquals("remove shop.example.com", calls.first())
    }

    @Test
    fun longPressEntersEditMode() {
        start()
        compose.onAllNodesWithTag("browser-sites")[0].performTouchInput { longClick(center.copy(x = width / 8f, y = 40f)) }
        compose.onNodeWithText("Collapse common websites").assertIsDisplayed()
    }

    @Test
    fun pageBarAndToolbar() {
        val page = BrowserPage("https://shop.example.com/", "Shopping", 40, loading = true, canBack = false, canForward = false, desktop = true)
        compose.setContent {
            UltronProTheme {
                Column {
                    BrowserPageBar(page, face("shop.example.com"), onClose = { calls += "close" }, onSubmit = {}, onReload = {}, onStop = { calls += "stop" })
                    BrowserToolbar(page, onBackPage = {}, onForward = {}, onHome = { calls += "home" }, onShare = { calls += "share" }, onMore = { calls += "more" })
                }
            }
        }
        compose.onNodeWithText(BROWSER_DESKTOP_TAG).assertIsDisplayed()
        compose.onNodeWithTag("browser-progress").assertIsDisplayed()
        compose.onNodeWithContentDescription("Back").assertIsNotEnabled()
        compose.onNodeWithContentDescription("Stop").performClick()
        compose.onNodeWithContentDescription("Start Page").performClick()
        compose.onNodeWithContentDescription("Share").performClick()
        compose.onNodeWithContentDescription("More").performClick()
        compose.onNodeWithTag("browser-address-pill").performClick()
        compose.onNodeWithText("Cancel").assertIsDisplayed()
        assertEquals(listOf("stop", "home", "share", "more"), calls)
    }

    @Test
    fun moreSheetOffersSiteActions() {
        compose.setContent {
            UltronProTheme {
                BrowserMoreSheet(
                    face("shop.example.com"), "shop.example.com", favorite = false, desktop = false,
                    onDismiss = { calls += "dismiss" }, onReload = {}, onCopy = { calls += "copy" }, onOpenOutside = {},
                    onToggleFavorite = { calls += "fav" }, onToggleDesktop = { calls += "desktop" },
                )
            }
        }
        compose.onNodeWithText("Copy Link").assertIsDisplayed()
        compose.onNodeWithText("Open in other browsers").assertIsDisplayed()
        compose.onNodeWithText("Add common website").assertIsDisplayed()
        compose.onNodeWithText("This site will be on a computer page next time").assertIsDisplayed()
        compose.onNodeWithText("Change to computer version").performClick()
        assertEquals(listOf("dismiss", "desktop"), calls)
    }

    @Test
    fun bookmarksSheetOpensInEditModeAndRemoves() {
        val items = listOf(PageBookmark("https://shop.example.com/item/1", "Shopping Page", 1_000))
        compose.setContent {
            UltronProTheme {
                BookmarksSheet(
                    items, face,
                    onDismiss = {}, onOpen = { calls += "open ${it.url}" },
                    onRemove = { calls += "remove ${it.url}" }, onRename = { _, _ -> },
                )
            }
        }
        compose.onNodeWithText("Shopping Page").assertIsDisplayed()
        compose.onNodeWithText("Collapse").performClick()
        compose.onNodeWithContentDescription("Remove Shopping Page", useUnmergedTree = true).performClick()
        assertEquals(listOf("remove https://shop.example.com/item/1"), calls)
    }

    @Test
    fun tabsSheetSelectsClosesAndOpensNew() {
        compose.setContent {
            UltronProTheme {
                TabsSheet(
                    listOf(BrowserTab("t1", "A", "https://a.example.com/", "a.example.com", active = true)),
                    onDismiss = {}, onSelect = { calls += "select $it" }, onClose = { calls += "close $it" }, onNew = { calls += "new" },
                )
            }
        }
        compose.onNodeWithText("A").performClick()
        compose.onNodeWithContentDescription("Close Tab", useUnmergedTree = true).performClick()
        compose.onNodeWithText("New Tab").performClick()
        assertEquals(listOf("select t1", "close t1", "new"), calls)
    }

    @Test
    fun historySheetRemovesInEditMode() {
        val pages = listOf(RecentItem("https://a.example.com/", "A", "a.example.com", null, false, 1_000))
        compose.setContent {
            UltronProTheme {
                HistorySheet(
                    pages, now = 2_000, onDismiss = {}, onOpen = { calls += "open ${it.url}" },
                    onRemove = { calls += "remove ${it.url}" }, onClear = { calls += "clear" },
                )
            }
        }
        compose.onNodeWithText("Collapse").performClick()
        compose.onNodeWithContentDescription("Remove A", useUnmergedTree = true).performClick()
        assertEquals(listOf("remove https://a.example.com/"), calls)
    }

    @Test
    fun clearDataSheetClearsTheSelectedKinds() {
        compose.setContent { UltronProTheme { ClearDataSheet({}) { h, s, c -> calls += "clear $h $s $c" } } }
        compose.onNodeWithText("Clear").performClick()
        assertEquals(listOf("clear true true true"), calls)
    }

    @Test
    fun findBarShowsTheCurrentMatch() {
        compose.setContent { UltronProTheme { BrowserFindBar(FindState(active = true, query = "a", matches = 3, index = 2), {}, {}, {}, {}) } }
        compose.onNodeWithText("2/3").assertIsDisplayed()
    }

    @Test
    fun loginBannerConfirms() {
        compose.setContent { UltronProTheme { LoginBanner(desktop = true, onDone = { calls += "done" }) } }
        compose.onNodeWithTag("browser-login-banner").assertIsDisplayed()
        compose.onNodeWithText(BROWSER_LOGIN_DONE).performClick()
        assertEquals(listOf("done"), calls)
    }

    @Test
    fun siteTileFallsBackToInitial() {
        compose.setContent { UltronProTheme { SiteTile(face("news.example.org"), 54.dp, RoundedCornerShape(16.dp), UltronProType.Title) } }
        compose.onNodeWithText("New").assertIsDisplayed()
    }
}
