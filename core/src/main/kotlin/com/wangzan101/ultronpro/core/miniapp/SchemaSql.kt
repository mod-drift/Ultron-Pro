package com.wangzan101.ultronpro.core.miniapp

/**
 * SQL for table creation. Table and column names have been restricted by [ManifestCheck] to lowercase alphanumeric underscores,
 * But keywords like order and group are also compliant, so always use double quotes.
 */
object SchemaSql {
    /** The first internal column of each user table (Design Draft §6.3). */
    private const val INTERNAL_COLUMNS =
        "_id INTEGER PRIMARY KEY AUTOINCREMENT, _created INTEGER, _updated INTEGER, _source TEXT"

    /** SQL type of the column. required is not written as NOT NULL: Validation is performed in the action so migration won't fail due to old data. */
    fun sqlType(type: ColType): String = when (type) {
        ColType.text, ColType.date, ColType.enum, ColType.json, ColType.file -> "TEXT"
        ColType.number -> "REAL"
        ColType.money, ColType.bool, ColType.time, ColType.ref -> "INTEGER"
    }

    fun quote(name: String): String = "\"" + name.replace("\"", "\"\"") + "\""

    /** A user table CREATE TABLE: internal columns first, then declared columns in the order in the list. Execution will cause errors when the table already exists (migration relies on this discovery residue). */
    fun createTable(name: String, t: TableDecl): String {
        val cols = t.columns.entries.joinToString("") { (col, decl) -> ", ${quote(col)} ${sqlType(decl.type)}" }
        return "CREATE TABLE ${quote(name)} ($INTERNAL_COLUMNS$cols)"
    }

    /**
     * Internal tables: _ultronpro_log are changes recorded (one batch per action, batch sorted by seq; op is insert|update|delete,
     * old/new is the JSON of the affected field in the row), _ultronpro_meta the key value (e.g., schema_version).
     */
    fun internalTables(): List<String> = listOf(
        "CREATE TABLE IF NOT EXISTS _ultronpro_log (batch INTEGER, seq INTEGER, at INTEGER, action TEXT, source TEXT, " +
            "tbl TEXT, row INTEGER, op TEXT, old TEXT, new TEXT, PRIMARY KEY(batch, seq))",
        "CREATE TABLE IF NOT EXISTS _ultronpro_meta (key TEXT PRIMARY KEY, value TEXT)",
    )

    /** Create internal tables and all user tables in the list; skip existing ones; schema_version Only writes as 1 if not yet and does not override the migrated value. */
    fun init(db: SqlDb, m: MiniAppManifest) = db.tx {
        internalTables().forEach { db.exec(it) }
        val existing = db.query("SELECT name FROM sqlite_master WHERE type = 'table'").rows.map { it.single() as String }.toSet()
        m.tables.filterKeys { it !in existing }.forEach { (name, t) -> db.exec(createTable(name, t)) }
        db.exec("INSERT OR IGNORE INTO _ultronpro_meta (key, value) VALUES ('schema_version', '1')")
    }
}
