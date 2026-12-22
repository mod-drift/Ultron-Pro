package com.wangzan101.ultronpro.core.learn.knowledge

/**
 * The name and name of the manufacturer are different
 * So here just remember the type and how people say it; which one is on this phone, ask the system ([AppKindLookup]) or compare the App name on the phone.
 */
enum class AppKind(val words: List<String>) {
    CALCULATOR(listOf("Calculator", "Computer", "calculator")),
    CALENDAR(listOf("Calendar", "Calendar", "Calendar", "calendar")),
    CAMERA(listOf("Camera", "Camera", "camera")),
    CLOCK(listOf("Alarm clock", "Alarm clock", "Clock", "Time", "Second", "alarm clock", "stopwatch")),
    GALLERY(listOf("Album", "Album", "Library", "Tuco", "gallery")),
    CONTACTS(listOf("Address Books", "Cannot initialise Evolution's mail component", "Other Organiser", "Other Organiser", "contacts")),
    DIALER(listOf("Dial", "Dial", "Call", "Call", "dialer")),
    MESSAGES(listOf("Text message", "SMS", "sms")),
    EMAIL(listOf("Mail", "Can not open message", "Mailbox", "Can not open message", "email")),
    BROWSER(listOf("Browser", "Browser", "browser")),
    MAPS(listOf("Maps", "Map")),
    MUSIC(listOf("Music", "Music", "music")),
    FILES(listOf("Document management", "File Management", "file manager")),
    NOTES(listOf("Memorandum", "Organisation", "Notebook", "Notebook", "Sign", "Sign", "Notes", "Notes", "memo", "notes")),
    WEATHER(listOf("Weather", "Organisation", "weather")),
    RECORDER(listOf("Sound recordings", "Record", "voice recorder")),
}

/** The name of the App package registered by the system on this phone and responsible for a certain type of application (default application, role, capable of receiving such actions); if not found, it is empty. */
fun interface AppKindLookup {
    suspend fun holders(kind: AppKind): List<String>
}

/**
 * At the beginning, find out the apps installed on the phone that the user may be referring to in this sentence, and hand them to the model as candidates (sparing the round of listing all apps first).
 * Only give candidates, do not decide for the model, do not open; if they are not suitable or there are too many, they will not be given, the model will still be listed by itself.
 *
 * On both levels, the rule of "does this word mean a App" is shared:
 * 1. The complete display name of an installed App appears in the words;
 * 2. There is a certain type of statement ([AppKind]) in the conversation: this type of App is registered in the system, plus the name of the display itself, this type of statement App (for example, "a memo" and the phone is called "notes".
 *
 * Rules.:Long name first.("Whispering" doesn't count.);The kind of thing that follows one. App Behind the name.(At most, the middle is "in".)Not really.("The Little Red Book" says "The Little Red Book.");
 * The English word requires word boundaries; the overly broad display name (such as " set up" camera) is not counted by name and is given to the class level.
 */
object AppCandidates {
    data class Candidate(val label: String, val pkg: String, val kind: AppKind?)

    /** If there are more than this number of candidates in a category, it will be considered uncertain and will not be given. */
    internal const val MAX_PER_KIND = 3
    internal const val MAX_TOTAL = 5
    private const val HEADER = "Installed apps the request may refer to (matched from this phone's app names and the system's default apps; " +
        "launch one directly, or list apps if none fits): "

    private data class Span(val start: Int, val end: Int, val label: String?, val pkg: String?, val kind: AppKind?)

    /**
     * [installed] is (package name, display name); [covered] is a package name that has been given elsewhere (app knowledge channel line) and will not be given repeatedly.
     */
    suspend fun resolve(
        text: String, installed: List<Pair<String, String>>, lookup: AppKindLookup?, covered: Set<String> = emptySet(),
        otherNames: List<String> = emptyList(),
    ): List<Candidate> {
        val t = text.lowercase()
        val labels = installed.filter { it.second.trim().length >= 2 }
        // Too broad to show a name for an inappropriate name
        val named = labels.filter { it.second.trim().lowercase() !in GENERIC_LABELS }
        // All possible count segments: name of App, name of other (knowledge entry)
        val raw = mutableListOf<Span>()
        // The length of the clip is calculated by writing in lowercase (in individual letters, longer, e.g. Turkish İ)
        named.forEach { (pkg, label) ->
            val term = label.trim().lowercase()
            occurrences(t, term).forEach { raw += Span(it, it + term.length, label.trim(), pkg, null) }
        }
        otherNames.map { it.trim().lowercase() }.filter { it.length >= 2 }.distinct()
            .forEach { n -> occurrences(t, n).forEach { raw += Span(it, it + n.length, null, null, null) } }
        AppKind.entries.forEach { k -> k.words.forEach { w -> w.lowercase().let { term -> occurrences(t, term).forEach { raw += Span(it, it + term.length, null, null, k) } } } }
        // Long priority; specific App names over description
        val accepted = mutableListOf<Span>()
        for (s in raw.sortedWith(compareBy({ -(it.end - it.start) }, { it.pkg == null }, { it.start }))) {
            if (accepted.any { it.start < s.end && s.start < it.end }) continue
            accepted += s
        }
        // The type statement is right behind a App name ( "The Little Red Book" in the "Big Red Book" in the "Book in the Little Red Book") and it says something from the App
        // Two Apps, each one of them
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

    /** A row for the model; no candidate is null. */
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

    /** The words "in a App": when it's in the middle of a App name and type expression, the type statement is still that App thing. */
    private const val INSIDE = "Middle upper"

    private fun Char.isAsciiAlnum() = this in 'a'..'z' || this in '0'..'9'

    /** Too broad, often used as a display for common words in words: not by the name of the display ( "set an alarm clock" is not to set). */
    private val GENERIC_LABELS = setOf(
        "Settings", "Settings", "settings", "Camera", "Camera", "camera", "Telephone", "Phone", "phone", "Information", "Message", "messages", "Documentation", "File", "files",
        "Cell phone", "Cell phone", "Music", "Music", "music", "Video", "Video", "videos", "Theme", "Theme", "themes", "Tools", "tools", "Health", "health",
        "calendar", "calendar", "calendar", "clock", "clock", "clock", "weather", "weather", "weather", "notes", "notes", "notes", "album", "photo album", "gallery",
        "mail", "mail", "email", "map", "map", "maps", "calculator", "computer", "calculator", "recorder", "browser", "browser", "browser",
        "Contacts", "Contacts", "contacts", "Address Book", "SMS", "store", "App Market", "App Store", "Wallet", "wallet", "Search", "search",
    )
}
