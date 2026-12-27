package com.wangzan101.ultronpro.core.learn.replay

import com.wangzan101.ultronpro.core.screen.uistate.ScreenSnapshot
import com.wangzan101.ultronpro.core.screen.uistate.UiElement
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import com.wangzan101.ultronpro.core.tool.LegacyNames
import com.wangzan101.ultronpro.core.tool.ToolIndex
import com.wangzan101.ultronpro.core.tool.Verb

/**
 * Method for recognizing elements in the route: Numbering is only valid for one screen read, replaced with character, name, resource ID, location (0–999), and serial number from the same category.
 * [name] Empty means not recognizing by name; Forms like `{1}` indicate that the name is taken from the original slot of this episode.
 * [uniqueAtRecord]: When recording, you can find only one of these features on that screen.
 */
@Serializable
data class Selector(
    val role: String,
    val name: String,
    val resourceId: String?,
    val bounds: List<Int>,
    val ordinal: Int,
    val uniqueAtRecord: Boolean = false,
)

/** Anchor point on one screen: front-end package name + up to [RouteAnchors.MAX] stable text. */
@Serializable
data class Anchors(val packageName: String?, val texts: List<String>)

/** [argsJson] The numbering has been removed, and the slot in the input text is written as `{1}`. */
@Serializable
data class RouteStep(val tool: String, val argsJson: String, val target: Selector?, val before: Anchors, val after: Anchors)

/** A method that has been accomplished. [template] is the sentence after replacing the slot value in the original sentence with `{n}`. */
@Serializable
data class Route(
    val id: String,
    val template: String,
    val slots: Int,
    val packages: List<String>,
    val appVersions: Map<String, String>,
    val steps: List<RouteStep>,
    val successes: Int = 0,
    val consecutiveMisses: Int = 0,
    val missStep: Int? = null,
    /** The number of times the same step was repeatedly failed to perform or judged ([[ReplayOutcome.Diverged.blocked]) due to environmental reasons, and that step; Too many routes are also disabled (routes stuck for a long time are no longer a wasted trip). */
    val consecutiveBlocked: Int = 0,
    val blockedStep: Int? = null,
    val disabled: Boolean = false,
    val lastUsedMs: Long,
    /** Name for others: When importing, take the title from the share (if saving a copy, add a number); If you haven't learned it yourself, the interface will display the original template characters. No fingerprints are taken. */
    val title: String? = null,
)

/** Route size limits: steps and the number of bytes of the plate. */
const val MAX_ROUTE_STEPS = 60
const val MAX_ROUTE_BYTES = 64 * 1024

/**
 * Route memorized before removal: replace the old tool name in the step with the one that can now be recorded as the route (verbs found on several screens, choose the set that can be played back).
 * The current name remains unchanged; Keep the unrecognizable ones, and stop during replay by pressing "Not a replayable action."
 */
fun Route.withCurrentToolNames(legacy: LegacyNames, tools: ToolIndex): Route {
    if (steps.all { tools[it.tool] != null }) return this
    return copy(steps = steps.map { st ->
        if (tools[st.tool] != null) st else legacy.resolve(st.tool) { tools[it]?.routable == true }?.let { st.copy(tool = it) } ?: st
    })
}

object RouteCodec {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    fun encode(r: Route): String = json.encodeToString(Route.serializer(), r)
    fun decode(s: String): Route = json.decodeFromString(Route.serializer(), s)
}

/** Retrieve selectors and anchor points from the screen reader. */
object RouteAnchors {
    const val MAX = 3
    private const val MAX_LEN = 12
    /** Numbers, times, amounts, and so on can change every time, so anchoring points are improper. */
    private val VOLATILE = Regex("[0-9\uff10-\uff19\u00a5\uffe5$\u20ac\u00a3%]")
    private val LIST_ROLES = setOf("list", "grid", "recycler", "scroll")

