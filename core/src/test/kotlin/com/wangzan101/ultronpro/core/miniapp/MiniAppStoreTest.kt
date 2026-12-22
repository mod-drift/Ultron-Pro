package com.wangzan101.ultronpro.core.miniapp

import com.wangzan101.ultronpro.core.miniapp.MiniAppSamples.LEDGER_HTML
import com.wangzan101.ultronpro.core.miniapp.MiniAppSamples.LEDGER_JSON
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.time.ZoneOffset
import kotlin.random.Random

/** The file layout of the mini application (design draft §6.1), version and snapshot (§11.3), rollback (§11.4). */
class MiniAppStoreTest {
    @get:Rule val tmp = TemporaryFolder()

    private var now = 1_800_000_000_000L
    private val changes = mutableListOf<String>()
    private val store by lazy {
        MiniAppStore(tmp.root.resolve("miniapps"), JdbcOpener, { now }, Random(7)).also { s -> s.onChange = { changes += it } }
    }

    private val ledger = parseManifest(LEDGER_JSON).getOrThrow()
    private val entries = ledger.tables.getValue("entries")
    private val ui = mapOf("ui/index.html" to LEDGER_HTML.toByteArray())

    @After fun closeAll() = store.list().forEach { store.delete(it.id) }

    /** The entries table of the ledger is changed to the [f] modified column. */
    private fun ledgerWith(f: (MutableMap<String, ColumnDecl>) -> Unit): MiniAppManifest {
        val cols = LinkedHashMap(entries.columns).also(f)
        return ledger.copy(tables = ledger.tables + ("entries" to TableDecl(cols)))
    }

    private fun create() = store.create(ledger, ui, AppOrigin.Own, "conv-1")

    /** Change the manifest from the current version to [m], the migration plan is now finalized. */
    private fun commit(id: String, m: MiniAppManifest, note: String = "Change", files: Map<String, ByteArray> = ui): MiniAppEntry {
        val plan = SchemaDiff.plan(store.manifest(id), m, emptyList(), store.db(id))
        return store.commit(id, m, files, plan, note)
    }

    private fun add(id: String, amount: Int, note: String? = null) {
        val r = store.engine(id, ZoneOffset.UTC).run(
            "add",
            buildJsonObject { put("amount", amount); note?.let { put("note", it) } },
            "user",
        )
        assertTrue(r.toString(), r is ActionResult.Wrote)
    }

    private fun SqlDb.columns(table: String) = query("PRAGMA table_info(\"$table\")").let { r ->
        r.rows.map { it[r.columns.indexOf("name")] as String }
    }
    private fun SqlDb.tables() =
        query("SELECT name FROM sqlite_master WHERE type = 'table' AND name NOT LIKE 'sqlite_%' ORDER BY name").rows.map { it.single() as String }
    private fun SqlDb.rows(sql: String) = query(sql).rows

    private fun appDir(id: String) = tmp.root.resolve("miniapps/$id")
    private fun current(id: String) = appDir(id).resolve("current").readText().trim()

    @Test fun createWritesVersionOne() {
        val e = create()
        assertTrue(e.id, Regex("^[a-z0-9]+(-[a-z0-9]+)*-[0-9a-f]{4}$").matches(e.id))
        assertEquals(1, e.version)
        assertEquals("Account books", e.name)
        assertEquals(AppOrigin.Own, e.origin)
        assertEquals(now, e.createdMs)
        assertEquals("1", current(e.id))
        val v1 = appDir(e.id).resolve("versions/1")
        assertTrue(v1.resolve("app.json").isFile)
        assertArrayEquals(LEDGER_HTML.toByteArray(), v1.resolve("ui/index.html").readBytes())
        assertTrue(appDir(e.id).resolve("data/app.db").isFile)

        assertEquals(listOf(e), store.list())
        val index = tmp.root.resolve("miniapps/index.json").readText()
        assertTrue(index, e.id in index)
        // You can read it if you reopen it
        assertEquals(listOf(e), MiniAppStore(tmp.root.resolve("miniapps"), JdbcOpener, { now }).list())

        assertEquals(ledger, store.manifest(e.id))
        assertEquals(mapOf("ui/index.html" to LEDGER_HTML.toByteArray().size.toLong()), store.files(e.id))
        assertArrayEquals(LEDGER_HTML.toByteArray(), store.read(e.id, "ui/index.html"))
        assertNull(store.read(e.id, "ui/missing.html"))
        assertEquals(v1.canonicalFile, store.uiDir(e.id).canonicalFile)
        assertTrue("entries" in store.db(e.id).tables())
        assertEquals(listOf(VersionInfo(1, now, "")), store.versions(e.id))
        assertEquals(e.id, store.boundTo("conv-1"))
        assertNull(store.boundTo("conv-2"))
    }

