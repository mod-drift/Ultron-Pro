package com.wangzan101.ultronpro.diag

/**
 * Cold start measurement: [com.wangzan101.ultronpro.UltronProApp.onCreate] Each step on the main thread records the time consumption, and leaves a copy at the end [StartupReport]
 * Give diagnostic information (total time taken and slowest steps). Just measure and don’t change: which step should be moved to the background will be decided after the data on the real machine is available.
 *
 * [nanoTime] is the clock used for timing, and the test is changed to a controllable one.
 */
class StartupTimer(private val nanoTime: () -> Long = System::nanoTime) {
    private val began = nanoTime()
    private val steps = mutableListOf<StartupReport.Step>()

    /** Measure one step; if you make an error, write down the time and throw it again. */
    fun <T> step(name: String, block: () -> T): T {
        val start = nanoTime()
        try {
            return block()
        } finally {
            steps += StartupReport.Step(name, (nanoTime() - start) / 1_000_000)
        }
    }

    /** Ending: [sinceProcessStartMs] is the length of time since the process started (null if not available). */
    fun finish(sinceProcessStartMs: Long? = null): StartupReport =
        StartupReport((nanoTime() - began) / 1_000_000, sinceProcessStartMs, steps.toList())
}

/** A cold start: the total time taken by onCreate, the duration from the start of the process to the end of onCreate, and the steps in sequence. */
data class StartupReport(val onCreateMs: Long, val sinceProcessStartMs: Long?, val steps: List<Step>) {
    data class Step(val name: String, val ms: Long)

    /** The slowest [n] steps, slowest first. */
    fun slowest(n: Int = SLOWEST): List<Step> = steps.sortedByDescending { it.ms }.take(n)

    /** One-line summary (for logging). */
    fun summary(): String = "cold start: onCreate ${onCreateMs} ms" +
        (sinceProcessStartMs?.let { ", since process start $it ms" } ?: "") +
        "; slowest: " + slowest().joinToString { "${it.name} ${it.ms} ms" }

    companion object {
        const val SLOWEST = 5

        /** That time of this process; it is null before onCreate is finished. */
        @Volatile var last: StartupReport? = null
    }
}
