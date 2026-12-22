package com.wangzan101.ultronpro.core.agent

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The prototype Q1: Can the Stable Key (contentKey = role|name) cross the snapshot "Acknowledge one, skip the done"?
 *
 * The element structure is based on the actual screen reading result (ref/role/name/center/bounds), here only ref/role/name——center/bounds is read
 * is the actual point of position on time, and does not participate in the heavy key. Reorder the snapshot refThe blogger says that the government is not a party to the law.ref The screen is redistributed every time it is read.
 */
class EachCursorTest {

    private val cursor = EachCursor()

    private fun el(ref: String, role: String, name: String): JsonObject = buildJsonObject {
        put("ref", JsonPrimitive(ref))
        put("role", JsonPrimitive(role))
        put("name", JsonPrimitive(name))
    }

    /** The same list is read twice: refs are all rearranged, but contentKey is consistent across snapshots. */
    @Test
    fun refsChangeAcrossSnapshotsButContentKeysStayStable() {
        val first = cursor.match(
            listOf(el("@e1", "ViewGroup", "Java Engineer"), el("@e2", "ViewGroup", "Product Manager"), el("@e3", "ViewGroup", "Operation")),
            role = "ViewGroup", text = null,
        )
        val second = cursor.match(
            listOf(el("@e9", "ViewGroup", "Java Engineer"), el("@e4", "ViewGroup", "Product Manager"), el("@e7", "ViewGroup", "Operation")),
            role = "ViewGroup", text = null,
        )
        // ref has changed (this is why ref cannot be used as a key)
        assertEquals(listOf("@e1", "@e2", "@e3"), first.map { it.ref })
        assertEquals(listOf("@e9", "@e4", "@e7"), second.map { it.ref })
        // But stable keys are consistent across snapshots
        assertEquals(first.map { it.contentKey }, second.map { it.contentKey })
        assertEquals(listOf("ViewGroup |Java Engineer", "ViewGroup-Pilot Product Manager", "ViewGroup-K-K-K-K-K-K-K-K-K-K-K-K-K-K-K-K-K-K-K-K-K-K-K-K-K-K-K-K-K-K-K-K-T-K-K-K-T-K-K-T-K-T-T-K-T-K-T-T-K-T-K-T-K-T-K-T-T-T-T-T-T-T-T-T-T-T-T-T-T-T-T-T-T-T-T-T-T-T-T-T-T-T-T-T-T-T-T-T-T-T-T-T-T-T-T-T-T-T-T-T-T-T-T-T-T-T-T-T-T-T-T-T-T-T-T-"), first.map { it.contentKey })
    }

    /** Entries with the same name are distinguished by ordinal in the same snapshot, so there is no duplication or omission. */
    @Test
    fun identicalNamesGetOrdinalWithinSnapshot() {
        val items = cursor.match(
            listOf(el("@e1", "ViewGroup", "Operation"), el("@e2", "ViewGroup", "Operation"), el("@e3", "ViewGroup", "Product Manager")),
            role = "ViewGroup", text = null,
        )
        // The contentKey is the same (indicating that the content is indistinguishable), ordinal is the only way to distinguish them on the same screen
        assertEquals(listOf("ViewGroup-K-K-K-K-K-K-K-K-K-K-K-K-K-K-K-K-K-K-K-K-K-K-K-K-K-K-K-K-K-K-K-K-T-K-K-K-T-K-K-T-K-T-T-K-T-K-T-T-K-T-K-T-K-T-K-T-T-T-T-T-T-T-T-T-T-T-T-T-T-T-T-T-T-T-T-T-T-T-T-T-T-T-T-T-T-T-T-T-T-T-T-T-T-T-T-T-T-T-T-T-T-T-T-T-T-T-T-T-T-T-T-T-T-T-T-", "ViewGroup-K-K-K-K-K-K-K-K-K-K-K-K-K-K-K-K-K-K-K-K-K-K-K-K-K-K-K-K-K-K-K-K-T-K-K-K-T-K-K-T-K-T-T-K-T-K-T-T-K-T-K-T-K-T-K-T-T-T-T-T-T-T-T-T-T-T-T-T-T-T-T-T-T-T-T-T-T-T-T-T-T-T-T-T-T-T-T-T-T-T-T-T-T-T-T-T-T-T-T-T-T-T-T-T-T-T-T-T-T-T-T-T-T-T-T-", "ViewGroup-Pilot Product Manager"), items.map { it.contentKey })
        assertEquals(listOf(0, 1, 0), items.map { it.ordinal })
    }

    /** Filter entries by text: only match those with keywords in their names, and ignore the rest. */
    @Test
    fun matchFiltersByText() {
        val items = cursor.match(
            listOf(el("@e1", "Button", "Say hello"), el("@e2", "ViewGroup", "Engineer Java. Say hello"), el("@e3", "Button", "Say hello")),
            role = "Button", text = "Say hello",
        )
        assertEquals(listOf("@e1", "@e3"), items.map { it.ref })
        assertEquals(listOf(0, 1), items.map { it.ordinal })
    }

    /** To click on a clickable ancestor: actionRef takes precedence over its own ref (when hitting a non-clickable text node, the ref is the non-clickable one). */
    @Test
    fun actionRefPreferredOverOwnRef() {
        val items = cursor.match(
            listOf(buildJsonObject {
                put("ref", JsonPrimitive("@t1"))
                put("actionRef", JsonPrimitive("@e1"))
                put("role", JsonPrimitive("TextView"))
                put("name", JsonPrimitive("Say hello"))
            }),
            role = null, text = null,
        )
        assertEquals(listOf("@e1"), items.map { it.ref })
    }
}
