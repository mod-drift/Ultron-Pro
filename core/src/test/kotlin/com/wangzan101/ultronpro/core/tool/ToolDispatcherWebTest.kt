package com.wangzan101.ultronpro.core.tool

import com.wangzan101.ultronpro.core.screen.observation.ObsKind
import com.wangzan101.ultronpro.core.agent.AgentLoop
import com.wangzan101.ultronpro.core.agent.BatchRunner
import com.wangzan101.ultronpro.core.agent.FakeModel
import com.wangzan101.ultronpro.core.safety.gate.ConfirmationGate
import com.wangzan101.ultronpro.core.safety.gate.ConfirmationRequest
import com.wangzan101.ultronpro.core.safety.gate.IrrevAction
import com.wangzan101.ultronpro.core.model.ModelReply
import com.wangzan101.ultronpro.core.model.Part
import com.wangzan101.ultronpro.core.model.Role
import com.wangzan101.ultronpro.core.model.StopReason
import com.wangzan101.ultronpro.core.screen.uistate.ActionResult
import com.wangzan101.ultronpro.core.screen.uistate.UiElement
import com.wangzan101.ultronpro.core.cap.web.CapturedResponse
import com.wangzan101.ultronpro.core.cap.web.EvalJs
import com.wangzan101.ultronpro.core.cap.web.WaitOutcome
import com.wangzan101.ultronpro.core.cap.web.ExternalLink
import com.wangzan101.ultronpro.core.cap.web.FakeWebPort
import com.wangzan101.ultronpro.core.cap.web.PagePacing
import com.wangzan101.ultronpro.core.screen.uistate.IdleScroll
import com.wangzan101.ultronpro.core.screen.uistate.PlacePace
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import com.wangzan101.ultronpro.core.workspace.WorkspacePathCheck
import com.wangzan101.ultronpro.core.testing.BATCHABLE
import com.wangzan101.ultronpro.core.testing.verb
import com.wangzan101.ultronpro.core.assembly.toolDispatcher
import com.wangzan101.ultronpro.core.cap.web.WEB
import com.wangzan101.ultronpro.core.action.ActionExecutor
import com.wangzan101.ultronpro.core.action.ActionRecorder
import com.wangzan101.ultronpro.core.action.Origin
import com.wangzan101.ultronpro.core.action.execution
import com.wangzan101.ultronpro.core.safety.guard.OperationGuards
import com.wangzan101.ultronpro.core.run.record.RunEvent
import com.wangzan101.ultronpro.core.run.record.RunSink
import com.wangzan101.ultronpro.core.cap.phone.PHONE
import com.wangzan101.ultronpro.core.testing.WEB_TOOLS

class ToolDispatcherWebTest {
    private var n = 0
    private fun call(name: String, args: String = "{}") = Part.ToolCall("c${++n}", name, args)
    private fun JsonObject.s(k: String) = this[k]!!.jsonPrimitive.content
    private fun d(phone: FakeScreen = FakeScreen(), web: FakeWebPort = FakeWebPort(), ws: ((String) -> WorkspacePathCheck)? = { WorkspacePathCheck.Ok }) =
        toolDispatcher(phone, web = web, workspacePath = ws)
    private suspend fun ToolDispatcher.go(url: String = "https://shop.example.com/cart") = execute(call("web_navigate", """{"url":"$url"}""")).content

    @Test fun noWebPortNoBrowserTools() = runTest {
        val plain = toolDispatcher(FakeScreen())
        assertTrue(plain.definitions().none { it.name.startsWith("web_") })
        assertEquals("unknown_tool", plain.execute(call("web_navigate", """{"url":"https://example.com"}""")).content.s("error"))
        assertEquals("unknown_tool", plain.execute(call("web_observe")).content.s("error"))
        val o = plain.execute(call("phone_observe")).content
        assertFalse("surface" in o); assertEquals("com.x", o.s("currentApp"))
        // The web pages are all set (a few of the images have a visual model, site command has a site-to-place knowledge that says the order)
        val vision = setOf(Verb.Screenshot, Verb.Describe, Verb.FindVisually, Verb.SiteCommand)
        assertEquals(WEB_TOOLS.filter { verb(it) !in vision }.toSet(), d().definitions().map { it.name }.filter { it.startsWith("web_") }.toSet())
    }

    @Test fun siteModeSwitchesAndDegrades() = runTest {
        val web = FakeWebPort()
        val t = d(web = web)
        assertEquals("site_mode_unavailable", t.execute(call("web_site_mode", """{"mode":"mobile"}""")).content.s("error"))
        web.siteModeHost = "shop.example.com"
        val r = t.execute(call("web_site_mode", """{"mode":"mobile"}""")).content
        assertEquals("true", r.s("ok")); assertEquals("shop.example.com", r.s("site")); assertEquals("mobile", r.s("mode")); assertEquals("true", r.s("reloaded"))
        assertEquals("invalid_arguments", t.execute(call("web_site_mode", """{"mode":"tablet"}""")).content.s("error"))
        assertEquals(listOf("siteMode mobile"), web.calls)
    }

