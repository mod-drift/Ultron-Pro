package com.wangzan101.ultronpro.core.frontdesk

import com.wangzan101.ultronpro.core.agent.DeskTurn
import com.wangzan101.ultronpro.core.agent.Turn
import java.security.MessageDigest
import java.util.Base64

/**
 * "What does the dialogue look like?": every round that's left and what's happening at this moment is written in a paragraph for the model.
 * The history viewed by the front desk ([LlmBrain.seed] uses [user], [ultronpro]), the task board ([active] is [DeskBoard]) and the external entrance (other AI) get the same writing method;
 * If you add a new card in the future, as long as it is written on a line here, it will be automatically visible externally. No cutoff, no definite number: write as long as a round is, and include every step of what you are doing.
 */
object DeskTranscript {
    /** Files included in one round: [id] is obtained using the file tool; [kind] is file, image, video, audio. */
    data class Item(val id: String, val name: String, val size: Long?, val kind: String = "file")

    /** The saved round and what it brings. */
    data class Row(val turn: Turn, val items: List<Item> = emptyList())

    /** The user said the same thing; from another entrance, the front desk and outside, the same thing was shown where it was stated. */
    fun user(turn: Turn): String = turn.via?.let { "(via $it) ${turn.userText}" } ?: turn.userText

    /** What ULTRON-PRO said in this round; the report of a task carries its number, and the front desk uses it to read the entire result and document when asking for details. */
    fun ultronpro(turn: Turn): String {
        val reportOf = turn.deskTasks.singleOrNull()?.takeIf { turn.status == DeskTurn.REPORT_STATUS }
        return reportOf?.let { "${turn.outcome}\n[task_id $it]" } ?: turn.outcome
    }

    /** A few lines written in one round: who said what, what ULTRON-PRO said (what was not said, the reason why the half-said and unfinished reply was written), the tasks assigned in this round, and the documents brought. */
    fun row(row: Row): String = buildList {
        val turn = row.turn
        if (turn.userText.isNotBlank()) add("User${turn.via?.let { " (via $it)" } ?: ""}: ${turn.userText}")
        val failure = DeskTurn.failure(turn) ?: turn.note?.takeIf { !DeskTurn.isDesk(turn) && turn.outcome.isBlank() }
        when {
            // Words that are not finished (the next step is wrong): Words that are spoken and reasons that are consistent with the failure on the interface
            turn.outcome.isNotBlank() -> {
                add("ULTRON-PRO: ${ultronpro(turn)}")
                DeskTurn.failure(turn)?.let { add("ULTRON-PRO could not finish its reply: $it") }
            }
            failure != null -> add("ULTRON-PRO could not reply: $failure")
        }
        if (turn.status == DeskTurn.STATUS) turn.deskTasks.forEach { add("  started task_id $it") }
        row.items.forEach { add("  ${it.kind} ${it.id}: ${it.name}${it.size?.let { s -> " (${bytes(s)})" } ?: ""}") }
    }.joinToString("\n")

    /** What we are doing at the moment: the same task board that the front desk looks at each round; if not, it is null. */
    fun active(views: List<DeskTaskView>): String? = DeskBoard.render(views)

    /** The whole paragraph: the saved rounds (oldest first) and the things being done. */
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
 * The external entrance looks at new things "after the last one" by cursor: new rounds, new steps in the business, changed status, and others. One step is not lost, and it is not certain.
 * What you mark is the round you saw, the step you saw for each thing you were doing, and the current status; if the conversation is shortened (edited, reposted, cut off), it will start from the beginning.
 */
object DeskFeed {
    /** Where did you see it? */
    data class Cursor(
        val turns: Int,
        val tasks: Map<String, Seen> = emptyMap(),
        val prefix: String? = null,
        val recent: List<String> = emptyList(),
    ) {
        data class Seen(val steps: Int, val state: String)

        /** Write it as a string of words brought back by the other party. */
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
            /** Unrecognized cursors are treated as if they were not brought (given from the beginning). */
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

    /** New stuff after [since]. When [text] is an empty string, there is nothing new; [urgent]: There is something worth waking up the caller immediately (ULTRON-PRO has said something, has something to wait for the user, and has finished). */
    data class Delta(val text: String, val urgent: Boolean, val cursor: Cursor)

    // The dialogue is inserted by speaking time, and late responses are not necessarily at the end. Only the latest version is taken by article, avoiding the endless growth of the cursory signs of history.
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

    /** What do you see now? */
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
        // The old tags are only bar numbers, and the old rules are used for the first time.
        val restart = since == null || since.turns > rows.size ||
            (since.prefix != null && prefixOf(versions, from) != since.prefix)
        val fresh = if (restart) rows else {
            // Each read version matches only once, and the same numbered and identical duplicate message is also delivered article by article.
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
                // Just a few more steps: a few new steps, not a single wake-up call
                v.steps.drop(seen.steps).takeIf { it.isNotEmpty() }?.let { steps ->
                    lines += "- task_id ${v.taskId} · ${v.title} · new steps: " + steps.joinToString(" → ") { it.text }
                }
            } else {
                if (v.state != DeskTaskPhase.Running && v.state != DeskTaskPhase.Queued) urgent = true
                DeskBoard.render(listOf(v))?.let { lines += it }
            }
        }
        // What was in progress last time but not on the board this time (was collected): the ending is in the newly saved round
        return Delta(lines.joinToString("\n"), urgent, now)
    }

    /** The current status of a thing is recorded as one word. If it changes, there will be something new: stage, ranking, and things waiting. */
    private fun key(v: DeskTaskView): String =
        listOfNotNull(v.state.name, v.position?.toString(), v.need?.let(::needKey)).joinToString(".")

    /** If the question stem is the same, the options may be changed. Code in display order, retain the boundaries of each item, and put only the summary in the cursor. */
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
