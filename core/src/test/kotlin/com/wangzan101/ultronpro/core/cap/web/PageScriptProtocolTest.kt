package com.wangzan101.ultronpro.core.cap.web

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PageScriptProtocolTest {
    private fun details(s: String): JsonObject = Json.parseToJsonElement(s).jsonObject

    @Test fun parsesCalls() {
        val c = PageScriptProtocol.parseCall("""{"id":3,"op":"tap","args":{"ref":"@e2"}}""")!!
        assertEquals(3, c.id); assertEquals("tap", c.op); assertEquals("\"@e2\"", c.args["ref"].toString())
        // No args as an empty object; id for 0
        assertEquals(JsonObject(emptyMap()), PageScriptProtocol.parseCall("""{"id":0,"op":"log"}""")!!.args)
    }

    @Test fun rejectsMalformedCalls() {
        for (bad in listOf("", "nope", "[]", """{"op":"tap"}""", """{"id":"1","op":"tap"}""", """{"id":-1,"op":"tap"}""", """{"id":1,"op":5}""")) {
            assertNull(bad, PageScriptProtocol.parseCall(bad))
        }
    }

    @Test fun settleEmbedsResultAsLiteral() {
        val r = buildJsonObject { put("ok", true); put("value", "a\"b</script>\n") }
        val e = PageScriptProtocol.settle(7, r)
        assertTrue(e.startsWith("globalThis.__ultronproSettle && globalThis.__ultronproSettle(7, {"))
        // JSON escaping ensures that the string will not truncate the expression
        assertTrue("\\\"b" in e && "\\n" in e)
    }

    @Test fun runPassesCodeAsDataNotSource() {
        // Model code is sent as a string to pre-sold AsyncFunction compiled without spelling an expression
        assertEquals("globalThis.__ultronproRun(\"return '1\\\"'\")", PageScriptProtocol.run("return '1\"'"))
    }

    @Test fun errorLineFromStack() {
        // Compiled source code: function head, ") {), 'use strict'; and, in each row of the inner arrow function, the model code starts with the 5 line
        val (msg, line) = PageScriptProtocol.error(details("""{"text":"Uncaught (in promise)","lineNumber":0,
            "exception":{"description":"TypeError: x\n    at eval (ultronpro-script.js:7:9)\n    at ultronpro-prelude.js:80:1"}}"""))
        assertEquals("TypeError: x", msg); assertEquals(3, line)
    }

    @Test fun errorWithoutScriptFrameHasNoLine() {
        val (msg, line) = PageScriptProtocol.error(details("""{"text":"Uncaught","lineNumber":2,
            "exception":{"description":"SyntaxError: Unexpected token '}'\n    at ultronpro-prelude.js:80:16"}}"""))
        assertEquals("SyntaxError: Unexpected token '}'", msg); assertNull(line)
        val (m2, l2) = PageScriptProtocol.error(details("""{"text":"Uncaught 5","lineNumber":0}"""))
        assertEquals("Uncaught 5", m2); assertNull(l2)
    }

    @Test fun onlyPlainJavaScriptGlobalsAreAllowed() {
        // Only ECMAScript itself is allowed; none of them is the browser as a whole, nor can they run strings as codes
        val allowed = PageScriptProtocol.ALLOWED_GLOBALS
        for (g in listOf("document", "window", "self", "globalThis", "location", "fetch", "XMLHttpRequest", "setTimeout", "navigator", "history",
            "localStorage", "frames", "top", "parent", "eval", "Function", "console", "HTMLElement", "Element", "Node", "Event", "CSSStyleSheet",
            "Image", "Option", "WebSocket", "postMessage", "open", "structuredClone", "queueMicrotask", "WebAssembly")) {
            assertFalse(g, g in allowed)
        }
        for (g in listOf("JSON", "Math", "Array", "Object", "Promise", "Map", "Date", "RegExp", "Number", "String")) assertTrue(g, g in allowed)
    }

    @Test fun preludeShadowsEveryGlobalAndClosesStringEval() {
        val p = PageScriptProtocol.PRELUDE
        // Save AsyncFunction before sealing the constructor; the masked name is taken from the global object and its entire prototype chain
        assertTrue(p.indexOf("const AsyncFunction =") < p.indexOf("'constructor', unavailable"))
        assertTrue("for (let o = G; o; o = O.getPrototypeOf(o)) for (const k of O.getOwnPropertyNames(o))" in p)
        for (k in listOf("fixed(G, 'eval', unavailable)", "fixed(G, 'Function', unavailable)", "fixed(G.Error, 'prepareStackTrace', undefined)")) assertTrue(k, k in p)
        // Strict mode, this is undefined, covered names are passed undefined, the last parameter is ultronpro; the return value is only a JSON string
        assertTrue("new AsyncFunction(...shadow, 'ultronpro', \"'use strict';\\nreturn (async () => {\\n\" + code" in p)
        assertTrue("apply(fn, undefined, [...blanks, ultronpro])" in p)
        assertTrue("stringify(r)" in p)
        // The pre-script doesn't touch any of the DOM: objects it's handed over to the model code
        for (dom in listOf("document.", "querySelector", "innerText", "HTMLElement")) assertFalse(dom, dom in p)
        assertTrue(p.trimEnd().endsWith("//# sourceURL=${PageScriptProtocol.PRELUDE_URL}"))
    }

    @Test fun preludeSendsCallsThroughTheOutbox() {
        val p = PageScriptProtocol.PRELUDE
        // Not relying on DevTools binding (then you need to open Runtime): the call is put into the outbox and handed over by __ultronproTake, and the name is also obscured in the model code
        assertTrue("fixed(G, '__ultronproTake'" in p)
        assertTrue(p.indexOf("fixed(G, '__ultronproTake'") < p.indexOf("const shadow"))
        assertTrue(PageScriptProtocol.TAKE.startsWith("globalThis.__ultronproTake("))
        for (op in listOf("snapshot", "read", "query", "queryAll", "text", "tap", "type", "scroll", "navigate", "waitText")) assertTrue(op, "call('$op'" in p)
    }

    @Test fun dynamicImportIsRejected() {
        assertNotNull(PageScriptProtocol.codeProblem("await import('data:text/javascript,1')"))
        assertNotNull(PageScriptProtocol.codeProblem("const m = import ( u )"))
        assertNotNull(PageScriptProtocol.codeProblem("import.meta"))
        assertNull(PageScriptProtocol.codeProblem("const important = 1; return important"))
    }

    @Test fun readerMasksSecretsWithThePageRule() {
        val r = PageScriptProtocol.READER
        // Same rule as page.js
        assertEquals(listOf("password", "hidden"), PageScriptProtocol.SECRET_INPUT_TYPES)
        for (t in listOf("current-password", "new-password", "cc-number", "cc-csc")) assertTrue(t, t in PageScriptProtocol.SECRET_AUTOCOMPLETE)
        // Authentication code frames read as usual: the authentication code is supposed to be seen by ULTRON-PRO, filled in
        assertTrue("one-time-code" !in PageScriptProtocol.SECRET_AUTOCOMPLETE)
        assertTrue("k === 'value' && secret(el)" in r)
        assertTrue("secret(el) ? (el.value ? MASK : '')" in r)
        assertTrue("const textOf = (el) => (secret(el) ? ''" in r)
        assertTrue("k.startsWith('on')" in r)
        // Reader only gives data
        assertTrue(PageScriptProtocol.read(buildJsonObject { put("mode", "count") }).startsWith("globalThis.__ultronproRead({"))
    }

    @Test fun backstopSeesScriptInitiatedRequests() {
        fun req(stack: String) = details("""{"requestId":"1","request":{"url":"https://x/"},"initiator":{"type":"script","stack":$stack}}""")
        assertTrue(PageScriptProtocol.requestFromScript(req("""{"callFrames":[{"url":"ultronpro-script.js","lineNumber":3}]}""")))
        // It's a walk-through parent chain
        assertTrue(PageScriptProtocol.requestFromScript(req("""{"callFrames":[],"parent":{"callFrames":[{"url":"ultronpro-prelude.js"}]}}""")))
        // The page's own script does not count (including the page processing function triggered by ultronpro.tap)
        assertFalse(PageScriptProtocol.requestFromScript(req("""{"callFrames":[{"url":"https://shop.example.com/app.js"}]}""")))
        assertFalse(PageScriptProtocol.requestFromScript(details("""{"requestId":"1","initiator":{"type":"other"}}""")))
    }

    @Test fun backstopStopsNavigationOutsideActions() {
        val nav = details("""{"frameId":"F1","reason":"scriptInitiated","url":"https://evil/"}""")
        assertTrue(PageScriptProtocol.navigationOutsideAction(nav, "F1", inAction = false))
        // ultronpro.tap / ultronpro.navigate When doing it, the page jump is the result of that action
        assertFalse(PageScriptProtocol.navigationOutsideAction(nav, "F1", inAction = true))
        // The subframes don't care
        assertFalse(PageScriptProtocol.navigationOutsideAction(nav, "F2", inAction = false))
    }
}
