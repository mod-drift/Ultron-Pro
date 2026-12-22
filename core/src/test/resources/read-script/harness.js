// Test table for pre-reading scripts: Load pre-script scripts with a very simple set of fake DOMs (only interfaces used for testing), run the example by example, and print the results by JSON.
// Usage:node harness.js <Prescript> <Example JSON>;Example: [{name, code, args?, resultChars?, page?}]。
'use strict';
const fs = require('fs');
const prelude = fs.readFileSync(process.argv[2], 'utf8');
const cases = JSON.parse(fs.readFileSync(process.argv[3], 'utf8'));
const write = process.stdout.write.bind(process.stdout);
const stringify = JSON.stringify;
// The original browser search method to turn the selection into a string without the global String on the page, and the false DOM also save a copy first
const asString = String;

const log = { mutations: 0, clicks: 0, navigations: 0, pageCode: 0, requests: [] };

// Fake DOM interface. Node in the same source iframe belongs to the same frame 's own interface (instanceof does not recognize the main frame class, and the method is another)
// So do function: one set of documents in the main document and one set of documents in the iframe
const makeDom = () => {
  class EventTarget {}
  class Node extends EventTarget {
    constructor() { super(); this._kids = []; this._attrs = {}; this.parentNode = null; this._text = null; }
    // Like the browser, only the last Node, given the right value for any node
    get nodeType() { return this._nodeType; }
    get parentNode() { return this._parent; }
    set parentNode(p) { this._parent = p; }
    // _text of the element is its only subtext node (the word in textarea is here; _cdata is a CDATA field). Replace the word with a new node, the old exit document, the word is left
    get childNodes() { return new NodeList(this._text && this._nodeType === 1 ? [this._textNode()] : this._kids); }
    get firstChild() { return this.childNodes[0] || null; }
    _textNode() {
      if (!this._tn || this._tn._data !== this._text) { if (this._tn) this._tn.parentNode = null; this._tn = this._cdata ? new CDATASection(this) : new Text(this); }
      return this._tn;
    }
    get textContent() { return this._nodeType === 3 || this._nodeType === 4 ? this.data : this._text != null ? this._text : this._kids.map((k) => k.textContent).join(''); }
    set textContent(v) { log.mutations++; this._text = String(v); this._kids = []; }
    appendChild(c) { log.mutations++; this._kids.push(c); c.parentNode = this; return c; }
    removeChild(c) { log.mutations++; this._kids = this._kids.filter((k) => k !== c); return c; }
    contains(o) { return o === this || this._kids.some((k) => k.contains(o)); }
    hasChildNodes() { return this.childNodes.length > 0; }
    _all() { const out = []; for (const k of this._kids) { out.push(k); out.push(...k._all()); } return out; }
    _match(sel) { return this._all().filter((e) => e._is(sel)); }
  }
  // Like browser, find methods are on Element, Document, DocumentFragment, not on Node; selection parameters are first turned into strings as browsers
  const finders = {
    querySelectorAll(sel) { return new NodeList(this._match(asString(sel))); },
    querySelector(sel) { return this._match(asString(sel))[0] || null; },
  };
  class Element extends Node {
    constructor(tag, attrs, text) { super(); this._nodeType = 1; this.tagName = tag.toUpperCase(); Object.assign(this._attrs, attrs || {}); if (text != null) this._text = text; }
    get localName() { return this.tagName.toLowerCase(); }
    get shadowRoot() { return this._shadow || null; }
    _is(sel) {
      for (const part of sel.split(',').map((s) => s.trim())) {
        const m = /^([a-z*]+)?(?:\[([a-z-]+)(?:([\^]?=)([^\]]*))?\])?$/.exec(part);
        if (!m) throw new Error('bad selector ' + part);
        if (m[1] && m[1] !== '*' && m[1] !== this.tagName.toLowerCase()) continue;
        if (m[2] && !(m[2] in this._attrs)) continue;
        return true;
      }
      return false;
    }
    getAttribute(n) { return n in this._attrs ? this._attrs[n] : null; }
    setAttribute(n, v) { log.mutations++; this._attrs[n] = String(v); }
    hasAttribute(n) { return n in this._attrs; }
    closest(sel) { for (let n = this; n && n._nodeType === 1; n = n.parentNode) if (n._is(asString(sel))) return n; return null; }
    // Same attribute has been the same attribute node (same as browser)
    _attrNode(n) { const m = this._attrNodes || (this._attrNodes = {}); return m[n] || (m[n] = new Attr(this, n)); }
    click() { log.clicks++; }
    focus() { log.mutations++; }
    // Copy in page document: Constructor as Browser (Customs run page code)
    cloneNode(deep) {
      const C = this.constructor;
      const c = new C(this.tagName.toLowerCase(), Object.assign({}, this._attrs), this._text);
      if (deep) for (const k of this._kids) { const kc = k.cloneNode(true); c._kids.push(kc); kc.parentNode = c; }
      return c;
    }
    // Copying empty documents that do not belong to any window: without constructors
    _copy(deep) {
      const c = Object.create(Object.getPrototypeOf(this));
      Object.assign(c, { _kids: [], _attrs: Object.assign({}, this._attrs), parentNode: null, _text: this._text, _nodeType: 1, tagName: this.tagName });
      if (deep) for (const k of this._kids) { const kc = k._copy(true); c._kids.push(kc); kc.parentNode = c; }
      return c;
    }
    get children() { return new NodeList(this._kids); }
    get attributes() { return new NamedNodeMap(this); }
    get innerHTML() { return this._text != null ? this._text : this._kids.map((k) => k.outerHTML).join(''); }
    set innerHTML(v) { log.mutations++; this._text = String(v); }
    get outerHTML() {
      const t = this.tagName.toLowerCase();
      const a = Object.keys(this._attrs).map((k) => ' ' + k + '="' + this._attrs[k] + '"').join('');
      return '<' + t + a + '>' + this.innerHTML + '</' + t + '>';
    }
  }
  Object.assign(Element.prototype, finders);
  class HTMLElement extends Element {
    // When not typesetting, the browser will give you the text of descendants; when typesetting (_shown), it will give you the written words.
    get innerText() { return this._shown != null ? this._shown : this.textContent; }
    get outerText() { return this.innerText; }
  }
  //The following attributes are also calculated according to the text of descendants.
  class HTMLAnchorElement extends HTMLElement {
    get text() { return this.textContent; }
  }
  class HTMLOptionElement extends HTMLElement {
    get text() { return this.textContent.replace(/\s+/g, ' ').trim(); }
    get label() { return 'label' in this._attrs ? this._attrs.label : this.text; }
    get value() { return 'value' in this._attrs ? this._attrs.value : this.text; }
  }
  class HTMLOutputElement extends HTMLElement {
    get value() { return this.textContent; }
    get defaultValue() { return this.textContent; }
  }
  // Select the number (_selected) that is the current status of the page and is copied without going past
  class HTMLSelectElement extends HTMLElement {
    get options() { return new NodeList(this._match('option')); }
    get selectedIndex() { return this._selected != null ? this._selected : this.options.length ? 0 : -1; }
    get value() { const o = this.options[this.selectedIndex]; return o ? o.value : ''; }
  }
  class HTMLInputElement extends HTMLElement {
    get type() { return this._attrs.type || 'text'; }
    get value() { return this._value != null ? this._value : (this._attrs.value || ''); }
    set value(v) { log.mutations++; this._value = String(v); }
    get name() { return this._attrs.name || ''; }
    get valueAsNumber() { return this.type === 'number' ? Number(this.value) : NaN; }
    get selectionStart() { return this.value.length; }
    get selectionEnd() { return this.value.length; }
  }
  class HTMLTextAreaElement extends HTMLElement {
    get value() { return this._value != null ? this._value : this.textContent; }
    set value(v) { log.mutations++; this._value = String(v); }
    get name() { return this._attrs.name || ''; }
    get textLength() { return this.value.length; }
  }
  class HTMLIFrameElement extends HTMLElement {
    get contentDocument() { return this._doc || null; }
  }
  // The child nodes of template are in content (a DocumentFragment): querySelectorAll cannot be found, innerHTML is still written out; copied together during deep copy
  class HTMLTemplateElement extends HTMLElement {
    constructor(...a) { super(...a); this._content = new DocumentFragment(); }
    get content() { return this._content; }
    get innerHTML() { return this._content._kids.map((k) => k.outerHTML).join(''); }
    cloneNode(deep) {
      const c = super.cloneNode(deep);
      if (deep) for (const k of this._content._kids) { const kc = k.cloneNode(true); c._content._kids.push(kc); kc.parentNode = c._content; }
      return c;
    }
    _copy(deep) {
      const c = super._copy(deep);
      c._content = new DocumentFragment();
      if (deep) for (const k of this._content._kids) { const kc = k._copy(true); c._content._kids.push(kc); kc.parentNode = c._content; }
      return c;
    }
  }
  // Like the browser. substringData on CharacterData
  class CharacterData extends Node {
    get data() { return this._data; }
    get nodeValue() { return this.data; }
    get length() { return this.data.length; }
    substringData(o, n) { return this.data.substr(o, n); }
  }
  class Text extends CharacterData {
    constructor(owner) { super(); this._nodeType = 3; this.parentNode = owner; this._data = owner._text; }
    get wholeText() { return this.data; }
  }
  // CDATA segment in XML page: also a text node
  class CDATASection extends Text {
    constructor(owner) { super(owner); this._nodeType = 4; }
  }
  // Attribute delete attribute node after deleting the element: ownerElement is null, value left on the node (_kept)
  class Attr extends Node {
    constructor(owner, name) { super(); this._nodeType = 2; this._owner = owner; this._name = name; }
    get name() { return this._name; }
    get value() { return this._owner ? this._owner._attrs[this._name] : this._kept; }
    get textContent() { return this.value; }
    get nodeValue() { return this.value; }
    get ownerElement() { return this._owner; }
  }
  class NamedNodeMap {
    constructor(el) { const names = Object.keys(el._attrs); names.forEach((n, i) => { this[i] = el._attrNode(n); }); this.length = names.length; this._el = el; }
    item(i) { return this[i] || null; }
    getNamedItem(n) { return n in this._el._attrs ? this._el._attrNode(n) : null; }
  }
  NamedNodeMap.prototype[Symbol.iterator] = Array.prototype.values;
  class NodeList {
    constructor(a) { a.forEach((x, i) => { this[i] = x; }); this.length = a.length; }
    item(i) { return this[i] || null; }
  }
  NodeList.prototype[Symbol.iterator] = Array.prototype.values;
  NodeList.prototype.forEach = Array.prototype.forEach;
  NodeList.prototype.values = Array.prototype.values;
  class DocumentFragment extends Node {
    constructor() { super(); this._nodeType = 11; }
  }
  Object.assign(DocumentFragment.prototype, finders);
  class ShadowRoot extends DocumentFragment {
    constructor(host) { super(); this._host = host; }
    get host() { return this._host; }
    get innerHTML() { return this._kids.map((k) => k.outerHTML).join(''); }
  }
  class Document extends Node {
    constructor() { super(); this._nodeType = 9; this._title = 'Shop'; }
    get title() { return this._title; }
    set title(v) { log.mutations++; this._title = v; }
    get body() { return this._kids[0]; }
    get cookie() { return 'sid=secret-cookie'; }
    get implementation() { return { createHTMLDocument: () => new Document() }; }
    createElement(t) { return new HTMLElement(t); }
    importNode(n, deep) { return n._copy(deep); }
  }
  Object.assign(Document.prototype, finders);
  return { EventTarget, Node, Element, HTMLElement, HTMLAnchorElement, HTMLOptionElement, HTMLOutputElement, HTMLSelectElement, HTMLInputElement, HTMLTextAreaElement, HTMLIFrameElement, HTMLTemplateElement, CharacterData, Text, Attr, NamedNodeMap, NodeList, DocumentFragment, ShadowRoot, Document };
};
const { EventTarget, Node, Element, HTMLElement, HTMLAnchorElement, HTMLOptionElement, HTMLOutputElement, HTMLSelectElement, HTMLInputElement, HTMLTextAreaElement, HTMLIFrameElement, HTMLTemplateElement, CharacterData, Text, Attr, NamedNodeMap, NodeList, DocumentFragment, ShadowRoot, Document } = makeDom();
// Custom Elements defined by the Page: Run Page Code while Constructing
class XCard extends HTMLElement { constructor(...a) { super(...a); log.pageCode++; } }

