package com.wangzan101.ultronpro.task

import com.wangzan101.ultronpro.diag.UltronProLog
import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import com.wangzan101.ultronpro.settings.KeyCipher
import com.wangzan101.ultronpro.settings.KeystoreKeyCipher
import com.wangzan101.ultronpro.shell.IUltronProShell
import com.wangzan101.ultronpro.cap.phone.shell.AppAudioKey
import com.wangzan101.ultronpro.cap.phone.a11y.AppCopyReader
import com.wangzan101.ultronpro.cap.phone.shell.SharedShell
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap

/** A group of "original values" that lasts forever; the value is null, which was not originally available. [load] returns null when there is no record. */
interface MarkerStore {
    fun load(): Map<String, String?>?
    fun save(values: Map<String, String?>)
    fun clear()
}

/** Exists in SharedPreferences, synchronous submission: must be placed first before changing the system status. */
class PrefsMarker(private val prefs: SharedPreferences, private val name: String) : MarkerStore {
    override fun load(): Map<String, String?>? {
        val keys = prefs.getStringSet("$name.keys", null) ?: return null
        return keys.associateWith { prefs.getString("$name.v.$it", null) }
    }

    override fun save(values: Map<String, String?>) {
        val e = prefs.edit()
        clearInto(e)
        e.putStringSet("$name.keys", values.keys.toSet())
        values.forEach { (k, v) -> e.putString("$name.v.$k", v) }
        e.commit()
    }

    override fun clear() {
        prefs.edit().also { clearInto(it) }.commit()
    }

    private fun clearInto(e: SharedPreferences.Editor) {
        prefs.all.keys.filter { it.startsWith("$name.") }.forEach { e.remove(it) }
    }
}

/** Shell capabilities required for muting. The parameter is the mute key (see [AppAudioKey]): the original copy is the package name, and the other copy in the user contains the user number. */
interface AudioPort {
    /** Current PLAY_AUDIO mode; returns null if not read. */
    fun mode(packageName: String): String?
    fun mute(packageName: String): Boolean
    fun setMode(packageName: String, mode: String): Boolean
    /** The second way when PLAY_AUDIO cannot be stopped: apply a mute curve to the player that is playing at the moment; remove it when restoring mode. Returns false if it cannot be set. */
    fun silence(packageName: String): Boolean = false
}

class ShellAudio(private val shell: IUltronProShell) : AudioPort {
    override fun mode(packageName: String): String? = runCatching {
        val (pkg, user) = AppAudioKey.parse(packageName) ?: return null
        if (user == null) shell.getAudioMode(pkg) else shell.getAudioModeInUser(pkg, user)
    }.getOrNull()

    override fun mute(packageName: String): Boolean = runCatching {
        val (pkg, user) = AppAudioKey.parse(packageName) ?: return false
        if (user == null) shell.setAudioMuted(pkg, true) else shell.setAudioMutedInUser(pkg, user, true)
    }.getOrDefault(false)

    override fun setMode(packageName: String, mode: String): Boolean = runCatching {
        // Unformatted keys are treated as recovered: they cannot be recovered even if they are left.
        val (pkg, user) = AppAudioKey.parse(packageName) ?: return true
        if (user == null) shell.setAudioMode(pkg, mode) else shell.setAudioModeInUser(pkg, user, mode)
    }.getOrDefault(false)

    override fun silence(packageName: String): Boolean = runCatching {
        val (pkg, user) = AppAudioKey.parse(packageName) ?: return false
        shell.silencePlayers(pkg, user ?: AppCopyReader.myUser)
    }.getOrDefault(false)
}

/**
 * Turn off the sound of the target app during the task. Write the original mode into the persistent record before muting: the shell service ends together with the ULTRON-PRO process.
 * The original value in its memory will be lost, and only this record can be restored at the next startup.
 *
 * When several tasks mute the same App (same key) one after another, they share the same original value: subsequent tasks do not read the current mode (it is already the mute value written by ULTRON-PRO at that time).
 * Instead, it copies the original value in the existing record ([priorElsewhere]); at the end, when other running tasks are still waiting for it ([heldElsewhere]), it only deletes its own record and does not write it back.
 * The last task to let go is written back to its original value. When the user wants it to sound (receive, visible on the home screen, restore explicitly), use [restore] force, and still write it back.
 */
