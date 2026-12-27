package com.wangzan101.ultronpro.core.screen.map

import java.security.MessageDigest
import kotlinx.serialization.Serializable

/** Where did the image take with one action: changed screen / status changed on the same screen / didn't change / jumped to another app / unknown. */
enum class TransitionEffect { NAVIGATED, STATE_CHANGED, NONE, LEFT_APP, UNKNOWN }

/**
 * One click navigation edge: On a certain screen, tap [action] (target element [[target]) → to the [to] screen.
 * [count] Passed several times, [[offTrack] Didn't reach the expected number of times. Deduplicate the same edge [key].
 */
@Serializable
data class Transition(
    val action: String,
    val target: String?,
    val effect: TransitionEffect,
    val to: String?,
    val count: Int = 0,
    val offTrack: Int = 0,
) {
    /** Deduplicate key: The same (action, target, effect, which screen to reach) is one edge; count of attempts and off-the-rail is counted separately. */
    fun key(): String = "$action\u0000${target ?: ""}\u0000${effect.name}\u0000${to ?: ""}"
}

/**
 * A structure page (screen). Identity is anchored by the skeleton [anchors] self-description; The name/level field is left blank in this page for later reference.
 * The [transitions] key is [Transition.key], and the value is this edge.
 */
@Serializable
data class ScreenNode(
    val id: String,
    val app: String,
    val name: String = "",
    val anchors: Map<String, Int> = emptyMap(),
    val levels: Map<String, Int> = emptyMap(),
    val transitions: Map<String, Transition> = emptyMap(),
    val visits: Int = 0,
    val status: String = "provisional",
)

/** Deterministic screen ID: Same (app, skeleton signature) always the same ID, can be rebuilt as a whole byte-byte identical. */
object ScreenId {
    fun of(app: String, signature: String): String {
        val bytes = MessageDigest.getInstance("SHA-256")
            .digest((app + "\u0000" + signature).toByteArray(Charsets.UTF_8))
        return bytes.take(8).joinToString("") { "%02x".format(it.toInt() and 0xff) }
    }

    /** Skeleton anchor signature: Stabilizes skeleton text after deduplication, sorting, and concatenation. Mapping and self-inspection share the same caliber. */
    fun signature(texts: List<String>): String = texts.distinct().sorted().joinToString("\u0000")
}
