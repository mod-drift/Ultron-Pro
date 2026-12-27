package com.wangzan101.ultronpro.cap.phone.shell

/**
 * What to do with the app on the ULTRON-PRO screen at the end of the task (rules on the shell side, don't touch the system interface, just test unit tests directly).
 *
 * By default, it stays: move to the home screen and place it at the very end. In recent tasks, users can see it stopped at the page ULTRON-PRO finished, and next time ULTRON-PRO opens it, it will continue to that page.
 * The default option for making sound (playing audio or video) at this moment is off, so it doesn't suddenly sound when the task ends or the mute resumes. The model has been labeled according to the user's own words ([keep] / [[close])
 * Takes precedence over default. ULTRON-PRO's own pages and non-regular app pages (such as the desktop and recent tasks) will be closed on the screen.
 */
object AppsAfterTask {
    /** Why is the decision to keep a task this way? [wire] Write results and run logs. */
    enum class Why(val wire: String) {
        /** Model marked. */
        Marked("marked"),
        /** At this moment, he was speaking. */
        Playing("playing"),
        /** You can't read whether it's making any sound, but it's being silently held by ULTRON-PRO: it may suddenly sound when restoring mute, so pressing the sound counts. */
        PlaybackUnknown("playback_unknown"),
        /** Default: Stay. */
        Default("default"),
        /** ULTRON-PRO's own page. */
        Own("ultronpro"),
        /** Not a page of a regular app. */
        NotApp("not_app"),
        /** This system couldn't move tasks, so it just shut down the screen as usual. */
        MoveUnsupported("move_not_supported"),
        /** After moving it to the main screen, it remains visible even when the time outs: it cannot be left in front of the user; when moved back to the ULTRON-PRO screen, it is turned off with the screen. */
        StillInFront("still_in_front"),
    }

    /**
     * A task on the screen: [keys] is the key replaced by the package to which it belongs (see [keyOf]), [playing] is null if unreadable,
     * [muted] is that it is currently being held quietly by ULTRON-PRO (it will be restored during finishing).
     */
    data class Task(val id: Int, val keys: List<String>, val standard: Boolean, val own: Boolean, val playing: Boolean?, val muted: Boolean = false)

    data class Fate(val task: Task, val keep: Boolean, val why: Why) {
        val key: String get() = task.keys.firstOrNull().orEmpty()
    }

    /** Key: The original copy (the user where ULTRON-PRO resides) is the package name, and the other is package_name@user, written the same way as mute record ([AppAudioKey]). */
    fun keyOf(packageName: String, userId: Int, myUser: Int): String =
        AppAudioKey.of(packageName, userId.takeIf { it != myUser && it >= 0 })

    /** The key of the model target is written in the same way: write the other copy of the user where ULTRON-PRO is located, equal to the original copy; Discard those that don't meet the format. */
    fun normalize(keys: Array<String>?, myUser: Int): Set<String> = keys.orEmpty().mapNotNull { k ->
        AppAudioKey.parse(k)?.let { (pkg, user) -> AppAudioKey.of(pkg, user?.takeIf { it != myUser }) }
    }.toSet()

    fun decide(tasks: List<Task>, keep: Set<String>, close: Set<String>): List<Fate> = tasks.map { t ->
        when {
            t.own -> Fate(t, false, Why.Own)
            !t.standard -> Fate(t, false, Why.NotApp)
            t.keys.any { it in close } -> Fate(t, false, Why.Marked)
            t.keys.any { it in keep } -> Fate(t, true, Why.Marked)
            t.playing == true -> Fate(t, false, Why.Playing)
            // Can't read or make a sound: not left behind by the quiet (if it were to speak, it would have already made a sound; the ending doesn't change anything); Silently count aloud to avoid sudden sounds during restoration
            t.playing == null && t.muted -> Fate(t, false, Why.PlaybackUnknown)
            else -> Fate(t, true, Why.Default)
        }
    }

