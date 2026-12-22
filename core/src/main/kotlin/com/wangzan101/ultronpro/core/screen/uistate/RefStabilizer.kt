package com.wangzan101.ultronpro.core.screen.uistate

import kotlin.math.hypot
import kotlin.math.min

/**
 * A screen shown to the model: the ref of [elements] has been replaced by the model number, and [snapshotId] is the prefix of this screen plus the serial number ("p1", "w2"...);
 * [port] is a snapshot of the port as it is, [toPort] is the model number → port number.
 */
data class ModelSnapshot(
    val snapshotId: String,
    val port: ScreenSnapshot,
    val elements: List<UiElement>,
    val toPort: Map<String, String>,
) {
    /** Replaced with a snapshot of the model number; it is used for irreversible determination and coordinate conversion. */
    val screen: ScreenSnapshot by lazy {
        val refs = toPort.entries.associate { (model, original) -> original to model }
        port.copy(
            snapshotId = snapshotId,
            elements = elements,
            windows = port.windows.map { window -> window.copy(nodes = window.nodes.map { it.withRefs(refs) }) },
        )
    }
}

/** The reason why the number cannot be parsed; [wire] `cause` written into the tool result. */
enum class StaleCause(val wire: String) {
    /** snapshotId was not sent by this screen, or it is too old and I don’t remember it. */
    SnapshotUnknown("snapshot_unknown"),
    /** The number is only available after the given screen: the new number is assigned the old snapshotId. */
    RefNotInSnapshot("ref_not_in_snapshot"),
    /** The number is not in the latest screen: the element is missing, or the number is written incorrectly. */
    RefRetired("ref_retired"),
    /** The number is still there, but the element has moved farther away from the screen seen by the model. */
    ElementMoved("element_moved"),
}

sealed interface Resolved {
    /** [relocated]: The model gives the snapshotId of the old screen, and the number still refers to the same element in the latest screen. */
    data class Current(val portRef: String, val portSnapshotId: String, val relocated: Boolean) : Resolved
    data class Stale(val cause: StaleCause) : Resolved
}

/** Inherit the maximum center displacement allowed by the old number: this ratio of the short side of the screen (consistent with the upper limit of port retrieval). */
const val STABLE_REF_MAX_SHIFT = RELOCATE_MAX_SHIFT

/** The old snapshotId can be translated up to several screens ago; earlier ones will be treated as expired. */
private const val KEEP_CENTERS = 20

/**
 * Stable element numbers across reading screens. The port number is only valid within one screen read; here, the unchanged elements in two adjacent screens are kept with the same model number.
 * The port number is translated back during operation, and the port is still responsible for expiration judgment and retrieval.
 *
 * The conditions for inheriting the old number are no wider than the port retrieval ([relocate]): the key (role + name + resource ID) is unique in both the old and new screens,
 * The front-end App has not changed, the previous named element (context) in the traversal sequence is the same, or the entire page has not moved and it is still in place,
 * The center displacement does not exceed the [STABLE_REF_MAX_SHIFT] of the short side; the elements in the list (falling in a scrollable container) must not scroll or move.
 * The same name (one row of "Concerning") that you repeat in the list always has a new number: the same position after the scroll is already another line.
 * It is not possible to identify whether the elements without names or resource IDs are the same, so they will be given new numbers. The numbered tasks increase monotonically, and retired ones are no longer reused.
 *
 * snapshotId is [prefix] plus serial number: each screen has a prefix. You can know which screen it is by looking at the number.
 */
class RefStabilizer(private val prefix: String = "s") {
    private var nextRef = 1
    private var count = 0
    var latest: ModelSnapshot? = null
        private set
    /** On which screen each number in the latest screen appears for the first time; once the number disappears from a certain screen, it will not appear again, so it exists continuously in [born, latest screen]. */
    private var born = mapOf<String, Int>()
    /** Recent [KEEP_CENTERS] The center of each model number in the screen; the old snapshotId limits the cumulative displacement when translating. */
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
                    // List entry will be reused: only if the page is not rolling and it is the same as the one in place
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
        // The old screen was not even kept the number of the original snapshot_unknown, and the unknown / was not misreported as ref_retired.
        if (n != count && n !in centers) return Resolved.Stale(StaleCause.SnapshotUnknown)
        // It's a really good number on that screen. The model is spelled in the wrong combination
        val from = born[ref] ?: return Resolved.Stale(StaleCause.RefRetired)
        if (from > n) return Resolved.Stale(StaleCause.RefNotInSnapshot)
        val portRef = cur.toPort[ref] ?: return Resolved.Stale(StaleCause.RefRetired)
        if (n != count) {
            // It's not moving between screens, it's probably moving away from screens: starting with the screens that the models see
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
     * The same characteristics as when port reading: the context is the previous named element in the traversal order;
     * Those whose center falls within the range of other scrollable elements are counted in the list (there is no parent-child relationship in the port snapshot, so it is inferred based on the range).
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
