package com.wangzan101.ultronpro.miniapp

import android.webkit.JavascriptInterface
import com.wangzan101.ultronpro.core.miniapp.ActionKind
import com.wangzan101.ultronpro.core.miniapp.ActionResult
import com.wangzan101.ultronpro.core.miniapp.MiniAppJson
import com.wangzan101.ultronpro.core.miniapp.MiniAppManifest
import com.wangzan101.ultronpro.core.miniapp.MiniAppPort
import com.wangzan101.ultronpro.core.miniapp.MiniAppStore
import com.wangzan101.ultronpro.core.miniapp.PageCaller
import com.wangzan101.ultronpro.core.miniapp.parseManifest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

/**
 * The bridge between the small application page and the native one (design draft §8.3) is called `UltronProBridge` in the page. For online conventions, see the comments at the top of the component library `ultronpro-ui.js`:
 * The page is called `UltronProBridge.call(id, method, argsJson)`, where [scope] is completed and then [post] is executed `window.__ultronproReply(id, json)`.
 *
 * - run: The source is fixed `user`, ask_ultronpro is allowed (the port is released according to the uses in the list: if the task is not declared, it returns not_declared);
 * Initiated by the call calculation page ([page]): ask_ultronpro requires the user to have just clicked on this page (otherwise needs_gesture), and ai only runs one small application at the same time (otherwise it is busy)
 * - query: read-only SQL, up to 1,000 rows (not 50 rows for the model), value as is (money is points)
 * - undo: by undo number, or by row (the batch in which this row is inserted); source `user`
 * - When schema: [scriptsAvailable] is false (this phone does not have a sandbox), the script action has `"unavailable": "no_sandbox"`, and the component grays out the button accordingly (Design Draft §7.5)
 * - toast, share, openFile, pickFile: leave it to the side of the interface [ui]; if there is none (trial run, single test), it will return unsupported
 *
 * Only annotations are from Android: they can be run directly in JVM unit tests. [scope] decides which thread to do it in (the interface is given to the IO thread), [post] returns to the main thread by itself.
 * [page] is the natively recorded "the user has just clicked on this page" (see [PageTouch]); if it is not given, it will be treated as if it has never been clicked.
 */