class AudioMute(
    private val port: AudioPort,
    private val store: MarkerStore,
    /** The original value of this key in the records of other tasks (running or not restored); if not, it is null. */
    private val priorElsewhere: (key: String) -> String? = { null },
    /** Other running tasks still use this key. */
    private val heldElsewhere: (key: String) -> Boolean = { false },
    /** Instances of each task share a lock, and read and write records are not interleaved. */
    private val lock: Any = Any(),
) {
    fun mute(packageName: String): Boolean = synchronized(lock) {
        val saved = store.load().orEmpty()
        if (packageName !in saved) {
            val prior = priorElsewhere(packageName) ?: port.mode(packageName) ?: return false
            store.save(saved + (packageName to prior))
        }
        port.mute(packageName)
    }

    /** The second path when it is silent but still making sound (see [AudioPort.silence]); undoing is done by the shell together with [restore]. */
    fun silence(packageName: String): Boolean = port.silence(packageName)

    /**
     * Only restore one App; if it cannot be restored, it will be left in the record. Those that have not been muted are considered restored.
     * Without [force], if other running tasks are still running, it will only delete its own records; with [force] (the user wants it to make a sound), it will still write back the original value.
     */
    fun restore(packageName: String, force: Boolean = false): Boolean = synchronized(lock) {
        val saved = store.load().orEmpty()
        if (packageName !in saved) return true
        if ((force || !heldElsewhere(packageName)) && !port.setMode(packageName, saved[packageName] ?: "default")) return false
        val left = saved - packageName
        if (left.isEmpty()) store.clear() else store.save(left)
        true
    }

    /** Restore all apps in the record (other running tasks are still running and only delete the record); those that cannot be restored will be left in the record and try again next time. */
    fun restoreAll(setMode: (String, String) -> Boolean = port::setMode): Boolean = synchronized(lock) {
        val saved = store.load() ?: return true
        val left = saved.filterNot { (pkg, mode) -> heldElsewhere(pkg) || setMode(pkg, mode ?: "default") }
        if (left.isEmpty()) store.clear() else store.save(left)
        left.isEmpty()
    }
}

/**
 * ULTRON-PRO encrypted bottoming of the original clipboard text (and text that ULTRON-PRO places) during the clipboard paste: When the shell process was killed along with ULTRON-PRO, the user was able to use the old clipboard text to create a new version of the text
 * The original clipboard in its memory is gone, and this is the only way to get the user's contents back on the next start. Use the [cipher] encryption to save a text and delete it.
 */
class ClipBackup(private val read: () -> String?, private val write: (String?) -> Unit, private val cipher: KeyCipher) {
    fun save(original: String, ours: String) {
        val plain = buildJsonObject { put("original", original); put("ours", ours) }.toString().toByteArray()
        write(Base64.getEncoder().encodeToString(cipher.encrypt(plain)))
    }

    /** (original text, text put in by ULTRON-PRO); null when there is no bottom left or it cannot be solved (the key has been changed). */
    fun load(): Pair<String, String>? = runCatching {
        val data = read() ?: return null
        val o = Json.parseToJsonElement(String(cipher.decrypt(Base64.getDecoder().decode(data)))).jsonObject
        o.getValue("original").jsonPrimitive.content to o.getValue("ours").jsonPrimitive.content
    }.getOrNull()

    fun clear() = write(null)
}

/**
 * System changes left after ULTRON-PRO exits abnormally (App mute, clipboard temporarily replaced during pasting, system animation turned off) will be restored the next time it is started.
 * Silently record one copy of each task (press [TaskRun.key]). When several tasks are run at the same time, each package will be recorded.
 * Changes during the task are completed by the task itself, and restoration only processes those that no one has completed: the records of tasks that are still running ([live]) are not moved.
 * The clipboard is not restored while a task is running (it may be pasting via the clipboard at that time).
 * Create a copy from the App and give it through [Owner] ([live] should be shared between tasks); when waiting for the assistant, use the [sharedShell] shared in the process.
 */
class TaskRecovery(context: Context, private val sharedShell: SharedShell) {
    private val app = context.applicationContext
    private val clipCipher by lazy { KeystoreKeyCipher(CLIP_KEY_ALIAS) }

    /** The restoration is shared with the registration when the task is started to ensure that the two are not overlapping. */
    val lock = Mutex()