    // Two small applications have different names: import, catalog, model, and name change, and name "2" is added to any road that has hit the previous one
    // The name on the list changed, and the model and the user saw the same name
    @Test fun namesStayDistinctOnEveryPath() {
        val a = create()
        val b = store.create(ledger, ui, AppOrigin.Imported, null)
        val c = store.create(ledger.copy(name = " Account books "), ui, AppOrigin.Own, null)
        assertEquals(listOf("Account books", "Account book (2)", "Account book (3)"), listOf(a, b, c).map { it.name })
        assertEquals("Account book (2)", store.manifest(b.id).name)
        // Change of name to another: add a name to the same; no bump to the same name; no bump to the same old book
        val d = store.create(ledger.copy(name = "Recording"), ui, AppOrigin.Own, null)
        assertEquals("Recording (2)", commit(c.id, ledger.copy(name = "Recording")).name.also { assertEquals(it, store.manifest(c.id).name) })
        store.delete(d.id)
        assertEquals("Account book (2)", commit(b.id, ledger.copy(name = "Account book (2)")).name)
        assertEquals("Recording", commit(a.id, ledger.copy(name = "Recording")).name)
        // The original name is empty
        assertEquals("Account books", commit(c.id, ledger).name)
    }

    /**
     * The front desk must make a small application list before each model adjustment (review E3): register for each read, create new, rename, change version, delete immediately reflected;
     * forUltronPro only reads the list once in the same version (if the list on the disk is damaged after reading, it will still be remembered); if it cannot be read, it will not be remembered. If it is repaired, it will be read next time.
     */
    @Test fun deskAppsReadsEachVersionsManifestOnce() {
        val desk = DeskApps(store)
        val a = create()
        assertEquals(listOf(ledger.forUltronPro), desk.list().map { it.forUltronPro })
        val appJson = tmp.root.resolve("miniapps/${a.id}/versions/1/app.json")
        val good = appJson.readText()
        appJson.writeText("It's broken")
        assertEquals(listOf(ledger.forUltronPro), desk.list().map { it.forUltronPro })
        // New DeskApps, not written: Can't read less forUltronPro, name in line; next time you read it, you'll read it
        val fresh = DeskApps(store)
        assertEquals(listOf(a.name to ""), fresh.list().map { it.name to it.forUltronPro })
        appJson.writeText(good)
        assertEquals(listOf(ledger.forUltronPro), fresh.list().map { it.forUltronPro })
        // Changed version, changed name: next time it's new
        commit(a.id, ledger.copy(name = "Home books", forUltronPro = "Take home expenses"))
        assertEquals(listOf("Home books" to "Take home expenses"), desk.list().map { it.name to it.forUltronPro })
        val b = store.create(ledger.copy(name = "Fetching the code"), ui, AppOrigin.Imported, null)
        assertEquals(setOf(a.id to false, b.id to true), desk.list().map { it.id to it.foreign }.toSet())
        store.delete(a.id)
        assertEquals(listOf(b.id), desk.list().map { it.id })
    }

    /** When a conversation is bound to several small applications, the most recently created or most recently bound one counts. */
    @Test fun boundToPicksNewest() {
        val first = create()
        now += 1_000
        val second = create()
        assertEquals(second.id, store.boundTo("conv-1"))
        // Replacing fields does not count as re-coup
        store.update(second.id) { it.copy(usedMs = now) }
        assertEquals(second.id, store.boundTo("conv-1"))
        // We'll tie it to another conversation and then we'll tie it back: it's just recently tied up
        store.update(first.id) { it.copy(conversationId = "conv-2") }
        store.update(first.id) { it.copy(conversationId = "conv-1") }
        assertEquals(first.id, store.boundTo("conv-1"))
        store.update(first.id) { it.copy(conversationId = null) }
        assertEquals(second.id, store.boundTo("conv-1"))
    }

