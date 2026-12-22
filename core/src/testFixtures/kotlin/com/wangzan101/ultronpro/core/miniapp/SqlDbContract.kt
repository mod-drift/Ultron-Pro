package com.wangzan101.ultronpro.core.miniapp

import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * [SqlDb] 's contract: Checking the [SqlDbChecks] itself at core (App 'Soft Appliance Self-checking 'Showing 'Showing 'Showing 'Showing 'Showing 'Showing 'Showing 'Showing 'Showing 'Showing 'Showing 'Showing 'Showing 'Showing 'Showing 'Showing 'Show' in core.
 * JVM inherited it (single test for core and app), and the real machine AndroidSqlDb inherited it from app.
 */
abstract class SqlDbContract {
    @get:Rule val tmp = TemporaryFolder()

    /** Open a library by file, and the [readOnly] connection cannot be written. */
    abstract fun open(file: File, readOnly: Boolean): SqlDb

    private fun check(name: String) = SqlDbChecks.check(name, SqlOpener(::open), tmp.newFolder(name))

    @Test fun roundTripsTypes() = check("roundTripsTypes")
    @Test fun txRollsBackOnThrow() = check("txRollsBackOnThrow")
    @Test fun opensInWalWithForeignKeysOff() = check("opensInWalWithForeignKeysOff")
    @Test fun readOnlyRejectsWrites() = check("readOnlyRejectsWrites")
    @Test fun maxRowsKeepsTotal() = check("maxRowsKeepsTotal")
    @Test fun timeoutThrowsSqlTimeout() = check("timeoutThrowsSqlTimeout")
    @Test fun vacuumIntoCopies() = check("vacuumIntoCopies")
    @Test fun vacuumAndPragmaRunThroughExec() = check("vacuumAndPragmaRunThroughExec")

    /** [SqlDbChecks] When a check is added but no test is added here, a reminder: Each check must have a test with the same name. */
    @Test fun everyCheckHasATest() {
        val tests = SqlDbContract::class.java.declaredMethods.filter { it.isAnnotationPresent(Test::class.java) }.map { it.name }.toSet()
        assertEquals(emptyList<String>(), SqlDbChecks.names.filter { it !in tests })
    }
}
