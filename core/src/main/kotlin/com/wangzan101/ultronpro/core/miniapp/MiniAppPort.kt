package com.wangzan101.ultronpro.core.miniapp

import kotlinx.serialization.json.JsonObject
import java.io.File

/**
 * A small application in the opening index (design draft §10.2): [tables] is the number of rows in each table. When [foreign] is true, it means that it was written by someone else (import, directory).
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
 * The port cannot do it by itself, it needs to be done by the host (App). The core only recognizes this interface and implements it on the App side; use a fake one in testing.
 */
interface MiniAppHost {
    /** Can this phone run script actions (sandbox installed, arm64). */
    fun scriptsAvailable(): Boolean

    /** Send [goal] to ULTRON-PRO as a user-at-home task; return to the "sended" instructions. */
    suspend fun askUltronPro(appId: String, goal: String): String

    /** Call a lightweight model (without using the main model); return the original text of the model. */
    suspend fun ai(appId: String, prompt: String): String

    /**
     * [ai] How long can it last without any progress (sending a request, receiving a reply, streaming data): the read timeout of a request for the model to be used this time (the user can increase it for slow local inference)
     * Added [AI_QUIET_MARGIN_MS]. The port only intercepts calls that have been silent; calls that are in motion (retry, key change, group transfer, streaming words) are not intercepted, so questions that could be answered before can still be answered.
     * By default, the model request default read timeout (120 seconds) is calculated.
     */
    fun aiQuietMs(appId: String): Long = DEFAULT_AI_QUIET_MS

    companion object {
        const val AI_QUIET_MARGIN_MS = 30_000L
        const val DEFAULT_AI_QUIET_MS = 120_000L + AI_QUIET_MARGIN_MS
    }

    /** Run [file] in the sandbox workspace of this small application, [input] is the input JSON; return the full text of the standard output, and throw an exception if it fails. */
    suspend fun script(appId: String, file: File, input: String): String
}

/**
 * Call initiated by the page via the bridge (Design Draft §8.3). You can adjust the page script whenever you want: adjust it as soon as it is opened, adjust it in a loop, or adjust it regularly.
 * So the work given to the model is by the port to see if the user is actually present by this entry (§6:ask_ultronpro is a "user-at-sent" delivery).
 */
fun interface PageCaller {
    /**
     * The user has just clicked on this page (touches, buttons, and barrier-free clicks received natively cannot be created by the page script): take this time and return true,
     * Only one dispatch will be released on the same click; false will not be returned.
     */
    fun takeTouch(): Boolean
}

/**
 * All callers (model tools, interface bridges, MCPs, data sources) use small applications through here.
 * When the applet cannot be found: the read returns null, and the action returns `Rejected("no_app", …)`.
 */
interface MiniAppPort {
    /** All small applications, each item (starting index, list). */
    fun list(): List<IndexApp>

    /** The small application "business card" ([MiniAppCard]); no such application is null. */
    fun card(id: String): String?

    /** The full text of a file in the current version (including app.json); if not, null. */
    fun file(id: String, path: String): String?

    /**
     * Run a declared query/aggregate action ([action]), or a read-only SQL ([sql]), choose one.
     * Maximum of 50 rows when [forModel], 1,000 rows otherwise; [ActionResult.Rows.total] is the number of rows without truncation.
     * When using [sql], [params] can only be empty, or `{"args":[…]}` must be filled in with `?` in SQL.
     */
    fun query(id: String, action: String?, sql: String?, params: JsonObject, forModel: Boolean): ActionResult

    /**
     * Run a declared action; the source of writing is [source]. ask_ultronpro, ai, and script are also completed here;
     * ask_ultronpro is rejected when [allowAsk] is false (caller is ULTRON-PRO).
     * [page] is not null, indicating that it is initiated by the page (bridge of the interface): ask_ultronpro requires the user to have just clicked on the page (otherwise `needs_gesture`),
     * ai only runs one small application at the same time (otherwise `busy`). Other callers give null.
     */
    suspend fun run(id: String, action: String, params: JsonObject, source: String, allowAsk: Boolean, page: PageCaller? = null): ActionResult

    /** Undo a batch according to the undo number. */
    fun undo(id: String, batch: Long, source: String): ActionResult

    /**
     * The batch of rows [row] in [table] inserted (the latest insertion in the change record, the undo and put back are also counted);
     * The interface uses the line "Undo this" to find the revocation number. The change record does not contain (over 30 days, the line is removed) or the application is not KK1KT.
     */
    fun batchOf(id: String, table: String, row: Long): Long?

    /** Create or save a new version (Design Draft §11). */
    suspend fun save(req: SaveRequest): SaveOutcome

    /** The small application that is bound to this conversation; if there are several bound, the most recently created or most recently bound one will be used. */
    fun boundTo(conversationId: String): String?

    /** The improvement signals of this small application in a task (Design Draft §11.5) are given to the party who drafted the suggestions. */
    fun signals(id: String, signals: Set<String>)
}
