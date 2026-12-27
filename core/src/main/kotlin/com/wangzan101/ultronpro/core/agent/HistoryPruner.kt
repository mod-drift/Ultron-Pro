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
 * Trim outdated content during compression: The old interface is no longer the current state; old big results can be reread by position, and keeping them only expands the context.
 * Only during the one call compressed with [[ContextCompressor] (resend messages as usual); Only copies are returned, and the caller's full history remains unchanged;
 * ID pairing of the call and result, and other messages remain as is.
 *
 * Cut by a line ([[Cut]): The loop after the line is as is, and the observation before the line is shortened according to what the observation is read in the result ([[ObsForm], see [[BY_FORM]):
 * Interface states (reading interface, actions bringing back the interface, reviewing element text) are all changed to [OMITTED]; Page content, command output, files, and replies are only very large in the results
 * (If there are more than [BIG_RESULT_TOKENS] tokens), replace the long field with [OMITTED_READ]; Users' (memories) and references are not omitted. Identify the results without observation by the action.
 * The shortened result retains the ending (OK, error, and reason). The most recent full interface before the line is not cropped: the subsequent actions and differences depend on it to understand them.
 * The image before the line is replaced with placeholder (the interface screen is viewable [olderImage], and the image file read is [OMITTED_IMAGE]); User comments and photos are not cropped.
 *
 * Service providers have clear image limits ([limitImages]); only after exceeding this can the earliest assistant image start replacing the placeholder.
 */
object HistoryPruner {
    const val OMITTED = "(screen read earlier, omitted; read it again if needed)"
    const val OMITTED_IMAGE = "(old image omitted)"

    /** Earlier interface screen occupying positions. */
    fun olderImage(imageId: Int) = "(earlier screen image omitted; to see it again use view_past_screens with ids [$imageId])"
    const val OMITTED_READ = "(content read earlier, omitted; read it again with nextOffset, path and so on if needed)"
    /**
     * Tools with more than that many tokens are considered "big results." Most tool results are in English and JSON (about 4 characters per token),
     * Take the number of tokens corresponding to the original 4000-character line; the English result does not change; Chinese results are calculated based on actual occupancy, and earlier is considered larger than before.
     */
    const val BIG_RESULT_TOKENS = 1_000

    /** Before the line, observe how to shorten it. */
    private enum class Shrink { Interface, IfBig, Never }

    /** Shortening method based on observed shape: all interface states are shortened; pages, command output, files, reply, and facts are only shortened when large, not when the user says so. */
    private val BY_FORM = mapOf(
        ObsForm.Interface to Shrink.Interface,
        ObsForm.Page to Shrink.IfBig, ObsForm.Command to Shrink.IfBig, ObsForm.File to Shrink.IfBig,
        ObsForm.Reply to Shrink.IfBig, ObsForm.Fact to Shrink.IfBig, ObsForm.Image to Shrink.IfBig,
        ObsForm.UserSaid to Shrink.Never,
    )

    /** Reference for modeling to follow: do not crop according to size. */
    private val REFERENCE_VERBS = setOf(Verb.KnowledgeSearch, Verb.KnowledgeRead, Verb.SkillSearch, Verb.SkillRead, Verb.MemorySearch)
    /** Without observation, the action of reading the interface still shortens according to the interface state. */
    private val INTERFACE_VERBS = setOf(Verb.Observe, Verb.ListElements, Verb.Diagnose)
    private const val LONG_TEXT = 300
    /** Full interface reading (the element text in the results will also become outdated; Reviewing itself does not count as a single read). */
    private val FULL_VERBS = setOf(Verb.Observe, Verb.ListElements)
    private const val SCREEN = "screen"
    /** The ending field that must be kept when shortened. */
    private val OUTCOME = setOf("ok", "error", "message", "recoverable", "exitCode")

    /** Crop Line: The most recent [window] tool has been moved back and forth to the original state, and the previous shortened one. */
    data class Cut(val window: Int) {
        init { require(window >= 1) { "need window >= 1" } }

        /** A total of [rounds] round-trip timelines were previously several times. */
        fun before(rounds: Int): Int = (rounds - window).coerceAtLeast(0)
    }

    /** Compressed still over: only the most recent round trip is kept as is. */
    val LAST = Cut(1)

    /** [tools]: Search the action performed by the name of the invoked tool. */
    fun prune(input: List<Message>, tools: ToolIndex, cut: Cut): List<Message> {
        val starts = input.indices.filter { i -> input[i].role == Role.Assistant && input[i].parts.any { it is Part.ToolCall } }
        val k = cut.before(starts.size)
        if (k == 0) return input
        val line = starts[k]
        val names = callVerbs(input, tools)
        val screens = screenResults(input)
        // The most recent full interface before the line
        val anchor = (0 until line).lastOrNull { i ->
            input[i].parts.any { it is Part.ToolResult && (names[it.callId] in FULL_VERBS || screens[it.callId] == true) }
        }
        // User comments (including photos) are not cropped
        return input.mapIndexed { i, m -> if (i >= line || i == anchor || m.author == Author.User) m else shrinkMessage(m, names, screens) }
    }

    /**
     * A catch-up when you can't fit it even after pressing it to the heaviest level: starting from the latest, replace the long field of the tool result (regardless of the type) for more than [BIG_RESULT_TOKENS] tokens with [OMITTED_READ],
     * The ending field remains until [fits]. The user's words remain unchanged.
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

    /** [maxImages]: The maximum number of images per request confirmed by the service provider; When exceeded, the seat is changed from the earliest assistant screen, keeping the user's original voice and attachments unchanged. */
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

    /** Long fields (long strings, large arrays/objects) are replaced with [OMITTED_READ], and the ending field is kept; Replace entire segments that are not JSON. */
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

    /** Tool with screen object result: callId → screen is not full. */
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

    /** Interface status: Element list, window tree, and long fields are replaced with [OMITTED], while the ending field is retained. */
    private fun shrinkInterface(content: String): String {
        val obj = parse(content) ?: return content
        val small = obj.mapValues { (k, v) ->
            val long = if (v is JsonPrimitive) v.isString && v.content.length > LONG_TEXT else v.toString().length > LONG_TEXT
            if (k == "elements" || k == ScreenElementTable.KEY || k == "tree" || (long && k !in OUTCOME)) JsonPrimitive(OMITTED) else v
        }
        return JsonObject(small).toString()
    }
}
