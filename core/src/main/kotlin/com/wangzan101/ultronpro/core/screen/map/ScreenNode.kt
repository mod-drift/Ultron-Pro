package com.wangzan101.ultronpro.core.screen.map

import java.security.MessageDigest
import kotlinx.serialization.Serializable

/** Where does one action take the picture: changed the screen / changed the status of the same screen / did not change / jumped to another app / unknown. */
enum class TransitionEffect { NAVIGATED, STATE_CHANGED, NONE, LEFT_APP, UNKNOWN }

/**
 * A click navigation edge: click [action] (target element [target]) on a certain screen → go to the [to] screen.
 * [count] How many times has it been passed, [offTrack] has been clicked less than expected how many times. The same edge is removed by [key].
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
    /** De-duplication key: The same (action, target, effect, which screen to go to) is an edge, and the number of times/deviation will be counted separately. */
    fun key(): String = "$action\u0000${target ?: ""}\u0000${effect.name}\u0000${to ?: ""}"
}

/**
 * A structure page (screen). The identity is self-describing by skeleton anchors [anchors]; the name/level field is left blank in this version for later marking.
 * The [transitions] key is [Transition.key] and the value is the edge.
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

/** Deterministic screen id: the same (app, skeleton signature) is always the same id, and can be reconstructed as a whole and byte-by-byte identical. */
object ScreenId {
    fun of(app: String, signature: String): String {
        val bytes = MessageDigest.getInstance("SHA-256")
            .digest((app + "\u0000" + signature).toByteArray(Charsets.UTF_8))
        return bytes.take(8).joinToString("") { "%02x".format(it.toInt() and 0xff) }
    }

    /** Skeleton anchor signature: Stabilize the skeleton text and then sort and splice it after deduplication. Mapping and self-testing share the same caliber. */
    fun signature(texts: List<String>): String = texts.distinct().sorted().joinToString("\u0000")
}
