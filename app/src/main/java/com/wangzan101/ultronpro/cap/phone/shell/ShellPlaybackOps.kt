package com.wangzan101.ultronpro.cap.phone.shell

import com.wangzan101.ultronpro.diag.UltronProLog
import android.media.AudioManager
import android.media.AudioPlaybackConfiguration
import android.media.VolumeShaper
import com.wangzan101.ultronpro.cap.phone.shell.ShellService.Companion.PER_USER_RANGE
import com.wangzan101.ultronpro.cap.phone.shell.ShellService.Companion.TAG
import com.wangzan101.ultronpro.cap.phone.shell.ShellService.Companion.TASK_INFO

// Assistant services: Checking if the silent App is really quiet; PLAY_AUDIO sets its player silent curves when it can't stop

private val CONFIG = AudioPlaybackConfiguration::class.java

/**
 * The player at the moment (including reasons for muting, see [AudiblePlayback]). Ask the audio service first (with MODIFY_AUDIO_ROUTING) and then give the uid and mute reason.
 * getMutedBy (only available since Android 14); read `dumpsys audio` instead when uid is muted. None can be read as null.
 */
internal fun ShellService.players(): List<AudiblePlayback.Player>? {
    val viaApi = runCatching {
        val mutedOf = runCatching { CONFIG.getMethod("getMutedBy") }.getOrNull()
        activeConfigs().map { c ->
            AudiblePlayback.Player(c.piid(), clientUid(c), playerState(c) == AppsAfterTask.PLAYER_STATE_STARTED, mutedOf?.invoke(c) as Int?)
        }
    }.onFailure { UltronProLog.w(TAG, "playback configurations unavailable", it) }.getOrNull()
    if (viaApi != null && viaApi.none { it.uid < 0 }) return viaApi
    return sh("dumpsys", "audio").takeIf { it.first == 0 }?.second?.let(AudiblePlayback::parseDumpsys)
}

/** [ShellService.audibleApps]: The key that really speaks in App on the TVK3KT screens of [keys] and ULTRON-PRO. */
internal fun ShellService.audibleKeysOn(displayId: Int, keys: Array<String>?): Array<String>? {
    val uids = AudiblePlayback.audibleUids(players() ?: return null) ?: return null
    val candidates = LinkedHashMap<String, Pair<String, Int>>()
    keys.orEmpty().forEach { k -> AppAudioKey.parse(k)?.let { (pkg, user) -> candidates[k] = pkg to (user ?: myUser) } }
    if (displayId >= 0 && ownDisplay(displayId)) {
        for (t in tasksOn(displayId)) {
            val user = runCatching { TASK_INFO.getField("userId").getInt(t) }.getOrDefault(myUser)
            packagesOf(t).filter { it !in ownPackages }.forEach { pkg -> candidates[AppsAfterTask.keyOf(pkg, user, myUser)] = pkg to user }
        }
    }
    return AudiblePlayback.audibleKeys(uids, candidates) { packagesForUid(it) }.toTypedArray()
}

/**
 * Implementation of [ShellService.silencePlayers]: The player currently playing in this App ([user] is empty, it is the original one), each set has a volume that is always 0
 * VolumeShaper (the system also uses this method to lower the sound of other apps. It has nothing to do with PLAY_AUDIO. The volume adjusted by the app itself does not change). Write down the ones that have been used, [unsilence] and remove them.
 */
internal fun ShellService.silenceApp(packageName: String, user: Int?): Boolean {
    val u = user ?: myUser
    val key = AppAudioKey.of(packageName, user)
    var done = 0
    for (c in activeConfigs()) {
        val uid = clientUid(c)
        if (uid < 0 || uid / PER_USER_RANGE != u || playerState(c) != AppsAfterTask.PLAYER_STATE_STARTED) continue
        if (packageName !in packagesForUid(uid)) continue
        if (applyShaper(c, 0f)) {
            synchronized(silencedPlayers) { silencedPlayers.getOrPut(key) { HashSet() } += c.piid() }
            done++
        }
    }
    return done > 0
}

/** Remove the mute curve set for this App (replace it with the same one with a constant volume of 1, which means there is none); it will not work if it is not set. */
internal fun ShellService.unsilence(packageName: String, user: Int?) {
    val piids = synchronized(silencedPlayers) { silencedPlayers.remove(AppAudioKey.of(packageName, user)) } ?: return
    runCatching { activeConfigs().filter { it.piid() in piids }.forEach { applyShaper(it, 1f) } }
        .onFailure { UltronProLog.w(TAG, "cannot lift player silencing", it) }
}

private fun ShellService.activeConfigs(): List<AudioPlaybackConfiguration> =
    context.getSystemService(AudioManager::class.java).activePlaybackConfigurations

private fun ShellService.packagesForUid(uid: Int): Set<String> =
    runCatching { context.packageManager.getPackagesForUid(uid)?.toSet() }.getOrNull().orEmpty()

private fun clientUid(c: AudioPlaybackConfiguration): Int = CONFIG.getMethod("getClientUid").invoke(c) as Int
private fun playerState(c: AudioPlaybackConfiguration): Int = CONFIG.getMethod("getPlayerState").invoke(c) as Int
private fun AudioPlaybackConfiguration.piid(): Int = CONFIG.getMethod("getPlayerInterfaceId").invoke(this) as Int

/**
 * Use PlayerProxy to set a VolumeShaper with a constant volume of [volume] to the player, and the number is fixed to [SHAPER_ID] (the one that is not occupied in the system reserved segment),
 * Replace the previous one when applying the same number again. Returns false when the interface cannot be obtained and the player has been released.
 */
private fun applyShaper(c: AudioPlaybackConfiguration, volume: Float): Boolean = runCatching {
    val proxy = CONFIG.getMethod("getPlayerProxy").invoke(c) ?: return false
    val builder = VolumeShaper.Configuration.Builder()
        .setCurve(floatArrayOf(0f, 1f), floatArrayOf(volume, volume))
        .setInterpolatorType(VolumeShaper.Configuration.INTERPOLATOR_TYPE_LINEAR)
        .setDuration(SHAPER_MS)
    VolumeShaper.Configuration.Builder::class.java.getMethod("setId", Int::class.javaPrimitiveType).invoke(builder, SHAPER_ID)
    proxy.javaClass.getMethod("applyVolumeShaper", VolumeShaper.Configuration::class.java, VolumeShaper.Operation::class.java)
        .invoke(proxy, builder.build(), VolumeShaper.Operation.PLAY)
    true
}.onFailure { UltronProLog.w(TAG, "cannot apply volume shaper", it) }.getOrDefault(false)

/** The system VolumeShaper number is 0..15 (1 suppresses other apps, 2 fades out, 3, and 4 are also useful); pick the one that is not used. */
private const val SHAPER_ID = 13
private const val SHAPER_MS = 50L
