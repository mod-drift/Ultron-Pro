package com.wangzan101.ultronpro.cap.web.cdp

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.math.roundToInt

/** The kernel self-reported a brand and version (UA-CH's brands / fullVersionList each takes one version). */
data class Brand(val brand: String, val major: String, val full: String)

/**
 * Desktop web page identity: Linux desktop UA and UA-CH, kernel version numbers are faithfully retained from the native WebView, branding is retained by the kernel itself (excluding Android WebView).
 * Everything readable on the page must correspond to this identity: UA / UA-CH / navigator.platform and viewports, screen, pixel ratios set by simulation ([userAgentOverride],
 * [metricsOverride]、[emulationCalls]); Simulation cannot set up (touch capabilities, pointer and hover media queries, window outlines, WebView-specific traces)
 * Supplemented by the [identityScript] injected at the start of the document. Time zone unchanged, retaining the machine's own usage; The default language is also used locally, when the user selects the language in ULTRON-PRO
 * Replace the request header with navigator.language(s) (see [PageLanguage]).
 * The mobile site remains unchanged; use your real phone identity on your device.
 */
object DesktopProfile {
    /** Desktop viewport width (CSS pixels). */
    const val WIDTH = 1280
    const val FALLBACK_HEIGHT = 800
    /** Desktop tab host display: draw desktop viewport by 1 CSS pixel to 1 pixel. */
    const val HOST_WIDTH = WIDTH
    const val HOST_HEIGHT = 800
    const val HOST_DPI = 160
    const val NAVIGATOR_PLATFORM = "Linux x86_64"
    const val PLATFORM = "Linux"
    /** The height of the parts outside the webpage (tab bar, address bar) in a desktop browser window: the window frame is much higher than the webpage viewport. */
    const val WINDOW_CHROME_PX = 85
    private const val WEBVIEW_BRAND = "Android WebView"
    private val CHROME = Regex("""Chrome/(\d+)((?:\.\d+)*)""")

    /** Retrieve the version from the kernel's default UA: (Major version, Full version). */
    fun version(defaultUa: String): Pair<String, String>? =
        CHROME.find(defaultUa)?.let { m -> m.groupValues[1] to (m.groupValues[1] + m.groupValues[2]) }

    /** Versions in UA conventionally only write the master version (others are 0). */
    fun userAgent(major: String): String =
        "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/$major.0.0.0 Safari/537.36"

    /** The kernel gave the brand without Android WebView; If you can't get it, use Chromium plus a placeholder brand. */
    fun brands(engine: List<Brand>?, major: String, full: String): List<Brand> =
        engine?.filter { it.brand != WEBVIEW_BRAND }?.takeIf { l -> l.any { it.brand == "Chromium" } }
            ?: listOf(Brand("Chromium", major, full), Brand("Not_A Brand", "24", "24.0.0.0"))

    /**
     * `Emulation.setUserAgentOverride` parameters. Here, acceptLanguage is omitted: when following the system, the language remains user-friendly;
     * When users select a language in ULTRON-PRO, it is added by [PageLanguage.withLanguage].
     */
    fun userAgentOverride(major: String, full: String, brands: List<Brand>): JsonObject = buildJsonObject {
        put("userAgent", userAgent(major))
        put("platform", NAVIGATOR_PLATFORM)
        put("userAgentMetadata", metadata(brands, full, PLATFORM, "", "x86", "", mobile = false, bitness = "64", wow64 = false))
    }

    /** CDP's `Emulation.UserAgentMetadata`(UA-CH); The desktop identity is shared with the default mobile version identity ([PageLanguage.mobileOverride]). */
    fun metadata(
        brands: List<Brand>, fullVersion: String, platform: String, platformVersion: String,
        architecture: String, model: String, mobile: Boolean, bitness: String, wow64: Boolean,
    ): JsonObject = buildJsonObject {
        put("brands", JsonArray(brands.map { b -> buildJsonObject { put("brand", b.brand); put("version", b.major) } }))
        put("fullVersionList", JsonArray(brands.map { b -> buildJsonObject { put("brand", b.brand); put("version", b.full) } }))
        put("fullVersion", fullVersion)
        put("platform", platform)
        put("platformVersion", platformVersion)
        put("architecture", architecture)
        put("model", model)
        put("mobile", mobile)
        put("bitness", bitness)
        put("wow64", wow64)
    }

