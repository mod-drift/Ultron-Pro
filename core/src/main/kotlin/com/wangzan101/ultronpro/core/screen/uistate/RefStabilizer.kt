package com.wangzan101.ultronpro.core.screen.uistate

import kotlin.math.hypot
import kotlin.math.min

/**
 * A screen shown to the model: [elements] The ref has been replaced by the model number, and [snapshotId] is the prefix plus number ("p1", "w2"...) of this screen;
 * [port] is a snapshot of the port as is, and [toPort] is the model number → port number.
 */
data class ModelSnapshot(
    val snapshotId: String,
    val port: ScreenSnapshot,
    val elements: List<UiElement>,
    val toPort: Map<String, String>,
) {
    /** Replaced with a model numbered snapshot; It is used for irreversibility determination and coordinate conversion. */
    val screen: ScreenSnapshot by lazy {
        val refs = toPort.entries.associate { (model, original) -> original to model }
        port.copy(
            snapshotId = snapshotId,
            elements = elements,
            windows = port.windows.map { window -> window.copy(nodes = window.nodes.map { it.withRefs(refs) }) },
        )
    }
}

/** Reasons why the number cannot be parsed; [[wire] Write the `cause` to the tool result. */
enum class StaleCause(val wire: String) {
    /** The snapshotId wasn't sent by this screen, or it's too old to remember. */
    SnapshotUnknown("snapshot_unknown"),
    /** The number only appears after the screen is given: the new number is paired with the old snapshotId. */
    RefNotInSnapshot("ref_not_in_snapshot"),
    /** If the number is not on the latest screen: the element is missing or the number is incorrectly written. */
    RefRetired("ref_retired"),
    /** The numbers remain, but the elements have shifted farther from the screen seen from the model. */
    ElementMoved("element_moved"),
}

sealed interface Resolved {
    /** [relocated]: The model gives the snapshotId of the old screen, and the number in the latest screen still refers to the same element. */
    data class Current(val portRef: String, val portSnapshotId: String, val relocated: Boolean) : Resolved
    data class Stale(val cause: StaleCause) : Resolved
}

/** Retain the maximum center displacement allowed by the old numbering: the ratio of the screen short edge (consistent with the upper limit for port recovery). */
const val STABLE_REF_MAX_SHIFT = RELOCATE_MAX_SHIFT

/** The old snapshotId can be translated from at most several screens ago; Earlier cases are treated as expired. */
private const val KEEP_CENTERS = 20

/**
 * Number of stable elements on cross-read screens. Port numbers are only valid during a single screen read; Here, the elements in adjacent screens that remain unchanged keep the same model number,
 * During the action, the port number is translated back to the original port, and the port remains responsible for checking and recovering expired data.
 *
 * The condition for retaining the old number is not as good as port recovery ([relocate]) width: the key (role + name + resource ID) is unique in both the old and new screens,
 * The frontend app hasn't changed, the previous named element (context) in the traversal order is the same, or the entire page hasn't moved and it's still in place,
 * Center displacement does not exceed the short side [STABLE_REF_MAX_SHIFT]; Elements in the list (placed in scrollable containers) must not scroll or move.
 * Repeated elements with the same name in the list (a row of "Follow") always receive a new number: after scrolling, the same position is already on another row.
 * Elements without names or resource IDs can't be recognized as the same and take new numbers. Numbered tasks increase monotonically, and retired tasks are no longer reused.
 *
 * snapshotId is [prefix] plus a serial number: each screen has a prefix, so you can tell which screen it belongs to by the number.
 */
class RefStabilizer(private val prefix: String = "s") {
    private var nextRef = 1
    private var count = 0
    var latest: ModelSnapshot? = null
        private set
    /** On the latest screen, at which screen does each number first appear? Once a number disappears from a screen, it will no longer appear, so it continues to exist in [born, latest screen]. */
    private var born = mapOf<String, Int>()
    /** The center of each model number in the recent [KEEP_CENTERS] screen; Old snapshotId limits cumulative offset during translation. */
    private val centers = LinkedHashMap<Int, Map<String, Pair<Int, Int>>>()

