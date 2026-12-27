package com.wangzan101.ultronpro.core.safety.verify

import com.wangzan101.ultronpro.core.model.takeLastWhole
import com.wangzan101.ultronpro.core.model.takeWhole
import com.wangzan101.ultronpro.core.screen.observation.InputHints
import com.wangzan101.ultronpro.core.screen.observation.ObsKind
import com.wangzan101.ultronpro.core.screen.observation.Observation
import com.wangzan101.ultronpro.core.run.record.Redactor

/**
 * All materials actually read by the assistant in a task (evidence ledger): screen reading, web page reading, command output, and facts in the reading file and tool results.
 * The runtime checker and review use the same ledger and selection rules ([forAnswer]), so neither side looks at the other.
 *
 * - Before depositing, hide strings like API keys ([Redactor.text]; The verification code and tracking number are kept as they are, and users often ask about them), each message is truncated by source; The same original text is only kept for the most recent time (updates follow the source).
 *   After taking over, input boxes read that are not typed by the assistant (those filled in by the user during takeover) are not recorded; Lines (echoes) that appear in the command itself in the command output are not remembered.
 * - Total amount has a limit ([capChars]): Starting from the earliest throw exceeded. This is the safety limit on memory, which normal tasks cannot reach.
 * - Entries submitted for verification ([forAnswer]): contains every single fact in the answer (not missing a single one), and the most recent entry to each app or website mentioned in the answer
 *   (Later readings may contradict the answers), and recently read [RECENT] entries. Arrange in order of reading. Code verification can be found in the full text of these entries;
 *   The verification model only looks at excerpts ([excerpt]: the line of facts and the number of lines before and after, with a total word limit), and the source (which step, source, app or URL, webpage title).
 *   Choosing only what to show is not changed by the verification rule ([Grounding]): Things you haven't read are not in the account book, no matter how many you pick, you can't prove it.
 * - The assistant does not provide an answer for the input box: for the word in the input box, or the focus in the input box, any associated line starting with these characters should be removed when selected;
 *   The title that happened to match the search term in the results was still retained. I don't know which are from the input box (old records), so remove the entire line equivalent to the type typed.
 */
class EvidenceLedger(private val capChars: Int = STORE_CHARS) {
    private val entries = ArrayDeque<Observation>()
    private val typed = mutableSetOf<String>()
    private var total = 0
    private var seq = 0
    private var afterTakeover = false

    val all: List<Observation> get() = entries.toList()
    val isEmpty: Boolean get() = entries.isEmpty()

    /**
     * Record an observation; Leave blanks after desensitization or truncation; return to the item you recorded (fill in the number, step, and time; [step], [[atMs] are the ones at this moment).
     * The [Observation.inputs] in the observation is the word in the input box that time; [Observation.authored] is something the assistant wrote themselves (run commands): lines that appear inside as are echo displays, not remembered.
     */
    fun add(o: Observation, step: Int = o.step, atMs: Long = o.atMs): Observation? {
        val ins = o.inputs?.names?.map(::norm)?.filter { it.isNotEmpty() }
        var lines = Redactor.text(o.text).lines()
        // When taking over, the words the user filled in themselves (the input box was not typed by the assistant) are not kept
        if (afterTakeover && ins != null) lines = lines.filterNot { l -> norm(l).let { n -> n in ins && typed.none { it in n } } }
        o.authored?.let(::norm)?.takeIf { it.isNotEmpty() }?.let { a -> lines = lines.filterNot { l -> norm(l).let { it.isNotEmpty() && it in a } } }
        val t = clip(o.kind, lines.joinToString("\n"))
        if (t.isBlank()) return null
        val place = o.place?.let { it.copy(name = Redactor.text(it.name)) }
        // The flashback has been removed, and the note I took no longer includes what the assistant wrote himself
        return insert(o.copy(text = t, place = place, step = step, atMs = atMs, id = ++seq, authored = null,
            inputs = ins?.let { InputHints(it, o.inputs.focused?.let(::norm)?.takeIf { f -> f.isNotEmpty() }) },
            title = o.title?.let(Redactor::text)?.takeIf { it.isNotBlank() }))
    }

