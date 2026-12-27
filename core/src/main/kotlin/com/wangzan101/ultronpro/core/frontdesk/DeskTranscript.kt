package com.wangzan101.ultronpro.core.frontdesk

import com.wangzan101.ultronpro.core.agent.DeskTurn
import com.wangzan101.ultronpro.core.agent.Turn
import java.security.MessageDigest
import java.util.Base64

/**
 * Text for "What the conversation looks like": Every saved round and the task being done at the moment is written as a paragraph for the model to see.
 * The history ([[LlmBrain.seed] used [[user], [[ultronpro]), the task board ([active] is [[DeskBoard]), and external portals (other AIs) all use the same format;
 * When adding a new card later, as long as it is written in a line here, it will automatically appear on the outside. Uncut and unpredictable: write as long as a round lasts; what you are doing is happening and every step you take.
 */
object DeskTranscript {
    /** Files included in a round: [id] retrieved using the file tool; [kind] are file, image, video, audio. */
    data class Item(val id: String, val name: String, val size: Long?, val kind: String = "file")

    /** Save a round and what it carries. */
    data class Row(val turn: Turn, val items: List<Item> = emptyList())

    /** Words from users; Speaking from another entrance, the front sign indicates where it is said ("(via Claude)"), and the front desk and the outside see the same document. */
    fun user(turn: Turn): String = turn.via?.let { "(via $it) ${turn.userText}" } ?: turn.userText

    /** What ULTRON-PRO said in this round: A task report is labeled with its number, and when asked for details, the front desk uses it to read the entire result and document. */
    fun ultronpro(turn: Turn): String {
        val reportOf = turn.deskTasks.singleOrNull()?.takeIf { turn.status == DeskTurn.REPORT_STATUS }
        return reportOf?.let { "${turn.outcome}\n[task_id $it]" } ?: turn.outcome
    }

    /** A few lines written in one round: who said what, what ULTRON-PRO said (unsaid, reasons for half-replete responses), tasks dispatched this round, and files brought. */
    fun row(row: Row): String = buildList {
        val turn = row.turn
        if (turn.userText.isNotBlank()) add("User${turn.via?.let { " (via $it)" } ?: ""}: ${turn.userText}")
        val failure = DeskTurn.failure(turn) ?: turn.note?.takeIf { !DeskTurn.isDesk(turn) && turn.outcome.isBlank() }
        when {
            // If you say something but don't finish replying (mistake in the next step): Give both what you said and the reason, and match the failure marked on the interface
            turn.outcome.isNotBlank() -> {
                add("ULTRON-PRO: ${ultronpro(turn)}")
                DeskTurn.failure(turn)?.let { add("ULTRON-PRO could not finish its reply: $it") }
            }
            failure != null -> add("ULTRON-PRO could not reply: $failure")
        }
        if (turn.status == DeskTurn.STATUS) turn.deskTasks.forEach { add("  started task_id $it") }
        row.items.forEach { add("  ${it.kind} ${it.id}: ${it.name}${it.size?.let { s -> " (${bytes(s)})" } ?: ""}") }
    }.joinToString("\n")

    /** What he was doing at this moment: the same task board as the one the front desk looks at each turn; Null when not available. */
    fun active(views: List<DeskTaskView>): String? = DeskBoard.render(views)

    /** Whole section: Stored rounds (old ones first) and ongoing matters. */
    fun render(rows: List<Row>, views: List<DeskTaskView>): String = listOfNotNull(
        rows.map(::row).filter { it.isNotBlank() }.joinToString("\n").takeIf { it.isNotBlank() },
        active(views)?.let { "In progress:\n$it" },
    ).joinToString("\n\n")

    private fun bytes(n: Long): String = when {
        n >= 1L shl 20 -> String.format(java.util.Locale.ROOT, "%.1f MB", n / 1048576.0)
        n >= 1L shl 10 -> String.format(java.util.Locale.ROOT, "%.0f KB", n / 1024.0)
        else -> "$n B"
    }
}

/**
 * External access to view new things "since last time" by cursors: newly saved turns, ongoing tasks, new steps, changed states, and other user updates. Not missing a single step, nor is there a fixed number.
 * The tour marks the number of rounds, the steps of each ongoing task, and the current state; If a conversation is shortened (edited, reposted, or cut), it is given from the beginning.
 */
object DeskFeed {
    /** Where do you see it? */
    data class Cursor(
        val turns: Int,
        val tasks: Map<String, Seen> = emptyMap(),
        val prefix: String? = null,
        val recent: List<String> = emptyList(),
    ) {
        data class Seen(val steps: Int, val state: String)

        /** Write it down as a string of words brought back by the other party. */
        fun encode(): String {
            val body = buildString {
                append(turns)
                if (prefix != null) {
                    append(',').append(prefix)
                    recent.forEach { append(',').append(it) }
                }
                tasks.forEach { (id, s) -> append(';').append(id).append('=').append(s.steps).append(':').append(s.state) }
            }
            return Base64.getUrlEncoder().withoutPadding().encodeToString(body.toByteArray(Charsets.UTF_8))
        }

        companion object {
            /** If you don't recognize the cursor, just pretend you didn't bring it (give it from scratch). */
            fun decode(text: String?): Cursor? = runCatching {
                val body = String(Base64.getUrlDecoder().decode(text!!.trim()), Charsets.UTF_8)
                val parts = body.split(';')
                val tasks = parts.drop(1).associate { p ->
                    val (id, rest) = p.split('=', limit = 2)
                    val (steps, state) = rest.split(':', limit = 2)
                    id to Seen(steps.toInt(), state)
                }
                val history = parts[0].split(',')
                val count = history.first().toInt().also { require(it >= 0) }
                val recent = history.drop(2)
                require(recent.size <= minOf(count, WINDOW))
                Cursor(count, tasks, history.getOrNull(1), recent)
            }.getOrNull()
        }
    }

