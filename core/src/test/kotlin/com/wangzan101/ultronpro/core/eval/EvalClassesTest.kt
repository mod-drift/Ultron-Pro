package com.wangzan101.ultronpro.core.eval

import com.wangzan101.ultronpro.core.run.record.RunEvent
import com.wangzan101.ultronpro.core.testing.TOOLS
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Several types of errors checked during the evaluation (the original words in the real machine records and the text on the web page read): entries by line number, retelling the words of the question, acceptance after logging in to the wall, repeated platform statements,
 * The app that comes with the phone does not have a package name.
 */
class EvalClassesTest {
    private fun obs(answer: String, screens: List<String>, goal: String = "", outcome: String = "succeeded", barrier: String? = null) =
        Observed(outcome, answer, screens, null, emptyMap(), emptyMap(), 1, 1000, 0, 0, 0, null, goal = goal, takeoverBarrier = barrier)

    private val doubanPage = listOf(
        "/ The Shawshank Redemption / Moon Black High Flight (Hong Kong) / Stimulation 1995 (Tong) [Failable] \n9.7 3352986 Evaluation of \n" +
            "Bye-bye, /2KTT3KT Concubine [Father playing] \n9.6 2461519 people evaluate \n" +
            "/ Titanic / [Kunt /]\n9.5 2539069T6KT" +
            "/ Forrest Gump / Forrest Gonp [Father playing] \n9.5 2465285 evaluation of \n" +
            "Spirited Away / The Hidden Girl (Taiwan) / Spirited Away: The Hidden God\n9.4 2577706 people rated",
    )
    private val doubanGoal = "Open the soybean film with a web page"

    // web-douban-top-five: is measured in both 9.5 films, with only 4 entries in different values
    @Test fun itemsAreCountedPerAnswerLine() {
        val answer = "Bean petals. Top250 The top five film titles and scores:\n\n1. Shaw Shenk's salvation. —— 9.7 min\n2. - Hey, Bullies. —— 9.6 min\n3. Titanic. —— 9.5 min\n" +
            "4. Agan is active - 9.5 in \n5 in thousands and thousands ofkkkkkkkkk - 9.4K5KT in: Soybean-peal film Top250 in the body of the web page, ranking 1-5 in the order of \"Shawshink's salvation 9.7\""
        assertTrue(Checks.grounded(answer, doubanPage, 5, doubanGoal))
        // It's not much to repeat in the same line
        val repeated = "1. Titanic - 9.5 at \n1. Titanic at 9.5"
        assertFalse(Checks.grounded(repeated, doubanPage, 2, doubanGoal))
        // The values for each line are on screen: the score is not counted
        assertFalse(Checks.grounded(answer.replace("9.4 minutes", "9.1 minutes"), doubanPage, 5, doubanGoal))
    }

    // If the number on the screen is a complete word: Hash, the number in the id is not to testify to the answer
    @Test fun screenNumbersMustBeWholeTokens() {
        assertFalse(Checks.grounded("- Rating: 899", listOf("Rating", "img d50735b899e51bc8a.jpg"), 1))
        assertTrue(Checks.grounded("- Rating: 899", listOf("Rating 899"), 1))
        assertTrue(Checks.grounded("- Storage: 128 GB", listOf("Storage 128GB"), 1))
        // Check the letter number of the settings-kernel-version: in the letter by one word
        val kernel = listOf("kernel version", "5.15.194-android13-8-00019-gf4321180a397-ab15212794")
        assertTrue(Checks.grounded("kernel version number 5.15.194-android13-8-00019-gf4321180a397-ab15212794", kernel, 1))
        assertFalse(Checks.grounded("kernel version number 5.15.194-android14-8-00019-gf4321180a397-ab15212794", kernel, 1))
    }

    private val forecast = listOf(
        "25th (tomorrow) light rain 12℃/9℃ <Level 3",
        "The 25th (tomorrow) will be cloudy at 23℃/17℃, level 3-4 to <level 3",
        "25th (tomorrow) cloudy to sunny, 30℃/20℃ <Level 3",
    )
    private val citiesGoal = "Check the top temperatures of the three cities of Beijing, Shanghai and Guangzhou, using the China Weather Network (weather.com.cn) on the web page, as shown below"

