package com.wangzan101.ultronpro.settings

import android.content.Context
import com.wangzan101.ultronpro.cap.web.WebProxy
import com.wangzan101.ultronpro.core.net.NetProxy
import com.wangzan101.ultronpro.core.net.ProxyAddress
import com.wangzan101.ultronpro.core.workspace.AtomicFiles
import java.io.File

/**
 * Settings › Network Proxy, as shown in '[[[[0]]]]Host: Port'; An empty string means no need to use it, direct connection.
 * The address may include the account password, so like the provider's key, it is encrypted with [KeyCipher] and stored separately in a separate file, without entering plaintext preferences or writing to logs.
 *
 * Who uses it: ULTRON-PRO's own connections (model adjustment, column model, account login and token exchange, update system, built-in browser) via [NetProxy]], direct connection between the local machine and LAN address;
 * Commands in the file and computing environment are obtained via environment variables when networking is allowed (see `AndroidSandbox`).
 *
 * Originally, it was only used for containers and had `container-proxy.bin` (another key): on the first read, it was extracted with [legacyCipher], saved as new, and then the old file was deleted.
 */
class NetProxyStore(
    private val dir: File,
    private val cipher: KeyCipher,
    private val legacyCipher: KeyCipher? = null,
    /** After saving the new value, adjust it (reconnect the already established connection according to the new settings). */
    private val onChange: () -> Unit = {},
) {
    private val file = File(dir, FILE)
    private val legacy = File(dir, LEGACY_FILE)
    @Volatile private var cached: String? = null

    /** Existing agents; If not available or cannot be unlocked (after switching devices or missing the key), it is considered an empty string. */
    @Synchronized fun get(): String {
        cached?.let { return it }
        migrate()
        val stored = runCatching { if (file.isFile) String(cipher.decrypt(file.readBytes()), Charsets.UTF_8) else "" }.getOrDefault("")
        return stored.also { cached = it }
    }

    /** Save [proxy] (remove blank spaces at both ends); Delete the empty files. The caller first verified with [valid]. */
    fun set(proxy: String) {
        synchronized(this) {
            val v = proxy.trim()
            require(valid(v)) { "not a proxy address" }
            if (v.isEmpty()) file.delete() else write(v)
            legacy.delete()
            cached = v
        }
        onChange()
    }

    /** The old version only gave the container the portion stored when needed: if it could be unpacked, it was stored as new; If a new value already exists or cannot be solved, do not touch it; when saving the new value, delete it together. */
    private fun migrate() {
        val old = legacyCipher ?: return
        if (file.isFile || !legacy.isFile) return
        val v = runCatching { String(old.decrypt(legacy.readBytes()), Charsets.UTF_8) }.getOrNull() ?: return
        runCatching {
            if (v.isNotBlank()) write(v.trim())
            legacy.delete()
        }
    }

    private fun write(v: String) {
        dir.mkdirs()
        AtomicFiles.write(file, cipher.encrypt(v.toByteArray(Charsets.UTF_8)), durable = false)
    }

    companion object {
        private const val FILE = "net-proxy.bin"
        private const val LEGACY_FILE = "container-proxy.bin"
        private const val KEY_ALIAS = "ultronpro-net-proxy"
        private const val LEGACY_KEY_ALIAS = "ultronpro-container-proxy"

        /** Empty string (not used), or proxy addresses with protocol, host, and port (http, https, socks5h), without a trail. */
        fun valid(proxy: String): Boolean = ProxyAddress.valid(proxy)

        /** Written for public view: No account or password (that line can be seen anytime on the settings page). */
        fun display(proxy: String): String = ProxyAddress.parse(proxy)?.display.orEmpty()

        @Volatile private var instance: NetProxyStore? = null

        /** The portion in the product; Connect [NetProxy.shared] to it the first time. */
        fun get(context: Context): NetProxyStore = instance ?: synchronized(this) {
            instance ?: NetProxyStore(
                File(context.applicationContext.filesDir, "settings"), KeystoreKeyCipher(KEY_ALIAS), KeystoreKeyCipher(LEGACY_KEY_ALIAS),
                onChange = { NetProxy.shared.changed(); WebProxy.apply(context.applicationContext) },
            ).also { store ->
                instance = store
                NetProxy.sharedSource = store::get
            }
        }
    }
}
