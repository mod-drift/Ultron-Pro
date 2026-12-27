package com.wangzan101.ultronpro.core.cap.web

import com.wangzan101.ultronpro.core.agent.AttachedPage
import com.wangzan101.ultronpro.core.capability.Capability
import com.wangzan101.ultronpro.core.capability.CapabilityKey
import com.wangzan101.ultronpro.core.capability.CapabilityStatus
import com.wangzan101.ultronpro.core.capability.PromptEnv
import com.wangzan101.ultronpro.core.screen.uistate.Surface
import com.wangzan101.ultronpro.core.screen.observation.Look
import com.wangzan101.ultronpro.core.net.UrlHost
import com.wangzan101.ultronpro.core.prompt.Prompts
import com.wangzan101.ultronpro.core.screen.uistate.ScreenPort
import com.wangzan101.ultronpro.core.screen.uistate.ScreenSnapshot
import com.wangzan101.ultronpro.core.screen.uistate.ActionResult
import com.wangzan101.ultronpro.core.tool.AgentTool
import com.wangzan101.ultronpro.core.tool.ArgError
import com.wangzan101.ultronpro.core.tool.ToolContext
import com.wangzan101.ultronpro.core.workspace.WorkspacePathCheck
import kotlinx.coroutines.CancellationException
import com.wangzan101.ultronpro.core.screen.uistate.sessions
import com.wangzan101.ultronpro.core.screen.uistate.DwellStop
import com.wangzan101.ultronpro.core.screen.uistate.IdleScroll
import com.wangzan101.ultronpro.core.screen.uistate.PlacePace

private const val EVIDENCE_PAGE_CHARS = 3000
private val HOST_RE = Regex("^[a-z0-9-]+(\\.[a-z0-9-]+)+$")

/**
 * Built-in browser: a set of screen tools for web pages, plus opening web pages, page reading, page scripts, downloads and uploads; The tool is provided only after connecting to the web port ([port]).
 * [workspacePath] is the workspace path check during upload (normalization and symbolic link parsing are handled by the app).
 * [pacing] is the rhythm of reading each page (see [PagePacing]): the action of changing pages fills in the pause of the page; [sitePace] Provides site knowledge based on hostname and how fast browsing is performed;
 * [idle] gave the page a few gentle scrolls in the pause (see [IdleScroll]).
 */