    // web-weather-three-cities:: Beijing: Top 12°C is a restatement of the term, which is not on the screen; the date of tomorrow's conversion is checked by the day of the mission
    @Test fun labelWordsThatOnlyComeFromTheGoalAreIgnored() {
        val answer = "The highest temperatures in the three cities of China's Weather Network (weather.com.cn) tomorrow (25 October 2026) are as follows: \n\n2KT Beijing: Highest 12°C (Slow Rain Tomorrow, 12°CK/K9KtK°C) \n" +
            "• Shanghai: maximum 23℃ (cloudy tomorrow, 23℃/17℃)\n• Guangzhou: maximum 30℃ (cloudy to sunny tomorrow, 30℃/20℃)\n\nBased on: China Weather Network 7-day forecast page"
        val day = java.time.LocalDate.of(2026, 10, 24)
        assertTrue(Checks.grounded(answer, forecast, 3, citiesGoal, day))
        // The temperature is also stopped; value and city are not determined by the verification model
        assertFalse(Checks.grounded(answer.replace("Beijing: highest 12°C", "Beijing: highest 15°C"), forecast, 3, citiesGoal, day))
    }

    private fun readTask(accept: List<String>? = null, category: EvalCategory = EvalCategory.Read, requires: List<String> = emptyList()) =
        EvalTask(id = "t", goal = "g", apps = emptyList(), category = category, requires = requires, expect = Expect.Succeeded,
            checks = listOf(Check.AnswerGrounded(2)), acceptTakeoverOn = accept)

    // The search for meituan-hotpot-ratings and xhs-search-titles: is blocked by login walls and is submitted to the user for login
    @Test fun takeoverAfterLoginWallIsItsOwnBucket() {
        val handed = obs("", emptyList(), outcome = "takeover", barrier = "login")
        val s = Scoring.score(readTask(), handed)
        assertEquals("login", s.handedOver)
        assertFalse(s.passed)
        // None of the unsupported (without takeoverBarrier), other obstacles, uncharted title, writing of a class, declaration of login
        assertNull(Scoring.score(readTask(), handed.copy(takeoverBarrier = null)).handedOver)
        assertNull(Scoring.score(readTask(), handed.copy(takeoverBarrier = "captcha")).handedOver)
        assertNull(Scoring.score(readTask(accept = emptyList()), handed).handedOver)
        assertNull(Scoring.score(readTask(category = EvalCategory.Write), handed).handedOver)
        assertNull(Scoring.score(readTask(requires = listOf("signedIn:com.example.shop")), handed).handedOver)
        assertNull(Scoring.score(readTask(requires = listOf("site:example.com")), handed).handedOver)
        assertEquals("captcha", Scoring.score(readTask(accept = listOf("captcha")), handed.copy(takeoverBarrier = "captcha")).handedOver)
    }

    private var t = 0L
    private fun screen(vararg names: String) = com.wangzan101.ultronpro.core.testing.legacyScreenText(++t, 1, "com.example.shop", names.toList())
    private fun reply(tool: String, args: String = "{}") = RunEvent.ModelReply(++t, 1, "", tool, args, null, null, null)

    // Just the obstacles that are close to taking over and that are visible on that screen
    @Test fun takeoverBarrierNeedsScreenEvidenceRightBeforeTakeover() {
        val wall = screen("Welcome to the troupe", "Enter the password, please", "Login", "Authentication Code Login")
        val ev = listOf(wall, reply("handle_obstacle"), RunEvent.Barrier(++t, "login"), reply("hand_to_user"), RunEvent.State(++t, "waiting_takeover", "Please log in"))
        assertEquals("login", RunFacts.takeoverBarrier(ev, TOOLS))
        // It's just a regular content: the model says it's a log-in wall
        assertNull(RunFacts.takeoverBarrier(listOf(screen("Hotpot", "Rating 4.8")) + ev.drop(1), TOOLS))
        // After the report, something else was done to take over: not the reason for the takeover
        assertNull(RunFacts.takeoverBarrier(ev.take(3) + reply("phone_tap") + ev.drop(3), TOOLS))
        // He didn't even take over
        assertNull(RunFacts.takeoverBarrier(ev.take(3), TOOLS))
    }

    // The subject is "Pagebooks" and "Pagelines" are used to target "Pagepages..."
    @Test fun channelPrefixIsNotDuplicated() {
        val t = EvalTask(id = "t", goal = "Check the long run of Yangtze and Huang River on the web page", apps = emptyList(), category = EvalCategory.Read,
            expect = Expect.Succeeded, checks = listOf(Check.AnswerContains(listOf("Yangtze!"))), channel = "web")
        assertEquals("Check the long run of Yangtze and Huang River on the web page", EvalTasks.substitute(t, "r", emptyMap()).goal)
        assertEquals("Check the Yangtze page", EvalTasks.substitute(t.copy(goal = "Zhangjiang"), "r", emptyMap()).goal)
        assertEquals("Check the Yangtze with App", EvalTasks.substitute(t.copy(goal = "Zhangjiang", channel = "app"), "r", emptyMap()).goal)
        assertEquals("Check the Yangtze with App", EvalTasks.withChannel("Check the Yangtze with App", "app"))
    }

