package com.wangzan101.ultronpro.core.run.record

import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import com.wangzan101.ultronpro.core.tool.Verb

/**
 * Run record anonymization: All characters entered in the password box and strings resembling API keys are recorded as `***`.
 * If the caller is unsure whether the target is a password box, they should handle it as yes (better to keep it underrecord).
 */
object Redactor {
    const val MASK = "***"

    private val SK_KEY = Regex("""\bsk-[A-Za-z0-9_\-]{16,}""")
    private val BEARER = Regex("""\bBearer\s+[A-Za-z0-9._~+/=\-]{8,}""")
    private val GOOGLE_KEY = Regex("""\bAIza[0-9A-Za-z_\-]{30,}""")
    /** Google's new authentication key: starting with `AQ.`, followed by a long string of base64url characters. */
    private val GOOGLE_AUTH_KEY = Regex("""\bAQ\.[0-9A-Za-z_\-]{20,}""")
    private val GITHUB_TOKEN = Regex("""\bgh[pousr]_[A-Za-z0-9]{20,}""")

    /** [secretField]: Port report that the target entered this time is the password box. */
    /** [verb]: The action performed by the calling tool (unrecognized tool is null). */
    fun args(verb: Verb?, argsJson: String, secretField: Boolean): String {
        if (verb == Verb.MemorySave || verb == Verb.MemoryEdit) return maskFields(argsJson, MEMORY_ARGS)
        if (verb == Verb.Script) return script(argsJson)
        if (verb == Verb.PhoneCommand) return maskFields(argsJson, setOf("command"))
        // When reading the notification, the phrases screened are mostly names of people or conversation names in the notice: just like the original text read, I don't remember them
        if (verb == Verb.NoticesRead) return maskFields(argsJson, setOf("query"))
        if (verb == Verb.PhoneRun) return phoneRun(argsJson)
        if (verb != Verb.TypeText || !secretField) return text(argsJson)
        val o = try {
            Json.parseToJsonElement(argsJson) as? JsonObject
        } catch (e: SerializationException) {
            null
        } ?: return MASK // If you can't parse it, forget the whole paragraph—better to lose information
        val masked = if ("text" in o) JsonObject(o + ("text" to JsonPrimitive(MASK))) else o
        return text(masked.toString())
    }

    /** The input in the conditional mobile command might be a password, and the entire paragraph is coded by field. */
    private fun phoneRun(argsJson: String): String {
        val o = try { Json.parseToJsonElement(argsJson) as? JsonObject } catch (e: SerializationException) { null } ?: return MASK
        val commands = o["commands"] as? JsonArray ?: return text(argsJson)
        val hidden = JsonArray(commands.map { command ->
            val item = command as? JsonObject ?: return@map command
            if ("text" !in item || item["op"] != JsonPrimitive("type")) item
            else JsonObject(item + ("text" to JsonPrimitive(MASK)))
        })
        return text(JsonObject(o + ("commands" to hidden)).toString())
    }

