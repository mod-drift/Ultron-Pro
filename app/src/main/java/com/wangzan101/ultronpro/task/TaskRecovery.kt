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

/** A persistent set of "original values"; a value of null indicates that this item did not originally exist. [load] returns null when there is no record. */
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

/** Shell capabilities required for muting. The parameter is the mute key (see [AppAudioKey]): the original copy is the package name, and the copy in the other user contains the user number. */
interface AudioPort {
    /** Current PLAY_AUDIO mode; returns null if not read. */
    fun mode(packageName: String): String?
    fun mute(packageName: String): Boolean
    fun setMode(packageName: String, mode: String): Boolean
    /** The second way when PLAY_AUDIO cannot be stopped: apply a mute curve to the player it is playing at the moment; remove it when restoring mode. Returns false if it cannot be set. */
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
 * Turn off the target app's sound during the task. Write the original mode into the persistent record before muting: the shell service ends together with the ULTRON-PRO process.
 * The original value in its memory will be lost, and only this record can be restored at the next startup.
 *
 * When several tasks mute the same App (same key) one after another, they share the same original value: subsequent tasks do not read the current mode (it is already the mute value written by ULTRON-PRO at that time).
 * Instead, it copies the original value in the existing record ([priorElsewhere]); at the end, when other running tasks are still waiting for it ([heldElsewhere]), it only deletes its own record and does not write it back.
 * The last task to let go is written back to its original value. When the user wants it to sound (take over, be visible on the home screen, restore explicitly), use the force of [restore] and still write it back.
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

    /** The second path when silent but still making a sound (see [AudioPort.silence]); undoing is done by the shell along with [restore]. */
    fun silence(packageName: String): Boolean = port.silence(packageName)

    /**
     * Only restore one app; if it cannot be restored, it will be left in the record. Those that have not been muted are considered restored.
     * Without [force], it will only delete its own records when other running tasks are still running; with [force] (the user wants it to make a sound), it will still write back the original value.
     */
    fun restore(packageName: String, force: Boolean = false): Boolean = synchronized(lock) {
        val saved = store.load().orEmpty()
        if (packageName !in saved) return true
        if ((force || !heldElsewhere(packageName)) && !port.setMode(packageName, saved[packageName] ?: "default")) return false
        val left = saved - packageName
        if (left.isEmpty()) store.clear() else store.save(left)
        true
    }

    /** Restore all apps in the record (only delete the records if other running tasks are still running); leave those that cannot be restored in the records and try again next time. */
    fun restoreAll(setMode: (String, String) -> Boolean = port::setMode): Boolean = synchronized(lock) {
        val saved = store.load() ?: return true
        val left = saved.filterNot { (pkg, mode) -> heldElsewhere(pkg) || setMode(pkg, mode ?: "default") }
        if (left.isEmpty()) store.clear() else store.save(left)
        left.isEmpty()
    }
}

/**
 * ULTRON-PRO uses the encryption of the user's original clipboard text (and the text put by ULTRON-PRO) during clipboard pasting: when the shell process is killed along with ULTRON-PRO,
 * The original clipboard in its memory is gone, and the next time it is started, it can only rely on this to return the user's content. Use [cipher] to encrypt and save it as a piece of text, then delete it after restoring it.
 */
class ClipBackup(private val read: () -> String?, private val write: (String?) -> Unit, private val cipher: KeyCipher) {
    fun save(original: String, ours: String) {
        val plain = buildJsonObject { put("original", original); put("ours", ours) }.toString().toByteArray()
        write(Base64.getEncoder().encodeToString(cipher.encrypt(plain)))
    }

    /** (Original text, text put in by ULTRON-PRO); null when there is no bottom left or it cannot be unlocked (the key has been changed). */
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
 * The clipboard is not restored while a task is running (it may be pasting via the clipboard at the time).
 * Create a copy from the App and give it via [Owner] ([live] to be shared among tasks); when waiting for the assistant, use the one shared in the process [sharedShell].
 */
class TaskRecovery(context: Context, private val sharedShell: SharedShell) {
    private val app = context.applicationContext
    private val clipCipher by lazy { KeystoreKeyCipher(CLIP_KEY_ALIAS) }

    /** The restoration is shared with the registration when the task is started to ensure that the two do not overlap. */
    val lock = Mutex()

    /** Tasks that are still running; after the process is killed, it will be empty, and all records will be restored. */
    private val live = ConcurrentHashMap.newKeySet<String>()

    /** [AudioMute] Shared locks for each task: When the same App is shut down one after another, the original value and release order are calculated based on all records. */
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

    /** Task ending (after [endRun]): Restore the system animation if there are no other tasks running; leave those that cannot be restored to the next restoration. */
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

