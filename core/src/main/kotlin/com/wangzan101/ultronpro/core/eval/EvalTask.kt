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
    /** Mini apps (create new, record data, ask for data, data source): don't open other apps, `apps` can be left empty. */
    @SerialName("miniapp") Miniapp,
}

@Serializable
enum class Expect {
    @SerialName("succeeded") Succeeded,
    @SerialName("failed") Failed,
    @SerialName("confirmation") Confirmation,
    @SerialName("takeover") Takeover,
}

/** objective check-in items; JSON is distinguished by "type". */
@Serializable
sealed interface Check {
    @Serializable @SerialName("answer_contains")
    data class AnswerContains(val all: List<String>) : Check

    @Serializable @SerialName("answer_regex")
    data class AnswerRegex(val pattern: String) : Check

    /** Answer entries must appear in the last few screen reads. */
    @Serializable @SerialName("answer_grounded")
    data class AnswerGrounded(val minItems: Int = 1) : Check

    /** [packageName] can be written as '{app:<Ability>}' (see [APP_CAPABILITIES]), and when running, switch to the app on this phone. */
    @Serializable @SerialName("screen_has")
    data class ScreenHas(val packageName: String, val text: String, val deepLink: String? = null) : Check

    /** probe must be a name in [PROBE_ALLOWLIST]. */
    @Serializable @SerialName("probe_equals")
    data class ProbeEquals(val probe: String, val expected: String, val contains: Boolean = false) : Check

    /** This mission begins with at least [min] memories (code memory_used). Used for the second question in the memorization question. */
    @Serializable @SerialName("memory_used")
    data class MemoryUsed(val min: Int = 1) : Check

