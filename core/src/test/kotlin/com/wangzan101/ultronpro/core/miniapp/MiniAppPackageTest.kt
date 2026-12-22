package com.wangzan101.ultronpro.core.miniapp

import com.wangzan101.ultronpro.core.miniapp.MiniAppSamples.LEDGER_HTML
import com.wangzan101.ultronpro.core.miniapp.MiniAppSamples.LEDGER_JSON
import com.wangzan101.ultronpro.core.miniapp.MiniAppSamples.PARCEL_JSON
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.time.ZoneOffset
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/** Export and read the .ultronproapp package (design draft §12.1, §12.2). */
class MiniAppPackageTest {
    @get:Rule val tmp = TemporaryFolder()

    private val ledger = parseManifest(LEDGER_JSON).getOrThrow()
    private val meta = PackageMeta(ultronproVersion = "1.2.3", lib = 1, note = "First edition", withData = false)
    private val files = mapOf(
        "ui/index.html" to LEDGER_HTML.toByteArray(),
        "ui/style.css" to "body{}".toByteArray(),
        "scripts/sum.js" to "return 1".toByteArray(),
        "icon.png" to byteArrayOf(1, 2, 3),
    )
    private val appJson = MiniAppJson.encodeToString(MiniAppManifest.serializer(), ledger).toByteArray()
    private val metaJson = MiniAppJson.encodeToString(PackageMeta.serializer(), meta).toByteArray()

    /** Manually assemble a zip in the given order to create various bad packages. */
    private fun zip(vararg entries: Pair<String, ByteArray>): ByteArray = ByteArrayOutputStream().also { out ->
        ZipOutputStream(out).use { z ->
            entries.forEach { (name, bytes) ->
                z.putNextEntry(ZipEntry(name))
                z.write(bytes)
                z.closeEntry()
            }
        }
    }.toByteArray()

    private fun valid(vararg extra: Pair<String, ByteArray>) = zip("app.json" to appJson, "meta.json" to metaJson, *extra)

    /** Unable to read, the main category of the reason is [problem] (according to the interface), and [messagePart] is mentioned in the English details (only entered in the log). */
    private fun assertRejected(bytes: ByteArray, messagePart: String, problem: PackageProblem = PackageProblem.Invalid) {
        val r = MiniAppPackage.read(bytes)
        assertTrue("expected failure, got $r", r.isFailure)
        val e = r.exceptionOrNull() as PackageException
        val msg = e.message.orEmpty()
        assertTrue("message \"$msg\" should mention \"$messagePart\"", messagePart in msg)
        assertEquals(msg, problem, e.problem)
    }

    /** Replace all [from] in zip bytes with [to] of equal length (local headers and names in the central directory are replaced together). */
    private fun sameNames(bytes: ByteArray, from: String, to: String): ByteArray {
        require(from.length == to.length)
        return String(bytes, Charsets.ISO_8859_1).replace(from, to).toByteArray(Charsets.ISO_8859_1)
    }

    private fun entryNames(bytes: ByteArray): List<String> = ZipInputStream(bytes.inputStream()).use { z ->
        generateSequence { z.nextEntry }.map { it.name }.toList()
    }

    @Test fun roundTripWithoutData() {
        val bytes = MiniAppPackage.export(PackageContent(ledger, files, meta, null))
        val back = MiniAppPackage.read(bytes).getOrThrow()

        assertEquals(ledger, back.manifest)
        assertEquals(meta, back.meta)
        assertNull(back.data)
        assertEquals(files.keys, back.files.keys)
        files.forEach { (p, b) -> assertArrayEquals(p, b, back.files.getValue(p)) }
        // Order fixed: app.json, meta.json, icon.png, ui/ and scripts/
        assertEquals(listOf("app.json", "meta.json", "icon.png", "scripts/sum.js", "ui/index.html", "ui/style.css"), entryNames(bytes))
        // Same bytes (fixed file time, fixed order) as input
        assertArrayEquals(bytes, MiniAppPackage.export(PackageContent(ledger, files.entries.reversed().associate { it.toPair() }, meta, null)))
    }

