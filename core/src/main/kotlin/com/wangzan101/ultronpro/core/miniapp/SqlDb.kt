package com.wangzan101.ultronpro.core.miniapp

import java.io.Closeable
import java.io.File

/**
 * An SQLite library for a small application. The core only recognizes this interface: in the app, it is implemented by SQLite on Android,
 * JVM testing uses testFixtures' JdbcSqlDb. When opened, it is always WAL and foreign keys are closed.
 */
interface SqlDb : Closeable {
    /** Executes a statement without taking a line (table creation, write, PRAGMA settings), returns the number of rows changed; Statements without line breaks return 0. */
    fun exec(sql: String, args: List<Any?> = emptyList()): Int

    /**
     * Proceed. Retain up to [maxRows] lines, and [SqlRows.total] remains the total number of rows without truncation.
     * Interrupted at [timeoutMs] and dropped [SqlTimeout].
     */
    fun query(sql: String, args: List<Any?> = emptyList(), maxRows: Int = Int.MAX_VALUE, timeoutMs: Long? = null): SqlRows

    /** Running [block] in a transaction, throwing it causes the entire rollback. Nestable: The inner layer is directly parallel to the outer layer for execution. */
    fun <T> tx(block: () -> T): T

    /** Copy the entire library into a separate file (for snapshots and exports); [target] cannot already exist and is not empty, nor can it be called inside [tx]. */
    fun vacuumInto(target: File)

    /** Write the contents of WAL back to the master repository file. */
    fun checkpoint()
}

/** Query results. Values can only be Long, Double, String, ByteArray, or null; [total] is the number of rows without truncation. */
data class SqlRows(val columns: List<String>, val rows: List<List<Any?>>, val total: Int)

/** The query was interrupted after exceeding the time limit. */
class SqlTimeout : Exception()

/** Open a library by file; [readOnly] connections cannot be written (guaranteed by the connection itself). */
fun interface SqlOpener {
    fun open(file: File, readOnly: Boolean): SqlDb
}
