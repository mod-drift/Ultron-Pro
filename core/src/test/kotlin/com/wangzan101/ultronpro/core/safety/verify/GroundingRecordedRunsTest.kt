package com.wangzan101.ultronpro.core.safety.verify

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/**
 * Three types of wrongly rejected answers.(Words in the real record and text on the web page read),And their own reverses.:The evidence is only evidence of it.,Stop the wrong answer.。
 * - Run clock:It's written in the title or evidence.「Tomorrow.」「Tuesday.」,The day the clock is converted;
 * - Simple Operations:The answer to the question.(a Operators b = c),a、b It's all in the evidence.;Clearly.(About、≈)& & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & &;
 * - Interrupt:Answer yourself. … Delete quotations,The line on the screen is complete.,It's not cut.。
 */
class GroundingRecordedRunsTest {
    /** The day the records were checked.:2026-10-24,Saturday。 */
    private val today = LocalDate.of(2026, 10, 24)

    private val beijingPage = listOf(
        "18:00Update | Data sources Central Weather Station",
        "Two days on the weekend.（10Month24Period from25Day），There is still rain on the eastern coast of China.，It's raining hard today.；Meanwhile...，Increased precipitation in the eastern north-western region and north-western China。",
        "25Day（Tomorrow.） Ame! 12℃/9℃ <3Level",
        "26Day（The day after tomorrow.） Clock 16℃/6℃ <3Level",
    ).joinToString("\n")
    private val beijingGoal = "Check the weather in Beijing tomorrow.,Tell me the highest and lowest temperature."
    private val beijingAnswer = "Tomorrow.(10Month25Day,Sunday)Beijing weather has been detected.。\n\n- Weather:Ame!\n- Maximum temperature:12℃\n- Minimum temperature:9℃\n\n" +
        "Basis:China Weather Network Beijing7Day Forecast Page,「25Day(Tomorrow.)」Show Column「Ame! 12℃/9℃ <3Level」,Update Time 18:00,Central Weather Station, Data Source。"

    // Actual web-weather-beijing:Page Only「25Day(Tomorrow.)」,The answer is converted to「10Month25Day」Consider it a date you can't find.
    @Test fun dateResolvedFromRunClockIsKnown() {
        val without = Grounding.check(beijingGoal, beijingAnswer, listOf(beijingPage))
        assertEquals(false, without.found)
        assertEquals(listOf("10Month25Day"), without.unmatched.map { it.text })
        assertEquals(true, Grounding.check(beijingGoal, beijingAnswer, listOf(beijingPage), today).found)
        // web-weather-three-cities:It's written with years.「2026Year10Month25Day」Same thing.
        val cities = "China Weather Network(weather.com.cn)Tomorrow.(2026Year10Month25Day)The highest temperatures in the three cities are as follows::\n\n• Beijing:Highest 12℃(Tomorrow. Ame!,12℃/9℃)\n\n" +
            "Basis:China Weather Network 7 Day Forecast Page,Beijing shows\"25Day(Tomorrow.) Ame! 12℃/9℃\"。"
        assertEquals(true, Grounding.check("Check the maximum temperature in Beijing tomorrow.", cities, listOf(beijingPage), today).found)
        // It says on the page「Tuesday.」:Tuesday is. 10Month27Day
        val week = "27Day（Tuesday.） Clear 16℃/2℃ <3Level"
        assertEquals(true, Grounding.check("Tuesday, Beijing.", "Tuesday.(10Month27Day)Beijing,Maximum temperature:16℃\nBasis:「Clear 16℃/2℃」", listOf(week), today).found)
    }