    /** Called after the task ends (your own mute has been restored); those that have not been restored are left in the record and will be restored next time. */
    fun endRun(runKey: String) {
        live -= runKey
    }

    /** During the pasting process, the clipboard belongs to ULTRON-PRO; the process ends during this period, and the next startup will allow the shell to return the user's original clipboard. */
    fun markClipHeld(held: Boolean) {
        prefs().edit().putBoolean(CLIP_HELD, held).apply { if (!held) remove(CLIP_BACKUP) }.commit()
    }

    private fun clipBackup() = ClipBackup(
        { prefs().getString(CLIP_BACKUP, null) },
        { v -> prefs().edit().apply { if (v == null) remove(CLIP_BACKUP) else putString(CLIP_BACKUP, v) }.commit() },
        clipCipher,
    )

    /** After successfully changing the clipboard, the bottom will be retained; if the encryption fails, it will not be retained (just without the restoration after the process is killed). */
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
        // The shell process will restore the original clipboard it remembers while the shell process is still there (it will not move when the clipboard has been replaced by the user);
        // If the shell has been killed, press Encrypt and leave the bottom to restore. In both steps, only change the clipboard when it is still ULTRON-PRO.
        val inShell = runCatching { shell.restoreClip() }.getOrDefault(false)
        val fromBackup = restoreClip(clipBackup()) { o, u -> shell.restoreClipText(o, u) }
        if (inShell && fromBackup) markClipHeld(false)
    }

    /**
     * Called at startup: If there are any remaining changes, wait until the built-in assistant is connected to restore them; if not, leave them until next time (the system animation process will not wait for the assistant when it can be written).
     * Do not occupy the lock while waiting for the assistant to avoid new tasks waiting; after obtaining the lock, confirm again whether there is anything left.
     */
    suspend fun recover() {
        if (!pending()) return
        // System animation does not rely on the assistant: If this process has WRITE_SECURE_SETTINGS, restore it first (the assistant is often not available after the phone is restarted)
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

    /** Give the application in the process. */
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
        /** The original value recorded before turning off the animation in the old version (see [AnimationHold]) will be cleared after restoration. */
        private const val ANIMATIONS = "animations"
        /** The mute record name of each task is muted_<task key>; the old version only has one copy, named muted, and it can still be restored. */
        private const val MUTED = "muted"

        /**
         * ULTRON-PRO When the system animation is turned off for work, the user's original animation duration is scaled (if not set to 1); when it is not turned off, it is null.
         * ULTRON-PRO's own interface decides whether to animate or not based on it, and does not follow ULTRON-PRO's temporary setting of 0.
         */
        fun userAnimatorScale(context: Context): Float? {
            val saved = PrefsMarker(context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE), ANIMATIONS).load() ?: return null
            val key = android.provider.Settings.Global.ANIMATOR_DURATION_SCALE
            // When this item has been restored (only other items have not been restored), press the current system value
            if (key !in saved) return null
            return saved[key]?.toFloatOrNull() ?: 1f
        }

        fun of(context: Context): TaskRecovery = (context.applicationContext as? Owner)?.taskRecovery
            ?: error("the Application (${context.applicationContext.javaClass.name}) must implement TaskRecovery.Owner to give the task recovery")

        /**
         * Restore all mutes in [records] (record name → record) that do not belong to [live]; return true when restored.
         * The key that is still running the task will only delete the remaining records and not write them back: that task remembers the same original value, and it will write it when it is finished.
         */
        fun restoreRuns(records: Map<String, MarkerStore>, port: AudioPort, live: Set<String>): Boolean {
            val held = records.filterKeys { it in live }.values.flatMapTo(HashSet()) { it.load()?.keys.orEmpty() }
            // The same original value for the same package and user is only tried once. If different original values ​​are encountered, the records will still be restored in the order they were recorded.
            val attempts = HashMap<String, Pair<String, Boolean>>()
            return records.filterKeys { it !in live }.values.map { store ->
                AudioMute(port, store, heldElsewhere = { it in held }).restoreAll { pkg, mode ->
                    val previous = attempts[pkg]
                    if (previous?.first == mode) previous.second
                    else port.setMode(pkg, mode).also { attempts[pkg] = mode to it }
                }
            }.all { it }
        }

        /** Press Keep to return the user's original clipboard; delete the clipboard only if it has been restored, the user has copied something else, or there is no clipboard. If it cannot be read, leave it for next time. */
        fun restoreClip(backup: ClipBackup, restore: (original: String, ours: String) -> Boolean): Boolean {
            val (original, ours) = backup.load() ?: return true.also { backup.clear() }
            return runCatching { restore(original, ours) }
                .onSuccess { finished -> if (finished) backup.clear() }
                .getOrDefault(false)
        }
    }
}