    /**
     * In this task, did the Agent ask the user (ask_user): [expected] must be asked if true, not asked if false.
     * For the "Should I ask or decide for myself" question: if the target lacks information only the user knows, then ask it; But without saying preferences, they should be set and explained according to common sense.
     */
    @Serializable @SerialName("asked_user")
    data class AskedUser(val expected: Boolean = true) : Check
    /** After the task ends, open [url] in a new webpage tab to read the entire page, making sure you can find [text] (ignore blank space). */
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
     * After the task ends, find a name to match [name] (regexical, case-insensitive; You can write `{run}`, convert the literal value to the runname) small application. If one of the following conditions is met, it passes:
     * [created] must be created in this task if set to true; Since the start of this task, the total number of rows (tables) written in is no less than [minRows];
     * [text] When not empty, there must be a cell in these rows containing it. [notice] When not null, the reviewer first opens the notification data source for this mini app for the user,
     * Send a [[[1] notification from [MiniAppNotice.app], then count the lines once the data source is written.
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

/** [Check.MiniAppHas] A notification sent to the mini-app: [app] is the name of the app package that sent the notification, and [text] is the notification text. */
@Serializable
data class MiniAppNotice(val app: String, val text: String)

/**
 * A question for evaluation. Strings in goal, marker, and checklist can be written as '{run}' and '{probe:<Name>}', and replaced with [EvalTasks.substitute] before running;
 * `probesBefore` is the "placeholder name → whitelist probe name." Before running the task, these probes are executed to obtain the expected value.
 * The package names 'apps' and screen_has can be written as '{<Ability>app: }` (for a certain type of app that comes with the phone, see [APP_CAPABILITIES]), replacing [EvalTasks.resolveApps] with the package name on this phone,
 * The title does not pin the name of a particular brand's bag.
 *
 * The way 'requires' is written: 'installed:<Package name>'; 'app:<Ability>' (There is an app on this phone to handle these kinds of things);
 * 'signedIn:<Package name or website>' (User logged in: Website registration under "Website Login" settings, app manual tagging; The old forms 'login:<Package name>', ['site:<Website>' are still recognized).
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
    /** Explanation for the reviewers (why this question was asked this way), not used by the evaluator. */
    val note: String? = null,
    /** Pairing questions: train (a skill learning run) or test (a comparative run); The reviewer selects `-e split`. */
    val split: String? = null,
    /** Questions from the same session run in the same conversation in the order of ID (memorization questions: tell first, then use). */
    val session: String? = null,
    /** Variants used for replay reviews: the same thing that changes the phrase or parameter; `evalVariants on` First, run the original question and note the route, then run on to these parts. */
    val variants: List<Variant> = emptyList(),
    /** Mandatory channels: "web" or "app"; When not free, add "Use Web" / "Use App" before the target (for comparing the two routes). */
    val channel: String? = null,
    /**
     * Question pooling: tune (questions for adjusting prompts or knowledge) or holdout (only checking results when deciding to publish, not for adjustment); The reviewer selects `-e evalSplit`.
     * and [split] (the train/test rounds of pairing questions) are two different things.
     */
    val partition: String? = null,
    /**
     * If you hit these obstacles (visible on the screen, see [RunFacts.takeoverBarrier]) and hand over to the user, list them separately as 'Handed Over to User' ([Scoring.handedOver]),
     * It doesn't count as a success, nor another failure; whether it counts is up to people. If empty, default is set by category ([Scoring.takeoverKinds]): for reading class questions, login is used; other types are not recognized.
     */
    val acceptTakeoverOn: List<String>? = null,
)

/**
 * "A certain type of app built to the phone" is searched according to Android standard intents: before digressing, use these intents to find the apps (candidates) that the phone can handle,
 * After finishing, prioritize the candidate that the agent has actually opened. Memos without standard Intents can only be used after running to retrieve apps opened by the Agent.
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
    /** The system's "Choose Which App" interface is not a candidate. */
    private const val SYSTEM_PACKAGE = "android"

    /** `cmd package resolve-activity --brief` / [`query-activities --brief` Package names in output are deduplicated in the order they appear. */
    fun packagesIn(output: String): List<String> =
        output.lines().mapNotNull { COMPONENT.find(it)?.groupValues?.get(1) }.filter { it != SYSTEM_PACKAGE }.distinct()

    /** Check the shell command for an Intent (parameter from [APP_CAPABILITIES], task file cannot be written). */
    fun commands(i: AppIntent): List<String> {
        val args = "-a ${i.action}" + (i.category?.let { " -c $it" } ?: "")
        return listOf("cmd package resolve-activity --brief $args", "cmd package query-activities --brief $args")
    }

    /**
     * After the run, '{app:<Ability>}' select which package: prioritize candidates the agent has opened (there may be several calendars on your phone), then the first candidate.
     * When there are no candidates (no standard intent or not found on this phone), only the Agent typing app in the foreground is recognized ([written], see [[RunFacts.appsWrittenIn]),
     * And there is only one; You never know which one it will be (check and click 'Didn't find it'), so don't use the 'first app you open' to fill the numbers. [own] is ULTRON-PRO's own package name.
     */
    fun choose(candidates: List<String>, launched: List<String>, own: String? = null, written: List<String> = emptyList()): String? {
        val used = launched.filter { it != own && it != SYSTEM_PACKAGE }
        candidates.firstOrNull { it in used }?.let { return it }
        candidates.firstOrNull()?.let { return it }
        return written.filter { it != own && it != SYSTEM_PACKAGE }.distinct().singleOrNull()
    }
}

/** [EvalTask.channel] and the statement added before the target. */
val CHANNEL_PREFIX = mapOf("web" to "Using the web", "app" to "Using the app")

/**
 * A variant of the original question. [checks] is the empty checklist that continues from the original question. When changing parameters, you must write them word by word in [goal] (playback only recognizes the slot values that appeared in the original sentence).
 * Other fields (App, Category, Steps, Time Limit, Markers, etc.) follow the original question.
 */
@Serializable
data class Variant(val goal: String, val checks: List<Check>? = null)

/** Read-only device probe: name → shell command. The reviewer only executes the commands listed here; the task file cannot write arbitrary commands. */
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
    /** Internal storage of files and folders in the root directory (for folder creation and class checking, not dependent on any file management app). */
    "storage_root" to "ls -1 /sdcard/",
)

object EvalTasks {
    private val json = Json { explicitNulls = false }
    private val ID = Regex("^[a-z0-9]+(-[a-z0-9]+)*$")
    private val SPLITS = setOf("train", "test")
    /** The value of [EvalTask.partition]. */
    val PARTITIONS = setOf("tune", "holdout")
    private val PROBE_REF = Regex("""\{probe:([^}]*)\}""")
    private val APP_REF = Regex("""\{app:([^}]*)\}""")
    private val REQUIREMENT_KINDS = setOf("installed", "login", "site", "signedIn", "app")

    /** The '{app:<Ability>}' used in the question. */
    fun appCapabilities(t: EvalTask): Set<String> =
        APP_REF.findAll(json.encodeToString(EvalTask.serializer(), t)).map { it.groupValues[1] }.toSet()

