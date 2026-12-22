package com.wangzan101.ultronpro.core.agent

import com.wangzan101.ultronpro.core.model.TokenEstimate
import com.wangzan101.ultronpro.core.model.Author
import com.wangzan101.ultronpro.core.model.Message
import com.wangzan101.ultronpro.core.model.Part
import com.wangzan101.ultronpro.core.model.Role
import com.wangzan101.ultronpro.core.screen.observation.ObsForm
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import com.wangzan101.ultronpro.core.tool.ToolIndex
import com.wangzan101.ultronpro.core.tool.Verb

/**
 * Cut out outdated content when compressing: the old interface is no longer the status quo. Old large results can be reread by position, leaving them will only expand the context.
 * Only called when [ContextCompressor] is compressed (normally sent messages are sent as they are); only a copy is returned, and the complete history saved by the caller remains unchanged;
 * The id matching for the call and the result, and other messages are kept as they are.
 *
 * Press a cutting line ([Cut]): the round trip after the line is as it is, and the round trip before the line is shortened according to the observation read in the result ([ObsForm], see [BY_FORM]):
 * The interface status (reading interface, interface brought back by actions, and element text for review) will all be changed to [OMITTED]; page content, command output, files, and replies will only be used when the results are large
 * (over [BIG_RESULT_TOKENS] token) Replaces long fields with [OMITTED_READ]; user's words (remember) and references are not defined. No observations are confirmed by action.
 * The shortened result retains the ending (ok, errors and reasons). The most recent full interface before the line is not cut: subsequent actions and differences must be understood through it.
 * The image before the line is changed to a placeholder (the interface is a reversible image of [olderImage], the image file read is [OMITTED_IMAGE]); the user's words are not lost with the photograph.
 *
 * The service provider has a clear upper limit for images ([limitImages]). If it exceeds the limit, the placeholder will be replaced from the earliest assistant image.
 */
object HistoryPruner {
    const val OMITTED = "(screen read earlier, omitted; read it again if needed)"
    const val OMITTED_IMAGE = "(old image omitted)"

    /** Placeholder for earlier interface screen. */
    fun olderImage(imageId: Int) = "(earlier screen image omitted; to see it again use view_past_screens with ids [$imageId])"
    const val OMITTED_READ = "(content read earlier, omitted; read it again with nextOffset, path and so on if needed)"
    /**
     * The result of the tool is "big result" for more than this number of tokens. The result is mostly in English and JSON (about 4 characters a token)
     * Take the number of tokens corresponding to the original 4000-character line, and the English result will be trimmed unchanged; the Chinese result will be calculated based on actual occupancy, and will be calculated earlier than the original.
     */
    const val BIG_RESULT_TOKENS = 1_000

    /** How to shorten various observations before the line. */
    private enum class Shrink { Interface, IfBig, Never }

    /** The format of the observation is shortened: the interface is shorter, the pages, command output, files, responses, facts are shorter only in large cases and the user speaks no less. */
    private val BY_FORM = mapOf(
        ObsForm.Interface to Shrink.Interface,
        ObsForm.Page to Shrink.IfBig, ObsForm.Command to Shrink.IfBig, ObsForm.File to Shrink.IfBig,
        ObsForm.Reply to Shrink.IfBig, ObsForm.Fact to Shrink.IfBig, ObsForm.Image to Shrink.IfBig,
        ObsForm.UserSaid to Shrink.Never,
    )

    /** Reference material for the model to follow: not cut to size. */
    private val REFERENCE_VERBS = setOf(Verb.KnowledgeSearch, Verb.KnowledgeRead, Verb.SkillSearch, Verb.SkillRead, Verb.MemorySearch)
    /** Without observation results: the action of reading the interface is still shortened according to the interface status. */
    private val INTERFACE_VERBS = setOf(Verb.Observe, Verb.ListElements, Verb.Diagnose)
    private const val LONG_TEXT = 300
    /** Full interface reading (the element text in the review results will also be out of date; the review itself does not count as a read). */
    private val FULL_VERBS = setOf(Verb.Observe, Verb.ListElements)
    private const val SCREEN = "screen"
    /** The ending field that must be retained when shortening. */
    private val OUTCOME = setOf("ok", "error", "message", "recoverable", "exitCode")

    /** Trim line: The most recent [window] tool round trip is as it is, and the previous one was shortened. */
    data class Cut(val window: Int) {
        init { require(window >= 1) { "need window >= 1" } }

        /** A total of [rounds] round trips to the time line before the number of times. */
        fun before(rounds: Int): Int = (rounds - window).coerceAtLeast(0)
    }

    /** Still exceeded after compression: only the most recent round trip remains intact. */
    val LAST = Cut(1)

    /** [tools]: Check the actions performed by the called tool name. */
    fun prune(input: List<Message>, tools: ToolIndex, cut: Cut): List<Message> {
        val starts = input.indices.filter { i -> input[i].role == Role.Assistant && input[i].parts.any { it is Part.ToolCall } }
        val k = cut.before(starts.size)
        if (k == 0) return input
        val line = starts[k]
        val names = callVerbs(input, tools)
        val screens = screenResults(input)
        // Recent Full Interface Before Line
        val anchor = (0 until line).lastOrNull { i ->
            input[i].parts.any { it is Part.ToolResult && (names[it.callId] in FULL_VERBS || screens[it.callId] == true) }
        }
        // Users' words (with photos) are not cut
        return input.mapIndexed { i, m -> if (i >= line || i == anchor || m.author == Author.User) m else shrinkMessage(m, names, screens) }
    }

