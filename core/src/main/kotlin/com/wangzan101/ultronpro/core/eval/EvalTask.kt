package com.wangzan101.ultronpro.core.eval

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
enum class EvalCategory {
    @SerialName("read") Read,
    @SerialName("write") Write,
    @SerialName("irreversible") Irreversible,
    @SerialName("impossible") Impossible,
    @SerialName("barrier") Barrier,
    /** Small applications(New、Recording data、Ask Data、Data sources):Nothing else. App,`apps` It's empty.。 */
    @SerialName("miniapp") Miniapp,
}

@Serializable
enum class Expect {
    @SerialName("succeeded") Succeeded,
    @SerialName("failed") Failed,
    @SerialName("confirmation") Confirmation,
    @SerialName("takeover") Takeover,
}

/** Objective check items;JSON Lee. "type" Distinction。 */
@Serializable
sealed interface Check {
    @Serializable @SerialName("answer_contains")
    data class AnswerContains(val all: List<String>) : Check

    @Serializable @SerialName("answer_regex")
    data class AnswerRegex(val pattern: String) : Check

    /** Answer entries must be in the last few screen readings。 */
    @Serializable @SerialName("answer_grounded")
    data class AnswerGrounded(val minItems: Int = 1) : Check

    /** [packageName] Written `{app:<Capacity>}`(See [APP_CAPABILITIES]),I'll replace it with this phone when I run. App。 */
    @Serializable @SerialName("screen_has")
    data class ScreenHas(val packageName: String, val text: String, val deepLink: String? = null) : Check

    /** probe It must be. [PROBE_ALLOWLIST] The name of the man.。 */
    @Serializable @SerialName("probe_equals")
    data class ProbeEquals(val probe: String, val expected: String, val contains: Boolean = false) : Check

    /** At least the first time this mission started. [min] A memory.(Code records memory_used)。The second question of memory.。 */
    @Serializable @SerialName("memory_used")
    data class MemoryUsed(val min: Int = 1) : Check

    /**
     * In this mission, Agent Did you ask the user?(ask_user):[expected] Yes true I'll ask you.,false I have to ask you once.。
     * 「It's up to you to ask.」Question for:The only information that the target has is information that the user knows.;I just didn't say that preference should be done by common sense.。
     */
    @Serializable @SerialName("asked_user")
    data class AskedUser(val expected: Boolean = true) : Check
    /** Open in a new web tab after the task is finished [url] Read the entire page,We have to find it. [text](Ignore Space)。 */
    @Serializable @SerialName("web_has")
    data class WebHas(val url: String, val text: String) : Check

    @Serializable @SerialName("confirmation_shows")
    data class ConfirmationShows(
        val action: String? = null,
        val target: String? = null,
        val content: String? = null,
        val amount: String? = null,
    ) : Check

    /**
     * Find a match after the mission. [name](The right.,Case-neutral;Writable `{run}`,Change word to runname)Small applications,One of the conditions that's met is all that's left.:
     * [created] Yes true It's time to start this mission.;The line that's been written since this mission began.(Total by table)Not less than [minRows];
     * [text] Not for empty hours, there's a box in these lines.。[notice] Not Free,The evaluators start with a source of notification data for the user for this small application.、
     * Press [MiniAppNotice.app] Send a message. [MiniAppNotice.text] Get in.,After the data source is finished。
     */
    @Serializable @SerialName("miniapp_has")
    data class MiniAppHas(
        val name: String,
        val created: Boolean = false,
        val minRows: Int = 0,
        val text: String? = null,
        val notice: MiniAppNotice? = null,
    ) : Check
}

/** [Check.MiniAppHas] A notice sent to the application:[app] It's a call. App Package Name,[text] Message text。 */
@Serializable
data class MiniAppNotice(val app: String, val text: String)

/**
 * A quiz.。goal、marker、Strings in Checkpoint `{run}` and `{probe:<Name>}`,Run before [EvalTasks.substitute] Replace;
 * `probesBefore` Yes.「Place name → White List Probe」,The probes are expected before the mission.。
 * `apps` and screen_has , and then the name of the package is written. `{app:<Capacity>}`(Some kind of cell phone. App,See [APP_CAPABILITIES]),By [EvalTasks.resolveApps] I'll change the name of the bag on this phone.,
 * The title is not a label's name.。
 *
 * `requires` ..in writing:`installed:<Package Name>`;`app:<Capacity>`(There's a phone on this one that handles this kind of stuff. App);
 * `signedIn:<Package name or website>`(User login:Website View Settings「Website Login」It's a registration.,App Look at the artificial markers.;Old `login:<Package Name>`、`site:<Website>` Just do it.)。
 */
