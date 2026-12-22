package com.wangzan101.ultronpro.browser

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.wangzan101.ultronpro.R
import com.wangzan101.ultronpro.core.cap.web.WebUrlPolicy
import com.wangzan101.ultronpro.i18n.tr
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Jump in user browser App Link to:Yes. App Answer the question.,Or go to the back-up site or the app store.,I can't open it without it.(It's on the real machine. App Parsing)。 */
@RunWith(AndroidJUnit4::class)
class AppLinksTest {
    private val instr = InstrumentationRegistry.getInstrumentation()
    private val ctx = instr.targetContext

    private fun plan(url: String) = AppLinks.plan(ctx, WebUrlPolicy.external(url)!!)

    @Test fun appThatCanHandleItIsAsked() {
        val p = plan("tel:10086")
        assertTrue("$p", p is AppLinks.Plan.Ask && !p.store)
    }

    @Test fun noAppAndNoFallbackIsNone() {
        assertEquals(AppLinks.Plan.None, plan("ultronpronoapp://open?x=1"))
    }

    @Test fun missingAppUsesSiteFallback() {
        val p = plan("intent://item/1#Intent;scheme=ultronpronoapp;package=com.example.notinstalled;S.browser_fallback_url=https%3A%2F%2Fm.example.com%2Fitem;end")
        assertEquals("https://m.example.com/item", (p as AppLinks.Plan.Fallback).url)
    }

    @Test fun missingAppWithPackageGoesToStoreWhenThereIsOne() {
        val p = plan("intent://item/1#Intent;scheme=ultronpronoapp;package=com.example.notinstalled;end")
        // If you have a app store on your phone, you ask if you want to go and you can't open it
        assertTrue("$p", (p is AppLinks.Plan.Ask && p.store) || p == AppLinks.Plan.None)
    }

    @Test fun addressBarAndPageLinksTakeTheSamePath() {
        lateinit var browser: UserBrowser
        instr.runOnMainSync { browser = UserBrowser.of(ctx) }
        instr.runOnMainSync { assertNull(browser.open("ultronpronoapp://open")) }
        assertEquals(tr(R.string.browser_app_link_none), browser.notice.value)
        instr.runOnMainSync { browser.noticeShown(); assertNull(browser.open("tel:10086")) }
        val ask = browser.appLink.value
        assertNotNull(ask)
        instr.runOnMainSync { browser.answerAppLink(ask!!.id, false) }
        assertNull(browser.appLink.value)
    }
}
