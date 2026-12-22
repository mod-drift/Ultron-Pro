package com.wangzan101.ultronpro.core.cap.web

import com.wangzan101.ultronpro.core.safety.guard.JsSource
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject

/**
 * The call of `ultronpro.*` in the page script (web_script) is handed over to the entrance of ULTRON-PRO. The port only transmits calls:
 * Each call is handed over to [call] as is, and the return value (`{ok, value}` or `{ok:false, error, message}`) is handed back to the script as is.
 * The page page call (query, queryAll, text) returns `{ok:true, read:{…}}`: Parameters have been verified, counted, read in the world by the port.
 */
interface ScriptBridge {
    /** Throw [ScriptAbort] to end the entire script (exceeded the upper limit, required confirmation, stopped by the guard, and the page was handed over to the user). */
    suspend fun call(op: String, args: JsonObject): JsonObject
    /** `ultronpro.log`: No waiting for reply. */
    fun log(text: String)
}

class ScriptAbort(val error: String, message: String) : Exception(message)

sealed interface ScriptRun {
    /** Finished running; [valueJson] is the JSON of the return value (no return value is null). */
    data class Done(val valueJson: String?) : ScriptRun
    /** The whole page jumps away and the script stops here. */
    data object Navigated : ScriptRun
    /** [error]:script_error | timeout | devtools_unavailable | no_tab_open, or the error code of [ScriptAbort]. [line] is the line number in the script (starting from 1). */
    data class Failed(val error: String, val message: String, val line: Int? = null) : ScriptRun
}

/** A call to `ultronpro.*` in the page script. [id] is 0 indicating unequal reply (log). */
data class ScriptCall(val id: Int, val op: String, val args: JsonObject)

/**
 * How to use page scripts: The model code cannot get any page objects (by structure, not by disabling the list).
 * - Script world: a new world of isolation, with pre-scripts doing two things -- using the pre-deposited AsyncFunction to compile model codes to get the world to its global object
 * (Including prototype chain) All names are covered as parameters, passed as undefined, and only [ALLOWED_GLOBALS] is allowed (pure ECMAScript built-in, cannot touch DOM);
 * Then block the ways to run strings as code and get global objects (Function constructor family, eval, call stack API). The only model code that can be used is `ultronpro`,
 * Each call of `ultronpro` is a JSON message sent to ULTRON-PRO, and what is returned is only JSON.
 * - Read the world: another isolated world, only installed with a fixed [READER] (written by ULTRON-PRO itself), read the DOM according to the verified parameters, and return pure data (coded values such as passwords);
 * The model code is not in the same world as it and cannot get any objects in its hands.
 */
object PageScriptProtocol {
    const val SOURCE_URL = "ultronpro-script.js"
    const val PRELUDE_URL = "ultronpro-prelude.js"
    /** The upper limit (milliseconds) of a single ultronpro.wait. */
    const val MAX_WAIT_MS = 10_000
    const val WORLD_PREFIX = "ultronpro-script-"
    const val READER_WORLD_PREFIX = "ultronpro-reader-"
    /** What the script gets when it reads the value of an input box such as a password (the same as the coding of the running record). */
    const val SECRET_MASK = "***"

    /**
     * Input box that does not read the value: the same rule as the page screen reading script (page.js) - password box, hidden field,
     * and autocomplete marked password and bank card. The verification code box (one-time-code) reads as usual: the verification code is meant for ULTRON-PRO to see and fill in.
     */
    val SECRET_AUTOCOMPLETE = listOf("current-password", "new-password", "cc-number", "cc-csc", "cc-exp", "cc-exp-month", "cc-exp-year")
    val SECRET_INPUT_TYPES = listOf("password", "hidden")

    /** Global names that can be used in model code: only the values and functions of ECMAScript itself, none of which can pass to the DOM or global objects. */
    val ALLOWED_GLOBALS = listOf(
        "undefined", "NaN", "Infinity", "Object", "Array", "Number", "Boolean", "String", "Symbol", "BigInt", "Date", "RegExp", "Promise",
        "Map", "Set", "WeakMap", "WeakSet", "WeakRef", "JSON", "Math", "Intl", "Reflect", "Proxy",
        "Error", "AggregateError", "EvalError", "RangeError", "ReferenceError", "SyntaxError", "TypeError", "URIError",
        "ArrayBuffer", "DataView", "Int8Array", "Uint8Array", "Uint8ClampedArray", "Int16Array", "Uint16Array", "Int32Array", "Uint32Array",
        "Float32Array", "Float64Array", "BigInt64Array", "BigUint64Array",
        "parseInt", "parseFloat", "isNaN", "isFinite", "encodeURI", "encodeURIComponent", "decodeURI", "decodeURIComponent", "Iterator",
    )

