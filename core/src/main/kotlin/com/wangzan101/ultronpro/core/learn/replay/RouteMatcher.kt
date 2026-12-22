package com.wangzan101.ultronpro.core.learn.replay

import com.wangzan101.ultronpro.core.net.jsonObjectOrNull
import com.wangzan101.ultronpro.core.model.Author
import com.wangzan101.ultronpro.core.learn.knowledge.KnowledgeStore
import com.wangzan101.ultronpro.core.model.ChatModel
import com.wangzan101.ultronpro.core.model.Message
import com.wangzan101.ultronpro.core.model.Part
import com.wangzan101.ultronpro.core.model.Role
import com.wangzan101.ultronpro.core.prompt.Prompts
import com.wangzan101.ultronpro.core.miniapp.PageValues
import com.wangzan101.ultronpro.core.model.decision.DecisionModel
import com.wangzan101.ultronpro.core.model.decision.DecisionPolicy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** The selected route and the slot value in this original conversation (in the order of `{1}`, `{2}`). */
data class RouteChoice(val route: Route, val slots: List<String>)

/**
 * At the beginning of the task, find a route that has been successful in the past: first select candidates based on app and literal similarity, and then use a model call (if there are no candidates, or there is only one without parameters and it is literally the original sentence, it will not be adjusted) to select and extract the slot value.
 * Check the code again: the number of slot values must be correct, and each one must be a paragraph that appears verbatim in the original story. [store] is also used for looping to update route counts.
 */
