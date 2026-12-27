package com.wangzan101.ultronpro.core.miniapp

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/** The meta.json in the package: [format] is the package format version, [lib] is the component library version, [note] is the change description, and [withData] indicates the data.db is included. */
@Serializable
data class PackageMeta(val format: Int = 1, val ultronproVersion: String, val lib: Int, val note: String, val withData: Boolean)

/** The entire contents of a package; [files] is the file and icon.png under ui/, scripts/ (relative path → bytes), and [data] is the data.db. */
data class PackageContent(val manifest: MiniAppManifest, val files: Map<String, ByteArray>, val meta: PackageMeta, val data: ByteArray?)

/**
 * The result of installing a package (import page, computer importing via MCP on the same path): [outcome] is the result of the saver; When the package contains data, [dataRows] is the number of rows copied in,
 * [dataError] is the reason the data is unusable (at this point, the app is still installed, just empty; English details are only included in the log).
 */
data class InstallResult(val outcome: SaveOutcome, val dataRows: Int? = null, val dataError: DataProblem? = null)

/** Why can't the package be stored: The interface provides local language according to its description. */
enum class PackageProblem {
    /** Not a qualified package (zip is broken, entry is incorrect, manifest or meta is unreadable, etc.). */
    Invalid,

    /** The package itself or after being unpacked exceeds 5 MB. */
    TooLarge,

    /** The package format is newer than this version of ULTRON-PRO. */
    NewerFormat,

    /** This address is not allowed to be opened from here (used in the application layer). */
    NotAllowed,

    /** Didn't get the package (for the application layer). */
    Empty,
}

/** Package read failed; [problem] Give the interface, the message only includes English details in the log. */
class PackageException(message: String, val problem: PackageProblem = PackageProblem.Invalid) : Exception(message)

/**
 * The .ultronproapp package for sharing (Design Draft §12): a zip containing app.json, meta.json, ui/..., scripts/..., icon.png, and data.db when containing data.
 * Package reading deals with files provided by others: path checks one by one, limits are set on the actual number of bytes and files, and any part fails without any part of the extraction.
 */
object MiniAppPackage {
    const val MAX_BYTES = 5L * 1024 * 1024
    const val MAX_FILES = 200
    const val FORMAT = 1

    private const val APP_JSON = "app.json"
    private const val META_JSON = "meta.json"
    private const val ICON = "icon.png"
    private const val DATA_DB = "data.db"
    private val DIRS = listOf("ui/", "scripts/")
    private val TOP_FILES = setOf(APP_JSON, META_JSON, ICON, DATA_DB)

    /** meta.json First check the format version, then parse according to the current format; Unrecognized keys do not report errors; the format version is responsible for control. */
    private val META_CODEC = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    /**
     * Pack. Fixed entry order (app.json, meta.json, icon.png, ui/ and scripts/ sorted by path, data.db last),
     * The time is always written as the same value, so the same content is typed in the same bytes. Bound items must first be cleared with [stripBindings], then written as is here.
     */
    fun export(content: PackageContent): ByteArray {
        content.files.keys.forEach { p -> fileIssue(p)?.let { throw IllegalArgumentException("bad file path \"$p\": $it") } }
        require(content.meta.withData == (content.data != null)) { "meta.withData must match whether data is given" }
        val entries = buildList {
            add(APP_JSON to MiniAppJson.encodeToString(MiniAppManifest.serializer(), content.manifest).toByteArray())
            add(META_JSON to META_CODEC.encodeToString(PackageMeta.serializer(), content.meta).toByteArray())
            content.files[ICON]?.let { add(ICON to it) }
            content.files.filterKeys { it != ICON }.toSortedMap().forEach { (p, b) -> add(p to b) }
            content.data?.let { add(DATA_DB to it) }
        }
        // A fixed moment converted to local time zone, written as DOS time, is 2000-01-01 00:00 in any time zone, without extended timestamps
        val fixedTime = LocalDateTime.of(2000, 1, 1, 0, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            entries.forEach { (name, bytes) ->
                zip.putNextEntry(ZipEntry(name).apply { time = fixedTime })
                zip.write(bytes)
                zip.closeEntry()
            }
        }
        return out.toByteArray()
    }

    /** Read a bag given by someone else. Any failed checks return failure (message indicating something is wrong), and no halfway through reading is returned. */
    fun read(bytes: ByteArray): Result<PackageContent> = try {
        Result.success(readChecked(bytes))
    } catch (e: PackageException) {
        Result.failure(e)
    } catch (e: Exception) {
        // Zip structure is broken (ZipException, EOF, name not valid UTF-8, etc.)
        Result.failure(PackageException("not a valid package: ${e.message ?: e.javaClass.simpleName}"))
    }

    /** Clear bindings related to local devices: each notification data source app. Nothing else moved. */
    fun stripBindings(m: MiniAppManifest): MiniAppManifest = m.copy(
        feeds = m.feeds.map { f ->
            val n = f.on.notification ?: return@map f
            f.copy(on = f.on.copy(notification = n.copy(apps = emptyList())))
        },
    )

