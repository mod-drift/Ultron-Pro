package com.wangzan101.ultronpro.cap.phone.a11y

import android.view.accessibility.AccessibilityNodeInfo
import com.wangzan101.ultronpro.core.cap.phone.PHONE_SNAPSHOT_PREFIX
import com.wangzan101.ultronpro.core.screen.uistate.ElementLocator
import com.wangzan101.ultronpro.core.screen.uistate.UiElement
import java.util.UUID

/** The phone's screen reader's snapshotId: the phone's prefix plus a random string (you can tell it belongs to the phone by the number, and it can be separated from the webpage). */
internal fun snapshotId(): String = PHONE_SNAPSHOT_PREFIX + UUID.randomUUID()

/** An element in the snapshot: [element] assigned to the model, [locator] used for element recognition, and [node] that can be directly manipulated. */
internal class NodeEntry(val element: UiElement, val locator: ElementLocator, val node: AccessibilityNodeInfo)

internal class NodeSnapshot(val id: String, val entries: List<NodeEntry>) {
    val locators: List<ElementLocator> get() = entries.map { it.locator }
}

/**
 * Numbering Registration Form: Each snapshot is renumbered (from @e1 onwards), and only the most recent snapshot numbers are recognized.
 * The latest snapshot number can be used directly; Earlier snapshots are only used to reposition according to the original element's features.
 */
internal class NodeIds(private val keep: Int = 4) {
    sealed interface Lookup {
        class Current(val entry: NodeEntry, val snapshot: NodeSnapshot) : Lookup
        class Old(val entry: NodeEntry, val snapshot: NodeSnapshot) : Lookup
        data object Unknown : Lookup
    }

    private val history = ArrayDeque<NodeSnapshot>()

    @Synchronized
    fun put(snapshot: NodeSnapshot) {
        history.addFirst(snapshot)
        while (history.size > keep) history.removeLast()
    }

    @Synchronized
    fun clear() { history.clear() }

    @Synchronized
    fun current(): NodeSnapshot? = history.firstOrNull()

    @Synchronized
    fun lookup(ref: String, snapshotId: String): Lookup {
        val index = ref.removePrefix("@e").toIntOrNull()?.minus(1) ?: return Lookup.Unknown
        val i = history.indexOfFirst { it.id == snapshotId }
        if (i < 0) return Lookup.Unknown
        val snap = history[i]
        val entry = snap.entries.getOrNull(index) ?: return Lookup.Unknown
        return if (i == 0) Lookup.Current(entry, snap) else Lookup.Old(entry, snap)
    }
}
