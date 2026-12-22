package com.wangzan101.ultronpro.cap.phone.shell

import com.wangzan101.ultronpro.core.workspace.AtomicFiles
import java.io.File

/**
 * App muted by ULTRON-PRO → PLAY_AUDIO mode before muting, and falling into the file at the same time: the built-in assistant process was killed during muting,
 * After the phone restarts, this record will be used to restore the sound the next time it is started. When muted, it will be recorded and deleted after successful recovery; when file reading and writing fails, it will be returned and only recorded in the memory.
 * Only the packages in the record will be restored, and the values set by others will not be touched. The recorded key is [AppAudioKey]: a single item in another user.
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

    /** Restore each package in the record to [restoreMode];[write] will delete the record after returning true. If it fails, keep it and try again next time. Return whether all are restored. */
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
         * PLAY_AUDIO mode written while silent. Using deny instead of ignore:ignore, App is still "playing" and still has audio focus
         * Will take away the sound of the front-end App (#483/#228); deny its audio. The test is checked against this value without writing another literal.
         */
        const val MUTED_MODE = "deny"

        /**
         * The write-back mode during recovery. It turns out that if it is clear that allow/ignore/deny, etc. are written back as they are; if it has not been set (parsed out default), write allow:
         * The audio system in Android only recognizes PLAY_AUDIO as allow before playing sound. An explicit default will make the App silent all the time.
         * The default value taken by the outdated system is allow, and `appops get` returns to "no settings" after allow.
         * There are only two sources for default appearing in the record: it has not been set before muting, or the old version was written down after being written down. Changing it to allow will not cause any accidental damage.
         */
        fun restoreMode(prior: String?): String = if (prior.isNullOrEmpty() || prior == "default") "allow" else prior

        /** Output of `appops get <pkg> PLAY_AUDIO`: "PLAY_AUDIO: ignore; time=..." → "ignore"; "No operations." → null (not set). */
        fun parseSetMode(output: String): String? = Regex("""PLAY_AUDIO:\s*([a-z_]+)""").find(output)?.groupValues?.get(1)

        /** Distinguish between unset (default allow) and explicit default when reading back. */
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
 * A silent key. PLAY_AUDIO is divided by "Paint + User": The original is the name of the package
 * The one (division, job information) in another user is "Papernamed @ User Number" and both are original values and recover each.
 */
object AppAudioKey {
    private val KEY = Regex("""([A-Za-z0-9_.]+)(?:@([0-9]+))?""")

    /** [user] If empty, it is the original share. */
    fun of(packageName: String, user: Int?): String = if (user == null) packageName else "$packageName@$user"

    /** Retrieve (package name, user); the original user is empty. Unformatted is null. */
    fun parse(key: String): Pair<String, Int?>? =
        KEY.matchEntire(key)?.destructured?.let { (pkg, user) -> pkg to user.takeIf { it.isNotEmpty() }?.toIntOrNull() }
}
