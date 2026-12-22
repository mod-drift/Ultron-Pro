package com.wangzan101.ultronpro.cap.web.cdp

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.math.roundToInt

/** kernel self-reported a brand and version.(UA-CH It's... brands / fullVersionList Take one version each)。 */
data class Brand(val brand: String, val major: String, val full: String)

/**
 * Desktop identity: UA and UA-CH for Linux desktops, kernel number of which is the same as the WebView, and brand of which is the same (eliminate Android WebView).
 * Everything that can be read on the page must match this identity: UA / UA-CH / navigator.platform and the viewport, screen, and pixel ratio are determined by the simulation settings ([userAgentOverride],
 * [metricsOverride], [emulationCalls]); cannot be set by simulation (touch capabilities, pointer and hover media queries, window frames, WebView-specific traces)
 * Complemented by the [identityScript] injected at the beginning of the document. The time zone does not change and the local one is used; the language default is also the local one when the user selects the language in ULTRON-PRO.
 * Replace the request header with navigator.language(s) (see [PageLanguage]).
 * The mobile version of the site will not be changed, and the real mobile phone identity of the machine will be used.
 */
object DesktopProfile {
    /** Desktop viewport width (CSS pixels). */
    const val WIDTH = 1280
    const val FALLBACK_HEIGHT = 800
    /** Host display for desktop tabs: Draw the desktop viewport 1 CSS pixel by 1 pixel. */
    const val HOST_WIDTH = WIDTH
    const val HOST_HEIGHT = 800
    const val HOST_DPI = 160
    const val NAVIGATOR_PLATFORM = "Linux x86_64"
    const val PLATFORM = "Linux"
    /** The height of the parts outside the web page (tab bar, address bar) in the desktop browser window: the window frame is this much higher than the web page viewport. */
    const val WINDOW_CHROME_PX = 85
    private const val WEBVIEW_BRAND = "Android WebView"
    private val CHROME = Regex("""Chrome/(\d+)((?:\.\d+)*)""")

    /** Get the version from the kernel default UA: (main version, full version). */
    fun version(defaultUa: String): Pair<String, String>? =
        CHROME.find(defaultUa)?.let { m -> m.groupValues[1] to (m.groupValues[1] + m.groupValues[2]) }

    /** By convention, the version in UA only writes the main version (the rest are 0). */
    fun userAgent(major: String): String =
        "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/$major.0.0.0 Safari/537.36"

    /** Remove Android WebView from the brand given by the kernel; use Chromium to add a placeholder brand when it is not available. */
    fun brands(engine: List<Brand>?, major: String, full: String): List<Brand> =
        engine?.filter { it.brand != WEBVIEW_BRAND }?.takeIf { l -> l.any { it.brand == "Chromium" } }
            ?: listOf(Brand("Chromium", major, full), Brand("Not_A Brand", "24", "24.0.0.0"))

    /**
     * The parameters for `Emulation.setUserAgentOverride`. This is where the user is kept without acceptLanguage: following the system;
     * Added by [PageLanguage.withLanguage] when the user selects the language in ULTRON-PRO.
     */
    fun userAgentOverride(major: String, full: String, brands: List<Brand>): JsonObject = buildJsonObject {
        put("userAgent", userAgent(major))
        put("platform", NAVIGATOR_PLATFORM)
        put("userAgentMetadata", metadata(brands, full, PLATFORM, "", "x86", "", mobile = false, bitness = "64", wow64 = false))
    }

    /** `Emulation.UserAgentMetadata` for CDP; desktop identity shared with the default identity of the mobile phone version ([PageLanguage.mobileOverride]). */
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

    /** The viewport height is enlarged to the desktop width according to the aspect ratio of the host, and the entire page just fills the host; use 800 when the host size is unknown. */
    fun height(viewW: Int, viewH: Int): Int =
        if (viewW > 0 && viewH > 0) (WIDTH.toDouble() * viewH / viewW).roundToInt() else FALLBACK_HEIGHT

    /**
     * Scaling of the simulation screen: 1 CSS pixel occupies [density] (devicePixelRatio of the page without simulation) view pixels without time scaling,
     * A desktop-width page may only expose a section of the left side; shrink to the full page [WIDTH] to exactly fill the view width. The ratio of view pixels to CSS pixels is viewW / WIDTH
     * (Click it to read screen conversion). The view width on the desktop host is [WIDTH], one to one.
     */
    fun fitScale(viewW: Int, density: Float): Double? =
        if (viewW > 0 && density > 0f) viewW / (WIDTH * density.toDouble()) else null

