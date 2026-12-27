package com.wangzan101.ultronpro.i18n

import com.wangzan101.ultronpro.settings.ui.filterLanguages
import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Locale

class AppLanguageUiTest {
    @Test fun uiOffersOnlyEnglish() {
        assertEquals(listOf(AppLanguage.English), AppLanguage.uiEntries)
        assertEquals(listOf(AppLanguage.English), filterLanguages(""))
        assertEquals(listOf(AppLanguage.English), filterLanguages("en"))
        assertEquals(emptyList<AppLanguage>(), filterLanguages("zh"))
        assertEquals(emptyList<AppLanguage>(), filterLanguages("ja"))
    }

    @Test fun spokenLanguageStillPreservesNonEnglishDeviceLocales() {
        assertEquals("ja-JP", AppLanguage.spokenTag(AppLanguage.System, Locale.forLanguageTag("ja-JP")))
        assertEquals("zh-CN", AppLanguage.spokenTag(AppLanguage.System, Locale.forLanguageTag("zh-CN")))
        assertEquals("he-IL", AppLanguage.spokenTag(AppLanguage.System, Locale.forLanguageTag("he-IL")))
    }
}
