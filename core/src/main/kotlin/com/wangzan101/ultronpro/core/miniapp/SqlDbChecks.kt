package com.wangzan101.ultronpro.core.miniapp

import java.io.File

/**
 * [SqlDb] contract checking, does not rely on JUnit: value type normalization, transaction rollback, WAL and foreign keys, read-only, truncation count, timeout, VACUUM INTO, VACUUM outside the transaction.
 * `SqlDbContract` (core testFixtures, shared by JVM and real machine androidTest) in the test [check] one by one;
 * The "Small Application Library Self-check" for the App developer menu is used. Add the check here and follow it on both sides.
 */
object SqlDbChecks {
    /** The check failed; inherit [AssertionError], JUnit will treat failure instead of error. */
    class Failed(message: String) : AssertionError(message)

    private class Ctx(val dir: File, private val opener: SqlOpener) {
        fun db(name: String = "app.db", readOnly: Boolean = false) = opener.open(dir.resolve(name), readOnly)
    }

    private val CASES: Map<String, Ctx.() -> Unit> = linkedMapOf(
        "roundTripsTypes" to {
            db().use { db ->
                db.exec("CREATE TABLE t (i INTEGER, r REAL, s TEXT, n TEXT, b BLOB)")
                eq(1, db.exec("INSERT INTO t VALUES (?, ?, ?, ?, ?)", listOf(42L, 1.5, "Hello", null, byteArrayOf(1, 2))))
                // The small integer is in JDBC, which is Integer, and this is a Long
                db.exec("INSERT INTO t (i) VALUES (7)")
                val r = db.query("SELECT i, r, s, n, b FROM t ORDER BY rowid")
                eq(listOf("i", "r", "s", "n", "b"), r.columns)
                eq(listOf(42L, 1.5, "Hello", null), r.rows[0].take(4))
                ensure((r.rows[0][4] as? ByteArray)?.contentEquals(byteArrayOf(1, 2)) == true) { "blob was ${r.rows[0][4]}" }
                eq(7L, r.rows[1][0])
                eq(2, r.total)
            }
        },
        "txRollsBackOnThrow" to {
            db().use { db ->
                db.exec("CREATE TABLE t (x INTEGER)")
                val e = thrown {
                    db.tx {
                        db.exec("INSERT INTO t VALUES (1)")
                        // The inner layer goes straight into the outer layer, and the outer layer rolls back together when it's out
                        db.tx { db.exec("INSERT INTO t VALUES (2)") }
                        error("boom")
                    }
                }
                ensure(e is IllegalStateException) { "expected IllegalStateException but was $e" }
                eq(listOf(listOf<Any?>(0L)), db.query("SELECT count(*) FROM t").rows)
                eq(3, db.tx { db.exec("INSERT INTO t VALUES (3)"); 3 })
                eq(listOf(listOf<Any?>(1L)), db.query("SELECT count(*) FROM t").rows)
            }
        },
        "opensInWalWithForeignKeysOff" to {
            db().use { db ->
                eq("wal", db.query("PRAGMA journal_mode").rows.single().single())
                eq(0L, db.query("PRAGMA foreign_keys").rows.single().single())
            }
        },
        "readOnlyRejectsWrites" to {
            db().use { it.exec("CREATE TABLE t (x INTEGER)"); it.exec("INSERT INTO t VALUES (1)") }
            db(readOnly = true).use { db ->
                eq(listOf(listOf<Any?>(1L)), db.query("SELECT x FROM t").rows)
                ensure(thrown { db.exec("INSERT INTO t VALUES (2)") } is Exception) { "the read-only connection accepted a write" }
            }
            db().use { eq(1, it.query("SELECT x FROM t").total) }
        },
        "maxRowsKeepsTotal" to {
            db().use { db ->
                db.exec("CREATE TABLE t (x INTEGER)")
                db.tx { repeat(120) { db.exec("INSERT INTO t VALUES (?)", listOf(it)) } }
                val r = db.query("SELECT x FROM t ORDER BY x", maxRows = 50)
                eq(50, r.rows.size)
                eq(120, r.total)
                eq(49L, r.rows.last().single())
            }
        },
        "timeoutThrowsSqlTimeout" to {
            db().use { db ->
                val sql = "WITH RECURSIVE c(x) AS (SELECT 1 UNION ALL SELECT x + 1 FROM c WHERE x < 1000000000) SELECT count(*) FROM c"
                val start = System.nanoTime()
                val e = thrown { db.query(sql, timeoutMs = 200) }
                ensure(e is SqlTimeout) { "expected SqlTimeout but was $e" }
                val ms = (System.nanoTime() - start) / 1_000_000
                ensure(ms < 1500) { "took $ms ms" }
                //Interrupted connections can still be used
                eq(listOf(listOf<Any?>(1L)), db.query("SELECT 1").rows)
            }
        },
        "vacuumIntoCopies" to {
            db().use { db ->
                db.exec("CREATE TABLE t (x TEXT)")
                db.exec("INSERT INTO t VALUES ('a')")
                db.checkpoint()
                db.vacuumInto(dir.resolve("snap.db"))
            }
            db("snap.db", readOnly = true).use { eq(listOf(listOf<Any?>("a")), it.query("SELECT x FROM t").rows) }
        },
        // We'll run the last run on the cuffed library when we export it. VACUUM(outside business); with results. PRAGMA I can pass. exec Run!
        "vacuumAndPragmaRunThroughExec" to {
            db().use { db ->
                db.exec("CREATE TABLE t (x TEXT)")
                db.exec("INSERT INTO t VALUES ('a')")
                db.exec("DELETE FROM t")
                db.exec("INSERT INTO t VALUES ('b')")
                // Return value is no greater: sqlite-jdbc to VACUUM reports the number of changes written in the previous article
                db.exec("VACUUM")
                db.exec("PRAGMA wal_checkpoint(TRUNCATE)")
                eq(listOf(listOf<Any?>("b")), db.query("SELECT x FROM t").rows)
            }
        },
    )

    /** All checked names, in order. */
    val names: List<String> get() = CASES.keys.toList()

    /** Run a check in the empty directory [dir]; if [Failed] is not thrown, the exception thrown by the library itself will be thrown unchanged. */
    fun check(name: String, opener: SqlOpener, dir: File) {
        val case = CASES[name] ?: throw IllegalArgumentException("no check named $name")
        Ctx(dir, opener).case()
    }

    /** Check each new [dir] directory with each one, and then run and delete; return 'name: reason', the empty list is all passed. */
    fun run(opener: SqlOpener, dir: File): List<String> {
        dir.deleteRecursively()
        return try {
            names.mapNotNull { name ->
                val d = dir.resolve(name).apply { mkdirs() }
                try {
                    check(name, opener, d)
                    null
                } catch (e: Throwable) {
                    "$name: ${if (e is Failed) e.message else e.toString()}"
                }
            }
        } finally {
            dir.deleteRecursively()
        }
    }

    private fun ensure(ok: Boolean, what: () -> String) {
        if (!ok) throw Failed(what())
    }

    private fun eq(expected: Any?, actual: Any?) = ensure(expected == actual) { "expected $expected but was $actual" }

    private inline fun thrown(block: () -> Unit): Throwable? = try {
        block()
        null
    } catch (e: Throwable) {
        e
    }
}
