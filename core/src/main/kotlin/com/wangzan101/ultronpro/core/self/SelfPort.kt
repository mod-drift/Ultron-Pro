package com.wangzan101.ultronpro.core.self

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/**
 * The only entrance for model viewing and operation is ULTRON-PRO (App implementation, the core only recognizes these data).
 *
 * The mobile phone set does not touch the ULTRON-PRO's own bag (see [com.wangzan101.ultronpro.core.action.ConfirmDecision]'s ownApp):
 * Don’t give yourself permission or change the settings yourself. This port is the main entrance and only does a few specific things:
 * Read your own status, open your own pages/files, send notifications, and write to the clipboard. Each piece is subject to user switching and consent.
 */
interface SelfPort {
    /** Self status at this moment. Contains only components and counts, excluding Key/Token/other conversation content/browsing history. */
    suspend fun status(): SelfStatus

    /** Opens a page of ULTRON-PRO itself. Front desk goes to the navigational vault, backstage sends a notice. */
    suspend fun openScreen(screen: SelfScreen, note: String? = null): SelfResult

    /** Use the in-app viewer to open the file in the workspace of this task ([path] is in the form of /workspace/…). */
    suspend fun openFile(path: String, name: String? = null): SelfResult

    /** Sends a notice to the user; [screen] does not carry a " View" action for null. */
    suspend fun notify(title: String, body: String, screen: SelfScreen? = null): SelfResult

    /** Write text to the clipboard; only write, not read. */
    suspend fun copy(text: String): Boolean

    // ---- User browser (Phase B) ----

    /** User browser looks at the moment; read-only. */
    suspend fun browserState(): SelfBrowserState = SelfBrowserState()

    /** Open a page in a browser visible to the user; only put background tags when [show] is false (multiple tags are required). */
    suspend fun openInBrowser(url: String, show: Boolean, reason: String?): SelfResult =
        SelfResult(ok = false, reason = "not_supported")

    /** Search and open the result page using the browser default search engine. */
    suspend fun searchInBrowser(query: String, show: Boolean): SelfResult =
        SelfResult(ok = false, reason = "not_supported")

    /** Site registration form: login status and recent verification code/risk control record. */
    suspend fun sites(): List<SelfSite> = emptyList()

    /** Open the "To ULTRON-PRO Login" page to allow users to log in to [host] themselves. */
    suspend fun loginSite(host: String): SelfResult = SelfResult(ok = false, reason = "not_supported")

    /** The user says that he or she is logged in: check it once and write down the login status. */
    suspend fun confirmLogin(): SelfResult = SelfResult(ok = false, reason = "not_supported")

    /** Commonly used websites: list / add / remove; [host] is required when adding/remove. Return the modified list. */
    suspend fun favorites(op: String, host: String?): List<SelfFavorite> = emptyList()
}

/** User browser looks at the moment; does not contain history. */
data class SelfBrowserState(
    val pageOpen: Boolean = false,
    val host: String? = null,
    val title: String? = null,
    val url: String? = null,
    /** This page is being lent to a task (this task or another task) and cannot be grabbed by force. */
    val loaned: Boolean = false,
    /** Whether to support multiple labels (show=false does not work for single label). */
    val multiTab: Boolean = false,
)

/** An item in the site registration form. */
data class SelfSite(val host: String, val loggedIn: Boolean, val challenged: Boolean = false)

/** A grid for commonly used websites. */
data class SelfFavorite(val host: String, val loggedIn: Boolean)


/** ULTRON-PRO own top level pages; this is the only option; no access to advanced sub-pages such as /root/ Developer. */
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

/** The result of a self-operation; the reason only appears when it fails and is shown to the model. */
data class SelfResult(
    val ok: Boolean,
    val opened: Boolean = false,
    /** The front desk has handed the request to the interface (the interface will process it later). */
    val requested: Boolean = false,
    /** A notification has been sent in the background, and the user clicks to enter. */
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
 * Own status. All fields can be left blank: don’t write if you can’t get it, and don’t guess.
 * Name fields (model name, MCP server name, web page title) come from settings or websites. When the data is viewed, the instructions are inappropriate.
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
    /** The hostname of the site at the moment of the user browser. */
    val userPageHost: String? = null,
    val userPageTitle: String? = null,
    val keptPages: Int = 0,
    /** The status of the task this conversation is running; if not, null. */
    val taskState: String? = null,
    val taskStep: Int? = null,
    /** The number of tasks being run by other dialogues; only the count is given, not the content. */
    val otherRuns: Int = 0,
    /** The number of scheduled tasks for this conversation. */
    val plans: Int = 0,
    /** The version number when there is a new version; if not, it is null. */
    val updateVersion: String? = null,
    val sandbox: String = "",
    val mcpInbound: Boolean = false,
    /** The name of the external MCP server; do not write the address or Token. */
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