    /**
     * Return as is, a note already recorded during the run (observed in the runlog, now desensitized, truncated, and echoed removed, and numbered from that time):
     * No more filtering; just remove the same old entries as when you made the payment, and maintain the total volume limit. Offline rebuilding ledger is used just like the runtime ledger.
     */
    fun restore(o: Observation): Observation {
        seq = maxOf(seq, o.id)
        return insert(o)
    }

    private fun insert(stored: Observation): Observation {
        entries.indexOfFirst { it.text == stored.text && it.place == stored.place }.takeIf { it >= 0 }?.let { total -= entries.removeAt(it).text.length }
        entries.addLast(stored)
        total += stored.text.length
        while (total > capChars && entries.size > 1) total -= entries.removeFirst().text.length
        return stored
    }

    /** This original text (processed as when receiving the account and truncated) is already in the ledger. */
    fun has(kind: ObsKind, text: String): Boolean = clip(kind, Redactor.text(text)).let { t -> entries.any { it.text == t } }

    /** Words typed by the assistant with type_text; Only note that it is not a password box. */
    fun noteTyped(text: String) {
        norm(text).takeIf { it.isNotEmpty() }?.let { typed += it }
    }

    /** Handed over to the user: afterwards, input boxes in the screen reading that were not typed by the assistant will no longer be credited. */
    fun noteTakeover() {
        afterTakeover = true
    }

    /** A copy of the same ledger (used when handing the ledger to the checker during runtime; subsequent screen reads do not affect this copy). */
    fun copy(): EvidenceLedger = EvidenceLedger(capChars).also { c ->
        c.entries.addAll(entries); c.typed.addAll(typed); c.total = total; c.seq = seq; c.afterTakeover = afterTakeover
    }

    /** Entries submitted for verification: See category description. Each input box has been removed and displayed in return; Don't choose anything without text after removing it. */
    fun forAnswer(goal: String, answer: String): List<Observation> {
        val cands = entries.mapNotNull(::withoutEcho)
        val holds = cands.indices.filter { i -> Grounding.check(goal, answer, listOf(cands[i].text)).let { it.claims.size > it.unmatched.size } }
        val said = (goal + "\n" + answer).lowercase()
        val places = holds.mapNotNull { cands[it].where } + cands.mapNotNull { it.where }.filter { w -> placeNames(w).any { it in said } }
        val latest = places.distinct().map { w -> cands.indexOfLast { it.where == w } }
        val recent = (cands.size - RECENT until cands.size).filter { it >= 0 }
        return (holds + latest + recent).distinct().sorted().map { cands[it] }
    }

    /** The number of the most recently received entry (0 if not yet received); Together with [readSince], determine whether a reread has occurred after a certain moment. */
    val lastId: Int get() = seq

    /** Reading things after numbering [id] (screen reading, web pages, command output and files; Facts reported by tools do not count as reading). */
    fun readSince(id: Int): Boolean = entries.any { it.id > id && it.kind != ObsKind.Fact }

    /** Entries that match the facts in the answers (input boxes have been removed, followed by reading order); The answer is empty when there are no verifiable facts. The source of the answer is found by it. */
    fun supporting(goal: String, answer: String): List<Observation> =
        entries.mapNotNull(::withoutEcho).filter { e -> Grounding.check(goal, answer, listOf(e.text)).let { it.claims.size > it.unmatched.size } }

    private fun withoutEcho(e: Observation): Observation? {
        if (typed.isEmpty() || e.kind != ObsKind.Read) return e
        val lines = e.text.lines()
        val ins = e.inputs?.names
        val kept = if (ins == null) lines.filterNot { norm(it) in typed } else {
            // Insert the input box containing the entered characters, removing one line each (the resulting title of the same character is kept as usual)
            val left = ins.filter { n -> typed.any { it in n } }.groupingBy { it }.eachCount().toMutableMap()
            // Also, the input box for focus shows the words you type: lines starting with these words and longer ones are associations
            val suggesting = e.inputs?.focused?.let { f -> typed.filter { it in f } }.orEmpty()
            lines.filterNot { l ->
                val n = norm(l)
                val k = left[n] ?: 0
                if (k > 0) { left[n] = k - 1; true } else n !in ins && suggesting.any { n.startsWith(it) && n.length > it.length }
            }
        }
        return if (kept.size == lines.size) e else kept.joinToString("\n").takeIf { it.isNotBlank() }?.let { e.copy(text = it) }
    }

