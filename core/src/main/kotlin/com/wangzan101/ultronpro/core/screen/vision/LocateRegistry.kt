package com.wangzan101.ultronpro.core.screen.vision

import java.util.UUID

/** 0–999 normalized coordinates, same coordinate system as tap. */
data class Point(val x: Int, val y: Int)

/**
 * find_visually Found points: register by (ref, snapshotId), leaving only the most recent [capacity] (first in, first out),
 * Record the hash of the screenshot when you found it, and when tapping, use it to judge whether the screen has changed. Any write operation is followed by the caller [clear].
 */
class LocateRegistry(private val capacity: Int = 20) {
    private class Entry(val point: Point, val hash: Long)

    private var next = 1
    private val entries = LinkedHashMap<String, Entry>()

    /** Returns (ref, snapshotId), as in ("@v3", "loc_..."). Numbers are not reused in a single task. */
    fun put(x: Int, y: Int, hash: Long): Pair<String, String> {
        val ref = "@v${next++}"
        val snapshotId = "loc_${UUID.randomUUID()}"
        entries[key(ref, snapshotId)] = Entry(Point(x, y), hash)
        while (entries.size > capacity) entries.remove(entries.keys.first())
        return ref to snapshotId
    }

    fun get(ref: String, snapshotId: String): Pair<Point, Long>? = entries[key(ref, snapshotId)]?.let { it.point to it.hash }

    fun clear() = entries.clear()

    /** [snapshotId] are the points registered here and still retained. */
    fun has(snapshotId: String): Boolean = entries.keys.any { it.startsWith("$snapshotId|") }

    private fun key(ref: String, snapshotId: String) = "$snapshotId|$ref"
}
