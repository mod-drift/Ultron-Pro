package com.wangzan101.ultronpro.core.self

import com.wangzan101.ultronpro.core.prompt.Prompts
import com.wangzan101.ultronpro.core.action.ActionRisk
import com.wangzan101.ultronpro.core.action.Risk as ApprovalRisk
import com.wangzan101.ultronpro.core.tool.AgentTool
import com.wangzan101.ultronpro.core.tool.ArgError
import com.wangzan101.ultronpro.core.tool.Args
import com.wangzan101.ultronpro.core.tool.Concurrency
import com.wangzan101.ultronpro.core.tool.Risk
import com.wangzan101.ultronpro.core.tool.ToolContext
import com.wangzan101.ultronpro.core.tool.ToolDef
import com.wangzan101.ultronpro.core.tool.ToolExecution
import com.wangzan101.ultronpro.core.tool.Verb
import com.wangzan101.ultronpro.core.tool.argStr
import com.wangzan101.ultronpro.core.tool.bool
import com.wangzan101.ultronpro.core.tool.fail
import com.wangzan101.ultronpro.core.tool.ok
import com.wangzan101.ultronpro.core.tool.str
import com.wangzan101.ultronpro.core.workspace.SandboxPaths
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/**
 * Built-in tools: Read your own status, open your own page/file, send notifications, write to clipboard.
 *
 * These tools do not move the screen (offScreen), and do not go through the screen-level settings of mobile phones or websites; Only for main UI tasks on the phone that have users,
 * Sensitive actions should also be queried by the user when using [com.wangzan101.ultronpro.core.tool.AskPort] in execute.
 * Mobile tools still cannot touch ULTRON-PRO's own bag (see ConfirmDecision.ownApp), which is not bypassing it but another front door.
 */
internal interface SelfTool : AgentTool {
    override val offScreen: Boolean get() = true
    override fun available(ctx: ToolContext) = ctx.config.self != null
}

private fun port(ctx: ToolContext): SelfPort =
    ctx.config.self ?: error("self tools are only offered to UI tasks")

private fun operate(ctx: ToolContext): SelfPort =
    ctx.config.selfOperate ?: error("self tools are only offered to UI tasks")

/** Read-only: own state. */
internal object UltronProStatus : SelfTool {
    override val verb = Verb.SelfStatus
    override val label = "Check your own status"
    override val risk = Risk.Read
    /** read-only, no touching screen; Takes the read-only call route without going through the write operation entry. */
    override val offScreen = false
    override val concurrency = Concurrency.ParallelSafe
    override val def = ToolDef("ultronpro_status", Prompts.tool("ultronpro_status"))

    override suspend fun execute(a: Args, ctx: ToolContext): ToolExecution {
        val status = port(ctx).status()
        return ok { put("status", status.toJson()) }
    }
}

/** Open a page of ULTRON-PRO itself; Only modify the page in front of the user, without changing any settings. */
internal object UltronProOpenScreen : SelfTool {
    override val verb = Verb.SelfOpenScreen
    override val label = "Open the ULTRON-PRO page"
    override val risk = Risk.Write
    override val def = ToolDef(
        "ultronpro_open_screen",
        Prompts.tool("ultronpro_open_screen"),
        mapOf(
            "screen" to str("Which ULTRON-PRO screen to open.", SelfScreen.entries.map { it.wire }),
            "note" to str("Optional short reason shown to the user, in the user's language."),
        ),
        listOf("screen"),
    )

    override fun available(ctx: ToolContext) = ctx.config.selfOperate != null

    override suspend fun execute(a: Args, ctx: ToolContext): ToolExecution {
        val wire = a.str("screen")!!
        val screen = SelfScreen.of(wire) ?: throw ArgError("screen", "must be one of ${SelfScreen.entries.joinToString("|") { it.wire }}")
        val note = a.str("note", max = 200)
        return ToolExecution(operate(ctx).openScreen(screen, note).toJson())
    }
}

