package com.wangzan101.ultronpro.core.screen.uistate


/**
 * One type of screen (mobile phone, web......) A set of verb tools with the same name: the name is '<id>_<Verb>', the parameter structure is the same, and the specified and allowed values are given separately.
 * Those with screens are given one each; When no port is connected, the tool still registers (by name), but it is not provided.
 */
class ScreenFamily(
    /** The ID of the capability, which is also the prefix for the name of this set of tools. */
    val id: String,
    /** This screen reads the prefix of the screen number; If the number cannot identify which screen it belongs to, use it to judge. */
    val snapshotPrefix: String,
    /** The screen reading results show the field "Where it is." */
    val placeKey: String = APP_PLACE,
    /** press_key Keys that can be pressed; null is unlimited. */
    val keys: Set<Int>? = null,
    /** [keys] Explanation given to the model when not allowed. */
    val keysHint: String? = null,
    /** Experience the route, memorize its movements, and replay them. */
    val routable: Boolean = false,
    /** The result in this set is a text-based tool, and the `ultronpro phone` in the sandbox can be modulated. */
    val sandboxCallable: Boolean = false,
    /** Descriptions of these verbs are provided in the screen's own version (prompts/tools/<id>_<Verb>.md), while the rest use shared templates. */
    val ownPrompts: Set<String> = emptySet(),
    /** Instructions (feedback keys) given to the model when nothing is turned on on this screen. */
    val emptyHint: String = "empty_screen",
) {
    /** The tool name for performing the [base] action in this set. */
    fun tool(base: String) = "${id}_$base"

    companion object {
        const val APP_PLACE = "currentApp"
        const val SITE_PLACE = "currentSite"
    }
}

/** A screen connected to the port, provided by the screen capability. */
class Surface(
    val family: ScreenFamily,
    /** The screen reads and moves through it. */
    val screen: ScreenPort,
    /** How to write the app field for confirmation on this screen: No, throw ArgError; if yes, return it in the standard format. */
    val declaredTarget: (String) -> String,
    /** Confirm what the app field for declaration is written on this screen (used in the tool parameter description). */
    val targetNote: String,
    /** The current version of the screen written in the running state (e.g., mobile or desktop version of the webpage); Not null. */
    val mode: (suspend () -> String?)? = null,
) {
    val id: String get() = family.id
}

/**
 * Which screen to operate on: during a single call, the one it is working on (from [enter] to [leave]); No call is made during the most recent successful operation; the first part is at the start of the task.
 * Only used for areas where the screen does not require naming to set default values (confirm, takeover, evidence verification, etc. for stable interfaces); Do not forward any calls. Calls can be nested (actions in page scripts).
 */
class SurfaceFocus(val surfaces: List<Surface>) {
    init {
        require(surfaces.isNotEmpty()) { "need at least one surface" }
    }

    /** The screen I last successfully operated. */
    @Volatile private var settled: Surface = surfaces.first()
    private val acting = ArrayDeque<Surface>()

    val current: Surface get() = synchronized(acting) { acting.lastOrNull() } ?: settled

    operator fun get(id: String): Surface? = surfaces.firstOrNull { it.id == id }

    /** One call starts and acts on the [id] screen; Not the screen or the current one used when not given. */
    fun enter(id: String?) {
        val s = id?.let(::get) ?: current
        synchronized(acting) { acting.addLast(s) }
    }

    /** That call ended; [succeeded] that screen becomes the most recent operation screen; failures do not count. */
    fun leave(succeeded: Boolean) {
        val s = synchronized(acting) { acting.removeLastOrNull() } ?: return
        if (succeeded) settled = s
    }
}
