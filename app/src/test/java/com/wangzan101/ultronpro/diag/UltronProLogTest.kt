package com.wangzan101.ultronpro.diag

import java.io.File
import java.nio.file.Files
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class UltronProLogTest {
    private val files = Files.createTempDirectory("files").toFile()
    private val forwarded = mutableListOf<String>()

    @Before fun setUp() {
        UltronProLog.clearForTest()
        UltronProLog.logcat = { level, tag, msg, _ -> forwarded += "$level/$tag: $msg" }
    }

    @After fun tearDown() = UltronProLog.clearForTest()

    /** Transfer to logcat as usual, while staying in the ring; when full, discard the oldest one. */
    @Test fun keepsTheNewestEntriesAndStillForwards() {
        repeat(UltronProLog.CAPACITY + 10) { UltronProLog.w("T", "#$it") }
        UltronProLog.e("T", "bad", IllegalStateException("boom"))
        val recent = UltronProLog.recent()
        assertEquals(UltronProLog.CAPACITY, recent.size)
        assertTrue(recent.first(), recent.first().endsWith("W/T: #11"))
        assertTrue(recent.last(), recent.last().contains("E/T: bad | java.lang.IllegalStateException: boom"))
        assertEquals("E/T: bad", forwarded.last())
    }

    /** Fall to files/logs/recent.log; when the next process starts up, the last one is renamed to previous.log. */
    @Test fun flushWritesRecentAndInitKeepsThePreviousRun() {
        UltronProLog.init(files)
        UltronProLog.w("T", "before crash")
        UltronProLog.flush()
        val logs = File(files, UltronProLog.DIR)
        assertTrue(File(logs, UltronProLog.RECENT).readText().contains("before crash"))
        UltronProLog.init(files)
        assertTrue(File(logs, UltronProLog.PREVIOUS).readText().contains("before crash"))
        assertTrue(UltronProLog.files().any { it.name == UltronProLog.PREVIOUS })
    }
}
