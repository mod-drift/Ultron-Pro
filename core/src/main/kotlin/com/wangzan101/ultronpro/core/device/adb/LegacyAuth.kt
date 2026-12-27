package com.wangzan101.ultronpro.core.device.adb

import javax.crypto.Cipher

/**
 * Signature for adb legacy authentication: the device checks with `RSA_verify(NID_sha1, token, …)`, which treats the token as a SHA-1 summary,
 * Signed in PKCS#1 v1.5 format (00 01 FF... 00 + SHA-1's DigestInfo prefix + token) is completed and then RSA is performed once with the private key.
 * Manually patch in and then use NoPading; JVM and Android results are consistent.
 */
object LegacyAuth {
    private val SHA1_PREFIX = byteArrayOf(
        0x30, 0x21, 0x30, 0x09, 0x06, 0x05, 0x2b, 0x0e, 0x03, 0x02, 0x1a, 0x05, 0x00, 0x04, 0x14,
    )

    fun sign(identity: AdbIdentity, token: ByteArray): ByteArray {
        val size = (identity.publicKey.modulus.bitLength() + 7) / 8
        val payload = SHA1_PREFIX + token
        require(payload.size + 11 <= size) { "token too long: ${token.size}" }
        val padded = ByteArray(size)
        padded[1] = 0x01
        for (i in 2 until size - payload.size - 1) padded[i] = 0xff.toByte()
        payload.copyInto(padded, size - payload.size)
        val cipher = Cipher.getInstance("RSA/ECB/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, identity.keyPair.private)
        return cipher.doFinal(padded)
    }
}
