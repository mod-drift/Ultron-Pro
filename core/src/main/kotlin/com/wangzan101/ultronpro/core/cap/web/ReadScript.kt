package com.wangzan101.ultronpro.core.cap.web

import com.wangzan101.ultronpro.core.model.takeWhole
import com.wangzan101.ultronpro.core.run.record.Redactor
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import java.net.URI

const val READ_SCRIPT_DEFAULT_TIMEOUT_MS = 10_000
const val READ_SCRIPT_MAX_TIMEOUT_MS = 30_000
/** How long can you wait for a single sleep? */
const val READ_SLEEP_MAX_MS = 5_000

/**
 * Approach to reading scripts (web_evaluate_js, site commands): Run in an isolated world of the current tag main framework, where you can see the real DOM but not the original.
 * - Model code is compiled as web_script: the names on the global objects of this world are masked as parameters, leaving only the built-in ECMAScript and the names provided below
 *   (document、window、location、fetch、state、args、sleep、getComputedStyle、URL、URLSearchParams)。
 * - All page objects provided are wrapped: read attributes as read (enclosing an additional layer of objects read), write, delete, define attributes, and modify prototypes all report read_only;
 *   Functions can only be tuned by registered read-only methods (lookup, read properties, quantity position, iteration); other functions (clicking, focusing, submitting, modifying DOM, opening windows, jumping) are read_only.
 *   Native functions only get the original; the model always gets the wrapper; Built-in objects the model can encounter are frozen first, global names set to read-only, and they cannot be changed to cut originals or replace functions needed for checking.
 * - Values in input fields such as passwords, hidden fields, and bank cards read as `***` (CAPTCHA boxes read normally), while only [SECRET_FIELD_PROPS] on the input box interface can be read;
 *   Same applies to iframes, shadow roots, and templates (recognize nodes with native getter, not instanceof). innerHTML is used to code copies that do not belong to any window, without running page code;
 *   When the outer element contains a secret textarea with words, a type like textContent is also taken on the copy. The child text node of the secret textarea and the value attribute node of the secret input box read as `***`,
 *   After getting it, it also leaves the page.
 *   If selecting elements by value attribute doesn't work (it can guess the value bit by bit), the selector first restores according to CSS rules before checking ([SelectorPolicy]).
 *   The selector and property name parameters are first converted to strings, only once: the one being checked is the one passed to the browser.
 * - Read scripts without touching the network: fetch calls report blocked_network([NETWORK_MESSAGE]); XMLHttpRequest、sendBeacon、WebSocket、EventSource、
 *   The new Image() type is also called and constructed by wrapping blocked_network; Creating elements and modifying src/href is essentially editing the page (read_only). Only what the page already has can be read.
 * - state is the object that remains in the reading world for this tag: multiple read scripts on the same page are shared; If the page changes, the document disappears.
 * Catch (in DevTools events): Any network request made by the script, or the main framework jumping while running, caused the script read to end with an error.
 */
object ReadScriptProtocol {
    /** Instructions for reading scripts when trying to use the network. */
    const val NETWORK_MESSAGE = "network access is not allowed in read scripts; use web_capture to read what the page loaded"

    /** Names of page functions and constructors that can send requests: Wrapped calls, constructed time blocked_network (not just read_only), clearly explaining why. */
    val NETWORK_NAMES = listOf(
        "fetch", "sendBeacon", "XMLHttpRequest", "WebSocket", "EventSource", "Image", "Audio", "Request",
        "Worker", "SharedWorker", "RTCPeerConnection", "importScripts",
    )

    const val WORLD_PREFIX = "ultronpro-read-"
    const val SOURCE_URL = "ultronpro-read.js"
    const val PRELUDE_URL = "ultronpro-read-prelude.js"
    const val MASK = PageScriptProtocol.SECRET_MASK

    /** In the model code, besides the built-in ECMAScript, the names that can be used are also the order of passing parameters. */
    val PROVIDED = listOf("document", "window", "location", "fetch", "state", "args", "sleep", "getComputedStyle", "URL", "URLSearchParams")

    /**
     * Read-only methods that can be called via packaging are based on interfaces. Skips not found on the prototype (WebView varies by system version).
     * An interface with Symbol.iterator also allows its iterator to be allowed.
     */
    val READ_METHODS: Map<String, List<String>> = linkedMapOf(
        "Node" to listOf("contains", "hasChildNodes", "getRootNode", "compareDocumentPosition", "isEqualNode", "isSameNode", "lookupPrefix", "lookupNamespaceURI", "isDefaultNamespace"),
        "Element" to listOf(
            "querySelector", "querySelectorAll", "closest", "matches", "webkitMatchesSelector", "getAttribute", "getAttributeNS", "getAttributeNames",
            "hasAttribute", "hasAttributeNS", "hasAttributes", "getElementsByClassName", "getElementsByTagName", "getElementsByTagNameNS",
            "getBoundingClientRect", "getClientRects", "checkVisibility",
        ),
        "Document" to listOf(
            "querySelector", "querySelectorAll", "getElementById", "getElementsByClassName", "getElementsByTagName", "getElementsByTagNameNS",
            "getElementsByName", "elementFromPoint", "elementsFromPoint", "hasFocus",
        ),
        "DocumentFragment" to listOf("querySelector", "querySelectorAll", "getElementById"),
        "CharacterData" to listOf("substringData"),
        "NodeList" to listOf("item", "forEach", "entries", "keys", "values"),
        "HTMLCollection" to listOf("item", "namedItem"),
        "HTMLFormControlsCollection" to listOf("namedItem"),
        "HTMLOptionsCollection" to listOf("item", "namedItem"),
        "HTMLSelectElement" to listOf("item", "namedItem"),
        "HTMLAnchorElement" to listOf("toString"),
        "HTMLAreaElement" to listOf("toString"),
        "NamedNodeMap" to listOf("item", "getNamedItem", "getNamedItemNS"),
        "DOMTokenList" to listOf("item", "contains", "forEach", "entries", "keys", "values"),
        "CSSStyleDeclaration" to listOf("getPropertyValue", "getPropertyPriority", "item"),
        "DOMRectReadOnly" to listOf("toJSON"),
        "DOMRectList" to listOf("item"),
        "MediaQueryList" to listOf(),
    )

