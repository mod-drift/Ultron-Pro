package com.wangzan101.ultronpro.core.miniapp

import java.io.Closeable
import java.io.File

/**
 * A SQLite library for small applications. The core only recognizes this interface: the App is implemented by SQLite of the Android system.
 * Use JdbcSqlDb of testFixtures in JVM testing. When opened, WAL and foreign keys are closed.
 */
interface SqlDb : Closeable {
    /** Execute a statement that does not fetch rows (create table, write, PRAGMA settings) and return the number of changed rows; a statement that does not change rows returns 0. */
    fun exec(sql: String, args: List<Any?> = emptyList()): Int

    /**
     * Take the line. At most [maxRows] rows are left, [SqlRows.total] is still the total number of rows without truncation.
     * When [timeoutMs] is given, interrupt and throw [SqlTimeout].
     */
    fun query(sql: String, args: List<Any?> = emptyList(), maxRows: Int = Int.MAX_VALUE, timeoutMs: Long? = null): SqlRows

    /** Run [block] in a transaction, and if it is thrown, the entire transaction will be rolled back. Nestable: The inner layer is directly executed into the outer layer. */
    fun <T> tx(block: () -> T): T

    /** Copy the entire library into an independent library file (for snapshots and exports); [target] cannot already exist and be non-empty, nor can it be called in [tx]. */
    fun vacuumInto(target: File)

    /** Write the contents of WAL back to the main library file. */
    fun checkpoint()
}

/** Query results. The only values ​​available are Long, Double, String, ByteArray, and null; [total] is the number of rows without truncation. */
data class SqlRows(val columns: List<String>, val rows: List<List<Any?>>, val total: Int)

/** The query was interrupted after exceeding the time limit. */
class SqlTimeout : Exception()

/** Open a library by file; the [readOnly] connection cannot be written (guaranteed by the connection itself). */
fun interface SqlOpener {
    fun open(file: File, readOnly: Boolean): SqlDb
}
