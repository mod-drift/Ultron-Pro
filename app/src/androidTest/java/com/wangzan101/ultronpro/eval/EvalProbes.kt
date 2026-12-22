package com.wangzan101.ultronpro.eval

import android.hardware.display.DisplayManager
import android.util.DisplayMetrics
import android.view.Display
import androidx.test.platform.app.InstrumentationRegistry
import com.wangzan101.ultronpro.cap.phone.a11y.AndroidScreen
import com.wangzan101.ultronpro.cap.phone.a11y.DeviceSupport
import com.wangzan101.ultronpro.core.eval.APP_CAPABILITIES
import com.wangzan101.ultronpro.core.eval.AppCapabilities
import com.wangzan101.ultronpro.core.eval.Checks
import com.wangzan101.ultronpro.core.eval.PROBE_ALLOWLIST
import com.wangzan101.ultronpro.core.screen.uistate.ActionResult
import com.wangzan101.ultronpro.cap.phone.display.AgentDisplay
import com.wangzan101.ultronpro.core.cap.web.WebUrlPolicy
import com.wangzan101.ultronpro.cap.web.PageScript
import com.wangzan101.ultronpro.cap.web.WebHost
import com.wangzan101.ultronpro.cap.web.WebSites
import com.wangzan101.ultronpro.cap.web.WebTab
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import java.io.File

/**
 * The evaluators themselves read only about the devices: white list probes, prefix conditions, and texting on a virtual screen after the end of the mission.
 * [sh] executes the command as shell; [loggedIn] is a manual " login " package name list file (a one-line package name).
 */
class EvalProbes(private val sh: (String) -> String, private val loggedIn: File) {

    /** Only execute the commands in [PROBE_ALLOWLIST]; no commands can be written into the task file. */
    fun run(name: String): String {
        val cmd = PROBE_ALLOWLIST[name] ?: error("probe not in allowlist: $name")
        return sh(cmd).trim()
    }

    /**
     * Apps that can handle certain types of things on this phone (see [APP_CAPABILITIES]): Check according to standard Intent, and the ones handled by default are ranked first.
     * The command is only spelled out from the capability table, and the task file cannot be written into it. No standard Intent has the ability to return null.
     */
    fun appCandidates(capability: String): List<String> = APP_CAPABILITIES[capability].orEmpty()
        .flatMap { i -> AppCapabilities.commands(i).flatMap { cmd -> AppCapabilities.packagesIn(runCatching { sh(cmd) }.getOrDefault("")) } }
        .distinct()

    /**
     * `installed:<Package Name>`、`app:<Capacity>`、`signedIn:<Package name or website>`(Old `login:<Package Name>`、`site:<Host Name>`)。
     * Login State:The website only recognizes the site registration form "Persons in the UltronPro "It's been logged in."(I've been in the website login.);App Only artificial tags([loggedIn]),
     * The evaluator does not judge the login status of App for the user (no search method is reliable for all App). The unlogged-in theme skips, for "not log-in" reasons.
     */
    fun requirementMet(req: String): Pair<Boolean, String> {
        val kind = req.substringBefore(':')
        val pkg = req.substringAfter(':', "")
        when (kind) {
            "site" -> return siteSignedIn(pkg)?.let { if (it) true to "" else false to "Unlogged: $pkg not recorded in the settings \"Web Login\"" }
                ?: (false to "Unwrite precondition: $req")
            "signedIn" -> return if (siteSignedIn(pkg) == true || appMarked(pkg)) true to ""
                else false to "Unlogged: $pkg (website login is to be set in \"Web login\" and App is to be marked in ${loggedIn.name})"
            "app" -> return if (appCandidates(pkg).isNotEmpty()) true to "" else false to "There's no \"$pkg\" on this phone"
        }
        if (!PACKAGE.matches(pkg)) return false to "Unwrite precondition: $req"
        return when (kind) {
            "installed" ->
                if (sh("pm path $pkg").contains("package:")) true to "" else false to "- No, no, no, no"
            "login" -> if (appMarked(pkg)) true to "" else false to "Not logged in: $pkg Not registered in the list (${loggedIn.name})"
            else -> false to "Unknown prefix: $req"
        }
    }

    /** Apps manually marked as logged in (one package name per line). */
    private fun appMarked(pkg: String) = runCatching { loggedIn.readLines().map { it.trim() } }.getOrDefault(emptyList()).contains(pkg)

    /** The website was posted in the website login: the same registered domain name is counted (the host name is identical when a registered domain name cannot be identified); it is not a website in null. */
    private fun siteSignedIn(site: String): Boolean? {
        val host = WebUrlPolicy.host("https://$site") ?: return null
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val want = WebUrlPolicy.registrable(host) ?: host
        return WebSites.registry(ctx).list().any { it.loggedInByUser && (WebUrlPolicy.registrable(it.host) ?: it.host) == want }
    }