    /** [since] New things after that. [text] When it is an empty string, nothing new is found; [urgent]: There are those worth waking up immediately (ULTRON-PRO spoke, waiting for the user, done). */
    data class Delta(val text: String, val urgent: Boolean, val cursor: Cursor)

    // Conversations are inserted according to the time of the call; late replies may not be at the end. Only the most recent versions are recorded one by one to avoid cursors growing infinitely over history.
    private const val WINDOW = 32
    private fun versions(rows: List<DeskTranscript.Row>): List<String> {
        val digest = MessageDigest.getInstance("SHA-256")
        val encoder = Base64.getUrlEncoder().withoutPadding()
        return rows.map { row ->
            val content = "${row.turn.runId}\u0000${row.turn.atMs}\u0000${DeskTranscript.row(row)}"
            encoder.encodeToString(digest.digest(content.toByteArray()).copyOf(12))
        }
    }

    private fun prefixOf(versions: List<String>, count: Int): String {
        val hash = MessageDigest.getInstance("SHA-256")
        for (i in 0 until count) hash.update(versions[i].toByteArray())
        return Base64.getUrlEncoder().withoutPadding().encodeToString(hash.digest().copyOf(12))
    }

    /** Where do you see it now? */
    fun cursor(rows: List<DeskTranscript.Row>, views: List<DeskTaskView>): Cursor =
        cursorOf(versions(rows), views)

    private fun cursorOf(versions: List<String>, views: List<DeskTaskView>): Cursor = Cursor(
        versions.size, views.associate { it.taskId to Cursor.Seen(it.steps.size, key(it)) },
        prefixOf(versions, (versions.size - WINDOW).coerceAtLeast(0)), versions.takeLast(WINDOW),
    )

    fun since(rows: List<DeskTranscript.Row>, views: List<DeskTaskView>, since: Cursor?): Delta {
        val versions = versions(rows)
        val now = cursorOf(versions, views)
        val from = if (since == null) 0 else since.turns - since.recent.size
        // Earlier history changes or dialogues are synchronized from the beginning. The old cursor only had a number of bars, and the old rules were retained for the first read.
        val restart = since == null || since.turns > rows.size ||
            (since.prefix != null && prefixOf(versions, from) != since.prefix)
        val fresh = if (restart) rows else {
            // Each read version matches only once, and duplicate messages without numbers with identical content must be delivered one by one.
            val seen = since.recent.toMutableList()
            rows.filterIndexed { i, _ -> i >= from && !seen.remove(versions[i]) }
        }
        val lines = mutableListOf<String>()
        var urgent = fresh.any { it.turn.outcome.isNotBlank() || DeskTurn.failure(it.turn) != null }
        fresh.map(DeskTranscript::row).filter { it.isNotBlank() }.takeIf { it.isNotEmpty() }?.let { lines += it.joinToString("\n") }
        val changed = views.filter { v ->
            val seen = since?.tasks?.get(v.taskId)
            restart || seen == null || seen.state != key(v) || seen.steps != v.steps.size
        }
        changed.forEach { v ->
            val seen = since?.tasks?.get(v.taskId)
            if (!restart && seen != null && seen.state == key(v) && v.state != DeskTaskPhase.NeedsYou) {
                // Just a few more steps: list these new steps, not wake them up individually
                v.steps.drop(seen.steps).takeIf { it.isNotEmpty() }?.let { steps ->
                    lines += "- task_id ${v.taskId} · ${v.title} · new steps: " + steps.joinToString(" → ") { it.text }
                }
            } else {
                if (v.state != DeskTaskPhase.Running && v.state != DeskTaskPhase.Queued) urgent = true
                DeskBoard.render(listOf(v))?.let { lines += it }
            }
        }
        // Last time it was in the process, this time it's not on the board (closed up): The ending is in the newly saved round
        return Delta(lines.joinToString("\n"), urgent, now)
    }

    /** The state of an event at this moment is recorded in a word; if it changes, it's considered something new: stage, rank, or what is waiting for. */
    private fun key(v: DeskTaskView): String =
        listOfNotNull(v.state.name, v.position?.toString(), v.need?.let(::needKey)).joinToString(".")

    /** The question stem is the same, but the options may have changed. Encode according to display order, keep the boundaries of each item, and only the summary is stored in the cursor. */
    private fun needKey(need: DeskNeed): String {
        val question = buildString {
            for (part in listOf(need.prompt.orEmpty(), need.action?.name.orEmpty()) + need.options.orEmpty()) {
                append(part.length).append(':').append(part)
            }
        }
        val hash = java.security.MessageDigest.getInstance("SHA-256").digest(question.toByteArray())
        return Base64.getUrlEncoder().withoutPadding().encodeToString(hash.copyOf(12))
    }
}
