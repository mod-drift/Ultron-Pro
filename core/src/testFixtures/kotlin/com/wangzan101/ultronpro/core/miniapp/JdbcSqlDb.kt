package com.wangzan101.ultronpro.core.miniapp

import org.sqlite.SQLiteConfig
import java.io.File
import java.sql.Connection
import java.sql.PreparedStatement
import java.sql.SQLException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/**
 * [SqlDb] for JVM testing: sqlite-jdbc opens a connection. Only one thread uses this connection at the same time.
 * Other threads wait during the transaction (the lock is reentrant, so tx nesting and exec/query in the transaction will not get stuck).
 */
class JdbcSqlDb(file: File, private val readOnly: Boolean) : SqlDb {
    private val lock = ReentrantLock()
    private var txDepth = 0
    private val conn: Connection = SQLiteConfig().apply { setReadOnly(readOnly) }.createConnection("jdbc:sqlite:${file.absolutePath}")

    init {
        conn.createStatement().use { st ->
            // WAL is the setting written into the library file. It does not need to be set if the read-only connection cannot be set: it is already set when the write connection is opened.
            if (!readOnly) st.execute("PRAGMA journal_mode=WAL")
            st.execute("PRAGMA foreign_keys=OFF")
        }
    }

    override fun exec(sql: String, args: List<Any?>): Int = lock.withLock {
        prepare(sql, args).use { st -> if (st.execute()) 0 else st.updateCount.coerceAtLeast(0) }
    }

    override fun query(sql: String, args: List<Any?>, maxRows: Int, timeoutMs: Long?): SqlRows = lock.withLock {
        prepare(sql, args).use { st ->
            val fired = AtomicBoolean(false)
            // setQueryTimeout only recognizes whole seconds, and rounds up to the bottom; accurate to milliseconds depends on the timer reaching the cancel()
            timeoutMs?.let { st.queryTimeout = ((it + 999) / 1000).toInt().coerceAtLeast(1) }
            val timer = timeoutMs?.let { ms -> TIMER.schedule({ fired.set(true); st.cancel() }, ms, TimeUnit.MILLISECONDS) }
            try {
                st.executeQuery().use { rs ->
                    val meta = rs.metaData
                    val columns = (1..meta.columnCount).map { meta.getColumnLabel(it) }
                    val rows = mutableListOf<List<Any?>>()
                    var total = 0
                    while (rs.next()) {
                        if (total < maxRows) rows += columns.indices.map { normalize(rs.getObject(it + 1)) }
                        total++
                    }
                    SqlRows(columns, rows, total)
                }
            } catch (e: SQLException) {
                if (fired.get() || e is java.sql.SQLTimeoutException) throw SqlTimeout()
                throw e
            } finally {
                timer?.cancel(false)
            }
        }
    }

    override fun <T> tx(block: () -> T): T = lock.withLock {
        if (txDepth > 0) return block()
        conn.autoCommit = false
        txDepth++
        try {
            val result = block()
            conn.commit()
            result
        } catch (e: Throwable) {
            conn.rollback()
            throw e
        } finally {
            txDepth--
            conn.autoCommit = true
        }
    }

    override fun vacuumInto(target: File) {
        exec("VACUUM INTO ?", listOf(target.absolutePath))
    }

    override fun checkpoint() {
        lock.withLock { conn.createStatement().use { it.execute("PRAGMA wal_checkpoint(TRUNCATE)") } }
    }

    override fun close() = lock.withLock { conn.close() }

    private fun prepare(sql: String, args: List<Any?>): PreparedStatement = conn.prepareStatement(sql).apply {
        args.forEachIndexed { i, v ->
            when (v) {
                null -> setObject(i + 1, null)
                is Boolean -> setLong(i + 1, if (v) 1 else 0)
                is Int, is Short, is Byte -> setLong(i + 1, (v as Number).toLong())
                is Float -> setDouble(i + 1, v.toDouble())
                else -> setObject(i + 1, v)
            }
        }
    }

    /** The Integer and Float read by JDBC are unified into Long and Double, which is consistent with the implementation on Android. */
    private fun normalize(v: Any?): Any? = when (v) {
        null, is Long, is Double, is String, is ByteArray -> v
        is Int, is Short, is Byte -> (v as Number).toLong()
        is Float -> v.toDouble()
        else -> v.toString()
    }

    private companion object {
        /** A timeout thread common to all connections; a daemon thread that does not prevent the test process from exiting. */
        val TIMER = Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "jdbc-sql-timeout").apply { isDaemon = true } }
    }
}

/** Open the entrance to the library in the test, corresponding to the Android implementation in the App. */
object JdbcOpener : SqlOpener {
    override fun open(file: File, readOnly: Boolean): SqlDb = JdbcSqlDb(file, readOnly)
}
