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
 * Non-secret user data (workflows, checklists, memories, personal profiles, task summaries, topics, contacts, summaries, call logs and personas, templates, rules) are stored in plain text,
 * When changing phones, take the Android backup and device migration with you (see `res/xml/data_extraction_rules.xml`).
 *
 * Previously, they were also encrypted using keys from the keystore; If the key does not leave the device and cannot be unlocked after replacement, it is effectively lost. Now:
 * - Storage uses [codec] when [KeyCipher] to write plaintext; When reading, first solve the old file with the old key (if the file hasn't been rewritten). If it can't be solved or the machine doesn't have the old key, treat it as plaintext.
 * - At startup, [migrate] rewrites files and preferences that are still ciphertext into plaintext at once, and deletes the old keys after editing; After that, read and write no longer touch the keyset.
 * - In-app backup ([BackupEngine]) is named by alias [cipher]: these aliases provide [codec], and both export and import are plaintext.
 *
 * API Keys, account tokens, proxy passwords—these real secrets are still encrypted by the keystore, not here.
 */
object PlainData {
    /** File (versus filesDir) -> The alias of the key that previously encrypted it. */
    val FILES: Map<String, String> = mapOf(
        "memory/memory.bin" to "ultronpro-memory",
        "memory/profile.bin" to "ultronpro-memory",
        "task_memory/task_memory.bin" to "ultronpro-memory",
        "proactive/topics.bin" to "ultronpro-proactive-topics",
        "proactive/contacts.bin" to "ultronpro-proactive-contacts",
        "proactive/digest.bin" to "ultronpro-proactive-digest",
        "call-history-v2.enc" to "ultronpro-call-history",
    )

    /** Preferred filename -> (key, previous alias). The value is the data written by base64 (previously in ciphertext, now in plaintext). */
    val PREFS: Map<String, Pair<String, String>> = mapOf(
        "ultronpro_call_persona" to ("encrypted_persona_v1" to "ultronpro-call-persona"),
        "ultronpro_call_templates" to ("encrypted_templates_v1" to "ultronpro-call-templates"),
        "ultronpro_call_instructions" to ("encrypted_rules_v1" to "ultronpro-call-instructions"),
        "ultronpro_call_history" to ("encrypted_calls_v1" to "ultronpro-call-history"),
    )

    val ALIASES: Set<String> = FILES.values.toSet() + PREFS.values.map { it.second }

    private const val STATE = "plain_data"
    private const val MIGRATED = "migrated_v1"

    /** These storage "encryption and decryption" tools: see the class description. [alias] is the key that previously encrypted it, only to read old files that have not yet been rewritten. */
    fun codec(alias: String): KeyCipher = Codec { legacy(alias) }

    /** In-app backups are taken by alias: plaintext stored as [codec], others remain the keystore key. */
    fun cipher(alias: String): KeyCipher = if (alias in ALIASES) codec(alias) else KeystoreKeyCipher(alias)

    internal class Codec(private val legacy: () -> KeyCipher?) : KeyCipher {
        override fun encrypt(plain: ByteArray): ByteArray = plain.copyOf()
        override fun decrypt(data: ByteArray): ByteArray = legacy()?.let { plainOf(data, it) } ?: data.copyOf()
    }

    /** If you can solve it according to [legacy], it means old ciphertext, which is what you solved; Undecipherable (unauthenticated, short enough to be ciphertext) is null: it is plaintext. */
    internal fun plainOf(data: ByteArray, legacy: KeyCipher): ByteArray? {
        // The old format had at least 12-byte IV and 16-byte GCM tags. Do not use keystore exceptions to judge length,
        // Otherwise, files that cannot be decrypted temporarily will still be considered migration successful, causing the old key to be deleted.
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
     * At startup, run once on the main thread (before other storage reads or writes): the ciphertext is rewritten to plaintext, and after each alias is changed, the old key is deleted.
     * If anyone can't read it now (the key database is busy), just forget to say "done it" and try again next time you start it.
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

    /** Rewrite files and preference values encrypted with [legacy] into plaintext; Change everything to true. */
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

    /** A file: old ciphertext atomically rewritten into plaintext; It does not exist or is already an unchanged statement. Cannot be changed to false. */
    internal fun migrateFile(file: File, legacy: KeyCipher): Boolean {
        if (!file.isFile) return true
        val plain = plainOf(file.readBytes(), legacy) ?: return true
        return AtomicFiles.write(file, plain, durable = true, temp = File(file.parentFile, "${file.name}.plain-tmp"))
    }
}