    @Test fun commitKeepsDataAndBumpsVersion() {
        val id = create().id
        add(id, 35, "Lunch")
        add(id, 12)
        assertEquals(2L, store.dataVersion(id))
        now += 60_000
        val v2 = ledgerWith { it["budget"] = ColumnDecl(ColType.money) }
        val html2 = mapOf("ui/index.html" to "<p>v2</p>".toByteArray(), "ui/app.js" to "1".toByteArray())
        val e = commit(id, v2, "Budgeted", html2)
        assertEquals(2, e.version)
        assertEquals(now, e.updatedMs)
        assertEquals("2", current(id))
        assertEquals(v2, store.manifest(id))
        assertEquals(ledger, store.manifest(id, 1))
        assertEquals(setOf("ui/index.html", "ui/app.js"), store.files(id).keys)
        assertArrayEquals("<p>v2</p>".toByteArray(), store.read(id, "ui/index.html"))
        assertArrayEquals(LEDGER_HTML.toByteArray(), store.read(id, "ui/index.html", 1))
        assertEquals(listOf(VersionInfo(1, now - 60_000, ""), VersionInfo(2, now, "Budgeted")), store.versions(id))
        assertEquals(listOf(listOf<Any?>(3500L, "Lunch", null), listOf<Any?>(1200L, null, null)),
            store.db(id).rows("SELECT amount, note, budget FROM entries ORDER BY _id"))
        assertEquals(3L, store.dataVersion(id))
        assertEquals(listOf(id, id, id), changes)
        // Scatter before moving
        assertTrue(appDir(id).resolve("data/snapshots/1.db").isFile)
        // New list of engines
        val r = store.engine(id, ZoneOffset.UTC).run("add", buildJsonObject { put("amount", 1); put("budget", 100) }, "user")
        assertTrue(r.toString(), r is ActionResult.Wrote)
    }

    @Test fun commitFailureRestoresEverything() {
        val id = create().id
        add(id, 35, "Lunch")
        val before = store.entry(id)
        val index = tmp.root.resolve("miniapps/index.json").readText()
        val bad = SchemaPlan(listOf(SchemaStep.Rebuild("nosuch", entries, emptyMap(), emptyList())), emptyList())
        assertThrows(Exception::class.java) { store.commit(id, ledger, ui, bad, "Bad") }
        assertEquals(before, store.entry(id))
        assertEquals(index, tmp.root.resolve("miniapps/index.json").readText())
        assertEquals("1", current(id))
        assertEquals(listOf("1"), appDir(id).resolve("versions").list()!!.toList())
        assertEquals(listOf("_ultronpro_log", "_ultronpro_meta", "entries"), store.db(id).tables())
        assertEquals(listOf(listOf<Any?>(3500L, "Lunch")), store.db(id).rows("SELECT amount, note FROM entries"))
        assertEquals(emptyList<String>(), appDir(id).resolve("data/snapshots").list()?.toList().orEmpty())
    }

    @Test fun failureAfterMigrationRestoresDatabase() {
        val id = create().id
        add(id, 35, "Lunch")
        val before = store.entry(id)
        // The temporary file location of index.json is occupied by a directory: Failed to write registration after migration is completed
        val blocker = tmp.root.resolve("miniapps/index.json.tmp").also { it.mkdirs() }
        val v2 = ledgerWith { it.remove("note"); it["budget"] = ColumnDecl(ColType.money) }
        assertThrows(Exception::class.java) { commit(id, v2) }
        assertEquals(before, store.entry(id))
        assertEquals("1", current(id))
        assertEquals(listOf("1"), appDir(id).resolve("versions").list()!!.toList())
        assertEquals(listOf("_id", "_created", "_updated", "_source", "amount", "category", "note", "at"), store.db(id).columns("entries"))
        assertEquals(listOf(listOf<Any?>(3500L, "Lunch")), store.db(id).rows("SELECT amount, note FROM entries"))
        assertEquals(emptyList<String>(), appDir(id).resolve("data/snapshots").list()?.toList().orEmpty())
        // It's always there when you move it. It's always there
        blocker.delete()
        assertEquals(2, commit(id, v2).version)
        add(id, 1)
    }

