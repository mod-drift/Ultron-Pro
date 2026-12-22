package com.wangzan101.ultronpro

import org.junit.Assert.assertEquals
import org.junit.Test

class UltronProRestartTest {
    /** When closing ULTRON-PRO, all tasks in each grid will be closed (the main interface and the separate grid for each small application). If a certain grid cannot be closed, the subsequent ones will be closed. */
    @Test fun closeClosesEveryTaskEvenIfOneFails() {
        val closed = mutableListOf<String>()
        closeAllTasks(listOf("main", "miniapp:app-5922", "miniapp:app-129e")) { task ->
            if (task == "miniapp:app-5922") error("gone already")
            closed += task
        }
        assertEquals(listOf("main", "miniapp:app-129e"), closed)
    }
}
