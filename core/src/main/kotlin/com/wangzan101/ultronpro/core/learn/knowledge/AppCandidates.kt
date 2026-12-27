package com.wangzan101.ultronpro.core.learn.knowledge

/**
 * Apps users often refer to by "type" (calculator, memo, camera, ......). Each manufacturer has its own name and bag name,
 * So here we only record the types and how people describe them; Which device is on this phone? Ask the system ([AppKindLookup]) or compare the app name on the phone.
 */
enum class AppKind(val words: List<String>) {
    CALCULATOR(listOf("Calculator", "Computer", "calculator")),
    CALENDAR(listOf("Calendar", "Calendar", "Calendar", "calendar")),
    CAMERA(listOf("Camera", "Camera", "camera")),
    CLOCK(listOf("Alarm clock", "Alarm clock", "Clock", "Clock", "Stopwatch", "alarm clock", "stopwatch")),
    GALLERY(listOf("Photo album", "Photo album", "Gallery", "Gallery", "gallery")),
    CONTACTS(listOf("Address book", "Address book", "Contact", "Contact", "contacts")),
    DIALER(listOf("Dial", "Dial", "Make a call", "Make a call", "dialer")),
    MESSAGES(listOf("Text messages", "Text", "sms")),
    EMAIL(listOf("Mail", "Mail", "Email", "Email", "email")),
    BROWSER(listOf("Browser", "Browser", "browser")),
    MAPS(listOf("Map", "Map")),
    MUSIC(listOf("Music", "Music", "music")),
    FILES(listOf("File management", "File management", "file manager")),
    NOTES(listOf("Memorandum", "Memorandum", "Notebook of events", "Notebook", "Note", "Note", "Notes", "Note", "memo", "notes")),
    WEATHER(listOf("Weather", "Weather", "weather")),
    RECORDER(listOf("Recording", "Recording", "voice recorder")),
}

/** The name of the app package registered by the system on this phone responsible for a certain category (default app, role, and one capable of handling such actions); If not found, it is empty. */
fun interface AppKindLookup {
    suspend fun holders(kind: AppKind): List<String>
}

/**
 * At the start, identify the apps installed on the phone that the user's sentence might refer to, and hand them over as candidates to the model (skipping the round where you list all apps first).
 * Only for candidates, not for models, and no opening; If none match or too often don't provide it, the model will still be listed by itself.
 *
 * Two layers, sharing a set of rules about whether this phrase counts as 'an app':
 * 1. The full display name of an installed app appears in the message;
 * 2. A certain type of statement appears in the speech ([AppKind]): This type of app registered by the system, plus the display name, is itself an app with this kind of description (for example, "Memo Record," called "Note" on phone).
 *
 * Rules: Long names take priority (the "WeChat" in "WeChat Reading" does not count); category statements that follow immediately after an app's name (at most containing words like "inside") do not count ("Xiaohongshu notes" refers to Xiaohongshu);
 * English words need word boundaries; Overly generic display names (like "Settings" or "Camera") are not counted by display name; they are assigned to the category layer.
 */
object AppCandidates {
    data class Candidate(val label: String, val pkg: String, val kind: AppKind?)

    /** If there are more candidates than this number in Category 1, it's considered uncertain and not given. */
    internal const val MAX_PER_KIND = 3
    internal const val MAX_TOTAL = 5
    private const val HEADER = "Installed apps the request may refer to (matched from this phone's app names and the system's default apps; " +
        "launch one directly, or list apps if none fits): "

    private data class Span(val start: Int, val end: Int, val label: String?, val pkg: String?, val kind: AppKind?)

