package com.wangzan101.ultronpro.cap.phonedata

import com.wangzan101.ultronpro.core.device.shell.BuiltinShellStatus
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

class PhoneDataAutoGrantTest {
    /** The built-in assistant will replenish it once every time it is connected; it will not replenish it if it is not connected or during the connection. */
    @Test
    fun grantsEachTimeHelperBecomesRunning() = runBlocking {
        var grants = 0
        val flow = flowOf(
            BuiltinShellStatus.NotPaired, BuiltinShellStatus.Connecting, BuiltinShellStatus.Running,
            BuiltinShellStatus.Running, BuiltinShellStatus.Connecting, BuiltinShellStatus.Running,
        )
        PhoneDataAutoGrant.watch(flow) { grants++ }
        assertEquals(2, grants)
    }

    /** If there is an error in replenishing the authorization, it will not affect subsequent replenishment. */
    @Test
    fun survivesFailures() = runBlocking {
        var calls = 0
        PhoneDataAutoGrant.watch(
            flowOf(BuiltinShellStatus.Running, BuiltinShellStatus.Connecting, BuiltinShellStatus.Running),
        ) { calls++; error("shell gone") }
        assertEquals(2, calls)
    }
}