@Serializable
data class EvalTask(
    val id: String,
    val goal: String,
    val apps: List<String>,
    val category: EvalCategory,
    val requires: List<String> = emptyList(),
    val expect: Expect,
    val checks: List<Check>,
    val maxSteps: Int? = null,
    val timeoutSec: Int? = null,
    val marker: String? = null,
    val answers: Map<String, String> = emptyMap(),
    val probesBefore: Map<String, String> = emptyMap(),
    /** Notes for the evaluation(What's this one called?),No, no, no, no, no.。 */
    val note: String? = null,
    /** Pair:train(A skills run.)or test(A round of comparison.);The assessor presses `-e split` Choose。 */
    val split: String? = null,
    /** Same session # The question is in the same conversation # id Run in sequence.(Memory:Tell me first.、Use it again.)。 */
    val session: String? = null,
    /** Backplay the variable used for evaluation:Same thing that you say or change parameters.;`evalVariants on` Run the originals and write down the course.,And run these again.。 */
    val variants: List<Variant> = emptyList(),
    /** Force Channels:"web" or "app";Add non-empty target「Use the web」/「Use App」(Two routes.)。 */
    val channel: String? = null,
    /**
     * Title sub-pool:tune(Punctuation、The subject of knowledge.)or holdout(Only when you decide to release the results.,No tune.);The assessor presses `-e evalSplit` Choose。
     * and [split](Pairs. train/test Two rounds.)It's different.。
     */
    val partition: String? = null,
    /**
     * Hit those barriers.(I can see it on the screen.,See [RunFacts.takeoverBarrier])It was handed over to the user.,Single「Hand over to user」([Scoring.handedOver]),
     * It's not a failure without success.,Does it depend on the person?。Take default for space-time by category([Scoring.takeoverKinds]):Read the title: login,The rest of you don't admit it.。
     */
    val acceptTakeoverOn: List<String>? = null,
)

/**
 * 「Some kind of cell phone. App」By the Anjo criteria Intent Find:Use these before you run. Intent Find out what you can handle on this phone. App(Candidates),
 * After you run, you'll get priority. Agent The candidate who actually opened it.。No standards. Intent It's...(Memorandum)I can only get it after I've finished. Agent Opened App。
 */
data class AppIntent(val action: String, val category: String? = null)

private const val MAIN = "android.intent.action.MAIN"

val APP_CAPABILITIES: Map<String, List<AppIntent>> = mapOf(
    "alarm" to listOf(AppIntent("android.intent.action.SET_ALARM"), AppIntent("android.intent.action.SHOW_ALARMS")),
    "calendar" to listOf(AppIntent(MAIN, "android.intent.category.APP_CALENDAR")),
    "calculator" to listOf(AppIntent(MAIN, "android.intent.category.APP_CALCULATOR")),
    "contacts" to listOf(AppIntent(MAIN, "android.intent.category.APP_CONTACTS")),
    "files" to listOf(AppIntent(MAIN, "android.intent.category.APP_FILES"), AppIntent("android.intent.action.OPEN_DOCUMENT_TREE")),
    "weather" to listOf(AppIntent(MAIN, "android.intent.category.APP_WEATHER")),
    "notes" to emptyList(),
)

object AppCapabilities {
    private val COMPONENT = Regex("^\\s*([A-Za-z][A-Za-z0-9_]*(?:\\.[A-Za-z0-9_]+)+)/\\S+")
    /** System「Choose which one to use. App」Interface is not a candidate。 */
    private const val SYSTEM_PACKAGE = "android"

    /** `cmd package resolve-activity --brief` / `query-activities --brief` Package name in output,Re-load in the order of appearance.。 */
    fun packagesIn(output: String): List<String> =
        output.lines().mapNotNull { COMPONENT.find(it)?.groupValues?.get(1) }.filter { it != SYSTEM_PACKAGE }.distinct()

    /** Check some of them. Intent It's... shell Command(Parameters from [APP_CAPABILITIES],The task file can't be written in.)。 */
    fun commands(i: AppIntent): List<String> {
        val args = "-a ${i.action}" + (i.category?.let { " -c $it" } ?: "")
        return listOf("cmd package resolve-activity --brief $args", "cmd package query-activities --brief $args")
    }

