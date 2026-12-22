package com.wangzan101.ultronpro.chat.ui

import com.wangzan101.ultronpro.core.agent.QuoteMessage
import com.wangzan101.ultronpro.core.agent.AttachedPage
import com.wangzan101.ultronpro.R
import com.wangzan101.ultronpro.core.miniapp.PageValues
import com.wangzan101.ultronpro.i18n.tr
import com.wangzan101.ultronpro.i18n.uiLocale
import com.wangzan101.ultronpro.i18n.trPlural

/** The text calculated based on the status on the dialogue page; do not touch the interface, and measure directly by single test. */
object ChatCopy {
    /** Which wording of a greeting this app launch shows, when a language gives several. */
    private val turn = (System.currentTimeMillis() % 9973).toInt()

    /** Empty conversation greetings, by time period. The translation can use `|` to separate several versions, and only one of them will be displayed at each startup; see [greetingVariant]. */
    fun greeting(hour: Int, turn: Int = this.turn): String = greetingVariant(
        when (hour) {
            in 5..10 -> tr(R.string.chat_greeting_morning)
            in 11..12 -> tr(R.string.chat_greeting_noon)
            in 13..17 -> tr(R.string.chat_greeting_afternoon)
            in 18..22 -> tr(R.string.chat_greeting_evening)
            else -> tr(R.string.chat_greeting_night)
        },
        turn,
    )

    /** Picks one non-blank `|`-separated greeting wording; keeps the text unchanged when there is only one. */
    internal fun greetingVariant(text: String, turn: Int): String {
        val variants = text.split('|').filter { it.isNotBlank() }
        return when {
            variants.isEmpty() -> text
            variants.size == 1 -> variants.single()
            else -> variants[Math.floorMod(turn, variants.size)]
        }
    }

    val EMPTY_PROMPT get() = tr(R.string.chat_empty_prompt)

    /** The type of built-in example, which determines which icon is used in front of the example. */
    enum class ExampleKind { Web, Follow, GroupChat, Share, Alarm, Schedule }
    data class Example(val kind: ExampleKind, val title: String, val prompt: String)

    /** Whether the interface is in Chinese. Promotional cards with Chinese interfaces use domestic apps (Xiaohongshu, WeChat), and other languages ​​use overseas apps. */
    private fun chineseUi(): Boolean = uiLocale().language == "zh"

    /**
     * The promotion ranked first under the empty dialogue greeting is written down here. Each time it is taken according to the current interface language, the current language will be filled in when you click it.
     * Chinese: GitHub star, follow Xiaohongshu, WeChat group summary; other languages: GitHub star, follow X, share ULTRON-PRO with friends.
     * The tasks added by the user are not here, they are in the input box plus panel.
     */
    val promos get() = listOf(
        Example(ExampleKind.Web, tr(R.string.chat_example_github_star_title), tr(R.string.chat_example_github_star)),
        Example(ExampleKind.Follow, tr(R.string.chat_example_follow_title), tr(R.string.chat_example_follow)),
        if (chineseUi()) Example(ExampleKind.GroupChat, tr(R.string.chat_example_group_summary_title), tr(R.string.chat_example_group_summary))
        else Example(ExampleKind.Share, tr(R.string.chat_example_share_title), tr(R.string.chat_example_share)),
    )

    /**
     * Recommended content for the first initialization of the task (the one in the plus panel). Only used once when the local machine has not been saved.
     * Then it is the user's own list, which is not added back for changing language or upgrading.
     */
    val examples get() = listOf(
        Example(ExampleKind.Alarm, tr(R.string.chat_example_alarms_title), tr(R.string.chat_example_alarms)),
        Example(ExampleKind.Schedule, tr(R.string.chat_example_schedule_title), tr(R.string.chat_example_schedule)),
    )

    fun recommendationSeeds(): List<Pair<String, String>> = examples.map { it.title to it.prompt }

    /**
     * Examples of recommended tasks that were once included but are no longer included: PDF summary, and the three items that were moved to the top promotion card and written down.
     * The upgrade removes the user from the recommended list; the change is kept — it is already the user's own task.
     * It was originally saved according to the interface language at that time, so the original text in each language is compared.
     */
    fun retiredRecommendationSeeds(context: android.content.Context): List<Pair<String, String>> {
        val ids = listOf(
            R.string.chat_example_pdf_title to R.string.chat_example_pdf,
            R.string.chat_example_github_star_title to R.string.chat_example_github_star,
            R.string.chat_example_follow_title to R.string.chat_example_follow,
            R.string.chat_example_group_summary_title to R.string.chat_example_group_summary,
        )
        return com.wangzan101.ultronpro.i18n.AppLanguage.entries.mapNotNull { it.tag }.flatMap { tag ->
            val config = android.content.res.Configuration(context.resources.configuration)
            config.setLocale(java.util.Locale.forLanguageTag(tag))
            val res = context.createConfigurationContext(config).resources
            ids.mapNotNull { (t, p) -> runCatching { res.getString(t) to res.getString(p) }.getOrNull() }
        }.distinct()
    }

    /** The title of the top bar of the conversation page: is always the App name; the subtitle says what is being done at the moment. */
    const val APP_TITLE = "ULTRON-PRO"