    /** Cold-start [pkg] on a new virtual screen (or use it to open a deep link), and read the screen until [text] is seen or times out. */
    suspend fun screenHas(pkg: String, text: String, deepLink: String?): Boolean {
        require(PACKAGE.matches(pkg)) { "bad package: $pkg" }
        val shell = DeviceSupport.shell()
        val metrics = DisplayMetrics().also {
            InstrumentationRegistry.getInstrumentation().targetContext.getSystemService(DisplayManager::class.java)
                .getDisplay(Display.DEFAULT_DISPLAY).getRealMetrics(it)
        }
        val display = AgentDisplay(shell, metrics.widthPixels, metrics.heightPixels, metrics.densityDpi, InstrumentationRegistry.getInstrumentation().targetContext.getSystemService(android.hardware.display.DisplayManager::class.java))
        try {
            val screen = AndroidScreen(DeviceSupport.service(), shell, DeviceSupport.ready(display))
            if (deepLink == null) {
                if (screen.openApp(pkg, cold = true) !is ActionResult.Ok) return false
            } else {
                // Link is only when data is passed to am, and no quotation marks are given to spell out the commands
                require('\'' !in deepLink && '\n' !in deepLink) { "bad deep link" }
                sh("am start --display ${display.displayId} -a android.intent.action.VIEW -d '$deepLink' -p $pkg")
            }
            val end = System.currentTimeMillis() + SCREEN_WAIT_MS
            val opened = mutableSetOf<String>()
            while (true) {
                val shot = screen.snapshot()
                val names = shot.elements.map { it.name }
                if (Checks.screenShows(names, text)) return true
                // Only the previous session is shown in the list: point in full, read the returned list, each at a maximum; total time frame is calculated as follows:
                val cut = Checks.truncatedAt(names, text).map { shot.elements[it] }.firstOrNull { it.name !in opened }
                if (cut != null && opened.size < MAX_OPENED && System.currentTimeMillis() <= end) {
                    opened += cut.name
                    if (screen.tapRef(cut.ref, shot.snapshotId) !is ActionResult.Ok) continue
                    if (insideShows(screen, text)) return true
                    // Only a page is returned; when it's not responding, the button will exit this App
                    if (screen.snapshot().elements.map { it.name } != names) {
                        screen.back()
                        delay(800)
                    }
                    continue
                }
                if (System.currentTimeMillis() > end) return false
                delay(500)
            }
        } finally {
            display.release()
        }
    }

    /** The complete [text] appears in the page [INSIDE_WAIT_MS] after clicking on it. */
    private suspend fun insideShows(screen: AndroidScreen, text: String): Boolean {
        val end = System.currentTimeMillis() + INSIDE_WAIT_MS
        while (System.currentTimeMillis() < end) {
            delay(500)
            if (Checks.screenShows(screen.snapshot().elements.map { it.name }, text)) return true
        }
        return false
    }

    /**
     * Open [url] in a new background web page tab, read the entire page of text (up to [WEB_PAGES] paragraphs), and look for [text] (ignoring whitespace).
     * Use ultronpro web page configuration, the login status is the same as that used by Agent.
     */
    suspend fun webHas(url: String, text: String): Boolean {
        require(WebUrlPolicy.checkNavigable(url) == null) { "bad url: $url" }
        val instr = InstrumentationRegistry.getInstrumentation()
        val ctx = instr.targetContext
        val metrics = DisplayMetrics().also {
            ctx.getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY).getRealMetrics(it)
        }
        lateinit var host: WebHost
        lateinit var tab: WebTab
        withContext(Dispatchers.Main) {
            host = WebHost(ctx, metrics.widthPixels, metrics.heightPixels, metrics.densityDpi)
            tab = WebTab(ctx, "probe", "eval", EvalSites.loaders(instr.context))
            host.attach(tab)
        }
        try {
            tab.load(url)
            val page = PageScript(tab)
            page.install()
            val want = text.replace(WS, "")
            var offset = 0
            repeat(WEB_PAGES) {
                val o = runCatching { Json.parseToJsonElement(page.readPage(30_000, offset)).jsonObject }.getOrNull() ?: return false
                val got = (o["text"] as? JsonPrimitive)?.content.orEmpty().replace(WS, "")
                if (want in got) return true
                offset = (o["nextOffset"] as? JsonPrimitive)?.intOrNull ?: return false
            }
            return false
        } finally {
            withContext(Dispatchers.Main + NonCancellable) {
                tab.destroy()
                host.close()
            }
        }
    }

    private companion object {
        const val WEB_PAGES = 5
        val PACKAGE = Regex("^[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z0-9_]+)+$")
        val WS = Regex("\\s+")
        const val SCREEN_WAIT_MS = 10_000L
        /** The truncated items in the list can be clicked at most. */
        private const val MAX_OPENED = 3
        private const val INSIDE_WAIT_MS = 5_000L
    }
}