    @Test fun keepsTwentyVersionsAndThreeSnapshots() {
        val id = create().id
        var m = ledger
        for (i in 1..24) {
            now += 1_000
            m = ledgerWith { cols -> (1..i).forEach { cols["c$it"] = ColumnDecl(ColType.text) } }
            commit(id, m, "v${i + 1}")
        }
        assertEquals(25, store.entry(id)!!.version)
        assertEquals((6..25).toList(), store.versions(id).map { it.version })
        assertEquals((6..25).map { "$it" }.toSet(), appDir(id).resolve("versions").list()!!.toSet())
        assertEquals(setOf("22.db", "23.db", "24.db"), appDir(id).resolve("data/snapshots").list()!!.toSet())
        assertEquals(m, store.manifest(id))
    }

    @Test fun rollbackToSubsetSchemaIsDirect() {
        val id = create().id
        add(id, 35, "Lunch")
        val v2 = ledgerWith { it["budget"] = ColumnDecl(ColType.money) }
        commit(id, v2, "Budgeted", mapOf("ui/index.html" to "<p>v2</p>".toByteArray()))
        store.engine(id, ZoneOffset.UTC).run("add", buildJsonObject { put("amount", 5); put("budget", 100) }, "user")
        val dv = store.dataVersion(id)

        assertEquals(RollbackResult.Done, store.rollback(id, 1, useSnapshot = false))
        assertEquals(1, store.entry(id)!!.version)
        assertEquals("1", current(id))
        assertEquals(ledger, store.manifest(id))
        assertArrayEquals(LEDGER_HTML.toByteArray(), store.read(id, "ui/index.html"))
        assertEquals(dv + 1, store.dataVersion(id))
        // The extra columns are still on the list
        assertEquals(listOf(listOf<Any?>(3500L, null), listOf<Any?>(500L, 10000L)),
            store.db(id).rows("SELECT amount, budget FROM entries ORDER BY _id"))
        add(id, 7)
        // Version is not deleted: 2 is also available
        assertEquals((1..2).toList(), store.versions(id).map { it.version })
        // Save new versions and go up the biggest
        assertEquals(3, commit(id, v2).version)
        assertEquals(listOf(listOf<Any?>(3500L, null), listOf<Any?>(500L, 10000L), listOf<Any?>(700L, null)),
            store.db(id).rows("SELECT amount, budget FROM entries ORDER BY _id"))
    }

    @Test fun rollbackToIncompatibleNeedsSnapshot() {
        val id = create().id
        add(id, 35, "Lunch")
        now += 60_000
        val snapshotAt = now
        val v2 = ledgerWith { it.remove("note") }.copy(name = "Home books")
        commit(id, v2, "Demark Remarks")
        now += 60_000
        add(id, 12)
        add(id, 8)

        assertEquals(RollbackResult.NeedsSnapshot(snapshotAt, 2), store.rollback(id, 1, useSnapshot = false))
        assertEquals(2, store.entry(id)!!.version)
        val dv = store.dataVersion(id)

        assertEquals(RollbackResult.Done, store.rollback(id, 1, useSnapshot = true))
        assertEquals(1, store.entry(id)!!.version)
        assertEquals(ledger.name, store.entry(id)!!.name)
        assertEquals("1", current(id))
        assertEquals(dv + 1, store.dataVersion(id))
        assertEquals(listOf(listOf<Any?>(3500L, "Lunch")), store.db(id).rows("SELECT amount, note FROM entries"))
        assertEquals(listOf(listOf<Any?>(3500L, "Lunch")), store.readDb(id).rows("SELECT amount, note FROM entries"))
        assertEquals(emptyList<List<Any?>>(), store.db(id).rows("SELECT * FROM _ultronpro_meta WHERE key = 'snapshot_at'"))
        add(id, 9, "He's back")
        assertEquals(2L, store.db(id).rows("SELECT count(*) FROM entries").single().single())
    }

    @Test fun rollbackRestoresRenamedApp() {
        val id = create().id
        commit(id, ledger.copy(name = "Home books"))

        assertEquals(RollbackResult.Done, store.rollback(id, 1, useSnapshot = false))
        assertEquals(ledger.name, store.entry(id)!!.name)
        assertEquals(ledger.name, store.manifest(id).name)
    }