class MiniAppBridge(
    private val appId: String,
    private val port: MiniAppPort,
    private val scope: CoroutineScope,
    private val post: (String) -> Unit,
    private val ui: Ui? = null,
    private val scriptsAvailable: () -> Boolean = { true },
    private val page: PageCaller = PageCaller { false },
) {
    /** There are a few things that need to be done by the interface. The paths are all relative paths under data/files and have been checked not to go out of bounds. */
    interface Ui {
        suspend fun toast(text: String)
        suspend fun shareText(text: String)
        suspend fun shareFile(path: String)
        /** Open the file under data/files/; when [asText] is true, it will only be viewed as plain text (web pages, SVG and other content that can run things). */
        suspend fun openFile(path: String, asText: Boolean)

        /** The beginning of the file must be at most [ACTIVE_SNIFF] bytes, used to identify web pages and SVG without extensions. */
        suspend fun head(path: String): ByteArray

        /** Let the user select a file, store it in data/files/ and return the relative path; if canceled, it will be null. */
        suspend fun pickFile(accept: String?): String?
    }

    @JavascriptInterface
    fun call(id: String?, method: String?, argsJson: String?) {
        val callId = id ?: return
        scope.launch {
            val reply = try {
                ok(handle(method.orEmpty(), parseArgs(argsJson)))
            } catch (e: CancellationException) {
                throw e
            } catch (e: BridgeError) {
                error(e.code, e.detail)
            } catch (e: Exception) {
                error("failed", e.message ?: e.toString())
            }
            post(replyScript(callId, reply))
        }
    }

    /**
     * If the data version of this small application changes (not counting the initial one), it will notify the page to recheck.
     * After the cold start, there is no key for it in the changes (only for the first bump), and if there is no key, it will be 0: The first bump is a change from 0 to 1, and it will still be notified.
     */
    fun watch(changes: Flow<Map<String, Long>>): Job = scope.launch {
        changes.map { it[appId] ?: 0L }.distinctUntilChanged().drop(1).collect { post(CHANGED) }
    }

    private suspend fun handle(method: String, args: JsonObject): JsonElement = when (method) {
        "run" -> {
            val action = args.string("action") ?: bad("run needs {\"action\", \"params\"}")
            val params = when (val p = args["params"]) {
                null, is JsonNull -> JsonObject(emptyMap())
                is JsonObject -> p
                else -> bad("params must be an object")
            }
            when (val r = port.run(appId, action, params, SOURCE, allowAsk = true, page = page)) {
                is ActionResult.Rows -> buildJsonObject {
                    put("columns", JsonArray(r.columns.map(::JsonPrimitive)))
                    put("rows", objects(r))
                    put("total", r.total)
                }
                else -> value(r)
            }
        }
        "query" -> {
            val sql = args.string("sql") ?: bad("query needs {\"sql\", \"args\"}")
            val sqlArgs = when (val a = args["args"]) {
                null, is JsonNull -> JsonArray(emptyList())
                is JsonArray -> a
                else -> bad("args must be an array")
            }
            when (val r = port.query(appId, null, sql, JsonObject(mapOf("args" to sqlArgs)), forModel = false)) {
                is ActionResult.Rows -> objects(r)
                else -> value(r)
            }
        }
        "schema" -> {
            val text = port.file(appId, "app.json") ?: throw BridgeError("no_app", "no mini app \"$appId\"")
            schema(parseManifest(text).getOrElse { throw BridgeError("failed", it.message ?: "bad app.json") }, scriptsAvailable())
        }
        "undo" -> {
            val batch = (args["batch"] as? JsonPrimitive)?.takeUnless { it.isString }?.longOrNull
            val table = args.string("table")
            val row = (args["row"] as? JsonPrimitive)?.takeUnless { it.isString }?.longOrNull
            val b = when {
                batch != null -> batch
                table != null && row != null -> port.batchOf(appId, table, row) ?: run {
                    if (port.file(appId, "app.json") == null) throw BridgeError("no_app", "no mini app \"$appId\"")
                    throw BridgeError("no_batch", "no insert of $table #$row in the change log (it keeps 30 days)")
                }
                else -> bad("undo needs {\"batch\"} or {\"table\", \"row\"}")
            }
            value(port.undo(appId, b, SOURCE))
        }
        "toast" -> JsonNull.also { ui().toast(args.string("text") ?: bad("toast needs {\"text\"}")) }
        "share" -> JsonNull.also {
            val text = args.string("text")
            val path = args.string("path")
            when {
                text != null -> ui().shareText(text)
                path != null -> ui().shareFile(filePath(path))
                else -> bad("share needs {\"text\"} or {\"path\"}")
            }
        }
        "openFile" -> JsonNull.also {
            val p = filePath(args.string("path") ?: bad("openFile needs {\"path\"}"))
            ui().openFile(p, asText = activeContent(p, ui().head(p)))
        }
        "pickFile" -> ui().pickFile(args.string("accept"))?.let(::JsonPrimitive) ?: JsonNull
        else -> throw BridgeError("unknown_method", "no method \"$method\"")
    }

    private fun ui(): Ui = ui ?: throw BridgeError("unsupported", "not available here")

    private fun filePath(path: String): String {
        MiniAppStore.pathIssue(path)?.let { bad("path \"$path\": $it") }
        return path
    }

    private class BridgeError(val code: String, val detail: String) : Exception("$code: $detail")

    private fun bad(detail: String): Nothing = throw BridgeError("bad_args", detail)

    private fun parseArgs(json: String?): JsonObject {
        if (json.isNullOrBlank()) return JsonObject(emptyMap())
        return runCatching { Json.parseToJsonElement(json) }.getOrNull() as? JsonObject ?: bad("arguments must be a JSON object")
    }

    private fun JsonObject.string(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content

    /** Result of writing, undoing; rejection becomes an error. */
    private fun value(r: ActionResult): JsonElement = when (r) {
        is ActionResult.Wrote -> buildJsonObject {
            put("batch", r.batch)
            put("op", r.op)
            put("rows", JsonArray(r.rows.map(::JsonPrimitive)))
            r.note?.let { put("note", it) }
        }
        is ActionResult.Rejected -> throw BridgeError(r.code, r.message)
        is ActionResult.Rows -> objects(r)
        is ActionResult.Deferred -> throw BridgeError("failed", "action \"${r.action}\" was not carried out")
    }

    private fun objects(r: ActionResult.Rows) = JsonArray(r.rows.map { row -> JsonObject(r.columns.zip(row).toMap()) })

    companion object {
        private const val SOURCE = "user"

        /** When identifying the content, look at the number of bytes at the beginning of the file. */
        const val ACTIVE_SNIFF = 512

        /** Browsers and viewers will run extensions as web pages or scripts. */
        private val ACTIVE_EXT = setOf("html", "htm", "xhtml", "xht", "shtml", "svg", "svgz", "xml", "xsl", "xslt", "mht", "mhtml", "hta")

        /**
         * Does the file in data/files/ have the content of something that can be run: by extension, or at the beginning (removing BOM, blanks, and NUL) it is `<`.
         * The imported data can be brought into webpages and SVGs posted by others (Design Draft §12.2), and can be opened by other apps in webpage mode to run scripts and connect to the Internet.
         * Therefore, such documents should only be viewed as text.
         */
        internal fun activeContent(path: String, head: ByteArray): Boolean {
            val name = path.substringAfterLast('/')
            if (name.contains('.') && name.substringAfterLast('.').lowercase() in ACTIVE_EXT) return true
            val text = String(head.copyOf(minOf(head.size, ACTIVE_SNIFF)), Charsets.ISO_8859_1)
            val start = text.indexOfFirst { it != '\u0000' && !it.isWhitespace() && it !in "\u00EF\u00BB\u00BF\u00FE\u00FF" }
            return start >= 0 && text[start] == '<'
        }

        internal const val CHANGED = "window.__ultronproChanged && window.__ultronproChanged()"

        /**
         * `ultronpro.schema()` gives: tables and actions in app.json, the same (leave out the default value). It was also used on the fake bridge for the trial run.
         * When [scripts] is false, each script action will have one more `"unavailable": "no_sandbox"` (the same code as when the port is rejected).
         */
        fun schema(manifest: MiniAppManifest, scripts: Boolean = true): JsonObject {
            val full = MiniAppJson.encodeToJsonElement(MiniAppManifest.serializer(), manifest).jsonObject
            val actions = full["actions"]?.jsonObject ?: JsonObject(emptyMap())
            return buildJsonObject {
                put("tables", full["tables"] ?: JsonObject(emptyMap()))
                put("actions", if (scripts) actions else JsonObject(actions.mapValues { (name, a) ->
                    if (manifest.actions[name]?.kind != ActionKind.script) a else JsonObject(a.jsonObject + ("unavailable" to JsonPrimitive(NO_SANDBOX)))
                }))
            }
        }

        /** The reason code why the script action cannot be run on this phone is the same as when `LocalMiniAppPort` is rejected. */
        internal const val NO_SANDBOX = "no_sandbox"

        private fun ok(value: JsonElement) = buildJsonObject {
            put("ok", true)
            put("value", value)
        }

        private fun error(code: String, detail: String) = buildJsonObject {
            put("ok", false)
            put("error", buildJsonObject {
                put("code", code)
                put("detail", detail)
            })
        }

        /** `window.__ultronproReply(id, "json")`: Both parameters are JS string literals, U+2028/2029 and `</` are escaped. */
        internal fun replyScript(id: String, reply: JsonObject): String =
            "window.__ultronproReply(${jsString(id)}, ${jsString(reply.toString())})"

        private fun jsString(s: String): String = JsonPrimitive(s).toString()
            .replace("\u2028", "\\u2028").replace("\u2029", "\\u2029").replace("</", "<\\/")
    }
}
