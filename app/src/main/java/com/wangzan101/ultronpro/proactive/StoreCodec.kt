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
 * This save was written in an updated version: the current code does not recognize how it is written. Keep the read layer as it is, without reading it in, changing it, or saving it as a separate file; you can still read it after switching back to the new version.
 * (The user himself will delete the unreadable disks like "empty everything" as a whole, regardless of why it cannot be read
 */
class NewerStoreVersion(val found: Int, val known: Int) : IOException("store written by a newer version: $found > $known")

/**
 * Four active disks (topics, contacts, original notice, all levels of aggregation); only the original text of the notice is encrypted, and other references are to be found in the common version of PlainData: the distinction between "document is really broken" and "can't read" at this time.
 *
 * Only those with evidence are considered bad: the authentication failed (the ciphertext was changed, or the key was changed, and it can no longer be decrypted), and it is too short to be a ciphertext.
 * Any other errors will be considered as being unable to be read at this time, and will be thrown as usual, and the file will not move:
 * - The keystore is busy, there is an IO error when retrieving the key, it is not unlocked... these do not mean that the ciphertext is corrupted;
 * - It’s not bad if you unlock it but can’t read it: it’s certified, which means it’s the one written by ULTRON-PRO itself. If you can’t read it, it’s probably written by another version.
 * (The enumeration value added in the new version, the changed writing method), you can still read it if you change it to a version that can read it, but it will be gone if you delete it.
 * In turn (only a few anomalies are considered "not readable" and the rest are deleted or saved when the bad document is deleted) IO is deleted from the two-year monthly summary by mistake at a key-take.
 *
 * Version number: The outermost layer of each save is written with `version` ([write] is always written, and does not rely on the default value of the data class - the default value will be omitted during serialization).
 * When reading, look at it first, and then read into the data class: if it is newer than what you recognize now, throw [NewerStoreVersion]. If you don’t read it first, the new version of the file will probably still be readable.
 * (Unrecognized fields are ignored), the next time you save, rewrite it according to the old writing method, and the things added in the new version will be gone. If the version number is not written, it will be counted as 1.
 */
internal object StoreCodec {
    val json = Json { ignoreUnknownKeys = true }

    private const val VERSION = "version"

    /** Plain text for saving: the content of [data], with [version] in the outermost layer. */
    fun <T> write(serializer: SerializationStrategy<T>, data: T, version: Int): ByteArray {
        val body = json.encodeToJsonElement(serializer, data) as JsonObject
        return JsonObject(mapOf(VERSION to JsonPrimitive(version)) + (body - VERSION)).toString().toByteArray(Charsets.UTF_8)
    }

    /**
     * Read out; if the file is indeed broken, it will be null (the caller deletes it or saves it in another file). Those that cannot be read at this time are thrown out as usual;
     * Throw [NewerStoreVersion] if the version is newer than [known].
     */
    fun <T> read(bytes: ByteArray, cipher: KeyCipher, serializer: DeserializationStrategy<T>, known: Int): T? {
        val plain = try {
            cipher.decrypt(bytes)
        } catch (e: AEADBadTagException) {
            return null
        } catch (e: IllegalArgumentException) {
            // Short enough to leave IV and authentication tags
            return null
        }
        // You can't read it. You can't do it
        val root = json.parseToJsonElement(plain.toString(Charsets.UTF_8)) as? JsonObject ?: throw SerializationException("store is not an object")
        val version = when (val v = root[VERSION]) {
            null -> 1
            else -> (v as? JsonPrimitive)?.takeIf { !it.isString }?.intOrNull ?: throw SerializationException("store version is not a number")
        }
        if (version > known) throw NewerStoreVersion(version, known)
        return json.decodeFromJsonElement(serializer, root)
    }
}