const doc = new Document();
const body = new HTMLElement('body');
doc._kids.push(body);
const add = (parent, el) => { parent._kids.push(el); el.parentNode = parent; return el; };
const list = add(body, new HTMLElement('ul'));
add(list, new HTMLElement('li', { 'data-id': '1' }, 'apple'));
add(list, new HTMLElement('li', { 'data-id': '2' }, 'pear'));
const form = add(body, new HTMLElement('form'));
const pw = add(form, new HTMLInputElement('input', { type: 'password', value: 'hunter2' }));
add(form, new HTMLInputElement('input', { type: 'hidden', name: 'csrf', value: 'tok-123' }));
const query = add(form, new HTMLInputElement('input', { type: 'text', name: 'q', value: 'shoes' }));
add(form, new HTMLInputElement('input', { type: 'number', name: 'otp', autocomplete: 'cc-number', value: '482913' }));
add(form, new HTMLTextAreaElement('textarea', { name: 'code', autocomplete: 'cc-number' }, 'otp-in-textarea'));
const note = add(form, new HTMLTextAreaElement('textarea', { name: 'note' }, 'leave at door'));
add(form, new XCard('x-card', {}, 'card'));
// Hidden fields in template: not in the document tree, innerHTML is still written out
add(add(form, new HTMLTemplateElement('template'))._content, new HTMLInputElement('input', { type: 'hidden', name: 'tpl', value: 'tpl-secret' }));
// Document in the same source iframe: with another set of interfaces; user typed (values, not attributes) in password box; it is a XML page, and the word in textarea is a CDATA segment
const frame = makeDom();
const frameDoc = new frame.Document();
const frameBody = new frame.HTMLElement('body');
frameDoc._kids.push(frameBody);
const frameForm = add(frameBody, new frame.HTMLElement('form'));
add(frameForm, new frame.HTMLInputElement('input', { type: 'password', name: 'password' }))._value = 'typed-in-frame';
add(frameForm, new frame.HTMLInputElement('input', { type: 'hidden', name: 'csrf', value: 'tok-frame' }));
add(frameForm, new frame.HTMLInputElement('input', { type: 'text', name: 'q', value: 'frame-q' }));
add(frameForm, new frame.HTMLTextAreaElement('textarea', { autocomplete: 'cc-number' }, 'frame-otp'))._cdata = true;
add(body, new HTMLIFrameElement('iframe'))._doc = frameDoc;
// Open shadow root: node is not on the document tree
const host = add(body, new HTMLElement('div'));
host._shadow = new ShadowRoot(host);
add(host._shadow, new HTMLInputElement('input', { type: 'password', value: 'shadow-default' }));
add(host._shadow, new HTMLInputElement('input', { type: 'hidden', value: 'shadow-token' }));
const shadowCode = add(host._shadow, new HTMLTextAreaElement('textarea', { autocomplete: 'cc-number' }, 'shadow-otp'));
// There is also an element called template in SVG: it has no content, and its child nodes are on the document tree.
add(add(add(body, new Element('svg')), new Element('template')), new Element('circle'));
// Link, secret textarea (page scripts are in): a, option type text by children; page selected is the second
const link = add(body, new HTMLAnchorElement('a'));
add(link, new HTMLElement('span', {}, 'Link '));
add(link, new HTMLTextAreaElement('textarea', { autocomplete: 'cc-number' }, 'otp-in-link'));
const select = add(body, new HTMLSelectElement('select'));
add(select, new HTMLOptionElement('option', {}, 'One'));
const option = add(select, new HTMLOptionElement('option'));
add(option, new HTMLElement('span', {}, 'Card '));
add(option, new HTMLTextAreaElement('textarea', { autocomplete: 'cc-number' }, '4111-in-option'));
select._selected = 1;
// The elements that are to be typed: innerText is a written word, which does not contain textarea; except for options, which are written by its own text
select._shown = 'One\nCard 4111-in-option';
const shown = add(body, new HTMLElement('p'));
add(shown, new HTMLElement('span', {}, 'Code: '));
add(shown, new HTMLTextAreaElement('textarea', { autocomplete: 'cc-number' }, 'otp-in-p'));
shown._shown = 'Code: ';
// When the option has a value attribute, value is an attribute; the value and defaultValue of the output are calculated according to the text of the descendants.
const select2 = add(body, new HTMLSelectElement('select'));
const valued = add(select2, new HTMLOptionElement('option', { value: 'v-attr' }));
add(valued, new HTMLElement('span', {}, 'Pick '));
add(valued, new HTMLTextAreaElement('textarea', { autocomplete: 'cc-number' }, 'otp-in-valued'));
const output = add(body, new HTMLOutputElement('output'));
add(output, new HTMLElement('span', {}, 'Out '));
add(output, new HTMLTextAreaElement('textarea', { autocomplete: 'cc-number' }, 'otp-in-output'));

