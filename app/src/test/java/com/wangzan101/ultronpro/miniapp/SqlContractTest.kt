package com.wangzan101.ultronpro.miniapp

import com.wangzan101.ultronpro.core.miniapp.JdbcOpener
import com.wangzan101.ultronpro.core.miniapp.JdbcSqlDb
import com.wangzan101.ultronpro.core.miniapp.SqlDb
import com.wangzan101.ultronpro.core.miniapp.SqlDbChecks
import com.wangzan101.ultronpro.core.miniapp.SqlDbContract
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import java.io.File

/**
 * The library contract can also be compiled and run through the unit test of the app (JdbcSqlDb). AndroidSqlDb requires real machine system SQLite:
 * androidTest runs on the same contract, and the developer menu "Small Application Library Self-check" runs on the same [SqlDbChecks].
 */
class SqlContractTest : SqlDbContract() {
    override fun open(file: File, readOnly: Boolean): SqlDb = JdbcSqlDb(file, readOnly)

    /** [SqlDbChecks.run] for self-test: returns empty when all are expired, and deletes the directory after running. */
    @Test fun selfTestRunPassesOnJdbcAndCleansUp() {
        val dir = tmp.root.resolve("selftest")
        assertEquals(emptyList<String>(), SqlDbChecks.run(JdbcOpener, dir))
        assertFalse(dir.exists())
    }
}