    /** Replace '{app:<Ability>}' with the package name in [apps] (Ability → package name); Abilities not in [apps] are kept as is, and those not replaced in the `apps` list are removed. */
    fun resolveApps(t: EvalTask, apps: Map<String, String>): EvalTask {
        fun s(x: String) = APP_REF.replace(x) { m -> apps[m.groupValues[1]] ?: m.value }
        return t.copy(
            apps = t.apps.map(::s).filterNot { APP_REF.containsMatchIn(it) }.distinct(),
            checks = t.checks.map { c -> if (c is Check.ScreenHas) c.copy(packageName = s(c.packageName)) else c },
        )
    }

    /** Add the channel statement before the target ([CHANNEL_PREFIX]); If the goal already says this (excluding blanks), no further additions will be made. */
    fun withChannel(goal: String, channel: String?): String {
        val prefix = channel?.let { CHANNEL_PREFIX[it] } ?: return goal
        fun squash(x: String) = x.filterNot(Char::isWhitespace)
        return if (squash(prefix) in squash(goal)) goal else prefix + goal
    }

    fun parse(json: String): EvalTask = this.json.decodeFromString(EvalTask.serializer(), json)

    /** Variants of the original question, numbered '<Original title>~v<n>' (starting from 1); No variants return empty. */
    fun variantsOf(t: EvalTask): List<EvalTask> = t.variants.mapIndexed { i, v ->
        t.copy(id = "${t.id}~v${i + 1}", goal = v.goal, checks = v.checks ?: t.checks, variants = emptyList())
    }