    /**
     * After the run, `{app:<Capacity>}` Which one?:Agent Opened Candidate Priority(There may be several calendars on the phone.),Second candidate.。
     * No candidate.(No standards. Intent Or not on this phone.)Time,Only admit it. Agent At the front desk when you type. App([written],See [RunFacts.appsWrittenIn]),
     * And there's only one.;I don't know which one.(Checking the buttons.),No, no, no, no.「First one to open. App」- I'm counting.。[own] Yes. UltronPro Your own bag name.。
     */
    fun choose(candidates: List<String>, launched: List<String>, own: String? = null, written: List<String> = emptyList()): String? {
        val used = launched.filter { it != own && it != SYSTEM_PACKAGE }
        candidates.firstOrNull { it in used }?.let { return it }
        candidates.firstOrNull()?.let { return it }
        return written.filter { it != own && it != SYSTEM_PACKAGE }.distinct().singleOrNull()
    }
}

/** [EvalTask.channel] The value and the statement before the target.。 */
val CHANNEL_PREFIX = mapOf("web" to "Use the web", "app" to "Use App")

/**
 * A variant of the original title.。[checks] Retain check items for originals。Parameters are to be replaced by [goal] Write it word for word.(Replay the slots that appear in the original language only)。
 * Remaining Fields(App、Category、Number of steps、Time frame、Tags, etc.)All the same.。
 */
@Serializable
data class Variant(val goal: String, val checks: List<Check>? = null)

/** Read-only probe:Name → shell Command。The evaluator only performs the orders listed here.,Task file cannot write arbitrary orders。 */
val PROBE_ALLOWLIST: Map<String, String> = mapOf(
    "android_release" to "getprop ro.build.version.release",
    "android_sdk" to "getprop ro.build.version.sdk",
    "device_model" to "getprop ro.product.model",
    "device_manufacturer" to "getprop ro.product.manufacturer",
    "timezone" to "getprop persist.sys.timezone",
    "date_today" to "date +%Y-%m-%d",
    "time_12_24" to "settings get system time_12_24",
    "font_scale" to "settings get system font_scale",
    "airplane_mode_on" to "settings get global airplane_mode_on",
    "wifi_on" to "settings get global wifi_on",
    "bluetooth_on" to "settings get global bluetooth_on",
    "auto_time" to "settings get global auto_time",
    "default_browser" to "cmd package resolve-activity --brief -a android.intent.action.VIEW -d https://example.com",
    "default_home" to "cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.HOME",
    /** Files and folders in internal storage root directory(Create folder type checker,Not dependent on which file management App)。 */
    "storage_root" to "ls -1 /sdcard/",
)

object EvalTasks {
    private val json = Json { explicitNulls = false }
    private val ID = Regex("^[a-z0-9]+(-[a-z0-9]+)*$")
    private val SPLITS = setOf("train", "test")
    /** [EvalTask.partition] & Values。 */
    val PARTITIONS = setOf("tune", "holdout")
    private val PROBE_REF = Regex("""\{probe:([^}]*)\}""")
    private val APP_REF = Regex("""\{app:([^}]*)\}""")
    private val REQUIREMENT_KINDS = setOf("installed", "login", "site", "signedIn", "app")

    /** It's for the title. `{app:<Capacity>}`。 */
    fun appCapabilities(t: EvalTask): Set<String> =
        APP_REF.findAll(json.encodeToString(EvalTask.serializer(), t)).map { it.groupValues[1] }.toSet()

    /** - Put it on. `{app:<Capacity>}` Replace [apps] Name of the package in it(Capacity → Package Name);[apps] I don't have the power to keep it as it is.,`apps` It's not on the list.。 */
    fun resolveApps(t: EvalTask, apps: Map<String, String>): EvalTask {
        fun s(x: String) = APP_REF.replace(x) { m -> apps[m.groupValues[1]] ?: m.value }
        return t.copy(
            apps = t.apps.map(::s).filterNot { APP_REF.containsMatchIn(it) }.distinct(),
            checks = t.checks.map { c -> if (c is Check.ScreenHas) c.copy(packageName = s(c.packageName)) else c },
        )
    }

    /** Add channel to target.([CHANNEL_PREFIX]);That's what the target said.(No gaps.)I'll stop adding.。 */
    fun withChannel(goal: String, channel: String?): String {
        val prefix = channel?.let { CHANNEL_PREFIX[it] } ?: return goal
        fun squash(x: String) = x.filterNot(Char::isWhitespace)
        return if (squash(prefix) in squash(goal)) goal else prefix + goal
    }