    /** Read-only methods on the global object itself. */
    val GLOBAL_READ_METHODS = listOf("getComputedStyle", "matchMedia")

    /** Attributes that cannot be read: Cookies, local storage (login credentials are often included). */
    val DENIED_PROPS = listOf("cookie", "localStorage", "sessionStorage", "indexedDB", "caches", "cookieStore", "credentials", "serviceWorker", "clipboard", "openDatabase")

    /**
     * Secret input boxes (password boxes, hidden fields, bank cards, etc.) and their own interfaces (HTMLInputElement, HTMLTextAreaElement) can be read aloud: predetermined settings on the page and do not change based on the content you enter.
     * Other properties on the interface read `***`: valueAsNumber, valueAsDate, selectionStart / selectionEnd, textLength, validity, validationMessage,
     * and newly added browsers; The method is still packaged as before, and whether it can be adjusted through [READ_METHODS] management. For the value and textContent classes, assign values to `***` or empty.
     */
    val SECRET_FIELD_PROPS = listOf(
        "type", "name", "form", "labels", "list", "placeholder", "autocomplete", "disabled", "readOnly", "required", "willValidate",
        "maxLength", "minLength", "size", "pattern", "min", "max", "step", "multiple", "dirName", "cols", "rows", "wrap",
        "formAction", "formEnctype", "formMethod", "formNoValidate", "formTarget",
    )

    /** Freeze the built-in objects (including prototypes) before handing them over to the model, and set the global names to read-only: the model cannot modify them, so it cannot intercept the original parts passed in the package or replace the functions needed for checking. */
    private val FROZEN = PageScriptProtocol.ALLOWED_GLOBALS.filter { it !in setOf("undefined", "NaN", "Infinity") } + listOf("URL", "URLSearchParams")

    /** Before line 1 of the model code, there are a few lines left in the compiled source code (`(async function anonymous(…`, [`) {`, `'use strict';`, `return (`, or blank lines). */
    private const val LINE_OFFSET = 4

    private fun js(v: Collection<String>): String = v.joinToString(",", "[", "]") { JsonPrimitive(it).toString() }

    private fun jsMap(m: Map<String, List<String>>): String = m.entries.joinToString(",", "{", "}") { (k, v) -> JsonPrimitive(k).toString() + ":" + js(v) }

