package com.wangzan101.ultronpro.core.miniapp

import java.io.File

/** Why imported data.db can't be used: The interface provides local language according to its descriptions, while English details are only included in the logs. */
enum class DataProblem {
    /** Not an openable SQLite library. */
    Unreadable,

    /** The library is broken (quick_check however). */
    Damaged,

    /** The list of tables is not in the library. */
    MissingTable,

    /** The one with the same name is the view or virtual table. */
    NotPlainTable,

    /** Missing column or column type incorrect. */
    ColumnMismatch,

    /** Rowed `_id` is not 1.. [ImportedData.MAX_ID] (if other columns don't match, just leave the row blank or skip it, see [DataCheck.Usable]). */
    WrongValue,

    /** _id There are duplicates. */
    RepeatedId,

    /** Checked and it works, but errors occurred during copying (only appeared during installation). */
    CopyFailed,
}

/** Import into the package data.db Can it be used? */
sealed interface DataCheck {
    /**
     * and can be used; [rows] is the number of rows in each table in the list to be copied. [nulled] is the number of values not matched in the above list (leave blank and do not copy),
     * [skipped] is the number of rows where the required column values do not match and the entire line is not copied—ULTRON-PRO modifies its own structure (enumerated delete options, text date changes, etc.) and this old value is retained.
     */
    data class Usable(val rows: Map<String, Int>, val nulled: Int = 0, val skipped: Int = 0) : DataCheck {
        val total: Int get() = rows.values.sum()
    }

    /** but it cannot be employed; [problem] to the interface, [detail] is an English detail that only enters the log. */
    data class Unusable(val problem: DataProblem, val detail: String) : DataCheck
}

/** [ImportedData.copy] Thrown when refusing, with the reason attached. */
class ImportedDataException(val problem: DataProblem, detail: String) : IllegalArgumentException(detail)

/**
 * Import the data.db included in the package (Design Draft §12.2, Step 3). This is a file given by someone else. Although the source was changed to import and the change record deleted during export,
 * No one trusts importing here: first, check if [check] is a perfect SQLite, whether every table and column in the list is present, then convert each value as it was written
 * ([[Values.fromStored]) Go through it once more. `_id` Not 1.. [MAX_ID] integers; if there are duplicates, the entire part is not used (ref columns and subsequent numbering depend on it);
 * If other values don't match (enumeration not in options, bool isn't 0/1, date or JSON is corrupted, file path crosses, storage type is incorrect), leave it empty,
 * If the required column does not match, that row is skipped; both are counted for public viewing—ULTRON-PRO will retain such old values in the database after changing the structure itself, so the entire data cannot be lost because of this.
 * Cross-border file paths are also empty: if the value is not added to the new repository, nothing will parse it, making it as safe as rejecting the entire file.
 * When available, [copy] copies the converted rows from the list into the newly created library, always using import as the source. Table structure, triggers, views,
 * Extra tables, columns, and internal tables are not brought over; the new repository's structure is always built solely from the list.
 */
object ImportedData {
    /** Time limit for each query: A 5 MB library won't take that long; exceeding this is probably due to tampering. */
    private const val TIMEOUT_MS = 2_000L

    /**
     * `_id` limit: The page receives JS numbers; if it exceeds 2^53 - 1, it is invalid; And it's still far from the Long limit,
     * After copying in, AUTOINCREMENT can continue to scroll down (up to the maximum limit SQLITE_FULL, and you won't remember a single line after that).
     */
    const val MAX_ID = (1L shl 53) - 1

    /** Internal columns and their storage types for each user table (see [SchemaSql]). */
    private val INTERNAL = linkedMapOf("_id" to "INTEGER", "_created" to "INTEGER", "_updated" to "INTEGER", "_source" to "TEXT")

    /** For the results checked, include the converted rows (according to the [select] column). */
    private class Read(val check: DataCheck, val rows: Map<String, SqlRows> = emptyMap())

    /**
     * Check [file] to see if it can be imported as a list [m]. [file] If it's a temporary copy that can be freely moved: it will open in read/write mode (WAL's library is read-only and cannot be opened).
     * Cannot open, broken, missing tables and columns, `_id` incorrectly, all are [DataCheck.Unusable]; Other values do not match the number of empty and skipped counts that only count [DataCheck.Usable].
     */
    fun check(file: File, m: MiniAppManifest, opener: SqlOpener): DataCheck = read(file, m, opener).check

    /**
     * Copy the rows of each table in the list [[m] from [[[2] into [target]:[target] as the newly created database for the same list,
     * The tables are all empty. Retain `_id` (the ref column relies on it) and create or modify the time; always use import as the source; Only copy columns declared in the manifest; values must be converted (leave unmatched columns, and rows with required columns not matching should be copied).
     * After copying in a transaction, any error on a line is rolled back as a whole. Returns the number of lines copied in; Cannot be used to throw [ImportedDataException].
     */
    fun copy(source: File, target: SqlDb, m: MiniAppManifest, opener: SqlOpener): Int {
        val read = read(source, m, opener)
        (read.check as? DataCheck.Unusable)?.let { throw ImportedDataException(it.problem, it.detail) }
        return target.tx {
            read.rows.entries.sumOf { (t, r) ->
                val left = target.query("SELECT count(*) FROM ${SchemaSql.quote(t)}").rows.single().single() as Long
                if (left != 0L) throw ImportedDataException(DataProblem.CopyFailed, "table $t of the new mini app is not empty")
                val cols = r.columns + "_source"
                val insert = "INSERT INTO ${SchemaSql.quote(t)} (${cols.joinToString(", ") { SchemaSql.quote(it) }}) " +
                    "VALUES (${r.columns.joinToString(", ") { "?" }}, 'import')"
                r.rows.forEach { target.exec(insert, it) }
                r.rows.size
            }
        }
    }

