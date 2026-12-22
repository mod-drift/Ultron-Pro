package com.wangzan101.ultronpro.core.workspace

import java.io.File

/**
 * Byte quota for a set of directories stored one by one (one for each run): measure the size of each directory, delete it from the oldest one if it exceeds it, and delete it until the required space is freed.
 * Detailed tracing (TraceDisk) and running records (RunStore) share this set.
 */
object DirQuota {
    fun sizeOf(dir: File): Long = dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }

    /** Delete in the order of [oldestFirst] until [need] bytes are freed; [sizes] is the size of each directory. Returns the actual number of bytes freed. */
    fun evict(oldestFirst: List<File>, sizes: Map<File, Long>, need: Long): Long {
        var freed = 0L
        for (dir in oldestFirst) {
            if (freed >= need) break
            if (dir.deleteRecursively()) freed += sizes[dir] ?: 0L
        }
        return freed
    }
}