    /** Cannot be used as a parameter name (a reserved word in strict mode); eval is additionally blocked. */
    internal val RESERVED = listOf(
        "eval", "arguments", "break", "case", "catch", "class", "const", "continue", "debugger", "default", "delete", "do", "else", "enum",
        "export", "extends", "false", "finally", "for", "function", "if", "import", "in", "instanceof", "new", "null", "return", "super",
        "switch", "this", "throw", "true", "try", "typeof", "var", "void", "while", "with", "yield", "let", "static", "implements",
        "interface", "package", "private", "protected", "public", "await", "async", "ultronpro",
    )

    /** The model code is in front of the 1 line, and there are several lines of the code that are compiled (`(async function anonymous(…`, `) {`, `'use strict';`, `return (async () => {`). */
    private const val LINE_OFFSET = 4

    private val json = Json { ignoreUnknownKeys = true }

    private fun js(v: List<String>): String = v.joinToString(",", "[", "]") { JsonPrimitive(it).toString() }

    /**
     * Install the pre-script into the script world: save the originals to be used, block the way to run strings as code, figure out the names to be masked, and define `__ultronproRun`.
     * Each ultronpro call is put into the outbox with a number. Kotlin always hangs a [TAKE] (it will be handed back until the next one), and the result is returned with `__ultronproSettle(id, r)`;
     * `__ultronproEnd()` causes subsequent calls to fail and the pending [TAKE] returns null. Binding without DevTools: Binding requires opening Runtime, and the debugger will be visible on the page when it is opened.
     */
    val PRELUDE: String = """
(() => {
  'use strict';
  const G = globalThis, O = Object;
  if (O.prototype.hasOwnProperty.call(G, '__ultronproRun')) return;
  const AsyncFunction = O.getPrototypeOf(async function () {}).constructor;
  const stringify = JSON.stringify, apply = Reflect.apply, timer = G.setTimeout, freeze = O.freeze;
  const fixed = (o, k, v) => { try { O.defineProperty(o, k, { value: v, writable: false, enumerable: false, configurable: false }); } catch (e) {} };
  const unavailable = function () { throw new TypeError('not available in web_script: the script has no access to the page; use ultronpro.*'); };
  // Run string as code (run in the global sphere, get a global object), call the stack API (take a function and this)
  for (const f of [function () {}, async function () {}, function* () {}, async function* () {}]) fixed(O.getPrototypeOf(f), 'constructor', unavailable);
  fixed(G, 'eval', unavailable);
  fixed(G, 'Function', unavailable);
  fixed(G.Error, 'prepareStackTrace', undefined);

  const pending = new Map();
  let seq = 0, ended = false;
  // Outbox: Kotlin hanged __ultronproTake Waiting in takers One to hand over
  const outbox = [], takers = [];
  const post = (s) => { const t = takers.shift(); if (t) t(s); else outbox.push(s); };
  fixed(G, '__ultronproTake', () => new Promise((r) => {
    if (outbox.length) r(outbox.shift()); else if (ended) r(null); else takers.push(r);
  }));
  const call = (op, args) => new Promise((resolve, reject) => {
    if (ended) { reject(new Error('script_ended')); return; }
    const id = ++seq;
    pending.set(id, { resolve, reject });
    post(stringify({ id, op, args: args || {} }));
  });
  fixed(G, '__ultronproSettle', (id, r) => {
    const p = pending.get(id);
    if (!p) return;
    pending.delete(id);
    if (r && r.ok) { p.resolve(r.value); return; }
    const e = new Error(((r && r.error) || 'failed') + (r && r.message ? ': ' + r.message : ''));
    e.code = r && r.error;
    p.reject(e);
  });
  fixed(G, '__ultronproEnd', () => {
    ended = true;
    for (const p of pending.values()) p.reject(new Error('script_ended'));
    pending.clear();
    for (const t of takers.splice(0)) t(null);
  });
  const sleep = (ms) => new Promise((r) => timer(r, ms));
  const refOf = (r) => (r && typeof r === 'object') ? r.ref : r;
  const str = (x) => { if (typeof x === 'string') return x; try { return stringify(x); } catch (e) { return String(x); } };
  const ultronpro = freeze({
    snapshot: () => call('snapshot'),
    read: (opts) => call('read', opts || {}),
    query: (selector, opts) => call('query', { selector, ...(opts || {}) }),
    queryAll: (selector, opts) => call('queryAll', { selector, ...(opts || {}) }),
    text: (selector, opts) => call('text', { selector: selector || 'body', ...(opts || {}) }),
    tap: (ref) => call('tap', { ref: refOf(ref) }),
    type: (ref, text, opts) => call('type', { ref: refOf(ref), text, enter: !!(opts && opts.enter) }),
    scroll: (direction, opts) => call('scroll', { direction, ...(opts || {}) }),
    navigate: (url) => call('navigate', { url }),
    wait: async (w) => {
      if (typeof w === 'number') { await sleep(Math.max(0, Math.min(w, $MAX_WAIT_MS))); return true; }
      if (!w || typeof w.text !== 'string' || !w.text) throw new Error('invalid_arguments: ultronpro.wait takes milliseconds or {text, timeoutMs}');
      return call('waitText', { text: w.text, timeoutMs: w.timeoutMs });
    },
    log: (...xs) => { if (!ended) post(stringify({ id: 0, op: 'log', args: { text: xs.map(str).join(' ') } })); },
  });

  // Every name on the world's global object (with a prototype chain) is covered, only the pure ECMAScript is built in
  const ALLOWED = new Set(${js(ALLOWED_GLOBALS)});
  const RESERVED = new Set(${js(RESERVED)});
  const names = new Set(['globalThis', 'window', 'self', 'document', 'location', 'top', 'parent', 'frames', 'opener']);
  for (let o = G; o; o = O.getPrototypeOf(o)) for (const k of O.getOwnPropertyNames(o)) {
    if (/^[A-Za-z_$][\w$]*$/.test(k) && !ALLOWED.has(k) && !RESERVED.has(k)) names.add(k);
  }
  names.add('__ultronproRun');
  const shadow = [...names];
  const blanks = shadow.map(() => undefined);
  fixed(G, '__ultronproRun', (code) => {
    // model code in the inner layer of arrow function: it says that the name (even the same name as the masked name) is in its own domain and does not conflict with parameters
    const fn = new AsyncFunction(...shadow, 'ultronpro', "'use strict';\nreturn (async () => {\n" + code + '\n})();\n//# sourceURL=$SOURCE_URL');
    return apply(fn, undefined, [...blanks, ultronpro]).then((r) => (r === undefined ? null : stringify(r)));
  });
})();
//# sourceURL=$PRELUDE_URL
""".trimStart()