    /** The viewport height is enlarged to the desktop width according to the host's aspect ratio, so the entire page is just covered by the host; Use 800 when the host size is unknown. */
    fun height(viewW: Int, viewH: Int): Int =
        if (viewW > 0 && viewH > 0) (WIDTH.toDouble() * viewH / viewW).roundToInt() else FALLBACK_HEIGHT

    /**
     * Simulation screen scaling: without time-lapse, 1 CSS pixel occupies [density] (devicePixelRatio on the page without simulation) view pixels,
     * Pages with desktop width may only show the left side; Shrinking to the entire page [WIDTH] perfectly fills the view width, and the ratio of view pixels to CSS pixels is viewW / WIDTH
     * (Screen reading conversion is as follows). The desktop host's top view width is [WIDTH], 1:1.
     */
    fun fitScale(viewW: Int, density: Float): Double? =
        if (viewW > 0 && density > 0f) viewW / (WIDTH * density.toDouble()) else null

    /**
     * `Emulation.setDeviceMetricsOverride` parameters: desktop width, pixel ratio 1, non-mobile; [scale] Shrink the entire page to the host width for display.
     * The screen is calculated as "window filling the entire screen": width equals the viewport, height is the viewport plus the browser window's outline ([WINDOW_CHROME_PX]), matching the outerHeight provided by the script.
     */
    fun metricsOverride(viewW: Int, viewH: Int, scale: Double?): JsonObject = buildJsonObject {
        val h = height(viewW, viewH)
        put("width", WIDTH)
        put("height", h)
        put("deviceScaleFactor", 1)
        put("mobile", false)
        put("screenWidth", WIDTH)
        put("screenHeight", h + WINDOW_CHROME_PX)
        put("screenOrientation", buildJsonObject {
            val landscape = WIDTH >= h + WINDOW_CHROME_PX
            put("type", if (landscape) "landscapePrimary" else "portraitPrimary")
            put("angle", 0)
        })
        scale?.let { put("scale", it) }
    }

    /**
     * Desktop version requires simulation commands (methods, parameters) outside UA and viewport: do not enable touch simulation, do not trigger touch events with mouse,
     * Pointer and hover are reported by mouse press (this does not work if the kernel does not recognize these media characteristics, and is covered by [identityScript].
     * Each message is posted separately; which one is rejected does not affect the others.
     */
    fun emulationCalls(): List<Pair<String, JsonObject>> = listOf(
        "Emulation.setTouchEmulationEnabled" to buildJsonObject { put("enabled", false) },
        "Emulation.setEmitTouchEventsForMouse" to buildJsonObject { put("enabled", false) },
        "Emulation.setEmulatedMedia" to buildJsonObject {
            put("features", JsonArray(DESKTOP_MEDIA.map { (n, v) -> buildJsonObject { put("name", n); put("value", v) } }))
        },
    )

    /**
     * Which viewport on the desktop version is used: Agent labels simulate the entire page [WIDTH] indented into view ([metricsOverride], with screen reading and input coordinates converted by [[scale]);
     * Tags that users personally view and click ([[handOperated]) do not add viewport simulation (which one is undone); instead, WebView handles its own wide viewing and overview modes—
     * When opened, the entire page is indented to the screen, and two fingers can zoom in; Simulation is fixed and scaled, but cannot be zoomed in. The labels UA, UA-CH, and identity patches are the same.
     */
    fun viewportCall(handOperated: Boolean, viewW: Int, viewH: Int, scale: Double?): Pair<String, JsonObject> =
        if (handOperated) "Emulation.clearDeviceMetricsOverride" to JsonObject(emptyMap())
        else "Emulation.setDeviceMetricsOverride" to metricsOverride(viewW, viewH, scale)

