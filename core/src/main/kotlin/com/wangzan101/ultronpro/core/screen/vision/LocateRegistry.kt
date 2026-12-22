package com.wangzan101.ultronpro.core.screen.vision

import java.util.UUID

/** 0–999 Normalized coordinates, the same coordinate system as tap. */
data class Point(val x: Int, val y: Int)

/**
 * find_visually found points: press (ref, snapshotId) to register, leaving only the most recent [capacity] ones (first in, first out),
 * Write down the hash of the screenshot when you find it, and use it to determine whether the screen has changed when you tap it. [clear] by the caller after any write operation.
 */
class LocateRegistry(private val capacity: Int = 20) {
    private class Entry(val point: Point, val hash: Long)

    private var next = 1
    private val entries = LinkedHashMap<String, Entry>()

    /** Returns (ref, snapshotId), in the form of ("@v3", "loc_…"). The number is not reused within a mission. */
    fun put(x: Int, y: Int, hash: Long): Pair<String, String> {
        val ref = "@v${next++}"
        val snapshotId = "loc_${UUID.randomUUID()}"
        entries[key(ref, snapshotId)] = Entry(Point(x, y), hash)
        while (entries.size > capacity) entries.remove(entries.keys.first())
        return ref to snapshotId
    }

    fun get(ref: String, snapshotId: String): Pair<Point, Long>? = entries[key(ref, snapshotId)]?.let { it.point to it.hash }

    fun clear() = entries.clear()

    /** [snapshotId] is the point registered here and still retained. */
    fun has(snapshotId: String): Boolean = entries.keys.any { it.startsWith("$snapshotId|") }

    private fun key(ref: String, snapshotId: String) = "$snapshotId|$ref"
}