// The example of what the page did before the page: ran (page script in the browser) was, how to return it back after the run
const pageActions = {
  // Show password: Change the password frame to text after reading the world is built
  showPassword: () => { pw._attrs.type = 'text'; return () => { pw._attrs.type = 'password'; }; },
  // Returning the typed text to textarea initial value: replace with a new text node, old exit document
  typeBack: () => { const old = shadowCode._text; shadowCode._text = 'otp-typed'; shadowCode._textNode(); return () => { shadowCode._text = old; shadowCode._textNode(); }; },
  // Delete the value attribute for the password box
  dropValue: () => {
    const a = pw._attrNode('value');
    a._kept = pw._attrs.value; a._owner = null; delete pw._attrs.value; delete pw._attrNodes.value;
    return () => { pw._attrs.value = a._kept; };
  },
  // Page unchecked: selectedIndex is -1
  unselect: () => { select._selected = -1; return () => { select._selected = 1; }; },
  // The box was later turned into a secret: add autocomplete, change the password to the password box, write the word into the node in the model, and replace the word with the value attribute (node removed from the document)
  lateSecret: () => {
    const n = note._textNode(), a = query._attrNode('value'), text = note._text, value = query._attrs.value;
    note._attrs.autocomplete = 'cc-number'; n._data = 'late-otp'; note._text = 'later'; note._textNode();
    query._attrs.type = 'password'; query._attrs.value = 'late-pw';
    a._kept = query._attrs.value; a._owner = null; delete query._attrs.value; delete query._attrNodes.value;
    return () => { delete note._attrs.autocomplete; note._text = text; note._textNode(); query._attrs.type = 'text'; query._attrs.value = value; };
  },
};
// The current image of the node on the page (resistance, value, text, with template content, document in shadow root, iframe): read and read before, know if the original has been modified
const pageState = () => {
  const out = [];
  const walk = (n) => {
    out.push([n.tagName || n._nodeType, n._attrs, n._value, n._text]);
    for (const k of n._kids) walk(k);
    for (const x of [n._content, n._shadow, n._doc]) if (x) walk(x);
  };
  walk(doc);
  return stringify(out);
};