/** Open files in the workspace using the in-app viewer. */
internal object UltronProOpenFile : SelfTool {
    override val verb = Verb.SelfOpenFile
    override val label = "Open the file"
    override val risk = Risk.Write
    override val def = ToolDef(
        "ultronpro_open_file",
        Prompts.tool("ultronpro_open_file"),
        mapOf(
            "path" to str("Sandbox path of a file under /workspace, e.g. /workspace/out/report.pdf."),
            "name" to str("Optional display name; defaults to the file name."),
        ),
        listOf("path"),
    )

    override fun available(ctx: ToolContext) = ctx.config.selfOperate != null

    override suspend fun execute(a: Args, ctx: ToolContext): ToolExecution {
        val path = a.str("path", max = 1000)!!
        if (!path.startsWith(SandboxPaths.WORKSPACE + "/") || path.split('/').any { it == ".." }) {
            return fail("invalid_path", "path must be a file under ${SandboxPaths.WORKSPACE}/")
        }
        val name = a.str("name", max = 200)
        return ToolExecution(operate(ctx).openFile(path, name).toJson())
    }
}

/** Send a notification to the user; Up to 3 items per task. */
internal object UltronProNotify : SelfTool {
    override val verb = Verb.SelfNotify
    override val label = "Notice issued"
    override val risk = Risk.Write
    override val def = ToolDef(
        "ultronpro_notify",
        Prompts.tool("ultronpro_notify"),
        mapOf(
            "title" to str("Short notification title, in the user's language."),
            "body" to str("What happened, in one or two sentences, in the user's language."),
            "screen" to str("Optional ULTRON-PRO screen to open from the notification.", SelfScreen.entries.map { it.wire }),
        ),
        listOf("title", "body"),
    )

    override fun available(ctx: ToolContext) = ctx.config.selfOperate != null

    override suspend fun execute(a: Args, ctx: ToolContext): ToolExecution {
        if (ctx.selfNotifies >= MAX_NOTIFY) return fail("rate_limited", "At most $MAX_NOTIFY notifications per task.")
        val title = a.str("title", max = 120)!!
        val body = a.str("body", max = 500)!!
        val screen = a.str("screen")?.let { wire ->
            SelfScreen.of(wire) ?: throw ArgError("screen", "must be one of ${SelfScreen.entries.joinToString("|") { it.wire }}")
        }
        val result = operate(ctx).notify(title, body, screen)
        if (result.notified) ctx.selfNotifies++
        return ToolExecution(result.toJson())
    }

    private const val MAX_NOTIFY = 3
}

/** Writing clipboards; but did not read it. */
internal object UltronProCopy : SelfTool {
    override val verb = Verb.SelfCopy
    override val label = "Copy text"
    override val risk = Risk.Write
    override val def = ToolDef(
        "ultronpro_copy",
        Prompts.tool("ultronpro_copy"),
        mapOf("text" to str("The text to put on the clipboard.")),
        listOf("text"),
    )

    override fun available(ctx: ToolContext) = ctx.config.selfOperate != null

    override suspend fun execute(a: Args, ctx: ToolContext): ToolExecution {
        val text = a.str("text", max = 4000)!!
        if (!operate(ctx).copy(text)) return fail("copy_failed", "The clipboard is not available.")
        return ok { put("copied", text.length) }
    }
}

/** Open a page in a browser visible to the user; The user nodded at the moment before opening. */
internal object UltronProOpenInBrowser : SelfTool {
    override val verb = Verb.SelfOpenBrowser
    override val label = "Open it in your browser"
    override val risk = Risk.External
    override val approvalRisk = ApprovalRisk(ActionRisk.External)
    override val logged = true
    override val def = ToolDef(
        "ultronpro_open_in_browser",
        Prompts.tool("ultronpro_open_in_browser"),
        mapOf(
            "url" to str("http/https URL to open in the user's browser."),
            "show" to bool("Switch to the page now (default true). Background tabs need multi-tab support."),
        ),
        listOf("url"),
    )

    override fun available(ctx: ToolContext) = ctx.config.selfOperate != null

