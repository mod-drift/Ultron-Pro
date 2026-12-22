package com.wangzan101.ultronpro.ui

import com.wangzan101.ultronpro.R
import com.wangzan101.ultronpro.i18n.UiText
import com.wangzan101.ultronpro.i18n.UiTexts
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import com.wangzan101.ultronpro.chat.ui.StepRow
import com.wangzan101.ultronpro.chat.ui.StepState

class StepRowLanguageTest {

    @Before
    fun setUp() {
        // Single-check that no App processor is installed with UiText.source; a value in English is set for ui_locale to be determined by the default Chinese interface.
        UiText.source = object : UiTexts {
            override fun string(id: Int, args: Array<out Any?>): String =
                if (id == R.string.ui_locale) "en" else ""

            override fun plural(id: Int, count: Int, args: Array<out Any?>): String = ""
        }
    }

    @Test
    fun testShouldHideChineseReasonInNonChineseLocale() {
        assertTrue(StepRow.shouldHideRawReason("Click on the search button to find contacts Ved", isChineseLocale = false))
        assertTrue(StepRow.shouldHideRawReason("Enter \"ved\" in the search box", isChineseLocale = false))
    }

    @Test
    fun testShouldKeepEnglishReasonInNonChineseLocale() {
        assertFalse(StepRow.shouldHideRawReason("Tap search button to find Ved", isChineseLocale = false))
        assertFalse(StepRow.shouldHideRawReason("Type \"ved\" in search box", isChineseLocale = false))
        assertFalse(StepRow.shouldHideRawReason("", isChineseLocale = false))
    }

    @Test
    fun testShouldKeepChineseReasonInChineseLocale() {
        assertFalse(StepRow.shouldHideRawReason("Click on the search button to find contacts Ved", isChineseLocale = true))
    }

    @Test
    fun testShouldKeepJapaneseReasonInNonChineseLocale() {
        // The Japanese-language model under the Japanese interface is written in the Japanese language command: Chinese also contains a pseudonym, not Chinese, and should not be hidden.
        assertFalse(StepRow.shouldHideRawReason("The Zenhui team is in contact with the police", isChineseLocale = false))
        assertFalse(StepRow.shouldHideRawReason("We believe in the truth", isChineseLocale = false))
        // Japanese meaning is displayed as usual in the Chinese interface (the Chinese interface is never hidden).
        assertFalse(StepRow.shouldHideRawReason("Configure open-pit Bluetooth confirmation", isChineseLocale = true))
    }

    @Test
    fun testShouldHideKanjiOnlyReasonInNonChineseLocale() {
        // The text without a pseudonym cannot be distinguished from Chinese, and the non-Chinese interface is still retrogressed (remnant limitations, as is asserted).
        assertTrue(StepRow.shouldHideRawReason("Configure Confirmation", isChineseLocale = false))
    }

    @Test
    fun testStepRowTextFallback() {
        // Interface language is English(It's on it. ui_locale=en)Time,The Chinese language of the model output is intended to be returned to the localized title.
        val rowFallback = StepRow(
            step = 1,
            title = "Tap · WeChat",
            subtitle = "",
            state = StepState.Ok,
            reason = "Click on the Micro-Intelligence application icon",
        )
        assertEquals("Tap · WeChat", rowFallback.text)

        // The model is always displayed directly when the English intention is to be exported.
        val rowEnglish = StepRow(
            step = 1,
            title = "Tap · WeChat",
            subtitle = "",
            state = StepState.Ok,
            reason = "Tap \"WeChat\" icon to open app",
        )
        assertEquals("Tap \"WeChat\" icon to open app", rowEnglish.text)
    }

    @Test
    fun testStepRowTextShowsJapaneseReasonUnderJapaneseUi() {
        // Japanese interface (ui_locale=ja): The Japanese meaning (including Chinese) of the model written by the language command is displayed directly and does not retreat to the localized title.
        UiText.source = object : UiTexts {
            override fun string(id: Int, args: Array<out Any?>): String =
                if (id == R.string.ui_locale) "ja" else ""

            override fun plural(id: Int, count: Int, args: Array<out Any?>): String = ""
        }
        val row = StepRow(
            step = 1,
            title = "WeChat",
            subtitle = "",
            state = StepState.Ok,
            reason = "We believe in the truth",
        )
        assertEquals("We believe in the truth", row.text)
    }
}