    /**
     * After moving over, check again: if you haven't marked 'keep' or just started making noise, change it to turn off (mute will play once restored). Photos marked with keep.
     */
    fun recheck(fate: Fate, playingNow: Boolean?): Fate =
        if (fate.keep && fate.why != Why.Marked && playingNow == true) fate.copy(keep = false, why = Why.Playing) else fate

    /**
     * UIDs currently playing in `dumpsys audio`: one line per player `AudioPlaybackConfiguration piid:.. u/pid:<uid>/<pid> state:started ..`.
     * If it is not recognized as the output of the audio service (without playback records), it is null, and the caller treats it as "unreadable."
     */
    fun playingUids(dumpsys: String): Set<Int>? {
        if (!dumpsys.contains(PLAYBACK_SECTION)) return null
        return dumpsys.lineSequence().filter { "AudioPlaybackConfiguration" in it }
            .mapNotNull { PLAYER.find(it) }
            .filter { it.groupValues[2] == "started" }
            .mapNotNull { it.groupValues[1].toIntOrNull() }
            .filter { it >= 0 }
            .toSet()
    }

    /** The item turned off in the results: Key: Reason. */
    fun closedEntry(f: Fate): String = "${f.key}:${f.why.wire}"

    /**
     * One line in the diagnostic information: count only the number of items, without listing the package name (the diagnostic information does not state what is installed or what has been opened).
     * For example: "kept 1, closed 1 (playing 1)", "closed 2 (move not supported)", "none".
     */
    fun diagnosticsLine(kept: Int, closed: List<String>, note: String?): String {
        if (kept == 0 && closed.isEmpty()) return note?.let { "none ($it)" } ?: "none"
        val reasons = closed.map { it.substringAfterLast(':') }.groupingBy { it }.eachCount()
            .entries.sortedBy { it.key }.joinToString(", ") { "${it.key.replace('_', ' ')} ${it.value}" }
        val parts = listOfNotNull(
            "kept $kept".takeIf { kept > 0 },
            if (closed.isEmpty()) null else "closed ${closed.size}" + (if (reasons.isEmpty()) "" else " ($reasons)"),
        )
        return parts.joinToString(", ") + (note?.let { "; $it" } ?: "")
    }

    // Bundle of finishDisplay
    const val KEY_KEPT = "kept"
    const val KEY_CLOSED = "closed"
    const val KEY_NOTE = "note"

    /** If you can't move it, write it in your notes. */
    const val NOTE_MOVE_UNSUPPORTED = "move not supported"
    const val NOTE_PLAYBACK_UNKNOWN = "playback unknown"
    /** Some tasks are visible after moving over, but nothing is left. */
    const val NOTE_STILL_IN_FRONT = "still visible on main, closed"
    /** Front number: moved over but couldn't unhide it, recently not visible in the quest, next time you open the same copy, move it back to make up for it. */
    const val NOTE_LEFT_HIDDEN = "left hidden on main"
    /** Couldn't read the task list on the main screen, couldn't check if the left ones had been retreated to the back. */
    const val NOTE_SETTLE_UNKNOWN = "behind check unavailable"

    // AudioPlaybackConfiguration.PLAYER_STATE_STARTED
    const val PLAYER_STATE_STARTED = 2
    private const val PLAYBACK_SECTION = "PlaybackActivityMonitor"
    private val PLAYER = Regex("""u/pid:(-?\d+)/-?\d+\s+state:(\w+)""")
}

/**
 * A task left behind the main screen at the end of a mission ([[ShellService.kept]): key and leave time ([[android.os.SystemClock.elapsedRealtime]).
 */
internal data class KeptTask(val key: String, val keptAt: Long) {
    /**
     * After leaving it, the user pulls it to the foreground (the system records the last active moment [lastActiveTime] later than the left moment), which becomes the user's:
     * ULTRON-PRO reopens this app without moving it, restarting it without closing it. If the last active moment (null) is not read, it is still counted as left by ULTRON-PRO.
     */
    fun userTookOver(lastActiveTime: Long?): Boolean = lastActiveTime != null && lastActiveTime > keptAt
}