    /** Pre-loading scripts for loading the read world: freeze built-in objects, register modulated methods, define wrappers, `__ultronproReadRun` and [`__ultronproReadStop`. Pretending to be done then pretending not to do anything. */
    val PRELUDE: String = """
(() => {
  'use strict';
  const G = globalThis, O = Object, R = Reflect;
  if (O.prototype.hasOwnProperty.call(G, '__ultronproReadRun')) return;
  const AsyncFunction = O.getPrototypeOf(async function () {}).constructor;
  const fnBind = G.Function.prototype.bind;
  const apply = R.apply, rget = R.get, ownKeys = R.ownKeys, getDesc = O.getOwnPropertyDescriptor, getProto = O.getPrototypeOf;
  const freeze = O.freeze, isArray = Array.isArray, keysOf = O.keys, define = O.defineProperty, names = O.getOwnPropertyNames;
  const stringify = JSON.stringify, parseJson = JSON.parse, timer = G.setTimeout;
  const URL_ = G.URL, loc = G.location, doc = G.document;
  const Elem = G.Element, Input = G.HTMLInputElement, Area = G.HTMLTextAreaElement;
  const MASK = '$MASK';
  const fixed = (o, k, v) => { try { define(o, k, { value: v, writable: false, enumerable: false, configurable: false }); } catch (e) {} };
  const fail = (code, message) => { const e = new Error(code + ': ' + message); e.code = code; return e; };
  const deny = (what) => { throw fail('read_only', what + ' is not allowed in a read script; it can only read the page'); };
  const NETWORK = new Set(${js(NETWORK_NAMES)});
  const offline = () => { throw fail('blocked_network', ${JsonPrimitive(NETWORK_MESSAGE)}); };

  // \u628a\u5b57\u7b26\u4e32\u5f53\u4ee3\u7801\u8dd1\u7684\u8def(\u4f1a\u5728\u5168\u5c40\u4f5c\u7528\u57df\u91cc\u8dd1)\u3001\u8c03\u7528\u6808 API \u5c01\u6389
  const unavailable = function () { throw fail('read_only', 'running code from strings is not available'); };
  const fnKinds = [function () {}, async function () {}, function* () {}, async function* () {}];
  for (const f of fnKinds) fixed(getProto(f), 'constructor', unavailable);
  fixed(G, 'eval', unavailable);
  fixed(G, 'Function', unavailable);
  fixed(G.Error, 'prepareStackTrace', undefined);

  // \u51bb\u4f4f\u6a21\u578b\u78b0\u5f97\u5230\u7684\u5185\u7f6e\u5bf9\u8c61
  const ice = (x) => { if (x && (typeof x === 'object' || typeof x === 'function')) { try { freeze(x); } catch (e) {} } };
  // \u5168\u5c40\u540d\u4e5f\u8bbe\u6210\u53ea\u8bfb:\u4e0d\u7136\u6a21\u578b\u4ee3\u7801\u6539\u5199 String \u5c31\u80fd\u8ba9\u4e0b\u9762\u7684\u68c0\u67e5\u5931\u6548,\u4e4b\u540e\u5728\u8fd9\u4e2a\u4e16\u754c\u91cc\u8dd1\u7684\u8bfb\u811a\u672c\u4e5f\u4e00\u6837
  for (const n of ${js(FROZEN)}) { const v = G[n]; ice(v); if (v && typeof v === 'function') ice(v.prototype); if (v !== undefined) fixed(G, n, v); }
  for (const f of fnKinds) ice(getProto(f));
  const arrayIter = getProto([][Symbol.iterator]());
  for (const p of [arrayIter, getProto(arrayIter), getProto(new Map().entries()), getProto(new Set().values()), getProto(''[Symbol.iterator]())]) ice(p);

  // \u80fd\u7ecf\u5305\u88c5\u8c03\u7528\u7684\u539f\u751f\u51fd\u6570
  const SAFE = new WeakSet();
  const READ = ${jsMap(READ_METHODS)};
  for (const iface of keysOf(READ)) {
    const C = G[iface];
    const p = C && C.prototype;
    if (!p) continue;
    for (const k of READ[iface]) { const d = getDesc(p, k); if (d && typeof d.value === 'function') SAFE.add(d.value); }
    const it = getDesc(p, Symbol.iterator);
    if (it && typeof it.value === 'function') SAFE.add(it.value);
  }
  for (const k of ${js(GLOBAL_READ_METHODS)}) { const d = getDesc(G, k); if (d && typeof d.value === 'function') SAFE.add(d.value); }
  for (const k of ['toString', 'valueOf']) { const d = getDesc(loc, k); if (d && typeof d.value === 'function') SAFE.add(d.value); }
  for (const f of [Array.prototype.values, Array.prototype.keys, Array.prototype.entries, Array.prototype.forEach, arrayIter.next,
    O.prototype.toString, O.prototype.toLocaleString, O.prototype.valueOf, O.prototype.hasOwnProperty, O.prototype.propertyIsEnumerable]) SAFE.add(f);
  // \u7b2c\u4e00\u4e2a\u53c2\u6570\u662f\u9009\u62e9\u5668\u7684;\u7b2c\u51e0\u4e2a\u53c2\u6570\u662f\u5c5e\u6027\u540d\u7684
  const SELECTORS = new WeakSet();
  for (const iface of ['Element', 'Document', 'DocumentFragment']) {
    const p = G[iface] && G[iface].prototype;
    if (p) for (const k of ['querySelector', 'querySelectorAll', 'closest', 'matches', 'webkitMatchesSelector']) { const d = getDesc(p, k); if (d && typeof d.value === 'function') SELECTORS.add(d.value); }
  }
  const ATTRS = new WeakMap();
  for (const [k, i] of [['getAttribute', 0], ['getAttributeNS', 1]]) { const d = Elem && getDesc(Elem.prototype, k); if (d && typeof d.value === 'function') ATTRS.set(d.value, i); }
${SelectorPolicy.JS}  const DENIED = new Set(${js(DENIED_PROPS)});

  // \u4e0d\u8bfb\u503c\u7684\u8f93\u5165\u6846:\u5bc6\u7801\u6846\u3001\u9690\u85cf\u5b57\u6bb5,autocomplete \u6807\u7740\u5bc6\u7801\u3001\u94f6\u884c\u5361\u7684(\u9a8c\u8bc1\u7801\u6846\u7167\u5e38\u8bfb)
  const SECRET_AC = new Set(${js(PageScriptProtocol.SECRET_AUTOCOMPLETE)});
  const SECRET_TYPES = new Set(${js(PageScriptProtocol.SECRET_INPUT_TYPES)});
  // \u8282\u70b9\u662f\u54ea\u79cd\u7528\u539f\u751f getter \u8bfb,\u4e0d\u7528 instanceof:\u540c\u6e90 iframe \u91cc\u7684\u8282\u70b9\u5c5e\u4e8e\u90a3\u4e2a\u6846\u67b6\u81ea\u5df1\u7684\u4e00\u5957\u63a5\u53e3,instanceof \u8ba4\u4e0d\u51fa,\u539f\u751f getter \u7167\u6837\u8ba4
  const getterOf = (C, k) => { const d = C && getDesc(C.prototype, k); return d && d.get; };
  const nodeTypeOf = getterOf(G.Node, 'nodeType'), localNameOf = getterOf(Elem, 'localName'), shadowHostOf = getterOf(G.ShadowRoot, 'host');
  const native = (g, x) => { if (!g || x === null || typeof x !== 'object') return undefined; try { return apply(g, x, []); } catch (e) { return undefined; } };
  // \u8282\u70b9\u7c7b\u578b\u6309\u5bf9\u8c61\u8bb0\u4e0b\u6765(\u540c\u4e00\u4e2a\u5bf9\u8c61\u7684\u7c7b\u578b\u4e0d\u4f1a\u53d8):\u8bfb\u5c5e\u6027\u524d\u591a\u534a\u8981\u5148\u8ba4\u4e00\u6b21\u7c7b\u578b,\u4e0d\u662f\u8282\u70b9\u7684\u5bf9\u8c61(\u96c6\u5408\u3001\u77e9\u5f62\u3001\u6837\u5f0f\u4e00\u7c7b)\u4e0a
  // nodeType \u7684\u539f\u751f getter \u6bcf\u6b21\u90fd\u629b\u9519,\u540c\u4e00\u4e2a\u5bf9\u8c61\u53ea\u8ba4\u4e00\u6b21
  const kinds = new WeakMap();
  const typeOf = (x) => {
    if (x === null || typeof x !== 'object') return undefined;
    let t = kinds.get(x);
    if (t === undefined) { t = native(nodeTypeOf, x) || 0; kinds.set(x, t); }
    return t || undefined;
  };
  const tagOf = (x) => (typeOf(x) === 1 ? native(localNameOf, x) : undefined);
  const secretNow = (el) => {
    const tag = tagOf(el);
    if (tag === 'input') {
      if (SECRET_TYPES.has(String(el.type).toLowerCase())) return true;
    } else if (tag !== 'textarea') return false;
    const ac = el.getAttribute('autocomplete');
    return !!ac && ac.toLowerCase().split(/\s+/).some((t) => SECRET_AC.has(t));
  };
  // \u66fe\u7ecf\u662f\u79d8\u5bc6\u8f93\u5165\u6846\u7684(\u5982\u300c\u663e\u793a\u5bc6\u7801\u300d\u628a type \u6539\u6210 text)\u4e5f\u4e00\u76f4\u6309\u79d8\u5bc6\u7b97:\u4ece\u8bfb\u53d6\u4e16\u754c\u5efa\u8d77\u65f6\u8d77\u76ef\u7740
  const wasSecret = new WeakSet();
  const markIn = (root) => { try { if (secretNow(root)) wasSecret.add(root); for (const x of root.querySelectorAll('input, textarea')) if (secretNow(x)) wasSecret.add(x); } catch (e) {} };
  try {
    new G.MutationObserver((records) => {
      for (const r of records) {
        if (r.type === 'attributes') { if (secretNow(r.target)) wasSecret.add(r.target); } else for (const n of r.addedNodes) if (n.nodeType === 1) markIn(n);
      }
    }).observe(doc, { subtree: true, childList: true, attributes: true, attributeFilter: ['type', 'autocomplete'] });
  } catch (e) {}
  markIn(doc);
  const secret = (el) => secretNow(el) || (!!el && typeof el === 'object' && wasSecret.has(el));
  const SECRET_TEXT = new Set(['value', 'defaultValue', 'textContent', 'innerText', 'outerText', 'innerHTML', 'nodeValue']);
  // \u79d8\u5bc6\u8f93\u5165\u6846\u81ea\u5df1\u63a5\u53e3\u4e0a\u7684\u5c5e\u6027:\u53ea\u6709\u9875\u9762\u5b9a\u597d\u3001\u4e0d\u968f\u5185\u5bb9\u53d8\u7684\u7167\u8bfb,\u522b\u7684(\u542b\u6d4f\u89c8\u5668\u4ee5\u540e\u65b0\u52a0\u7684\u8bfb\u503c\u63a5\u53e3)\u90fd\u662f ***
  const FIELD_SAFE = new Set(${js(SECRET_FIELD_PROPS)});
  const fieldApi = (el, k) => { const tag = tagOf(el); return !!((tag === 'input' && Input && getDesc(Input.prototype, k)) || (tag === 'textarea' && Area && getDesc(Area.prototype, k))); };
  // innerHTML / outerHTML \u4f1a\u5199\u51fa\u7684\u8f93\u5165\u6846:template \u7684\u5185\u5bb9\u4e5f\u4f1a\u5199\u51fa\u6765,\u4f46 querySelectorAll \u627e\u4e0d\u8fdb\u53bb,\u53e6\u5916\u8fdb\u53bb\u627e\u3002
  // \u539f\u4ef6\u548c\u526f\u672c\u6309\u540c\u4e00\u4e2a\u6b21\u5e8f\u5217\u51fa\u6765\u3002\u4e0d\u9012\u5f52(template \u80fd\u5957\u5f88\u591a\u5c42);\u53ea\u6709 HTML \u7684 template \u6709\u5185\u5bb9(SVG \u91cc\u540c\u540d\u7684\u5143\u7d20\u6ca1\u6709);
  // \u67e5\u627e\u7528\u539f\u751f\u65b9\u6cd5(\u8868\u5355\u91cc\u6709\u53eb querySelectorAll \u7684\u63a7\u4ef6\u4e5f\u7167\u6837\u627e)
  const contentOf = getterOf(G.HTMLTemplateElement, 'content');
  const QSA = { 1: Elem && Elem.prototype.querySelectorAll, 9: G.Document && G.Document.prototype.querySelectorAll, 11: G.DocumentFragment && G.DocumentFragment.prototype.querySelectorAll };
  const fields = (node, out) => {
    const todo = [node];
    const inner = (t) => { const c = tagOf(t) === 'template' && native(contentOf, t); if (c) todo.push(c); };
    for (let i = 0; i < todo.length; i++) {
      const n = todo[i], find = QSA[typeOf(n)];
      inner(n);
      if (find) for (const x of apply(find, n, ['input, textarea, template'])) { if (tagOf(x) === 'template') inner(x); else out.push(x); }
    }
    return out;
  };
  // HTML \u91cc\u5e26\u7740\u79d8\u5bc6\u8f93\u5165\u6846\u7684 value \u65f6,\u6539\u5728\u526f\u672c\u4e0a\u6253\u7801\u518d\u53d6\u3002\u54ea\u4e2a\u6846\u6253\u7801\u770b\u539f\u4ef6(\u526f\u672c\u6ca1\u6709\u300c\u66fe\u7ecf\u662f\u79d8\u5bc6\u8f93\u5165\u6846\u300d\u7684\u8bb0\u5f55),\u526f\u672c\u91cc\u540c\u4e00\u4f4d\u7f6e\u7684\u6846\u6253\u7801\u3002
  // \u526f\u672c\u653e\u5728\u4e00\u4efd\u4e0d\u5c5e\u4e8e\u4efb\u4f55\u7a97\u53e3\u7684\u7a7a\u6587\u6863\u91cc(\u5efa\u4e00\u6b21,\u4ee5\u540e\u63a5\u7740\u7528):\u81ea\u5b9a\u4e49\u5143\u7d20\u4e0d\u6784\u9020,\u9875\u9762\u4ee3\u7801\u4e0d\u8dd1,\u8d44\u6e90\u4e0d\u52a0\u8f7d\u3002ShadowRoot \u4e0d\u80fd\u590d\u5236,\u628a\u5b83\u7684\u5b50\u8282\u70b9\u653e\u8fdb\u4e00\u4e2a div\u3002
  // \u8fd9\u6837\u5199\u51fa\u6765\u7684\u683c\u5f0f\u548c\u9875\u9762\u81ea\u5df1\u7684\u6709\u4e24\u5904\u4e0d\u540c,\u4e0d\u5f71\u54cd\u6253\u7801:noscript \u91cc\u7684\u5185\u5bb9\u4f1a\u8f6c\u4e49;XHTML \u9875\u9762\u5199\u6210 HTML \u7684\u683c\u5f0f
  let inert = null;
  // \u6253\u597d\u7801\u7684\u526f\u672c;v \u91cc\u6ca1\u6709\u79d8\u5bc6\u8f93\u5165\u6846\u65f6\u4e3a null,\u526f\u672c\u548c\u539f\u4ef6\u5bf9\u4e0d\u4e0a\u65f6\u4e3a MASK
  const masked = (v) => {
    const root = typeOf(v) !== 1;
    const orig = fields(v, root ? [] : [v]);
    let hit = false;
    for (const x of orig) if (secret(x)) { hit = true; break; }
    if (!hit) return null;
    const d = inert || (inert = doc.implementation.createHTMLDocument(''));
    let c;
    if (root) { c = d.createElement('div'); for (const n of v.childNodes) c.appendChild(d.importNode(n, true)); } else c = d.importNode(v, true);
    const copy = fields(c, root ? [] : [c]);
    if (copy.length !== orig.length) return MASK;
    for (let i = 0; i < copy.length; i++) {
      if (!secret(orig[i])) continue;
      const x = copy[i];
      if (x.hasAttribute('value')) x.setAttribute('value', MASK);
      if (tagOf(x) === 'textarea' && x.textContent) x.textContent = MASK;
    }
    return c;
  };
  const html = (v, k) => { const c = masked(v); return c === null ? rget(v, k, v) : c === MASK ? MASK : rget(c, k, c); };
  // \u79d8\u5bc6 textarea \u91cc\u7684\u5b57\u5c31\u662f\u5b83\u7684\u521d\u59cb\u503c(\u9875\u9762\u628a\u6253\u8fdb\u53bb\u7684\u5b57\u5199\u56de\u521d\u59cb\u503c\u65f6\u4e5f\u5728\u8fd9\u91cc)\u3002\u5916\u5c42\u5143\u7d20\u3001shadow root \u7684 textContent \u5e26\u5f97\u51fa\u6765;
  // \u6ca1\u6e32\u67d3\u51fa\u6765\u7684\u5916\u5c42\u5143\u7d20\u7684 innerText \u4e5f\u662f(\u8fd9\u65f6 innerText \u5c31\u662f textContent);textarea \u5728 option \u91cc\u65f6,\u6e32\u67d3\u51fa\u6765\u7684 innerText \u4e5f\u5e26
  // (option \u6309\u5b83\u7684 text \u5199\u51fa\u6765);a\u3001option \u7684 text,option \u7684 label\u3001value,output \u7684 value\u3001defaultValue \u4e5f\u6309\u5b50\u5b59\u7684\u6587\u5b57\u7b97\u3002
  // \u8fd9\u51e0\u6837\u6539\u5728\u526f\u672c\u4e0a\u6253\u7801\u518d\u53d6\u3002\u6e32\u67d3\u51fa\u6765\u7684\u522b\u7684\u5143\u7d20\u7684 innerText \u4e0d\u542b textarea \u91cc\u7684\u5b57,\u7167\u539f\u6837\u7ed9
  const textOf = getterOf(G.Node, 'textContent'), parentOf = getterOf(G.Node, 'parentNode'), closest = Elem && Elem.prototype.closest;
  // \u7528 Map:\u5c5e\u6027\u540d\u53ef\u4ee5\u662f constructor\u3001__proto__ \u4e00\u7c7b
  const DESC = new Map([['text', new Set(['a', 'option'])], ['label', new Set(['option'])], ['value', new Set(['option', 'output'])], ['defaultValue', new Set(['output'])]]);
  // v \u91cc\u5e26\u5b57\u7684\u79d8\u5bc6 textarea:\u6ca1\u6709\u4e3a 0,\u6709\u4e3a 1,\u6709\u5728 option \u91cc\u7684\u4e3a 2
  const areasIn = (v) => {
    const find = QSA[typeOf(v)];
    let hit = 0;
    if (find) for (const a of apply(find, v, ['textarea'])) if (secret(a) && native(textOf, a)) { hit = 1; if (closest && apply(closest, a, ['option'])) return 2; }
    return hit;
  };
  const text = (v, k) => {
    const x = rget(v, k, v);
    if (!x || typeof x !== 'string') return x;
    const hit = areasIn(v), shown = k === 'innerText' || k === 'outerText';
    if (!hit || (shown && hit === 1 && x !== native(textOf, v))) return x;
    const c = masked(v);
    return c === null ? x : c === MASK ? MASK : DESC.has(k) ? rget(c, k, c) : native(textOf, c);
  };
  // \u62ff\u5230\u8fc7\u7684\u79d8\u5bc6\u6587\u5b57\u8282\u70b9\u8bb0\u4e0b\u6765,\u4e4b\u540e\u4e00\u76f4\u6309\u79d8\u5bc6\u7b97:\u79d8\u5bc6 textarea \u7684\u5b50\u6587\u672c\u8282\u70b9(XML \u9875\u9762\u91cc\u4e5f\u53ef\u80fd\u662f CDATA \u6bb5,\u5b83\u4e5f\u662f\u6587\u672c\u8282\u70b9,\u4e5f\u7b97\u5728\u503c\u91cc)\u3001
  // \u79d8\u5bc6\u8f93\u5165\u6846\u7684 value \u5c5e\u6027\u8282\u70b9\u3002\u9875\u9762\u6362\u6389 textarea \u7684\u5b57(\u628a\u6253\u8fdb\u53bb\u7684\u5b57\u5199\u56de\u521d\u59cb\u503c)\u3001\u5220\u6389 value \u5c5e\u6027\u65f6,\u65e7\u8282\u70b9\u8131\u79bb\u6587\u6863,\u5b57\u8fd8\u5728\u4e0a\u9762\u3002
  // \u8282\u70b9\u5728\u54ea\u4e2a\u6846\u91cc\u4e5f\u8bb0\u4e0b:\u4ea4\u7ed9\u6a21\u578b\u65f6\u6846\u8fd8\u4e0d\u662f\u79d8\u5bc6\u7684,\u540e\u6765\u53d8\u6210\u79d8\u5bc6\u3001\u5b57\u5199\u8fdb\u540c\u4e00\u4e2a\u8282\u70b9\u3001\u8282\u70b9\u5df2\u4e0d\u5728\u90a3\u4e2a\u6846\u91cc(\u8131\u79bb\u4e86\u6587\u6863\u6216\u88ab\u632a\u5230
  // \u522b\u7684\u5143\u7d20\u91cc)\u65f6,\u6309\u90a3\u4e2a\u6846\u7b97
  const held = new WeakSet(), ownerOf = new WeakMap();
  const HELD_TEXT = new Set(['data', 'nodeValue', 'textContent', 'wholeText', 'length', 'value']);
  const substringData = G.CharacterData && G.CharacterData.prototype.substringData;
  const holds = (v) => {
    if (held.has(v)) return true;
    const t = typeOf(v);
    let p;
    if (t === 3 || t === 4) { p = native(parentOf, v); if (tagOf(p) !== 'textarea') p = undefined; }
    else if (t === 2) { if (String(v.name).toLowerCase() !== 'value') return false; p = v.ownerElement; }
    else return false;
    if (p) ownerOf.set(v, p); else p = ownerOf.get(v);
    if (!p || !secret(p)) return false;
    held.add(v);
    return true;
  };
  const readProp = (v, k) => {
    if (typeof k === 'string') {
      if (DENIED.has(k)) deny('reading ' + k);
      if ((k === 'outerHTML' || k === 'innerHTML') && (typeOf(v) === 1 || (k === 'innerHTML' && native(shadowHostOf, v) !== undefined))) return html(v, k);
      if (SECRET_TEXT.has(k) && secret(v)) { const x = rget(v, k, v); return x ? MASK : x; }
      if (!FIELD_SAFE.has(k) && fieldApi(v, k) && secret(v)) { const x = rget(v, k, v); return typeof x === 'function' ? x : MASK; }
      if (HELD_TEXT.has(k) && holds(v)) { const x = rget(v, k, v); return x ? MASK : x; }
      if (k === 'textContent' || k === 'innerText' || k === 'outerText') return text(v, k);
      const tags = DESC.get(k);
      if (tags !== undefined) {
        const tag = tagOf(v);
        // select \u7684 value \u662f\u9875\u9762\u4e0a\u9009\u4e2d\u7684\u90a3\u4e2a option \u7684 value(\u526f\u672c\u91cc\u9009\u4e2d\u7684\u4e0d\u4e00\u5b9a\u662f\u5b83)
        if (tag === 'select' && k === 'value' && areasIn(v)) { const i = rget(v, 'selectedIndex', v); return i < 0 ? '' : readProp(rget(v, 'options', v)[i], k); }
        if (tags.has(tag)) return text(v, k);
      }
    }
    return rget(v, k, v);
  };

  // \u5305\u88c5:\u6a21\u578b\u624b\u91cc\u53ea\u6709\u5305\u88c5,\u539f\u4ef6\u53ea\u4ea4\u7ed9\u539f\u751f\u51fd\u6570
  const toProxy = new WeakMap(), toReal = new WeakMap();
  const wrap = (v, depth) => {
    if (v === null || (typeof v !== 'object' && typeof v !== 'function')) return v;
    if (toReal.has(v)) return v;
    const d = (depth || 0) + 1;
    if (d <= 4 && isArray(v)) { const out = []; for (let i = 0; i < v.length; i++) out.push(wrap(v[i], d)); return out; }
    if (d <= 4 && typeof v === 'object') {
      const proto = getProto(v);
      if (proto === O.prototype || proto === null) {
        const out = {};
        for (const k of keysOf(v)) define(out, k, { value: wrap(v[k], d), enumerable: true, writable: true, configurable: true });
        return out;
      }
    }
    let p = toProxy.get(v);
    if (!p) { holds(v); p = makeProxy(v); toProxy.set(v, p); toReal.set(p, v); }
    return p;
  };
  const toNative = (a) => {
    if (a === null || (typeof a !== 'object' && typeof a !== 'function')) return a;
    const r = toReal.get(a);
    // \u5305\u88c5\u8fc7\u7684\u51fd\u6570\u539f\u6837\u4ea4\u51fa\u53bb:\u8c01\u8c03\u5b83\u90fd\u8fd8\u8981\u8fc7\u68c0\u67e5
    if (r !== undefined) return typeof r === 'function' ? a : r;
    // \u6a21\u578b\u81ea\u5df1\u7684\u56de\u8c03:\u539f\u751f\u51fd\u6570\u4f20\u7ed9\u5b83\u7684\u4e1c\u897f\u5148\u5305\u88c5
    if (typeof a === 'function') return function () { const xs = []; for (let i = 0; i < arguments.length; i++) xs.push(wrap(arguments[i])); return toNative(apply(a, undefined, xs)); };
    return a;
  };
  const nameOf = (f) => { try { return String(f.name || ''); } catch (e) { return ''; } };
  const call = (f, self, xs) => {
    if (!SAFE.has(f)) { if (NETWORK.has(nameOf(f))) offline(); deny('calling ' + (nameOf(f) || 'this function')); }
    const t = toNative(self);
    if (f === substringData && holds(t)) return MASK;
    const args = [];
    for (const x of xs) args.push(toNative(x));
    // \u9009\u62e9\u5668\u3001\u5c5e\u6027\u540d\u5148\u53d8\u6210\u5b57\u7b26\u4e32\u3001\u53ea\u53d8\u4e00\u6b21:\u5bf9\u8c61\u7684 toString \u6bcf\u6b21\u53ef\u4ee5\u7ed9\u4e0d\u4e00\u6837\u7684,\u68c0\u67e5\u7684\u5fc5\u987b\u5c31\u662f\u4ea4\u7ed9\u6d4f\u89c8\u5668\u7684\u90a3\u4e00\u4e2a
    if (SELECTORS.has(f) && args.length) {
      args[0] = String(args[0]);
      if (selectsByValue(args[0])) throw fail('invalid_selector', 'selecting by the value attribute is not allowed; read the value property instead');
    }
    const at = ATTRS.get(f);
    if (at !== undefined && at < args.length) args[at] = String(args[at]);
    if (at !== undefined && secret(t) && String(args[at]).toLowerCase() === 'value') { const x = apply(f, t, args); return x ? MASK : x; }
    return wrap(apply(f, t, args));
  };
  const changing = () => deny('changing the page');
  // \u51fd\u6570\u7684\u5305\u88c5\u7528\u4e00\u4e2a\u7ed1\u5b9a\u8fc7\u7684\u666e\u901a\u51fd\u6570\u5f53\u5e95\u5b50:\u80fd\u88ab new(\u624d\u8d70\u5f97\u5230 construct,\u62a5\u6e05\u695a\u4e3a\u4ec0\u4e48\u4e0d\u884c),\u53c8\u6ca1\u6709\u81ea\u5df1\u7684 prototype(\u4e0d\u788d\u4ee3\u7406\u7684\u7ea6\u675f)
  const makeProxy = (v) => new Proxy(typeof v === 'function' ? apply(fnBind, function () {}, [undefined]) : {}, {
    get: (_, k) => wrap(readProp(v, k)),
    set: changing, defineProperty: changing, deleteProperty: changing, setPrototypeOf: changing, preventExtensions: changing,
    getPrototypeOf: () => null,
    has: (_, k) => k in v,
    ownKeys: () => { const out = []; for (const k of ownKeys(v)) if (!(typeof k === 'string' && DENIED.has(k))) out.push(k); return out; },
    getOwnPropertyDescriptor: (_, k) => {
      if (typeof k === 'string' && DENIED.has(k)) return undefined;
      const d = getDesc(v, k);
      return d ? { value: wrap(readProp(v, k)), writable: false, enumerable: d.enumerable, configurable: true } : undefined;
    },
    apply: (_, self, xs) => call(v, self, xs),
    construct: () => { if (typeof v === 'function' && NETWORK.has(nameOf(v))) offline(); deny('creating page objects'); },
  });

  // \u6a21\u578b\u4ee3\u7801\u80fd\u7528\u7684\u540d\u5b57:\u7eaf ECMAScript \u5185\u7f6e + PROVIDED,\u5176\u4f59\u5168\u5c40\u540d\u90fd\u906e\u4f4f
  const PROVIDED = ${js(PROVIDED)};
  const ALLOWED = new Set(${js(PageScriptProtocol.ALLOWED_GLOBALS)}.concat(PROVIDED));
  const RESERVED = new Set(${js(PageScriptProtocol.RESERVED)});
  const hidden = new Set(['globalThis', 'self', 'top', 'parent', 'frames', 'opener', '__ultronproReadRun', '__ultronproReadStop']);
  for (let o = G; o; o = getProto(o)) for (const k of names(o)) {
    if (/^[A-Za-z_$][\w$]*$/.test(k) && !ALLOWED.has(k) && !RESERVED.has(k)) hidden.add(k);
  }
  const shadow = [...hidden];
  const blanks = shadow.map(() => undefined);
  const params = shadow.concat(PROVIDED);
  const state = {};
  const pageWindow = wrap(G), pageDocument = wrap(doc), pageLocation = wrap(loc), computedStyle = wrap(G.getComputedStyle);
  let generation = 0;
  const STACK_LINE = /ultronpro-read\.js:(\d+):\d+/;
  const KNOWN = new Set(['read_only', 'invalid_selector', 'blocked_network', 'limit_exceeded', 'network_error', 'too_large', 'invalid_arguments', 'script_ended']);
  const failure = (e) => {
    const m = STACK_LINE.exec(String((e && e.stack) || ''));
    const line = m ? Number(m[1]) - $LINE_OFFSET : 0;
    const code = e && typeof e.code === 'string' && KNOWN.has(e.code) ? e.code : 'script_error';
    return { ok: false, error: code, message: String((e && e.message) || e), line: line > 0 ? line : null };
  };

  fixed(G, '__ultronproReadStop', () => { generation++; });
  fixed(G, '__ultronproReadRun', (code, args, lim) => {
    const gen = ++generation;
    const live = () => { if (gen !== generation) throw fail('script_ended', 'the script was stopped'); };
    // \u4e0d\u78b0\u7f51\u7edc:\u8981\u9875\u9762\u80cc\u540e\u7684\u6570\u636e,\u8bfb\u9875\u9762\u81ea\u5df1\u6536\u5230\u7684\u54cd\u5e94(web_capture)
    const pageFetch = () => { live(); offline(); };
    const sleep = (ms) => { live(); return new Promise((done) => timer(done, Math.max(0, Math.min(Number(ms) || 0, lim.sleepMs)))); };
    let fn;
    try {
      fn = new AsyncFunction(...params, "'use strict';\nreturn (\n" + code + '\n);\n//# sourceURL=$SOURCE_URL');
    } catch (e) {
      try {
        fn = new AsyncFunction(...params, "'use strict';\n\n" + code + '\n//# sourceURL=$SOURCE_URL');
      } catch (e2) {
        return Promise.resolve(failure(e2));
      }
    }
    const input = args == null ? undefined : parseJson(stringify(args));
    const ice2 = (x) => { if (x && typeof x === 'object') { for (const k of keysOf(x)) ice2(x[k]); freeze(x); } return x; };
    let running;
    try {
      running = apply(fn, undefined, blanks.concat([pageDocument, pageWindow, pageLocation, pageFetch, state, ice2(input), sleep, computedStyle, URL_, G.URLSearchParams]));
    } catch (e) {
      return Promise.resolve(failure(e));
    }
    return running.then((v) => {
      let s;
      try { s = v === undefined ? 'null' : stringify(v); } catch (e) { return { ok: false, error: 'script_error', message: 'the result is not JSON-serializable: ' + String((e && e.message) || e), line: null }; }
      if (s === undefined) s = 'null';
      const max = lim.resultChars;
      return { ok: true, json: s.length > max ? s.slice(0, max) : s, truncated: s.length > max };
    }, failure);
  });
})();
//# sourceURL=$PRELUDE_URL
""".trimStart()

