package com.wangzan101.ultronpro.diag

/**
 * Cold start metric: [com.wangzan101.ultronpro.UltronProApp.onCreate] Each step on the main thread is recorded as time-consuming, with a copy left at the end [[StartupReport]
 * Provide diagnostic information (total time and slowest steps). Only quantity without change: which step should be moved to the backend, decided once we have data from the real device.
 *
 * [nanoTime] is a clock used for timing; the test has been changed to a controllable one.
 */
class StartupTimer(private val nanoTime: () -> Long = System::nanoTime) {
    private val began = nanoTime()
    private val steps = mutableListOf<StartupReport.Step>()

    /** measuring one step; If you make a mistake, record the time spent before throwing. */
    fun <T> step(name: String, block: () -> T): T {
        val start = nanoTime()
        try {
            return block()
        } finally {
            steps += StartupReport.Step(name, (nanoTime() - start) / 1_000_000)
        }
    }

    /** End: [sinceProcessStartMs] is the duration of the process from start to now (null if not obtained). */
    fun finish(sinceProcessStartMs: Long? = null): StartupReport =
        StartupReport((nanoTime() - began) / 1_000_000, sinceProcessStartMs, steps.toList())
}

/** One cold start: total time spent on Create, the duration from process start to onCreate end, and the sequence of steps. */
data class StartupReport(val onCreateMs: Long, val sinceProcessStartMs: Long?, val steps: List<Step>) {
    data class Step(val name: String, val ms: Long)

    /** The slowest [n] steps are in front. */
    fun slowest(n: Int = SLOWEST): List<Step> = steps.sortedByDescending { it.ms }.take(n)

    /** One-line summary (for entering logs). */
    fun summary(): String = "cold start: onCreate ${onCreateMs} ms" +
        (sinceProcessStartMs?.let { ", since process start $it ms" } ?: "") +
        "; slowest: " + slowest().joinToString { "${it.name} ${it.ms} ms" }

    companion object {
        const val SLOWEST = 5

        /** That time in this process; onCreate is null before finishing. */
        @Volatile var last: StartupReport? = null
    }
}