    override suspend fun execute(a: Args, ctx: ToolContext): ToolExecution {
        val url = a.str("url", max = SelfUrlPolicy.MAX_URL)!!.trim()
        SelfUrlPolicy.check(url)?.let { return fail("invalid_url", it) }
        val show = a.bool("show", true)
        val port = operate(ctx)
        val state = port.browserState()
        if (state.loaned) return fail("page_in_use", "That page is borrowed by a task right now; do not take it over.")
        if (!show && !state.multiTab) return fail("not_supported", "Background tabs need multi-tab; open the page in the browser instead.")
        return ToolExecution(port.openInBrowser(url, show, a.str("reason", max = 200)).toJson())
    }

    override fun logTarget(o: kotlinx.serialization.json.JsonObject, r: ToolExecution, ctx: ToolContext): String? =
        o.argStr("url")?.let(SelfUrlPolicy::host) ?: o.argStr("url")
}

/** Search and open the results page using the browser's default search engine. */
internal object UltronProSearchInBrowser : SelfTool {
    override val verb = Verb.SelfSearch
    override val label = "Search in the browser"
    override val risk = Risk.External
    override val approvalRisk = ApprovalRisk(ActionRisk.External)
    override val logged = true
    override val def = ToolDef(
        "ultronpro_search_in_browser",
        Prompts.tool("ultronpro_search_in_browser"),
        mapOf(
            "query" to str("What to search for, 1-200 characters."),
            "show" to bool("Switch to the results now (default true)."),
        ),
        listOf("query"),
    )

    override fun available(ctx: ToolContext) = ctx.config.selfOperate != null

    override suspend fun execute(a: Args, ctx: ToolContext): ToolExecution {
        val query = a.str("query", max = 200)!!.trim()
        if (query.isEmpty()) return fail("invalid_query", "query must not be blank")
        val show = a.bool("show", true)
        val port = operate(ctx)
        val state = port.browserState()
        if (state.loaned) return fail("page_in_use", "That page is borrowed by a task right now; do not take it over.")
        if (!show && !state.multiTab) return fail("not_supported", "Background tabs need multi-tab; open the results in the browser instead.")
        return ToolExecution(port.searchInBrowser(query, show).toJson())
    }

    override fun logTarget(o: kotlinx.serialization.json.JsonObject, r: ToolExecution, ctx: ToolContext): String? = o.argStr("query")
}

/** Site registration form: which have logged in, and which have recently been blocked by CAPTCHA/risk control. Read-only. */
internal object UltronProSites : SelfTool {
    override val verb = Verb.SelfSites
    override val label = "View website logins"
    override val risk = Risk.Read
    /** Take the read-only call route without touching the screen. */
    override val offScreen = false
    override val concurrency = Concurrency.ParallelSafe
    override val def = ToolDef("ultronpro_sites", Prompts.tool("ultronpro_sites"))

    override fun available(ctx: ToolContext) = ctx.config.selfOperate != null

    override suspend fun execute(a: Args, ctx: ToolContext): ToolExecution {
        val sites = operate(ctx).sites()
        return ok {
            putJsonArray("sites") {
                sites.forEach { s ->
                    addJsonObject {
                        put("host", s.host)
                        put("loggedIn", s.loggedIn)
                        if (s.challenged) put("challenged", true)
                    }
                }
            }
        }
    }
}

/** The current page in the user's browser; Read-only. */
internal object UltronProUserPage : SelfTool {
    override val verb = Verb.SelfUserPage
    override val label = "View the webpage you are viewing"
    override val risk = Risk.Read
    override val offScreen = false
    override val concurrency = Concurrency.ParallelSafe
    override val def = ToolDef("ultronpro_user_page", Prompts.tool("ultronpro_user_page"))

    override fun available(ctx: ToolContext) = ctx.config.selfOperate != null

    override suspend fun execute(a: Args, ctx: ToolContext): ToolExecution {
        val state = operate(ctx).browserState()
        return ok {
            put("pageOpen", state.pageOpen)
            state.host?.let { put("host", it) }
            state.title?.let { put("title", it) }
            state.url?.let { put("url", it) }
            put("loaned", state.loaned)
            put("multiTab", state.multiTab)
        }
    }
}