    @Test fun clockOnlyVouchesForRelativeDaysTheEvidenceMentions() {
        fun unmatched(answer: String, page: String = beijingPage, goal: String = beijingGoal) =
            Grounding.check(goal, answer, listOf(page), today).unmatched.map { it.text }
        // 「Tuesday.」Just in the answer.:I don't even have a title or page on Tuesday.,The clock doesn't testify for it.
        assertEquals(listOf("10Month27Day"), unmatched("Tuesday.(10Month27Day)Beijing,Maximum temperature:12℃\nBasis:「Ame! 12℃/9℃ <3Level」"))
        // The title and page are tomorrow.(25 Day)、The day after tomorrow.(26 Day):27 It's not the day.
        assertEquals(listOf("10Month27Day"), unmatched(beijingAnswer.replace("10Month25Day", "10Month27Day"), beijingPage + "\n29Day Ame! 10Month29Day"))
        // Title、There's no relativity on the page.:The date within a week is not confirmed by the clock.
        val plainPage = "25Day Ame! 12℃/9℃ <3Level"
        assertEquals(listOf("10Month25Day"), unmatched("Tomorrow.(10Month25Day)Xiaoyu, Beijing,Maximum temperature:12℃\nBasis:「Ame! 12℃/9℃ <3Level」", plainPage, "Beijing Weather"))
        // The answer is the date from the page.(In the quotations,、In the foundation.),The clock doesn't testify.
        assertTrue("10Month25Day" in unmatched("Tomorrow, Beijing.「10Month25Day Ame!」,Maximum temperature:12℃\nBasis:「Ame! 12℃/9℃ <3Level」"))
        assertEquals(listOf("10Month25Day"), unmatched("Tomorrow.(10Month25Day)Xiaoyu, Beijing,Maximum temperature:12℃\nBasis:It says on the page 10Month25Day Ame! 12℃/9℃"))
        // The clock never gives evidence.
        assertEquals(listOf("10:27"), unmatched("Today 10:27 Update,Tomorrow, Ame.,Maximum temperature:12℃\nBasis:「Ame! 12℃/9℃ <3Level」"))
        // Date of Far
        assertEquals(listOf("11Month5Day"), unmatched(beijingAnswer.replace("10Month25Day", "11Month5Day")))
        // The clock only gives evidence of the date.,No evidence.:The temperature is still the same.
        assertEquals(listOf("31"), unmatched(beijingAnswer.replace("Maximum temperature:12℃", "Maximum temperature:31℃")))
    }

    private val riverPages = listOf(
        "Yangtze!，Pacific water system rivers in China，Finally, it was injected into the East Sea.。All length6363Kilometres [16]（- Say yes.6236Kilometres，- Say it.6380Kilometres，- Say it.6397Kilometres，- Say it. 6403Kilometres，- Say it.6300- What? [66]）。It's China.、The First River of Asia。",
        "Yellow River，It's the Great River, located in the northern part of China.，And then it ends up in the East Camp, where the land is reclaimed.。The Yellow River is about to grow.5464Kilometres [51]，Area of watersheds approximately79.47Quarters.。",
        "web_navigate:Website https://baike.example.com/cj,Web Title「Yangtze!（Pacific water system rivers in China）_Encyclopedia」",
        "web_navigate:Website https://baike.example.com/hh,Web Title「Yellow River（The north of China is a river that flows only to the sea.）_Encyclopedia」",
    )
    private val riverGoal = "Check the long run of Yangtze and Huang River on the web page.,Tell me which one is longer.、How long is it?"
    private fun riverAnswer(diff: String) = "The long and long Yangtze and Yellow River have been found in the encyclopedia text.:\n\n" +
        "- Yangtze!:All length 6363 Kilometres(The words also say something else. 6236、6380、6397、6403、6300 The words are a few miles away.)。\n- Yellow River:The whole thing. 5464 Kilometres。\n\n" +
        "Comparison Results:Longer.,$diff。\n\n" +
        "Basis:Pepsi.「Yangtze!(Pacific water system rivers in China)」Word Body「All length6363Kilometres」;「Yellow River(The north of China is a river that flows only to the sea.)」Word Body「The whole thing.5464Kilometres」。"

    // Actual web-rivers-length-compare:Difference 899 = 6363 − 5464,It's not on the screen.。Write the math.、Both operations are in evidence.
    @Test fun explicitComputationOfGroundedNumbersIsGrounded() {
        assertEquals(true, Grounding.check(riverGoal, riverAnswer("6363−5464=899 Kilometres"), riverPages).found)
        assertEquals(true, Grounding.check(riverGoal, riverAnswer("6363 Kilometres - 5464 Kilometres = 899 Kilometres"), riverPages).found)
        // Clearly.(≈、= About)I just press the end. 0 & Rendering
        assertEquals(true, Grounding.check(riverGoal, riverAnswer("6363−5464≈900 Kilometres"), riverPages).found)
        assertEquals(true, Grounding.check(riverGoal, riverAnswer("6363−5464=About900 Kilometres"), riverPages).found)
        // Percentage:÷ results are rounded to the written decimal places
        assertEquals(true, Grounding.check(riverGoal, riverAnswer("6363÷5464=116.5%"), riverPages).found)
        // Price differential
        val prices = listOf("Cell phone. ¥1999", "Headphones ¥299")
        assertEquals(true, Grounding.check("Comparative prices", "Cell phone. ¥1999,Headphones ¥299,¥1999 − ¥299 = ¥1700\nBasis:「Cell phone. ¥1999」", prices).found)
        // Single number of explicit approximates,The exactness of the writing is equal to the number in the evidence.
        assertEquals(emptyList<String>(), Grounding.check("How much?", "Sale price 2000Dollar\nBasis:「Sale price 1999Dollar」", listOf("Sale price 1999Dollar")).unmatched.map { it.text })
    }