    @Test fun rollbackDisambiguatesNameWithoutRewritingVersionFiles() {
        val id = create().id
        val original = store.read(id, "app.json", 1)
        commit(id, ledger.copy(name = "Home books"))
        val other = create()

        assertEquals(RollbackResult.Done, store.rollback(id, 1, useSnapshot = false))
        assertEquals("Account book (2)", store.entry(id)!!.name)
        assertEquals("Account book (2)", store.manifest(id).name)
        assertEquals("Account book (2)", parseManifest(store.read(id, "app.json")!!.decodeToString()).getOrThrow().name)
        assertEquals(ledger.name, store.entry(other.id)!!.name)
        assertArrayEquals(original, store.read(id, "app.json", 1))
    }

    @Test fun undoNumbersAreNotReusedAfterSnapshotRollback() {
        val id = create().id
        fun write(amount: Int) =
            (store.engine(id, ZoneOffset.UTC).run("add", buildJsonObject { put("amount", amount) }, "user") as ActionResult.Wrote).batch
        val before = (1..3).map { write(it) }
        commit(id, ledgerWith { it.remove("note") })
        val after = (4..6).map { write(it) } + (store.engine(id, ZoneOffset.UTC).undo(before.last(), "user") as ActionResult.Wrote).batch
        assertEquals(RollbackResult.Done, store.rollback(id, 1, useSnapshot = true))
        val issued = before + after
        val next = write(7)
        assertTrue("$next vs $issued", next > issued.max())
        // The old withdrawal numbers are gone with the snapshots, and they won't be withdrawn to the new ones
        val stale = store.engine(id, ZoneOffset.UTC).undo(after.first(), "user")
        assertEquals("no_batch", (stale as ActionResult.Rejected).code)
    }

    @Test fun rollbackWithoutSnapshotSaysSo() {
        val id = create().id
        commit(id, ledgerWith { it.remove("note") })
        appDir(id).resolve("data/snapshots/1.db").delete()
        assertEquals(RollbackResult.NoSnapshot, store.rollback(id, 1, useSnapshot = false))
        assertEquals(RollbackResult.NoSnapshot, store.rollback(id, 1, useSnapshot = true))
        assertEquals(2, store.entry(id)!!.version)
        assertThrows(IllegalArgumentException::class.java) { store.rollback(id, 9, useSnapshot = false) }
    }

    /**
     * Store the ID as it recognizes it (defense in depth: the caller has checked the registration first, we do not rely on it here): non-compliant IDs are handled the same as if there is no such small application.
     * If it is read, null will be given. If it is deleted, nothing will be done. If a library or list is required, a NoSuchElementException will be thrown; it will never enter the path and will not create anything on the disk.
     */
    @Test fun malformedIdsAreTreatedAsMissing() {
        val id = create().id
        add(id, 5)
        val outside = tmp.root.resolve("outside").apply { mkdirs(); resolve("keep.txt").writeText("x") }
        listOf("../outside", "..", "", "Ledger-3F9A", "ledger", "ledger-3f9a/../x", "a/b-1234", "ledger-3f9az").forEach { bad ->
            assertNull(bad, store.entry(bad))
            assertNull(bad, store.read(bad, "ui/index.html"))
            assertEquals(bad, 0L, store.dataVersion(bad))
            store.delete(bad)
            listOf<() -> Any?>(
                { store.db(bad) }, { store.readDb(bad) }, { store.manifest(bad) }, { store.files(bad) },
                { store.uiDir(bad) }, { store.versions(bad) }, { store.engine(bad, ZoneOffset.UTC) }, { store.filesDir(bad) },
                { store.rollback(bad, 1, useSnapshot = false) }, { store.update(bad) { it } },
                { store.commit(bad, ledger, ui, SchemaPlan(emptyList(), emptyList()), "x") },
                { store.importData(bad, tmp.root.resolve("none.db")) },
            ).forEachIndexed { i, call -> assertThrows("$bad #$i", NoSuchElementException::class.java) { call() } }
        }
        // Everything else is still here
        assertTrue(outside.resolve("keep.txt").isFile)
        assertEquals(listOf(id), store.list().map { it.id })
        assertEquals(setOf("miniapps", "outside"), tmp.root.list()!!.toSet())
        assertEquals(setOf(id, "index.json"), tmp.root.resolve("miniapps").list()!!.toSet())
        assertEquals(1L, store.db(id).query("SELECT count(*) FROM entries").rows.single().single())
    }