    /** Tasks that are still running; after the process is killed, it will be empty, and all records will be restored. */
    private val live = ConcurrentHashMap.newKeySet<String>()

    /** The lock shared by [AudioMute] of each task: when the same App is muted one after another, the original value and release order are calculated based on all records. */
    private val audioLock = Any()

    fun audioMute(shell: IUltronProShell, runKey: String): AudioMute {
        val own = "${MUTED}_$runKey"
        fun records(names: Collection<String>) = names.filter { it != own }.mapNotNull { PrefsMarker(prefs(), it).load() }
        return AudioMute(
            ShellAudio(shell), marker(runKey),
            priorElsewhere = { key -> records(markerNames()).firstOrNull { key in it }?.let { it[key] ?: "default" } },
            heldElsewhere = { key -> records(liveNames()).any { key in it } },
            lock = audioLock,
        )
    }

    private fun marker(runKey: String) = PrefsMarker(prefs(), "${MUTED}_$runKey")

    /** Names of all existing silent records (including the old version). */
    private fun markerNames(): List<String> =
        prefs().all.keys.filter { it.startsWith(MUTED) && it.endsWith(".keys") }.map { it.removeSuffix(".keys") }

    private fun liveNames() = live.mapTo(HashSet()) { "${MUTED}_$it" }

    fun pending(): Boolean =
        markerNames().any { it !in liveNames() } ||
            (live.isEmpty() && (prefs().getBoolean(CLIP_HELD, false) || animations(null).holding))

    /** System animation switch; [shell] is only used when this process does not have WRITE_SECURE_SETTINGS. */
    private fun animations(shell: IUltronProShell?) = AnimationHold(GlobalSettings(app) { shell }, PrefsMarker(prefs(), ANIMATIONS))

    /** Task ending (after [endRun]): Restore the system animation if no other tasks are running; leave those that cannot be restored to the next recovery. */
    suspend fun releaseAnimations(shell: IUltronProShell?) = lock.withLock {
        if (live.isEmpty()) withContext(Dispatchers.IO) {
            if (runCatching { animations(shell).restore() }.getOrDefault(false) != true) UltronProLog.w(TAG, "animations not restored yet")
        }
    }

    /** Task start: first restore the legacy that no one has finished, and then register it as running. */
    suspend fun beginRun(shell: IUltronProShell, runKey: String) = lock.withLock {
        withContext(Dispatchers.IO) { recoverWith(shell) }
        live += runKey
    }

    /** Called after the task is completed (your own mute has been restored); if it is not restored, it will be left in the record and will be restored next time. */
    fun endRun(runKey: String) {
        live -= runKey
    }

    /** The clipboard is for ULTRON-PRO during pasting; the process ends during this period and next time you start to get shell to return the user 's clipboard. */
    fun markClipHeld(held: Boolean) {
        prefs().edit().putBoolean(CLIP_HELD, held).apply { if (!held) remove(CLIP_BACKUP) }.commit()
    }

    private fun clipBackup() = ClipBackup(
        { prefs().getString(CLIP_BACKUP, null) },
        { v -> prefs().edit().apply { if (v == null) remove(CLIP_BACKUP) else putString(CLIP_BACKUP, v) }.commit() },
        clipCipher,
    )

    /** The bottom will be retained after the clipboard is successfully changed; it will not be retained after the encryption fails (just without the restoration after the process is killed). */
    fun saveClip(original: String, ours: String) {
        runCatching { clipBackup().save(original, ours) }.onFailure { UltronProLog.w(TAG, "clipboard backup not saved", it) }
    }

    /** Called when [lock] is already held. */
    fun recoverWith(shell: IUltronProShell) {
        val records = markerNames().associateWith { PrefsMarker(prefs(), it) }
        val restored = synchronized(audioLock) { restoreRuns(records, ShellAudio(shell), liveNames()) }
        if (!restored) UltronProLog.w(TAG, "muted apps not restored yet")
        if (live.isNotEmpty()) return
        if (!runCatching { animations(shell).restore() }.getOrDefault(false)) UltronProLog.w(TAG, "animations not restored yet")
        // Restore the original clipboard it remembers while the shell process is still there (it will not move when the clipboard has been replaced by the user);
        // If the shell has been killed, press Encrypt and leave the bottom to restore. Both steps are only changed when the clipboard is still ULTRON-PRO.
        val inShell = runCatching { shell.restoreClip() }.getOrDefault(false)
        val fromBackup = restoreClip(clipBackup()) { o, u -> shell.restoreClipText(o, u) }
        if (inShell && fromBackup) markClipHeld(false)
    }

