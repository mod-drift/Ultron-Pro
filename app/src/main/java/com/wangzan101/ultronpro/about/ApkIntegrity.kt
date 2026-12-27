package com.wangzan101.ultronpro.about

import com.wangzan101.ultronpro.download.DownloadUrls
import java.io.File
import java.security.MessageDigest

/** Why is the update package rejected if it fails verification? The interface provides different explanations according to this. */
class ApkRejected(val reason: Reason) : Exception(reason.name) {
    enum class Reason {
        /** Size, SHA-256 mismatch, or the installation package cannot be read at all. */
        Corrupt,
        /** Not ULTRON-PRO, or the version is not newer than the installed version. */
        NotNewer,
        /** The signature certificate is different from the installed ULTRON-PRO. */
        Signer,
    }
}

/**
 * Download URLs only accept HTTPS publishing attachments from official repositories. Subsequent redirects (to GitHub attachment storage) are handled by the system download service, which we cannot control.
 * Therefore, all downloaded files are re-verified: size and SHA-256 (only verified after publishing metadata), package name, version number, and signature certificate.
 */
internal object ApkIntegrity {
    fun requireOfficialUrl(url: String) = DownloadUrls.requireRelease(url, ".apk")

    /**
     * The download link can only be the official release attachment, or the "built-in/user-added image prefix + official attachment address."
     * The image itself remains trusted by the user; After downloading, the size, summary, and signature are still verified; the address is relaxed so other packages won't be allowed in.
     */
    fun requireTrustedDownloadUrl(url: String, officialUrl: String, mirrors: List<UpdateMirror>) =
        DownloadUrls.requireTrusted(url, officialUrl, mirrors, ".apk")

    /** If you give a summary, it must be sha256 and match; Other ways of writing don't quite match, so I won't let it go. */
    fun verify(file: File, size: Long?, digest: String?) {
        corruptUnless(file.isFile && file.length() > 0)
        if (size != null) corruptUnless(file.length() == size)
        if (digest != null) {
            corruptUnless(digest.matches(Regex("sha256:[0-9a-fA-F]{64}")))
            corruptUnless(sha256(file).equals(digest.substringAfter(':'), ignoreCase = true))
        }
    }

    fun requireReleaseVersion(archiveVersion: String?, releaseVersion: String) {
        corruptUnless(archiveVersion != null && AppVersion.compare(archiveVersion, releaseVersion) == 0)
    }

    /**
     * The signing certificates for the new package (each certificate SHA-256) must match the installed ones; When a new package rotates signatures, the installed certificates must be included in its signature history.
     * The system installer will also block it; pre-blocking here is to provide clear reminders.
     */
    fun requireSameSigner(installed: Set<String>, archive: Set<String>, archiveHistory: Set<String>) {
        if (installed.isEmpty() || archive.isEmpty()) throw ApkRejected(ApkRejected.Reason.Signer)
        if (archive != installed && !archiveHistory.containsAll(installed)) throw ApkRejected(ApkRejected.Reason.Signer)
    }

    fun sha256(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(bytes).hex()

    private fun sha256(file: File): String {
        val sha = MessageDigest.getInstance("SHA-256")
        file.inputStream().buffered().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                sha.update(buffer, 0, count)
            }
        }
        return sha.digest().hex()
    }

    private fun ByteArray.hex() = joinToString("") { "%02x".format(it) }

    private fun corruptUnless(ok: Boolean) {
        if (!ok) throw ApkRejected(ApkRejected.Reason.Corrupt)
    }
}
