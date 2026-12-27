package com.wangzan101.ultronpro.core.proactive

/** [NoticeFilter.decide] conclusion: to stay, or why to throw it away. */
enum class NoticeDecision {
    Keep,
    /** Not in the app selected by the user. */
    NotWhitelisted,
    /** Notifications from ULTRON-PRO themselves (various installation packages) are checked but not accepted. */
    SelfPackage,
    /** Apps disabled under "App Access." */
    AppBlocked,
    Ongoing,
    GroupSummary,
    ForegroundService,
    NotClearable,
    /** Categories include progress, playback control, background services, incoming calls, alarms, navigation, stopwatch, and similar categories. */
    Category,
    /** Both the title and body are empty. */
    Blank,
    /** Authentication secrets must never reach the inbox, journal or models. */
    AuthenticationSecret,
}

/**
 * Notification filtering: pure function. First look at the package name (whitelist → self → app access disabled), then check notification features, and finally check if there is content.
 * For the package name stage ([decidePackage]), do this before reading the notification content: notifications not on the whitelist don't even read the content.
 */
object NoticeFilter {
    const val SELF_PREFIX = "com.wangzan101.ultronpro"
    const val TITLE_MAX = 200
    const val TEXT_MAX = 2_000
    const val MESSAGES_MAX = 20

    /** Categories not accepted (value the same as android.app.Notification.CATEGORY_*). */
    val DROPPED_CATEGORIES = setOf("progress", "transport", "service", "call", "alarm", "navigation", "stopwatch")

    /** ULTRON-PRO Own Bag: Official Version, dev、. dev.test etc. */
    fun isSelf(packageName: String): Boolean = packageName.startsWith(SELF_PREFIX)

    /** Only look at the package name stage; [blocked] is the package name disabled in "Application Access." */
    fun decidePackage(packageName: String, whitelist: Set<String>, blocked: Set<String>): NoticeDecision = when {
        packageName !in whitelist -> NoticeDecision.NotWhitelisted
        isSelf(packageName) -> NoticeDecision.SelfPackage
        packageName in blocked -> NoticeDecision.AppBlocked
        else -> NoticeDecision.Keep
    }

    /** The conclusion of the whole article. [record] should have passed [sanitize], and titles with only control characters are also considered empty. */
    fun decide(record: NoticeRecord, whitelist: Set<String>, blocked: Set<String>): NoticeDecision {
        val byPackage = decidePackage(record.packageName, whitelist, blocked)
        if (byPackage != NoticeDecision.Keep) return byPackage
        return when {
            LearnText.sensitive(listOf(record.title, record.text, record.messages.joinToString(" ") { it.text }).joinToString(" ")) -> NoticeDecision.AuthenticationSecret
            record.ongoing -> NoticeDecision.Ongoing
            record.groupSummary -> NoticeDecision.GroupSummary
            record.foregroundService -> NoticeDecision.ForegroundService
            !record.clearable -> NoticeDecision.NotClearable
            record.category in DROPPED_CATEGORIES -> NoticeDecision.Category
            record.title.isBlank() && record.text.isBlank() -> NoticeDecision.Blank
            else -> NoticeDecision.Keep
        }
    }

    /** Cleaning: Remove control characters, bidirectional text control characters, and invisible formatting characters, merge blanks into a single space, truncated by length; Only the most recent [MESSAGES_MAX] messages are retained. */
    fun sanitize(record: NoticeRecord): NoticeRecord = record.copy(
        title = clean(record.title, TITLE_MAX),
        conversationTitle = record.conversationTitle?.let { clean(it, TITLE_MAX) }?.ifBlank { null },
        text = clean(record.text, TEXT_MAX),
        messages = record.messages
            .map { m -> m.copy(sender = m.sender?.let { clean(it, TITLE_MAX) }?.ifBlank { null }, text = clean(m.text, TEXT_MAX)) }
            .filter { it.text.isNotBlank() }
            .takeLast(MESSAGES_MAX),
    )

    private val BIDI = Regex("[\\u202A-\\u202E\\u2066-\\u2069\\u200E\\u200F\\u061C]")
    // Invisible format characters: soft hyphens, Mongolian vowel separators, word connectors to invisible operators. Clipping it into the end marker makes it look less like a marker;
    // Remove spaces together with bidirectional controllers before merging (U+180E counts as space on some platforms). U+200C / U+200D No: used in emojis and some text
    private val INVISIBLE = Regex("[\\u00AD\\u180E\\u2060-\\u2064]")
    // No need (? U): Android's built-in regular engine (ICU) does not recognize this switch and throws an error as soon as it loads; Here, we list the whitespace characters from Unicode directly,
    // The JVM on PC produces the same results as on Android. \p{Z} is a variety of spaces and line and paragraph separators, plus zero-width spaces and BOM.
    private val SPACES = Regex("[\\s\\p{Z}\\u200B\\uFEFF]+")

    internal fun clean(s: String, max: Int): String {
        val noControl = buildString(s.length) { s.forEach { append(if (Character.isISOControl(it)) ' ' else it) } }
        val collapsed = SPACES.replace(INVISIBLE.replace(BIDI.replace(noControl, ""), ""), " ").trim()
        return cap(collapsed, max)
    }

    /**
     * The app's display name, before showing it to the model, collect it. The name is written by the app itself in the installation package (third-party words), but we put it outside the untrusted mark.
     * Use it as your own label: clean, truncate [APP_NAME_MAX] characters, and remove any symbols that can form marks or structures (angle brackets, square brackets, curly brackets, quotation marks, backquotes,
     * colon, comma, semicolon). This only makes it hard to format the input used, not to make it credible—the words in the name remain intact.
     */
    fun appName(raw: String): String =
        clean(buildString(raw.length) { for (ch in raw) append(if (ch in APP_NAME_MARKUP) ' ' else ch) }, APP_NAME_MAX)

    /** Same as above; If the name is empty after collecting (all names are symbols), use [packageName] above it, leaving no blank label. */
    fun appName(raw: String, packageName: String): String = appName(raw).ifEmpty { packageName }

    const val APP_NAME_MAX = 40
    // Character by character, no regex needed: This class loads every incoming notification. Android's built-in regular script engine is more demanding than the JVM on computers (see the SPACES notes below).
    // A method that works fine on a computer might throw an error when loaded on a phone
    private const val APP_NAME_MARKUP = "<>[]{}\"'`:：,，;；"

    /** Cut within [max] UTF-16 units, without splitting the proxy pair in half. */
    internal fun cap(s: String, max: Int): String {
        if (s.length <= max) return s
        val end = if (Character.isHighSurrogate(s[max - 1])) max - 1 else max
        return s.substring(0, end)
    }
}