    /** Run the script expression (evaluate in the read world, wait for Promise, and return by value). [args] is a parameter of the site command. */
    fun run(code: String, args: JsonObject?, resultChars: Int): String =
        "globalThis.__ultronproReadRun(${JsonPrimitive(code)}, ${args ?: "null"}, " +
            "{resultChars: $resultChars, sleepMs: $READ_SLEEP_MAX_MS})"

    /** When the time limit is reached, any sleeping scripts that are still running fail. */
    const val STOP = "globalThis.__ultronproReadStop && globalThis.__ultronproReadStop()"

    /** When the read world is installed, it returns the source of the page (location.origin) without installing null. */
    const val PROBE = "typeof globalThis.__ultronproReadRun === 'function' ? String(location.origin) : null"

    /** The initiating call stack (including the asynchronous parent chain) contains the read script or its pre-script. */
    fun fromScript(params: JsonObject): Boolean {
        var stack = (params["initiator"] as? JsonObject)?.get("stack") as? JsonObject
        var depth = 0
        while (stack != null && depth++ < 32) {
            val frames = stack["callFrames"] as? JsonArray
            if (frames != null && frames.any { ((it as? JsonObject)?.get("url") as? JsonPrimitive)?.contentOrNull in SCRIPT_URLS }) return true
            stack = stack["parent"] as? JsonObject
        }
        return false
    }

