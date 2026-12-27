package com.wangzan101.ultronpro.core.miniapp

import java.time.ZoneId

/** In the manifest patch, the column [1] in the move:[table] table has been renamed to [to]. Rename the migration accordingly, no guesswork. */
data class Rename(val table: String, val from: String, val to: String)

/** A step in migration. */
sealed interface SchemaStep {
    data class AddTable(val name: String, val decl: TableDecl) : SchemaStep

    /** ALTER TABLE … ADD COLUMN； Fill the old row with the default constant value. */
    data class AddColumn(val table: String, val column: String, val decl: ColumnDecl) : SchemaStep

    /** Create a new table → Copy data → Delete old table → Rename. [renames] is the old column name → new column name, and [dropped] is the old column that is no longer retained. */
    data class Rebuild(val table: String, val decl: TableDecl, val renames: Map<String, String>, val dropped: List<String>) : SchemaStep

    data class DropTable(val name: String) : SchemaStep
}

/**
 * Any changes that may cause data loss should be asked first with the user. [what] is a form such as `entries.note`, `entries`, `entries.amount type money→text`,
 * 'entries.category values - snacks'; [rowsWithValue] is the number of affected rows.
 */
data class Destructive(val what: String, val rowsWithValue: Int)

data class SchemaPlan(val steps: List<SchemaStep>, val destructive: List<Destructive>)

/**
 * Differences in table structure between the old and new lists (Design Draft §11.3). Automatic migration of table and column additions; Deleting columns, tables, changing types, and deleting enumerations are recorded as [Destructive];
 * Required fields, select fill, enumerate, add value, and change default values without touching them in the database. System SQLite does not have DROP COLUMN or RENAME COLUMN; renaming, deleting columns, and changing types all rebuild the table.
 */
object SchemaDiff {
    private val INTERNAL_COLUMNS = listOf("_id", "_created", "_updated", "_source")

    /**
     * Calculate the steps to be taken from [old] to [[new] and the data to be lost (the number of rows is now checked from [[[[2]]). [renames] Throws IllegalArgumentException when pointing to a non-existent table or column.
     * If the database still has tables or columns not listed (which happens after reverting to a subset structure), you need to add the table or column with the same name and rebuild it, and the old data will be returned.
     */
    fun plan(old: MiniAppManifest, new: MiniAppManifest, renames: List<Rename>, db: SqlDb): SchemaPlan {
        val byTable = renames.filter { it.from != it.to }.groupBy { it.table }
        byTable.forEach { (table, list) -> checkRenames(old, new, table, list) }
        val steps = mutableListOf<SchemaStep>()
        val destructive = mutableListOf<Destructive>()
        new.tables.forEach { (name, decl) ->
            val physical = columnTypes(db, name)
            val oldDecl = old.tables[name]
            if (oldDecl == null) {
                steps += if (physical.isEmpty()) SchemaStep.AddTable(name, decl) else SchemaStep.Rebuild(name, decl, emptyMap(), emptyList())
                return@forEach
            }
            val tableRenames = byTable[name].orEmpty().associate { it.from to it.to }
            val renamedFrom = tableRenames.entries.associate { (from, to) -> to to from }
            val sources = mutableSetOf<String>()
            val added = mutableListOf<String>()
            var typeChanged = false
            decl.columns.forEach { (col, d) ->
                val source = renamedFrom[col] ?: col.takeIf { it in oldDecl.columns && it !in tableRenames }
                if (source == null) {
                    added += col
                    return@forEach
                }
                sources += source
                val was = oldDecl.columns.getValue(source)
                when {
                    was.type != d.type -> {
                        typeChanged = true
                        destructive += Destructive("$name.$col type ${was.type}→${d.type}", countNotNull(db, name, source))
                    }
                    d.type == ColType.enum -> {
                        val removed = was.values.filter { it !in d.values }
                        if (removed.isNotEmpty()) {
                            destructive += Destructive("$name.$col values " + removed.joinToString(" ") { "-$it" }, countIn(db, name, source, removed))
                        }
                    }
                }
            }
            // If the old column is not taken over by any column in the new table, it is deleted: this includes renaming other columns to their own names or overwriting their original values.
            // After reverting, the hidden columns left in the database were renamed and taken over by the name, so they will still be lost
            val dropped = oldDecl.columns.keys.filter { it !in sources } +
                physical.keys.filter { it !in oldDecl.columns && it in renamedFrom }
            dropped.forEach { destructive += Destructive("$name.$it", countNotNull(db, name, it)) }
            val leftover = added.any { it in physical }
            if (tableRenames.isNotEmpty() || dropped.isNotEmpty() || typeChanged || leftover) {
                steps += SchemaStep.Rebuild(name, decl, tableRenames, dropped)
            } else {
                added.forEach { steps += SchemaStep.AddColumn(name, it, decl.columns.getValue(it)) }
            }
        }
        old.tables.keys.filter { it !in new.tables }.forEach { name ->
            steps += SchemaStep.DropTable(name)
            destructive += Destructive(name, count(db, "SELECT count(*) FROM ${SchemaSql.quote(name)}"))
        }
        return SchemaPlan(steps, destructive)
    }

