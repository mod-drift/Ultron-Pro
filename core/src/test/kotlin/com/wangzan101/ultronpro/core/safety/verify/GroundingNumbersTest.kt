package com.wangzan101.ultronpro.core.safety.verify

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GroundingNumbersTest {
    // Recording of the results(Bean petals. Top250 First five.):Base「5 Chi-Thou and Chi-Thou.」It's... 5 It's the serial number that starts with the quote.,Back there.「thousands」It's a title.,Not an order of magnitude.
    private val douban = listOf(
        "1",
        "Shaw Shenk's salvation. / The Shawshank Redemption / ♪ The moon is dark and high ♪(Port) / Exciting.1995(Station) [Playable]",
        "Director: Frank.·D'Ambunte. Frank Darabont Starring: Tim.·Robbins. Tim Robbins /...",
        "1994 / United States / Crime The story.",
        "9.7 3353028People ' s evaluation",
        "I hope it's free.。",
        "2",
        "- Hey, Bullies. / Bye.，My concubine. / Farewell My Concubine [Playable]",
        "Director: Chen Kaeg. Kaige Chen Starring: Zhang Guo-young Leslie Cheung / Zhang Fu Yi Fengyi Zha...",
        "1993 / mainland China Hong Kong, China / The story. Love. Same-sex",
        "9.6 2461563People ' s evaluation",
        "Fung Hua is the most powerful.。",
        "3",
        "Titanic. / Titanic / Titanic.(Port / Station) [Playable]",
        "Director: James.·Cameron. James Cameron Starring: Leonardo.·Dicaprio. Leonardo...",
        "1997 / United States / The story. Love. Disaster",
        "9.5 2539108People ' s evaluation",
        "It's the one that's lost that's eternal.。",
        "4",
        "- Yes, I'm sure. / Forrest Gump / Forrest.·Gump. [Playable]",
        "Director: Robert.·Zemigis. Robert Zemeckis Starring: Tom.·Hanks. Tom Hanks / ...",
        "1994 / United States / The story. Love.",
        "9.5 2465323People ' s evaluation",
        "A near-modern history of America.。",
        "5",
        "Chi-Thou and Chi-Thou. / \"The world is full of hope.\" / The Invisible Girl.(Station) / The hidden of thousands and thousands.",
        "Director: Miyazaki! Hayao Miyazaki Starring: Yumi! Rumi Hîragi / Freedom of access to the wild Miy...",
        "2001 / Japan / The story. Animation Wonder.",
        "9.4 2577745People ' s evaluation",
    ).joinToString("\n")
    private val doubanGoal = "Open the bean petals on the web page. Top250(https://movie.douban.com/top250),Tell me the top five movie names and scores.。Just looking.,Do Not Login、Don't mark it."
    private val doubanAnswer = "Bean petals. Top250 The top five are as follows:(From Original Page,Read-only Unlogged-in、No tags made):\n\n1. Shaw Shenk's salvation. — 9.7 min(3353028People ' s evaluation)\n2. - Hey, Bullies. — 9.6 min(2461563People ' s evaluation)\n3. Titanic. — 9.5 min(2539108People ' s evaluation)\n4. - Yes, I'm sure. — 9.5 min(2465323People ' s evaluation)\n5. Chi-Thou and Chi-Thou. — 9.4 min(2577745People ' s evaluation)\n\nBasis:Web https://movie.douban.com/top250 Page text display「1 Shaw Shenk's salvation.…9.7」「2 - Hey, Bullies.…9.6」「3 Titanic.…9.5」「4 - Yes, I'm sure.…9.5」「5 Chi-Thou and Chi-Thou.…9.4」。"

    @Test fun listIndexBeforeANameIsNotAMagnitude() {
        val g = Grounding.check(doubanGoal, doubanAnswer, listOf(douban))
        assertFalse(g.claims.toString(), g.claims.any { it.kind == Grounding.Kind.Number && "thousands" in it.text })
        assertEquals(g.unmatched.toString(), true, g.found)
        // The true order of magnitude.:On screen. 46 Billiones.,Answer 46 It's not right.;It's from the spaces.「1561 10,000 heat」It's also a quantitative level.
        assertEquals(false, Grounding.check("", "Download 46Thousand Number of times", listOf("46Billiones. Minor installation")).found)
        assertEquals(true, Grounding.check("", "Download 46Billiones. Number of times\nBasis:「46Billiones. Minor installation」", listOf("46Billiones. Minor installation")).found)
    }

    private val rivers = listOf("Yangtze! Long dry current.6397Kilometres", "The Yellow River is about to grow.5464Kilometres")

    // The synonym of standard units is calculated by one thing.:Kilometres and kilometres
    @Test fun computationAcceptsUnitSynonyms() {
        val a = "Longer than Yellow River. 933 Kilometres:6397 Kilometres − 5464 Kilometres = 933 Kilometres\nBasis:「Long dry current.6397Kilometres」「The Yellow River is about to grow.5464Kilometres」"
        assertEquals(Grounding.check("", a, rivers).unmatched.toString(), true, Grounding.check("", a, rivers).found)
        // The algorithm for the source(The way it's written in the hint.)I'll admit it.
        val b = "Longer than Yellow River. 933 Kilometres:6397(Yangtze Phrase)− 5464(Yellow River Phrase)= 933\nBasis:「Long dry current.6397Kilometres」「The Yellow River is about to grow.5464Kilometres」"
        assertEquals(true, Grounding.check("", b, rivers).found)
    }

    // Layout Tags(- Put it on.、Code)Not affecting reconciliation:True answer.「Difference 6363 − 5464 = **899** Kilometres」
    @Test fun markupDoesNotHideTheComputation() {
        val screens = listOf("Yangtze! All length6363Kilometres,It's the first river in China.", "Yellow River All the drains are long.5464Kilometres")
        val a = "- **Yangtze!**:All length **6363 Kilometres**\n- Difference 6363 − 5464 = **899** Kilometres\nBasis:「All length6363Kilometres」「All the drains are long.5464Kilometres」"
        assertEquals(Grounding.check("", a, screens).unmatched.toString(), true, Grounding.check("", a, screens).found)
        // The thicker one doesn't make the number of the fabrications.
        val invented = "- Difference **899** Kilometres\nBasis:「All length6363Kilometres」「All the drains are long.5464Kilometres」"
        assertFalse(Grounding.check("", invented, screens).found == true)
    }

    // Uncorrect conversion of units、The algorithms don't count.
    @Test fun computationRejectsWrongUnits() {
        val metres = "Longer than Yellow River. 933 Kilometres:6397 Kilometres − 5464 Rice = 933 Kilometres\nBasis:「Long dry current.6397Kilometres」「The Yellow River is about to grow.5464Kilometres」"
        assertFalse(Grounding.check("", metres, listOf("Yangtze! Long dry current.6397Kilometres", "Yellow River 5464 Rice")).found == true)
        val mixed = "Bad 933 Dollar:6397 Kilometres − 5464 Kilometres = 933 Dollar\nBasis:「Long dry current.6397Kilometres」「The Yellow River is about to grow.5464Kilometres」"
        assertFalse(Grounding.check("", mixed, rivers).found == true)
        // The same conversions as always.:1 Kilometres = 1000 Rice
        val ok = "Bad 5 Rice:6 Kilometres − 5995 Rice = 5 Rice\nBasis:「Full 6 Kilometres」「Already gone. 5995 Rice」"
        assertTrue(Grounding.check("", ok, listOf("Full 6 Kilometres", "Already gone. 5995 Rice")).found == true)
    }
}