    private val SCRIPT_URLS = setOf(SOURCE_URL, PRELUDE_URL)

    /**
     * Bottom line: `Network.requestWillBeSent` is the return when reading a request from a script (or its preceding script). Note: Read the script without touching the network; neither request works.
     * Not read script, sent as null.
     */
    fun requestViolation(params: JsonObject): String? {
        if (!fromScript(params)) return null
        val request = params["request"] as? JsonObject
        val url = (request?.get("url") as? JsonPrimitive)?.contentOrNull.orEmpty()
        val method = (request?.get("method") as? JsonPrimitive)?.contentOrNull ?: "GET"
        return "the script sent a $method request (${url.take(200)}); $NETWORK_MESSAGE"
    }

    /** `scheme://host[:port]`, default port not written; Cannot be read as null. */
    fun originOf(url: String): String? {
        val u = runCatching { URI(url) }.getOrNull() ?: return null
        val scheme = u.scheme?.lowercase() ?: return null
        val host = u.host?.lowercase() ?: return null
        val port = u.port.takeIf { it >= 0 && !(scheme == "https" && it == 443) && !(scheme == "http" && it == 80) }
        return "$scheme://$host" + (port?.let { ":$it" } ?: "")
    }

    /**
     * `__ultronproReadRun` Object → result returned by value. The result is first anxious according to the webpage data rules (credential name field, JWT, long and complex string, Key), then cropped to [EVAL_RESULT_MAX_CHARS].
     * [fresh]: This time I created a new read world (all the previous state stored in the state is gone).
     */
    fun result(value: JsonObject?, fresh: Boolean): EvalJs {
        value ?: return EvalJs.Failed("script_error", "the script produced no readable result")
        fun str(k: String) = (value[k] as? JsonPrimitive)?.takeIf { it.isString }?.content
        if ((value["ok"] as? JsonPrimitive)?.booleanOrNull != true) {
            val line = (value["line"] as? JsonPrimitive)?.intOrNull
            return EvalJs.Failed(str("error") ?: "script_error", (line?.let { "line $it: " } ?: "") + str("message").orEmpty())
        }
        val json = Redactor.pageData(str("json") ?: "null")
        val truncated = (value["truncated"] as? JsonPrimitive)?.booleanOrNull == true || json.length > EVAL_RESULT_MAX_CHARS
        return EvalJs.Ok(json.takeWhole(EVAL_RESULT_MAX_CHARS), truncated, fresh)
    }
}
