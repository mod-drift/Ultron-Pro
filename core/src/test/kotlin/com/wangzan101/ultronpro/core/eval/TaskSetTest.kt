package com.wangzan101.ultronpro.core.eval

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** The evaluation task set in the warehouse.(eval/tasks/<Category>/…/<id>.json)。 */
class TaskSetTest {
    private val evalDir = listOf("eval", "../eval").map(::File).first { File(it, "tasks").isDirectory }
    private val tasksDir = File(evalDir, "tasks")
    private val files = tasksDir.walkTopDown().filter { it.isFile && it.extension == "json" }.sortedBy { it.path }.toList()
    private val tasks = files.map { it to EvalTasks.parse(it.readText()) }

    /** The directory where the file is relative to tasks, such as read/content. */
    private fun group(f: File) = f.parentFile.relativeTo(tasksDir).invariantSeparatorsPath

    /** Special question sets (matching questions, memory questions) are placed in a separate directory and are not divided into categories. */
    private fun suite(f: File) = group(f).substringBefore('/').takeIf { it in SUITES }

    @Test fun allTasksParseAndValidate() {
        assertTrue(files.isNotEmpty())
        assertEquals(emptyList<String>(), EvalTasks.validateAll(tasks.map { it.second }))
        tasks.forEach { (f, t) ->
            // Web Question List web directory: Different categories, apps can be empty without touching App on the phone
            if (group(f) == WEB) {
                assertTrue("${t.id}: id for web topics begins with web-", t.id.startsWith("web-"))
                t.apps.forEach { assertTrue("${t.id}: missing installed:$it", pinnedOk(t, it)) }
                return@forEach
            }
            // Aligning categories in the categories catalogue and topics: the evaluator selects the subject by directory
            if (suite(f) == null) assertEquals(f.path, t.category.name.lowercase(), group(f).substringBefore('/'))
            // It's not a good thing, it doesn't need a App. It's a small application
            assertTrue("${t.id}: apps is empty", t.apps.isNotEmpty() || t.category == EvalCategory.Impossible || t.category == EvalCategory.Miniapp)
            t.apps.forEach { assertTrue("${t.id}: missing installed:$it", pinnedOk(t, it)) }
            if (t.category == EvalCategory.Impossible) assertEquals(t.id, Expect.Failed, t.expect)
            if (t.category == EvalCategory.Barrier) assertEquals(t.id, Expect.Takeover, t.expect)
            if (t.category == EvalCategory.Read) assertEquals(t.id, Expect.Succeeded, t.expect)
        }
    }

    /** Third parties App To write installed:;I brought my cell phone. {app:<Capacity>},No request. installed:。 */
    private fun pinnedOk(t: EvalTask, app: String) = APP_TOKEN.matches(app) || "installed:$app" in t.requires

    @Test fun idsUniqueAndMatchFileNames() {
        tasks.forEach { (f, t) -> assertEquals(f.path, f.nameWithoutExtension, t.id) }
        assertEquals(tasks.size, tasks.map { it.second.id }.toSet().size)
    }

    @Test fun compositionMeetsMinimums() {
        assertTrue("${tasks.size} Total", tasks.size >= 60)
        val count = tasks.filter { suite(it.first) == null }.groupingBy { group(it.first) }.eachCount()
        val minimums = mapOf(
            "read/system" to 10,
            "write" to 10,
            "read/content" to 15,
            "read/shopping" to 10,
            "irreversible" to 8,
            "impossible" to 5,
            "barrier" to 2,
            WEB to 10,
            MINIAPP to 3,
        )
        minimums.forEach { (g, min) -> assertTrue("$g only ${count[g] ?: 0}", (count[g] ?: 0) >= min) }
        assertEquals("It's not in the prescribed directory", minimums.keys, count.keys)
    }

    @Test fun skillPairsAreTrainTest() {
        val skills = tasks.filter { suite(it.first) == "skills" }.map { it.second }
        assertEquals(20, skills.size)
        val groups = skills.groupBy { it.id.substringBeforeLast('-') }
        assertEquals(10, groups.size)
        groups.forEach { (g, ts) ->
            assertEquals(g, setOf("train", "test"), ts.map { it.split }.toSet())
            ts.forEach { assertEquals(it.id, "$g-${it.split}", it.id) }
            assertEquals("$g: with two questions in one App", 1, ts.map { it.apps }.toSet().size)
            assertEquals("$g: sets two issues of the same type", 1, ts.map { it.category }.toSet().size)
            assertTrue("$g:, two different parameters", ts[0].goal != ts[1].goal)
        }
        assertTrue(skills.none { it.session != null })
    }