    /**
     * Complete all steps of [plan] in a transaction and increment the schema_version of _ultronpro_meta by 1; any step thrown will roll back the whole process,
     * Leave no half of the '<Table>__new'. [db] must have already been [SchemaSql.init]. Local time in the default value is interpreted as [zone].
     */
    fun apply(db: SqlDb, plan: SchemaPlan, zone: ZoneId = ZoneId.systemDefault()) {
        if (plan.steps.isEmpty()) return
        db.tx {
            plan.steps.forEach { step ->
                when (step) {
                    is SchemaStep.AddTable -> db.exec(SchemaSql.createTable(step.name, step.decl))
                    is SchemaStep.AddColumn -> {
                        val t = SchemaSql.quote(step.table)
                        val c = SchemaSql.quote(step.column)
                        db.exec("ALTER TABLE $t ADD COLUMN $c ${SchemaSql.sqlType(step.decl.type)}")
                        backfill(step.decl, zone)?.let { db.exec("UPDATE $t SET $c = ?", listOf(it)) }
                    }
                    is SchemaStep.Rebuild -> rebuild(db, step, zone)
                    is SchemaStep.DropTable -> {
                        BatchNumbers.recordTableDrop(db, step.name)
                        db.exec("DROP TABLE ${SchemaSql.quote(step.name)}")
                    }
                }
            }
            db.exec("UPDATE _ultronpro_meta SET value = CAST(CAST(value AS INTEGER) + 1 AS TEXT) WHERE key = 'schema_version'")
        }
    }