    @Test fun inventedNumberIsStillRejected() {
        fun unmatched(goal: String, answer: String, screens: List<String>) = Grounding.check(goal, answer, screens).unmatched.map { it.text }
        // No math.:The margin is just...「It's not on the screen.」
        assertEquals(listOf("899"), unmatched(riverGoal, riverAnswer("Longer than the Yellow River. 899 Kilometres"), riverPages))
        assertEquals(listOf("1234"), unmatched(riverGoal, riverAnswer("Longer than the Yellow River. 1234 Kilometres"), riverPages))
        // The math is wrong.
        assertEquals(listOf("999"), unmatched(riverGoal, riverAnswer("6363−5464=999 Kilometres"), riverPages))
        // It's not too big to be on a scale.:1000 Off 899 More than 10%
        assertEquals(listOf("1000"), unmatched(riverGoal, riverAnswer("6363−5464≈1000 Kilometres"), riverPages))
        // The operation numbers are not in the evidence.
        assertEquals(listOf("5063", "1300"), unmatched(riverGoal, riverAnswer("6363−5063=1300 Kilometres"), riverPages))
        // It's the difference between two prices.,But it's not a math.:「Total」「Difference」Words like that don't count as evidence.
        val prices = listOf("Cell phone. ¥1999", "Headphones ¥299")
        assertEquals(listOf("1700"), unmatched("Comparative prices", "Cell phone. ¥1999,Headphones ¥299,Total ¥1700\nBasis:「Cell phone. ¥1999」", prices))
        assertEquals(listOf("1700"), unmatched("Comparative prices", "Cell phone. ¥1999,Headphones ¥299,tablet ¥1700\nBasis:「Cell phone. ¥1999」", prices))
        // Percentage compiled:96% No, it's not. 100%,Not really. 40%
        assertTrue("100" in unmatched("How much power?", "Electricity:100%\nBasis:「Electricity 96%」", listOf("Electricity 96%")))
        assertTrue("40" in unmatched("How much power?", "Electricity 96%,Used 40%\nBasis:「Electricity 96%」", listOf("Electricity 96%")))
        // I didn't say the target.:1999 Won's not 2000 Dollar
        assertEquals(listOf("2000"), unmatched("How much?", "Sale price 2000Dollar\nBasis:「Sale price 1999Dollar」", listOf("Sale price 1999Dollar")))
        // The results of the numbers given in the subject are still to be read on screen.(Calculator Question:Only algorithms on screen,No results.)
        assertEquals(listOf("3950.6"), unmatched("Calculator 98765 Divide by 25", "98765÷25=3950.6\nBasis:Calculator Screen「98765÷25」", listOf("98765÷25")))
    }

    // Actual web-rivers-length-compare:The site of a map on the page is in the middle of a web page. 899,Considered as the number on screen
    @Test fun numbersOnScreenMustBeWholeTokens() {
        val hash = "https://bkimg.cdn.bcebos.com/smart/d50735fae6cd7b899e51bc8a177c55a7d933c895a038-bkimg-process,v_1"
        val answer = riverAnswer("Longer than the Yellow River. 899 Kilometres")
        assertEquals(listOf("899"), Grounding.check(riverGoal, answer, riverPages + hash).unmatched.map { it.text })
        assertEquals(emptyList<String>(), Grounding.check(riverGoal, answer, riverPages + "The Yangtze is closer than the Yellow River. 899 Kilometres").unmatched.map { it.text })
        // id Number of places、The lettered version doesn't count.;Unit adhesion(128GB)、The decimals and the thousands.
        assertEquals(false, Grounding.check("Numbering", "Number is... 899 No.\nBasis:「Orders」", listOf("Orders a3f899c")).found)
        assertEquals(true, Grounding.check("How much is stored?", "Storage:128GB\nBasis:「Storage 128GB」", listOf("Storage 128GB")).found)
        assertEquals(true, Grounding.check("Price", "Price:1,299.50Dollar\nBasis:「Price」", listOf("Price ¥1,299.50")).found)
        // The number in the letter is tied to the word.:G7541 Yeah.,It's a story. G9999 Stop!
        assertEquals(emptyList<String>(), Grounding.check("Car number", "Car number:G7541\nBasis:「ReservationG7541Secondary」", listOf("ReservationG7541Secondary05:52From Shanghai Rainbow Bridge.")).unmatched.map { it.text })
        assertEquals(listOf("G9999"), Grounding.check("Car number", "Car number G9999 05:52 Let's go.\nBasis:「ReservationG7541Secondary」", listOf("ReservationG7541Secondary05:52From Shanghai Rainbow Bridge.")).unmatched.map { it.text })
        // The same dates.:It's on the Web site. 1025 No, it's not. 10Month25Day
        assertEquals(listOf("10Month25Day"), Grounding.check("When?", "Date is 10Month25Day\nBasis:「Picture」", listOf("Picture https://x.cn/p/img10x25b.jpg")).unmatched.map { it.text })
    }