    /** The first sentence: "The first line, the first line, the rows in the annex do not count; the only thing that is posted is "the screen of your moment" ; the empty dialogue is empty. The sidebar uses it to call it "the conversation." */
    fun title(exchanges: List<Exchange>): String =
        exchanges.firstOrNull { it.goal.isNotBlank() }?.goal?.let(::plainTitle).orEmpty()

    /**
     * The user's words are written in the following lines: remove the web description ([AttachedPage]), quote ([QuoteMessage]), attachments (the only ones that are "photograms" or "pdf" or something) and screens (the only ones that are "yoursat the moment" when they are posted)
     * Take only the first row.
     */
    fun plainTitle(text: String): String =
        ScreenCopy.plain(AttachmentMessage.plain(QuoteMessage.words(AttachedPage.words(PageValues.plain(text))))).lineSequence().firstOrNull { it.isNotBlank() }?.trim().orEmpty()

    /**
     * The title of the branch: Add the localization suffix after the source title (or the first sentence), and the total length shall not exceed [max] words.
     * The source title is cut, and the suffix is retained; it is cut according to the code point, and the emoji will not be cut into half.
     */
    fun branchTitle(base: String, suffix: String, max: Int = 24): String {
        val room = (max - suffix.length).coerceAtLeast(0)
        var end = 0
        var taken = 0
        while (end < base.length && taken < room) {
            end += Character.charCount(base.codePointAt(end))
            taken++
        }
        return base.substring(0, end).trimEnd() + suffix
    }

    enum class Tone { Accent, Warn, Ok }

    /** Top column subtitle: This conversation leaves one page running in the background (no tasks are running). */
    val KEPT_PAGE: String get() = tr(R.string.kept_chat_sub)

    /** Top bar subtitle: What are you doing (accent color) or waiting for you (orange); null when there is no task running. [place] is the app or website you are working on. */
    fun subtitle(ex: Exchange?, place: String?): Pair<String, Tone>? = when (ex?.status) {
        null -> null
        ExchangeStatus.Working -> (if (place.isNullOrBlank()) tr(R.string.chat_working) else tr(R.string.chat_working_on, place)) to Tone.Accent
        ExchangeStatus.WaitingUnlock -> tr(R.string.chat_wait_unlock) to Tone.Warn
        is ExchangeStatus.Queued -> tr(R.string.chat_queued) to Tone.Accent
        is ExchangeStatus.NeedsTakeover, is ExchangeStatus.NeedsInput,
        is ExchangeStatus.NeedsConfirmation, is ExchangeStatus.Paused -> tr(R.string.chat_waiting_for_you) to Tone.Warn
        else -> null
    }

    /** The next step is to be taken by the government, which is to provide the necessary information to the government and the government to ensure that the government is able to provide the necessary information to the public. */
    fun clock(ms: Long): String {
        val s = (ms / 1000).coerceAtLeast(0)
        val h = s / 3600
        val m = s % 3600 / 60
        val sec = s % 60
        return if (h > 0) "%d:%02d:%02d".format(h, m, sec) else "%d:%02d".format(m, sec)
    }

    /**
     * The result of an action (the effect code in the record → a sentence for people to see). Error codes are only meaningful for development,
     * The same statement is used on the run-off page.
     */
    fun effectLabel(effect: String?): String = when (effect) {
        "changed", "done", "place_changed" -> tr(R.string.result_effective)
        "small_change" -> tr(R.string.effect_small_change)
        "unchanged", "no_effect" -> tr(R.string.result_unchanged)
        "completed" -> tr(R.string.result_completed)
        null, "" -> ""
        else -> declinedLabel(effect) ?: tr(R.string.step_failed)
    }

    /**
     * When writing memories, saving skills, or modifying data, it will be confiscated according to the rules (this is not what the user said personally, it is sensitive, and it is not clear that it needs to be modified or deleted): This is not a malfunction,
     * The "failure" is considered to be bad. Tell me why and why; the other wrong code returns to null.
     */
    fun declinedLabel(code: String?): String? = when (code) {
        "quote_not_from_user", "content_not_from_user" -> tr(R.string.step_declined_not_said)
        "inference_not_requested" -> tr(R.string.step_declined_not_requested)
        "sensitive" -> tr(R.string.step_declined_sensitive)
        "edit_not_requested" -> tr(R.string.step_declined_not_asked)
        else -> null
    }

    fun placeholder(mode: ComposerMode, hasHistory: Boolean): String = when (mode) {
        ComposerMode.Busy -> tr(R.string.chat_placeholder_busy)
        ComposerMode.Answer -> tr(R.string.chat_placeholder_answer)
        ComposerMode.Idle -> if (hasHistory) tr(R.string.chat_placeholder_more) else EMPTY_PROMPT
    }

    /** The center gray text when you can press and hold to speak: tells the person that you can press and hold to speak and click to type; what you say when the task is running is supplementary information. */
    fun voicePlaceholder(mode: ComposerMode): String = when (mode) {
        ComposerMode.Busy -> tr(R.string.voice_placeholder_busy)
        ComposerMode.Answer -> tr(R.string.voice_placeholder_answer)
        ComposerMode.Idle -> tr(R.string.voice_placeholder_idle)
    }
}