    /** Expressions for running model code (evaluated in the script world, etc. Promise). */
    fun run(code: String): String = "globalThis.__ultronproRun(${JsonPrimitive(code)})"

    /**
     * There is no import allowed in the model code (check lexically, block if it appears outside of strings, comments, and regular expressions): dynamic import runs the module in the global scope and gets the global object.
     * Returns the problem description, if there is no problem, it will be null.
     */
    fun codeProblem(code: String): String? =
        if (JsSource.usesImport(code)) "import is not available in page scripts (write the word only inside strings or comments)" else null

    /**
     * Read the fixed reader in the world: press `{mode, selector, fields, limit, maxChars}` to read the DOM and only return pure data.
     * mode: one (the first), all (list and total), count (number), text (the combined visible text), has (whether there is the word [selector] in the page text).
     * Values such as passwords are coded with the value attribute, but the on* attribute is not given.
     */
    val READER: String = """
(() => {
  'use strict';
  if (Object.prototype.hasOwnProperty.call(globalThis, '__ultronproRead')) return;
  const MASK = '$SECRET_MASK';
  const SECRET_AC = new Set(${js(SECRET_AUTOCOMPLETE)});
  const SECRET_TYPES = new Set(${js(SECRET_INPUT_TYPES)});
  const secret = (el) => {
    if (el instanceof HTMLInputElement && SECRET_TYPES.has(String(el.type).toLowerCase())) return true;
    if (!(el instanceof HTMLInputElement) && !(el instanceof HTMLTextAreaElement)) return false;
    const ac = el.getAttribute('autocomplete');
    return !!ac && ac.toLowerCase().split(/\s+/).some((t) => SECRET_AC.has(t));
  };
  const clip = (s, n) => (s.length > n ? s.slice(0, n) : s);
  const textOf = (el) => (secret(el) ? '' : String(el.innerText ?? el.textContent ?? '').trim());
  const item = (el, f, n) => {
    const o = { tag: el.tagName.toLowerCase() };
    if (f.includes('text')) o.text = clip(textOf(el), n);
    if (f.includes('attrs')) {
      o.attrs = {};
      for (const a of el.attributes) {
        const k = a.name.toLowerCase();
        if (k.startsWith('on')) continue;
        o.attrs[k] = k === 'value' && secret(el) ? (a.value ? MASK : '') : clip(a.value, n);
      }
    }
    if (f.includes('value')) {
      o.value = 'value' in el ? (secret(el) ? (el.value ? MASK : '') : clip(String(el.value), n)) : null;
      if (el instanceof HTMLInputElement && (el.type === 'checkbox' || el.type === 'radio')) o.checked = el.checked;
      if (el instanceof HTMLSelectElement) o.selected = Array.from(el.selectedOptions, (x) => clip(x.text, n));
    }
    if (f.includes('box')) {
      const r = el.getBoundingClientRect(), w = innerWidth || 1, h = innerHeight || 1;
      o.box = { x: Math.round(r.x), y: Math.round(r.y), width: Math.round(r.width), height: Math.round(r.height),
        center: { x: Math.round(Math.min(999, Math.max(0, (r.x + r.width / 2) / w * 999))), y: Math.round(Math.min(999, Math.max(0, (r.y + r.height / 2) / h * 999)) ) },
        visible: r.width > 0 && r.height > 0 && r.bottom > 0 && r.right > 0 && r.top < h && r.left < w };
    }
    return o;
  };
  Object.defineProperty(globalThis, '__ultronproRead', { value: (q) => {
    if (q.mode === 'has') return { ok: true, value: String(document.body ? document.body.innerText : '').includes(q.selector) };
    let list;
    try { list = document.querySelectorAll(q.selector); } catch (e) { return { ok: false, error: 'invalid_selector', message: String(e.message) }; }
    if (q.mode === 'count') return { ok: true, value: list.length };
    if (q.mode === 'text') {
      let t = '';
      for (const el of list) { const s = textOf(el); if (s) t += (t ? '\n' : '') + s; if (t.length >= q.maxChars) break; }
      return { ok: true, value: clip(t, q.maxChars) };
    }
    const items = [];
    for (let i = 0; i < list.length && items.length < q.limit; i++) items.push(item(list[i], q.fields, q.maxChars));
    return { ok: true, value: q.mode === 'one' ? (items[0] || null) : { items, total: list.length } };
  } });
})();
""".trimStart()

