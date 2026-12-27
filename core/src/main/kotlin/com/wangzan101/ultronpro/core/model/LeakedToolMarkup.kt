package com.wangzan101.ultronpro.core.model

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * Some models directly emit tool call tags that should go through the `tool_calls` channel into the main text:
 * DSML for DeepSeek V3.2 / V4 (`<｜DSML｜invoke name="…">…`]), as well as Qwen-like `<tool_call>{…}</tool_call>`.
 * Given to the interface as is, it will be filled with `<｜｜DSML｜｜ calls>` garbled text and will be recorded as the main text in history.
 *
 * Here are two things: first restore it, then peel it off:
 * 1. Restore what can be converted into a tool call (convert parameters to strings or JSON values with the `string` flag), then let the tool engine execute as usual;
 * 2. For DSML that cannot be restored, only the marker is removed, leaving the body text outside the marker; The unrestoreable `<tool_call>` blocks are left as they are,
 *    Returned once by AgentLoop's LeakedToolCall check, it is not considered a response and handed over.
 *
 * Only action is made when a mark really appears in the main text; normally, answer without changing a single character (see [repair] changed judgment).
 * The `<tool_call>` block written in pairs and legally calling JSON inside is treated as a call, which is a deliberate trade-off:
 * Displaying garbled text to users comes at a higher cost; When a non-existent tool is called, the tool engine reports errors as usual.
 */
object LeakedToolMarkup {
    data class Invocation(val name: String, val argsJson: String)

    /** [text] is the body text left after removing the marks; [calls] is a tool call restored from the markup (possibly empty). */
    data class Scan(val text: String, val calls: List<Invocation>)

    /** There are two ways to write vertical lines: full-width `｜` and half-width [`|`; when leaking, they may be written as one or two lines. */
    private const val B = "[｜|]"

    private fun bars(prefix: String) = prefix + B + "{1,2}\\s*DSML\\s*" + B + "{1,2}"

    private val INVOKE = Regex(
        bars("<") + "\\s*invoke\\s+name\\s*=\\s*\"([^\"]*)\"\\s*>(.*?)</" + B + "{1,2}\\s*DSML\\s*" + B + "{1,2}\\s*invoke\\s*>",
        RegexOption.DOT_MATCHES_ALL,
    )
    private val PARAM = Regex(
        bars("<") + "\\s*parameter\\s+name\\s*=\\s*\"([^\"]*)\"(?:\\s+string\\s*=\\s*\"(true|false)\")?\\s*>(.*?)</" +
            B + "{1,2}\\s*DSML\\s*" + B + "{1,2}\\s*parameter\\s*>",
        RegexOption.DOT_MATCHES_ALL,
    )

    /** All remaining pair/isolated markers (outer layers `calls`, `function_calls`, etc.) should be removed. */
    private val TAG = Regex("</?" + B + "{1,2}\\s*DSML\\s*" + B + "{1,2}[^>]*>")

    /** Qwen type: `<tool_call>{"name":…,"arguments":…}</tool_call>`. */
    private val TOOL_CALL_BLOCK = Regex(
        "<tool_call>\\s*(.*?)\\s*</tool_call>",
        RegexOption.DOT_MATCHES_ALL,
    )
    private val PIPE_TOOL_CALL_BLOCK = Regex(
        "<" + B + "{1,2}tool_call" + B + "{1,2}\\s*>(.*?)</" + B + "{1,2}tool_call" + B + "{1,2}\\s*>",
        RegexOption.DOT_MATCHES_ALL,
    )

    private val json = Json { ignoreUnknownKeys = true }

    /**
     * Common in flow formulas: markers just started (`<｜`, [`<｜｜DSML`, [`<｜｜DSML｜｜ invoke name="pho`).
     * Only the half-marker starting with the vertical line followed by the first few letters in the DSML is recognized and does not match normal text ('a<b This section discusses DSML' does not count).
     */
    private val PARTIAL_TAIL = Regex("^/?" + B + "{1,2}\\s*(?:D(?:S(?:M(?:L.*)?)?)?)?$", RegexOption.DOT_MATCHES_ALL)

    /** For streaming preview: for each frame, remove the marks already received, so users don't see the garbled text flashing by. */
    fun stripMarkup(text: String): String = scan(text).text