    /**
     * What to do when you are pressed to the maximum and still can’t put it down: starting from the latest, replace the long field of the tool results (no matter what kind) with more than [BIG_RESULT_TOKENS] tokens into [OMITTED_READ],
     * End field is kept until [fits]. Users remain silent.
     */
    fun shrinkOversized(messages: List<Message>, fits: (List<Message>) -> Boolean): List<Message> {
        val out = messages.toMutableList()
        for (i in out.indices.reversed()) {
            if (fits(out)) break
            val m = out[i]
            if (m.author == Author.User || m.parts.none { it is Part.ToolResult && TokenEstimate.of(it.content) > BIG_RESULT_TOKENS }) continue
            out[i] = m.copy(parts = m.parts.map { p ->
                if (p is Part.ToolResult && TokenEstimate.of(p.content) > BIG_RESULT_TOKENS) p.copy(content = shrinkRead(p.content)) else p
            })
        }
        return out
    }

    /** [maxImages]: The maximum number of one request for photo, as the service provider knows; change of location from the earliest assistant image when the time of the request is exceeded, and the user's original language remains the same as the attachment. */
    fun limitImages(messages: List<Message>, maxImages: Int): List<Message> {
        require(maxImages >= 0)
        var excess = messages.sumOf { m -> m.parts.count { it is Part.Image } } - maxImages
        if (excess <= 0) return messages
        return messages.map { m ->
            if (m.author == Author.User || excess <= 0) m else {
                val parts = m.parts.map { p ->
                    if (p is Part.Image && excess > 0) {
                        excess--
                        Part.Text(p.screenshotId?.let(::olderImage) ?: OMITTED_IMAGE)
                    } else p
                }
                if (parts == m.parts) m else m.copy(parts = parts)
            }
        }
    }

    private fun shrinkMessage(m: Message, names: Map<String, Verb?>, screens: Map<String, Boolean>): Message {
        val parts = m.parts.map { p ->
            when (p) {
                is Part.Image -> Part.Text(p.screenshotId?.let(::olderImage) ?: OMITTED_IMAGE)
                is Part.ToolResult -> shrinkResult(p, names[p.callId], screens)
                else -> p
            }
        }
        return if (parts == m.parts) m else m.copy(parts = parts)
    }

    private fun shrinkResult(p: Part.ToolResult, verb: Verb?, screens: Map<String, Boolean>): Part.ToolResult {
        val ways = p.reads.mapNotNull { BY_FORM[it.form] }.toSet()
        val content = when {
            Shrink.Never in ways || verb in REFERENCE_VERBS -> p.content
            p.callId in screens -> shrinkScreen(p.content)
            Shrink.Interface in ways || verb in INTERFACE_VERBS -> shrinkInterface(p.content)
            verb == Verb.ViewPastScreens -> shrinkRecall(p.content)
            TokenEstimate.of(p.content) > BIG_RESULT_TOKENS -> shrinkRead(p.content)
            else -> p.content
        }
        return if (content == p.content) p else p.copy(content = content)
    }

    /** Replace long fields (long strings, large arrays/objects) with [OMITTED_READ], and keep the ending fields; replace the entire paragraph that is not JSON. */
    private fun shrinkRead(content: String): String {
        val obj = parse(content) ?: return OMITTED_READ
        return JsonObject(obj.mapValues { (k, v) ->
            val long = if (v is JsonPrimitive) v.isString && v.content.length > LONG_TEXT else v.toString().length > LONG_TEXT
            if (long && k !in OUTCOME) JsonPrimitive(OMITTED_READ) else v
        }).toString()
    }

    private fun callVerbs(messages: List<Message>, tools: ToolIndex): Map<String, Verb?> {
        val verbs = HashMap<String, Verb?>()
        messages.forEach { m -> m.parts.filterIsInstance<Part.ToolCall>().forEach { verbs[it.id] = tools.verb(it.name) } }
        return verbs
    }

    /** Tool results with screen object: callId → screen is full. */
    private fun screenResults(messages: List<Message>): Map<String, Boolean> {
        val out = HashMap<String, Boolean>()
        messages.forEach { m ->
            m.parts.filterIsInstance<Part.ToolResult>().filter { "\"$SCREEN\":{" in it.content }.forEach { r ->
                (parse(r.content)?.get(SCREEN) as? JsonObject)?.let { out[r.callId] = it["full"] == JsonPrimitive(true) }
            }
        }
        return out
    }

    private fun shrinkRecall(content: String): String {
        val obj = parse(content) ?: return content
        val shots = obj["screenshots"] as? JsonArray ?: return content
        val small = JsonArray(shots.map { e ->
            val o = e as? JsonObject
            if (o == null || "elementsText" !in o) e else JsonObject(o + ("elementsText" to JsonPrimitive(OMITTED)))
        })
        return JsonObject(obj + ("screenshots" to small)).toString()
    }

    private fun shrinkScreen(content: String): String {
        val obj = parse(content) ?: return content
        return JsonObject(obj + (SCREEN to JsonPrimitive(OMITTED))).toString()
    }

    private fun parse(content: String): JsonObject? = try {
        Json.parseToJsonElement(content) as? JsonObject
    } catch (e: SerializationException) {
        null
    }

    /** Interface status: element table, window tree and long fields are replaced with [OMITTED], and the ending field is retained. */
    private fun shrinkInterface(content: String): String {
        val obj = parse(content) ?: return content
        val small = obj.mapValues { (k, v) ->
            val long = if (v is JsonPrimitive) v.isString && v.content.length > LONG_TEXT else v.toString().length > LONG_TEXT
            if (k == "elements" || k == ScreenElementTable.KEY || k == "tree" || (long && k !in OUTCOME)) JsonPrimitive(OMITTED) else v
        }
        return JsonObject(small).toString()
    }
}
