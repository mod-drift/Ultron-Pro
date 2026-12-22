package com.wangzan101.ultronpro.task

import com.wangzan101.ultronpro.cap.phone.shell.AppAudioKey
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * During the task, you will be silent on App on the ULTRON-PRO screen. PLAY_AUDIO is set by [AppAudioKey], which is supposed to be separate from another (diverse, job information).
 *
 * - [beforeOpen]: When ULTRON-PRO wants to start an App, it will wait for a while before launching the app. There will be no sound for the first few seconds. If this step fails, it will not report until it is actually opened and try again.
 * - [opened]: A App appears on the ULTRON-PRO screen (targets to start, or light from another App, top of the top): without quiet, without "may sound"
 * - [notOpened]: The startup is refused (not installed, the user is using it...). The one that has been silenced in advance but not opened will be restored immediately to prevent it from being silent during the task.
 * - [release]: Return the sound of this App when the user takes over; then [opened] will silence it again.
 * - [unmute]: The user explicitly restores the sound; it will no longer automatically mute it after this task, and the sound will remain even if it is handed over.
 * - [muteAgain]: The user explicitly mutes again (the reverse of [unmute]); without automatic mute judgment, the home screen can be seen and muted.
 * - [releaseShownOnMain]: The quiet App ran to the user screen and saw it (user opens, moves, signs open): return the sound, and then it is a good idea to be able to get it back
 * Whether the task is working, paused, or waiting for the user at the moment; it [opened] will still be open when it comes back to the ULTRON-PRO screen.
 * - [check]: Check the system report "it's making a sound" every few seconds. The silent one is making a sound twice in a row, and the phone's PLAY_AUDIO didn't stop it:
 *   The second path (silent curve for its player) is to be recorded as "possible sound"; other Apps are still quiet on the ULTRON-PRO screen.
 * The sound button in the small window looks at [silenced] (really silent), not just whether the silent command is successful or not. If the system does not report the reason for muting (before Android 14), it will not be checked and the result of the command will be used.
 *
 * Not to touch: ULTRON-PRO itself; system packages without desktop entrance (system interface, selection boxes, permission boxes, etc., will cause system sounds when silent);
 * The user can see it on the main screen at this time (silent by package, silent by hand).
 * Restore all together by [AudioMute.restoreAll] at the end, including those that were silently added in the middle of the task.
 */