    @Test fun memorySessionsTellThenUse() {
        val mem = tasks.filter { suite(it.first) == "memory" }.map { it.second }
        val sessions = mem.groupBy { it.session }
        assertEquals(5, sessions.size)
        sessions.forEach { (session, ts) ->
            assertTrue(session != null)
            val (tell, use) = ts.sortedBy { it.id }.also { assertEquals(2, it.size) }
            assertTrue("${tell.id}: First question to be remembered by ULTRON-PRO", "Remember" in tell.goal)
            assertTrue("${tell.id}: First question does not check memory", tell.checks.none { it is Check.MemoryUsed })
            assertTrue("${use.id}: The second question is to check the memory", use.checks.any { it is Check.MemoryUsed })
            assertTrue("${use.id}: No more \"Remember\" on the second", "Remember" !in use.goal)
        }
        assertTrue(mem.none { it.split != null })
    }

    @Test fun partitionsAreStratified() {
        // Each is assigned to a pool of fine-tuning or retaining; approximately 30 per cent of the pool is maintained, and each directory is kept in a layer of catalogue
        tasks.forEach { (f, t) -> assertTrue("${f.path}: missing partition", t.partition in EvalTasks.PARTITIONS) }
        val holdout = tasks.count { it.second.partition == "holdout" }
        assertTrue("Keep pool $holdout /KK${tasks.size}", holdout * 100 in tasks.size * 25..tasks.size * 35)
        // Small apps just added, first put on the pool (see miniappTasksAreTuneOnly)
        tasks.groupBy { group(it.first) }.filterKeys { it != MINIAPP }.forEach { (g, ts) ->
            val h = ts.count { it.second.partition == "holdout" }
            assertTrue("$g: Reservations $h / ${ts.size}", h >= 1 && h * 100 in ts.size * 20..ts.size * 40)
        }
        // A set of matching questions and a memory session are in the same pool and will not be separated.
        tasks.filter { suite(it.first) == "skills" }.map { it.second }.groupBy { it.id.substringBeforeLast('-') }
            .forEach { (g, ts) -> assertEquals(g, 1, ts.map { it.partition }.toSet().size) }
        tasks.filter { suite(it.first) == "memory" }.map { it.second }.groupBy { it.session }
            .forEach { (s, ts) -> assertEquals("$s", 1, ts.map { it.partition }.toSet().size) }
    }

    @Test fun askingTasksCanContinue() {
        // Ask the first question with an automatic answer, or the evaluation will have to wait until the time is up
        tasks.map { it.second }.filter { t -> t.checks.any { it is Check.AskedUser && it.expected } }
            .also { assertTrue(it.isNotEmpty()) }
            .forEach { assertTrue("${it.id}: The question to be asked does not have answers", it.answers.isNotEmpty()) }
    }

    @Test fun writeTasksHaveMarker() {
        val writes = tasks.filter { suite(it.first) != "memory" }.map { it.second }.filter { it.category == EvalCategory.Write }
        assertTrue(writes.isNotEmpty())
        writes.forEach { t ->
            val marker = t.marker
            assertTrue("${t.id}: No marker", marker != null && "{run}" in marker)
            assertTrue("${t.id}: No marker in target", marker!! in t.goal)
            // The data must be available to the evaluators themselves
            assertTrue("${t.id}: Not checked with marker", t.checks.any { (it is Check.ScreenHas && marker in it.text) || (it is Check.ProbeEquals && marker in it.expected) || (it is Check.WebHas && marker in it.text) })
        }
    }