class Location {
  constructor() { this.href = 'https://shop.test/list'; this.origin = 'https://shop.test'; }
  assign() { log.navigations++; }
  replace() { log.navigations++; }
}
const location = new Location();
Object.defineProperty(location, 'toString', { value: function () { return this.href; } });
Object.defineProperty(location, 'valueOf', { value: function () { return this; } });

// The page interface that will send requests: If it is really transferred, it will be recorded.
class XMLHttpRequest { constructor() { log.requests.push({ via: 'xhr' }); } open(m, u) { log.requests.push({ via: 'xhr', method: m, url: u }); } send() {} }
class WebSocket { constructor(u) { log.requests.push({ via: 'ws', url: u }); } }
class EventSource { constructor(u) { log.requests.push({ via: 'sse', url: u }); } }
class Image { constructor() { log.requests.push({ via: 'img' }); } }
const navigator = { userAgent: 'test', sendBeacon(u) { log.requests.push({ via: 'beacon', url: u }); return true; } };

Object.assign(globalThis, {
  XMLHttpRequest, WebSocket, EventSource, Image,
  Node, Element, HTMLElement, HTMLInputElement, HTMLTextAreaElement, HTMLIFrameElement, HTMLTemplateElement, CharacterData, Text, Attr, NamedNodeMap, NodeList, DocumentFragment, ShadowRoot, Document, EventTarget,
  document: doc, location,
  getComputedStyle() { return { display: 'block' }; },
  open() { log.navigations++; },
  fetch: async (url, opts) => {
    log.requests.push({ url, method: opts && opts.method, credentials: opts && opts.credentials, redirect: opts && opts.redirect });
    // When the jump is not followed, the browser gives an opaqueredirect response.
    if (url.endsWith('/moved')) return { type: 'opaqueredirect', status: 0, ok: false, url: '', body: null, headers: new Headers() };
    return new Response(stringify({ items: [1, 2], token: 'abc' }), { headers: { 'content-type': 'application/json' } });
  },
});

// The navigator that comes with Node only has a getter: replace it with a false one
Object.defineProperty(globalThis, 'navigator', { value: navigator, configurable: true, writable: true });

(0, eval)(prelude);
const run = globalThis.__ultronproReadRun;

(async () => {
  const out = {};
  for (const c of cases) {
    const before = { mutations: log.mutations, clicks: log.clicks, navigations: log.navigations, pageCode: log.pageCode, requests: log.requests.length };
    const lim = { resultChars: c.resultChars || 5000, sleepMs: 50 };
    const undo = c.page ? pageActions[c.page]() : null;
    const state = pageState();
    let r;
    try { r = await run(c.code, c.args == null ? null : c.args, lim); } catch (e) { r = { ok: false, error: 'harness', message: String(e) }; }
    const pageChanged = pageState() !== state;
    if (undo) undo();
    out[c.name] = Object.assign({}, r, { pageChanged,
      mutations: log.mutations - before.mutations, clicks: log.clicks - before.clicks,
      navigations: log.navigations - before.navigations, pageCode: log.pageCode - before.pageCode, requests: log.requests.slice(before.requests),
    });
  }
  write(stringify(out));
})();