class AppMuter(
    private val audio: AudioMute,
    /** The first two of the "no touch" articles in the class description can be found in the bag. */
    private val mutable: (packageName: String) -> Boolean,
    /** This bag is on the main screen right now. */
    private val onMainScreen: (packageName: String, user: Int?) -> Boolean,
    /** The mission is supposed to be quiet but not quiet: it is a reminder that the App may make a sound. */
    private val failed: (packageName: String) -> Unit,
    /** [keys] and the key that is actually making sound in the App on the screen [displayId] at the moment; it is null when it cannot be distinguished (the system does not report the reason for muting or cannot read it). */
    private val audible: (displayId: Int, keys: Set<String>) -> Set<String>? = { _, _ -> null },
) {
    /** Keys that have been silenced (not yet restored) in this task. */
    private val muted = HashSet<String>()

    /** Quit before starting, but don’t see the key that comes out yet: restore accordingly when startup is refused. */
    private val early = HashSet<String>()

    /** The key whose sound has been explicitly restored by the user; it will no longer be automatically silenced in this task. */
    private val unmuted = HashSet<String>()

    /** The user explicitly mutes the key ([muteAgain]): the home screen is visible and will not be restored. */
    private val forced = HashSet<String>()

    /** The key that was sounded during the last [check]. */
    private var heardBefore: Set<String> = emptySet()

    /** The key that is silent but makes a sound when [check] is pressed twice: PLAY_AUDIO does not block it. */
    private val loud = HashSet<String>()

    /** The keys that have gone through the second path (setting a mute curve to the player); when the sound is returned, the casing will be removed, so forget it here. */
    private val shaped = HashSet<String>()

    /** The key "possibly sound" was sent after checking, and not every check was sent. */
    private val warned = HashSet<String>()

    private val _silenced = MutableStateFlow<Set<String>>(emptySet())

    /** The key that is really quiet at this moment: It is quiet, and it has been checked that it is not making any sound. The sound button of the small window is displayed by pressing it. */
    val silenced: StateFlow<Set<String>> = _silenced.asStateFlow()

    /** The key that the user has explicitly restored the sound and has not yet silenced (it will no longer be automatically silenced in this task). */
    private val _userUnmuted = MutableStateFlow<Set<String>>(emptySet())
    val userUnmuted: StateFlow<Set<String>> = _userUnmuted.asStateFlow()

    @Synchronized
    fun beforeOpen(packageName: String, user: Int?) {
        val key = AppAudioKey.of(packageName, user)
        if (key in muted || key in unmuted || !wanted(packageName) || onMainScreen(packageName, user)) return
        if (audio.mute(key)) {
            muted += key
            early += key
            publish()
        }
    }

    @Synchronized
    fun opened(packageName: String, user: Int?) {
        val key = AppAudioKey.of(packageName, user)
        early -= key
        if (key in muted || key in unmuted || !wanted(packageName)) return
        // Users are using it on the main screen: Not quiet, it could actually sound
        if (onMainScreen(packageName, user) || !audio.mute(key)) {
            failed(packageName)
            return
        }
        muted += key
        publish()
    }

    @Synchronized
    fun notOpened(packageName: String, user: Int?) {
        val key = AppAudioKey.of(packageName, user)
        if (!early.remove(key)) return
        if (audio.restore(key)) forget(key)
    }

    /** Restore the sound of an App (user takes over); return false if it cannot be restored, leave it in the record and try again at the end. */
    @Synchronized
    fun release(packageName: String, user: Int?): Boolean {
        val key = AppAudioKey.of(packageName, user)
        early -= key
        if (!audio.restore(key, force = true)) return false
        forget(key)
        forced -= key
        return true
    }

    /** In the app that has been muted, the sound can be seen on the home screen at the moment (except for the user who explicitly mutes it), return the sound; if it cannot be restored, keep it and try again next time. */
    @Synchronized
    fun releaseShownOnMain() {
        (muted - forced).forEach { key ->
            val (pkg, user) = AppAudioKey.parse(key) ?: return@forEach
            if (onMainScreen(pkg, user) && audio.restore(key, force = true)) {
                forget(key)
                early -= key
            }
        }
    }

    /**
     * User explicitly restored sound. After success, this task will no longer automatically silence it; upon failure, the silence and persistence records will be retained.
     * You can retry by clicking repeatedly, and restoreAll at the end of the task can still be restored.
     */
    @Synchronized
    fun unmute(packageName: String, user: Int?): Boolean {
        val key = AppAudioKey.of(packageName, user)
        if (!audio.restore(key, force = true)) return false
        early -= key
        forget(key)
        forced -= key
        unmuted += key
        _userUnmuted.value = unmuted.toSet()
        return true
    }

    /**
     * User clears and then goes up (reverse operation of small window). Judgment of not automatically muting: explicit intention takes precedence, and what is visible on the home screen is also muted.
     * After success, it will return to automatic management, consistent with the silent ledger, and the ending will be restored as usual; if it fails, the recovery status will be retained and you can try again.
     */
    @Synchronized
    fun muteAgain(packageName: String, user: Int?): Boolean {
        val key = AppAudioKey.of(packageName, user)
        if (!audio.mute(key)) return false
        early -= key
        unmuted -= key
        muted += key
        forced += key
        // User wants it quiet: first, it's shown on silent, then the check can hear it and then it's changed
        loud -= key
        _userUnmuted.value = unmuted.toSet()
        publish()
        return true
    }

    /**
     * Check once (every few seconds while the task is in progress; see the class description for rules). System readings are taken outside the lock to avoid blocking other silent operations while waiting for the case.
     * It only counts if you make a sound twice in a row: when it is just muted and when it starts playing, the system may not have time to remember the reason for muting.
     */
    fun check(displayId: Int) {
        val keys = synchronized(this) { muted.toSet() }
        val heard = audible(displayId, keys) ?: return
        // Another App on the ULTRON-PRO screen that is making noise but has not yet silenced it (the one that is not at the front on the same screen): It remains silent the first time it is heard.
        val newcomers = synchronized(this) { heard - muted - heardBefore }
        newcomers.forEach { key -> AppAudioKey.parse(key)?.let { (pkg, user) -> opened(pkg, user) } }
        synchronized(this) {
            val confirmed = HashSet<String>()
            for (key in heard) {
                if (key !in muted) continue
                val pkg = AppAudioKey.parse(key)?.first ?: continue
                val twice = key in heardBefore
                if (twice) confirmed += key
                when {
                    // The silent curve has been applied: the newly emerging player is also placed; the transposition is connected to the sound, which means that neither road has been stopped
                    key in shaped -> {
                        audio.silence(key)
                        if (twice) warn(key, pkg)
                    }
                    // PLAY_AUDIO is not blocked: take the second path and check again next time; if you can’t get it right, just tell the truth.
                    twice -> {
                        shaped += key
                        if (!audio.silence(key)) warn(key, pkg)
                    }
                }
            }
            loud.clear()
            loud += confirmed
            heardBefore = heard
            publish()
        }
    }

    private fun warn(key: String, packageName: String) {
        if (warned.add(key)) failed(packageName)
    }

    /** The sound is returned: it is no longer counted as silent, and the result of the check is forgotten (the silent curve has been removed when the shell is restored). */
    private fun forget(key: String) {
        muted -= key
        loud -= key
        shaped -= key
        publish()
    }

    private fun publish() {
        _silenced.value = muted - loud
    }

    private fun wanted(packageName: String) = mutable(packageName)
}
