package com.wangzan101.ultronpro.cap.phone.shell

import com.wangzan101.ultronpro.core.workspace.AtomicFiles
import java.io.File

/**
 * Apps muted by ULTRON-PRO → PLAY_AUDIO mode before mute, and files are also affected: built-in assistant processes are killed while muted,
 * After restarting the phone, the next time you start it, use this record to restore the audio. Mute the recording and delete after successful recovery; When file read/write fails, it is rolled back and only recorded in memory.
 * Only the packages in the records will be restored; no values set by others will be touched. The key of the record is [AppAudioKey]: a separate entry in another user.
 */
class AudioMuteLedger(private val file: File?) {
    private val modes = LinkedHashMap<String, String>()

    init {
        val text = runCatching { file?.takeIf { it.isFile }?.readText() }.getOrNull().orEmpty()
        modes.putAll(parse(text))
    }

    fun contains(packageName: String): Boolean = packageName in modes
    operator fun get(packageName: String): String? = modes[packageName]
    fun packages(): List<String> = modes.keys.toList()

    fun put(packageName: String, mode: String) {
        modes[packageName] = mode
        save()
    }

    fun remove(packageName: String) {
        if (modes.remove(packageName) != null) save()
    }

    /** Restores each packet in the record to [restoreMode]; [write] Returns true to delete the record; if it fails, save it for next attempt. Returns whether all recovered. */
    fun restoreAll(write: (packageName: String, mode: String) -> Boolean): Boolean {
        packages().forEach { pkg -> if (write(pkg, restoreMode(modes.getValue(pkg)))) remove(pkg) }
        return modes.isEmpty()
    }

    private fun save() {
        val f = file ?: return
        runCatching {
            if (modes.isEmpty()) {
                f.delete()
            } else {
                if (!AtomicFiles.write(f, format(modes), durable = false, move = AtomicFiles.Move.Rename)) error("rename failed")
            }
        }
    }

    companion object {
        private val LINE = Regex("""([A-Za-z0-9_.]+(?:@[0-9]+)?) ([a-z_]+)""")

        /**
         * PLAY_AUDIO mode written while silent. Use deny instead of ignore: ignore only presses the sound, so the app still "plays" and still dominates the audio focus,
         * Stealing the voice of the front-end app (#483/#228); Deny made the audio unable to play. Tests are checked according to this value, without writing a literal quantity.
         */
        const val MUTED_MODE = "deny"

        /**
         * Mode of writeback during recovery. Originally, it was clear that it was allow/ignore/deny, etc., and rewritten as is; Write allow for those who haven't set (parsed to default):
         * On Android, the audio system only recognizes PLAY_AUDIO as allowable before playing sound. The explicit default will cause the app to be silent all the time,
         * The default value set to 'no setting' is allow, and after writing allow, `appops get` returns to 'Not set'.
         * There are only two reasons why default appears in the record: it wasn't set before mute, or the old version was corrupted and then remembered. Changing both to allow won't cause accidental damage.
         */
        fun restoreMode(prior: String?): String = if (prior.isNullOrEmpty() || prior == "default") "allow" else prior

        /** `appops get <pkg> PLAY_AUDIO` output: "PLAY_AUDIO: ignore; time=..." → "ignore"; "No operations." → null. */
        fun parseSetMode(output: String): String? = Regex("""PLAY_AUDIO:\s*([a-z_]+)""").find(output)?.groupValues?.get(1)

        /** Distinguish between unset (default allow) and explicit default during readback. */
        internal fun readMode(output: String): String? = parseSetMode(output)
            ?: Regex("""(?m)^Default mode: ([a-z_]+)$""").find(output)?.groupValues?.get(1)
            ?: "allow".takeIf { output.trim() == "No operations." }

        internal fun format(modes: Map<String, String>): String = modes.entries.joinToString("") { "${it.key} ${it.value}\n" }

        internal fun parse(text: String): Map<String, String> =
            text.lineSequence().mapNotNull { LINE.matchEntire(it.trim())?.destructured }
                .associate { (pkg, mode) -> pkg to mode }
    }
}

/**
 * A muted key. PLAY_AUDIO Split by "Package + User": the original one (the user list where ULTRON-PRO is located) is the package name,
 * The one stored in the other user (alternate account, work profile) is "Package Name @ User Number"; both copies record their original values and restore them separately.
 */
object AppAudioKey {
    private val KEY = Regex("""([A-Za-z0-9_.]+)(?:@([0-9]+))?""")

    /** [user] is emptiness is the original portion. */
    fun of(packageName: String, user: Int?): String = if (user == null) packageName else "$packageName@$user"

    /** Detach back (package name, user); Originally, that user list was empty. Non-compliant format is null. */
    fun parse(key: String): Pair<String, Int?>? =
        KEY.matchEntire(key)?.destructured?.let { (pkg, user) -> pkg to user.takeIf { it.isNotEmpty() }?.toIntOrNull() }
}