    /**
     * web_script source code: the words to be entered in the script can be written in any form (hand over to ultronpro.type, first store variables, concatenate),
     * Just like type_text, if it's unclear if it's a password box, just treat it as yes: every string literal in the source code is encoded, leaving only the quotation mark type (template strings are left at the `${…}` position).
     */
    private fun script(argsJson: String): String {
        val o = try { Json.parseToJsonElement(argsJson) as? JsonObject } catch (e: SerializationException) { null } ?: return MASK
        val code = (o["code"] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: return text(argsJson)
        val masked = STRING_LITERAL.replace(code) { m ->
            val q = m.value.first()
            val body = m.value.substring(1, m.value.length - 1)
            if (body.isEmpty()) m.value
            else if (q == '`') "`" + TEMPLATE_HOLE.findAll(body).joinToString("") { h -> MASK + STRING_LITERAL.replace(h.value) { "'$MASK'" } } + MASK + "`"
            else "$q$MASK$q"
        }
        return text(JsonObject(o + ("code" to JsonPrimitive(masked))).toString())
    }

    private val NOTICE_TEXT_FIELDS = setOf("chat", "sender", "text")

    /** Before tool results enter the operation record: the content of memory and any notes written by the user when returning them are omitted (numbers and types are recorded as well). */
    fun result(verb: Verb?, content: JsonObject): JsonObject = when (verb) {
        Verb.MemorySearch -> (content["memories"] as? JsonArray)?.let { arr ->
            JsonObject(content + ("memories" to JsonArray(arr.map { m ->
                (m as? JsonObject)?.let { if ("content" in it) JsonObject(it + ("content" to JsonPrimitive(MASK))) else it } ?: JsonPrimitive(MASK)
            })))
        } ?: content
        // The original text of the notification you read and the sentences written according to it are not entered into the running log (the device only keeps it for two days, so you can't use the record to keep it for too long): keep track of the time, apps, and number of entries
        Verb.NoticesRead -> JsonObject(content.mapValues { (k, v) ->
            if ((k == "items" || k == "notes") && v is JsonArray) JsonArray(v.map { item ->
                (item as? JsonObject)?.let { o -> JsonObject(o.mapValues { (f, x) -> if (f in NOTICE_TEXT_FIELDS) JsonPrimitive(MASK) else x }) } ?: JsonPrimitive(MASK)
            }) else v
        })
        // The notification alert round (history_read marked as notice) is the original text of another app's notification: just like what notices_read read, it doesn't enter the runtime
        // (Record the round, status, and time.) If you don't hide it, check that round in the quest later, and the original notification text will be saved in the exportable record
        Verb.HistoryRead -> noticeOutcomeMasked(content).let { top ->
            (top["turns"] as? JsonArray)?.let { arr ->
                JsonObject(top + ("turns" to JsonArray(arr.map { t -> (t as? JsonObject)?.let(::noticeOutcomeMasked) ?: t })))
            } ?: top
        }
        Verb.HandToUser -> if ("userNote" in content) JsonObject(content + ("userNote" to JsonPrimitive(MASK))) else content
        Verb.PhoneCommand -> if ("output" in content) JsonObject(content + ("output" to JsonPrimitive(MASK))) else content
        else -> content
    }

    private fun noticeOutcomeMasked(o: JsonObject): JsonObject =
        if ((o["notice"] as? JsonPrimitive)?.booleanOrNull == true && "outcome" in o) JsonObject(o + ("outcome" to JsonPrimitive(MASK))) else o

    private fun maskFields(argsJson: String, fields: Set<String>): String {
        val o = try {
            Json.parseToJsonElement(argsJson) as? JsonObject
        } catch (e: SerializationException) {
            null
        } ?: return MASK
        return text(JsonObject(o.mapValues { (k, v) -> if (k in fields) JsonPrimitive(MASK) else v }).toString())
    }

    private val STRING_LITERAL = Regex("""'(?:\\.|[^'\\])*'|"(?:\\.|[^"\\])*"|`(?:\\.|[^`\\])*`""")
    /** The ${...} expression in the template string is not literal; leave the position intact, and encode the characters before and after. */
    private val TEMPLATE_HOLE = Regex("""\$\{[^}]*\}""")
    private val MEMORY_ARGS = setOf("content", "quote", "keywords")

    /** Words like one-time codes. */
    private val CODE_WORD = Regex("""\u9a8c\u8bc1|\u6821\u9a8c\u7801|\u52a8\u6001\u7801|\u52a8\u6001\u5bc6\u7801|\u786e\u8ba4\u7801|\u5b89\u5168\u7801|\u77ed\u4fe1|\u53e3\u4ee4|(?i:\b(?:code|otp|passcode|pin|2fa)\b)""")
    /** 4–8 digits with a single space or hyphen in between. */
    private val CODE_DIGITS = Regex(
        """(?<![\d.\u00a5$\u20ac\u00a3])(?<!\d,)(?<![\u00a5$\u20ac\u00a3] )\d(?:[ \-]?\d){3,7}(?!\d)(?!\.\d)(?!,\d{3}(?!\d))""" +
            // After that, the unit is the quantity, year, and currency, not the code
            """(?!\s*(?:\u5e74|\u5143|\u5757|\u89d2|\u5206\u949f|\u5c0f\u65f6|\u79d2|\u5929|\u6708|\u65e5|\u53f7|\u6b21|\u4e2a|\u4eba|\u4ef6|\u6761|\u7c73|\u516c\u91cc|\u5343\u7c73|\u514b|\u516c\u65a4|\u5343\u514b|\u65a4|\u5428|\u5ea6|\u2103|\u00b0|%|\u2030|[\u00a5$\u20ac\u00a3]|(?i:km|kg|mb|gb|kb|ms|cm|mm|mah|rmb|usd|cny)\b))""",
    )
    /** At most a few words (either side counts) between the code and such words. */
    private const val CODE_WINDOW = 24

    /**
     * The tracking data sent out ([com.wangzan101.ultronpro.core.run.trace.TracePayload]) passes through it: [[text] Besides the recognized Key, the one-time code is also covered—
     * Within [CODE_WINDOW] characters, there are 4–8 digits for words like "verification," "SMS," or "code."
     * The evidence ledger (for verification, kept locally) does not go through it: the captcha is kept as is, and only when the user asks "What is the captcha?" can it be verified.
     */
    fun evidence(s: String): String {
        val t = text(s)
        val words = CODE_WORD.findAll(t).map { it.range }.toList()
        if (words.isEmpty()) return t
        return CODE_DIGITS.replace(t) { m ->
            val near = words.any { w -> m.range.first - w.last in 1..CODE_WINDOW + 1 || w.first - m.range.last in 1..CODE_WINDOW + 1 }
            if (near) MASK else m.value
        }
    }

    fun text(s: String): String {
        var out = s
        for (re in listOf(SK_KEY, GOOGLE_KEY, GOOGLE_AUTH_KEY, GITHUB_TOKEN)) out = re.replace(out, MASK)
        return BEARER.replace(out, "Bearer $MASK")
    }

    // ---------- Web Network Data ----------

    data class Network(val url: String?, val body: String?, val headers: Map<String, String>?)

    /**
     * Web network data (address, response text, header) must be passed through it before leaving the network records: handed over to the model, entered for verification evidence, and entered into the operation records—all in the same copy.
     * Query parameters with names like credentials, JSON/form fields, and header values are recorded as `***` (judged by word: author and keyword do not count);
     * Cover both code and state in OAuth jumpbacks; Additionally, JWTs, long and miscellaneous strings (letters and numbers in both case and case), and [text] recognizable keys are also covered.
     */
    fun network(url: String? = null, body: String? = null, headers: Map<String, String>? = null): Network = Network(
        url = url?.let { values(maskUrl(it), slash = false) },
        body = body?.let { values(maskBody(it), slash = true) },
        headers = headers?.mapValues { (k, v) -> if (secretName(k)) MASK else values(v, slash = true) },
    )

    /**
     * Read scripts and site commands Data read from the page (JSON): same rules as the network response body (credential name fields, JWT, long and miscellaneous strings, Key),
     * It's just a long thread that doesn't cross slashes (results often include URLs, so you can look at each segment of the path separately).
     */
    fun pageData(s: String): String = values(maskBody(s), slash = false)

    private val SECRET_WORDS = setOf(
        "token", "tokens", "secret", "password", "passwd", "pwd", "passcode", "session", "sessionid", "sessid", "sid",
        "auth", "authorization", "csrf", "xsrf", "signature", "sig", "otp", "cookie", "credential", "credentials",
        "apikey", "jwt", "bearer", "pin", "privatekey",
    )
    private val SECRET_COMPOUNDS = setOf("apikey", "accesskey", "secretkey", "privatekey", "clientsecret", "sessionkey", "authkey")
    private val CASE_BOUNDARY = Regex("(?<=[a-z0-9])(?=[A-Z])")
    private val WORD_SPLIT = Regex("[^A-Za-z0-9]+")

    /** Names are broken down by word (hump, underscore, hyphen) and then have words that act like credentials. */
    internal fun secretName(name: String): Boolean {
        val words = name.split(WORD_SPLIT).flatMap { it.split(CASE_BOUNDARY) }.map { it.lowercase() }.filter { it.isNotEmpty() }
        return words.any { it in SECRET_WORDS } || words.joinToString("") in SECRET_COMPOUNDS
    }

    private val OAUTH_MARKERS = setOf("state", "redirect_uri", "client_id", "code_verifier")
    private val OAUTH_RESULTS = setOf("code", "state")

    /** In the query string or fragment, a=b&c=d: the credential name value is obscured; For example, OAuth bounces (with state, etc., and with code or credentials) that also cover the code and state. [bareKey]: A single key is also considered a credential. */
    private fun maskParams(q: String, bareKey: Boolean): String {
        val parts = q.split('&')
        val names = parts.map { it.substringBefore('=').lowercase() }
        val oauth = names.any { it in OAUTH_MARKERS } && (names.contains("code") || names.any { secretName(it) })
        return parts.joinToString("&") { p ->
            val eq = p.indexOf('=')
            if (eq <= 0) return@joinToString p
            val name = p.substring(0, eq)
            val n = name.lowercase()
            val hide = secretName(name) || (bareKey && n == "key") || (oauth && n in OAUTH_RESULTS)
            if (hide) "$name=$MASK" else p
        }
    }

    private fun maskUrl(u: String): String {
        val hash = u.indexOf('#')
        val beforeHash = if (hash >= 0) u.substring(0, hash) else u
        val fragment = if (hash >= 0) u.substring(hash + 1) else null
        val q = beforeHash.indexOf('?')
        val base = if (q >= 0) beforeHash.substring(0, q + 1) + maskParams(beforeHash.substring(q + 1), bareKey = true) else beforeHash
        return if (fragment == null) base else base + "#" + if ('=' in fragment) maskParams(fragment, bareKey = true) else fragment
    }

    private val JSON_PAIR = Regex(""""((?:[^"\\]|\\.){1,100})"(\s*:\s*)("(?:[^"\\]|\\.)*"|-?\d[\d.eE+\-]*|true|false|null)""")
    private val FORM = Regex("""^[^\s{}\[\]"<>]+=[^\s]*$""")

    private fun maskBody(b: String): String {
        if (FORM.matches(b)) return maskParams(b, bareKey = false)
        return JSON_PAIR.replace(b) { m ->
            if (secretName(m.groupValues[1])) "\"${m.groupValues[1]}\"${m.groupValues[2]}\"$MASK\"" else m.value
        }
    }

    private val JWT = Regex("""\beyJ[A-Za-z0-9_\-]{8,}\.[A-Za-z0-9_\-]{8,}\.[A-Za-z0-9_\-]{8,}""")
    private val LONG_WITH_SLASH = Regex("""[A-Za-z0-9_\-+/=]{32,}""")
    private val LONG = Regex("""[A-Za-z0-9_\-+=]{32,}""")

    /** JWT in the value, a long and complex string, a key in a known format. Do not cross slashes in the address (view each segment of the path separately). */
    private fun values(s: String, slash: Boolean): String {
        var out = JWT.replace(s, MASK)
        out = (if (slash) LONG_WITH_SLASH else LONG).replace(out) { m ->
            val v = m.value
            if (v.any(Char::isUpperCase) && v.any(Char::isLowerCase) && v.any(Char::isDigit)) MASK else v
        }
        return text(out)
    }
}
