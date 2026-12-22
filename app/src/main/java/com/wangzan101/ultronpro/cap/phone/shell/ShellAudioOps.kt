package com.wangzan101.ultronpro.cap.phone.shell

import android.os.Binder
import com.wangzan101.ultronpro.cap.phone.shell.ShellService.Companion.MODE_RE
import com.wangzan101.ultronpro.cap.phone.shell.ShellService.Companion.parsePlayAudioMode

// Assistant services: silent, audio mode and telephone audio identity
internal fun ShellService.audioMuted(packageName: String, user: Int?, muted: Boolean): Boolean = synchronized(this.muted) {
    val key = AppAudioKey.of(packageName, user)
    if (muted) {
        if (!this.muted.contains(key)) {
            val (code, out) = appops("get", packageName, user)
            if (code != 0) return false
            this.muted.put(key, parsePlayAudioMode(out))
        }
        appops("set", packageName, user, AudioMuteLedger.MUTED_MODE).first == 0
    } else {
        val ok = restoreAudioMode(packageName, user, AudioMuteLedger.restoreMode(this.muted[key]))
        if (ok) this.muted.remove(key)
        ok
    }
}

/** Press the recorded key to write back an item; if the key is not in the format, it will be treated as processed, so as not to keep it forever. */
internal fun ShellService.writeRecorded(key: String, mode: String): Boolean {
    val (pkg, user) = AppAudioKey.parse(key) ?: return true
    return restoreAudioMode(pkg, user, mode)
}

internal fun ShellService.restoreAudioMode(packageName: String, user: Int?, mode: String): Boolean {
    val ok = appops("set", packageName, user, mode).first == 0 || run {
        // Some systems prohibit shell writing AppOps. Readback confirmations to clear the record when the silent sound is not effective.
        val (code, output) = appops("get", packageName, user)
        code == 0 && AudioMuteLedger.readMode(output) == mode
    }
    // The sound is back: PLAY_AUDIO, the silent curve on the timeline is removed
    if (ok) unsilence(packageName, user)
    return ok
}

/** [user] If empty, it is the user where ULTRON-PRO is located. */
internal fun ShellService.appops(verb: String, packageName: String, user: Int?, mode: String? = null): Pair<Int, String> {
    val u = (user ?: myUser).toString()
    return if (mode == null) sh("appops", verb, "--user", u, packageName, "PLAY_AUDIO")
    else sh("appops", verb, "--user", u, packageName, "PLAY_AUDIO", mode)
}

/** Other user numbers are given as they are; when it is the user where ULTRON-PRO is located, it is null (processed as originally); when it is illegal, it is also null, and the caller rejects it accordingly. */
internal fun ShellService.otherUser(userId: Int): Int? = userId.takeIf { it >= 0 && it != myUser }

internal fun ShellService.audioMode(packageName: String, user: Int?): String? {
    val (code, out) = appops("get", packageName, user)
    return if (code == 0) parsePlayAudioMode(out) else null
}

internal fun ShellService.audioMode(packageName: String, user: Int?, mode: String): Boolean {
    if (!MODE_RE.matches(mode)) return false
    val ok = restoreAudioMode(packageName, user, AudioMuteLedger.restoreMode(mode))
    if (ok) synchronized(muted) { muted.remove(AppAudioKey.of(packageName, user)) }
    return ok
}

internal inline fun <T> ShellService.asCallAudioShell(block: () -> T): T {
    val identity = Binder.clearCallingIdentity()
    return try { block() } finally { Binder.restoreCallingIdentity(identity) }
}
