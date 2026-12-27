package com.wangzan101.ultronpro.core.miniapp

import kotlinx.serialization.json.JsonObject
import java.io.File

/**
 * A small application in the starting index (Design Draft §10.2): [tables] is the number of rows per table; if [foreign] is true, it means someone else wrote it (import, table of contents).
 */
data class IndexApp(
    val id: String,
    val name: String,
    val forUltronPro: String,
    val tables: Map<String, Int>,
    val usedMs: Long,
    val updatedMs: Long,
    val foreign: Boolean,
)

/**
 * Things the port can't handle on its own and require the host (App) to handle it. The core only recognizes this interface, implemented on the app side; Fake ones are used in testing.
 */
interface MiniAppHost {
    /** Can this phone run script actions (sandboxed, it's arm64). */
    fun scriptsAvailable(): Boolean

    /** Assign [goal] to ULTRON-PRO as a task where a user is present; Return to the description of "Dispatched." */
    suspend fun askUltronPro(appId: String, goal: String): String

    /** Adjust the lightweight model once (without using the main model); Return to the original model text. */
    suspend fun ai(appId: String, prompt: String): String

    /**
     * [ai] How long can there be no progress (sending requests, receiving replies and incoming data): The model to be used this time has a read timeout for a single request (users can increase it for slow local inference)
     * Add [AI_QUIET_MARGIN_MS]. Ports only intercept calls that have not been active; Actions (retrying, key change, group transfer, stream output text) are not intercepted, so answers that could have been completed before are still completed.
     * By default, the default read timeout (120 seconds) is calculated based on the model request.
     */
    fun aiQuietMs(appId: String): Long = DEFAULT_AI_QUIET_MS

    companion object {
        const val AI_QUIET_MARGIN_MS = 30_000L
        const val DEFAULT_AI_QUIET_MS = 120_000L + AI_QUIET_MARGIN_MS
    }

    /** In this small application's sandbox workspace, running [file], [input] is input JSON; Returns the full text of standard output, throws an exception if failed. */
    suspend fun script(appId: String, file: File, input: String): String
}

/**
 * Page calls initiated via bridge (Design Draft §8.3). Page scripts can be adjusted as you wish: set them as soon as you open them, cycle them, or schedule them.
 * Therefore, the tasks assigned to the model are checked by the port according to this clause to see if the user is truly present (§6:ask_ultronpro is a "user present" dispatch).
 */
fun interface PageCaller {
    /**
     * The user has just clicked on this page (natively received touch, key, and accessibility clicks, but the page script can't create them): if there is, take it this time and return true,
     * The same tap only allows one dispatch; No false was returned.
     */
    fun takeTouch(): Boolean
}

/**
 * All callers (model tools, interface bridges, MCP, data sources) use small applications through here.
 * When the mini-app is not found: reads return null, actions return `Rejected("no_app", …)`.
 */
interface MiniAppPort {
    /** All small apps, each item (starting index, list). */
    fun list(): List<IndexApp>

    /** "Business Card" for Mini Apps ([MiniAppCard]); This small app is not null. */
    fun card(id: String): String?

    /** The full text of a file in the current version (including app.json); none is null. */
    fun file(id: String, path: String): String?

    /**
     * Run a declared query/aggregate action ([[action]) or a read-only SQL ([[sql]), choose one of the two.
     * [forModel] up to 50 rows; otherwise, 1,000 rows; [ActionResult.Rows.total] is the number of rows without truncation.
     * When using [[sql], [params] can only be empty, or `{"args":[…]}` can be filled in the SQL `?` in sequence.
     */
    fun query(id: String, action: String?, sql: String?, params: JsonObject, forModel: Boolean): ActionResult

    /**
     * Run a statement action; Write the source [source]. ask_ultronpro, AI, and script are all done here;
     * If [allowAsk] is false (the caller is ULTRON-PRO), ask_ultronpro is rejected.
     * [[page] Not null means the page initiated (interface bridge): ask_ultronpro The user must have just clicked the page (otherwise `needs_gesture`),
     * AI only runs one small app at the same time (otherwise `busy`). Other callers give null.
     */
    suspend fun run(id: String, action: String, params: JsonObject, source: String, allowAsk: Boolean, page: PageCaller? = null): ActionResult

    /** Revoke a batch according to the cancellation number. */
    fun undo(id: String, batch: Long, source: String): ActionResult

    /**
     * The batch that was inserted in line [[row] in [table] (the latest insertion in the change record, undoing and returning also counts);
     * On the interface, click the line to "Undo this item" and use it to find the revocation number. The change record does not have this small app as null (cleared after more than 30 days, rows are migrated), or this small app is null.
     */
    fun batchOf(id: String, table: String, row: Long): Long?

    /** Create or save a new version (Design Draft §11). */
    suspend fun save(req: SaveRequest): SaveOutcome

    /** Binding this conversation to a small app; When binding several items, take the most recently created or recently bound. */
    fun boundTo(conversationId: String): String?

    /** Improvement signals that appear in this small application during a task (Design Draft §11.5) are handed over to the drafting party. */
    fun signals(id: String, signals: Set<String>)
}