    fun next(port: ScreenSnapshot): ModelSnapshot {
        val n = ++count
        val prev = latest?.takeIf { it.port.packageName == port.packageName }
        val shortSide = min(port.width, port.height)
        val before = prev?.let { locators(it.screen) }.orEmpty()
        val after = locators(port)
        val still by lazy { stationary(before, after, shortSide * SAME_SPOT_SHIFT) }
        val prevByKey = prev?.elements?.withIndex()?.groupBy { key(it.value) }.orEmpty()
        val newCount = port.elements.groupingBy(::key).eachCount()
        val toPort = LinkedHashMap<String, String>()
        val bornNow = HashMap<String, Int>()
        val elements = port.elements.mapIndexed { i, e ->
            val k = key(e)
            val old = prevByKey[k]?.singleOrNull()?.takeIf { (j, _) ->
                identifiable(e) && newCount[k] == 1 && relocate(before[j], before, after, shortSide) == Relocation.Found(i) &&
                    // List items are reused: only the page hasn't rolled and is still in place for it to be considered the same
                    (!(before[j].inList || after[i].inList) || (still && shift(before[j], after[i]) <= shortSide * SAME_SPOT_SHIFT))
            }?.value
            val ref = old?.ref ?: "@e${nextRef++}"
            bornNow[ref] = born[ref] ?: n
            toPort[ref] = e.ref
            e.copy(ref = ref)
        }
        born = bornNow
        centers[n] = elements.associate { it.ref to (it.centerX to it.centerY) }
        while (centers.size > KEEP_CENTERS) centers.remove(centers.keys.first())
        return ModelSnapshot("$prefix$n", port, elements, toPort).also { latest = it }
    }

    fun resolve(ref: String, snapshotId: String): Resolved {
        val cur = latest ?: return Resolved.Stale(StaleCause.SnapshotUnknown)
        val n = snapshotId.removePrefix(prefix).takeIf { snapshotId.startsWith(prefix) }?.toIntOrNull()
            ?: return Resolved.Stale(StaleCause.SnapshotUnknown)
        if (n < 1 || n > count) return Resolved.Stale(StaleCause.SnapshotUnknown)
        // The screen is too old, not even showing which serial numbers were at the time: report snapshot_unknown first, don't mistakenly report unknown/retired numbers as ref_retired.
        if (n != count && n !in centers) return Resolved.Stale(StaleCause.SnapshotUnknown)
        // The numbers really match those on that screen, and the mismatched models are not overlooked
        val from = born[ref] ?: return Resolved.Stale(StaleCause.RefRetired)
        if (from > n) return Resolved.Stale(StaleCause.RefNotInSnapshot)
        val portRef = cur.toPort[ref] ?: return Resolved.Stale(StaleCause.RefRetired)
        if (n != count) {
            // The distance between each screen is not shifted, and the cumulative distance may have shifted away: counting from the screen the model sees
            val then = centers[n]?.get(ref) ?: return Resolved.Stale(StaleCause.SnapshotUnknown)
            val now = centers[count]?.get(ref) ?: return Resolved.Stale(StaleCause.SnapshotUnknown)
            val limit = min(cur.port.width, cur.port.height) * STABLE_REF_MAX_SHIFT
            if (hypot((then.first - now.first).toDouble(), (then.second - now.second).toDouble()) > limit) return Resolved.Stale(StaleCause.ElementMoved)
        }
        return Resolved.Current(portRef, cur.port.snapshotId, relocated = n != count)
    }

    private fun identifiable(e: UiElement) = e.name.isNotBlank() || !e.resourceId.isNullOrBlank()

    private fun key(e: UiElement) = e.role + "\u0000" + e.name + "\u0000" + (e.resourceId ?: "")

    private fun shift(a: ElementLocator, b: ElementLocator) =
        hypot((a.centerX - b.centerX).toDouble(), (a.centerY - b.centerY).toDouble())

    /**
     * The same characteristics as port read: context is the first named element in the traversal order;
     * Areas with centers within other scrollable element ranges are counted in the list (there is no parent-child relationship in port snapshots, inferred by range).
     */
    private fun locators(s: ScreenSnapshot): List<ElementLocator> {
        val panes = s.elements.filter { it.scrollable && it.bounds.size == 4 }
        var last: String? = null
        return s.elements.map { e ->
            val x = normalize(e.centerX, s.width); val y = normalize(e.centerY, s.height)
            val inList = panes.any { p -> p !== e && x in p.bounds[0]..p.bounds[2] && y in p.bounds[1]..p.bounds[3] }
            ElementLocator(e.role, e.name, e.resourceId, e.centerX, e.centerY, last, e.hint, inList)
                .also { if (e.name.isNotBlank()) last = e.name }
        }
    }
}
