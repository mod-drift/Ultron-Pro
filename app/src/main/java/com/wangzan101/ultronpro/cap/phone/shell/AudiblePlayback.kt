package com.wangzan101.ultronpro.cap.phone.shell

/**
 * The rule "it's really loud at the moment" (on the side of the shell, without touching the system interface, with the unit testing directly measured).
 *
 * The system is AudioPlaybackConfiguration, and the player is not sound: the player stopped by PLAY_AUDIO is started
 * Starting from Android 14, the system also remembers what muted it (the `mutedState:` of getMutedBy / dumpsys, the one blocked by PLAY_AUDIO is appOps / opPlayAudio).
 * It's true that the sound is on the air and not being silenced for any reason; the silenced (PLAY_AUDIO, App itself to 0, volume curve, whole silence, volume 0) is not counted.
 * The system is not clear when it says the reasons for silentness (Anzor 14 before), and always says "not known" and does not use started as sound, so that the silence is not reported as false.
 */
object AudiblePlayback {
    /** A player: [mutedBy] is the MUTED_BY_* bit (0 means it has not been muted), and it is null if the system does not report the time. */
    data class Player(val piid: Int, val uid: Int, val started: Boolean, val mutedBy: Int?)

    /** The uid of the sound; it is null (cannot tell) when there is a player playing but its mute reason cannot be read. */
    fun audibleUids(players: List<Player>): Set<Int>? {
        val started = players.filter { it.started && it.uid >= 0 }
        if (started.any { it.mutedBy == null }) return null
        return started.filter { it.mutedBy == 0 }.mapTo(HashSet()) { it.uid }
    }

    /**
     * In [candidates] (key → package name, user) the key that is being spoken at the moment. uid belongs to a user ([PER_USER_RANGE] section),
     * And there is this package under this uid (packages sharing the same uid are considered the same), even if this one is making a sound.
     */
    fun audibleKeys(audibleUids: Set<Int>, candidates: Map<String, Pair<String, Int>>, packagesOf: (uid: Int) -> Set<String>): Set<String> {
        if (audibleUids.isEmpty()) return emptySet()
        val owners = audibleUids.associateWith(packagesOf)
        return candidates.filterValues { (pkg, user) ->
            owners.any { (uid, pkgs) -> uid / PER_USER_RANGE == user && pkg in pkgs }
        }.keys
    }

    /**
     * Read the player from `dumpsys audio` (the fallback method when the uid is hidden and the interface cannot be obtained). There is no `mutedState:` in the line (before Android 14)
     * The mute reason is recorded as null. The section that cannot be read from the player is null.
     */
    fun parseDumpsys(dumpsys: String): List<Player>? {
        if (!dumpsys.contains(PLAYBACK_SECTION)) return null
        return dumpsys.lineSequence().filter { "AudioPlaybackConfiguration" in it }.mapNotNull { line ->
            val m = PLAYER.find(line) ?: return@mapNotNull null
            val uid = m.groupValues[1].toIntOrNull() ?: return@mapNotNull null
            Player(
                piid = PIID.find(line)?.groupValues?.get(1)?.toIntOrNull() ?: -1,
                uid = uid,
                started = m.groupValues[2] == "started",
                mutedBy = mutedState(line),
            )
        }.toList()
    }

    /** `mutedState:none` → 0; `mutedState:opPlayAudio clientVolume` (or other reasons added by the system itself) → non-0; if there is no such item, it is null. */
    internal fun mutedState(line: String): Int? {
        val at = line.indexOf(MUTED_STATE)
        if (at < 0) return null
        val first = line.substring(at + MUTED_STATE.length).trim().substringBefore(' ')
        return when (first) {
            "" -> null
            "none" -> 0
            else -> 1
        }
    }

    // android.os.UserHandle.PER_USER_RANGE
    const val PER_USER_RANGE = 100_000
    private const val PLAYBACK_SECTION = "PlaybackActivityMonitor"
    private const val MUTED_STATE = "mutedState:"
    private val PLAYER = Regex("""u/pid:(-?\d+)/-?\d+\s+state:(\w+)""")
    private val PIID = Regex("""piid:(-?\d+)""")
}
