package com.wangzan101.ultronpro.core.remote

import com.wangzan101.ultronpro.core.workspace.AtomicFiles
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import java.io.File
import java.io.IOException

/**
 * For other AI calls, the phone can hold on for as long as it doesn't reply (waiting for ULTRON-PRO to respond or important new developments): set by the phone, learning according to each client's actual situation.
 * Each client has different limits for a single call, and their models are unknown, so they don't let others guess: if you've never seen it give up, use [START_MS];
 * I've seen how long it abandons (connection is closed), then grabs to the previous three-quarters, leaving room for network and forwarding. Giving up without losing anything: ULTRON-PRO as usual,
 * Next time, let's see how to connect with the cursor. Record it in [file], so you don't need to learn it again when switching processes; [file] is recorded only in memory when null.
 */
class ClientHolds(private val file: File? = null) {
    private val json = Json { ignoreUnknownKeys = true }
    private val serializer = MapSerializer(String.serializer(), Long.serializer())
    private val gaveUpAfter: MutableMap<String, Long> by lazy {
        file?.takeIf { it.isFile }?.let { runCatching { json.decodeFromString(serializer, it.readText()).toMutableMap() }.getOrNull() } ?: mutableMapOf()
    }

    /** How long can this client ([key] recognize who it is) hold at most per call? */
    @Synchronized fun holdMs(key: String): Long = gaveUpAfter[key]?.let { minOf(START_MS, it * 3 / 4) } ?: START_MS

    /** This client gave up on one call after waiting for [afterMs]: note the most recent time, then hold it shorter than it. */
    @Synchronized fun gaveUp(key: String, afterMs: Long) {
        if (afterMs <= 0) return
        gaveUpAfter[key] = afterMs
        val f = file ?: return
        try {
            f.parentFile?.mkdirs()
            AtomicFiles.write(f, json.encodeToString(serializer, gaveUpAfter), durable = false)
        } catch (_: IOException) {
        }
    }

    companion object {
        /** I've never seen a client hold for long when giving up: shorter than the usual client limit (starting at 30 seconds), and enough for the front desk to finish a sentence. */
        const val START_MS = 20_000L
    }
}