    /**
     * Called at startup: If there are any remaining changes, wait until the built-in assistant is connected to restore them; if not, leave them until next time (the system animation process can be written without waiting for the assistant).
     * Do not occupy the lock when waiting for the assistant, so that new tasks will not have to wait; after getting the lock, confirm again whether there is anything left.
     */
    suspend fun recover() {
        if (!pending()) return
        // The system animation is not supported: there is a WRITE_SECURE_SETTINGS in this process, but it is returned first
        lock.withLock {
            if (live.isEmpty()) withContext(Dispatchers.IO) { runCatching { animations(null).restore() } }
        }
        if (!pending()) return
        val connection = sharedShell.acquire()
        try {
            val shell = withTimeoutOrNull(SHELL_WAIT_MS) { connection.shell.filterNotNull().first() } ?: return
            lock.withLock { if (pending()) recoverWith(shell) }
        } finally {
            sharedShell.release()
        }
    }

    private fun prefs() = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** Gives the Application in the process. */
    interface Owner {
        val taskRecovery: TaskRecovery
    }

    companion object {
        private const val TAG = "UltronProTask"
        private const val PREFS = "task_recovery"
        private const val SHELL_WAIT_MS = 60_000L
        private const val CLIP_HELD = "clip_held"
        private const val CLIP_BACKUP = "clip_backup"
        private const val CLIP_KEY_ALIAS = "ultronpro-clip-backup"
        /** The original value recorded before turning off animation in the old version (see [AnimationHold]) will be cleared after restoration. */
        private const val ANIMATIONS = "animations"
        /** The silent record name for each task is muted_<Tasks key>;There's only one of the old editions.,Name muted,It's all right. */
        private const val MUTED = "muted"

        /**
         * ULTRON-PRO was used to close the system animation for work, with long zooms (not set to 1); and when it was not closed, it was null.
         * ULTRON-PRO's own interface uses it to decide whether to move or not to follow the ULTRON-PRO temporary 0 set-up.
         */
        fun userAnimatorScale(context: Context): Float? {
            val saved = PrefsMarker(context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE), ANIMATIONS).load() ?: return null
            val key = android.provider.Settings.Global.ANIMATOR_DURATION_SCALE
            // When this item is restored (other items not returned), press current system values
            if (key !in saved) return null
            return saved[key]?.toFloatOrNull() ?: 1f
        }

        fun of(context: Context): TaskRecovery = (context.applicationContext as? Owner)?.taskRecovery
            ?: error("the Application (${context.applicationContext.javaClass.name}) must implement TaskRecovery.Owner to give the task recovery")

        /**
         * Restore all mutes in [records] (record name → record) that do not belong to [live]; return true when restored.
         * If the task is still running, the key will only delete the remaining records and not write them back: that task remembers the same original value and will write it when it is finished.
         */
        fun restoreRuns(records: Map<String, MarkerStore>, port: AudioPort, live: Set<String>): Boolean {
            val held = records.filterKeys { it in live }.values.flatMapTo(HashSet()) { it.load()?.keys.orEmpty() }
            // The original value of the same package and user is only tried once. If a different original value is encountered, it is restored in the order in which it was recorded.
            val attempts = HashMap<String, Pair<String, Boolean>>()
            return records.filterKeys { it !in live }.values.map { store ->
                AudioMute(port, store, heldElsewhere = { it in held }).restoreAll { pkg, mode ->
                    val previous = attempts[pkg]
                    if (previous?.first == mode) previous.second
                    else port.setMode(pkg, mode).also { attempts[pkg] = mode to it }
                }
            }.all { it }
        }

        /** The user ' s original clipboard is returned by the bottom line; it is deleted only when it has been restored, the user has copied other than the bottom, or it has not been left, and the last one is left for the next time. */
        fun restoreClip(backup: ClipBackup, restore: (original: String, ours: String) -> Boolean): Boolean {
            val (original, ours) = backup.load() ?: return true.also { backup.clear() }
            return runCatching { restore(original, ours) }
                .onSuccess { finished -> if (finished) backup.clear() }
                .getOrDefault(false)
        }
    }
}
