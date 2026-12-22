package com.wangzan101.ultronpro.core.remote

import com.wangzan101.ultronpro.core.workspace.AtomicFiles
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import java.io.File
import java.io.IOException

/**
 * The maximum length of time the phone can hold a call to another AI without replying (waiting for a reply from ULTRON-PRO, waiting for important new developments): determined by the phone, and learned according to the actual conditions of each client.
 * Each client has different upper limits for one call, and its model is not known, so the other party is not allowed to guess: use [START_MS] when giving up without seeing it;
 * I saw it give up when the connection was shut down, then I swung to the former 3/4, leaving a balance of the network and forwarding
 * Next time read from Cursor. It is recorded in [file], so there is no need to learn it again when changing processes; when [file] is null, it is only recorded in the memory.
 */
class ClientHolds(private val file: File? = null) {
    private val json = Json { ignoreUnknownKeys = true }
    private val serializer = MapSerializer(String.serializer(), Long.serializer())
    private val gaveUpAfter: MutableMap<String, Long> by lazy {
        file?.takeIf { it.isFile }?.let { runCatching { json.decodeFromString(serializer, it.readText()).toMutableMap() }.getOrNull() } ?: mutableMapOf()
    }

    /** How long can this client (who [key] recognizes) hold a call at most. */
    @Synchronized fun holdMs(key: String): Long = gaveUpAfter[key]?.let { minOf(START_MS, it * 3 / 4) } ?: START_MS

    /** This client gave up on a call to wait [afterMs]: note the most recent one, and the next one will be shorter than it. */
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
        /** I have never seen how long a client lasts before giving up: it is shorter than the upper limit of common clients (starting from 30 seconds), and it is enough for the front desk to finish a sentence. */
        const val START_MS = 20_000L
    }
}
