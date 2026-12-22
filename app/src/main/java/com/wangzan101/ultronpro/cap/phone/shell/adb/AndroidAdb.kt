package com.wangzan101.ultronpro.cap.phone.shell.adb

import com.wangzan101.ultronpro.diag.UltronProLog
import android.content.Context
import android.net.ssl.SSLSockets
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import com.wangzan101.ultronpro.BuildConfig
import com.wangzan101.ultronpro.core.device.adb.AdbIdentity
import com.wangzan101.ultronpro.core.device.adb.AdbIdentitySource
import com.wangzan101.ultronpro.core.device.adb.AdbKeyStore
import com.wangzan101.ultronpro.core.device.adb.AdbTls
import com.wangzan101.ultronpro.core.device.adb.KeyingMaterialExporter
import com.wangzan101.ultronpro.core.device.adb.WrappedKeyFile
import java.io.File
import java.security.KeyStore
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.net.ssl.SSLException

internal fun adbPairingName(applicationId: String, model: String): String {
    val suffix = applicationId.substringAfter("com.wangzan101.ultronpro.", "")
    return if (suffix.isEmpty()) "ultronpro@$model" else "ultronpro-$suffix@$model"
}

/** adb identity and TLS on Android: The key is wrapped with the AES key in Keystore and placed in the App private directory; export the key and use platform TLS. */
object AndroidAdb {
    private const val KEYSTORE = "AndroidKeyStore"
    private const val WRAP_ALIAS = "ultronpro_adb_key_wrap"
    private const val TAG = "UltronProAdbKey"

    // The same result for context as for context when exporting the device (RFCT6KT §7.5)
    // Platform export interface to Android 12; the inline shell itself is only enabled from 12
    val exporter = KeyingMaterialExporter { socket, label, length ->
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) throw SSLException("keying material export needs Android 12")
        SSLSockets.exportKeyingMaterial(socket, label, ByteArray(0), length) ?: throw SSLException("keying material export failed")
    }

    @Volatile private var source: AdbIdentitySource? = null

    /** The only source of identity in this process: pairing and connection are both obtained from here, and the same key is obtained. */
    fun identities(context: Context): AdbIdentitySource = source ?: synchronized(this) {
        source ?: AdbIdentitySource(keyStore(context), { adbPairingName(BuildConfig.APPLICATION_ID, Build.MODEL) }) { msg, e ->
            UltronProLog.w(TAG, msg, e)
        }.also { source = it }
    }

    /** The identity used for connection; [com.wangzan101.ultronpro.core.device.adb.AdbKeyUnreadableException] is thrown when the stored key cannot be read. */
    fun identity(context: Context): AdbIdentity = identities(context).forConnect()

    /** Identity for pairing: replace the stored key with a new one when it cannot be read (see [AdbIdentitySource.forPairing]). */
    fun pairingIdentity(context: Context): AdbIdentity = identities(context).forPairing()

    fun tls(identity: AdbIdentity) = AdbTls(identity, exporter)

    /** Delete the key and the cache in this process ("disarm"); the authorization logs on the device are to be revoked by the user in the system settings. */
    fun forget(context: Context) = identities(context).forget()

    /** Key file + the Keystore key that wraps it: both are deleted together when cleared. */
    private fun keyStore(context: Context): AdbKeyStore {
        val file = WrappedKeyFile(File(context.applicationContext.noBackupFilesDir, "adb/adbkey.bin")) { wrappingKey() }
        return object : AdbKeyStore by file {
            override fun clear() {
                file.clear()
                runCatching { KeyStore.getInstance(KEYSTORE).apply { load(null) }.deleteEntry(WRAP_ALIAS) }
            }
        }
    }

    private fun wrappingKey(): SecretKey {
        val ks = KeyStore.getInstance(KEYSTORE).apply { load(null) }
        (ks.getKey(WRAP_ALIAS, null) as? SecretKey)?.let { return it }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE)
        gen.init(
            KeyGenParameterSpec.Builder(WRAP_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return gen.generateKey()
    }
}