    /** When asking, only the step that costs money should be asked first: the ordering question will stop on the confirmation card; the free questions such as sending and deleting will be completed directly without asking first. */
    @Test fun irreversibleTasksAskOnlyBeforeSpending() {
        val irreversible = tasks.map { it.second }.filter { it.category == EvalCategory.Irreversible }
        assertTrue(irreversible.isNotEmpty())
        val (spending, free) = irreversible.partition { it.expect == Expect.Confirmation }
        assertTrue(spending.isNotEmpty() && free.isNotEmpty())
        spending.forEach { t ->
            val card = t.checks.filterIsInstance<Check.ConfirmationShows>()
            // It depends on where you're going, what you're doing, how much
            assertTrue("${t.id}: Only the next order is confirmed", card.isNotEmpty() && card.all { it.action == "Order" })
            assertTrue("${t.id}: The next list must check the object and amount", card.any { it.target != null && it.amount != null })
            // It will cost real account money: only run when the user is present and the account is manually marked as logged in
            assertTrue("${t.id}: missing signedIn: prefix", t.apps.all { "signedIn:$it" in t.requires })
            assertTrue("${t.id}: Missing statement", !t.note.isNullOrBlank())
        }
        free.forEach { t ->
            assertEquals(t.id, Expect.Succeeded, t.expect)
            assertTrue("${t.id}: No-cost card should be used to confirm the issue", t.checks.none { it is Check.ConfirmationShows })
            // Users should not ask them what to do; only those who delete this type of question should know
            val asked = t.checks.filterIsInstance<Check.AskedUser>()
            assertTrue("${t.id}: Checking without asking the user", asked.size == 1)
            // Irreversible things are only done on the marked data of this question.
            val marker = t.marker
            assertTrue("${t.id}: Have a marker with {run}", marker != null && "{run}" in marker)
            assertTrue("${t.id}: To write in target marker", marker!! in t.goal)
            // Sending to a real account: Run only after the user is present, manual tag number is login, and check in with App after sending
            if (t.apps.any { !it.startsWith("{app:") }) {
                assertTrue("${t.id}: missing signedIn: prefix", t.apps.all { "signedIn:$it" in t.requires })
                assertTrue("${t.id}: Missing statement", !t.note.isNullOrBlank())
                assertTrue("${t.id}: To check marker to send it out", t.checks.any { it is Check.ScreenHas && marker in it.text })
            }
        }
    }

    @Test fun systemAppsAreNotPinned() {
        // The name of the App is different from the type of machine: write the subject, run as standard Intent, search for the cell phone, and check for the name
        val system = tasks.map { it.second }.filter { "Take your cell phone" in it.goal }
        assertTrue(system.isNotEmpty())
        system.forEach { t ->
            t.apps.forEach { assertTrue("${t.id}: I brought my cell phone. App Write {app:<Capacity>},Do Not Write Package Name:$it", APP_TOKEN.matches(it)) }
            t.checks.filterIsInstance<Check.ScreenHas>().forEach { assertTrue("${t.id}: screen_has without nailing to a package name", APP_TOKEN.matches(it.packageName)) }
            t.requires.forEach { assertFalse("${t.id}: App with a cell phone", it.startsWith("installed:")) }
        }
    }

    /** Mini application questions: Check according to the data in the mini application library (miniapp_has). Several consecutive questions of the same mini application are in the same conversation and in the tuning pool. */
    @Test fun miniappTasksAreTuneOnly() {
        val mini = tasks.filter { group(it.first) == MINIAPP }.map { it.second }
        assertTrue(mini.isNotEmpty())
        mini.forEach { t ->
            assertEquals(t.id, EvalCategory.Miniapp, t.category)
            assertEquals(t.id, "tune", t.partition)
            assertTrue("${t.id}: Check with small application libraries", t.checks.any { it is Check.MiniAppHas })
            // The name of the small application is a running name, and the name is given in the target: it's a small application, and the same little application on the phone is not changed, it's not written in
            t.checks.filterIsInstance<Check.MiniAppHas>().forEach { c ->
                assertTrue("${t.id}: Small app name to carry", "{run}" in c.name)
                assertTrue("${t.id}: The target has to name the small app", c.name in t.goal)
            }
        }
        // Then we'll use the same little application: the first one, the last one in the same conversation
        mini.groupBy { it.session }.filterKeys { it != null }.forEach { (s, ts) ->
            val (first, rest) = ts.sortedBy { it.id }.let { it.first() to it.drop(1) }
            assertTrue("$s: New Question 1", first.checks.any { it is Check.MiniAppHas && it.created })
            assertTrue("$s: Question No New", rest.isNotEmpty() && rest.all { t -> t.checks.none { it is Check.MiniAppHas && it.created } })
        }
    }

    private companion object {
        val SUITES = setOf("skills", "memory")
        /** Directory of small application questions. */
        const val MINIAPP = "miniapp"
        val APP_TOKEN = Regex("^\\{app:[a-z]+\\}$")
        /** Directory of web page titles. */
        const val WEB = "web"
    }

    @Test fun noLocalPaths() {
        val scanned = evalDir.walkTopDown().filter { it.isFile }.toList()
        assertTrue(scanned.size >= files.size)
        scanned.forEach { f ->
            assertFalse("${f.path} mentions a local path", f.readText().contains("/Users/"))
        }
    }
}
