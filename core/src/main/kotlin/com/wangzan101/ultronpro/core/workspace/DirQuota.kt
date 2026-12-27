package com.wangzan101.ultronpro.core.workspace

import java.io.File

/**
 * Byte quota for a set of directories stored at once (one per run): Measure the size of each directory, starting from the oldest deletion until the required space is freed.
 * Detailed tracing (TraceDisk) and running records (RunStore) share this set.
 */
object DirQuota {
    fun sizeOf(dir: File): Long = dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }

    /** Delete in the order [oldestFirst] until [need] bytes are freed; [sizes] is the size of each directory. Returns the actual number of bytes freed up. */
    fun evict(oldestFirst: List<File>, sizes: Map<File, Long>, need: Long): Long {
        var freed = 0L
        for (dir in oldestFirst) {
            if (freed >= need) break
            if (dir.deleteRecursively()) freed += sizes[dir] ?: 0L
        }
        return freed
    }
}