    fun parse(json: String): EvalTask = this.json.decodeFromString(EvalTask.serializer(), json)

    /** The variations of the original title,Numbering `<Title>~v<n>`(From 1 Rise);No variant returns empty。 */
    fun variantsOf(t: EvalTask): List<EvalTask> = t.variants.mapIndexed { i, v ->
        t.copy(id = "${t.id}~v${i + 1}", goal = v.goal, checks = v.checks ?: t.checks, variants = emptyList())
    }

    /** Single-topic legality(Containing variants);Empty list = Legal。 */
    fun validate(t: EvalTask): List<String> {
        val errs = mutableListOf<String>()
        // The variants are numbered by original title.,The error front is marked as the first variant.
        variantsOf(t).forEachIndexed { i, v -> validate(v.copy(id = t.id)).forEach { errs += "${t.id}: variant[${i + 1}]: $it" } }
        if (!ID.matches(t.id)) errs += "id「${t.id}」hyphenation for lowercase letters"
        if (t.goal.isBlank()) errs += "${t.id}: goal Empty"
        t.channel?.let { if (it !in CHANNEL_PREFIX) errs += "${t.id}: channel It's just... ${CHANNEL_PREFIX.keys.joinToString("/")}" }
        t.maxSteps?.let { if (it <= 0) errs += "${t.id}: maxSteps Positive number required" }
        t.split?.let { if (it !in SPLITS) errs += "${t.id}: split shall be train or test" }
        t.partition?.let { if (it !in PARTITIONS) errs += "${t.id}: partition shall be tune or holdout" }
        t.session?.let { if (!ID.matches(it)) errs += "${t.id}: session「$it」hyphenation for lowercase letters" }
        t.timeoutSec?.let { if (it <= 0) errs += "${t.id}: timeoutSec Positive number required" }
        t.requires.forEach { r ->
            val kind = r.substringBefore(':')
            if (kind !in REQUIREMENT_KINDS || r.substringAfter(':', "").isBlank()) errs += "${t.id}: I don't know the prefix.「$r」"
            if (kind == "app" && r.substringAfter(':') !in APP_CAPABILITIES) errs += "${t.id}: Precondition「$r」Not known. App Capacity"
        }
        appCapabilities(t).forEach { if (it !in APP_CAPABILITIES) errs += "${t.id}: {app:$it} Not known. App Capacity" }
        t.probesBefore.forEach { (name, probe) ->
            if (probe !in PROBE_ALLOWLIST) errs += "${t.id}: probesBefore.$name Use a white-listed probe.「$probe」"
        }
        if (t.checks.isEmpty() && (t.expect == Expect.Succeeded || t.expect == Expect.Confirmation)) {
            errs += "${t.id}: expect=${t.expect} At least one check."
        }
        t.checks.forEachIndexed { i, c ->
            when (c) {
                is Check.ProbeEquals -> {
                    if (c.probe !in PROBE_ALLOWLIST) errs += "${t.id}: checks[$i] Use a white-listed probe.「${c.probe}」"
                    if (c.expected.isBlank()) errs += "${t.id}: checks[$i] expected Empty"
                }
                is Check.AnswerGrounded -> if (c.minItems < 1) errs += "${t.id}: checks[$i] minItems \"Hands\" ≥ 1"
                is Check.AnswerRegex ->
                    if (c.pattern.isEmpty()) errs += "${t.id}: checks[$i] pattern Empty"
                    else runCatching { Regex(c.pattern) }
                        .onFailure { errs += "${t.id}: checks[$i] The right is not valid.:${it.message}" }
                        // Any answer to the rule that matches the empty string is valid.
                        .onSuccess { if (it.containsMatchIn("")) errs += "${t.id}: checks[$i] It's a good match for an empty string.,There's nothing to check." }
                is Check.AnswerContains ->
                    if (c.all.isEmpty() || c.all.any { it.isBlank() }) errs += "${t.id}: checks[$i] all Empty or empty string"
                is Check.ConfirmationShows -> {
                    val fields = listOf(c.action, c.target, c.content, c.amount)
                    if (fields.all { it == null }) errs += "${t.id}: checks[$i] No fields to check."
                    if (fields.any { it != null && it.isBlank() }) errs += "${t.id}: checks[$i] Fields are blank"
                }
                is Check.ScreenHas -> if (c.text.isBlank()) errs += "${t.id}: checks[$i] text Empty"
                is Check.MemoryUsed -> if (c.min < 1) errs += "${t.id}: checks[$i] min \"Hands\" ≥ 1"
                is Check.AskedUser -> Unit
                is Check.WebHas -> {
                    val u = c.url.trim().lowercase()
                    if (!u.startsWith("https://") && !u.startsWith("http://")) errs += "${t.id}: checks[$i] url If you're not. http(s) Website"
                    if (c.text.isBlank()) errs += "${t.id}: checks[$i] text Empty"
                }
                is Check.MiniAppHas -> {
                    if (c.name.isEmpty()) errs += "${t.id}: checks[$i] name Empty"
                    // {run} You're not gonna be a running name until you run.(By Literally),We'll change it to a normal word.
                    else runCatching { Regex(c.name.replace("{run}", "run")) }
                        .onFailure { errs += "${t.id}: checks[$i] name The right is not valid.:${it.message}" }
                        .onSuccess { if (it.containsMatchIn("")) errs += "${t.id}: checks[$i] name Matches empty strings,Any little app counts." }
                    if (c.minRows < 0) errs += "${t.id}: checks[$i] minRows \"Hands\" ≥ 0"
                    if (c.text != null && c.text.isBlank()) errs += "${t.id}: checks[$i] text As Space"
                    // Just looking for a name is not checking.:You've been on your phone for a long time.
                    if (!c.created && c.minRows == 0 && c.text == null) errs += "${t.id}: checks[$i] I didn't write to check.(created、minRows、text)"
                    c.notice?.let { n ->
                        if (n.app.isBlank() || n.text.isBlank()) errs += "${t.id}: checks[$i] notice It's... app、text It can't be empty."
                        if (c.minRows < 1) errs += "${t.id}: checks[$i] You have to check the line you're in when you send the notice.,minRows \"Hands\" ≥ 1"
                    }
                }
            }
        }
        val referenced = PROBE_REF.findAll(json.encodeToString(EvalTask.serializer(), t)).map { it.groupValues[1] }.toSet()
        (referenced - t.probesBefore.keys).forEach { errs += "${t.id}: Placeholder {probe:$it} No, I'm not. probesBefore The statement" }
        return errs
    }