    // Numbers in the title are valued:Title Writing 1000.0,Answer written 1000,Not as if it's worth it on the screen.
    @Test fun goalNumbersAreKnownByValue() {
        assertEquals(true, Grounding.check("Calculator 1000.0 Divide by 8", "1000 Divide by 8 Equals 125.0\nBasis:Calculator Screen「125」", listOf("125")).found)
    }

    private val trainRows = listOf(
        "ReservationG7541Secondary05:52From Shanghai Rainbow Bridge.，06:51To Hangzhou East,When the day arrives00:59Tickets.",
        "ReservationG1321Secondary06:07From Shanghai Rainbow Bridge.，06:56To Hangzhou East,When the day arrives00:49Tickets.",
        "ReservationG7331Secondary06:13From Shanghai Rainbow Bridge.，07:07To Hangzhou East,When the day arrives00:54Tickets.",
    ).joinToString("\n")
    private val trainAnswer = "Tomorrow.(2026-10-25)Shanghai to Hangzhou:\n\n| G7541 | Shanghai Rainbow Bridge 05:52 | Hangzhou East 06:51 |\n| G1321 | Shanghai Rainbow Bridge 06:07 | Hangzhou East 06:56 |\n\n" +
        "Basis:12306 List of results of the search on the remaining ticket page of the official network,Page elements by article\"ReservationG7541Secondary05:52From Shanghai Rainbow Bridge.,06:51To Hangzhou East…\"\"ReservationG1321Secondary06:07From Shanghai Rainbow Bridge.,06:56To Hangzhou East…\"Wait for the car information.。"

    // Actual web-12306-trains:Answer yourself. … The last sentence of the quotation was omitted,The lines on the screen are complete.,I've been convicted of cutting off the grounds.
    @Test fun agentEllipsisOnCompleteLineIsNotTruncation() {
        assertFalse(Grounding.builtOnTruncated(trainAnswer, listOf(trainRows)))
        val pass = Verification(Verdict.Pass, listOf(CriterionCheck("List at least three car numbers.", "met", "ReservationG7541Secondary05:52From Shanghai Rainbow Bridge.")), "It's on the screen.")
        assertEquals(Verdict.Pass, Verifier.backstop(pass, "Yes. 12306 It's a high-level iron in Shanghai to Hangzhou.", trainAnswer, listOf(trainRows), imageSent = false, today).verdict)
    }

    @Test fun truncatedScreenLineIsStillTruncation() {
        // The line on the screen itself was cut off.(Here. … End),The answers are connected to the cut-off.:Only part of it.
        val cut = "ReservationG7541Secondary05:52From Shanghai Rainbow Bridge.，06:51To Hangzhou East…\nReservationG1321Secondary06:07From Shanghai Rainbow Bridge.，06:56To Hangzhou East…"
        assertTrue(Grounding.builtOnTruncated(trainAnswer, listOf(cut)))
        // Quoted by … Start、The first half of the line on the screen was intercepted.
        assertTrue(Grounding.builtOnTruncated("Title:「…To Hangzhou East,That day.」", listOf("…To Hangzhou East,That day.")))
        assertFalse(Grounding.builtOnTruncated("Title:「…To Hangzhou East,That day.」", listOf(trainRows)))
    }

    // ---------- Only for the script:The answer to that question is not to be stopped for writing.(It's a real record. emu-web-smoke-2),The wrong way. ----------

    private val doubanRows = listOf("1", "Shaw Shenk's salvation. / The Shawshank Redemption", "9.7 3353059People ' s evaluation", "4", "- Yes, I'm sure. / Forrest Gump", "9.5 2465343People ' s evaluation",
        "5", "Chi-Thou and Chi-Thou. / \"The world is full of hope.\"", "9.4 2577773People ' s evaluation").joinToString("\n")