    @Test fun roundTripWithData() {
        val dbFile = tmp.root.resolve("live.db")
        JdbcOpener.open(dbFile, false).use { db ->
            SchemaSql.init(db, ledger)
            val engine = ActionEngine(db, ledger, { 1_800_000_000_000L }, ZoneOffset.UTC)
            repeat(3) { i -> engine.run("add", buildJsonObject { put("amount", 10 + i) }, "user") }
            engine.run("add", buildJsonObject { put("amount", 99) }, "feed:sms")
            val last = engine.run("add", buildJsonObject { put("amount", 7) }, "mcp") as ActionResult.Wrote
            // Withdrawal of:_ultronpro_meta Stay in. undone:<Batch>And... batch_high
            assertTrue(engine.undo(last.batch, "user") is ActionResult.Wrote)
            assertTrue(db.query("SELECT 1 FROM _ultronpro_meta WHERE key LIKE 'undone:%'").total > 0)
            BatchNumbers.recordTableDrop(db, "old_table")

            val copy = tmp.root.resolve("export.db")
            MiniAppPackage.exportData(db, copy, JdbcOpener)

            // The vault is intact
            assertEquals(1, db.query("SELECT 1 FROM sqlite_master WHERE name = '_ultronpro_log'").total)
            assertTrue(db.query("SELECT count(*) FROM _ultronpro_log").rows.single().single() as Long > 0)

            val data = copy.readBytes()
            val bytes = MiniAppPackage.export(PackageContent(ledger, files, meta.copy(withData = true), data))
            assertEquals("data.db", entryNames(bytes).last())
            val back = MiniAppPackage.read(bytes).getOrThrow()
            assertTrue(back.meta.withData)
            assertArrayEquals(data, back.data)

            val imported = tmp.root.resolve("imported.db").also { it.writeBytes(back.data!!) }
            JdbcOpener.open(imported, true).use { idb ->
                assertEquals(0, idb.query("SELECT 1 FROM sqlite_master WHERE name = '_ultronpro_log'").total)
                assertEquals(4L, idb.query("SELECT count(*) FROM entries").rows.single().single())
                assertEquals(listOf("import"), idb.query("SELECT DISTINCT _source FROM entries").rows.map { it.single() })
                assertEquals(
                    listOf(listOf("schema_version", "1")),
                    idb.query("SELECT key, value FROM _ultronpro_meta ORDER BY key").rows,
                )
            }
        }
    }

    @Test fun exportedDataLeavesNoTraceOfTheLog() {
        val dbFile = tmp.root.resolve("live.db")
        JdbcOpener.open(dbFile, false).use { db ->
            SchemaSql.init(db, ledger)
            val engine = ActionEngine(db, ledger, { 1_800_000_000_000L }, ZoneOffset.UTC)
            engine.run("add", buildJsonObject { put("amount", 5); put("note", "SECRET-NOTE-IN-LOG") }, "ultronpro:run-77")
            engine.run("remove", buildJsonObject { put("_id", 1) }, "user")
            val copy = tmp.root.resolve("export.db")
            MiniAppPackage.exportData(db, copy, JdbcOpener)
            val text = String(copy.readBytes(), Charsets.ISO_8859_1)
            // Deleted lines only remain in logs; log tables are deleted, libraries are re-organized, and they should not have been marked with source in the file
            assertFalse("SECRET-NOTE-IN-LOG" in text)
            assertFalse("ultronpro:run-77" in text)
            assertFalse(tmp.root.resolve("export.db-wal").let { it.exists() && it.length() > 0 })
        }
    }

    @Test fun bindingsAreStripped() {
        val parcel = parseManifest(PARCEL_JSON).getOrThrow()
        val bound = parcel.copy(
            feeds = parcel.feeds.map { f ->
                f.on.notification?.let { n -> f.copy(on = f.on.copy(notification = n.copy(apps = listOf("com.example.express")))) } ?: f
            },
        )
        assertTrue(bound.feeds.any { it.on.notification?.apps?.isNotEmpty() == true })

        val stripped = MiniAppPackage.stripBindings(bound)
        assertTrue(stripped.feeds.all { it.on.notification?.apps.isNullOrEmpty() })
        // Just keep it clear, apps. Nothing else is moving
        assertEquals(bound.feeds.map { it.on.notification?.match }, stripped.feeds.map { it.on.notification?.match })
        assertEquals(parcel, stripped)
        // Time, web pages, no bounds. Keep them as they are
        assertEquals(ledger.copy(feeds = ledger.feeds.map { f -> f.copy(on = f.on.copy(notification = f.on.notification?.copy(apps = emptyList()))) }), MiniAppPackage.stripBindings(ledger))
    }