    /** When switching back to mobile version, undo media attributes changed in [emulationCalls] (if the list is empty, revert it). */
    fun clearMediaCall(): Pair<String, JsonObject> =
        "Emulation.setEmulatedMedia" to buildJsonObject { put("features", JsonArray(emptyList())) }

    private val DESKTOP_MEDIA = listOf("pointer" to "fine", "any-pointer" to "fine", "hover" to "hover", "any-hover" to "hover")

    /**
     * The patches injected at the start of each document (including frameworks) in the desktop version only cover what the simulation cannot configure:
     * - Touch: navigator.maxTouchPoints is set to 0, remove the ontouch* processor property, and `document.createEvent('TouchEvent')` report as unsupported like the desktop;
     * - Pointer and hover: in matchMedia, pointer / any-pointer / hover / any-hover respond with the mouse (the rest is left to the kernel as is).
     *   The return object's media is still the original text provided by the page (changed to the prototype's getter, with few existing properties on the object);
     * - Window outline: outerWidth = innerWidth, outerHeight = innerHeight + [WINDOW_CHROME_PX];
     * - navigator.platform is [NAVIGATOR_PLATFORM] (it still matches UA without DevTools); navigator.webdriver is false;
     *   navigator.connection: Remove the type that only phones have; If window.chrome is missing, add an empty object (it always exists on desktop browsers).
     * The replaced getter first adjusts the original one (if the receiver is wrong, it still reports Illegal invocation) before giving a new value; The method that has been replaced retains the original length;
     * Their source code is displayed as a built-in function, and toString in other windows is the same (patch source code is the same across windows, so it's recognized as source code).
     * Page scripts created with homologous frameworks (about:blank, srcdoc) do not necessarily start injection through the document: the first time is via contentWindow/contentDocument
     * When retrieving it, add the same copy in the frame's own environment (if the framework forbids eval, return it to the original environment). Windows that have reported zero touchpoints will not be filled.
     * Do not touch UA, language, time zone, or hardware parameters.
     */
    fun identityScript(): String = IDENTITY_SCRIPT
        .replace("__PLATFORM__", NAVIGATOR_PLATFORM)
        .replace("__CHROME_PX__", WINDOW_CHROME_PX.toString())

