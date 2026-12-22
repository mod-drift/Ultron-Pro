package com.wangzan101.ultronpro.core.agent

import com.wangzan101.ultronpro.core.agent.ReplyLanguage.CHINESE
import com.wangzan101.ultronpro.core.agent.ReplyLanguage.JAPANESE
import com.wangzan101.ultronpro.core.agent.ReplyLanguage.Mismatch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ReplyLanguageTest {
    private val latin = ReplyLanguage.Family("Latin script")
    private val english = "What Android version is this phone on, and how much storage is used?"

    // First sentence in English,The whole part of the back is in Chinese.(The Chinese label that you read is not translated)
    private val drifted = """
        Done — I opened Settings and looked at both pages.

        **Android Version：14**
        - Equipment：Phone X（Model AB-1234），System is OEM OS 8.0，Security patch is 2024 Year 9 Month 1 Day
        **Storage usage**
        - Used **250.53 GB / 512 GB**，Available 261.47 GB
        - Application share 167.7 GB，Pictures and videos 40.2 GB
        Two numbers against one.，The storage page is consistent with the cell phone page。
    """.trimIndent()

    @Test fun driftedAnswerToEnglishGoalMismatches() {
        assertEquals(Mismatch(CHINESE, latin), ReplyLanguage.mismatch(english, drifted))
    }

    @Test fun fullyChineseAnswerToEnglishGoalMismatches() {
        val answer = "It's already on the settings.：Andre's version is... 14，Storage used 250.53 GB，Total 512 GB，Remaining 261.47 GB，Two pages are right.。"
        assertEquals(Mismatch(CHINESE, latin), ReplyLanguage.mismatch(english, answer))
    }

    // English text、Tabs written「Translation(Original)」
    @Test fun englishAnswerWithOriginalLabelsInParenthesesPasses() {
        val answer = """
            **Android version: 14**
            (from About the phone. / About phone, where it lists Android Version 14 and Security Patch 2024-09-01)
            - Apply (Apps): 167.7 GB
            - Storage used: 250.53 GB of 512 GB, with 261.47 GB free; the two pages agree with each other.
        """.trimIndent()
        assertNull(ReplyLanguage.mismatch(english, answer))
    }

    @Test fun englishAnswerQuotingManyChineseLabelsPasses() {
        val answer = "Open 「Settings」, then 「About the phone.」 and tap 「Storage」. The page titled 「Storage usage」 shows that " +
            "250.53 GB is used (Used) and 261.47 GB is free (Available space); the app list (Apply List) takes most of it, " +
            "followed by photos (Pictures and videos) and the system (System Data)."
        assertNull(ReplyLanguage.mismatch(english, answer))
    }

    @Test fun chineseAnswerQuotingEnglishNamesToChineseGoalPasses() {
        val answer = "I've checked it out.：Settings Lee. Wi-Fi It's connected. HomeNetwork，Bluetooth Closed，Google Play Yes. 3 Applications to be updated，" +
            "Android System WebView It's the latest version.，Chrome No need to update.。"
        assertNull(ReplyLanguage.mismatch("Check my phone's network and applications update.", answer))
    }

    @Test fun answerListingOnlyForeignNamesPasses() {
        val answer = "Here are the apps on your home screen:\n- Wessy.\n- Pay the treasure.\n- - The treasure hunt.\n- Dive\n- Quarters\n- The Gaudd Map\n- Little Red Book\n- Web-enabled cloud music\n- Beep, beep, beep.\n- I'll make it a lot."
        assertNull(ReplyLanguage.mismatch("Which apps are on my home screen?", answer))
        assertNull(ReplyLanguage.mismatch("Which apps are on my home screen?", "Apps: Wessy.、Pay the treasure.、- The treasure hunt.、Dive、Quarters、The Gaudd Map、Little Red Book、Web-enabled cloud music、Beep, beep, beep."))
    }

    @Test fun shortAnswersNeverMismatch() {
        assertNull(ReplyLanguage.mismatch(english, "Bluetooth is on.。"))
        assertNull(ReplyLanguage.mismatch("See if you can open the blue teeth.", "Bluetooth is on."))
    }

    @Test fun emptyOrTinyUserMessageNeverMismatches() {
        assertNull(ReplyLanguage.mismatch("", drifted))
        assertNull(ReplyLanguage.mismatch("  14  ", drifted))
    }

    @Test fun sameFamilyNeverMismatches() {
        assertNull(ReplyLanguage.mismatch("What's the Android version?，How much did it take?", drifted))
        val english = "I opened Settings and checked both pages: the phone runs Android 14, and 250.53 GB of 512 GB is used, " +
            "leaving 261.47 GB free. The numbers on the storage page match the ones on the about page."
        assertNull(ReplyLanguage.mismatch("What Android version is this phone on?", english))
    }

    @Test fun japaneseIsTellFromChineseByKana() {
        val japanese = "Configure open-ended confirmation of the prefix。I'm losing my arm.14Zenium、Zenium250I'm a little bit of a tweaker.。"
        assertEquals(JAPANESE, ReplyLanguage.units(japanese, skipNames = false).keys.single())
        // Japanese、Chinese Answer:Different language communities
        assertEquals(Mismatch(CHINESE, JAPANESE), ReplyLanguage.mismatch("We're losing a little bit of a lesson.", drifted.substringAfter("\n")))
        // Japanese、Japanese answer
        assertNull(ReplyLanguage.mismatch("We're losing a little bit of a lesson.", japanese))
        // English Question、Japanese answer
        assertEquals(Mismatch(JAPANESE, latin), ReplyLanguage.mismatch(english, japanese))
    }

    @Test fun codeUrlsAndQuotesAreIgnored() {
        val stripped = ReplyLanguage.stripQuoted("Look. `Set Page` and https://Example.com/Path And... “In the quote.” \"Double Quote\" 《Book name》 （Outside（Lee.）Layer）<Tab>")
        assertEquals(setOf("\u770b", "\u548c", "\u8fd8\u6709"), stripped.split(Regex("\\s+")).filter(String::isNotBlank).toSet())
    }

    // Hanja by Word、Latin by Word;Not without the initials and units of lowercase letters.
    @Test fun unitsAreFairAcrossScripts() {
        assertEquals(mapOf(CHINESE to 4), ReplyLanguage.units("Open Settings", skipNames = false))
        assertEquals(mapOf(latin to 2), ReplyLanguage.units("Open Settings 512 GB OS", skipNames = false))
        assertEquals(mapOf(ReplyLanguage.KOREAN to 2), ReplyLanguage.units("설정 열기", skipNames = false))
    }
}