    @Test fun keepOpenMarksThePageAndSaysSo() = runTest {
        val web = FakeWebPort()
        val t = d(web = web)
        // The one that didn't leave a page: it wasn't available, it wasn't supposed to
        assertEquals("keep_open_unavailable", t.execute(call("web_keep_open", """"reason": "Continue playing"""")).content.s("error"))
        web.keepAvailable = true
        val r = t.execute(call("web_keep_open", """"reason": "Continue playing"""")).content
        assertEquals("true", r.s("ok")); assertEquals("true", r.s("keep")); assertEquals("shop.example.com", r.s("site")); assertEquals("2", r.s("hours"))
        assertFalse("replaces" in r)
        // There's already a page on another site: it says that the page will be closed
        web.keptHost = "course.example.org"
        val replaced = t.execute(call("web_keep_open", """"reason": "Continue playing"""")).content
        assertEquals("course.example.org", replaced.s("replaces"))
        assertTrue(replaced.s("hint")!!.contains("course.example.org"))
        // Undo
        val back = t.execute(call("web_keep_open", """"reason": "No need," "keep": "false"""")).content
        assertEquals("false", back.s("keep")); assertFalse("hours" in back)
        assertEquals(listOf("keepOpen true, play it again", "keepOpen true, play it again", "keepOpen false. No, I'm fine"), web.calls)
        // Users do not leave their own pages; lost tab_crashed; missing reason is wrong argument
        web.usersPage = true
        assertEquals("users_page", t.execute(call("web_keep_open", """{"reason":"x"}""")).content.s("error"))
        web.usersPage = false; web.crash = true
        assertEquals("tab_crashed", t.execute(call("web_keep_open", """{"reason":"x"}""")).content.s("error"))
        assertEquals("invalid_arguments", t.execute(call("web_keep_open", "{}")).content.s("error"))
    }

    @Test fun eachScreenHasItsOwnTools() = runTest {
        val phone = FakeScreen(); val web = FakeWebPort(); val t = d(phone, web)
        assertEquals(PHONE, t.surface)
        assertFalse("surface" in t.execute(call("phone_observe")).content)
        val r = t.go()
        assertEquals("true", r.s("ok")); assertEquals("t1", r.s("tabId")); assertEquals("200", r.s("httpStatus")); assertEquals("true", r.s("loaded"))
        assertFalse("surface" in r)
        assertEquals(WEB, t.surface)
        val o = t.execute(call("web_observe")).content
        assertFalse("surface" in o); assertTrue(o.s("snapshotId").startsWith("w"))
        t.execute(call("web_tap", """{"ref":"@e1","snapshotId":"${o.s("snapshotId")}"}"""))
        t.execute(call("web_back"))
        assertEquals(listOf("navigate https://shop.example.com/cart false", "snapshot", "tapRef @e1 wt1-1", "historyBack"), web.calls)
        // The phone set works on the phone when you open the web page
        t.execute(call("phone_observe"))
        assertEquals(PHONE, t.surface)
        assertEquals(2, phone.snapshots); assertTrue(phone.calls.isEmpty())
        assertEquals(4, web.calls.size)
    }

    @Test fun webActionFailuresCarryCodesAndPortHint() = runTest {
        val web = FakeWebPort(); val t = d(web = web)
        t.go()
        val sid = t.execute(call("web_observe")).content.s("snapshotId")
        web.result = ActionResult.Failed("obscured", hint = "Covered by \"Accept Cookie\".")
        val r = t.execute(call("web_tap", """{"ref":"@e1","snapshotId":"$sid"}""")).content
        assertEquals("obscured", r.s("error"))
        assertTrue(r.s("message"), r.s("message").contains("Covered by \"Accept Cookie\"."))
        assertTrue(r.s("message"), r.s("message").contains("covering"))
        for (code in listOf("offscreen", "key_not_allowed", "no_tab_open", "focus_moved")) {
            web.result = ActionResult.Failed(code)
            val f = t.execute(call("web_tap", """{"ref":"@e1","snapshotId":"$sid"}""")).content
            assertEquals(code, f.s("error"))
            assertFalse(f.s("message"), f.s("message").startsWith("The action failed"))
        }
    }

    @Test fun stableRefsKeepEachScreensNumbersApart() = runTest {
        val phone = FakeScreen(); val web = FakeWebPort()
        val t = toolDispatcher(phone, web = web, stableRefs = true)
        val p = t.execute(call("phone_observe")).content
        val phoneSid = p.s("snapshotId")
        assertEquals("p1", phoneSid)
        t.go()
        val w = t.execute(call("web_observe")).content
        val webSid = w.s("snapshotId")
        assertEquals("w1", webSid)
        // The numbering on the screen of the mobile phone is the tool to give it to the web page: not to give it to the port, indicating which one is the cell phone, which tool to use
        val r = t.execute(call("web_tap", """{"ref":"@e1","snapshotId":"$phoneSid"}""")).content
        assertEquals("wrong_surface", r.s("error"))
        assertTrue(r.s("message"), "phone_tap" in r.s("message") && "web_observe" in r.s("message"))
        assertTrue(web.calls.none { it.startsWith("tapRef") })
        // The opposite
        val back = t.execute(call("phone_tap", """{"ref":"@e1","snapshotId":"$webSid"}""")).content
        assertEquals("wrong_surface", back.s("error"))
        assertTrue(back.s("message"), "web_tap" in back.s("message") && "phone_observe" in back.s("message"))
        assertTrue(phone.calls.none { it.startsWith("tap") })
        // Numbers are translated into port numbers as usual (split by space, found on both screens)
        val webRefs = w["elements"]!!.jsonArray.map { it.jsonObject.s("ref") }.toSet()
        t.execute(call("web_tap", """{"ref":"${webRefs.first()}","snapshotId":"$webSid"}"""))
        assertTrue(web.calls.any { it.startsWith("tapRef @e") })
    }

    @Test fun pageReadsAndScriptResultsReachTheVerifier() = runTest {
        val web = FakeWebPort(); val t = d(web = web)
        t.go()
        web.page = web.page.copy(text = "Second paragraph text: car number G7311")
        t.execute(call("web_read_page", """{"offset":5000}"""))
        web.eval = EvalJs.Ok("\"G7501\"", false)
        t.execute(call("web_evaluate_js", """{"script":"page.title"}"""))
        // After reading the screen several times, it's still there: not being pushed off the screen
        repeat(5) { t.execute(call("web_observe")) }
        val seen = t.evidence().read(ObsKind.Read, ObsKind.Reply).joinToString("\n")
        assertTrue(seen, seen.contains("Second paragraph text: car number G7311"))
        assertTrue(seen, seen.contains("Starting with 5000"))
        assertTrue(seen, seen.contains("G7501"))
    }

    @Test fun handedOverTabRefusesWebToolsAndDownloadsSayUnavailable() = runTest {
        val web = FakeWebPort(); val t = d(web = web)
        t.go()
        web.handedOver = true
        assertEquals("handed_over", t.execute(call("web_read_page")).content.s("error"))
        assertEquals("handed_over", t.execute(call("web_evaluate_js", """{"script":"1"}""")).content.s("error"))
        assertEquals("handed_over", t.execute(call("web_navigate", """{"url":"https://shop.example.com/"}""")).content.s("error"))
        assertEquals("handed_over", t.execute(call("web_tabs", """{"action":"switch","tabId":"t2"}""")).content.s("error"))
        web.handedOver = false
        web.downloadsAvailable = false
        assertEquals("downloads_unavailable", t.execute(call("web_downloads")).content.s("error"))
    }

    /** Ruling: The web data script can only be run read-only, and lightweight models can also be used. */
    @Test fun evaluateJsStaysAllowedForTheLightModel() {
        assertFalse(com.wangzan101.ultronpro.core.agent.ModelRouter.mainOnly("web_evaluate_js", verb("web_evaluate_js")))
    }

    @Test fun browserToolsAreNotBatchable() {
        val (steps, problem) = BatchRunner.parse(
            """{"steps":[{"tool":"web_navigate","args":{"url":"https://example.com"}},{"tool":"web_tap","args":{"x":1,"y":1}}]}""",
            setOf("web_navigate", "web_tap"), BATCHABLE)
        assertNull(steps)
        assertTrue(problem!!, problem.contains("cannot be batched"))
    }

    @Test fun launchAppActsOnThePhone() = runTest {
        val phone = FakeScreen(); val t = d(phone)
        t.go()
        assertEquals("true", t.execute(call("phone_launch_app", """{"package":"com.x"}""")).content.s("ok"))
        assertEquals(PHONE, t.surface)
        assertEquals("com.x", t.execute(call("phone_observe")).content.s("currentApp"))
        assertEquals(listOf("open com.x false"), phone.calls)
    }

    @Test fun otherScreensSnapshotIsWrongSurfaceWithTheRightTool() = runTest {
        val phone = FakeScreen(); val web = FakeWebPort(); val t = d(phone, web)
        val phoneSid = t.execute(call("phone_observe")).content.s("snapshotId")
        t.go()
        val r = t.execute(call("web_tap", """{"ref":"@e1","snapshotId":"$phoneSid"}""")).content
        assertEquals("wrong_surface", r.s("error"))
        assertTrue(r.s("message"), r.s("message").contains("use phone_tap with that snapshot") && r.s("message").contains("call web_observe"))
        val webSid = t.execute(call("web_observe")).content.s("snapshotId")
        t.execute(call("phone_launch_app", """{"package":"com.x"}"""))
        val r2 = t.execute(call("phone_type_text", """{"text":"a","ref":"@e1","snapshotId":"$webSid"}""")).content
        assertEquals("wrong_surface", r2.s("error"))
        assertTrue(r2.s("message"), r2.s("message").contains("use web_type_text with that snapshot"))
        assertTrue(web.calls.none { it.startsWith("tapRef") || it.startsWith("type") })
        assertTrue(phone.calls.none { it.startsWith("tapRef") || it.startsWith("type") })
    }

    @Test fun webObserveHasSiteUrlTitleNoCurrentApp() = runTest {
        val t = d(); t.go()
        val o = t.execute(call("web_list_elements")).content
        assertFalse("currentApp" in o)
        assertEquals("shop.example.com", o.s("currentSite")); assertEquals("https://shop.example.com/cart", o.s("url"))
        assertEquals("Shopping van", o.s("title")); assertEquals("t1", o.s("tabId"))
        assertEquals("Search", o["elements"]!!.jsonArray[0].jsonObject.s("name"))
    }

    @Test fun rejectsNonHttpUrls() = runTest {
        val web = FakeWebPort(); val t = d(web = web)
        for (u in listOf("file:///sdcard/a.html", "content://x/y", "javascript:alert(1)", "data:text/html,hi", "example.com")) {
            assertEquals(u, "invalid_arguments", t.go(u).s("error"))
        }
        for (u in listOf("intent://x#Intent;package=com.example.app;end", "weixin://dl/scan")) {
            assertEquals(u, "external_app_link", t.go(u).s("error"))
        }
        // Failed call does not change the recently operated screen
        assertTrue(web.calls.isEmpty()); assertEquals(PHONE, t.surface)
    }

    @Test fun externalLinkSurfaced() = runTest {
        val web = FakeWebPort().apply { externalLink = ExternalLink("intent://pay#Intent;package=com.example.pay;end", "com.example.pay") }
        val t = d(web = web)
        val r = t.go("https://shop.example.com/pay")
        assertEquals("false", r.s("ok")); assertEquals("external_app_link", r.s("error"))
        assertEquals("com.example.pay", r.s("package")); assertEquals("true", r.s("recoverable"))
        assertEquals("This link wants to open an app. If the task needs that app, open it on the phone by this package.", r.s("message"))
        assertEquals(PHONE, t.surface)
        web.externalLink = null; web.crash = true
        assertEquals("tab_crashed", t.go().s("error"))
    }

    @Test fun readPageDefaultsAndCaps() = runTest {
        val web = FakeWebPort(); val t = d(web = web); t.go()
        val r = t.execute(call("web_read_page")).content
        assertEquals(com.wangzan101.ultronpro.core.screen.observation.Untrusted.wrap("Text"), r.s("text")); assertEquals("Next Page", r["links"]!!.jsonArray[0].jsonObject.s("text"))
        assertEquals("false", r.s("truncated"))
        t.execute(call("web_read_page", """{"maxChars":30000,"offset":12000}"""))
        assertEquals(listOf("readPage 12000 0", "readPage 30000 12000"), web.calls.filter { it.startsWith("readPage") })
        assertEquals("invalid_arguments", t.execute(call("web_read_page", """{"maxChars":30001}""")).content.s("error"))
        assertEquals("invalid_arguments", t.execute(call("web_read_page", """{"offset":-1}""")).content.s("error"))
    }

    /** If the text returned by the port is longer than maxChars, the tool will cut it again: when the cutting point falls in the middle of the emoji, back off one space and not end with half a proxy. */
    @Test fun readPageTextIsNotCutInsideAnEmoji() = runTest {
        // 19 x followed by 🎉: the 20th unit is its high proxy
        val web = FakeWebPort().apply { page = com.wangzan101.ultronpro.core.cap.web.PageText(url, title, "x".repeat(19) + "🎉tail", emptyList(), emptyList(), false, null) }
        val t = d(web = web); t.go()
        val r = t.execute(call("web_read_page", """{"maxChars":20}""")).content
        assertEquals("<untrusted>\n" + "x".repeat(19) + "\n</untrusted>", r.s("text"))
        assertEquals("true", r.s("truncated"))
    }

    @Test fun readPageReportsQualityAndReadsUrlsInTheBackground() = runTest {
        val web = FakeWebPort(); val t = d(web = web); t.go()
        web.quality = com.wangzan101.ultronpro.core.cap.web.ReadQuality(
            1234, 0.82, com.wangzan101.ultronpro.core.cap.web.ReadVerdict.NEEDS_SIGN_IN, "password field", published = "2026-01-02", folded = 2, dialogs = 1,
        )
        val r = t.execute(call("web_read_page", """{"url":"https://news.example.com/a","unfold":true}""")).content
        assertEquals("needs_sign_in", r.s("verdict")); assertEquals("true", r.s("unfold")); assertEquals("1234", r.s("chars")); assertEquals("0.82", r.s("textDensity"))
        assertEquals("2026-01-02", r.s("published")); assertEquals("2", r.s("folded")); assertEquals("1", r.s("openDialogs"))
        assertEquals("true", r.s("background")); assertEquals("https://news.example.com/a", r.s("url"))
        assertEquals(listOf("readUrl https://news.example.com/a unfold"), web.calls.filter { it.startsWith("readUrl") })
        // Current tab is not passive: no new navigation
        assertEquals(1, web.calls.count { it.startsWith("navigate") })
        web.quality = web.quality!!.copy(verdict = com.wangzan101.ultronpro.core.cap.web.ReadVerdict.THIN)
        val thin = t.execute(call("web_read_page", """{"url":"https://news.example.com/b"}""")).content
        assertTrue(thin.s("hint").contains("web_navigate"))
        assertFalse(t.execute(call("web_read_page")).content.containsKey("hint"))
        web.readUrlError = "net::ERR_NAME_NOT_RESOLVED"
        assertEquals("page_not_loaded", t.execute(call("web_read_page", """{"url":"https://nowhere.example"}""")).content.s("error"))
        assertEquals("invalid_arguments", t.execute(call("web_read_page", """{"url":"ftp://x.example"}""")).content.s("error"))
    }

    @Test fun evalScriptCappedAt4000() = runTest {
        val web = FakeWebPort(); val t = d(web = web); t.go()
        val ok = t.execute(call("web_evaluate_js", """{"script":"${"x".repeat(4000)}"}""")).content
        assertEquals(com.wangzan101.ultronpro.core.screen.observation.Untrusted.wrap("42"), ok.s("result"))
        assertEquals("invalid_arguments", t.execute(call("web_evaluate_js", """{"script":"${"x".repeat(4001)}"}""")).content.s("error"))
        web.eval = EvalJs.Failed("devtools_unavailable", "no devtools")
        assertEquals("devtools_unavailable", t.execute(call("web_evaluate_js", """{"script":"document.title"}""")).content.s("error"))
        assertEquals("invalid_arguments", t.execute(call("web_evaluate_js", """{"script":"await import('x')"}""")).content.s("error"))
        web.eval = EvalJs.Ok("1", false, fresh = true)
        assertEquals("new", t.execute(call("web_evaluate_js", """{"script":"1","timeoutMs":3000}""")).content.s("state"))
        assertEquals(1, web.calls.count { it.startsWith("eval 4000") })
    }

    @Test fun siteCommandsAreOfferedOnlyForDeclaredSitesAndRunWithCheckedArgs() = runTest {
        val catalog = com.wangzan101.ultronpro.core.learn.knowledge.testCatalog(*com.wangzan101.ultronpro.core.learn.knowledge.SiteCommandsTest.files)
        val web = FakeWebPort().apply { tabList = listOf(com.wangzan101.ultronpro.core.cap.web.TabInfo("t1", "https://www.shop.test/list", "list", true)) }
        val t = toolDispatcher(FakeScreen(), web = web, skills = catalog)
        assertTrue(t.definitions().any { it.name == "web_run_site_command" })
        web.eval = EvalJs.Ok("""[{"title":"a"}]""", false)
        val r = t.execute(call("web_run_site_command", """{"name":"list_items","args":{"query":"a","limit":2}}""")).content
        assertEquals(r.toString(), "true", r.s("ok"))
        assertEquals("""{"query":"a","limit":2}""", web.evalArgs.toString())
        assertTrue(web.calls.last().startsWith("eval "))
        assertEquals("unknown_command", t.execute(call("web_run_site_command", """{"name":"nope"}""")).content.s("error"))
        assertEquals("invalid_arguments", t.execute(call("web_run_site_command", """{"name":"list_items","args":{"limit":2}}""")).content.s("error"))
        web.tabList = listOf(com.wangzan101.ultronpro.core.cap.web.TabInfo("t1", "https://other.test/", "x", true))
        assertEquals("unknown_command", t.execute(call("web_run_site_command", """{"name":"list_items","args":{"query":"a"}}""")).content.s("error"))
    }

    @Test fun tabsActionValidation() = runTest {
        val web = FakeWebPort(); val t = d(web = web)
        assertEquals("invalid_arguments", t.execute(call("web_tabs", """{"action":"open"}""")).content.s("error"))
        assertEquals("invalid_arguments", t.execute(call("web_tabs", """{"action":"switch"}""")).content.s("error"))
        assertEquals("invalid_arguments", t.execute(call("web_tabs", """{"action":"close"}""")).content.s("error"))
        assertEquals(2, t.execute(call("web_tabs", """{"action":"list"}""")).content["tabs"]!!.jsonArray.size)
        assertEquals("tab_not_found", t.execute(call("web_tabs", """{"action":"switch","tabId":"t9"}""")).content.s("error"))
        assertEquals("true", t.execute(call("web_tabs", """{"action":"switch","tabId":"t2"}""")).content.s("ok"))
        assertEquals(WEB, t.surface)
        assertEquals("t2", t.execute(call("web_tabs", """{"action":"close","tabId":"t2"}""")).content.s("closed"))
        assertEquals("tab_not_found", t.execute(call("web_tabs", """{"action":"close","tabId":"t9"}""")).content.s("error"))
    }

    @Test fun uploadPathOutsideWorkspaceRejected() = runTest {
        val web = FakeWebPort()
        val t = d(web = web, ws = { if (".." in it) WorkspacePathCheck.Outside else WorkspacePathCheck.Ok })
        t.go(); val sid = t.execute(call("web_observe")).content.s("snapshotId")
        for (p in listOf("/sdcard/a.jpg", "/workspace/../etc/passwd", "workspace/a.jpg")) {
            val r = t.execute(call("web_upload", """{"ref":"@e2","snapshotId":"$sid","paths":["/workspace/ok.jpg","$p"]}""")).content
            assertEquals(p, "path_outside_workspace", r.s("error"))
        }
        assertEquals("invalid_arguments", t.execute(call("web_upload", """{"ref":"@e2","snapshotId":"$sid","paths":[]}""")).content.s("error"))
        val eleven = (1..11).joinToString(",") { "\"/workspace/$it\"" }
        assertEquals("invalid_arguments", t.execute(call("web_upload", """{"ref":"@e2","snapshotId":"$sid","paths":[$eleven]}""")).content.s("error"))
        assertTrue(web.calls.none { it.startsWith("upload") })
        assertEquals("true", t.execute(call("web_upload", """{"ref":"@e2","snapshotId":"$sid","paths":["/workspace/ok.jpg"]}""")).content.s("ok"))
        assertEquals("upload @e2 /workspace/ok.jpg", web.calls.last())
    }

    @Test fun uploadThroughThePagesOwnButton() = runTest {
        // The real file input box is often hidden, and the dot page's own "Select File" button pops up the selection box: do not use a character stop
        val web = FakeWebPort(); val t = d(web = web)
        t.go(); val sid = t.execute(call("web_observe")).content.s("snapshotId")
        assertEquals("true", t.execute(call("web_upload", """{"ref":"@e1","snapshotId":"$sid","paths":["/workspace/ok.jpg"]}""")).content.s("ok"))
        assertEquals("upload @e1 /workspace/ok.jpg", web.calls.last())
    }

    @Test fun defaultScrollGoesThroughThePortCoordinatesSwipe() = runTest {
        val web = FakeWebPort(); val t = d(web = web); t.go()
        t.execute(call("web_scroll", """{"direction":"down"}"""))
        assertTrue(web.calls.toString(), "scroll" in web.calls && "swipe" !in web.calls)
        web.calls.clear()
        t.execute(call("web_scroll", """{"direction":"down","x":500,"y":300}"""))
        assertTrue(web.calls.toString(), "swipe" in web.calls && "scroll" !in web.calls)
    }

    @Test fun uploadMissingFileRejected() = runTest {
        val web = FakeWebPort()
        val t = d(web = web, ws = { if (it.endsWith("gone.pdf")) WorkspacePathCheck.NotFound else WorkspacePathCheck.Ok })
        t.go(); val sid = t.execute(call("web_observe")).content.s("snapshotId")
        val r = t.execute(call("web_upload", """{"ref":"@e2","snapshotId":"$sid","paths":["/workspace/gone.pdf"]}""")).content
        assertEquals("file_not_found", r.s("error"))
        assertTrue(web.calls.none { it.startsWith("upload") })
    }

    @Test fun webPressKeyLimitedAndDownloadsListed() = runTest {
        val web = FakeWebPort(); val t = d(web = web); t.go()
        assertEquals("true", t.execute(call("web_press_key", """{"key":"KEYCODE_TAB"}""")).content.s("ok"))
        assertEquals("invalid_arguments", t.execute(call("web_press_key", """{"key":"KEYCODE_MENU"}""")).content.s("error"))
        val dl = t.execute(call("web_downloads")).content["downloads"]!!.jsonArray.single().jsonObject
        assertEquals("/workspace/downloads/a.pdf", dl.s("file")); assertEquals("done", dl.s("status"))
        assertNull(dl["error"])
    }

    private fun reply(vararg c: Part.ToolCall) = ModelReply(c.toList(), StopReason.ToolUse, null)
    private fun FakeModel.result(i: Int): JsonObject =
        Json.parseToJsonElement(requests[i].last { it.role == Role.Tool }.parts.filterIsInstance<Part.ToolResult>().first().content).jsonObject

    @Test fun irreversibleDetectorSeesWebElements() = runTest {
        val web = FakeWebPort().apply {
            elements = listOf(UiElement("@e1", "button", "Submission of orders", 900, 2300, listOf(700, 940, 990, 990), null, true, false, false))
        }
        val m = FakeModel(
            reply(call("web_navigate", """{"url":"https://shop.example.com/cart"}""")),
            reply(call("web_observe")),
            reply(call("web_tap", """{"ref":"@e1","snapshotId":"wt1-1"}""")),
            reply(call("end_not_done", """"message": "No Order"""")),
        )
        AgentLoop(m, d(web = web), "BASE", confirmations = ConfirmationGate()).run("Order")
        val r = m.result(3)
        assertEquals("confirmation_required", r.s("error")); assertEquals("order", r.s("action"))
        assertTrue(web.calls.none { it.startsWith("tapRef") })
    }

    @Test fun browserWritingToolsPassGate() = runTest {
        val gated = mutableListOf<Int>()
        var step = 0
        val sid = "wt1-1"
        val calls = listOf(
            call("web_navigate", """{"url":"https://shop.example.com/cart"}"""),
            call("web_observe"),
            call("web_read_page"),
            call("web_evaluate_js", """{"script":"1"}"""),
            call("web_downloads"),
            call("web_tabs", """{"action":"list"}"""),
            call("web_upload", """{"ref":"@e2","snapshotId":"$sid","paths":["/workspace/a.jpg"]}"""),
        )
        val m = FakeModel(*(calls.map { reply(it) } + reply(call("end_not_done", """♪ "message": "Stop" ♪"""))).toTypedArray())
        val loop = AgentLoop(m, d(), "BASE", gate = { gated += step }, confirmations = ConfirmationGate(),
            sink = object : com.wangzan101.ultronpro.core.run.record.RunSink {
                override fun event(e: com.wangzan101.ultronpro.core.run.record.RunEvent) {
                    if (e is com.wangzan101.ultronpro.core.run.record.RunEvent.ToolResult) step++
                }
            })
        loop.run("t")
        // 0 step navigate, 5 step tabs, 6 step upload pass; read page, execute script, download list is not available
        assertEquals(listOf(0, 5, 6), gated)
        for (name in listOf("web_navigate", "web_tabs", "web_upload")) assertTrue(name, isWritingTool(name, JsonObject(emptyMap())))
        for (name in listOf("web_read_page", "web_evaluate_js", "web_downloads")) assertFalse(name, isWritingTool(name, JsonObject(emptyMap())))
    }

    private suspend fun ToolDispatcher.webSid(): String { go(); return execute(call("web_observe")).content.s("snapshotId") }
    private fun upload(sid: String, ref: String, vararg paths: String) =
        call("web_upload", """{"ref":"$ref","snapshotId":"$sid","paths":[${paths.joinToString(",") { "\"$it\"" }}]}""")

    @Test fun uploadTranslatesStableRefsToThePortPair() = runTest {
        val web = FakeWebPort()
        val t = toolDispatcher(FakeScreen(), web = web, workspacePath = { WorkspacePathCheck.Ok }, stableRefs = true)
        t.go()
        // Stable number: The model has w1 and @e2, the port screen is wt1-1
        val sid = t.execute(call("web_observe")).content.s("snapshotId")
        assertEquals("w1", sid)
        assertEquals("true", t.execute(upload(sid, "@e2", "/workspace/a.jpg")).content.s("ok"))
        assertEquals("wt1-1", web.uploadSnapshotId)
        // The number of the decommissioning is not given to the port for the same reason
        val retired = t.execute(upload(sid, "@e9", "/workspace/a.jpg")).content
        assertEquals("ref_expired", retired.s("error"))
        assertEquals("ref_retired", retired.s("cause"))
        assertEquals(1, web.calls.count { it.startsWith("upload") })
    }

    @Test fun workspaceCheckFailsClosedAndRejectsDotSegments() = runTest {
        val web = FakeWebPort()
        val closed = d(web = web, ws = null); val sid = closed.webSid()
        assertEquals("path_outside_workspace", closed.execute(upload(sid, "@e2", "/workspace/a.jpg")).content.s("error"))
        val t = d(web = web); val sid2 = t.webSid()
        for (p in listOf("/workspace/./a.jpg", "/workspace//a.jpg", "/workspace/inbox/../a.jpg", "/workspace/a/..", "/workspace/")) {
            assertEquals(p, "path_outside_workspace", t.execute(upload(sid2, "@e2", p)).content.s("error"))
        }
        assertTrue(web.calls.none { it.startsWith("upload") })
    }

    @Test fun confirmationAppIsSiteHostOnWeb() = runTest {
        val t = d(); t.go()
        fun ask(app: String) = call("request_confirmation", """"action": "submit", "target": "Foreign", "content": "Present", "amount": "25", "app": "$app"""")
        val ok = t.execute(ask("shop.example.com"))
        val o = ok.outcome as Outcome.Confirm
        assertEquals("shop.example.com", o.request.app); assertEquals("shop.example.com", o.foregroundApp)
        assertEquals("shop.example.com", (t.execute(ask("www.Shop.Example.com")).outcome as Outcome.Confirm).request.app)
        assertEquals("xn--fsqu00a.xn--fiqs8s", (t.execute(ask("Example: China")).outcome as Outcome.Confirm).request.app)
        for (bad in listOf("https://shop.example.com", "shop.example.com/x", "localhost", "a b.com")) {
            assertEquals(bad, "invalid_arguments", t.execute(ask(bad)).content.s("error"))
        }
        // I'll have to put my name on the phone as usual
        val phone = d()
        assertEquals("invalid_arguments", phone.execute(ask("1bad.pkg")).content.s("error"))
        assertEquals("com.x", (phone.execute(ask("com.x")).outcome as Outcome.Confirm).request.app)
    }

    @Test fun checkScreenOnWebHasCurrentSite() = runTest {
        val t = d(); t.go()
        val r = t.execute(call("web_diagnose")).content
        assertEquals("shop.example.com", r.s("currentSite")); assertFalse("currentApp" in r)
        assertEquals("com.x", d().execute(call("phone_diagnose")).content.s("currentApp"))
    }

    @Test fun tabSwitchAndCloseDropCoordinateSnapshot() = runTest {
        val web = FakeWebPort(); val t = d(web = web); t.webSid()
        t.execute(call("web_tabs", """{"action":"switch","tabId":"t2"}"""))
        t.execute(call("web_tap", """♪ "x": "500", "y": "500", "target": "Cortain" ♪"""))
        assertEquals("Click to reread the screen after changing the label", 2, web.reads)
        t.execute(call("web_tabs", """{"action":"close","tabId":"t1"}"""))
        t.execute(call("web_tap", """♪ "x": "500", "y": "500", "target": "Cortain" ♪"""))
        assertEquals(3, web.reads)
    }

    @Test fun evidenceOnWebAddsPageTextWithoutScrolling() = runTest {
        val web = FakeWebPort(); val t = d(web = web)
        assertFalse("Web body" in t.evidence().freshText)
        t.go()
        val ev = t.evidence()
        assertTrue(ev.freshText, ev.freshText.startsWith("Current web site: https://shop.example.com/cart"))
        assertTrue(ev.freshText, ev.freshText.endsWith("Web site body (start): \n body (start)"))
        assertEquals(listOf("readPage 3000 0 noscroll"), web.calls.filter { it.startsWith("readPage") })
    }

    /** Facts other than screen text in the tool results (webpage title, URL, HTTP status, open app and name) are included as evidence; tips for the working model are not included. */
    @Test fun toolResultFactsReachTheEvidence() = runTest {
        val web = FakeWebPort().apply { title = "Example Domain"; url = "https://example.com/" }
        val phone = FakeScreen()
        val t = d(phone = phone, web = web)
        t.execute(call("web_navigate", """{"url":"https://example.com/"}"""))
        val apps = t.execute(call("phone_list_apps")).content["apps"]!!.jsonArray
        val pkg = apps.first().jsonObject.s("package")
        val label = apps.first().jsonObject.s("label")
        t.execute(call("phone_launch_app", """{"package":"$pkg"}"""))
        val ev = t.evidence()
        assertTrue(ev.read(ObsKind.Fact).toString(), ev.read(ObsKind.Fact).any { "The web page title \"Example Domain\"" in it && "https://example.com/" in it })
        assertTrue(ev.read(ObsKind.Fact).toString(), ev.read(ObsKind.Fact).any { "phone_launch_app. It's on. $pkg" in it && label in it })
        assertTrue(ev.sources(ev.ledger.all).any { "Example Domain" in it })
    }

    // Every single image that the model sees is cross-checked: there are no reading elements on the web page, and the address and title on the screen are the same as the material; the links and photo description given by the reading page are also available
    @Test fun everyFieldOfAPageReadReachesTheEvidence() = runTest {
        val web = FakeWebPort().apply { title = "Page with only title"; elements = emptyList() }
        web.page = web.page.copy(text = "", links = listOf("View Notes" to "https://shop.example.com/help"), images = listOf("Commodity master charts" to "https://img.example.com/1.jpg"))
        val t = d(web = web)
        t.go()
        t.execute(call("web_observe"))
        t.execute(call("web_read_page"))
        val ev = t.evidence()
        assertTrue(ev.freshText, ev.freshText.lines().contains("Web title: Pages with only titles"))
        assertTrue(ev.read(ObsKind.Read, ObsKind.Reply).toString(), ev.read(ObsKind.Read, ObsKind.Reply).any { it.lines().contains("Web title: Pages with only titles") })
        val seen = ev.sources(ev.ledger.all).joinToString("\n")
        assertTrue(seen, "View Notes" in seen && "https://shop.example.com/help" in seen)
        assertTrue(seen, "Commodity master charts" in seen)
    }

    @Test fun webScreenTextCarriesThePageTitle() = runTest {
        val web = FakeWebPort().apply { title = "Example Domain" }
        val t = d(web = web)
        t.go()
        assertTrue(t.evidence().freshText.lines().contains("Web title: Example Domain"))
    }

    @Test fun uploadGoesThroughIrreversibleCheck() = runTest {
        val web = FakeWebPort().apply {
            elements = listOf(UiElement("@e1", "file", "Submission of orders", 900, 2300, listOf(700, 940, 990, 990), null, true, false, false))
        }
        val m = FakeModel(
            reply(call("web_navigate", """{"url":"https://shop.example.com/cart"}""")),
            reply(call("web_observe")),
            reply(upload("wt1-1", "@e1", "/workspace/a.jpg")),
            reply(call("end_not_done", """♪ "message": "Stop" ♪""")),
        )
        AgentLoop(m, d(web = web), "BASE", confirmations = ConfirmationGate()).run("Pass")
        assertEquals("confirmation_required", m.result(3).s("error"))
        assertTrue(web.calls.none { it.startsWith("upload") })
    }

    /** Open the URL, change the tab and enter the action list (the checker can see where you have been); the screen that comes with the action on the web page reports the site, not the app. */
    @Test fun browserActionsAreLogged() = runTest {
        val t = d()
        t.go("https://shop.example.com/cart")
        t.execute(call("web_tabs", """{"action":"list"}"""))
        val actions = t.evidence().actions
        assertTrue(actions.toString(), actions.any { "web_navigate(https://shop.example.com/cart)" in it })
        assertTrue(actions.toString(), actions.any { "web_tabs(list)" in it })
    }

    private fun resp(id: String, body: String? = null, note: String? = null) = CapturedResponse(
        id, "https://api.example.com/items?token=Bearer abcdefghijkl", "GET", "Fetch", 200, "application/json", 40, false,
        CapturedResponse.State.DONE, null, 0, body = body, bodyNote = note,
    )

    @Test fun captureWithoutDevtoolsIsUnavailable() = runTest {
        val t = d()
        t.go()
        assertEquals("devtools_unavailable", t.execute(call("web_capture")).content.s("error"))
        assertEquals("devtools_unavailable", t.execute(call("web_capture", """{"id":"1"}""")).content.s("error"))
        assertEquals("devtools_unavailable", t.execute(call("web_wait_for", """{"condition":"network_idle"}""")).content.s("error"))
        // Text, address condition not required DevTools
        assertEquals("true", t.execute(call("web_wait_for", """♪ "condition": "text_present", "value": "Being" ♪""")).content.s("met"))
    }

    @Test fun captureListsAndGetsRedactedBody() = runTest {
        val web = FakeWebPort().apply {
            devtools = true
            captured = listOf(resp("1", note = "not_finished"), resp("2", body = "{\"key\":\"sk-abcdefghijklmnopqrstuv\",\"n\":${"1".repeat(30)}}"))
        }
        val t = d(web = web)
        t.go()
        val list = t.execute(call("web_capture", """{"urlContains":"items","method":"GET","sinceLastAction":true}""")).content
        assertEquals(2, list["responses"]!!.jsonArray.size)
        assertFalse("body" in list["responses"]!!.jsonArray[0].jsonObject)
        assertFalse(list.toString(), list.toString().contains("abcdefghijkl"))
        assertTrue(web.calls.contains("captures items GET true"))
        val one = t.execute(call("web_capture", """{"id":"2","maxChars":20}""")).content
        val body = one.s("body")
        assertTrue(body, body.startsWith("<untrusted>\n{\"key\":\"***\""))
        assertTrue(body, body.contains("[truncated:"))
        assertEquals("true", one.s("truncated"))
        assertEquals("not_finished", t.execute(call("web_capture", """{"id":"1"}""")).content.s("bodyNote"))
        assertEquals("capture_not_found", t.execute(call("web_capture", """{"id":"9"}""")).content.s("error"))
    }

    /** The text is cut off by unit maxChars: When the cut point falls in the middle of the emoji, one space is returned, and it does not end with half a proxy. The remaining number of words is calculated based on the actual cut point. */
    @Test fun captureBodyIsNotCutInsideAnEmoji() = runTest {
        // {"t":" is 6 units, 14 x followed by 🎉: the 21st unit is its high proxy; the entire section has 28 units
        val body = "{\"t\":\"" + "x".repeat(14) + "🎉tail\"}"
        val t = d(web = FakeWebPort().apply { devtools = true; captured = listOf(resp("1", body = body)) })
        t.go()
        val one = t.execute(call("web_capture", """{"id":"1","maxChars":21}""")).content
        assertEquals("<untrusted>\n{\"t\":\"" + "x".repeat(14) + "\n…[truncated: 8 more characters]\n</untrusted>", one.s("body"))
        assertEquals("true", one.s("truncated"))
    }

    @Test fun waitValidatesAndReportsOutcome() = runTest {
        val web = FakeWebPort().apply { devtools = true; waitOutcome = WaitOutcome(false, 3000, "https://shop.example.com/done") }
        val t = d(web = web)
        t.go()
        assertEquals("invalid_arguments", t.execute(call("web_wait_for", """{"condition":"text_present"}""")).content.s("error"))
        assertEquals("invalid_arguments", t.execute(call("web_wait_for", """{"condition":"network_idle","seconds":20}""")).content.s("error"))
        assertEquals("invalid_arguments", t.execute(call("web_wait_for", """{"condition":"element"}""")).content.s("error"))
        val r = t.execute(call("web_wait_for", """{"condition":"url_contains","value":"done","seconds":3}""")).content
        assertEquals("false", r.s("met")); assertEquals("3000", r.s("waitedMs"))
        assertTrue(web.calls.contains("wait url_contains done 3000"))
    }

    @Test fun unsettledActionIsNoted() = runTest {
        val web = FakeWebPort().apply { result = ActionResult.Ok(changed = true, settled = false) }
        val t = d(web = web)
        t.go()
        val sid = t.execute(call("web_observe")).content.s("snapshotId")
        val r = t.execute(call("web_tap", """{"ref":"@e1","snapshotId":"$sid"}""")).content
        assertEquals("false", r.s("settled"))
        assertTrue(r.s("hint"), r.s("hint").contains("still loading"))
        web.result = ActionResult.Ok(changed = true, settled = true)
        assertFalse("settled" in t.execute(call("web_tap", """{"ref":"@e1","snapshotId":"$sid"}""")).content)
    }

    /** Credential fields, JWT, and query parameters with credentials: cannot be seen in the results submitted to the model or in the verification evidence. */
    @Test fun captureSecretsNeverLeaveTheLedger() = runTest {
        val jwt = "eyJhbGciOiJIUzI1NiJ9.eyJzdWIiOiIxMjM0NTY3ODkwIn0.dozjgNryP4J3jVmNHl0w5N_XgL0n3I9PlFUP0THsR8U"
        val web = FakeWebPort().apply {
            devtools = true
            captured = listOf(resp("1", body = """{"access_token":"tok-plain-1","user":{"password":"hunter2","name":"Ann"},"x":"$jwt"}""")
                .copy(url = "https://api.example.com/me?session_id=s-plain-2&page=1"))
        }
        val t = d(web = web)
        t.go()
        val out = t.execute(call("web_capture", """{"id":"1"}""")).content.toString() +
            t.execute(call("web_capture")).content.toString() + t.evidence().read(ObsKind.Read, ObsKind.Reply).joinToString()
        for (secret in listOf("tok-plain-1", "hunter2", jwt, "s-plain-2")) assertFalse(secret, out.contains(secret))
        assertTrue(out, out.contains("Ann") && out.contains("page=1"))
    }

    @Test fun captureFlagsRiskControlResponse() = runTest {
        val web = FakeWebPort().apply { devtools = true; captured = listOf(resp("1", body = """♪ "code": ♪ 37, "message": "Your access behavior is abnormal" ♪""")) }
        val t = d(web = web)
        t.go()
        val r = t.execute(call("web_capture", """{"id":"1"}""")).content
        assertEquals("Your access behavior is abnormal", r.s("riskControl"))
        assertTrue(r.s("hint"), r.s("hint").contains("access_blocked"))
        web.captured = listOf(resp("2", body = """{"code":0,"message":"Success"}"""))
        assertFalse("riskControl" in t.execute(call("web_capture", """{"id":"2"}""")).content)
    }

    @Test fun pageDwellBeforeChangingPageOnSameSite() = runTest {
        val web = FakeWebPort()
        val t = toolDispatcher(FakeScreen(), web = web, workspacePath = { WorkspacePathCheck.Ok },
            webPacing = { PagePacing.human(kotlin.random.Random(1)) })
        // Pages 1 and 2 are open without waiting (page 1 remains on page)
        assertEquals(0, t.execute(call("web_navigate", """{"url":"https://shop.example.com/list"}""")).waitMs)
        assertEquals(0, t.execute(call("web_navigate", """{"url":"https://shop.example.com/list?page=2"}""")).waitMs)
        val sid = t.execute(call("web_observe")).content.s("snapshotId")
        // Page two is not good enough: fill the stop and write down the call
        val tap = t.execute(call("web_tap", """{"ref":"@e1","snapshotId":"$sid"}"""))
        assertTrue("${tap.waitMs}", tap.waitMs in 1..PagePacing.Limits().firstDwellMs.last)
        // Enough: the next move on the same page varies; typing never changes
        assertEquals(0, t.execute(call("web_tap", """{"ref":"@e1","snapshotId":"$sid"}""")).waitMs)
        // The other sites don't wait
        assertEquals(0, t.execute(call("web_navigate", """{"url":"https://news.example.org/"}""")).waitMs)
    }

    @Test fun pageLimitStopsPageChangesUntilTheUserAnswers() = runTest {
        val web = FakeWebPort()
        val t = toolDispatcher(FakeScreen(), web = web, workspacePath = { WorkspacePathCheck.Ok },
            webPacing = { PagePacing.human(kotlin.random.Random(1), limits = PagePacing.Limits(pageCap = 2)) })
        assertEquals(JsonPrimitive(true), t.go("https://shop.example.com/a")["ok"])
        assertEquals(JsonPrimitive(true), t.go("https://shop.example.com/b")["ok"])
        // This site has two pages of the mission: open, and do nothing to explain why it stopped
        val nav = t.go("https://shop.example.com/c")
        assertEquals("page_limit", nav.s("error"))
        assertTrue(nav.s("message"), nav.s("message").contains("ask_user") && nav.s("message").contains("shop.example.com"))
        assertFalse(web.calls.any { it.startsWith("navigate https://shop.example.com/c") })
        val sid = t.execute(call("web_observe")).content.s("snapshotId")
        assertEquals("page_limit", t.execute(call("web_tap", """{"ref":"@e1","snapshotId":"$sid"}""")).content.s("error"))
        assertFalse(web.calls.any { it.startsWith("tapRef") })
        // Read this page, go to another site
        assertEquals(JsonPrimitive(true), t.go("https://news.example.org/")["ok"])
        // User answered: Keep looking
        t.noteUserAnswer("You want to keep watching?", "Go on")
        assertEquals(JsonPrimitive(true), t.go("https://shop.example.com/c")["ok"])
    }

    // Page limit is viewed only: after external actions ( " communication immediately " ) are made on this site, batches do not stop and stay as they are; other websites are accounted for
    @Test fun pageLimitIsLiftedOnASiteAfterAnOutwardAction() = runTest {
        val web = FakeWebPort().apply {
            packageName = "com.android.chrome"
            elements = listOf(
                UiElement("@e1", "button", "Get in touch now", 900, 130, listOf(800, 100, 999, 160), null, true, false, false),
                UiElement("@e2", "link", "Next position", 540, 1300, listOf(0, 1200, 999, 1400), null, true, false, false),
                UiElement("@e3", "EditText", "See you tomorrow", 500, 1800, listOf(0, 1700, 999, 1900), null, false, true, false),
            )
        }
        val t = toolDispatcher(FakeScreen(), web = web, workspacePath = { WorkspacePathCheck.Ok },
            webPacing = { PagePacing.human(kotlin.random.Random(1), limits = PagePacing.Limits(pageCap = 2)) })
        val sink = object : RunSink { override fun event(e: RunEvent) {} }
        val gate = ConfirmationGate()
        val executor = ActionExecutor(t, OperationGuards(), gate, gate = {}, recorder = ActionRecorder(sink), autonomous = true)
        suspend fun run(name: String, args: String) = executor.run(Part.ToolCall("c", name, args), Origin.Model(1)).execution()
        t.go("https://jobs.example.com/a")
        t.go("https://jobs.example.com/b")
        var sid = t.execute(call("web_observe")).content.s("snapshotId")
        // Just browsing: do it at the limit
        assertEquals("page_limit", run("web_tap", """{"ref":"@e2","snapshotId":"$sid"}""").content.s("error"))
        // External action itself is not stopped (user agrees to send this time)
        gate.declare(ConfirmationRequest(IrrevAction.submit, "Get in touch now", "", null, "jobs.example.com"), "jobs.example.com")
        gate.decide(true, 0)
        val accepted = run("web_tap", """{"ref":"@e1","snapshotId":"$sid"}""").content
        assertEquals("$accepted", JsonPrimitive(true), accepted["ok"])
        assertTrue(web.calls.any { it.startsWith("tapRef @e1") })
        // Afterwards, changing pages on this website will continue as usual, and the changed page will still stay.
        assertEquals(JsonPrimitive(true), run("web_navigate", """{"url":"https://jobs.example.com/c"}""").content["ok"])
        sid = t.execute(call("web_observe")).content.s("snapshotId")
        val next = run("web_tap", """{"ref":"@e2","snapshotId":"$sid"}""")
        assertEquals(JsonPrimitive(true), next.content["ok"])
        assertTrue("${next.waitMs}", next.waitMs > 0)
        // No more user answers
        t.noteUserAnswer("And then?", "Go on")
        for (i in 1..3) assertEquals(JsonPrimitive(true), run("web_navigate", """{"url":"https://jobs.example.com/d$i"}""").content["ok"])
        // The rest of the website is on the books
        t.go("https://shop.example.org/1")
        t.go("https://shop.example.org/2")
        assertEquals("page_limit", t.go("https://shop.example.org/3").s("error"))
    }

    @Test fun carefulSitesDwellLongerAndIdleScrollsAreRecorded() = runTest {
        val web = FakeWebPort()
        val t = toolDispatcher(FakeScreen(), web = web, workspacePath = { WorkspacePathCheck.Ok },
            webPacing = { PagePacing.human(kotlin.random.Random(1)) },
            webPlacePace = { if (it == "jobs.example.com") PlacePace.CAREFUL else PlacePace.NORMAL },
            webIdleScroll = { IdleScroll(kotlin.random.Random(2)) })
        t.go("https://jobs.example.com/list")
        t.go("https://jobs.example.com/list?page=2")
        val sid = t.execute(call("web_observe")).content.s("snapshotId")
        val tap = t.execute(call("web_tap", """{"ref":"@e1","snapshotId":"$sid"}"""))
        assertTrue("${tap.waitMs}", tap.waitMs in PagePacing.Limits.CAREFUL.firstDwellMs)
        // Scroll gently while staying: only enter the running record, not the model
        val idle = web.calls.count { it.startsWith("idle ") }
        assertTrue("$idle", idle in 1..3)
        assertEquals(JsonPrimitive(idle), tap.record["idleScrolls"])
        assertFalse("idleScrolls" in tap.content)
    }

    @Test fun coordinateTapsDoNotIdleScroll() = runTest {
        val web = FakeWebPort()
        val t = toolDispatcher(FakeScreen(), web = web, workspacePath = { WorkspacePathCheck.Ok },
            webPacing = { PagePacing.human(kotlin.random.Random(1)) }, webIdleScroll = { IdleScroll(kotlin.random.Random(2)) })
        t.go("https://shop.example.com/list")
        t.go("https://shop.example.com/list?page=2")
        t.execute(call("web_observe"))
        val tap = t.execute(call("web_tap", """{"x":500,"y":500}"""))
        assertTrue("${tap.waitMs}", tap.waitMs > 0)
        assertTrue(web.calls.none { it.startsWith("idle ") })
    }

    @Test fun idleScrollIsNotCountedAsTheActionsEffect() = runTest {
        val web = FakeWebPort()
        val t = toolDispatcher(FakeScreen(), web = web, workspacePath = { WorkspacePathCheck.Ok },
            webPacing = { PagePacing.human(kotlin.random.Random(1)) }, webIdleScroll = { IdleScroll(kotlin.random.Random(2)) })
        t.go("https://shop.example.com/list")
        t.go("https://shop.example.com/list?page=2")
        val sid = t.execute(call("web_observe")).content.s("snapshotId")
        // Scroll while staying to move the element upward; nothing changes in the point itself (the port does not report any changes)
        web.onIdle = { web.elements = web.elements.map { it.copy(centerY = it.centerY - 40, bounds = listOf(it.bounds[0], it.bounds[1] - 40, it.bounds[2], it.bounds[3] - 40)) } }
        web.result = com.wangzan101.ultronpro.core.screen.uistate.ActionResult.Ok()
        val tap = t.execute(call("web_tap", """{"ref":"@e1","snapshotId":"$sid"}"""))
        assertTrue(web.calls.any { it.startsWith("idle ") })
        // The image before the action is re-readed after rolling: nothing changes, nothing works; the screen is not in the right place, and it's out of date
        assertEquals(tap.content.toString(), "no_effect", tap.content["effect"]!!.jsonObject.s("kind"))
        assertEquals(JsonPrimitive(true), tap.content["interfaceStale"])
    }
}
