package com.wangzan101.ultronpro.cap.phone.shell

/**
 * What to do with the App on the ULTRON-PRO screen at the end of the task (rules on the side of the casing, do not touch the system interface, and directly test the unit test).
 *
 * Leave it by default: moved to the home screen and placed at the end. Users can see in recent tasks that it stops on the page where ULTRON-PRO has finished. The next time ULTRON-PRO opens it, it will also continue on this page.
 * The sound is being switched off by default at this time, so that the task does not go off, the silent sound is back. The model is marked according to the user
 * Priority is given to the default. ULTRON-PRO has its own page, which is not a regular App page (desktop, recent task category), which is always closed.
 */
object AppsAfterTask {
    /** Why is a task determined this way? [wire] Write the results and running records. */
    enum class Why(val wire: String) {
        /** The model has been marked. */
        Marked("marked"),
        /** Making a sound at this moment. */
        Playing("playing"),
        /** It cannot be read whether it is making a sound or not, and it is being muted by ULTRON-PRO: it may suddenly sound when it is restored to mute, and it counts as making a sound. */
        PlaybackUnknown("playback_unknown"),
        /** Default: Leave. */
        Default("default"),
        /** ULTRON-PRO owns its own page. */
        Own("ultronpro"),
        /** Not a page of a normal App. */
        NotApp("not_app"),
        /** This system cannot move tasks and is still closed with the screen. */
        MoveUnsupported("move_not_supported"),
        /** Move to the main screen until the time is over: cannot stay in front of the user, move back to the ULTRON-PRO screen and turn off. */
        StillInFront("still_in_front"),
    }

    /**
     * A task on the screen: [keys] is the key replaced by the package to which its page belongs (see [keyOf]), [playing] is null when it cannot be read,
     * [muted] means it is being muted by ULTRON-PRO at the moment (it will be restored at the end).
     */
    data class Task(val id: Int, val keys: List<String>, val standard: Boolean, val own: Boolean, val playing: Boolean?, val muted: Boolean = false)

    data class Fate(val task: Task, val keep: Boolean, val why: Why) {
        val key: String get() = task.keys.firstOrNull().orEmpty()
    }

    /** Key: The original copy (the user where ULTRON-PRO is located) is the package name, and the other copy is package name@user, which is written in the same way as the silent record ([AppAudioKey]). */
    fun keyOf(packageName: String, userId: Int, myUser: Int): String =
        AppAudioKey.of(packageName, userId.takeIf { it != myUser && it >= 0 })

    /** Change the model object key to the same writing method: the other copy written as ULTRON-PRO for the user is equal to the original copy; the one that does not conform to the format is discarded. */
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
            // I can't read the sound: it's not being left silent (it's going to sound, it's not going to change anything); it's going to be quiet, so it doesn't suddenly ring back
            t.playing == null && t.muted -> Fate(t, false, Why.PlaybackUnknown)
            else -> Fate(t, true, Why.Default)
        }
    }

    /**
     * After moving over, take another look: it is not marked keep, and if it starts making sound now, change it to off (it will sound as soon as the mute is restored). Photos marked keep will be retained.
     */
    fun recheck(fate: Fate, playingNow: Boolean?): Fate =
        if (fate.keep && fate.why != Why.Marked && playingNow == true) fate.copy(keep = false, why = Why.Playing) else fate

    /**
     * Those uids being played in `dumpsys audio`: one line per player `AudioPlaybackConfiguration piid:.. u/pid:<uid>/<pid> state:started ..`.
     * The output (the section in which the record was not played) was not recognized as an audio service, which was null, and the caller was asked to press Unread.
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

    /** The item turned off in the result: key: reason. */
    fun closedEntry(f: Fate): String = "${f.key}:${f.why.wire}"

    /**
     * One line in the diagnostic information: only counts the number, does not list the package name (the diagnostic information does not include what is installed or opened).
     * "and it's like, "kept 1, closed 1 (playing 1)」「closed 2 (move not supported)」「none」。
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

    /** Write the words in the note when it cannot be moved. */
    const val NOTE_MOVE_UNSUPPORTED = "move not supported"
    const val NOTE_PLAYBACK_UNKNOWN = "playback unknown"
    /** After the task was moved, it was always visible and was not left behind. */
    const val NOTE_STILL_IN_FRONT = "still visible on main, closed"
    /** With a number in front: Moved it but failed to unhide it. It cannot be seen in the recent tasks. Move it back and make up for it next time you open the same copy. */
    const val NOTE_LEFT_HIDDEN = "left hidden on main"
    /** The task list on the main screen cannot be read, and it is not checked whether the tasks left on it have been moved to the back. */
    const val NOTE_SETTLE_UNKNOWN = "behind check unavailable"

    // AudioPlaybackConfiguration.PLAYER_STATE_STARTED
    const val PLAYER_STATE_STARTED = 2
    private const val PLAYBACK_SECTION = "PlaybackActivityMonitor"
    private val PLAYER = Regex("""u/pid:(-?\d+)/-?\d+\s+state:(\w+)""")
}

/**
 * A task left behind the home screen when the task ends ([ShellService.kept]): key and left time ([android.os.SystemClock.elapsedRealtime]).
 */
internal data class KeptTask(val key: String, val keptAt: Long) {
    /**
     * The user who left it was the user who pulled it to the front desk
     * ULTRON-PRO Open this app again without moving it, reopen it without closing it. If the last active time (null) cannot be read, it will still be counted as left by ULTRON-PRO.
     */
    fun userTookOver(lastActiveTime: Long?): Boolean = lastActiveTime != null && lastActiveTime > keptAt
}
