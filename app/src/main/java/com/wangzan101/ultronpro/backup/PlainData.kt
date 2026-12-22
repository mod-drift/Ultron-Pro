package com.wangzan101.ultronpro.backup

import android.content.Context
import com.wangzan101.ultronpro.core.workspace.AtomicFiles
import com.wangzan101.ultronpro.settings.KeyCipher
import com.wangzan101.ultronpro.settings.KeystoreKeyCipher
import java.io.File
import java.security.KeyStore
import java.util.Base64
import javax.crypto.AEADBadTagException

/**
 * User data that is not secret (workflow, lists, memories, personal portraits, task summaries, topics, contacts, summaries, call records and personas, templates, rules) are saved in clear text,
 * When changing phones, it will be taken away with Android backup and device migration (see `res/xml/data_extraction_rules.xml`).
 *
 * In the past, they were also encrypted with keys from the keystore; if the key does not come out of the machine, it cannot be unlocked after changing machines, which is equivalent to losing it all. Now:
 * - Store [codec] as [KeyCipher] and use: write plaintext; when reading, first decrypt it according to the old key (old file that has not been rewritten). If it cannot be decrypted and the machine does not have the old key, it will be used as plaintext.
 * - When starting, [migrate] rewrite the files and preference values that are still ciphertext into plaintext at once, and delete the old key after the modification; after that, the keystore will no longer be touched for reading and writing.
 * - In-application backup ([BackupEngine]) is taken by alias [cipher]: these aliases are given to [codec], and export and import are in clear text.
 *
 * The real secrets such as API Key, account token, and proxy password are still encrypted with the keystore and are not here.
 */
object PlainData {
    /** File (relative to filesDir) -> the key alias that previously encrypted it. */
    val FILES: Map<String, String> = mapOf(
        "memory/memory.bin" to "ultronpro-memory",
        "memory/profile.bin" to "ultronpro-memory",
        "task_memory/task_memory.bin" to "ultronpro-memory",
        "proactive/topics.bin" to "ultronpro-proactive-topics",
        "proactive/contacts.bin" to "ultronpro-proactive-contacts",
        "proactive/digest.bin" to "ultronpro-proactive-digest",
        "call-history-v2.enc" to "ultronpro-call-history",
    )

    /** Preference filename -> (key, previous alias). The value is the data written in base64 (previously ciphertext, now plaintext). */
    val PREFS: Map<String, Pair<String, String>> = mapOf(
        "ultronpro_call_persona" to ("encrypted_persona_v1" to "ultronpro-call-persona"),
        "ultronpro_call_templates" to ("encrypted_templates_v1" to "ultronpro-call-templates"),
        "ultronpro_call_instructions" to ("encrypted_rules_v1" to "ultronpro-call-instructions"),
        "ultronpro_call_history" to ("encrypted_calls_v1" to "ultronpro-call-history"),
    )

    val ALIASES: Set<String> = FILES.values.toSet() + PREFS.values.map { it.second }

    private const val STATE = "plain_data"
    private const val MIGRATED = "migrated_v1"

    /** These storages are "declassified": see class description. [alias] is the key that was encrypted, only to read old files that have not been changed. */
    fun codec(alias: String): KeyCipher = Codec { legacy(alias) }

    /** In-application backup is taken by alias: the plain text is saved to [codec], and the other is the key of the keystore. */
    fun cipher(alias: String): KeyCipher = if (alias in ALIASES) codec(alias) else KeystoreKeyCipher(alias)

    internal class Codec(private val legacy: () -> KeyCipher?) : KeyCipher {
        override fun encrypt(plain: ByteArray): ByteArray = plain.copyOf()
        override fun decrypt(data: ByteArray): ByteArray = legacy()?.let { plainOf(data, it) } ?: data.copyOf()
    }

    /** If it can be decoded by [legacy], it is the old ciphertext, which was decoded; if it cannot be decoded (it cannot be authenticated, it is not as short as ciphertext), it is null: it is originally plain text. */
    internal fun plainOf(data: ByteArray, legacy: KeyCipher): ByteArray? {
        // The old format has at least 12 bytes IV and 16 bytes GCM labels. Do not judge the length by using the key library abnormally
        // Otherwise, documents that cannot be declassified for the time being would be counted as successful migration, resulting in the deletion of the old key.
        if (data.size < 12 + 16) return null
        return try {
            legacy.decrypt(data)
        } catch (e: AEADBadTagException) {
            null
        }
    }

    private fun legacy(alias: String): KeyCipher? =
        if (keyStore().containsAlias(alias)) KeystoreKeyCipher(alias) else null

    private fun keyStore() = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }

    /**
     * Run once on the main thread at startup (before reading and writing other storage): the ciphertext is still rewritten into plaintext, and the old key is deleted after each alias is changed.
     * Any of you can't read it at this time and you don't remember "do it" and you'll start it again.
     */
    fun migrate(context: Context) {
        val state = context.getSharedPreferences(STATE, Context.MODE_PRIVATE)
        if (state.getBoolean(MIGRATED, false)) return
        val ks = keyStore()
        var done = true
        for (alias in ALIASES) {
            if (!ks.containsAlias(alias)) continue
            val ok = runCatching { migrateAlias(context, alias, KeystoreKeyCipher(alias)) }.getOrDefault(false)
            if (ok) runCatching { ks.deleteEntry(alias) } else done = false
        }
        if (done) state.edit().putBoolean(MIGRATED, true).apply()
    }

    /** Files and preference values encrypted with [legacy] are rewritten into clear text; all are changed to true. */
    internal fun migrateAlias(context: Context, alias: String, legacy: KeyCipher): Boolean {
        for ((path, a) in FILES) if (a == alias) {
            if (!migrateFile(File(context.filesDir, path), legacy)) return false
        }
        for ((name, entry) in PREFS) if (entry.second == alias) {
            val prefs = context.getSharedPreferences(name, Context.MODE_PRIVATE)
            val stored = prefs.getString(entry.first, null) ?: continue
            val plain = plainOf(Base64.getMimeDecoder().decode(stored), legacy) ?: continue
            if (!prefs.edit().putString(entry.first, Base64.getEncoder().encodeToString(plain)).commit()) return false
        }
        return true
    }

    /** A file: if the old ciphertext is atomically rewritten into plaintext; if it does not exist or is already plaintext, it will not change. Cannot be changed to false. */
    internal fun migrateFile(file: File, legacy: KeyCipher): Boolean {
        if (!file.isFile) return true
        val plain = plainOf(file.readBytes(), legacy) ?: return true
        return AtomicFiles.write(file, plain, durable = true, temp = File(file.parentFile, "${file.name}.plain-tmp"))
    }
}
