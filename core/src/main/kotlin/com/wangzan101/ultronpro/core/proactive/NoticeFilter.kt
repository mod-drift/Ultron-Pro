package com.wangzan101.ultronpro.core.proactive

/** Conclusion of [NoticeFilter.decide]: keep it, or why throw it away. */
enum class NoticeDecision {
    Keep,
    /** Not in the App selected by the user. */
    NotWhitelisted,
    /** ULTRON-PRO itself (all kinds of packages) was not received either. */
    SelfPackage,
    /** The video is a good one for the video, but it is not a good one. */
    AppBlocked,
    Ongoing,
    GroupSummary,
    ForegroundService,
    NotClearable,
    /** Categories such as progress, playback control, background services, incoming calls, alarm clock, navigation, and stopwatch. */
    Category,
    /** Both title and body are empty. */
    Blank,
    /** Authentication secrets must never reach the inbox, journal or models. */
    AuthenticationSecret,
}

/**
 * Notification filtering: pure function, first look at the package name (whitelist → self → application access disabled), then check the notification characteristics, and finally check whether there is any content.
 * The package name level ([decidePackage]) is done before reading the notification content: notifications that are not in the whitelist will not even read the content.
 */
object NoticeFilter {
    const val SELF_PREFIX = "com.wangzan101.ultronpro"
    const val TITLE_MAX = 200
    const val TEXT_MAX = 2_000
    const val MESSAGES_MAX = 20

    /** Category that is not collected (the value is the same as android.app.Notification.CATEGORY_*). */
    val DROPPED_CATEGORIES = setOf("progress", "transport", "service", "call", "alarm", "navigation", "stopwatch")

    /** ULTRON-PRO owns its own package: official edition, .KK1KT, .dev.test, etc. */
    fun isSelf(packageName: String): Boolean = packageName.startsWith(SELF_PREFIX)

    /** The only level to read the package name is the one that is disabled in the "Application Access" section. */
    fun decidePackage(packageName: String, whitelist: Set<String>, blocked: Set<String>): NoticeDecision = when {
        packageName !in whitelist -> NoticeDecision.NotWhitelisted
        isSelf(packageName) -> NoticeDecision.SelfPackage
        packageName in blocked -> NoticeDecision.AppBlocked
        else -> NoticeDecision.Keep
    }

    /** . [record] should have passed [sanitize], only the title of the control character is empty. */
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

    /** Cleaning: Remove control characters, bidirectional text control characters and invisible format characters, merge blanks into one space, and truncate according to length; only the most recent [MESSAGES_MAX] messages will be retained. */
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
    // Invisible formatting characters: soft hyphens, Mongolian vowels separator, word connector to invisible operator. The adhesion in the end mark makes it look like it is not marked;
    // Remove with the two-way control before merging the blanks(U+180E It's still empty on some platforms.)。U+200C / U+200D No, I'm not.:emoji And some words.
    private val INVISIBLE = Regex("[\\u00AD\\u180E\\u2060-\\u2064]")
    // No (?U): Andre's regular engine (ICU) does not recognize this switch, and drops it off once loaded; here you can list the blank character of Unicode directly
    // It's on the computer. JVM Same as the Andre.\p{Z} All kinds of spaces and lines, segments separator,Add zero wide spaces and BOM。
    private val SPACES = Regex("[\\s\\p{Z}\\u200B\\uFEFF]+")

    internal fun clean(s: String, max: Int): String {
        val noControl = buildString(s.length) { s.forEach { append(if (Character.isISOControl(it)) ' ' else it) } }
        val collapsed = SPACES.replace(INVISIBLE.replace(BIDI.replace(noControl, ""), ""), " ").trim()
        return cap(collapsed, max)
    }

    /**
     * The display name of the App, please collect it before showing it to the model. The name was written by the installed app in the installation package (a third-party word), but we wrote it outside the untrusted mark.
     * Use it as your own tag: clean and cut it to [APP_NAME_MAX] characters, and remove the symbols that can create tags and structures (angle brackets, square brackets, curly brackets, quotation marks, backtick marks,
     * colon, comma, semicolon). This just makes it unable to match the format of our input, but does not make it credible - the words in the name are still there.
     */
    fun appName(raw: String): String =
        clean(buildString(raw.length) { for (ch in raw) append(if (ch in APP_NAME_MARKUP) ' ' else ch) }, APP_NAME_MAX)

    /** Same as above; if it is empty after collection (the names are all symbols), use [packageName] on top, leaving no empty tag. */
    fun appName(raw: String, packageName: String): String = appName(raw).ifEmpty { packageName }

    const val APP_NAME_MAX = 40
    // Character-by-character, no regular: every notification in this category is loaded, and Andre's regular engine is picking up JVM on the writing computer (see comment on SPACES below)
    // A writing method that works fine on a computer may throw an exception as soon as it is loaded on a mobile phone.
    private const val APP_NAME_MARKUP = "<>[]{}\"'`:：,，;；"

    /** Cut to within [max] UTF-16 units without cutting the proxy in half. */
    internal fun cap(s: String, max: Int): String {
        if (s.length <= max) return s
        val end = if (Character.isHighSurrogate(s[max - 1])) max - 1 else max
        return s.substring(0, end)
    }
}