    fun stable(text: String): Boolean {
        val t = text.trim()
        return t.length in 1..MAX_LEN && !VOLATILE.containsMatchIn(t)
    }

    private fun container(e: UiElement) = e.scrollable || e.role.lowercase() in LIST_ROLES

    private fun inside(e: UiElement, c: UiElement) = e !== c && e.bounds.size == 4 && c.bounds.size == 4 &&
        e.bounds[0] >= c.bounds[0] && e.bounds[1] >= c.bounds[1] && e.bounds[2] <= c.bounds[2] && e.bounds[3] <= c.bounds[3]

    /**
     * Text that can be used as anchor points should be removed in the order displayed on the screen, with resource IDs placed first. Entries in the list and scrollable areas are content (contacts, messages, products),
     * If the text in the input box is written by the user, it doesn't count—only the fixed frame of the page (title bar, labels, buttons) is taken.
     */
    fun texts(s: ScreenSnapshot): List<String> {
        val boxes = s.elements.filter(::container)
        return s.elements
            .filter { e -> !e.editable && !container(e) && boxes.none { inside(e, it) } && stable(e.name) }
            .sortedBy { it.resourceId == null }
            .map { it.name.trim() }.distinct()
    }

    fun before(s: ScreenSnapshot?, target: UiElement?): Anchors {
        if (s == null) return Anchors(null, emptyList())
        val self = target?.name?.trim()
        return Anchors(s.packageName, texts(s).filter { it != self }.take(MAX))
    }

    /** Text that appears after the action (not present on the screen before the action). */
    fun after(before: ScreenSnapshot?, after: ScreenSnapshot): Anchors {
        val old = before?.let(::texts)?.toSet().orEmpty()
        return Anchors(after.packageName, texts(after).filter { it !in old }.take(MAX))
    }

    /**
     * Name in the selector: Input box only leaves a prompt (if not empty), that is the interface, not the user's handwriting;
     * The names of other elements must be as stable as anchors (short, no numbers); otherwise, no names are retained, only by roles, resource IDs, and serial numbers.
     */
    fun storedName(e: UiElement): String = when {
        e.editable -> if (e.hint && stable(e.name)) e.name.trim() else ""
        stable(e.name) -> e.name.trim()
        else -> ""
    }

    fun selector(s: ScreenSnapshot, e: UiElement): Selector {
        val name = storedName(e)
        // Identify by saved features: if the name is not saved, just compare the character and resource ID
        fun same(x: UiElement) = x.role == e.role && x.resourceId == e.resourceId && (name.isEmpty() || x.name.trim() == e.name.trim())
        val ordinal = s.elements.takeWhile { it !== e }.count(::same)
        return Selector(e.role, name, e.resourceId, e.bounds, ordinal, uniqueAtRecord = s.elements.count(::same) == 1)
    }

    /** The smallest element containing the point (0–999); Similarly, take the first time every hour. */
    fun elementAt(s: ScreenSnapshot, x: Int, y: Int): UiElement? = s.elements
        .filter { it.bounds.size == 4 && x in it.bounds[0]..it.bounds[2] && y in it.bounds[1]..it.bounds[3] }
        .minWithOrNull(compareBy<UiElement> { (it.bounds[2] - it.bounds[0]).toLong() * (it.bounds[3] - it.bounds[1]) }.thenBy { !it.clickable })
}

/** Effective write operation: OK and the interface changes, or input readback is consistent; Launch the app and open the link as soon as success (port has waited until the target is in the foreground). */
fun effectiveWrite(verb: Verb?, result: JsonObject): Boolean {
    if (result["ok"] != JsonPrimitive(true)) return false
    return result["changed"] == JsonPrimitive(true) || result["verification"] == JsonPrimitive("match") ||
        (verb in OPENS && result["changed"] != JsonPrimitive(false))
}

/** Open the app, open the link: success means reaching the target. */
internal val OPENS = setOf(Verb.LaunchApp, Verb.OpenLink)
