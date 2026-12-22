package com.wangzan101.ultronpro.settings

import android.content.Context
import com.wangzan101.ultronpro.cap.web.WebProxy
import com.wangzan101.ultronpro.core.net.NetProxy
import com.wangzan101.ultronpro.core.net.ProxyAddress
import com.wangzan101.ultronpro.core.workspace.AtomicFiles
import java.io.File

/**
 * Settings › Network agent,Like `http://[User:Password@]Host:Port`;Empty string means no,Straight line.
 * The address may contain an account code so that the service provider's Key is encrypted and stored in a single file without any explicit preferences or logs.
 *
 * Who uses it: ULTRON-PRO's own connection (modulation, column model, account login change token, bottom update, built-in browser) via [NetProxy], its own machine and the local area network (LAN) address direct connection;
 * Commands in files and computing environments get it via environment variables when networking is allowed (see `AndroidSandbox`).
 *
 * Earlier it was only used by containers and existed in `container-proxy.bin` (another key): Use [legacyCipher] to extract it when reading it for the first time, save it as new, and then delete the old file.
 */
class NetProxyStore(
    private val dir: File,
    private val cipher: KeyCipher,
    private val legacyCipher: KeyCipher? = null,
    /** Adjust after saving the new value (let the established connection be reconnected according to the new settings). */
    private val onChange: () -> Unit = {},
) {
    private val file = File(dir, FILE)
    private val legacy = File(dir, LEGACY_FILE)
    @Volatile private var cached: String? = null

    /** The stored agent; it is an empty string when there is no agent or it cannot be unlocked (the machine has been changed or the key is gone). */
    @Synchronized fun get(): String {
        cached?.let { return it }
        migrate()
        val stored = runCatching { if (file.isFile) String(cipher.decrypt(file.readBytes()), Charsets.UTF_8) else "" }.getOrDefault("")
        return stored.also { cached = it }
    }

    /** Save [proxy] (remove the blank spaces at both ends); delete the file if it is empty. The caller checks with [valid] first. */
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

    /** The old version is only the one saved when the container is in use: if it can be unpacked, save it as a new one; if the new one already exists, or if it cannot be unpacked, do not move it, and delete it when saving new values. */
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

        /** Empty string (not used), or proxy address with protocol, host, and port (http, https, socks5, socks5h), without a path behind it. */
        fun valid(proxy: String): Boolean = ProxyAddress.valid(proxy)

        /** The way it is written for people to see: without account and password (that line can be seen at any time on the settings page). */
        fun display(proxy: String): String = ProxyAddress.parse(proxy)?.display.orEmpty()

        @Volatile private var instance: NetProxyStore? = null

        /** The one in the product; connect [NetProxy.shared] to it when you first retrieve it. */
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