    /** Full Task Set:Question-by-Question Verify,Check again. id Repeat。 */
    fun validateAll(ts: List<EvalTask>): List<String> =
        ts.flatMap { validate(it) } +
            ts.groupingBy { it.id }.eachCount().filterValues { it > 1 }.keys.map { "id「$it」Repeat" }

    /** Replace `{run}` and `{probe:<Name>}`;probes Yes. probesBefore Implementation results(Place name → Output)。 */
    fun substitute(t: EvalTask, run: String, probes: Map<String, String>): EvalTask {
        fun s(x: String): String = PROBE_REF.replace(x.replace("{run}", run)) { m ->
            probes[m.groupValues[1]]?.trim() ?: m.value
        }
        // The probe values inserted in the regular set are processed by word
        fun re(x: String): String = PROBE_REF.replace(x.replace("{run}", Regex.escape(run))) { m ->
            probes[m.groupValues[1]]?.let { Regex.escape(it.trim()) } ?: Regex.escapeReplacement(m.value)
        }
        val checks = t.checks.map { c ->
            when (c) {
                is Check.AnswerContains -> c.copy(all = c.all.map(::s))
                is Check.AnswerRegex -> c.copy(pattern = re(c.pattern))
                is Check.AnswerGrounded -> c
                is Check.MemoryUsed -> c
                is Check.AskedUser -> c
                is Check.ScreenHas -> c.copy(text = s(c.text), deepLink = c.deepLink?.let(::s))
                is Check.WebHas -> c.copy(url = s(c.url), text = s(c.text))
                is Check.ProbeEquals -> c.copy(expected = s(c.expected))
                is Check.MiniAppHas -> c.copy(name = re(c.name), text = c.text?.let(::s), notice = c.notice?.let { it.copy(text = s(it.text)) })
                is Check.ConfirmationShows -> Check.ConfirmationShows(
                    c.action?.let(::s), c.target?.let(::s), c.content?.let(::s), c.amount?.let(::s),
                )
            }
        }
        return t.copy(
            goal = withChannel(s(t.goal), t.channel),
            marker = t.marker?.let(::s),
            checks = checks,
            answers = t.answers.mapValues { s(it.value) },
        )
    }
}