    /**
     * Export [db] as a library that can be included in the package [target] (cannot already exist): first checkpoint, then VACUUM INTO,
     * Then use [opener] to open the copy, delete the _source of _ultronpro_log and each user table, replace them with import, _ultronpro_meta, and remove log-related records.
     * Finally, organize the content so that the deleted content doesn't stay on the idle page. The original treasury remained untouched.
     */
    fun exportData(db: SqlDb, target: File, opener: SqlOpener) {
        db.checkpoint()
        db.vacuumInto(target)
        opener.open(target, false).use { copy ->
            copy.tx {
                copy.exec("DROP TABLE IF EXISTS _ultronpro_log")
                userTables(copy).forEach { t ->
                    val hasSource = copy.query("PRAGMA table_info(${SchemaSql.quote(t)})").rows.any { it[1] == "_source" }
                    if (hasSource) copy.exec("UPDATE ${SchemaSql.quote(t)} SET _source = 'import'")
                }
                copy.exec(
                    "DELETE FROM _ultronpro_meta WHERE key LIKE 'undone:%' OR key = 'batch_high' OR key LIKE ?",
                    listOf(BatchNumbers.TABLE_DROP_PREFIX + "%"),
                )
            }
            copy.exec("VACUUM")
            copy.checkpoint()
        }
    }

    /** User tables: all tables except internal tables starting with _ultronpro_ and system tables starting with sqlite_. */
    private fun userTables(db: SqlDb): List<String> = db.query(
        "SELECT name FROM sqlite_master WHERE type = 'table' AND name NOT LIKE '\\_ultronpro\\_%' ESCAPE '\\' " +
            "AND name NOT LIKE 'sqlite\\_%' ESCAPE '\\' ORDER BY name",
    ).rows.map { it.single() as String }

    private fun readChecked(bytes: ByteArray): PackageContent {
        if (bytes.size > MAX_BYTES) fail("package is larger than 5 MB", PackageProblem.TooLarge)
        val entries = LinkedHashMap<String, ByteArray>()
        val dirs = HashSet<String>()
        var total = 0L
        var count = 0
        ZipInputStream(bytes.inputStream()).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                val name = entry.name
                // Table of contents counts as entries: otherwise, tens of thousands of empty entries could fit into 5 MB
                if (++count > MAX_FILES) fail("package has more than $MAX_FILES entries")
                if (name in entries || name in dirs) fail("duplicate entry \"$name\"")
                if (entry.isDirectory) {
                    dirIssue(name)?.let { fail("bad entry \"$name\": $it") }
                    // Table of contents entries should not contain content. If you skip without reading, next time nextEntry will decompress all its data and not count it (a directory-type zip bomb);
                    // If you only try to read one byte, it will fail immediately
                    if (zip.read() >= 0) fail("directory entry \"$name\" has data")
                    dirs += name
                    continue
                }
                entryIssue(name)?.let { fail("bad entry \"$name\": $it") }
                val data = readLimited(zip, MAX_BYTES - total)
                total += data.size
                entries[name] = data
            }
        }
        val appJson = entries.remove(APP_JSON) ?: fail("missing app.json")
        val metaJson = entries.remove(META_JSON) ?: fail("missing meta.json")
        val manifest = parseManifest(appJson.toString(Charsets.UTF_8))
            .getOrElse { fail("app.json is not a valid manifest: ${it.message}") }
        val meta = parseMeta(metaJson)
        val data = entries.remove(DATA_DB)
        if (meta.withData && data == null) fail("meta.json says withData but data.db is missing")
        if (!meta.withData && data != null) fail("data.db is present but meta.json says withData is false")
        return PackageContent(manifest, entries, meta, data)
    }

    private fun parseMeta(bytes: ByteArray): PackageMeta {
        val obj = runCatching { META_CODEC.parseToJsonElement(bytes.toString(Charsets.UTF_8)).jsonObject }
            .getOrElse { fail("meta.json is not a JSON object") }
        val format = obj["format"]?.let { e -> runCatching { e.jsonPrimitive.int }.getOrElse { fail("meta.json format is not a number") } } ?: FORMAT
        if (format < 1) fail("meta.json format $format is not valid")
        if (format > FORMAT) {
            fail("package format $format is newer than this version of ULTRON-PRO supports ($FORMAT); update ULTRON-PRO to import it", PackageProblem.NewerFormat)
        }
        return runCatching { META_CODEC.decodeFromJsonElement(PackageMeta.serializer(), obj) }
            .getOrElse { fail("meta.json is invalid: ${it.message}") }
    }

    /**
     * Read all bytes from the current entry, up to [budget] bytes; If you go over, you fail. Based on the actual extracted bytes, I don't trust the size written in the article header.
     */
    private fun readLimited(input: InputStream, budget: Long): ByteArray {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        var read = 0L
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            read += n
            if (read > budget) fail("package unpacks to more than 5 MB", PackageProblem.TooLarge)
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }

    /** What is wrong with the path of a file entry in the package? null means yes. */
    private fun entryIssue(name: String): String? = when {
        name in TOP_FILES -> null
        else -> fileIssue(name)
    }

    /** Path rules for files and icon.png under ui/, scripts/: Continue the version directory rules [MiniAppStore.pathIssue], then specify the top-level location. */
    private fun fileIssue(path: String): String? {
        if (path == ICON) return null
        MiniAppStore.pathIssue(path)?.let { return it }
        return if (DIRS.any { path.startsWith(it) }) null else "only app.json, meta.json, icon.png, data.db, ui/ and scripts/ are allowed"
    }

    /** Directory entries can only be ui/, scripts/, or compliant subdirectories under them. */
    private fun dirIssue(name: String): String? {
        val path = name.removeSuffix("/")
        if ("$path/" in DIRS) return null
        MiniAppStore.pathIssue(path)?.let { return it }
        return if (DIRS.any { path.startsWith(it) }) null else "only ui/ and scripts/ directories are allowed"
    }

    private fun fail(message: String, problem: PackageProblem = PackageProblem.Invalid): Nothing = throw PackageException(message, problem)
}
