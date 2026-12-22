package com.wangzan101.ultronpro.download

import com.wangzan101.ultronpro.about.UpdateMirror
import com.wangzan101.ultronpro.voice.ondevice.VoicePackCatalog
import org.junit.Assert.fail
import org.junit.Test
import java.io.File

class DownloadUrlsTest {
    private val mirrors = listOf(UpdateMirror("m", "GhFast", "https://ghfast.top/"))
    private val release = "https://github.com/mod-drift/Ultron-Pro/releases/download/voice-models-v1/sensevoice-small-int8--tokens.txt"
    private val upstream = "https://huggingface.co/csukuangfj/sherpa-onnx-whisper-base/resolve/bb53ee204431c90d314c1cc08d28d23e5b7927cc/base-tokens.txt"

    /** The same rule is updated: the official attachment, or "Simmon prefix + official address" must be .apk. */
    @Test fun apkRulesUnchanged() {
        val official = "https://github.com/mod-drift/Ultron-Pro/releases/download/v0.2.0/ULTRON-PRO.apk"
        DownloadUrls.requireTrusted(official, official, mirrors, ".apk")
        DownloadUrls.requireTrusted("https://ghfast.top/$official", official, mirrors, ".apk")
        DownloadUrls.requireTrusted(official.replace(".apk", ".APK"), official.replace(".apk", ".APK"), mirrors, ".apk")
        for ((url, allowed) in listOf(
            "https://ghfast.top/$official" to emptyList(),
            "http://ghfast.top/$official" to mirrors,
            "https://evil.test/$official" to mirrors,
            "https://ghfast.top/$official?x=1" to mirrors,
            "https://user:pass@ghfast.top/$official" to mirrors,
            "https://ghfast.top/https://github.com/mod-drift/Ultron-Pro/releases/download/v0.2.0/other.apk" to mirrors,
            "https://ghfast.top/https://github.com/mod-drift/Ultron-Pro/releases/tag/v0.2.0" to mirrors,
        )) rejects { DownloadUrls.requireTrusted(url, official, allowed, ".apk") }
        for (url in listOf(
            "http://github.com/mod-drift/Ultron-Pro/releases/download/v0.2.0/ULTRON-PRO.apk",
            "https://github.com.evil.test/mod-drift/Ultron-Pro/releases/download/v0.2.0/ULTRON-PRO.apk",
            "https://github.com/other/ULTRON-PRO/releases/download/v0.2.0/ULTRON-PRO.apk",
            "https://github.com/mod-drift/Ultron-Pro/releases/download/%2e%2e/%2E%2e/%2e%2e/%2e%2e/other/x.apk",
            "https://github.com/mod-drift/Ultron-Pro/releases/download/v0.2.0/ULTRON-PRO.zip",
            "https://user:pass@github.com/mod-drift/Ultron-Pro/releases/download/v0.2.0/ULTRON-PRO.apk",
            "https://github.com:8443/mod-drift/Ultron-Pro/releases/download/v0.2.0/ULTRON-PRO.apk",
            // The upstream host of the voice bag cannot be used as the official address of the update package.
            "https://huggingface.co/x/y/resolve/bb53ee204431c90d314c1cc08d28d23e5b7927cc/ULTRON-PRO.apk",
        )) rejects { DownloadUrls.requireTrusted(url, url, mirrors, ".apk") }
    }

    @Test fun packAcceptsReleaseAndMirrorPrefix() {
        DownloadUrls.requireTrusted(release, release, mirrors, null)
        DownloadUrls.requireTrusted("https://ghfast.top/$release", release, mirrors, null)
        DownloadUrls.requireTrusted(upstream, upstream, mirrors, null)
    }

    /** The Release, mirror and upstream address of each file in the list that comes with the APK can pass. */
    @Test fun packAcceptsEveryBundledCatalogUrl() {
        val catalog = VoicePackCatalog.parse(File("src/main/assets/voice-models/catalog.json").readText()) { _, _ -> true }
        for (entry in catalog.packs) for (f in entry.files) {
            val r = catalog.releaseUrl(entry, f)
            DownloadUrls.requireTrusted(r, r, mirrors, null)
            DownloadUrls.requireTrusted("https://ghfast.top/$r", r, mirrors, null)
            val u = catalog.upstreamUrl(entry, f)
            DownloadUrls.requireTrusted(u, u, mirrors, null)
        }
    }

    @Test fun packRejectsOtherHostsAndUserinfo() {
        for (url in listOf(
            "https://evil.test/csukuangfj/sherpa-onnx-whisper-base/resolve/bb53ee204431c90d314c1cc08d28d23e5b7927cc/base-tokens.txt",
            "http://huggingface.co/csukuangfj/sherpa-onnx-whisper-base/resolve/bb53ee204431c90d314c1cc08d28d23e5b7927cc/base-tokens.txt",
            "https://user@huggingface.co/csukuangfj/sherpa-onnx-whisper-base/resolve/bb53ee204431c90d314c1cc08d28d23e5b7927cc/base-tokens.txt",
            "https://user:pass@github.com/mod-drift/Ultron-Pro/releases/download/voice-models-v1/x",
            "https://huggingface.co:8443/csukuangfj/sherpa-onnx-whisper-base/resolve/bb53ee204431c90d314c1cc08d28d23e5b7927cc/base-tokens.txt",
            "https://huggingface.co.evil.test/csukuangfj/sherpa-onnx-whisper-base/resolve/bb53ee204431c90d314c1cc08d28d23e5b7927cc/base-tokens.txt",
            // The upstream only recognizes fixed commits, not branches that change.
            "https://huggingface.co/csukuangfj/sherpa-onnx-whisper-base/resolve/main/base-tokens.txt",
            "https://github.com/other/ULTRON-PRO/releases/download/voice-models-v1/x",
            "https://raw.githubusercontent.com/openai/whisper/main/LICENSE",
        )) rejects { DownloadUrls.requireTrusted(url, url, mirrors, null) }
        for ((url, official, allowed) in listOf(
            Triple("https://ghfast.top/$release", release, emptyList()),
            Triple("https://evil.test/$release", release, mirrors),
            Triple("https://user@ghfast.top/$release", release, mirrors),
            Triple("https://ghfast.top/$release?x=1", release, mirrors),
            Triple(release, upstream, mirrors),
            // Mirrors only mirrors GitHub issue attachments without turning HuggingFace.
            Triple("https://ghfast.top/$upstream", upstream, mirrors),
        )) rejects { DownloadUrls.requireTrusted(url, official, allowed, null) }
    }

    private fun rejects(block: () -> Unit) {
        try {
            block()
            fail("expected rejection")
        } catch (_: IllegalArgumentException) {
        }
    }
}