    private val IDENTITY_SCRIPT = """
(function desktopIdentity(W) {
  'use strict';
  try { if (!W.navigator || W.navigator.maxTouchPoints === 0) return; } catch (e) { return; }
  var FP = W.Function.prototype, readSource = FP.toString, ours = new Set(), lists = new WeakMap();
  function ownFn(fn) { ours.add(readSource.call(fn)); return fn; }
  function accessor(target, prop, answer) {
    var old = target && Object.getOwnPropertyDescriptor(target, prop);
    if (!old || typeof old.get !== 'function' || !old.configurable) return;
    var realGet = old.get;
    var get = ownFn(Object.getOwnPropertyDescriptor({ get [prop]() { return answer(realGet.call(this), this); } }, prop).get);
    Object.defineProperty(target, prop, { get: get, set: old.set, enumerable: old.enumerable, configurable: true });
  }
  function method(target, prop, body) {
    var old = target && Object.getOwnPropertyDescriptor(target, prop);
    if (!old || typeof old.value !== 'function' || !old.configurable) return;
    var real = old.value;
    var fn = ownFn({ [prop]() { return body.call(this, real, arguments); } }[prop]);
    Object.defineProperty(fn, 'length', { value: real.length, configurable: true });
    Object.defineProperty(target, prop, { value: fn, writable: old.writable, enumerable: old.enumerable, configurable: true });
  }
  function constant(v) { return function () { return v; }; }

  method(FP, 'toString', function (real, args) {
    var text = real.apply(this, args);
    return ours.has(text) ? 'function ' + this.name + '() { [native code] }' : text;
  });

  var nav = W.Navigator && W.Navigator.prototype;
  accessor(nav, 'maxTouchPoints', constant(0));
  accessor(nav, 'platform', constant('__PLATFORM__'));
  accessor(nav, 'webdriver', constant(false));

  [W, W.Document && W.Document.prototype, W.Element && W.Element.prototype,
   W.HTMLElement && W.HTMLElement.prototype, W.SVGElement && W.SVGElement.prototype].forEach(function (o) {
    if (!o) return;
    ['ontouchstart', 'ontouchend', 'ontouchmove', 'ontouchcancel'].forEach(function (p) {
      var d = Object.getOwnPropertyDescriptor(o, p);
      if (d && d.configurable) delete o[p];
    });
  });
  method(W.Document && W.Document.prototype, 'createEvent', function (real, args) {
    if (args.length && /^\s*touchevents?\s*${'$'}/i.test(String(args[0]))) {
      throw new W.DOMException("Failed to execute 'createEvent' on 'Document': The provided event type ('" + args[0] + "') is invalid.", 'NotSupportedError');
    }
    return real.apply(this, args);
  });

  var FEATURE = /\(\s*(any-)?(pointer|hover)\s*(?::\s*([a-z-]+)\s*)?\)/gi;
  var TRUE_Q = '(min-width: 0px)', FALSE_Q = '(max-width: 0px) and (min-width: 1px)';
  function asMouse(all, any, feature, value) {
    if (!value) return TRUE_Q;
    value = value.toLowerCase();
    return (feature.toLowerCase() === 'pointer' ? value === 'fine' : value === 'hover') ? TRUE_Q : FALSE_Q;
  }
  method(W, 'matchMedia', function (real, args) {
    if (!args.length) return real.apply(this, args);
    var query = String(args[0]);
    FEATURE.lastIndex = 0;
    if (!FEATURE.test(query)) return real.apply(this, args);
    var list = real.call(this, query.replace(FEATURE, asMouse));
    lists.set(list, real.call(this, query).media);
    return list;
  });
  accessor(W.MediaQueryList && W.MediaQueryList.prototype, 'media', function (v, self) { return lists.has(self) ? lists.get(self) : v; });

  accessor(W, 'outerWidth', function () { return W.innerWidth; });
  accessor(W, 'outerHeight', function () { return W.innerHeight + __CHROME_PX__; });

  var conn = W.NetworkInformation && W.NetworkInformation.prototype;
  ['type', 'ontypechange'].forEach(function (p) {
    var d = conn && Object.getOwnPropertyDescriptor(conn, p);
    if (d && d.configurable) delete conn[p];
  });

  if (!('chrome' in W)) Object.defineProperty(W, 'chrome', { value: {}, writable: true, enumerable: true, configurable: true });

  // \u811a\u672c\u91cc\u65b0\u5efa\u7684 about:blank / srcdoc \u6846\u67b6\u4e0d\u4e00\u5b9a\u7ecf\u8fc7\u6587\u6863\u5f00\u59cb\u6ce8\u5165:\u7b2c\u4e00\u6b21\u88ab\u53d6\u5230\u65f6\u8865\u4e0a\u540c\u4e00\u4efd
  var self = desktopIdentity, source = readSource.call(self);
  function adopt(child) {
    try { if (!child || child === W || child.navigator.maxTouchPoints === 0) return; } catch (e) { return; }
    try { child.Function('W', 'return (' + source + ')(W);')(child); } catch (e) { try { self(child); } catch (e2) {} }
  }
  var frame = W.HTMLIFrameElement && W.HTMLIFrameElement.prototype;
  accessor(frame, 'contentWindow', function (v) { adopt(v); return v; });
  accessor(frame, 'contentDocument', function (v) { if (v) adopt(v.defaultView); return v; });
})(window);
"""
}
