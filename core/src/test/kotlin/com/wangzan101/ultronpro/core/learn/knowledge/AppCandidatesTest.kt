package com.wangzan101.ultronpro.core.learn.knowledge

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppCandidatesTest {
    private val phone = listOf(
        "com.hihonor.calculator" to "calculator",
        "com.hihonor.notepad" to "note",
        "com.hihonor.deskclock" to "clock",
        "com.android.settings" to "settings",
        "com.tencent.mm" to "WeChat",
        "com.tencent.weread" to "WeChat reading",
        "com.xingin.xhs" to "Little Red Book",
        "com.hihonor.camera" to "camera",
        "com.gorgeous.lite" to "Qingyan",
        "com.tencent.zebra" to "Every day, P charts",
        "com.example.longcat" to "Longcat Accounting",
    )

    /** Various default apps registered by the system (like on mobile phones: there are several cameras). */
    private val system = AppKindLookup { kind ->
        when (kind) {
            AppKind.CALCULATOR -> listOf("com.hihonor.calculator")
            AppKind.CLOCK -> listOf("com.hihonor.deskclock")
            AppKind.CAMERA -> listOf("com.hihonor.camera", "com.gorgeous.lite", "com.tencent.zebra")
            AppKind.NOTES -> emptyList() // This one doesn't have a note
            else -> emptyList()
        }
    }

    private suspend fun pkgs(text: String, lookup: AppKindLookup? = system, covered: Set<String> = emptySet(), others: List<String> = emptyList()) =
        AppCandidates.resolve(text, phone, lookup, covered, others).map { it.pkg }

    @Test fun kindResolvedBySystem() = runTest {
        assertEquals(listOf("com.hihonor.calculator"), pkgs("98765 divided by 25"))
    }

    /** The "Memorandum" is a phone called "notes" and the system is not registered: it is found by the name of the display. */
    @Test fun kindWordDiffersFromLabel() = runTest {
        assertEquals(listOf("com.hihonor.notepad"), pkgs("New note in the memo with the phone"))
        assertEquals(listOf("com.hihonor.notepad"), pkgs("New Note"))
    }

    /** "Setting an alarm clock" is not an open setting; it is too broad to use a name. */
    @Test fun genericLabelIsNotAName() = runTest {
        assertEquals(listOf("com.hihonor.deskclock"), pkgs("Set me up a 7 a.m. alarm clock"))
        assertEquals(listOf("com.hihonor.deskclock"), pkgs("Set an alarm clock"))
    }

    @Test fun longerNameWins() = runTest {
        assertEquals(listOf("com.tencent.weread"), pkgs("Open up the mail and read the bookshelf"))
        assertEquals(listOf("com.tencent.mm"), pkgs("Send a message to Mom"))
    }

    /** "The Little Red Book" says something in the Little Red Book, not App. */
    @Test fun wordRightAfterAnotherAppNameBelongsToIt() = runTest {
        assertEquals(listOf("com.xingin.xhs"), pkgs("Send a little red notebook"))
        // And other names are also included: no description of the later story as a category
        assertEquals(emptyList<String>(), pkgs("Look at the bean petal notes", others = listOf("Bean petals")))
        // The middle clip is the same thing that was in the App
        assertEquals(listOf("com.xingin.xhs"), pkgs("Open the notes in Little Red"))
        // If there are other words in the middle, the type statement will still apply.
        assertEquals(listOf("com.tencent.mm", "com.hihonor.calculator"), pkgs("Open micro-credit and calculator"))
    }

    /** The names of the two apps are next to each other, so each one counts. */
    @Test fun adjacentAppNamesBothCount() = runTest {
        assertEquals(listOf("com.xingin.xhs", "com.tencent.mm"), pkgs("Red Book, check it out"))
    }

    /** There are several (cameras) in one category and all are listed, leaving it to the model to choose; if there are more than the upper limit, they will not be given. */
    @Test fun severalOfAKindAreAllListedUpToTheLimit() = runTest {
        assertEquals(listOf("com.hihonor.camera", "com.gorgeous.lite", "com.tencent.zebra"), pkgs("Take a picture with the camera"))
        val crowded = AppKindLookup { if (it == AppKind.CAMERA) phone.map { p -> p.first } else emptyList() }
        assertEquals(emptyList<String>(), pkgs("Take a picture with the camera", crowded))
    }

    @Test fun thirdPartyLabelNotInKnowledge() = runTest {
        assertEquals(listOf("com.example.longcat"), pkgs("Put a lunch in the account of the pappy"))
    }

    @Test fun alreadyCoveredOrNothingMatchedGivesNothing() = runTest {
        assertEquals(emptyList<String>(), pkgs("Open Little Red Book", covered = setOf("com.xingin.xhs")))
        assertEquals(emptyList<String>(), pkgs("How's the weather today?"))
        assertNull(AppCandidates.line(emptyList()))
    }

    /** When the system cannot find the call (no answer, or error occurs), it only searches by the display name and does not report an error. */
    @Test fun lookupFailureFallsBackToLabels() = runTest {
        val broken = AppKindLookup { error("no") }
        assertEquals(listOf("com.hihonor.calculator"), pkgs("Use the calculator to calculate it", broken))
        assertEquals(listOf("com.hihonor.calculator"), pkgs("Use the calculator to calculate it", null))
    }

    @Test fun englishNeedsWordBoundary() = runTest {
        val en = listOf("com.example.notes" to "Notes", "com.example.calc" to "Calculator")
        assertEquals(listOf("com.example.calc"), AppCandidates.resolve("open the calculator", en, null).map { it.pkg })
        assertEquals(emptyList<String>(), AppCandidates.resolve("check the denotes field", en, null).map { it.pkg })
    }

    @Test fun lineNamesLabelPackageAndKind() = runTest {
        val line = AppCandidates.line(AppCandidates.resolve("Use the calculator to calculate it", phone, system))!!
        assertTrue(line, line.endsWith("Calculator (com.hihonor.calculator, calculator)"))
    }
}
