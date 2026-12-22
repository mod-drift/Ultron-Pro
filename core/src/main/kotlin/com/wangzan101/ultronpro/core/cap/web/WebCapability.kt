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
 * Built-in browser: a set of screen tools for web pages, plus opening web pages, reading pages, page scripts, downloading and uploading; tools are only provided after connecting to the web port ([port]).
 * [workspacePath] is the workspace path check when uploading (normalization and symbolic link resolution are done by the app side).
 * [pacing] is the rhythm of reading page by page (see [PagePacing]): the pause on this page is made up before the page change action; [sitePace] gives the site knowledge based on the host name on the browsing speed;
 * [idle] Allows you to pause and scroll the page a few times (see [IdleScroll]).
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

    /** This time, the question was asked from the browser page to a page (with the description of [AttachedPage]): That page is already the current tab, and a group of web pages will be expanded at the beginning. */
    override fun preload(task: String): Boolean = port != null && AttachedPage.has(task)

    /** The title, URL and selected words in the page description come from the web page, and after being removed, the words typed by the user remain. */
    override fun userWords(text: String): String = AttachedPage.words(text)

    override val family = WEB_FAMILY

    override val surface = port?.let { p ->
        Surface(WEB_FAMILY, WebScreen(p, dwell), declaredTarget = ::declaredHost, targetNote = "the site host shown as currentSite (e.g. shop.example.com)",
            mode = { siteMode(p) })
    }

    /** Not given when the group of web pages is collected. */
    override fun sections(env: PromptEnv): List<String> =
        if (env.isOpen(id) && WebGroup.tools.any { it.name in env.offered }) listOf(env.gate(Prompts.capability(WEB))) else emptyList()

    override fun onTaskStart(ctx: ToolContext) {
        ctx[KEY] = this
        dwell.onWait = { ctx.pacedWaitMs += it }
        dwell.onIdleScroll = { ctx.idleScrolls += it }
        dwell.afterIdle = { ctx.sessions[id]?.reprobe() }
    }

    /** The user answered: The upper limit of the number of pages on the same website will be recalculated (the user agreed and continued reading). */
    override fun onUserAnswered(ctx: ToolContext) = dwell.userAnswered()

    /** External actions on the web page: this time it is done without the page ceiling; the page ceiling on this site is no longer counted (as bulk contacts, as delivery runs to the website ' s own limit). */
    override fun onOutwardStart(ctx: ToolContext, site: String) = dwell.outwardStart(site)

    override fun onOutwardEnd(ctx: ToolContext, site: String, done: Boolean) = dwell.outwardEnd(site, done)

    /** Take another look: the interface status of this page at this moment, plus the beginning of the entire page text (the interface status only has elements in the viewport). */
    override suspend fun freshLook(ctx: ToolContext, withImage: Boolean): Look? {
        val p = port ?: return null
        return ctx.sessions[id]?.freshLook(withImage) { pageStart(p)?.let { webRead(it, null) } }
    }

    /** Confirm that the declared app is the site host name on the web page (the internationalized domain name is in ASCII form), which is consistent with the packageName of the web page reading screen. */
    private fun declaredHost(app: String): String {
        val host = app.takeIf { it.isNotEmpty() && it.none { c -> c in "/:?#@\\ " } }?.let { UrlHost.of("https://$it") }
        if (host == null || !HOST_RE.matches(host))
            throw ArgError("app", "on the web surface, must be the site host shown as currentSite, e.g. shop.example.com")
        return host
    }

    /** The beginning of the entire page of text. */
    private suspend fun pageStart(p: WebPort): String? {
        val text = try { p.readPage(EVIDENCE_PAGE_CHARS, 0, scrollLazy = false).text } catch (e: CancellationException) { throw e } catch (e: Exception) { null }
        return text?.takeIf { it.isNotBlank() }?.let { "Web body(Start):\n$it" }
    }

    /** The version (mobile / desktop) used by the current tag at the moment; if it cannot be read, it will be null. */
    private suspend fun siteMode(p: WebPort): String? = try { p.siteMode() } catch (e: CancellationException) { throw e } catch (e: Exception) { null }

    /**
     * The set of screen tools on the web page can be used to read the screen and perform actions through it: the return key is to go back on the page; the package name for screen reading is replaced with the site host name
     * The screen is read with the address of a new page for [dwell];
     * It is possible to make up for the stay on this page before the page change action (click, back, key press, scroll down, slide), ranging from typing, clearing, and scrolling up.
     * When you press numbered points, back, press buttons, and scroll down, you do not press the screen coordinates. You can gently scroll the page a few times during the pause; you do not scroll when you press the coordinate points and slide to pause (the coordinates will not match up).
     * When the page in this task of this website reaches the upper limit, no action other than scrolling down will be performed, and page_limit will be reported.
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
            // Roll down is the rest of the page: roll up to the maximum number of pages; stay-in user plugs in and not roll
            try { dwell.before(port = port, gate = false) } catch (e: DwellStop) { return ActionResult.Failed(e.code, e.detail) }
            val mark = dwell.scrollMark(port)
            return port.scroll(ref, snapshotId, true).also { dwell.afterScroll(port, mark) }
        }

        /** First make up for the stay (if the page limit is reached, if the user interrupts during the stay, it will not be done, and page_limit or skipped_for_new_message will be reported), and then [action] will be done. */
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

/** The web page port of this task; if there is no web page, it is null. */
internal val ToolContext.web: WebPort? get() = this[WebCapability.KEY]?.port

/** This task stays page by page; no web page capability is null. */
internal val ToolContext.dwell: PageDwell? get() = this[WebCapability.KEY]?.dwell

internal val ToolContext.workspacePath: ((String) -> WorkspacePathCheck)? get() = this[WebCapability.KEY]?.workspacePath
