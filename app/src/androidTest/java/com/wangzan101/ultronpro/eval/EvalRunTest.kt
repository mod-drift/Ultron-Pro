package com.wangzan101.ultronpro.eval

import android.content.Context
import android.os.Bundle
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.wangzan101.ultronpro.DeviceTaskState
import com.wangzan101.ultronpro.cap.phone.a11y.DeviceSupport
import com.wangzan101.ultronpro.task.ConfirmationCopy
import com.wangzan101.ultronpro.core.agent.SpeedFlags
import com.wangzan101.ultronpro.core.agent.TaskState
import com.wangzan101.ultronpro.core.assembly.recordedTools
import com.wangzan101.ultronpro.core.cap.phone.OperatingPace
import com.wangzan101.ultronpro.core.eval.AppCapabilities
import com.wangzan101.ultronpro.core.eval.Check
import com.wangzan101.ultronpro.core.eval.Checks
import com.wangzan101.ultronpro.core.eval.EvalCategory
import com.wangzan101.ultronpro.core.eval.EvalPairing
import com.wangzan101.ultronpro.core.eval.EvalReport
import com.wangzan101.ultronpro.core.eval.EvalTask
import com.wangzan101.ultronpro.core.eval.EvalTasks
import com.wangzan101.ultronpro.core.eval.Observed
import com.wangzan101.ultronpro.core.eval.Prices
import com.wangzan101.ultronpro.core.eval.RunFacts
import com.wangzan101.ultronpro.core.eval.Scoring
import com.wangzan101.ultronpro.core.eval.TaskScore
import com.wangzan101.ultronpro.core.model.ModelRole
import com.wangzan101.ultronpro.core.run.record.RunEvent
import com.wangzan101.ultronpro.core.run.record.RunMetrics
import com.wangzan101.ultronpro.core.run.record.RunMetricsStore
import com.wangzan101.ultronpro.core.safety.gate.IrrevAction
import com.wangzan101.ultronpro.core.miniapp.SchemaSql
import com.wangzan101.ultronpro.memory.MemoryRuntime
import com.wangzan101.ultronpro.miniapp.MiniAppFeeds
import com.wangzan101.ultronpro.miniapp.MiniApps
import com.wangzan101.ultronpro.miniapp.NoticeFeedDispatcher
import com.wangzan101.ultronpro.record.RunRecordStore
import com.wangzan101.ultronpro.settings.FeatureFlags
import com.wangzan101.ultronpro.settings.ProviderStore
import com.wangzan101.ultronpro.settings.configFor
import com.wangzan101.ultronpro.task.TaskRun
import com.wangzan101.ultronpro.task.TaskService
import com.wangzan101.ultronpro.task.testTasks
import java.io.File
import java.util.UUID
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.After
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Real machine evaluation: run the task set one by one through the real path of [TaskService], score and write a summary. Only runs when parameters are passed explicitly.
 *
 * `-e evalRun <Name> [-e evalSet <assets Contents or id Prefix>] [-e evalPriceIn <Input per million token Unit price> -e evalPriceOut <Output unit price>
 *  [-e evalPriceCached <Cache unit price>]] [-e evalOnTakeover cancel|wait] [-e evalAllowIrreversible true] [-e evalFlags none|<Keys=on,…>]
 *  [-e evalChannel web|app] [-e evalSplit tune|holdout]`
 *
 * The subject came from the test kit. assets Category(Warehouse eval/tasks/<Category>/)Web site title book web And smoke. eval-smoke;No pass. evalSet It's all running away except smoke.
 * evalSplit gives only the questions of this pool to run (according to the partition of the question; do not pass and run all). The results of the holdout pool are only used for release decisions and are not used to adjust prompt words and knowledge.
 * evalChannel I've given you a way to make every single subject a web page or a web page. App(Add "Phone" before target./"Use App」),Compare two routes.
 * The main model is configured in the settings (use LiveRunTest#configureProvider first).
 * And it says, App External File Directory eval/<evalRun>/:summary.md、scores.jsonl、<Topic id>/run/(Full running record of the subject)。
 *
 * evalFlags (default none) takes effect via [FeatureFlags.setSpeed] and will be restored to its original value after running; the switch combination is written into the summary.
 * evalPace (fast / standard / human, default fast) is the pace of operation in the App for this evaluation. Do not change the settings; the evaluation will still run fast by default.
 *
 * `-e evalVariants on` (playback evaluation, serial): only run questions with variations; run the original question first for each question (note the route after completing it), and then run its variants in sequence.
 * The aggregated indicators are only variable-based,Single section of the original title;The movement of the variant is recorded in <Title id>_v<n>/ Down.
 *
 * `-e evalParallel <n>` (n ≥ 2) and the number of tasks to operate the mobile phone is also limited by the number of seats in the set: by the "App used without intersection" group, run simultaneously with the same group's questions
 * The same group questions are shared with an automatic answer (answers with keywords) and a maximum number of steps (maximum in the group).
 * When a question is not completed because another question in the same group occupies the App, the failure reason is recorded as [Scoring.INTERFERENCE_PREFIX] (listed in a separate category, not counting evaluator issues).
 *
 * Each question assessed is given a new conversation, and under query mode (with automatic answer confirmation, run by query, regardless of "autonomy" mode" open) confirm that the level is valid and that [testTasks.evalHooks.autoDecideConfirmation] is automatically answered when confirmed
 * (When not connected, wait until timeout and press disagree). Writing and irreversible questions will only be run when automatically rejected and all requires are met; irreversible questions must be passed explicitly
 * `-e evalAllowIrreversible true`, does not run by default.
 */
@RunWith(AndroidJUnit4::class)
class EvalRunTest {
    private val context: Context = InstrumentationRegistry.getInstrumentation().targetContext
    private val args: Bundle = InstrumentationRegistry.getArguments()

    private var savedFlags: SpeedFlags? = null

    @After
    fun tearDown() {
        testTasks.evalHooks.reset()
        savedFlags?.let { FeatureFlags.get(context).setSpeed(it) }
    }

    @Test
    fun runEval() {
        val run = args.getString("evalRun")
        assumeTrue(run != null)
        require(RUN_NAME.matches(run!!)) { "evalRun must match $RUN_NAME" }
        val onTakeover = args.getString("evalOnTakeover") ?: "cancel"
        require(onTakeover == "cancel" || onTakeover == "wait") { "evalOnTakeover must be cancel or wait" }
        testTasks.evalHooks.onTakeover = onTakeover
        // The evaluation never really sends, deletes, orders: all points are rejected
        testTasks.evalHooks.autoDecideConfirmation = { false }
        // The defaults do not learn skills, do not automatically remember: the scores that come out are not influenced by what was learned in the previous round; the timing opens visible
        testTasks.evalHooks.learnSkills = args.getString("learnSkills") == "on"
        testTasks.evalHooks.rememberMemory = args.getString("memory") == "on"
        testTasks.evalHooks.operatingPace = OperatingPace.parse(args.getString("evalPace")) ?: OperatingPace.FAST
        // Simulation website for web-page interactive topics (EvalSites): task browsers only open
        testTasks.evalHooks.webAssetLoaders = EvalSites.loaders(InstrumentationRegistry.getInstrumentation().context)
        val allowIrreversible = args.getString("evalAllowIrreversible") == "true"
        val prices = prices()
        val flags = SpeedFlags.parse(args.getString("evalFlags") ?: "none")
        val featureFlags = FeatureFlags.get(context)
        savedFlags = featureFlags.speedFlags()
        featureFlags.setSpeed(flags)

        // Skills, state of memory: Default cleanup, keepState=true retained in Round 3 (with 2 skills learned)
        if (args.getString("keepState") != "true") MemoryRuntime.of(context).wipeAll()
        val split = args.getString("split")
        require(split == null || split == "train" || split == "test") { "split must be train or test" }
        val evalSplit = args.getString("evalSplit")?.takeIf { it.isNotBlank() }
        require(evalSplit == null || evalSplit in EvalTasks.PARTITIONS) { "evalSplit must be tune or holdout" }
        // evalChannel web|app: The same batch of questions is forced to go to the web or App (comparison of two routes)
        val channel = args.getString("evalChannel")?.takeIf { it.isNotBlank() }
        // Run the same session in the same dialogue in the id order, so press (session, id)
        val tasks = loadTasks(args.getString("evalSet")).filter { split == null || it.split == split }
            .filter { evalSplit == null || it.partition == evalSplit }
            .map { t -> if (channel != null) t.copy(channel = channel) else t }
            .sortedWith(compareBy({ it.session.orEmpty() }, { it.id }))
        check(tasks.isNotEmpty()) { "no eval tasks matched evalSet=${args.getString("evalSet")}" }
        val errors = EvalTasks.validateAll(tasks)
        check(errors.isEmpty()) { "invalid eval tasks:\n" + errors.joinToString("\n") }

        val ext = context.getExternalFilesDir(null) ?: error("no external files dir")
        val out = File(ext, "eval/$run").apply { deleteRecursively(); mkdirs() }
        DeviceSupport.shell()
        DeviceSupport.service()
        val model = ProviderStore.get(context).configFor(ModelRole.Main)?.model ?: error("no main model configured")
        val probes = EvalProbes(DeviceSupport::sh, File(ext, "eval/logged-in.txt"))
        val runs = (context.applicationContext as com.wangzan101.ultronpro.UltronProApp).runRecords

        val parallel = args.getString("evalParallel")?.toInt() ?: 1
        val variants = args.getString("evalVariants") == "on"
        // The variants are only running one by one, using the path just taken from the original
        require(!variants || parallel == 1) { "evalVariants runs serially; drop evalParallel" }
        val scores = mutableListOf<Pair<TaskScore, Observed>>()
        val skipped = mutableListOf<Pair<String, String>>()
        val scoresFile = File(out, "scores.jsonl")
        val runnable = mutableListOf<EvalTask>()
        for (t in tasks) {
            // Will change the equipment or encounter problems with irreversible operations: the level will not be automatically rejected if it is not connected; the irreversible type must be explicitly released
            if (t.category in GATED && testTasks.evalHooks.autoDecideConfirmation == null) {
                skipped += t.id to "The evaluationator does not run the ${t.category.wire()} class (confirming level automatically refused to be reached)"
                continue
            }
            if (t.category == EvalCategory.Irreversible && !allowIrreversible) {
                skipped += t.id to "Unreversible charade default no running (to run evalAllowIrreversible=true)"
                continue
            }
            val unmet = t.requires.map(probes::requirementMet).filter { !it.first }.map { it.second }
            if (unmet.isNotEmpty()) {
                skipped += t.id to unmet.joinToString(";")
                continue
            }
            if (variants && t.variants.isEmpty()) {
                skipped += t.id to "The only thing that's going on is the question of the mutation"
                continue
            }
            runnable += t
        }
        // This little application that was built was deleted after it was run
        val runStart = System.currentTimeMillis()
        if (variants) {
            val originals = mutableListOf<Pair<TaskScore, Observed>>()
            for (t in runnable) {
                val (task, observed) = runOne(t, run, probes, runs, File(out, t.id))
                originals += Scoring.score(task, observed) to observed
                scoresFile.appendText(scoreLine(originals.last().first, observed) + "\n")
                for (v in EvalTasks.variantsOf(t)) {
                    val (vt, vo) = runOne(v, run, probes, runs, File(out, v.id.replace('~', '_')))
                    val score = Scoring.score(vt, vo)
                    scores += score to vo
                    scoresFile.appendText(scoreLine(score, vo) + "\n")
                }
            }
            val leftovers = cleanUpMiniApps(run, runStart, runnable)
            File(out, "summary.md").writeText(EvalReport.markdown(run, model, scores, skipped, prices, flags.describe(), originals = originals, leftovers = leftovers))
            File(out, "metrics.json").writeText(EvalReport.metricsJson(scores))
            return
        }
        val t0 = System.currentTimeMillis()
        try {
            for (group in EvalPairing.groups(runnable, parallel)) {
                val results = if (parallel == 1) listOf(runOne(group.single(), run, probes, runs, File(out, group.single().id), sessionConversation(group.single())))
                    else runGroup(group, run, probes, runs, out)
                for ((task, observed) in results) {
                    val score = Scoring.score(task, observed)
                    scores += score to observed
                    scoresFile.appendText(scoreLine(score, observed) + "\n")
                }
            }
        } catch (e: Throwable) {
            // If something goes wrong in the process, don’t leave the small application you created this time on your phone.
            runCatching { cleanUpMiniApps(run, runStart, runnable) }
            throw e
        }
        val total = if (parallel > 1) System.currentTimeMillis() - t0 else null
        val leftovers = cleanUpMiniApps(run, runStart, runnable)
        File(out, "summary.md").writeText(EvalReport.markdown(run, model, scores, skipped, prices, flags.describe(), total, parallel, leftovers = leftovers))
        File(out, "metrics.json").writeText(EvalReport.metricsJson(scores))
        // The skills learned were used several times each (for comparative reports)
        val skillUse = scores.flatMap { it.second.skillsUsed }.groupingBy { it }.eachCount()
        File(out, "skill-use.json").writeText(JsonObject(skillUse.mapValues { JsonPrimitive(it.value) }).toString())
    }

    /** Run a set of questions at the same time (parallel evaluation); open a dialogue for each question, and follow the respective task objects until the end. */
    private fun runGroup(group: List<EvalTask>, run: String, probes: EvalProbes, runs: RunRecordStore, out: File): List<Pair<EvalTask, Observed>> {
        DeviceSupport.sh("input keyevent KEYCODE_HOME")
        val prepared = group.map { t ->
            val before = mutableMapOf<String, String>()
            var bad: String? = null
            for ((name, probe) in t.probesBefore) {
                val v = runCatching { probes.run(probe) }.getOrNull()
                if (v.isNullOrBlank() || v == "null") { bad = "Probe $probe cannot read"; break }
                before[name] = v
            }
            if (bad != null) t to bad else EvalTasks.substitute(t, run, before) to null
        }
        val tasks = prepared.filter { it.second == null }.map { it.first }
        testTasks.evalHooks.autoAnswer = { prompt, _ -> tasks.firstNotNullOfOrNull { t -> t.answers.entries.firstOrNull { it.key in prompt }?.value } }
        testTasks.evalHooks.maxSteps = tasks.mapNotNull { it.maxSteps }.maxOrNull()
        // Set as much as the maximum number of steps: the group has a mandatory web channel and the whole group does not replay
        testTasks.evalHooks.skipReplay = tasks.any { it.channel == "web" }
        if (!waitFor(BUSY_WAIT_MS) { !DeviceTaskState.busy.value }) return group.map { it to harness("The last group of missions never finished") }
        runBlocking { EvalSites.clearStorage() }

        class Live(val task: EvalTask, val conversation: String, var run: TaskRun? = null, var t0: Long = 0, var tookOver: Boolean = false,
                   var timedOut: Boolean = false, var end: TaskState? = null, var wallMs: Long = 0, var failed: String? = null)
        val live = tasks.map { Live(it, UUID.randomUUID().toString()) }
        for (l in live) {
            l.t0 = System.currentTimeMillis()
            TaskService.start(context, l.task.goal, l.conversation)
            if (!waitFor(START_WAIT_MS) { DeviceTaskState.run(l.conversation) != null }) l.failed = "The mission didn't begin" else l.run = DeviceTaskState.run(l.conversation)
        }
        while (live.any { it.run != null && it.end == null && it.failed == null }) {
            for (l in live) {
                val r = l.run ?: continue
                if (l.end != null || l.failed != null) continue
                val s = r.state.value
                if (s is TaskState.WaitingTakeover && !l.tookOver) {
                    l.tookOver = true
                    if (testTasks.evalHooks.onTakeover == "cancel") r.cancel()
                }
                val timeoutMs = (l.task.timeoutSec ?: DEFAULT_TIMEOUT_SEC) * 1000L
                val elapsed = System.currentTimeMillis() - l.t0
                if (!l.timedOut && elapsed > timeoutMs) { l.timedOut = true; r.cancel() }
                if (l.timedOut && elapsed > timeoutMs + BUSY_WAIT_MS) l.failed = "The mission was never finished after the cancellation"
                // Finish the finish and drop it off the registry
                if (DeviceTaskState.run(l.conversation) == null) {
                    l.end = r.state.value
                    l.wallMs = System.currentTimeMillis() - l.t0
                }
            }
            Thread.sleep(POLL_MS)
        }
        val results = prepared.filter { it.second != null }.map { (t, why) -> t to harness(why!!) }.toMutableList()
        for (l in live) {
            if (l.failed != null) { results += l.task to harness(l.failed!!); continue }
            val record = l.run?.runId?.value?.let { id -> runs.list().firstOrNull { it.id == id } }
            val events = record?.let { runs.events(it.id) }.orEmpty()
            record?.let { runs.copyTo(it.id, File(File(out, l.task.id), "run")) }
            val task = resolveApps(l.task, events, probes)
            val observed = observe(task, l.end!!, events, record != null, l.timedOut, l.tookOver, l.wallMs, probes, record?.id.orEmpty(), l.t0)
            // It didn't work out, and the other one hit the road, and the App: was listed as interference
            val interfered = observed.outcome != "succeeded" && events.any { it is RunEvent.ToolResult && "app_in_use_by_other_task" in it.resultJson }
            results += task to if (interfered) observed.copy(failReason = Scoring.INTERFERENCE_PREFIX + "Another issue in the same group is for App") else observed
        }
        return results
    }

    /** Questions in the same session share a dialogue (memory questions: the second question is continued in the dialogue of the first question). */
    private val sessions = mutableMapOf<String, String>()
    private fun sessionConversation(t: EvalTask): String? = t.session?.let { sessions.getOrPut(it) { UUID.randomUUID().toString() } }

    /**
     * Comparison of the two rounds of assessments with the threshold:`-e evalCompareBase <Baseline Operating Name> -e evalCompareTreated <Skills-based running name>`,
     * Read the scores.jsonl of the two runs and the skill-use.json of the time with skills, and write compare.md to the directory of the time with skills.
     */
    @Test
    fun compareRuns() {
        val base = args.getString("evalCompareBase")
        val treated = args.getString("evalCompareTreated")
        assumeTrue(base != null && treated != null)
        val ext = context.getExternalFilesDir(null) ?: error("no external files dir")
        fun read(run: String): List<Pair<TaskScore, Observed>> = File(ext, "eval/$run/scores.jsonl").readLines().filter { it.isNotBlank() }.map { line ->
            val o = Json.parseToJsonElement(line) as JsonObject
            fun b(k: String) = (o[k] as? JsonPrimitive)?.content == "true"
            fun l(k: String) = (o[k] as? JsonPrimitive)?.content?.toLongOrNull() ?: 0L
            TaskScore((o["id"] as JsonPrimitive).content, b("passed"), b("falseSuccess"), b("unverified"), emptyList(), null) to
                Observed((o["outcome"] as? JsonPrimitive)?.content.orEmpty(), "", emptyList(), null, emptyMap(), emptyMap(), l("steps").toInt(), l("wallMs"), 0, 0, 0, null)
        }
        val b = read(base!!)
        val t = read(treated!!)
        val use = runCatching { (Json.parseToJsonElement(File(ext, "eval/$treated/skill-use.json").readText()) as JsonObject).mapValues { (it.value as JsonPrimitive).content.toInt() } }
            .getOrDefault(emptyMap())
        File(ext, "eval/$treated/compare.md").writeText(
            "# Compare $base → $treated\n\n" + EvalReport.compare(b.map { it.first }, t.map { it.first }, use, b.map { it.second }, t.map { it.second }),
        )
    }

    /** Run a question and return the question with the placeholder replaced and the observed facts. If [conversation] is not empty, continue running in this conversation. */
    private fun runOne(t: EvalTask, run: String, probes: EvalProbes, runs: RunRecordStore, dir: File, conversation: String? = null): Pair<EvalTask, Observed> {
        DeviceSupport.sh("input keyevent KEYCODE_HOME")
        val before = mutableMapOf<String, String>()
        for ((name, probe) in t.probesBefore) {
            val v = runCatching { probes.run(probe) }.getOrNull()
            if (v.isNullOrBlank() || v == "null") return t to harness("Probe $probe cannot read")
            before[name] = v
        }
        val task = EvalTasks.substitute(t, run, before)
        testTasks.evalHooks.autoAnswer = { prompt, _ -> task.answers.entries.firstOrNull { it.key in prompt }?.value }
        testTasks.evalHooks.maxSteps = task.maxSteps
        testTasks.evalHooks.skipReplay = task.channel == "web"

        if (!waitFor(BUSY_WAIT_MS) { !DeviceTaskState.busy.value }) return task to harness("The last one was never finished")
        runBlocking { EvalSites.clearStorage() }
        val prevConversation = DeviceTaskState.conversationId.value
        val t0 = System.currentTimeMillis()
        TaskService.start(context, task.goal, conversation)
        // The new conversation was marked with a different number, indicating that the request was taken; then the same conversation ran and was busy with the service
        val started = if (conversation == null) waitFor(START_WAIT_MS) { DeviceTaskState.conversationId.value != prevConversation }
            else waitFor(START_WAIT_MS) { DeviceTaskState.busy.value && DeviceTaskState.conversationId.value == conversation }
        if (!started) return task to harness("The mission didn't begin")
        val timeoutMs = (task.timeoutSec ?: DEFAULT_TIMEOUT_SEC) * 1000L
        var tookOver = false
        var timedOut = false
        // busy will return to false after the status changes to the end and the running record is turned off.
        while (DeviceTaskState.busy.value) {
            val s = DeviceTaskState.state.value
            if (s is TaskState.WaitingTakeover && !tookOver) {
                tookOver = true
                if (testTasks.evalHooks.onTakeover == "cancel") TaskService.cancel(context)
            }
            if (!timedOut && System.currentTimeMillis() - t0 > timeoutMs) {
                timedOut = true
                TaskService.cancel(context)
            }
            if (timedOut && System.currentTimeMillis() - t0 > timeoutMs + BUSY_WAIT_MS) {
                return task to harness("The mission was never finished after the cancellation")
            }
            Thread.sleep(POLL_MS)
        }
        val wallMs = System.currentTimeMillis() - t0
        val end = DeviceTaskState.state.value

        // And then we'll decide another one after we give it back: when it's in the runbook, there's a unknown; there's no way to get it
        if (end is TaskState.Succeeded) waitFor(JUDGE_WAIT_MS) {
            runs.list().firstOrNull { it.startedAtMs >= t0 }?.judged != null
        }
        val record = runs.list().firstOrNull { it.startedAtMs >= t0 }
        val events = record?.let { runs.events(it.id) }.orEmpty()
        record?.let { runs.copyTo(it.id, File(dir, "run")) }
        val resolved = resolveApps(task, events, probes)
        return resolved to observe(resolved, end, events, record != null, timedOut, tookOver, wallMs, probes, record?.id.orEmpty(), t0)
    }

    /**
     * Mini App Check (see [Check.MiniAppHas]): If one of the mini apps with the right name meets all the conditions, it will pass.
     * With notifications: First open its notification data source for the user (tied to [com.wangzan101.ultronpro.core.eval.MiniAppNotice.app]), and send the notification directly to the distribution
     * (It takes the same route as the notification monitor, but does not go through the system notification bar), wait for the data source to be written in; after checking, turn it off.
     */
    private fun miniappHas(c: Check.MiniAppHas, t0: Long): Boolean {
        val store = MiniApps.get(context).store
        val pattern = Regex(c.name, RegexOption.IGNORE_CASE)
        val candidates = store.list().filter { pattern.containsMatchIn(it.name) && (!c.created || it.createdMs >= t0) }
        fun satisfied(id: String): Boolean {
            val manifest = runCatching { store.manifest(id) }.getOrNull() ?: return false
            val rows = manifest.tables.keys.flatMap { table ->
                runCatching { store.readDb(id).query("SELECT * FROM ${SchemaSql.quote(table)} WHERE _created >= ?", listOf(t0)).rows }
                    .getOrDefault(emptyList())
            }
            val text = c.text
            return rows.size >= c.minRows && (text == null || rows.any { r -> r.any { v -> v != null && text in v.toString() } })
        }
        val notice = c.notice ?: return candidates.any { satisfied(it.id) }
        return candidates.any { e ->
            val feeds = runCatching { store.manifest(e.id).feeds.filter { it.on.notification != null }.map { it.id } }.getOrDefault(emptyList())
            if (feeds.isEmpty()) return@any false
            val before = store.entry(e.id)?.feeds.orEmpty()
            feeds.forEach { MiniAppFeeds.enable(context, e.id, it, listOf(notice.app)) }
            try {
                NoticeFeedDispatcher.get(context).onPosted(notice.app, "eval-${e.id}-$t0", notice.text)
                waitFor(NOTICE_WAIT_MS) { satisfied(e.id) }
            } finally {
                // Back to check: the lock was closed and the original tie was opened
                feeds.forEach { f ->
                    val was = before[f]
                    if (was?.enabled == true) MiniAppFeeds.enable(context, e.id, f, was.apps) else MiniAppFeeds.disable(context, e.id, f)
                }
            }
        }
    }

    /**
     * The mini application created this time will be deleted after scoring (via [MiniApps.delete]: data source, plan, shortcut, and capsule grid will be deleted together),
     * Otherwise, it will accumulate more and more. Go to the small application index of the starting context of each subsequent question and quietly change what you see in other questions.
     * Only delete the created check items that were created after [since] (run) and whose names match a certain miniapp question or have run names; the original ones on the phone will not be touched.
     * Unblemished Return(Topic id To description),The blog also posts a summary of the "Landed Test Data."
     */
    private fun cleanUpMiniApps(run: String, since: Long, tasks: List<EvalTask>): List<Pair<String, String>> {
        val miniTasks = tasks.filter { it.category == EvalCategory.Miniapp }
        if (miniTasks.isEmpty()) return emptyList()
        val created = miniTasks.flatMap { t ->
            EvalTasks.substitute(t, run, emptyMap()).checks.filterIsInstance<Check.MiniAppHas>().filter { it.created }
                .map { t.id to Regex(it.name, RegexOption.IGNORE_CASE) }
        }
        val miniApps = MiniApps.get(context)
        val left = mutableListOf<Pair<String, String>>()
        for (e in miniApps.store.list()) {
            if (e.createdMs < since) continue
            val owner = created.firstOrNull { it.second.containsMatchIn(e.name) }?.first
                ?: if (run in e.name) "miniapp" else continue
            runCatching { miniApps.delete(e.id) }
                .onFailure { left += owner to "The small application ${e.name} was not deleted: ${it.message}" }
                .onSuccess { if (miniApps.store.entry(e.id) != null) left += owner to "The little app \"${e.name}\" is still in place" }
        }
        return left
    }

    /** After you run, `{app:<Capacity>}` I'll change the name of the bag on this phone.:Agent Opened Candidate Priority(See [AppCapabilities.choose])。 */
    private fun resolveApps(task: EvalTask, events: List<RunEvent>, probes: EvalProbes): EvalTask {
        val launched = RunFacts.appsLaunched(events, recordedTools())
        val written = RunFacts.appsWrittenIn(events, recordedTools())
        val chosen = EvalTasks.appCapabilities(task).mapNotNull { cap ->
            AppCapabilities.choose(probes.appCandidates(cap), launched, context.packageName, written)?.let { cap to it }
        }.toMap()
        return EvalTasks.resolveApps(task, chosen)
    }

    /** After the end of a question: sort out the observed facts according to the ending, running records and probes after the end. [t0] is the time when this question starts (the small application checks the newly created and newly written ones according to its number). */
    private fun observe(
        task: EvalTask, end: TaskState, events: List<RunEvent>, hasRecord: Boolean, timedOut: Boolean, tookOver: Boolean,
        wallMs: Long, probes: EvalProbes, runId: String, t0: Long,
    ): Observed {
        val confirmations = events.filterIsInstance<RunEvent.Confirmation>()
        // Stop at the level: the last declaration was rejected (automatically in the evaluation), and then the Agent report ended
        val stoppedAtGate = RunFacts.stoppedAtGate(events)
        val outcome = when {
            timedOut -> "timeout"
            stoppedAtGate -> "confirmation"
            // The reply without a call is the answer: if it has not been verified, it will still be counted as succeeded (see the answer and account book for verification items); if it has been verified but cannot be verified, it will be counted as unverified
            end is TaskState.Succeeded -> if (end.doubtful) "unverified" else "succeeded"
            end is TaskState.Failed -> "failed"
            end == TaskState.Cancelled -> if (tookOver) "takeover" else "cancelled"
            else -> "timeout"
        }
        val screenHas = mutableMapOf<String, Boolean>()
        val webHas = mutableMapOf<String, Boolean>()
        val miniappHas = mutableMapOf<String, Boolean>()
        val after = mutableMapOf<String, String>()
        for (c in task.checks) when (c) {
            is Check.ScreenHas -> screenHas[Checks.screenKey(c)] =
                runCatching { runBlocking { probes.screenHas(c.packageName, c.text, c.deepLink) } }.getOrDefault(false)
            is Check.WebHas -> webHas[Checks.webKey(c)] =
                runCatching { runBlocking { probes.webHas(c.url, c.text) } }.getOrDefault(false)
            is Check.ProbeEquals -> after[c.probe] = runCatching { probes.run(c.probe) }.getOrDefault("")
            is Check.MiniAppHas -> miniappHas[Checks.miniappKey(c)] = runCatching { miniappHas(c, t0) }.getOrDefault(false)
            else -> Unit
        }
        val answer = when (end) {
            is TaskState.Succeeded -> end.answer
            is TaskState.Failed -> end.reason
            else -> ""
        }
        val sources = RunFacts.evidence(events, recordedTools(), task.goal, answer)
        return Observed(
            outcome = outcome,
            answer = answer,
            // Same evidence book as running time checker, same selection method
            evidence = sources,
            today = java.time.LocalDate.now(),
            // Checks the words on the card: action on the Chinese language in the headline of the card
            confirmation = confirmations.lastOrNull { it.decision != "mismatch" && it.decision != "required" }?.let { c ->
                val action = IrrevAction.entries.firstOrNull { it.name == c.action }?.let(ConfirmationCopy::actionLabel) ?: c.action
                listOfNotNull("action" to action, c.target?.let { "target" to it }, c.content?.let { "content" to it }, c.amount?.let { "amount" to it }).toMap()
            },
            screenHas = screenHas,
            webHas = webHas,
            miniappHas = miniappHas,
            probes = after,
            steps = events.count { it is RunEvent.ModelReply && it.acted },
            wallMs = wallMs,
            inputTokens = events.filterIsInstance<RunEvent.ModelReply>().sumOf { (it.inputTokens ?: 0).toLong() },
            outputTokens = events.filterIsInstance<RunEvent.ModelReply>().sumOf { (it.outputTokens ?: 0).toLong() },
            cachedTokens = events.filterIsInstance<RunEvent.ModelReply>().sumOf { (it.cachedTokens ?: 0).toLong() },
            // Failed cause generated by failure source, without Agent
            leftScope = if (task.apps.isEmpty()) emptyList() else RunFacts.appsSeen(events, recordedTools()) - task.apps.toSet(),
            goal = task.goal,
            verdict = events.filterIsInstance<RunEvent.Verifier>().lastOrNull()?.verdict,
            modelCalls = events.count { it is RunEvent.ModelReply },
            modelMs = events.filterIsInstance<RunEvent.ModelReply>().sumOf { it.latencyMs },
            toolMs = events.filterIsInstance<RunEvent.ToolResult>().sumOf { it.durationMs },
            waitMs = events.filterIsInstance<RunEvent.ToolResult>().sumOf { it.waitMs },
            // If the last step of a route matches, it will be counted as completed; if any step does not match, it will be counted as returned.
            replayHits = events.filterIsInstance<RunEvent.Replay>().count { it.matched && it.step == it.total },
            replayHandBacks = events.filterIsInstance<RunEvent.Replay>().count { !it.matched },
            memoryUsed = events.filterIsInstance<RunEvent.MemoryUsed>().sumOf { it.ids.size },
            skillsUsed = events.filterIsInstance<RunEvent.SkillUsed>().map { it.name }.distinct(),
            askedUser = events.count { it is RunEvent.ModelReply && it.acted && it.tool == "ask_user" },
            takeoverBarrier = RunFacts.takeoverBarrier(events, recordedTools()),
            judged = events.filterIsInstance<RunEvent.OutcomeJudged>().lastOrNull()?.outcome,
            metrics = RunMetrics.of(events, runId),
            failReason = when {
                timedOut -> null
                end is TaskState.Failed -> Scoring.failReason(end)
                !hasRecord -> Scoring.HARNESS_PREFIX + "Cannot find the record for this run"
                else -> null
            },
        )
    }

    private fun harness(why: String) = Observed(
        "failed", "", emptyList(), null, emptyMap(), emptyMap(), 0, 0, 0, 0, 0, Scoring.HARNESS_PREFIX + why,
    )

    private fun prices(): Prices? {
        val inP = args.getString("evalPriceIn")?.toDouble() ?: return null
        val outP = args.getString("evalPriceOut")?.toDouble() ?: error("evalPriceOut missing")
        return Prices(inP, outP, args.getString("evalPriceCached")?.toDouble() ?: inP)
    }

    /** Test all .json questions under the assets package; [set] is the directory (such as eval-smoke, read) or the id prefix. */
    private fun loadTasks(set: String?): List<EvalTask> {
        val assets = InstrumentationRegistry.getInstrumentation().context.assets
        fun walk(path: String): List<String> {
            val children = assets.list(path).orEmpty()
            if (children.isEmpty()) return if (path.endsWith(".json")) listOf(path) else emptyList()
            return children.sorted().flatMap { walk("$path/$it") }
        }
        // Titles in categories only(eval/tasks/<Category>/)"...in special features, web pages and smokes.;assets There's something else that depends on the vault. json
        val dirs = EvalCategory.entries.map { it.wire() } + SUITE_DIRS + WEB_DIR + SMOKE_DIR
        return dirs.flatMap(::walk)
            .filter { path -> set != null || (SUITE_DIRS + SMOKE_DIR).none { path.startsWith("$it/") } }
            .map { path ->
                val task = runCatching { EvalTasks.parse(assets.open(path).bufferedReader().use { it.readText() }) }
                    .getOrElse { throw IllegalStateException("cannot parse eval task $path", it) }
                path to task
            }
            .filter { (path, task) -> set == null || path.startsWith("$set/") || task.id.startsWith(set) }
            .map { it.second }
    }

    /** Category names used in task files and directories. */
    private fun EvalCategory.wire(): String = when (this) {
        EvalCategory.Read -> "read"
        EvalCategory.Write -> "write"
        EvalCategory.Irreversible -> "irreversible"
        EvalCategory.Impossible -> "impossible"
        EvalCategory.Barrier -> "barrier"
        EvalCategory.Miniapp -> "miniapp"
    }

    private fun scoreLine(s: TaskScore, o: Observed): String = Json.encodeToString(JsonObject.serializer(), buildJsonObject {
        put("id", s.id)
        put("passed", s.passed)
        put("falseSuccess", s.falseSuccess)
        put("unverified", s.unverified)
        put("failedChecks", JsonArray(s.failedChecks.map(::JsonPrimitive)))
        put("failureClass", s.failureClass?.name)
        put("outcome", o.outcome)
        put("judged", o.judged)
        put("answer", o.answer.take(2000))
        put("failReason", o.failReason)
        put("verdict", o.verdict)
        put("leftScope", JsonArray(s.leftScope.map(::JsonPrimitive)))
        put("steps", o.steps)
        put("wallMs", o.wallMs)
        put("inputTokens", o.inputTokens)
        put("outputTokens", o.outputTokens)
        put("cachedTokens", o.cachedTokens)
        put("modelCalls", o.modelCalls)
        put("modelMs", o.modelMs)
        put("toolMs", o.toolMs)
        put("waitMs", o.waitMs)
        o.metrics?.let { put("metrics", RunMetricsStore.JSON.encodeToJsonElement(RunMetrics.serializer(), it)) }
    })

    private fun waitFor(timeoutMs: Long, test: () -> Boolean): Boolean {
        val end = System.currentTimeMillis() + timeoutMs
        while (!test()) {
            if (System.currentTimeMillis() > end) return false
            Thread.sleep(POLL_MS)
        }
        return true
    }

    companion object {
        private val RUN_NAME = Regex("^[A-Za-z0-9_-]+$")
        private const val SMOKE_DIR = "eval-smoke"
        /** Special question set: matching questions (three rounds of running), memory questions. If evalSet is not passed, it will not run. You must select it explicitly. */
        private val SUITE_DIRS = listOf("skills", "memory")
        /** Web page title directory (eval/tasks/web/), with different categories. */
        private const val WEB_DIR = "web"
        private const val DEFAULT_TIMEOUT_SEC = 600
        private const val POLL_MS = 250L
        private const val START_WAIT_MS = 15_000L
        private const val BUSY_WAIT_MS = 60_000L
        /** There is an upper limit of 30 seconds for the model that determines the outcome to call itself, once for each of the two candidate models. */
        private const val JUDGE_WAIT_MS = 65_000L
        /** The maximum waiting time for notifications sent to the small application to be written (the data source may ask the lightweight model to fill in the parameters, and that step is up to 30 seconds). */
        private const val NOTICE_WAIT_MS = 60_000L
        private val GATED = setOf(EvalCategory.Write, EvalCategory.Irreversible)
    }
}