    private fun read(file: File, m: MiniAppManifest, opener: SqlOpener): Read = try {
        opener.open(file, false).use { inspect(it, m) }
    } catch (e: ImportedDataException) {
        Read(DataCheck.Unusable(e.problem, e.message.orEmpty()))
    } catch (e: Exception) {
        Read(DataCheck.Unusable(DataProblem.Unreadable, "not a readable SQLite database: ${e.message ?: e.javaClass.simpleName}"))
    }

    /** The columns to copy from this table in the list: In the internal columns, besides the sources, there are also columns for declarations. */
    private fun select(table: String, decl: TableDecl): String {
        val cols = INTERNAL.keys.filter { it != "_source" } + decl.columns.keys
        return "SELECT ${cols.joinToString(", ") { SchemaSql.quote(it) }} FROM ${SchemaSql.quote(table)} ORDER BY _id"
    }

    private fun inspect(db: SqlDb, m: MiniAppManifest): Read {
        fun bad(p: DataProblem, detail: String) = Read(DataCheck.Unusable(p, detail))
        val ok = db.query("PRAGMA quick_check", timeoutMs = TIMEOUT_MS).rows.firstOrNull()?.firstOrNull()
        if (ok != "ok") return bad(DataProblem.Damaged, "the database is damaged")
        val master = db.query("SELECT name, type, sql FROM sqlite_master", timeoutMs = TIMEOUT_MS).rows
            .associate { (it[0] as? String) to (it[1] as? String to it[2] as? String) }
        val counts = LinkedHashMap<String, Int>()
        val rows = LinkedHashMap<String, SqlRows>()
        val tally = Tally()
        for ((table, decl) in m.tables) {
            val (type, sql) = master[table] ?: return bad(DataProblem.MissingTable, "table $table is missing")
            // Views and virtual tables will run from other people's content (recursive queries, extension modules), and only recognize regular tables
            if (type != "table" || sql.orEmpty().trimStart().startsWith("CREATE VIRTUAL", ignoreCase = true)) {
                return bad(DataProblem.NotPlainTable, "$table is not a plain table")
            }
            val q = SchemaSql.quote(table)
            val physical = db.query("PRAGMA table_info($q)", timeoutMs = TIMEOUT_MS).let { r ->
                val name = r.columns.indexOf("name")
                val ty = r.columns.indexOf("type")
                r.rows.associate { it[name] as String to (it[ty] as? String).orEmpty() }
            }
            val wanted = INTERNAL + decl.columns.mapValues { SchemaSql.sqlType(it.value.type) }
            wanted.forEach { (col, ty) ->
                if (!physical[col].equals(ty, ignoreCase = true)) return bad(DataProblem.ColumnMismatch, "$table.$col is missing or is not $ty")
            }
            val n = db.query("SELECT count(*), count(DISTINCT _id) FROM $q", timeoutMs = TIMEOUT_MS).rows.single()
            if (n[0] != n[1]) return bad(DataProblem.RepeatedId, "$table has repeated _id values")
            val r = db.query(select(table, decl), timeoutMs = TIMEOUT_MS)
            val kept = r.rows.mapNotNull { clean(table, decl, r.columns, it, tally) }
            rows[table] = r.copy(rows = kept)
            counts[table] = kept.size
        }
        return Read(DataCheck.Usable(counts, tally.nulled, tally.skipped), rows)
    }

    /** Count of empty values and skipped rows. */
    private class Tally {
        var nulled = 0
        var skipped = 0
    }

    /**
     * Each value in a row is repeated with the same set of writes ([Values.fromStored]), returning the value to be written to the new library, and returning null when skipping the entire line.
     * `_id` Not 1.. [MAX_ID] integers are not used as a whole (thrown); If the internal timestamp is not an integer, leave it blank; Leave blank when declared columns do not match,
     * If a required column does not match, skip that row (leave the column blank in that row and do not count).
     */
    private fun clean(table: String, decl: TableDecl, columns: List<String>, row: List<Any?>, tally: Tally): List<Any?>? {
        var nulled = 0
        var skip = false
        val out = columns.mapIndexed { i, col ->
            val v = row[i]
            when (col) {
                "_id" -> (v as? Long)?.takeIf { it in 1..MAX_ID }
                    ?: throw ImportedDataException(DataProblem.WrongValue, "$table._id $v is not an integer in 1..$MAX_ID")
                "_created", "_updated" -> if (v == null || v is Long) v else null.also { nulled++ }
                else -> {
                    val d = decl.columns.getValue(col)
                    Values.fromStored(col, d, v).getOrElse {
                        if (d.required) skip = true else nulled++
                        null
                    }
                }
            }
        }
        if (skip) {
            tally.skipped++
            return null
        }
        tally.nulled += nulled
        return out
    }
}