/** Open the "Log in to ULTRON-PRO" page and let users log in themselves. */
internal object UltronProLoginSite : SelfTool {
    override val verb = Verb.SelfLogin
    override val label = "Please log in to the website"
    override val risk = Risk.External
    override val approvalRisk = ApprovalRisk(ActionRisk.External)
    override val logged = true
    override val def = ToolDef(
        "ultronpro_login_site",
        Prompts.tool("ultronpro_login_site"),
        mapOf("host" to str("Site host to sign in to, e.g. example.com.")),
        listOf("host"),
    )

    override fun available(ctx: ToolContext) = ctx.config.selfOperate != null

    override suspend fun execute(a: Args, ctx: ToolContext): ToolExecution {
        val raw = a.str("host", max = 300)!!.trim()
        val host = SelfUrlPolicy.hostOf(raw) ?: return fail("invalid_host", "host must be a site host such as example.com")
        val port = operate(ctx)
        val state = port.browserState()
        if (state.loaned) return fail("page_in_use", "That page is borrowed by a task right now; do not take it over.")
        return ToolExecution(port.loginSite(host).toJson())
    }

    override fun logTarget(o: kotlinx.serialization.json.JsonObject, r: ToolExecution, ctx: ToolContext): String? = o.argStr("host")
}

/** When the user says login is complete, check once and note the login status. */
internal object UltronProConfirmLogin : SelfTool {
    override val verb = Verb.SelfConfirmLogin
    override val label = "Check login"
    override val risk = Risk.Write
    override val logged = true
    override val def = ToolDef("ultronpro_confirm_login", Prompts.tool("ultronpro_confirm_login"))

    override fun available(ctx: ToolContext) = ctx.config.selfOperate != null

    override suspend fun execute(a: Args, ctx: ToolContext): ToolExecution =
        ToolExecution(operate(ctx).confirmLogin().toJson())
}

/** Common websites: list / add / remove; Changes are reversible; do not agree to them at the same time. */
internal object UltronProFavorites : SelfTool {
    override val verb = Verb.SelfFavorites
    override val label = "Common websites"
    override val risk = Risk.Write
    override val logged = true
    override val def = ToolDef(
        "ultronpro_favorites",
        Prompts.tool("ultronpro_favorites"),
        mapOf(
            "op" to str("list (default), add, or remove.", listOf("list", "add", "remove")),
            "host" to str("Site host for add/remove, e.g. example.com."),
        ),
    )

    override fun available(ctx: ToolContext) = ctx.config.selfOperate != null

    override suspend fun execute(a: Args, ctx: ToolContext): ToolExecution {
        val op = a.str("op") ?: "list"
        if (op !in setOf("list", "add", "remove")) throw ArgError("op", "must be list, add or remove")
        val host = if (op == "list") null else {
            val raw = a.str("host", max = 300) ?: return fail("missing_host", "host is required for add and remove.")
            SelfUrlPolicy.hostOf(raw) ?: return fail("invalid_host", "host must be a site host such as example.com")
        }
        val list = operate(ctx).favorites(op, host)
        return ok {
            putJsonArray("favorites") {
                list.forEach { f ->
                    addJsonObject {
                        put("host", f.host)
                        put("loggedIn", f.loggedIn)
                    }
                }
            }
        }
    }

    override fun logTarget(o: kotlinx.serialization.json.JsonObject, r: ToolExecution, ctx: ToolContext): String? =
        listOfNotNull(o.argStr("op"), o.argStr("host")).joinToString(" ").ifEmpty { null }
}


internal object SelfGroup {
    val tools: List<AgentTool> = listOf(
        UltronProStatus, UltronProOpenScreen, UltronProOpenFile, UltronProNotify, UltronProCopy,
        UltronProOpenInBrowser, UltronProSearchInBrowser, UltronProSites, UltronProUserPage, UltronProLoginSite, UltronProConfirmLogin, UltronProFavorites,
    )
}