class RouteMatcher(
    private val model: ChatModel,
    val store: RouteStore,
    private val knowledge: KnowledgeStore?,
    private val decision: DecisionModel? = null,
    private val onDecision: (String) -> Unit = {},
) {

    fun candidates(goal: String, limit: Int = 5): List<Route> {
        val words = PageValues.plain(goal)
        val apps = knowledge?.matchTask(words, Int.MAX_VALUE)?.flatMap { it.packages }?.toSet().orEmpty()
        val g = bigrams(words)
        return store.all().filter { !it.disabled }
            .map { it to jaccard(g, bigrams(SLOT.replace(PageValues.plain(it.template), "\u0000"))) }
            .filter { (r, sim) -> sim >= MIN_SIMILARITY || r.packages.any(apps::contains) }
            .sortedByDescending { it.second }
            .take(limit)
            .map { it.first }
    }

    suspend fun choose(goal: String): RouteChoice? {
        val list = candidates(goal)
        if (list.isEmpty()) return null
        // Slips, check in the original word (values entered on small application pages with tags, see PageValues); the text given to the model is in the original language with tags, and the data is packaged at the exit
        val words = PageValues.plain(goal)
        // Parameters can be identified only by the original words, and the template is the correct route of the original words
        val choices = list.mapNotNull { route -> RouteSlots.extract(route, words)?.let { validated(route, it, words) } }
        // Only one, without parameters, template word for word: no more questions about which model to choose (relaying every step of the check, not for return).
        // The usual question with parameters: the slot may swallow the whole of the extra demand
        choices.singleOrNull()?.takeIf { it.route.slots == 0 }?.let {
            onDecision("single")
            return it
        }
        if (decision != null) {
            // Only the parameters can be given to the decision model by the only route identified in the original language, without which text generation is not required.
            // The ambiguity template, lack of matching, failure or uncertainty of service retains the original model extraction and the original strict validation.
            if (choices.isNotEmpty()) {
                val routesById = choices.mapIndexed { i, c -> "route_$i" to c }.toMap()
                val options = routesById.mapValues { it.value.route.template } +
                    ("skip" to "Do not reuse a route; let the main model plan this request.")
                val picked = try {
                    withTimeoutOrNull(10_000L) {
                        decision.choose(buildJsonObject {
                            put("currentRequest", goal)
                            put("routes", buildJsonObject {
                                routesById.forEach { (id, c) -> put(id, buildJsonObject {
                                    put("template", c.route.template)
                                    // Slots are extracted by original word (input when played back); the one shown to the model is marked from the original language and the page value is packaged into data at the exit
                                    put("boundParameters", JsonArray(c.slots.map { JsonPrimitive(PageValues.excerpt(goal, it)) }))
                                    put("tools", JsonArray(c.route.steps.map { JsonPrimitive(it.tool) }))
                                }) }
                            })
                        }, Prompts.role("route_decision"), options,
                            "Does at least one supplied route fulfill the entire currentRequest without adding an action, dropping a constraint, or changing its meaning?")
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    null
                }
                val confident = picked != null && picked.probability.isFinite() &&
                    picked.probability in DecisionPolicy.MIN_PROBABILITY..1.0
                if (confident && picked?.choice == "skip") {
                    onDecision("skipped")
                    return null
                }
                if (confident && picked != null && picked.choice in routesById &&
                    picked.applicable?.let { it.isFinite() && it in DecisionPolicy.MIN_APPLICABLE..1.0 } == true) {
                    onDecision("selected")
                    return routesById.getValue(picked.choice)
                }
                onDecision("fallback")
            }
        }
        val text = list.withIndex().joinToString("\n", "User: $goal\n\n Template: \n") { (i, r) -> "${i + 1}. ${r.template}" }
        val reply = try {
            withTimeoutOrNull(TIMEOUT_MS) { model.complete(PROMPT, listOf(Message(Role.User, listOf(Part.Text(text)), Author.UltronPro)), emptyList()) } ?: return null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return null
        }
        return parse(reply.parts.filterIsInstance<Part.Text>().joinToString("") { it.text }, list, words)
    }

    companion object {
        const val MIN_SIMILARITY = 0.3
        const val TIMEOUT_MS = 20_000L
        private val SLOT = Regex("\\{\\d+\\}")
        private val SLOT_N = Regex("\\{(\\d+)\\}")

        private fun squash(s: String) = s.filterNot { it.isWhitespace() }

        private fun occurrences(s: String, v: String): Int {
            var n = 0; var i = s.indexOf(v)
            while (i >= 0) { n++; i = s.indexOf(v, i + 1) }
            return n
        }

        val PROMPT: String by lazy { Prompts.role("route_match") }

        internal fun parse(text: String, list: List<Route>, goal: String): RouteChoice? {
            val start = text.indexOf('{'); val end = text.lastIndexOf('}')
            if (start < 0 || end <= start) return null
            val o = Json.jsonObjectOrNull(text.substring(start, end + 1)) ?: return null
            val pick = o["route"]
            if (pick == null || pick is JsonNull) return null
            val idx = (pick as? JsonPrimitive)?.intOrNull ?: return null
            val route = list.getOrNull(idx - 1) ?: return null
            val slots = (o["slots"] as? JsonArray ?: JsonArray(emptyList())).map { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.contentOrNull ?: return null }
            return validated(route, slots, goal)
        }

        internal fun validated(route: Route, slots: List<String>, said: String): RouteChoice? {
            if (slots.size != route.slots) return null
            val goal = PageValues.plain(said)
            // Each slot appears in the original language and the template is filled back to the original language: the boundary of the slot and the fixed text of the template are aligned
            // Zhang San can't get out of Zhang Sanfeng
            if (slots.any { it.isBlank() || occurrences(goal, it) != 1 }) return null
            var unknown = false
            val filled = SLOT_N.replace(PageValues.plain(route.template)) { m -> slots.getOrNull(m.groupValues[1].toInt() - 1) ?: run { unknown = true; "" } }
            if (unknown || squash(filled) != squash(goal)) return null
            return RouteChoice(route, slots)
        }

        /** Character tuple; placeholder (\u0000) before and after cutting off. */
        internal fun bigrams(s: String): Set<String> =
            s.lowercase().filterNot { it.isWhitespace() }.windowed(2).filter { '\u0000' !in it }.toSet()

        internal fun jaccard(a: Set<String>, b: Set<String>): Double =
            if (a.isEmpty() || b.isEmpty()) 0.0 else a.intersect(b).size.toDouble() / a.union(b).size
    }
}