internal class WebCapability(
    val port: WebPort?,
    val workspacePath: ((String) -> WorkspacePathCheck)?,
    pacing: PagePacing = PagePacing.Off,
    sitePace: (String) -> PlacePace = { PlacePace.NORMAL },
    idle: IdleScroll? = null,
) : Capability {
    override val id = WEB

    val dwell = PageDwell(pacing, sitePace, idle)

    override val folds = true

    override fun status(): CapabilityStatus = if (port != null) CapabilityStatus.Available else CapabilityStatus.Unavailable("no browser")

    override fun tools(): List<AgentTool> = WebGroup.tools

    /** This time, I asked from a browser page to a page (with [AttachedPage] instructions): That page already shows the current tab, and it opens a group of web pages right from the start. */
    override fun preload(task: String): Boolean = port != null && AttachedPage.has(task)

    /** The title, URL, and selected words in the page description come from the webpage; after removing them, only the user's typing remains. */
    override fun userWords(text: String): String = AttachedPage.words(text)

    override val family = WEB_FAMILY

    override val surface = port?.let { p ->
        Surface(WEB_FAMILY, WebScreen(p, dwell), declaredTarget = ::declaredHost, targetNote = "the site host shown as currentSite (e.g. shop.example.com)",
            mode = { siteMode(p) })
    }

    /** The webpage group is not given when it is collected. */
    override fun sections(env: PromptEnv): List<String> =
        if (env.isOpen(id) && WebGroup.tools.any { it.name in env.offered }) listOf(env.gate(Prompts.capability(WEB))) else emptyList()

    override fun onTaskStart(ctx: ToolContext) {
        ctx[KEY] = this
        dwell.onWait = { ctx.pacedWaitMs += it }
        dwell.onIdleScroll = { ctx.idleScrolls += it }
        dwell.afterIdle = { ctx.sessions[id]?.reprobe() }
    }

    /** User replied: The page limit on the same website will be recalculated (user agreed to continue reading). */
    override fun onUserAnswered(ctx: ToolContext) = dwell.userAnswered()

    /** External actions on the webpage: This time you are not subject to page limits; Once completed, the page limit for the website no longer counts (until batch contacts and submissions reach the website's own limit). */
    override fun onOutwardStart(ctx: ToolContext, site: String) = dwell.outwardStart(site)

    override fun onOutwardEnd(ctx: ToolContext, site: String, done: Boolean) = dwell.outwardEnd(site, done)

    /** Take another look: the current interface status of this page, plus the beginning of the entire main text (the interface only includes elements in the viewport). */
    override suspend fun freshLook(ctx: ToolContext, withImage: Boolean): Look? {
        val p = port ?: return null
        return ctx.sessions[id]?.freshLook(withImage) { pageStart(p)?.let { webRead(it, null) } }
    }

    /** Confirm that the app you are declaring is the site hostname on the webpage (internationalized domain name in ASCII format), and matches the packageName used in the webpage screen reading. */
    private fun declaredHost(app: String): String {
        val host = app.takeIf { it.isNotEmpty() && it.none { c -> c in "/:?#@\\ " } }?.let { UrlHost.of("https://$it") }
        if (host == null || !HOST_RE.matches(host))
            throw ArgError("app", "on the web surface, must be the site host shown as currentSite, e.g. shop.example.com")
        return host
    }

    /** The beginning of the entire main page. */
    private suspend fun pageStart(p: WebPort): String? {
        val text = try { p.readPage(EVIDENCE_PAGE_CHARS, 0, scrollLazy = false).text } catch (e: CancellationException) { throw e } catch (e: Exception) { null }
        return text?.takeIf { it.isNotBlank() }?.let { "Main text of the webpage (beginning): \n$it" }
    }

    /** The version currently used by the tag (mobile / desktop); Cannot read as null. */
    private suspend fun siteMode(p: WebPort): String? = try { p.siteMode() } catch (e: CancellationException) { throw e } catch (e: Exception) { null }

    /**
     * The webpage screen tool reads and performs actions through it: the back key is for rewinding the page; Change the package name for screen reading to the site hostname
     * (Check the checkpoint to check "Is the declared one in front of you?"). When reading the screen, hand the address to the page [dwell] to recognize;
     * Before moving a page (click, back, key, scroll down, swipe), you might need to pause on that page by typing, clearing, scrolling up, etc.
     * Tap the number point, go back, press the key, scroll down instead of the screen coordinates; you can pause and scroll a few times on the page; Follow coordinate points and slide to stay without rolling (coordinates may not match).
     * When the page in this website task reaches its limit, no actions other than scrolling down are performed. Reporting page_limit.
     */
    private class WebScreen(private val port: WebPort, private val dwell: PageDwell) : ScreenPort by port {
        override suspend fun back(): ActionResult = paced(idle = true) { port.historyBack() }
        override suspend fun snapshot() = port.snapshot().withSite()
        override suspend fun peek() = port.peek().withSite()
        override suspend fun tapRef(ref: String, snapshotId: String): ActionResult = paced(idle = true) { port.tapRef(ref, snapshotId) }
        override suspend fun tapXY(x: Int, y: Int): ActionResult = paced(idle = false) { port.tapXY(x, y) }
        override suspend fun doubleTapRef(ref: String, snapshotId: String): ActionResult = paced(idle = true) { port.doubleTapRef(ref, snapshotId) }
        override suspend fun doubleTapXY(x: Int, y: Int): ActionResult = paced(idle = false) { port.doubleTapXY(x, y) }
        override suspend fun longPressRef(ref: String, snapshotId: String, holdMs: Long): ActionResult =
            paced(idle = true) { port.longPressRef(ref, snapshotId, holdMs) }
        override suspend fun longPressXY(x: Int, y: Int, holdMs: Long): ActionResult = paced(idle = false) { port.longPressXY(x, y, holdMs) }
        override suspend fun pressKey(keyCode: Int): ActionResult = paced(idle = true) { port.pressKey(keyCode) }
        override suspend fun swipe(x1: Int, y1: Int, x2: Int, y2: Int, durationMs: Long): ActionResult =
            paced(idle = false) { port.swipe(x1, y1, x2, y2, durationMs) }

        override suspend fun scroll(ref: String?, snapshotId: String?, down: Boolean): ActionResult {
            if (!down) return port.scroll(ref, snapshotId, false)
            // Scrolling down means reading the rest of the page: scrolling continues even when reaching the page limit; If a user interrupts while staying, they don't leave
            try { dwell.before(port = port, gate = false) } catch (e: DwellStop) { return ActionResult.Failed(e.code, e.detail) }
            val mark = dwell.scrollMark(port)
            return port.scroll(ref, snapshotId, true).also { dwell.afterScroll(port, mark) }
        }

        /** First make up for the dwell (stop when the page limit is reached, if the user interrupts during the dwelling, stop doing it, report page_limit or skipped_for_new_message), then do [[action]. */
        private suspend fun paced(idle: Boolean, action: suspend () -> ActionResult): ActionResult {
            try {
                dwell.before(port = port.takeIf { idle })
            } catch (e: DwellStop) {
                return ActionResult.Failed(e.code, e.detail)
            }
            return action()
        }

        private fun ScreenSnapshot.withSite() = web?.let { w ->
            dwell.seen(w.url)
            copy(packageName = UrlHost.of(w.url) ?: packageName)
        } ?: this
    }

    companion object {
        val KEY = CapabilityKey<WebCapability>(WEB)
    }
}

/** Web port for this task; No webpages are null. */
internal val ToolContext.web: WebPort? get() = this[WebCapability.KEY]?.port

/** The pause of this task page by page; No web capability is null. */
internal val ToolContext.dwell: PageDwell? get() = this[WebCapability.KEY]?.dwell

internal val ToolContext.workspacePath: ((String) -> WorkspacePathCheck)? get() = this[WebCapability.KEY]?.workspacePath