    companion object {
        /** Security upper limit for the total word count in the ledger. */
        const val STORE_CHARS = 400_000
        /** The target maximum number of total words for excerpts handed to the verification model (not a single item containing a factual answer is lost; if it cannot be placed, each is shortened). */
        const val EXCERPT_CHARS = 6_000
        /** When excerpting, leave a few lines before and after the line that matches the facts (if you can't fit them, gradually reduce to zero). */
        const val EXCERPT_CONTEXT = 2
        /** Entries without facts (the most recent or most recent reading somewhere) only give this many words at the beginning. */
        const val HEAD_CHARS = 600
        /** When I couldn't put them down, each excerpt would leave at least this many words. */
        const val MIN_EXCERPT = 300
        /** The most recent items submitted for verification. */
        const val RECENT = 1
        /** Screen readers, web pages, and other AI responses can be at most this many words per sentence. */
        const val READ_CHARS = 6_000
        /** Command output, file content, and tool facts can be as many words as many words per entry (truncated by beginning and end). */
        const val OUTPUT_CHARS = 4_000

        private val WS = Regex("\\s+")
        private fun norm(s: String) = s.replace(WS, "")
        private val PLACE_SPLIT = Regex("[^\\p{L}\\p{N}]+")
        private val PLACE_NOISE = setOf("com", "cn", "net", "org", "www", "http", "https", "android", "app", "html", "m")

        /** Words mentioned in the app or website that can be mentioned in the question or answer (package name, domain name paragraphs; those that are too short or common do not count). */
        private fun placeNames(where: String): List<String> =
            where.lowercase().split(PLACE_SPLIT).filter { it.length >= 3 && it !in PLACE_NOISE }

        /**
         * Excerpt for the verification model: [text] [hits] and the [2]]] lines before and after, with the omitted line written as "[omitting N lines]"; When there is no matching row
         * (or [withHead]) additionally add the initial [HEAD_CHARS] character.
         * [cap] is the maximum number of characters per line (cut by line; truncated items are also marked).
         */
        fun excerpt(text: String, hits: Set<Int>, context: Int, cap: Int = Int.MAX_VALUE, withHead: Boolean = false): String {
            val ls = text.lines()
            var size = 0
            val head = ls.indices.takeWhile { i -> (size < HEAD_CHARS).also { size += ls[i].length + 1 } }.toSet()
            val near = hits.flatMap { h -> (h - context)..(h + context) }.filter { it in ls.indices }.toSet()
            val keep = if (hits.isEmpty() || withHead) head + near else near
            val out = StringBuilder()
            var skipped = 0
            fun flush() { if (skipped > 0) { out.append("[Omitting $skipped row] \n"); skipped = 0 } }
            var room = cap
            for (i in ls.indices) {
                if (i !in keep || room <= 0) { skipped++; continue }
                flush()
                val l = ls[i]
                if (l.length <= room) { out.append(l).append('\n'); room -= l.length + 1 }
                else { out.append(l.take(room)).append("[Omitting ${l.length - room} characters at the end of this line] \n"); room = 0 }
            }
            flush()
            return out.toString().trimEnd()
        }

        private fun clip(kind: ObsKind, t: String): String = when (kind) {
            ObsKind.Read, ObsKind.Reply, ObsKind.UserSaid, ObsKind.Attachment -> t.take(READ_CHARS)
            ObsKind.Output, ObsKind.Fact ->
                if (t.length <= OUTPUT_CHARS) t else t.takeWhole(OUTPUT_CHARS * 3 / 4) + "\n… (Omitted in the middle)... \n" + t.takeLastWhole(OUTPUT_CHARS / 4)
        }
    }
}