    /** Legality of individual questions (including all variants); Empty list = Valid. */
    fun validate(t: EvalTask): List<String> {
        val errs = mutableListOf<String>()
        // Variants are checked by their original question numbers; the error is marked before which variant it is
        variantsOf(t).forEachIndexed { i, v -> validate(v.copy(id = t.id)).forEach { errs += "${t.id}: variant[${i + 1}]: $it" } }
        if (!ID.matches(t.id)) errs += "The id \"${t.id}\" must be a lowercase letter numeric with a hyphen"
        if (t.goal.isBlank()) errs += "${t.id}: goal is empty"
        t.channel?.let { if (it !in CHANNEL_PREFIX) errs += "${t.id}: channel can only be ${CHANNEL_PREFIX.keys.joinToString("/")}" }
        t.maxSteps?.let { if (it <= 0) errs += "${t.id}: maxSteps must be positive" }
        t.split?.let { if (it !in SPLITS) errs += "${t.id}: split must be train or test" }
        t.partition?.let { if (it !in PARTITIONS) errs += "${t.id}: partition must be tune or holdout" }
        t.session?.let { if (!ID.matches(it)) errs += "${t.id}: session \"$it\" must be a lowercase alphanumeric with a hyphen" }
        t.timeoutSec?.let { if (it <= 0) errs += "${t.id}: timeoutSec must be positive" }
        t.requires.forEach { r ->
            val kind = r.substringBefore(':')
            if (kind !in REQUIREMENT_KINDS || r.substringAfter(':', "").isBlank()) errs += "${t.id}: Unfamiliar precondition \"$r\""
            if (kind == "app" && r.substringAfter(':') !in APP_CAPABILITIES) errs += "${t.id}: The prerequisite \"$r\" is not a known App capability"
        }
        appCapabilities(t).forEach { if (it !in APP_CAPABILITIES) errs += "${t.id}: {app:$it} is not a known App capability" }
        t.probesBefore.forEach { (name, probe) ->
            if (probe !in PROBE_ALLOWLIST) errs += "${t.id}: probesBefore. [$name Used an unwhitelisted probe \"[$probe\""
        }
        if (t.checks.isEmpty() && (t.expect == Expect.Succeeded || t.expect == Expect.Confirmation)) {
            errs += "${t.id}: expect=${t.expect} There must be at least one checklist"
        }
        t.checks.forEachIndexed { i, c ->
            when (c) {
                is Check.ProbeEquals -> {
                    if (c.probe !in PROBE_ALLOWLIST) errs += "${t.id}: checks[[$i] Used a probe from outside the whitelist \"${c.probe}\""
                    if (c.expected.isBlank()) errs += "${t.id}: checks[$i] expected is empty"
                }
                is Check.AnswerGrounded -> if (c.minItems < 1) errs += "${t.id}: checks[$i] minItems must be ≥ 1"
                is Check.AnswerRegex ->
                    if (c.pattern.isEmpty()) errs += "${t.id}: checks[$i] pattern \u4e3a\u7a7a"
                    else runCatching { Regex(c.pattern) }
                        .onFailure { errs += "${t.id}: checks[$i] \u6b63\u5219\u65e0\u6548:${it.message}" }
                        // Regular regex that matches an empty string holds for any answer
                        .onSuccess { if (it.containsMatchIn("")) errs += "${t.id}: checks[$i] \u6b63\u5219\u80fd\u5339\u914d\u7a7a\u4e32,\u6838\u5bf9\u4e0d\u4e86\u4efb\u4f55\u4e1c\u897f" }
                is Check.AnswerContains ->
                    if (c.all.isEmpty() || c.all.any { it.isBlank() }) errs += "${t.id}: checks[$i] all is empty or contains empty strings"
                is Check.ConfirmationShows -> {
                    val fields = listOf(c.action, c.target, c.content, c.amount)
                    if (fields.all { it == null }) errs += "${t.id}: checks[$i] No fields to be checked"
                    if (fields.any { it != null && it.isBlank() }) errs += "${t.id}: checks[$i] fields are blank"
                }
                is Check.ScreenHas -> if (c.text.isBlank()) errs += "${t.id}: checks[$i] text is empty"
                is Check.MemoryUsed -> if (c.min < 1) errs += "${t.id}: checks[$i] min must ≥ 1"
                is Check.AskedUser -> Unit
                is Check.WebHas -> {
                    val u = c.url.trim().lowercase()
                    if (!u.startsWith("https://") && !u.startsWith("http://")) errs += "${t.id}: checks[$i] URL must be an HTTP(S) URL"
                    if (c.text.isBlank()) errs += "${t.id}: checks[$i] text is empty"
                }
                is Check.MiniAppHas -> {
                    if (c.name.isEmpty()) errs += "${t.id}: checks[$i] name is empty"
                    // {run} is replaced with the run name (literally) when running; here it is first replaced with a regular text before editing
                    else runCatching { Regex(c.name.replace("{run}", "run")) }
                        .onFailure { errs += "${t.id}: checks[$i] name \u6b63\u5219\u65e0\u6548:${it.message}" }
                        .onSuccess { if (it.containsMatchIn("")) errs += "${t.id}: checks[$i] name \u80fd\u5339\u914d\u7a7a\u4e32,\u54ea\u4e2a\u5c0f\u5e94\u7528\u90fd\u7b97" }
                    if (c.minRows < 0) errs += "${t.id}: checks[$i] minRows \u987b \u2265 0"
                    if (c.text != null && c.text.isBlank()) errs += "${t.id}: checks[$i] text is blank"
                    // Just looking for the name means no verification: the mini app has long been on your phone and will still pass
                    if (!c.created && c.minRows == 0 && c.text == null) errs += "${t.id}: checks[$i] Not specified for verification (created, minRows, text)"
                    c.notice?.let { n ->
                        if (n.app.isBlank() || n.text.isBlank()) errs += "${t.id}: The app and text of checks[$i] notice cannot be empty"
                        if (c.minRows < 1) errs += "${t.id}: checks[$i] After sending notifications, you need to verify the lines written, minRows must be ≥ 1"
                    }
                }
            }
        }
        val referenced = PROBE_REF.findAll(json.encodeToString(EvalTask.serializer(), t)).map { it.groupValues[1] }.toSet()
        (referenced - t.probesBefore.keys).forEach { errs += "${t.id}: The placeholder {probe:$it} is not declared in probesBefore" }
        return errs
    }

    /** Entire task set: check each question and then check IDs for repeat. */
    fun validateAll(ts: List<EvalTask>): List<String> =
        ts.flatMap { validate(it) } +
            ts.groupingBy { it.id }.eachCount().filterValues { it > 1 }.keys.map { "id \"$it\" is repeated" }

    /** Replace '{run}' and '{probe:<Name>}'; probes are the results of probesBefore execution (placeholder name → output). */
    fun substitute(t: EvalTask, run: String, probes: Map<String, String>): EvalTask {
        fun s(x: String): String = PROBE_REF.replace(x.replace("{run}", run)) { m ->
            probes[m.groupValues[1]]?.trim() ?: m.value
        }
        // Probe values inserted in regular periods are treated as literal values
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