    /**
     * Parameters of `Emulation.setDeviceMetricsOverride`: desktop width, pixel ratio 1, non-mobile terminal; [scale] shrink the entire page to the host width for display.
     * The screen is counted as " window-covered whole screen": wide-sighted with a view plus the frame of the browser window ([WINDOW_CHROME_PX]), which corresponds to the script given to outerHeight.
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
     * The desktop version also sends simulation commands (methods, parameters) in addition to UA and viewport: touch simulation is not turned on, the mouse does not derive touch events,
     * Pointer and mouseover reporting (this item does not work when the kernel does not recognize these media features, and [identityScript] takes care of it).
     *Each entry will be sent separately, and any rejection will not affect the others.
     */
    fun emulationCalls(): List<Pair<String, JsonObject>> = listOf(
        "Emulation.setTouchEmulationEnabled" to buildJsonObject { put("enabled", false) },
        "Emulation.setEmitTouchEventsForMouse" to buildJsonObject { put("enabled", false) },
        "Emulation.setEmulatedMedia" to buildJsonObject {
            put("features", JsonArray(DESKTOP_MEDIA.map { (n, v) -> buildJsonObject { put("name", n); put("value", v) } }))
        },
    )

    /**
     * Which of the windows of the desktop table will be used: the Agent label will imitate the entire page of [WIDTH] indentation view ([metricsOverride], read screen and input coordinates converted by [scale]);
     * The user-showed, hand-held tag ([handOperated]) without visual imitation (withdrawn) to WebView's own wide-visibility and overview mode -
     * When opening, the whole page is indented into the screen, and you can zoom in with two fingers; the simulation locks the zoom and cannot zoom in. UA, UA-CH, and identity patch labels are the same.
     */
    fun viewportCall(handOperated: Boolean, viewW: Int, viewH: Int, scale: Double?): Pair<String, JsonObject> =
        if (handOperated) "Emulation.clearDeviceMetricsOverride" to JsonObject(emptyMap())
        else "Emulation.setDeviceMetricsOverride" to metricsOverride(viewW, viewH, scale)

    /** Undo the changed media characteristics in [emulationCalls] when switching back to the mobile version (an empty list means undoing). */
    fun clearMediaCall(): Pair<String, JsonObject> =
        "Emulation.setEmulatedMedia" to buildJsonObject { put("features", JsonArray(emptyList())) }

    private val DESKTOP_MEDIA = listOf("pointer" to "fine", "any-pointer" to "fine", "hover" to "hover", "any-hover" to "hover")

    /**
     * The desktop version injects patches at the beginning of each document (including frames), which only compensates for things that cannot be set by the simulation:
     * - Touch: navigator.maxTouchPoints is 0, remove the ontouch* processor attribute, `document.createEvent('TouchEvent')` is not supported like the desktop;
     * - Pointer and hover: pointer / any-pointer / hover / any-hover in matchMedia. Answer by pressing the mouse (the rest is left to the kernel as is),
     * The media of the returned object is still the original text given by the page (changed to the getter of the prototype, there are not many attributes on the object);
     * - Window outer frame: outerWidth = innerWidth, outerHeight = innerHeight + [WINDOW_CHROME_PX];
     * - navigator.platform is [NAVIGATOR_PLATFORM] (also suitable for UA without DevTools); navigator.webdriver is false;
     * navigator.connection removes the type that is only available on mobile phones; fill in an empty object when there is no window.chrome (it is always there on desktop browsers).
     * The replaced getter first adjusts the original one (it will still report Illegal invocation when the receiver is wrong) and then gives the new value; the replaced method retains the original length;
     * Their source codes are displayed as built-in functions, and toString in other windows looks the same (the patch source codes in each window are the same, so identify them by source code).
     * The same origin framework (about:blank, srcdoc) created by the page script does not necessarily start to be injected through the document: the first time it is injected through contentWindow / contentDocument
     * The same one is added to the frame 's own environment when it is taken (the frame is returned to the space when the eval is banned). The window that has been reported as a 0 contact is not filled.
     * Does not touch UA, language, time zone, hardware parameters.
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

  The new about:blank 2KT srcdoc frame in the // script does not necessarily start injection through the document: the same one is added when first taken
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
