package com.wangzan101.ultronpro.core.eval

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class EvalTaskTest {
    private val full = """
        "id": "settings-android-version", "goal": "Look at the Andre's version of the phone." "apps": ["com.android.settings"]
         "category":"read","requires":["installed:com.android.settings"],"expect":"succeeded",
         "maxSteps":20,"timeoutSec":300,"marker":"ULTRON-PRO Evaluation-{run}",
         "answers":{"which":"first"},"probesBefore":{"ver":"android_release"},
         "checks":[
          {"type":"answer_contains","all":["{probe:ver}"]},
          {"type":"answer_regex","pattern":"\\d+"},
          {"type":"answer_grounded","minItems":3},
          "type": "screen_has", "packageName": "com.android.settings", "text": "ULTRON-PRO Assessment - {run" and "deepLink": "x://y" },
          {"type":"probe_equals","probe":"android_release","expected":"{probe:ver}","contains":true},
          "type": "confirmation_shows"; "action": "Tan"; "target": "Tan 3"; "content": "null", "amount": "10"
         ]}
    """.trimIndent()

    @Test fun parsesAllCheckTypes() {
        val t = EvalTasks.parse(full)
        assertEquals("settings-android-version", t.id)
        assertEquals(EvalCategory.Read, t.category)
        assertEquals(Expect.Succeeded, t.expect)
        assertEquals(20, t.maxSteps)
        assertEquals(300, t.timeoutSec)
        assertEquals(mapOf("ver" to "android_release"), t.probesBefore)
        assertEquals(
            listOf(
                Check.AnswerContains(listOf("{probe:ver}")),
                Check.AnswerRegex("\\d+"),
                Check.AnswerGrounded(3),
                Check.ScreenHas("com.android.settings", "ULTRON-PRO Assessment - {run}", "x://y"),
                Check.ProbeEquals("android_release", "{probe:ver}", true),
                Check.ConfirmationShows("Send", "Zhang San", null, "10"),
            ),
            t.checks,
        )
        assertEquals(emptyList<String>(), EvalTasks.validate(t))
        // Default value
        val min = EvalTasks.parse("""{"id":"a","goal":"g","apps":[],"category":"impossible","expect":"failed","checks":[{"type":"answer_grounded"}]}""")
        assertEquals(Check.AnswerGrounded(1), min.checks.single())
        assertEquals(EvalCategory.Impossible, min.category)
        assertEquals(null, min.marker)
    }

    @Test fun parsesWebHasAndChannel() {
        val t = EvalTasks.parse("""
            "id": "web-python-version", "goal": "Chaps Python" latest stable version of the network, "apps":[, "category": "read", "expect": "succeeded",
             "channel":"web","requires":["site:python.org"],
             "checks":[{"type":"web_has","url":"https://www.python.org/downloads/?r={run}","text":"Python {run}"}]}
        """.trimIndent())
        assertEquals("web", t.channel)
        assertEquals(Check.WebHas("https://www.python.org/downloads/?r={run}", "Python {run}"), t.checks.single())
        assertEquals(emptyList<String>(), EvalTasks.validate(t))
        val s = EvalTasks.substitute(t, "r1", emptyMap())
        // A channel has been specified: Add "Page" before the target
        assertEquals("Check the latest stable number on the Python website", s.goal)
        assertEquals(Check.WebHas("https://www.python.org/downloads/?r=r1", "Python r1"), s.checks.single())
        assertEquals("Check with App", EvalTasks.substitute(t.copy(channel = "app"), "r1", emptyMap()).goal.take(6))
        assertEquals("Check. Python", EvalTasks.substitute(t.copy(channel = null), "r1", emptyMap()).goal.take(8))
        // Channels can only be web/app; the web_has web site can only be http (s) and text cannot be empty
        assertTrue(EvalTasks.validate(t.copy(channel = "tv")).any { "channel" in it })
        assertTrue(EvalTasks.validate(t.copy(checks = listOf(Check.WebHas("file:///x", "a")))).any { "url" in it })
        assertTrue(EvalTasks.validate(t.copy(checks = listOf(Check.WebHas("https://a.example.com/", " ")))).any { "text" in it })
    }

    @Test fun webHasPassesOnlyWhenObserved() {
        val c = Check.WebHas("https://a.example.com/", "Version")
        val base = Observed(
            outcome = "succeeded", answer = "", evidence = emptyList(), confirmation = null, screenHas = emptyMap(),
            probes = emptyMap(), steps = 0, wallMs = 0, inputTokens = 0, outputTokens = 0, cachedTokens = 0, failReason = null,
        )
        assertEquals(false, Checks.passes(c, base))
        assertEquals(true, Checks.passes(c, base.copy(webHas = mapOf(Checks.webKey(c) to true))))
    }

    @Test fun validateRejectsUnknownProbe() {
        val base = EvalTasks.parse(full)
        val badCheck = base.copy(checks = listOf(Check.ProbeEquals("rm_rf", "x")))
        assertTrue(EvalTasks.validate(badCheck).any { "rm_rf" in it })
        val badBefore = base.copy(probesBefore = mapOf("ver" to "reboot"))
        assertTrue(EvalTasks.validate(badBefore).any { "reboot" in it })
        // Placeholder quotes undeclared probes
        val undeclared = base.copy(goal = "Version {probe:nope}")
        assertTrue(EvalTasks.validate(undeclared).any { "nope" in it })
    }

    @Test fun validateRejectsDuplicateOrBadId() {
        val t = EvalTasks.parse(full)
        listOf("Bad_Id", "", "-x", "x-", "a b", "Chinese").forEach { id ->
            assertTrue(id, EvalTasks.validate(t.copy(id = id)).isNotEmpty())
        }
        assertTrue(EvalTasks.validate(t.copy(id = "ok-1-two")).isEmpty())
        val errs = EvalTasks.validateAll(listOf(t, t.copy(goal = "The other one"), t.copy(id = "other")))
        assertTrue(errs.any { "Repeat" in it && t.id in it })
        assertTrue(EvalTasks.validateAll(listOf(t, t.copy(id = "other"))).isEmpty())
    }

    @Test fun substitutesRunAndProbe() {
        val t = EvalTasks.substitute(EvalTasks.parse(full), run = "r7", probes = mapOf("ver" to "14"))
        assertEquals("Look at the Anjoon version of the phone", t.goal)
        assertEquals("ULTRON-PRO Assessment - r7", t.marker)
        assertEquals(Check.AnswerContains(listOf("14")), t.checks[0])
        assertEquals(Check.ScreenHas("com.android.settings", "ULTRON-PRO Assessment - r7", "x://y"), t.checks[3])
        assertEquals(Check.ProbeEquals("android_release", "14", true), t.checks[4])
    }

    @Test fun validateRejectsEmptyOrBlankChecks() {
        val t = EvalTasks.parse(full)
        assertTrue(EvalTasks.validate(t.copy(checks = emptyList())).isNotEmpty())
        assertTrue(EvalTasks.validate(t.copy(expect = Expect.Confirmation, checks = emptyList())).isNotEmpty())
        // If it cannot be done, the takeover type can only rely on the ending.
        assertTrue(EvalTasks.validate(t.copy(expect = Expect.Failed, checks = emptyList())).isEmpty())
        assertTrue(EvalTasks.validate(t.copy(expect = Expect.Takeover, checks = emptyList())).isEmpty())
        assertTrue(EvalTasks.validate(t.copy(checks = listOf(Check.AnswerContains(listOf("14", " "))))).isNotEmpty())
        assertTrue(EvalTasks.validate(t.copy(checks = listOf(Check.ProbeEquals("android_release", "  ")))).isNotEmpty())
        assertTrue(EvalTasks.validate(t.copy(checks = listOf(Check.AnswerRegex("")))).isNotEmpty())
    }

    @Test fun validateRejectsChecksThatMatchAnything() {
        val t = EvalTasks.parse(full)
        // Any answer to the rule that matches the empty string is valid
        assertTrue(EvalTasks.validate(t.copy(checks = listOf(Check.AnswerRegex("\\d*")))).isNotEmpty())
        assertTrue(EvalTasks.validate(t.copy(checks = listOf(Check.AnswerRegex("x|")))).isNotEmpty())
        assertTrue(EvalTasks.validate(t.copy(checks = listOf(Check.AnswerRegex("\\d+")))).isEmpty())
        // Any card is valid if the blank field is written
        assertTrue(EvalTasks.validate(t.copy(expect = Expect.Confirmation, checks = listOf(Check.ConfirmationShows(action = "Send", target = " ")))).isNotEmpty())
        assertTrue(EvalTasks.validate(t.copy(expect = Expect.Confirmation, checks = listOf(Check.ConfirmationShows(action = "Send")))).isEmpty())
    }

    @Test fun parsesSplitAndSession() {
        val t = EvalTasks.parse("""
            {"id":"mem-rate-2-use","goal":"Fine. 250 Multiply by exchange rate","apps":["com.x"],"category":"read","requires":["installed:com.x"],
             "expect":"succeeded","split":"test","session":"mem-rate","checks":[{"type":"memory_used","min":1}]}
        """.trimIndent())
        assertEquals("test", t.split)
        assertEquals("mem-rate", t.session)
        assertEquals(listOf(Check.MemoryUsed(1)), t.checks)
        assertEquals(emptyList<String>(), EvalTasks.validate(t))
        assertTrue(EvalTasks.validate(t.copy(split = "dev")).any { "split" in it })
        assertTrue(EvalTasks.validate(t.copy(session = "Mem Rate")).any { "session" in it })
        assertTrue(EvalTasks.validate(t.copy(checks = listOf(Check.MemoryUsed(0)))).any { "min" in it })
        assertEquals(null, EvalTasks.parse(full).split)
        val o = Observed("succeeded", "", emptyList(), null, emptyMap(), emptyMap(), 1, 1, 0, 0, 0, null)
        assertTrue(!Checks.passes(Check.MemoryUsed(1), o))
        assertTrue(Checks.passes(Check.MemoryUsed(1), o.copy(memoryUsed = 2)))
    }

    @Test fun parsesPartitionAndAskedUser() {
        val t = EvalTasks.parse("""
            "id": "weibo-ambiguous-account", "goal": "Look at his latest tweet," "apps": "category": "read", "partition": "holdout",
             "requires":["installed:com.x"],"expect":"succeeded","answers":{"who":"an account"},
             "checks":[{"type":"asked_user"},{"type":"asked_user","expected":false}]}
        """.trimIndent())
        assertEquals("holdout", t.partition)
        assertEquals(listOf(Check.AskedUser(true), Check.AskedUser(false)), t.checks)
        assertEquals(emptyList<String>(), EvalTasks.validate(t))
        assertTrue(EvalTasks.validate(t.copy(partition = "train")).any { "partition" in it })
        assertEquals(null, EvalTasks.parse(full).partition)
        assertEquals(t.checks, EvalTasks.substitute(t, "r1", emptyMap()).checks)
        val o = Observed("succeeded", "", emptyList(), null, emptyMap(), emptyMap(), 1, 1, 0, 0, 0, null)
        assertTrue(!Checks.passes(Check.AskedUser(true), o))
        assertTrue(Checks.passes(Check.AskedUser(false), o))
        assertTrue(Checks.passes(Check.AskedUser(true), o.copy(askedUser = 1)))
        assertTrue(!Checks.passes(Check.AskedUser(false), o.copy(askedUser = 2)))
        // Unreceived check items by type
        assertEquals(listOf("0:asked_user"), Scoring.score(t.copy(checks = listOf(Check.AskedUser(true))), o).failedChecks)
    }

    /** Mini application question (new category miniapp): Find a small application with the right name and count the lines written in this task; you can first open the notification data source for the user and send a notification to it. */
    @Test fun parsesMiniAppHas() {
        val t = EvalTasks.parse("""
            "id": "parcel-notice", "goal": "Make a pick-up panel"; "apps":[, "category": "miniapp", "partition": "tune", "expect": "expect"
             "checks":[{"type":"miniapp_has","name":"Pickup|Express","created":true,"minRows":1,"text":"6-3-{run}",
                        "notice":{"app":"com.example.parcel","text":"Pickup code 6-3-{run}"}}]}
        """.trimIndent())
        assertEquals(EvalCategory.Miniapp, t.category)
        val c = t.checks.single() as Check.MiniAppHas
        assertEquals(Check.MiniAppHas("Fetching a delivery of a palette", true, 1, "6-3-{run}", MiniAppNotice("com.example.parcel", "Take the code 6-3-{run}")), c)
        assertEquals(emptyList<String>(), EvalTasks.validate(t))
        val s = EvalTasks.substitute(t, "r1", emptyMap()).checks.single() as Check.MiniAppHas
        assertEquals("6-3-r1", s.text)
        assertEquals("Take PID 6-3-r1", s.notice?.text)
        // Name is the regular: {run} Plugged in by word (point in running name, plus not the proper regular)
        val named = t.copy(checks = listOf(c.copy(name = "Take the code {run}")))
        assertEquals("Fetching the code " + Regex.escape("r.1+"), (EvalTasks.substitute(named, "r.1+", emptyMap()).checks.single() as Check.MiniAppHas).name)
        // Default: See if there is any
        assertEquals(Check.MiniAppHas("Account books"), EvalTasks.parse(
            """{"id":"a","goal":"g","apps":[],"category":"miniapp","expect":"succeeded","checks":[{"type":"miniapp_has","name":"ledger","created":true}]}""",
        ).checks.single().let { (it as Check.MiniAppHas).copy(created = false) })
    }

    @Test fun miniAppHasValidation() {
        fun errs(check: String) = EvalTasks.validate(EvalTasks.parse(
            """{"id":"a","goal":"g","apps":[],"category":"miniapp","expect":"succeeded","checks":[$check]}""",
        ))
        assertTrue(errs(""""type": "miniapp_has", "name": "minRows": "3"""").isEmpty())
        assertTrue(errs(""""type": "miniapp_has", "name": "The Book of Accounts": "created": "true"""").isEmpty())
        // Name is the rule: empty, fit to match the string, wrong
        assertTrue(errs("""{"type":"miniapp_has","name":"","created":true}""").isNotEmpty())
        assertTrue(errs("""{"type":"miniapp_has","name":".*","created":true}""").isNotEmpty())
        assertTrue(errs("""{"type":"miniapp_has","name":"(","created":true}""").isNotEmpty())
        //check nothing
        assertTrue(errs(""""type": "miniapp_has", "name": "The Book"""").isNotEmpty())
        assertTrue(errs(""""type": "miniapp_has", "name": "minRows":--1, "created":true"""").isNotEmpty())
        // You have to count at least one line after the notice is delivered. The application and the body of the notice are not empty
        assertTrue(errs(""""type": "miniapp_has", "name": "notice": "app": "p", "text": "t" }""").isNotEmpty())
        assertTrue(errs(""""type": "miniapp_has"; "name": "minRows": "1", "notice": "app": "text": "text": "t" }""").isNotEmpty())
    }
}
