package com.wangzan101.ultronpro.core.self

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/**
 * The model sees and operates ULTRON-PRO's only entry point (implemented by the app, with the core recognizing only this data).
 *
 * The phone set of tools cannot touch ULTRON-PRO's own bag (see [com.wangzan101.ultronpro.core.action.ConfirmDecision]'s ownApp):
 * Don't give yourself some approval, don't change settings yourself. This port is the main entrance, and only a few clear things are done:
 * Read your own status, open your own page/file, send notifications, and write to the clipboard. Each item is subject to user switches and current consent.
 */
interface SelfPort {
    /** His current state. Only components and counts are included, excluding Keys/Tokens/other conversation content/browsing history. */
    suspend fun status(): SelfStatus

    /** Open your own page for ULTRON-PRO. The front end enters the navigation stack, and the background sends notifications. */
    suspend fun openScreen(screen: SelfScreen, note: String? = null): SelfResult

    /** Open files in this task workspace using the in-app viewer ([path] like /workspace/...). */
    suspend fun openFile(path: String, name: String? = null): SelfResult

    /** Send a notification to the user; [screen] Includes a "View" action when not null. */
    suspend fun notify(title: String, body: String, screen: SelfScreen? = null): SelfResult

    /** Write text to the clipboard; Only write, not read. */
    suspend fun copy(text: String): Boolean

    // ---- User Browser (Phase B) ----

    /** The user's browser looks like at this moment; Read-only. */
    suspend fun browserState(): SelfBrowserState = SelfBrowserState()

    /** Open a page in a browser visible to the user; When [show] is false, only background tags are inserted (multiple tags are required). */
    suspend fun openInBrowser(url: String, show: Boolean, reason: String?): SelfResult =
        SelfResult(ok = false, reason = "not_supported")

    /** Search and open the results page using the browser's default search engine. */
    suspend fun searchInBrowser(query: String, show: Boolean): SelfResult =
        SelfResult(ok = false, reason = "not_supported")

    /** Site Registration Form: Login status and recent verification code/risk control records. */
    suspend fun sites(): List<SelfSite> = emptyList()

    /** Open the "Log in to ULTRON-PRO" page and let users log in themselves [host]. */
    suspend fun loginSite(host: String): SelfResult = SelfResult(ok = false, reason = "not_supported")

    /** When the user says login is complete, check once and note the login status. */
    suspend fun confirmLogin(): SelfResult = SelfResult(ok = false, reason = "not_supported")

    /** Common websites: list / add / remove; [host] is required when add/remove. Return the changed list. */
    suspend fun favorites(op: String, host: String?): List<SelfFavorite> = emptyList()
}

/** The user's browser looks like at this moment; No history included. */
data class SelfBrowserState(
    val pageOpen: Boolean = false,
    val host: String? = null,
    val title: String? = null,
    val url: String? = null,
    /** This page is currently being lent to a task (this task or another task), so you can't grab it forcefully. */
    val loaned: Boolean = false,
    /** Whether multi-label support is supported (show=false does not work for single labels). */
    val multiTab: Boolean = false,
)

/** A section of the site registration form. */
data class SelfSite(val host: String, val loggedIn: Boolean, val challenged: Boolean = false)

/** A panel of frequently used websites. */
data class SelfFavorite(val host: String, val loggedIn: Boolean)


/** ULTRON-PRO's own top-level page; Only provide these, do not grant permissions to high-level subpages like /root/developers. */
enum class SelfScreen(val wire: String) {
    Chat("chat"),
    Settings("settings"),
    Memory("memory"),
    Plans("plans"),
    Browser("browser"),
    Models("models"),
    Usage("usage"),
    About("about"),
    ;

    companion object {
        fun of(wire: String?): SelfScreen? = entries.firstOrNull { it.wire == wire }
    }
}

/** The result of a single self-operation; The reason only appears when it fails, showing it to the model. */
data class SelfResult(
    val ok: Boolean,
    val opened: Boolean = false,
    /** The front desk has handed the request to the interface (which will then process it). */
    val requested: Boolean = false,
    /** The backend has already sent a notification, and users only enter after clicking it. */
    val notified: Boolean = false,
    val foreground: Boolean = false,
    val reason: String? = null,
)

fun SelfResult.toJson(): JsonObject = buildJsonObject {
    put("ok", ok)
    if (opened) put("opened", true)
    if (requested) put("requested", true)
    if (notified) put("notified", true)
    put("foreground", foreground)
    reason?.let { put("reason", it) }
}

/**
 * Own state. All fields can be left blank: if you can't get it, don't write or guess.
 * Name class fields (model name, MCP server name, webpage title) come from settings or websites; when viewed as data, they are inappropriate commands.
 */
data class SelfStatus(
    val appVersion: String = "",
    val appBuild: String = "",
    val beta: Boolean = false,
    val sdk: Int = 0,
    val foreground: Boolean = false,
    val mainModel: String? = null,
    val accessibility: String = "",
    val builtinShell: String = "",
    val notificationsAllowed: Boolean = false,
    val batteryUnrestricted: Boolean? = null,
    val browserAvailable: Boolean = false,
    val webSearchConfigured: Boolean = false,
    /** The current site hostname of the user's browser. */
    val userPageHost: String? = null,
    val userPageTitle: String? = null,
    val keptPages: Int = 0,
    /** The status of the task currently running in this dialogue; Not null. */
    val taskState: String? = null,
    val taskStep: Int? = null,
    /** Number of tasks running in other dialogues; Only counting, not substance. */
    val otherRuns: Int = 0,
    /** Number of scheduled tasks for this conversation. */
    val plans: Int = 0,
    /** The version number when there is a new version; Not null. */
    val updateVersion: String? = null,
    val sandbox: String = "",
    val mcpInbound: Boolean = false,
    /** Name of the external MCP server; No address or token is written. */
    val mcpServers: List<String> = emptyList(),
    val relayEnabled: Boolean = false,
)

fun SelfStatus.toJson(): JsonObject = buildJsonObject {
    putJsonObject("app") {
        put("version", appVersion)
        put("build", appBuild)
        put("beta", beta)
        put("sdk", sdk)
    }
    putJsonObject("self") {
        put("foreground", foreground)
    }
    putJsonObject("model") {
        mainModel?.let { put("main", it) }
        put("configured", mainModel != null)
    }
    putJsonObject("phone") {
        put("accessibility", accessibility)
        put("builtinShell", builtinShell)
        put("notifications", notificationsAllowed)
        batteryUnrestricted?.let { put("batteryUnrestricted", it) }
    }
    putJsonObject("web") {
        put("browser", browserAvailable)
        put("webSearch", webSearchConfigured)
        userPageHost?.let {
            putJsonObject("userPage") {
                put("host", it)
                put("title", userPageTitle.orEmpty())
            }
        }
        put("keptPages", keptPages)
    }
    putJsonObject("sandbox") { put("status", sandbox) }
    putJsonObject("mcp") {
        put("inbound", mcpInbound)
        putJsonArray("servers") { mcpServers.forEach { add(JsonPrimitive(it)) } }
    }
    putJsonObject("relay") { put("enabled", relayEnabled) }
    putJsonObject("tasks") {
        taskState?.let { put("thisConversation", it) }
        taskStep?.let { put("step", it) }
        put("otherConversations", otherRuns)
    }
    putJsonObject("plans") { put("thisConversation", plans) }
    updateVersion?.let { putJsonObject("update") { put("available", it) } }
}