    @Test fun idsAreUniqueAndValid() {
        val idRule = Regex("^[a-z0-9]+(-[a-z0-9]+)*-[0-9a-f]{4}$")
        val zh = store.newId("Account books")
        assertTrue(zh, Regex("^app-[0-9a-f]{4}$").matches(zh))
        val pw = store.newId("Price Watch")
        assertTrue(pw, Regex("^price-watch-[0-9a-f]{4}$").matches(pw))
        val mixed = store.newId("  Pro 2.0! ")
        assertTrue(mixed, Regex("^pro-2-0-[0-9a-f]{4}$").matches(mixed))
        // Two little applications with the same name
        val a = store.create(ledger, ui, AppOrigin.Own, null).id
        val b = store.create(ledger, ui, AppOrigin.Imported, null).id
        assertTrue(a != b)
        listOf(zh, pw, mixed, a, b).forEach { assertTrue(it, idRule.matches(it)) }
        // The random number of fixed seeds that keep hitting the existing id can be replaced by a new one
        val clash = MiniAppStore(tmp.root.resolve("miniapps"), JdbcOpener, { now }, Random(7))
        val ids = (1..5).map { clash.create(ledger, ui, AppOrigin.Own, null).id }
        assertEquals(ids.size, (ids + a + b).toSet().size - 2)
        ids.forEach(clash::delete)
    }

    @Test fun unsafePathsAreRejected() {
        val bad = listOf("/etc/passwd", "../x", "ui/../../x", "ui/a b.html", "app.json", "ui\\x", "ui//x", "ui/", "", "ui/é.html")
        bad.forEach { p ->
            assertThrows(p, IllegalArgumentException::class.java) {
                store.create(ledger, ui + (p to "x".toByteArray()), AppOrigin.Own, null)
            }
        }
        assertEquals(emptyList<MiniAppEntry>(), store.list())
        assertEquals(emptyList<String>(), tmp.root.resolve("miniapps").list()?.filter { it != "index.json" }.orEmpty())
        val id = create().id
        bad.forEach { p ->
            assertThrows(p, IllegalArgumentException::class.java) { store.commit(id, ledger, ui + (p to "x".toByteArray()), SchemaPlan(emptyList(), emptyList()), "") }
            if (p != "app.json") assertNull(p, store.read(id, p))
        }
        assertEquals(1, store.entry(id)!!.version)
        assertEquals(listOf("1"), appDir(id).resolve("versions").list()!!.toList())
    }

    /** The index.json written before adding drafted can still be read; the drafted written down can be saved. */
    @Test fun oldIndexWithoutDraftedLoads() {
        val id = create().id
        val index = tmp.root.resolve("miniapps/index.json")
        assertFalse(index.readText(), "drafted" in index.readText())
        index.writeText(
            """{"apps":[{"id":"$id","name":"Accounting","version":1,"createdMs":1,"updatedMs":2,"usedMs":3,"origin":"Own",""" +
                """"suggestions":[{"id":"s1","text":"Add reimbursement","goal":"Add a reimbursement field","signal":"raw_sql","atMs":5}]}]}""",
        )
        val e = store.entry(id)!!
        assertEquals(emptyMap<String, Long>(), e.drafted)
        assertEquals("Plus reimbursement", e.suggestions.single().text)
        store.update(id) { it.copy(drafted = mapOf("raw_sql" to 5L)) }
        assertEquals(mapOf("raw_sql" to 5L), MiniAppStore(tmp.root.resolve("miniapps"), JdbcOpener, { now }).entry(id)!!.drafted)
    }

    @Test fun updateAndDelete() {
        val id = create().id
        store.update(id) { it.copy(usedMs = 42, shortcut = true, suggestions = listOf(Suggestion("s1", "Plus reimbursement", "Add a reimbursement field", "raw_sql", 5))) }
        assertEquals(42, store.entry(id)!!.usedMs)
        assertTrue(store.entry(id)!!.shortcut)
        assertEquals("Plus reimbursement", store.entry(id)!!.suggestions.single().text)
        assertThrows(IllegalArgumentException::class.java) { store.update(id) { it.copy(id = "other-0000") } }
        store.delete(id)
        assertNull(store.entry(id))
        assertFalse(appDir(id).exists())
        assertNull(store.boundTo("conv-1"))
    }