    @Test fun packageWithTraversalIsRejected() {
        val x = "x".toByteArray()
        assertRejected(valid("../evil.txt" to x), "../evil.txt")
        assertRejected(valid("ui/../../evil.txt" to x), "..")
        assertRejected(valid("/etc/passwd" to x), "/etc/passwd")
        assertRejected(valid("ui\\..\\evil.txt" to x), "ui\\..\\evil.txt")
        assertRejected(valid("notes.txt" to x), "notes.txt")
        assertRejected(valid("ui//x.html" to x), "ui//x.html")
        // ZipOutputStream does not allow entries with duplicate names to be written: first write two different names of equal length, and then change the names in the bytes to be the same
        assertRejected(sameNames(valid("ui/a.html" to x, "ui/b.html" to x), "ui/b.html", "ui/a.html"), "duplicate")
        assertRejected(sameNames(valid("app.jsoX" to x), "app.jsoX", "app.json"), "duplicate")
        // The directory entry can be available, as long as it is in the permitted position
        assertTrue(MiniAppPackage.read(valid("ui/" to ByteArray(0), "ui/index.html" to x)).isSuccess)
        assertRejected(valid("etc/" to ByteArray(0)), "etc/")
    }

    @Test fun oversizedPackageIsRejected() {
        // The 6 MB all-zero file is only a few KB after compression, depending on the actual number of decompressed bytes.
        val bomb = valid("ui/zeros.bin" to ByteArray(6 * 1024 * 1024))
        assertTrue(bomb.size < 100 * 1024)
        assertRejected(bomb, "5 MB", PackageProblem.TooLarge)
        // It's the same thing when you split up a few files
        val parts = (1..3).map { "ui/part$it.bin" to ByteArray(2 * 1024 * 1024) }.toTypedArray()
        assertRejected(valid(*parts), "5 MB", PackageProblem.TooLarge)
        // It's not perfect
        assertTrue(MiniAppPackage.read(valid("ui/ok.bin" to ByteArray(4 * 1024 * 1024))).isSuccess)
    }

    @Test fun tooManyFilesIsRejected() {
        // Each entry counts: app.json, meta.json, directory
        val ok = listOf("ui/" to ByteArray(0)) + (1..MiniAppPackage.MAX_FILES - 3).map { "ui/f$it.txt" to "a".toByteArray() }
        assertTrue(MiniAppPackage.read(valid(*ok.toTypedArray())).isSuccess)
        val tooMany = ok + ("ui/one-more.txt" to "a".toByteArray())
        assertRejected(valid(*tooMany.toTypedArray()), "200")
        // Only directory entries are blocked: an empty 201 directory
        val dirs = (1..MiniAppPackage.MAX_FILES + 1).map { "ui/d$it/" to ByteArray(0) }
        assertRejected(zip(*dirs.toTypedArray()), "200")
    }

    @Test fun directoryEntryCarryingDataIsRejected() {
        // The name is the compliance catalogue, but it's stuck in it
        val bomb = valid("ui/d0/" to ByteArray(6 * 1024 * 1024))
        assertTrue(bomb.size < 100 * 1024)
        assertRejected(bomb, "ui/d0/")
        // Not even if there's only one byte
        assertRejected(valid("ui/d1/" to byteArrayOf(0)), "has data")
    }

    @Test fun requiredEntriesAndMetaAreChecked() {
        assertRejected(zip("meta.json" to metaJson), "app.json")
        assertRejected(zip("app.json" to appJson), "meta.json")
        assertRejected(zip("app.json" to "{not json".toByteArray(), "meta.json" to metaJson), "app.json")
        assertRejected(zip("app.json" to appJson, "meta.json" to "{}".toByteArray()), "meta.json")
        val future = """{"format":2,"ultronproVersion":"9","lib":3,"note":"","withData":false,"extra":1}""".toByteArray()
        assertRejected(zip("app.json" to appJson, "meta.json" to future), "newer", PackageProblem.NewerFormat)
        // withData and data.db must match
        assertRejected(valid("data.db" to byteArrayOf(1)), "data.db")
        val withData = MiniAppJson.encodeToString(PackageMeta.serializer(), meta.copy(withData = true)).toByteArray()
        assertRejected(zip("app.json" to appJson, "meta.json" to withData), "data.db")
        assertRejected("not a zip at all".toByteArray(), "app.json")
    }

    @Test fun exportRefusesFilesOutsideThePackageLayout() {
        assertThrows(IllegalArgumentException::class.java) {
            MiniAppPackage.export(PackageContent(ledger, mapOf("notes.txt" to byteArrayOf(1)), meta, null))
        }
        assertThrows(IllegalArgumentException::class.java) {
            MiniAppPackage.export(PackageContent(ledger, files, meta.copy(withData = true), null))
        }
    }
}
