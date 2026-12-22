package com.wangzan101.ultronpro.settings.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class SandboxCopySizeTest {
    // Rounded to 1024 resize to the previous one, without the "1024 KB" "1024.0 MB" (#1030 fixes attachment size, this is the one that the settings page already uses)
    @Test fun oneMiBMinusHalfAKibWritesMb() {
        assertEquals("1023 KB", SandboxCopy.size(1_048_063L))
        assertEquals("1.0 MB", SandboxCopy.size(1_048_064L))
        assertEquals("1.0 MB", SandboxCopy.size(1_048_575L))
        assertEquals("1.0 MB", SandboxCopy.size(1_048_576L))
    }

    @Test fun oneGiBMinusRoundingSlackWritesGb() {
        assertEquals("1023.9 MB", SandboxCopy.size(1_073_689_395L))
        assertEquals("1.0 GB", SandboxCopy.size(1_073_689_396L))
        assertEquals("1.0 GB", SandboxCopy.size(1_073_741_823L))
        assertEquals("1.0 GB", SandboxCopy.size(1_073_741_824L))
    }

    @Test fun otherSizesAreUnchanged() {
        assertEquals("0 B", SandboxCopy.size(0))
        assertEquals("1023 B", SandboxCopy.size(1023))
        assertEquals("1 KB", SandboxCopy.size(1024))
        assertEquals("1.5 GB", SandboxCopy.size(1_610_612_736L))
        assertEquals("246.2 MB", SandboxCopy.size(252_146L * 1024))
    }

    // There can be no suture between the threshold and the formatted actual point of entry: bytes sweep near the boundary
    @Test fun nothingRoundsTo1024AroundTheBoundaries() {
        for (b in (1L shl 20) - 600 until (1L shl 20) + 600) assertFalse("$b → ${SandboxCopy.size(b)}", SandboxCopy.size(b).startsWith("1024 "))
        for (b in (1L shl 30) - 60_000L until (1L shl 30) + 60_000L) assertFalse("$b → ${SandboxCopy.size(b)}", SandboxCopy.size(b).startsWith("1024."))
    }
}
