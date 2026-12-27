package com.wangzan101.ultronpro.task

import com.wangzan101.ultronpro.cap.phone.shell.AppAudioKey
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Silence apps on the ULTRON-PRO screen during missions. PLAY_AUDIO Press "Package + User" settings ([AppAudioKey]), and the original copy will be separated from the other copy (clone, work data).
 *
 * - [beforeOpen]: When ULTRON-PRO wants to launch an App, it must wait for a while before launching the app. There will be no sound for the first few seconds. If this step fails, the app will not be reported until it is actually launched and then try again.
 * - [opened]: An App pops up on the ULTRON-PRO screen (the target of startup, or clicked from another App, and another copy on top): If it is not silent, it will be silent. If it is not silent, it will be recorded as "may make noise".
 * - [notOpened]: The startup is refused (not installed, the user is using...), the one that was silenced in advance but not started will be restored immediately to prevent it from being silent during the task.
 * - [release]: Return the sound of this App when the user takes over; then [opened] will silence it again.
 * - [unmute]: The user explicitly restores the sound; it will no longer be automatically silenced after this task, and the sound will remain even if it is handed over.
 * - [muteAgain]: The user explicitly mutes (the reverse of [unmute]); the automatic mute judgment is not performed, and the home screen remains silent despite being visible.
 * - [releaseShownOnMain]: The muted App has moved to the user's home screen and is visible (the user opens it, moves it, clicks on the notification): return the sound,
 * Whether the task is working, paused, or waiting for the user at the moment; it will [opened] appear as usual when it returns to the ULTRON-PRO screen.
 * - [check]: Check the system report every few seconds for "Really making noise at the moment". The thing that kept making noise even though it was quiet was that the PLAY_AUDIO of this phone didn’t stop it:
 * Take the second path first (set a mute curve for its player), and record it as "possible sound" if it is still making sound; other apps on the ULTRON-PRO screen that are making sound but have not yet been muted will remain silent as usual.
 * The sound button in the small window looks like [silenced] (it’s really quiet), it doesn’t just look at whether the mute command is successful or not. If the system does not report the mute reason (before Android 14), it will not be checked and the command result will be used.
 *
 * Not to touch: ULTRON-PRO itself; system packages without desktop entrance (system interface, selection boxes, permission boxes, etc., which will cause system sounds when silent);
 * What the user can see on the home screen at the moment (the mute function is activated by pressing the package button, and there will be no sound when the user's hand is muted).
 * At the end, they are restored together by [AudioMute.restoreAll], including those that were silently added in the middle of the mission.
 */
class AppMuter(
    private val audio: AudioMute,
    /** Whether this package can be static (see the first two items of "Untouchable" in the class description). */
    private val mutable: (packageName: String) -> Boolean,
    /** This package ([user] copy, null is the original copy) is now visible on the home screen. */
    private val onMainScreen: (packageName: String, user: Int?) -> Boolean,
    /** It should be quiet but it is not: the task progress prompts "This app may make noise". */
    private val failed: (packageName: String) -> Unit,
    /** [keys] and the key that is actually making sound in the App on the screen [displayId] at the moment; it is null when it cannot be distinguished (the system does not report the reason for muting or cannot read it). */
    private val audible: (displayId: Int, keys: Set<String>) -> Set<String>? = { _, _ -> null },
) {
    /** The keys that have been silenced (not yet restored) in this mission. */
    private val muted = HashSet<String>()

    /** Quiet before starting, and you haven't seen the key that comes out yet: restore accordingly when the startup is refused. */
    private val early = HashSet<String>()

    /** The user explicitly restored the sound key; it is no longer automatically muted in this task. */
    private val unmuted = HashSet<String>()

    /** The user explicitly presses the key ([muteAgain]): the home screen is visible and will not be restored. */
    private val forced = HashSet<String>()

    /** The key that was sounded last time [check]. */
    private var heardBefore: Set<String> = emptySet()

    /** It's quiet, but the key that makes sound when [check] is pressed twice in a row: PLAY_AUDIO doesn't stop it. */
    private val loud = HashSet<String>()

    /** The keys that have gone through the second path (setting a mute curve to the player); when the sound is returned, the casing is removed together, so forget it here. */
    private val shaped = HashSet<String>()

    /** Keys that have been prompted with "may make a sound" after verification are not prompted every time they are verified. */
    private val warned = HashSet<String>()

    private val _silenced = MutableStateFlow<Set<String>>(emptySet())

    /** The key to being really quiet at this moment: Be quiet, and check that you are not making any sound. The sound button of the small window is displayed by pressing it. */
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
        // The user is using it on the home screen: it is not silent, to be honest it may make a sound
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

    /** Restore the sound of an App (user takes over); if it cannot be restored, return false, leave it in the record and try again at the end. */
    @Synchronized
    fun release(packageName: String, user: Int?): Boolean {
        val key = AppAudioKey.of(packageName, user)
        early -= key
        if (!audio.restore(key, force = true)) return false
        forget(key)
        forced -= key
        return true
    }

    /** For apps that have been silenced and are currently visible on the home screen (except those that have been explicitly silenced by the user), return the sounds; if they cannot be restored, keep them and try again next time. */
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
     * User explicitly restores sound. After success, this task will no longer automatically silence it; upon failure, the silence and persistence records will be retained.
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
     * The user clears and then goes up (the reverse operation of the small window). Judgment of not automatically muting: explicit intention takes precedence, and what is visible on the home screen is also muted.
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
        // The user wants it to be silent: press the button to display it first, and then change it back if the subsequent verification is still audible.
        loud -= key
        _userUnmuted.value = unmuted.toSet()
        publish()
        return true
    }

    /**
     * Check once (every few seconds while the task is in progress; see class description for rules). System readings are taken outside the lock to avoid blocking other silent operations while waiting for the case.
     * It only counts if you make a sound twice in a row: when it is just muted and when it starts playing, the system may not have time to remember the reason for muting.
     */
    fun check(displayId: Int) {
        val keys = synchronized(this) { muted.toSet() }
        val heard = audible(displayId, keys) ?: return
        // ULTRON-PRO Another app that is making noise on the screen and has not yet silenced it (the one that is not at the front on the same screen): It remains silent the first time it is heard.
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
                    // The mute curve has been applied: the newly emerged players have also been applied; after it has been applied, the sound is still being produced, even if the two paths are not blocked
                    key in shaped -> {
                        audio.silence(key)
                        if (twice) warn(key, pkg)
                    }
                    // PLAY_AUDIO Didn't stop: Take the second path and check again next time; if you can't get it right, just tell the truth.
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

    /** The sound returned: it was no longer counted as silent, and the result of the check was forgotten (the silent curve was removed when the shell was restored). */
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
