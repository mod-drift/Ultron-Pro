package com.wangzan101.ultronpro.proactive

import com.wangzan101.ultronpro.settings.KeyCipher
import java.io.IOException
import javax.crypto.AEADBadTagException
import kotlinx.serialization.DeserializationStrategy
import kotlinx.serialization.SerializationException
import kotlinx.serialization.SerializationStrategy
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull

/**
 * This save is written in an updated version: the current code does not recognize its format. This layer of reading remains as it is, without reading it in, not altering, not preserving; You can still read it when switching back to the new version.
 * (If the user deletes it themselves, delete it: for instances like 'Clear All,' delete the entire save that cannot be read, regardless of why it can't be read. )
 */
class NewerStoreVersion(val found: Int, val known: Int) : IOException("store written by a newer version: $found > $known")

/**
 * Proactive ability is stored in four copies (topic, contacts, original notice, summaries at all levels; Only the original notification text is still encrypted; for other plaintexts, see PlainData's common reading: distinguish between "the file is indeed corrupted" and "it can't be read at this moment."
 *
 * Only those with evidence are considered bad: authentication fails (the ciphertext has been altered or the key has been changed and can never be decrypted), or the ciphertext is too short to form a ciphertext.
 * Other mistakes are all counted as unreadable now, just throw them out as usual, and leave the file untouched:
 * - Busy keyware, IO error when retrieving keys, no unlocking...... None of this means the encrypted text is broken;
 * - Solving it but not understanding it isn't bad either: it's certified, which means this is the version ULTRON-PRO wrote itself; if you can't understand it, it's probably from another version
 *   (The enumeration value added in the new version, the changed format), and the version that reads it can still be read; if deleted, it's gone.
 * Conversely, if only a few exceptions are recognized as "unreadable" and the rest are deleted as bad files or saved as files), a single IO error during key retrieval can delete the two-year monthly summary.
 *
 * Version number: Each save has the outermost layer written `version` ([write] is always written without relying on the data class's default value—default values are omitted during serialization).
 * When reading, first look at it, then read into the data class: if you recognize something newer than now, throw it out [NewerStoreVersion]. If you don't check first, the new version of the file will usually still be readable
 * (Fields you don't recognize will be ignored), and next time you save the disk, you can rewrite it using the old format, and the new version will lose any added content. If the version number is not specified, count it as 1.
 */
internal object StoreCodec {
    val json = Json { ignoreUnknownKeys = true }

    private const val VERSION = "version"

    /** Plaintext for storage: [data] content, with the outermost layer marked [version]. */
    fun <T> write(serializer: SerializationStrategy<T>, data: T, version: Int): ByteArray {
        val body = json.encodeToJsonElement(serializer, data) as JsonObject
        return JsonObject(mapOf(VERSION to JsonPrimitive(version)) + (body - VERSION)).toString().toByteArray(Charsets.UTF_8)
    }

    /**
     * Read aloud; The file is indeed corrupted and is null (deleted or saved by the caller). If you can't read it now, just throw it out as usual;
     * Version is a newer throw than [known].
     */
    fun <T> read(bytes: ByteArray, cipher: KeyCipher, serializer: DeserializationStrategy<T>, known: Int): T? {
        val plain = try {
            cipher.decrypt(bytes)
        } catch (e: AEADBadTagException) {
            return null
        } catch (e: IllegalArgumentException) {
            // So short you can't hold the IV and certification labels
            return null
        }
        // If you don't understand it, throw it as usual (SerializationException), and the file won't change
        val root = json.parseToJsonElement(plain.toString(Charsets.UTF_8)) as? JsonObject ?: throw SerializationException("store is not an object")
        val version = when (val v = root[VERSION]) {
            null -> 1
            else -> (v as? JsonPrimitive)?.takeIf { !it.isString }?.intOrNull ?: throw SerializationException("store version is not a number")
        }
        if (version > known) throw NewerStoreVersion(version, known)
        return json.decodeFromJsonElement(serializer, root)
    }
}