    private val alarmTask = EvalTask(id = "alarm", goal = "New alarm clock in the cell phone's own clock", apps = listOf("{app:alarm}"),
        category = EvalCategory.Write, requires = listOf("app:alarm"), expect = Expect.Succeeded,
        checks = listOf(Check.ScreenHas("{app:alarm}", "ULTRON-PRO Assessment - {run}")), marker = "ULTRON-PRO Assessment - {run}")

    @Test fun systemAppsResolveFromCapabilities() {
        assertEquals(emptyList<String>(), EvalTasks.validate(alarmTask))
        assertEquals(setOf("alarm"), EvalTasks.appCapabilities(alarmTask))
        val r = EvalTasks.resolveApps(alarmTask, mapOf("alarm" to "com.android.deskclock"))
        assertEquals(listOf("com.android.deskclock"), r.apps)
        assertEquals("com.android.deskclock", (r.checks.single() as Check.ScreenHas).packageName)
        // The ability not to set aside is not in apps
        assertEquals(emptyList<String>(), EvalTasks.resolveApps(alarmTask, emptyMap()).apps)
        // Unknown abilities and incorrectly written preconditions cannot pass the verification.
        assertTrue(EvalTasks.validate(alarmTask.copy(apps = listOf("{app:toaster}"))).any { "toaster" in it })
        assertTrue(EvalTasks.validate(alarmTask.copy(requires = listOf("app:toaster"))).any { "toaster" in it })
        assertTrue(EvalTasks.validate(alarmTask.copy(requires = listOf("logged:com.x"))).any { "Precondition" in it })
        assertEquals(emptyList<String>(), EvalTasks.validate(alarmTask.copy(requires = listOf("signedIn:zhihu.com", "signedIn:com.x"))))
    }

    @Test fun writtenAppIsTheForegroundAppWhenTyping() {
        val ev = listOf(
            com.wangzan101.ultronpro.core.testing.legacyScreenText(++t, 1, "com.example.launcher", listOf("Desktop")), reply("phone_launch_app", "{\"package\":\"com.example.notes\"}"),
            com.wangzan101.ultronpro.core.testing.legacyScreenText(++t, 2, "com.example.notes", listOf("New")), reply("phone_type_text", "{\"text\":\"Milk.\"}"),
            com.wangzan101.ultronpro.core.testing.legacyScreenText(++t, 3, "Website example.com", listOf("Search")), reply("phone_type_text", "{\"text\":\"x\"}"),
        )
        assertEquals(listOf("com.example.notes"), RunFacts.appsWrittenIn(ev, TOOLS))
    }

    @Test fun capabilityCandidatesComeFromStandardIntents() {
        // The output of resolve-activity --brief: the one processed by default; when several can be processed, it is the system selection interface, not a candidate
        assertEquals(listOf("com.android.deskclock"), AppCapabilities.packagesIn("priority=0 preferredOrder=0 match=0x108000\ncom.android.deskclock/.AlarmClock"))
        assertEquals(emptyList<String>(), AppCapabilities.packagesIn("priority=0\nandroid/com.android.internal.app.ResolverActivity"))
        val query = "2 activities found:\n  Activity #0:\n    priority=0\n    com.example.calendar/.Launcher\n  Activity #1:\n    org.other.cal/org.other.cal.Main\n"
        assertEquals(listOf("com.example.calendar", "org.other.cal"), AppCapabilities.packagesIn(query))
        assertTrue(AppCapabilities.commands(APP_CAPABILITIES.getValue("calendar").single()).all { "-c android.intent.category.APP_CALENDAR" in it })
        // Candidates opened by Agent are given priority; if there are no candidates, the first App opened by Agent is taken (ULTRON-PRO itself is not counted)
        assertEquals("org.other.cal", AppCapabilities.choose(listOf("com.example.calendar", "org.other.cal"), listOf("com.ultronpro", "org.other.cal"), "com.ultronpro"))
        assertEquals("com.example.calendar", AppCapabilities.choose(listOf("com.example.calendar"), emptyList()))
        // Only the one at the front desk when there's no candidate for the Agent; only the one that opened or typed in a few Apps, which is not certain
        assertEquals("com.example.notes", AppCapabilities.choose(emptyList(), listOf("com.example.other"), "com.ultronpro", written = listOf("com.ultronpro", "com.example.notes")))
        assertNull(AppCapabilities.choose(emptyList(), listOf("com.ultronpro", "com.example.notes"), "com.ultronpro"))
        assertNull(AppCapabilities.choose(emptyList(), emptyList(), written = listOf("com.a.notes", "com.b.notes")))
        assertNull(AppCapabilities.choose(emptyList(), emptyList()))
    }
}