    /**
     * Create '<Table>__new' → Copy the new type (internal columns as is) → Delete old table → Rename; The AUTOINCREMENT serial number is also added, and deleted _id will not be reused.
     * Columns that exist in the database, are not in the new list, have not been deleted or renamed (those left after reverting to the subset structure, Design Draft §11.4) are carried over together after the declared columns according to the original storage type.
     */
    private fun rebuild(db: SqlDb, step: SchemaStep.Rebuild, zone: ZoneId) {
        val table = step.table
        val tmp = "${table}__new"
        val physical = columnTypes(db, table)
        val renamedFrom = step.renames.entries.associate { (from, to) -> to to from }
        val exprs = INTERNAL_COLUMNS.map(SchemaSql::quote).toMutableList()
        val args = mutableListOf<Any?>()
        val sources = mutableSetOf<String>()
        step.decl.columns.forEach { (col, d) ->
            val source = renamedFrom[col] ?: col.takeIf { it in physical && it !in step.renames }
            source?.let(sources::add)
            val type = SchemaSql.sqlType(d.type)
            exprs += when {
                source == null -> "?".also { args += backfill(d, zone) }
                // If the storage type hasn't changed, copy as is, so CAST doesn't cut out old data (such as decimals in integer sequences).
                physical[source].equals(type, ignoreCase = true) -> SchemaSql.quote(source)
                else -> "CAST(${SchemaSql.quote(source)} AS $type)"
            }
        }
        val kept = physical.keys.filter {
            it !in INTERNAL_COLUMNS && it !in sources && it !in step.dropped && it !in step.decl.columns
        }
        exprs += kept.map(SchemaSql::quote)
        val targets = INTERNAL_COLUMNS + step.decl.columns.keys + kept
        db.exec(SchemaSql.createTable(tmp, step.decl))
        kept.forEach { db.exec("ALTER TABLE ${SchemaSql.quote(tmp)} ADD COLUMN ${SchemaSql.quote(it)} ${physical.getValue(it)}") }
        db.exec(
            "INSERT INTO ${SchemaSql.quote(tmp)} (${targets.joinToString(", ", transform = SchemaSql::quote)}) " +
                "SELECT ${exprs.joinToString(", ")} FROM ${SchemaSql.quote(table)}",
            args,
        )
        val seq = db.query("SELECT seq FROM sqlite_sequence WHERE name = ?", listOf(table)).rows.firstOrNull()?.single()
        db.exec("DROP TABLE ${SchemaSql.quote(table)}")
        db.exec("ALTER TABLE ${SchemaSql.quote(tmp)} RENAME TO ${SchemaSql.quote(table)}")
        if (seq != null) {
            db.exec("DELETE FROM sqlite_sequence WHERE name = ?", listOf(table))
            db.exec("INSERT INTO sqlite_sequence (name, seq) VALUES (?, ?)", listOf(table, seq))
        }
    }

    /**
     * Newly added column values to supplement old rows: Default constant values are converted according to [Values.defaultOf] (if invalid, discard and roll back the entire migration);
     * The default value that changes with the time of writing (the "now" and "today" of time, and the "today" of date, see [Values.defaultDependsOnNow]) refers to the moment (or day) of the write,
     * Old deeds are unknown, leaving emptiness without fabrication.
     */
    private fun backfill(d: ColumnDecl, zone: ZoneId): Any? {
        if (d.default == null || Values.defaultDependsOnNow(d, zone)) return null
        // The default value here is unrelated to "now," so nowMs is not used
        return Values.defaultOf(d, nowMs = 0L, zone = zone)
    }

    private fun checkRenames(old: MiniAppManifest, new: MiniAppManifest, table: String, list: List<Rename>) {
        val before = requireNotNull(old.tables[table]) { "rename: no table \"$table\" in the old manifest" }
        val after = requireNotNull(new.tables[table]) { "rename: no table \"$table\" in the new manifest" }
        list.forEach { r ->
            require(r.from in before.columns) { "rename $table.${r.from}: no such column in the old manifest" }
            require(r.to in after.columns) { "rename $table.${r.to}: no such column in the new manifest" }
        }
        require(list.map { it.from }.toSet().size == list.size) { "rename $table: a column is renamed twice" }
        require(list.map { it.to }.toSet().size == list.size) { "rename $table: two columns renamed to the same name" }
    }

    /** The SQL type declared by the column name → in the library is shown in the library; The table is empty when it does not exist. */
    private fun columnTypes(db: SqlDb, table: String): Map<String, String> =
        db.query("PRAGMA table_info(${SchemaSql.quote(table)})").let { r ->
            val name = r.columns.indexOf("name")
            val type = r.columns.indexOf("type")
            r.rows.associate { it[name] as String to it[type] as String }
        }

    private fun countNotNull(db: SqlDb, table: String, col: String) =
        count(db, "SELECT count(*) FROM ${SchemaSql.quote(table)} WHERE ${SchemaSql.quote(col)} IS NOT NULL")

    private fun countIn(db: SqlDb, table: String, col: String, values: List<String>) = count(
        db,
        "SELECT count(*) FROM ${SchemaSql.quote(table)} WHERE ${SchemaSql.quote(col)} IN (${values.joinToString(", ") { "?" }})",
        values,
    )

    private fun count(db: SqlDb, sql: String, args: List<Any?> = emptyList()): Int =
        (db.query(sql, args).rows.single().single() as Long).toInt()
}