    /** Scan a section of the main text: strip the tag and undo the call. Returns as is without a mark, calling empty. */
    fun scan(text: String): Scan {
        if (text.isEmpty()) return Scan(text, emptyList())
        var rest = text
        val calls = mutableListOf<Invocation>()

        // 1. DSML: First, press invoke to extract the entire block, then select parameters by parameter
        if (rest.contains("DSML", ignoreCase = true)) {
            for (m in INVOKE.findAll(rest)) {
                val name = m.groupValues[1].trim()
                if (name.isEmpty()) continue
                calls += Invocation(name, paramsJson(m.groupValues[2]))
            }
            if (calls.isNotEmpty()) rest = rest.replace(INVOKE, " ")
            rest = TAG.replace(rest, " ")
        }

        // 2. <tool_call>{…}</tool_call>(Inside is JSON, which could be an object or a group)
        rest = extractJsonBlocks(rest, TOOL_CALL_BLOCK, calls)
        rest = extractJsonBlocks(rest, PIPE_TOOL_CALL_BLOCK, calls)

        // Stream preview: half of the marker not fully collected at the end (<||DSML|, <|...) And don't show it out
        val lt = rest.lastIndexOf('<')
        if (lt >= 0) {
            val tail = rest.substring(lt + 1)
            if (!tail.contains('>') && PARTIAL_TAIL.matches(tail)) {
                rest = rest.substring(0, lt)
            }
        }
        if (calls.isEmpty() && rest == text) return Scan(text, emptyList())
        // Clean up the blank lines left after removing the marks; Line breaks within the main text remain unchanged
        rest = rest.lines().joinToString("\n") { it.trimEnd() }.replace(Regex("\n{3,}"), "\n\n").trim()
        return Scan(rest, calls)
    }

    /** Clean out the main text of a reply; Add [Part.ToolCall] when undoing calls, and mark as ToolUse at end. */
    fun repair(reply: ModelReply): ModelReply {
        if (reply.parts.none { it is Part.Text || it is Part.Thinking }) return reply
        val out = mutableListOf<Part>()
        val calls = mutableListOf<Part.ToolCall>()
        var changed = false
        for (p in reply.parts) {
            if (p is Part.Thinking) {
                // Any marks that slip out in the thinking should be removed and not treated as calls: calls can only be recognized from the main text
                val cleaned = stripMarkup(p.text)
                if (cleaned != p.text) changed = true
                if (cleaned.isNotEmpty()) out += Part.Thinking(cleaned)
                continue
            }
            if (p !is Part.Text) {
                out += p
                continue
            }
            val scan = scan(p.text)
            if (scan.text != p.text || scan.calls.isNotEmpty()) changed = true
            if (scan.text.isNotEmpty()) out += Part.Text(scan.text)
            scan.calls.forEach { c -> calls += Part.ToolCall(callId(c, calls.size), c.name, c.argsJson) }
        }
        if (!changed) return reply
        out += calls
        return ModelReply(out, if (calls.isEmpty()) reply.stopReason else StopReason.ToolUse, reply.usage)
    }

    /** Parameter block → tool parameter JSON. `string="false"` is accepted as a JSON value; the rest are as strings. */
    private fun paramsJson(block: String): String {
        if (PARAM.find(block) == null) return "{}"
        return buildJsonObject {
            for (m in PARAM.findAll(block)) {
                val name = m.groupValues[1].trim()
                if (name.isEmpty()) continue
                val raw = m.groupValues[3]
                val isString = m.groupValues[2] != "false"
                put(name, if (isString) JsonPrimitive(raw) else jsonValue(raw))
            }
        }.toString()
    }

    private fun jsonValue(raw: String) = try {
        json.parseToJsonElement(raw)
    } catch (e: Exception) {
        JsonPrimitive(raw)
    }

    /** Name + parameter is used as a stable call number (within the same message, further distinguished by serial number), without citing random numbers, making it easier to test individually. */
    private fun callId(c: Invocation, index: Int): String =
        "leaked_" + Integer.toHexString((c.name + "\u0000" + c.argsJson).hashCode()) + "_" + index

    private fun extractJsonBlocks(text: String, block: Regex, calls: MutableList<Invocation>): String {
        // Only peel the chunks that can be restored; Leave the unrestored version intact, and hand it over to AgentLoop's leakedToolCall check to revert and redo it.
        // Otherwise, after peeling it off, only the first sentence "Let me check" remains, which would be handed over as the final answer
        return block.replace(text) { m ->
            val found = invocationsOf(m.groupValues[1])
            if (found.isEmpty()) m.value else " ".also { calls += found }
        }
    }

    private fun invocationsOf(body: String): List<Invocation> {
        val element = try {
            json.parseToJsonElement(body)
        } catch (e: Exception) {
            return emptyList()
        }
        val items = when (element) {
            is JsonArray -> element.toList()
            is JsonObject -> listOf(element)
            else -> return emptyList()
        }
        return items.mapNotNull { item ->
            val obj = item as? JsonObject ?: return@mapNotNull null
            val name = (obj["name"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
            if (name.isEmpty()) return@mapNotNull null
            val args = obj["arguments"] ?: obj["parameters"]
            Invocation(name, when (args) {
                null -> "{}"
                is JsonPrimitive -> (args as JsonPrimitive).contentOrNull ?: "{}"
                else -> args.toString()
            })
        }
    }
}