    /**
     * [installed] is (package name, display name); [covered] The package name has already been given elsewhere (the App knowledge channel line), so it is not given twice.
     */
    suspend fun resolve(
        text: String, installed: List<Pair<String, String>>, lookup: AppKindLookup?, covered: Set<String> = emptySet(),
        otherNames: List<String> = emptyList(),
    ): List<Candidate> {
        val t = text.lowercase()
        val labels = installed.filter { it.second.trim().length >= 2 }
        // If the display name is too vague, don't use it as a name; leave that passage for the category layer ('Create a new note' and search under the 'Note' category)
        val named = labels.filter { it.second.trim().lowercase() !in GENERIC_LABELS }
        // All potentially countable fragments: names of installed apps, names recognized elsewhere (knowledge articles), and descriptions of types
        val raw = mutableListOf<Span>()
        // The length of the segment is calculated as it is written in lowercase (some letters become longer after lowercase, such as the Turkish İ).
        named.forEach { (pkg, label) ->
            val term = label.trim().lowercase()
            occurrences(t, term).forEach { raw += Span(it, it + term.length, label.trim(), pkg, null) }
        }
        otherNames.map { it.trim().lowercase() }.filter { it.length >= 2 }.distinct()
            .forEach { n -> occurrences(t, n).forEach { raw += Span(it, it + n.length, null, null, null) } }
        AppKind.entries.forEach { k -> k.words.forEach { w -> w.lowercase().let { term -> occurrences(t, term).forEach { raw += Span(it, it + term.length, null, null, k) } } } }
        // Longer ones are preferred; Similarly, the specific app name precedes the category description
        val accepted = mutableListOf<Span>()
        for (s in raw.sortedWith(compareBy({ -(it.end - it.start) }, { it.pkg == null }, { it.start }))) {
            if (accepted.any { it.start < s.end && s.start < it.end }) continue
            accepted += s
        }
        // The category description follows the app name immediately after the app ("Xiaohongshu notes" or "notes in Xiaohongshu"), referring to the content within that app;
        // The two apps have their own names next to each other ("Taobao JD Price Comparison").
        val kept = accepted.filter { s ->
            s.kind == null || accepted.none { it.kind == null && it.end <= s.start && t.substring(it.end, s.start).let { gap -> gap.length <= 2 && gap.all { c -> c in INSIDE } } }
        }

        val out = LinkedHashMap<String, Candidate>()
        kept.filter { it.pkg != null }.sortedBy { it.start }
            .forEach { out.putIfAbsent(it.pkg!!, Candidate(it.label!!, it.pkg, null)) }
        val byPkg = installed.toMap()
        for (kind in kept.mapNotNull { it.kind }.distinct()) {
            val system = try {
                lookup?.holders(kind).orEmpty()
            } catch (e: kotlin.coroutines.cancellation.CancellationException) {
                throw e
            } catch (e: Exception) {
                emptyList()
            }.filter { it in byPkg }
            val byName = labels.filter { (_, l) -> kind.words.any { w -> l.trim().lowercase().contains(w.lowercase()) } }.map { it.first }
            val pkgs = (system + byName).distinct()
            if (pkgs.isEmpty() || pkgs.size > MAX_PER_KIND) continue
            pkgs.forEach { out.putIfAbsent(it, Candidate(byPkg.getValue(it), it, kind)) }
        }
        return out.values.filter { it.pkg !in covered }.take(MAX_TOTAL)
    }

    /** A line for the model; No candidate is null. */
    fun line(candidates: List<Candidate>): String? {
        if (candidates.isEmpty()) return null
        return HEADER + candidates.joinToString(" | ") { c ->
            "${c.label} (${c.pkg}" + (c.kind?.let { ", ${it.name.lowercase().replace('_', ' ')}" } ?: "") + ")"
        }
    }

    private fun occurrences(text: String, term: String): List<Int> {
        if (term.isEmpty()) return emptyList()
        val out = mutableListOf<Int>()
        var from = 0
        while (true) {
            val i = text.indexOf(term, from)
            if (i < 0) return out
            val before = text.getOrNull(i - 1)
            val after = text.getOrNull(i + term.length)
            val leftOk = !term.first().isAsciiAlnum() || before == null || !before.isAsciiAlnum()
            val rightOk = !term.last().isAsciiAlnum() || after == null || !after.isAsciiAlnum()
            if (leftOk && rightOk) out += i
            from = i + 1
        }
    }

    /** The words "in a certain app": when sandwiched between the app name and the category description, the category description still refers to the content within that app. */
    private const val INSIDE = "The middle of the inner is the upper part"

    private fun Char.isAsciiAlnum() = this in 'a'..'z' || this in '0'..'9'

    /** Too vague, often used as a regular word in speech: not counted by display name ('setting an alarm' doesn't mean setting it up). */
    private val GENERIC_LABELS = setOf(
        "Settings", "Settings", "settings", "Camera", "Camera", "camera", "Phone", "Telephone", "phone", "Information", "Message", "messages", "Documents", "File", "files",
        "mobile phone", "Cell phones", "Music", "Music", "music", "Video", "Video", "videos", "Theme", "Theme", "themes", "Tools", "tools", "Health", "health",
        "Calendar", "Calendar", "calendar", "Clock", "Clock", "clock", "Weather", "Weather", "weather", "Notes", "Note", "notes", "Photo album", "Photo album", "gallery",
        "Mail", "Mail", "email", "Map", "Map", "maps", "Calculator", "Computer", "calculator", "Tape recorder", "Browser", "Browser", "browser",
        "Contact", "Contact", "contacts", "Address book", "Text messages", "store", "App marketplace", "App Store", "Wallet", "wallet", "Search", "search",
    )
}