    /** An expression read according to [spec] in the reading world. */
    fun read(spec: JsonObject): String = "globalThis.__ultronproRead($spec)"

    /**
     * Bottom line: When the script still issues a request, there will be a model script or a pre-script in the call stack of `Network.requestWillBeSent`.
     * View the entire stack (including the asynchronous parent chain).
     */
    fun requestFromScript(params: JsonObject): Boolean {
        var stack = (params["initiator"] as? JsonObject)?.get("stack") as? JsonObject
        var depth = 0
        while (stack != null && depth++ < 32) {
            val frames = stack["callFrames"] as? JsonArray
            if (frames != null && frames.any { ((it as? JsonObject)?.get("url") as? JsonPrimitive)?.contentOrNull in SCRIPT_URLS }) return true
            stack = stack["parent"] as? JsonObject
        }
        return false
    }

    /** Bottom line: When the script is running and there is no ultronpro action in progress, the main frame will jump - if it is not caused by the ultronpro action, it will be blocked. */
    fun navigationOutsideAction(params: JsonObject, mainFrameId: String, inAction: Boolean): Boolean =
        !inAction && (params["frameId"] as? JsonPrimitive)?.contentOrNull == mainFrameId

    private val SCRIPT_URLS = setOf(SOURCE_URL, PRELUDE_URL)

    /** Get the expression of the next message in the outbox (evaluate in the script world, wait for Promise; return null after closing). */
    const val TAKE = "globalThis.__ultronproTake()"

    /** A message in the outbox; null if not a valid call. */
    fun parseCall(payload: String): ScriptCall? {
        val o = runCatching { json.parseToJsonElement(payload).jsonObject }.getOrNull() ?: return null
        val id = (o["id"] as? JsonPrimitive)?.takeIf { !it.isString }?.intOrNull?.takeIf { it >= 0 } ?: return null
        val op = (o["op"] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: return null
        val args = o["args"] as? JsonObject ?: JsonObject(emptyMap())
        return ScriptCall(id, op, args)
    }

    /** Returns the result of the [id]th call. The result is a JSON object literal, directly embedded in the expression. */
    fun settle(id: Int, result: JsonObject): String = "globalThis.__ultronproSettle && globalThis.__ultronproSettle($id, $result)"

    const val END = "globalThis.__ultronproEnd && globalThis.__ultronproEnd()"

    private val STACK_LINE = Regex(Regex.escape(SOURCE_URL) + ":(\\d+):\\d+")

    /**
     * exceptionDetails of `Runtime.evaluate` → (description, line number in script). The line number takes the position of the model script in the call stack and converts it to the line number written by the model (starting from 1);
     * Syntax error: There is no such stack, and the line number is not reported.
     */
    fun error(details: JsonObject): Pair<String, Int?> {
        val exception = details["exception"] as? JsonObject
        val description = (exception?.get("description") as? JsonPrimitive)?.contentOrNull
            ?: (exception?.get("value") as? JsonPrimitive)?.contentOrNull
        val text = (details["text"] as? JsonPrimitive)?.contentOrNull
        val message = description?.lineSequence()?.firstOrNull()?.takeIf { it.isNotBlank() } ?: text ?: "script failed"
        val line = description?.let { STACK_LINE.find(it) }?.groupValues?.get(1)?.toIntOrNull()?.let { it - LINE_OFFSET }?.takeIf { it >= 1 }
        return message to line
    }
}