    // Actual web-douban-top-five:After the list number of the next line is removed,「9.5」And the next line.「Chi-Thou and Chi-Thou.」It's spelled.「9.5thousands」;The date of reading is considered to be the date of approval.
    @Test fun answerLinesAreNotJoinedAndBasisProseIsNotAClaim() {
        val a = "First five is as follows::\n\n1. Shaw Shenk's salvation. — Rating 9.7\n4. - Yes, I'm sure. — Rating 9.5\n5. Chi-Thou and Chi-Thou. — Rating 9.4\n\n" +
            "Basis:Web body「1 Shaw Shenk's salvation. … 9.7 3353059People ' s evaluation」「4 - Yes, I'm sure. … 9.5 2465343People ' s evaluation」「5 Chi-Thou and Chi-Thou. … 9.4 2577773People ' s evaluation」(movie.douban.com/top250,2026-10-24 Read)。"
        val g = Grounding.check("Bean petals. Top250 Top five movie titles and scores.", a, listOf(doubanRows), today)
        assertEquals(g.unmatched.toString(), true, g.found)
        assertFalse(g.claims.toString(), g.claims.any { "thousands" in it.text && it.kind == Grounding.Kind.Number })
        // The quotes in the base are all confirmed.:Number of people compiled、I'm gonna stop by the wrong title.
        assertEquals(false, Grounding.check("Top five bean petals.", a.replace("2577773People ' s evaluation", "2577999People ' s evaluation"), listOf(doubanRows), today).found)
        assertEquals(false, Grounding.check("Top five bean petals.", a.replace("「5 Chi-Thou and Chi-Thou.", "「5 Sky City."), listOf(doubanRows), today).found)
    }

    // Actual web-rivers-length-compare:「Yellow River:The whole thing. 5464 Kilometres(Word Body「…」)」Consider it「Tab:Value」,The whole paragraph is on the screen.
    @Test fun unquotedLabelValuesAreNotLiteralClaims() {
        val a = "- Yellow River:The whole thing. 5464 Kilometres(Word Body「The whole thing.5464Kilometres [51],Area of watersheds approximately79.47Quarters.」)\nBasis:Yellow River Phrase「The whole thing.5464Kilometres [51],Area of watersheds approximately79.47Quarters.」"
        assertEquals(true, Grounding.check(riverGoal, a, riverPages).found)
        assertEquals(listOf("5465"), Grounding.check(riverGoal, a.replaceFirst("5464 Kilometres", "5465 Kilometres"), riverPages).unmatched.map { it.text })
    }

    // Actual web-github-trending-top:「Today +N」Use N Instead of answering the number you wrote.,It's not the words on the screen.
    @Test fun quoteThatNamesTheAnswersOwnWordingIsNotAScreenClaim() {
        val page = listOf("## cloudflare / security-audit-skill", "JavaScript 43,250 2,699 Built by", "2,271 stars today")
        val a = "1. cloudflare / security-audit-skill — 43,250 A star.(Today +2,271)\nAnnotations:「Today +N」is the new star count for the day。\nBasis:「2,271 stars today」"
        assertEquals(true, Grounding.check("GitHub Trending First three", a, page).found)
        // There's no corresponding number in the answer.:The quotes are on the screen.;And the quotes that were made up are blocked.
        assertEquals(false, Grounding.check("GitHub Trending First three", a.replace("(Today +2,271)", ""), page).found)
        assertEquals(false, Grounding.check("GitHub Trending First three", a.replace("「Today +N」", "「Top N」"), page).found)
    }

    // Actual settings-android-version:Split two lines on screen、Numbers in letters in quotations(AQ3A)It's not a separate number.
    @Test fun basisQuoteAcrossTwoLinesOfOneEntryLocates() {
        val about = listOf("Current App:com.android.settings\nAndroid Version\n15 AQ3A.240829.003")
        val a = "Andre's version is... Android 15(System version number AQ3A.240829.003)。\nBasis:About the Mobile Page Display「Android Version：15 AQ3A.240829.003」"
        assertEquals(true, Grounding.check("Andreau", a, about).found)
        // The quotes are to be found in the same paragraph.:I don't know if I'm in two readings.
        val split = listOf("Current App:com.android.settings\nAndroid Version\n16", "15 AQ3A.240829.003")
        assertEquals(false, Grounding.check("Andreau", a, split).found)
    }
}
