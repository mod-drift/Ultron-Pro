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
 * The call to `ultronpro.*` in the page script (web_script) is handed over to the ULTRON-PRO entry point. Ports only handle sending messages:
 * Each call is passed to [[call], and the return value (`{ok, value}` or [`{ok:false, error, message}`) is returned to the script.
 * Page read calls (query, queryAll, text) return `{ok:true, read:{…}}`: parameters have been validated and counted, and the port reads it in the read world.
 */
interface ScriptBridge {
    /** Throw [ScriptAbort] to end the entire script (limit exceeded, need confirmation, stopped by guard, page handed over to user). */
    suspend fun call(op: String, args: JsonObject): JsonObject
    /** `ultronpro.log`: No waiting for a reply. */
    fun log(text: String)
}

class ScriptAbort(val error: String, message: String) : Exception(message)

sealed interface ScriptRun {
    /** Finished; [valueJson] is the JSON of the return value (no return value is null). */
    data class Done(val valueJson: String?) : ScriptRun
    /** Skip the entire page, and the script stops here. */
    data object Navigated : ScriptRun
    /** [error]:script_error | timeout | devtools_unavailable | no_tab_open, or error code for [ScriptAbort]. [line] is the line number in the script (starting from 1). */
    data class Failed(val error: String, val message: String, val line: Int? = null) : ScriptRun
}

/** One call to `ultronpro.*` in the page script. [id] 0 indicates unequal replies (log). */
data class ScriptCall(val id: Int, val op: String, val args: JsonObject)

/**
 * Page script approach: Model code cannot obtain any page objects (by construction, without relying on disable lists).
 * - Script World: A new isolated world, where the pretext script does only two things—compile model code using pre-stored AsyncFunction to place the world's global object
 *   (Including prototype chains) All names are masked as parameters and passed undefined, only allowing [ALLOWED_GLOBALS] (pure ECMAScript built-in, does not touch DOM);
 *   Then block the path that can run strings like code and access global objects (Function constructor family, eval, call stack API). The model code can only be used with `ultronpro`,
 *   Every call to `ultronpro` is a JSON message sent to ULTRON-PRO, and the return is just JSON.
 * - Read world: Another isolated world, only installed fixed [READER] (written by ULTRON-PRO), read DOM according to validated parameters, return pure data (coded for passwords and similar values);
 *   The model code and it are not in the same world, and you can't get any objects in its hands.
 */
object PageScriptProtocol {
    const val SOURCE_URL = "ultronpro-script.js"
    const val PRELUDE_URL = "ultronpro-prelude.js"
    /** Upper limit (milliseconds) for a single ultronpro.wait. */
    const val MAX_WAIT_MS = 10_000
    const val WORLD_PREFIX = "ultronpro-script-"
    const val READER_WORLD_PREFIX = "ultronpro-reader-"
    /** What the script gets when reading the value of a password input box (matching the coding of the runtime record). */
    const val SECRET_MASK = "***"

    /**
     * Input box without reading values: same rules as the page screen reading script (page.js) — password box, hidden fields,
     * and autocomplete labels labeled with passwords and bank cards. The one-time code box reads the value as usual: the verification code is meant to be seen and entered by ULTRON-PRO.
     */
    val SECRET_AUTOCOMPLETE = listOf("current-password", "new-password", "cc-number", "cc-csc", "cc-exp", "cc-exp-month", "cc-exp-year")
    val SECRET_INPUT_TYPES = listOf("password", "hidden")

    /** Global names usable in model code: only the values and functions of ECMAScript itself; none can access the DOM or global objects. */
    val ALLOWED_GLOBALS = listOf(
        "undefined", "NaN", "Infinity", "Object", "Array", "Number", "Boolean", "String", "Symbol", "BigInt", "Date", "RegExp", "Promise",
        "Map", "Set", "WeakMap", "WeakSet", "WeakRef", "JSON", "Math", "Intl", "Reflect", "Proxy",
        "Error", "AggregateError", "EvalError", "RangeError", "ReferenceError", "SyntaxError", "TypeError", "URIError",
        "ArrayBuffer", "DataView", "Int8Array", "Uint8Array", "Uint8ClampedArray", "Int16Array", "Uint16Array", "Int32Array", "Uint32Array",
        "Float32Array", "Float64Array", "BigInt64Array", "BigUint64Array",
        "parseInt", "parseFloat", "isNaN", "isFinite", "encodeURI", "encodeURIComponent", "decodeURI", "decodeURIComponent", "Iterator",
    )

    /** cannot be used as reserved words in the parameter name (strict mode); eval is also blocked. */
    internal val RESERVED = listOf(
        "eval", "arguments", "break", "case", "catch", "class", "const", "continue", "debugger", "default", "delete", "do", "else", "enum",
        "export", "extends", "false", "finally", "for", "function", "if", "import", "in", "instanceof", "new", "null", "return", "super",
        "switch", "this", "throw", "true", "try", "typeof", "var", "void", "while", "with", "yield", "let", "static", "implements",
        "interface", "package", "private", "protected", "public", "await", "async", "ultronpro",
    )

    /** Before line 1 of the model code, there are a few more lines of the compiled source code (`(async function anonymous(…`, [`) {`, [`'use strict';`, [`return (async () => {`). */
    private const val LINE_OFFSET = 4

    private val json = Json { ignoreUnknownKeys = true }

    private fun js(v: List<String>): String = v.joinToString(",", "[", "]") { JsonPrimitive(it).toString() }

    /**
     * Prerequisite scripts loaded into the script world: save the original files you need, block the path where strings are used as code, calculate the names to be obscured, and define `__ultronproRun`.
     * Each ultronpro call is numbered and placed in the outbox, and Kotlin always holds a [TAKE] (which is returned at the next one), resulting in a return with `__ultronproSettle(id, r)`;
     * `__ultronproEnd()` causes all subsequent calls to fail, and the pending [TAKE] returns to null. No need for DevTools binding: to bind to open the Runtime, open its page to see the debugger.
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
  // \u628a\u5b57\u7b26\u4e32\u5f53\u4ee3\u7801\u8dd1(\u4f1a\u5728\u5168\u5c40\u4f5c\u7528\u57df\u91cc\u8dd1,\u62ff\u5f97\u5230\u5168\u5c40\u5bf9\u8c61)\u3001\u8c03\u7528\u6808 API(\u62ff\u5f97\u5230\u51fd\u6570\u548c this)
  for (const f of [function () {}, async function () {}, function* () {}, async function* () {}]) fixed(O.getPrototypeOf(f), 'constructor', unavailable);
  fixed(G, 'eval', unavailable);
  fixed(G, 'Function', unavailable);
  fixed(G.Error, 'prepareStackTrace', undefined);

  const pending = new Map();
  let seq = 0, ended = false;
  // \u53d1\u4ef6\u7bb1:Kotlin \u6302\u7740\u7684 __ultronproTake \u7b49\u5728 takers \u91cc,\u6765\u4e00\u6761\u4ea4\u4e00\u6761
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

  // \u8fd9\u4e2a\u4e16\u754c\u5168\u5c40\u5bf9\u8c61\u4e0a(\u542b\u539f\u578b\u94fe)\u7684\u6bcf\u4e2a\u540d\u5b57\u90fd\u906e\u4f4f,\u53ea\u653e\u884c\u7eaf ECMAScript \u5185\u7f6e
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
    // \u6a21\u578b\u4ee3\u7801\u653e\u5728\u91cc\u5c42\u7684\u7bad\u5934\u51fd\u6570\u91cc:\u5b83\u58f0\u660e\u7684\u540d\u5b57(\u54ea\u6015\u548c\u906e\u4f4f\u7684\u540c\u540d)\u5728\u81ea\u5df1\u7684\u4f5c\u7528\u57df\u91cc,\u4e0d\u548c\u53c2\u6570\u51b2\u7a81
    const fn = new AsyncFunction(...shadow, 'ultronpro', "'use strict';\nreturn (async () => {\n" + code + '\n})();\n//# sourceURL=$SOURCE_URL');
    return apply(fn, undefined, [...blanks, ultronpro]).then((r) => (r === undefined ? null : stringify(r)));
  });
})();
//# sourceURL=$PRELUDE_URL
""".trimStart()

    /** Run expressions in the model code (evaluate in the script world, such as Promises). */
    fun run(code: String): String = "globalThis.__ultronproRun(${JsonPrimitive(code)})"

    /**
     * No import is allowed in the model code (lexical checks, block anything outside strings, comments, and regexes): dynamic import runs modules within the global scope to obtain global objects.
     * Returns the problem description, no problem is null.
     */
    fun codeProblem(code: String): String? =
        if (JsSource.usesImport(code)) "import is not available in page scripts (write the word only inside strings or comments)" else null

    /**
     * Read a fixed reader in the world: Press `{mode, selector, fields, limit, maxChars}` to read the DOM, returning only pure data.
     * mode: one (first), all (list and total), count (count), text (visible text combined), has (whether the page text contains the [selector] segment).
     * Password-type values and value attributes are coded; on* attributes are not provided.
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

    /** Expressions read in the reading world according to [spec]. */
    fun read(spec: JsonObject): String = "globalThis.__ultronproRead($spec)"

    /**
     * Catch: When a request is still made, the `Network.requestWillBeSent` initiation call stack will contain model scripts or preface scripts.
     * View the entire stack (including asynchronous parent chains).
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

    /** Catch: When the script is running and there are no UltronPro actions, the main frame must jump—if not caused by UltronPro's actions, all must be blocked. */
    fun navigationOutsideAction(params: JsonObject, mainFrameId: String, inAction: Boolean): Boolean =
        !inAction && (params["frameId"] as? JsonPrimitive)?.contentOrNull == mainFrameId

    private val SCRIPT_URLS = setOf(SOURCE_URL, PRELUDE_URL)

    /** Retrieve the expression of the next message in the outbox (evaluate in the script world, waiting for Promise; After finishing, return null). */
    const val TAKE = "globalThis.__ultronproTake()"

    /** A message in the outbox; Non-valid call is null. */
    fun parseCall(payload: String): ScriptCall? {
        val o = runCatching { json.parseToJsonElement(payload).jsonObject }.getOrNull() ?: return null
        val id = (o["id"] as? JsonPrimitive)?.takeIf { !it.isString }?.intOrNull?.takeIf { it >= 0 } ?: return null
        val op = (o["op"] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: return null
        val args = o["args"] as? JsonObject ?: JsonObject(emptyMap())
        return ScriptCall(id, op, args)
    }

    /** Returns the result of the [id] call. The result is a literal JSON object, directly embedded into the expression. */
    fun settle(id: Int, result: JsonObject): String = "globalThis.__ultronproSettle && globalThis.__ultronproSettle($id, $result)"

    const val END = "globalThis.__ultronproEnd && globalThis.__ultronproEnd()"

    private val STACK_LINE = Regex(Regex.escape(SOURCE_URL) + ":(\\d+):\\d+")

    /**
     * `Runtime.evaluate` exceptionDetails → (description, line number in the script). Line numbers are taken from the position of the model script in the stack, converted to the line written by the model (starting from 1);
     * Syntax errors do not include such stacks, do not report line numbers.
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