    @Test fun engineWritesBumpDataVersion() {
        val id = create().id
        assertEquals(0L, store.dataVersion(id))
        add(id, 1)
        val e = store.engine(id, ZoneOffset.UTC)
        val w = e.run("add", buildJsonObject { put("amount", JsonPrimitive(2)) }, "user") as ActionResult.Wrote
        e.undo(w.batch, "user")
        assertEquals(3L, store.dataVersion(id))
        // I don't think so
        e.run("summary", buildJsonObject { }, "user")
        assertEquals(3L, store.dataVersion(id))
        assertEquals(listOf(id, id, id), changes)
    }

    @Test fun importDataFillsTheNewAppAndRefreshes() {
        val from = create()
        add(from.id, 5, "a")
        add(from.id, 6, "b")
        val exported = tmp.root.resolve("export.db")
        MiniAppPackage.exportData(store.db(from.id), exported, JdbcOpener)
        val to = store.create(ledger, ui, AppOrigin.Imported, null)
        changes.clear()

        assertEquals(2, store.importData(to.id, exported))
        assertEquals(mapOf("entries" to 2), store.engine(to.id, ZoneOffset.UTC).counts())
        assertEquals(listOf("import"), store.db(to.id).query("SELECT DISTINCT _source FROM entries").rows.map { it.single() })
        // Open interfaces. They're refreshing
        assertEquals(listOf(to.id), changes)
    }

    /** Backup and restore to replace the library file: close the cached connection and reopen it according to the new file on the disk; after the replacement, notify each small application to re-read. */
    @Test fun closeAllReopensFromDisk() {
        val id = create().id
        add(id, 1)
        val db = store.db(id)
        db.checkpoint()
        val dbFile = store.root.resolve(id).resolve("data/app.db")
        val saved = tmp.root.resolve("saved.db")
        dbFile.copyTo(saved)
        add(id, 2)

        store.closeAll()
        listOf("-wal", "-shm").forEach { java.io.File(dbFile.path + it).delete() }
        dbFile.delete()
        saved.copyTo(dbFile)
        changes.clear()

        // Reopening is the file that was changed: the previous line
        assertEquals(mapOf("entries" to 1), store.engine(id, ZoneOffset.UTC).counts())
        assertEquals(emptyList<String>(), changes)
        val other = create().id
        store.closeAll(reopened = true)
        assertEquals(setOf(id, other), changes.toSet())
        assertEquals(mapOf("entries" to 1), store.engine(id, ZoneOffset.UTC).counts())
    }

    /** During the recovery period (release the connection until the file is replaced) others have to wait to open the database: open it only after the replacement is completed. What will be opened is the replaced file, and the restored WAL will not be deleted by grabbing the old file. */
    @Test fun opensWaitWhileRestoring() {
        val id = create().id
        add(id, 1)
        store.db(id).checkpoint()
        val dbFile = store.root.resolve(id).resolve("data/app.db")
        val saved = tmp.root.resolve("saved-gate.db")
        dbFile.copyTo(saved)
        add(id, 2)

        store.beginRestore()
        val opened = java.util.concurrent.CountDownLatch(1)
        var counts: Map<String, Int>? = null
        var failure: Throwable? = null
        val writer = kotlin.concurrent.thread {
            try {
                counts = store.engine(id, ZoneOffset.UTC).counts()
            } catch (t: Throwable) {
                failure = t
            }
            opened.countDown()
        }
        assertFalse(opened.await(300, java.util.concurrent.TimeUnit.MILLISECONDS))

        listOf("-wal", "-shm").forEach { java.io.File(dbFile.path + it).delete() }
        dbFile.delete()
        saved.copyTo(dbFile)
        changes.clear()
        store.endRestore()
        // Open interface to read again
        assertEquals(listOf(id), changes)

        assertTrue(opened.await(5, java.util.concurrent.TimeUnit.SECONDS))
        writer.join()
        assertNull(failure)
        assertEquals(mapOf("entries" to 1), counts)
    }
}
