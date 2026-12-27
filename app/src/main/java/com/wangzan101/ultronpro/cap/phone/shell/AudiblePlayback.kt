package com.wangzan101.ultronpro.cap.phone.shell

/**
 * The rule of "Speaking Out Right Now" (on one side of the casing, don't touch the system interface, test unit tests directly).
 *
 * In the system's AudioPlaybackConfiguration, playing (started) does not mean there is sound: a player blocked by PLAY_AUDIO is still 'started',
 * Starting from Android 14, the system also notes that it was disabled by something (getMutedBy / dumpsys [`mutedState:`, PLAY_AUDIO blocked by appOps / opPlayAudio).
 * Only those who are currently broadcasting and haven't been silenced for any reason can be considered truly speaking out; Muted items (PLAY_AUDIO, the app setting the volume to 0, volume curves, overall mute, or volume set to 0) do not count.
 * If the system doesn't report the reason for mute (before Android 14), if you can't tell why, always answer 'Don't know' and don't use 'started' as a sound, so as to avoid mistakenly reporting a silent device as a sound.
 */
object AudiblePlayback {
    /** A player: [mutedBy] is MUTED_BY_* bit (0 means not silenced), and the system does not chime when null. */
    data class Player(val piid: Int, val uid: Int, val started: Boolean, val mutedBy: Int?)

    /** In the speaking uid; If a player is playing but cannot read the mute reason, it is null (indistinguishable). */
    fun audibleUids(players: List<Player>): Set<Int>? {
        val started = players.filter { it.started && it.uid >= 0 }
        if (started.any { it.mutedBy == null }) return null
        return started.filter { it.mutedBy == 0 }.mapTo(HashSet()) { it.uid }
    }

    /**
     * [candidates] (key → package name, user) is currently making a sound. uid belongs to a certain user ([PER_USER_RANGE] paragraph),
     * And under this uid, there is a package (the package sharing the same UID counts), so even if this one is speaking,
     */
    fun audibleKeys(audibleUids: Set<Int>, candidates: Map<String, Pair<String, Int>>, packagesOf: (uid: Int) -> Set<String>): Set<String> {
        if (audibleUids.isEmpty()) return emptySet()
        val owners = audibleUids.associateWith(packagesOf)
        return candidates.filterValues { (pkg, user) ->
            owners.any { (uid, pkgs) -> uid / PER_USER_RANGE == user && pkg in pkgs }
        }.keys
    }

    /**
     * Read the player from `dumpsys audio` (a fallback when the uid is hidden or the interface is unavailable). There is no `mutedState:` in the line (Android before 14)
     * The reason for muting is marked as null. The segment where the player cannot be read is null.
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

    /** `mutedState:none` → 0; `mutedState:opPlayAudio clientVolume` (Or other reasons added by the system itself) → Not 0; No such item is null. */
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
