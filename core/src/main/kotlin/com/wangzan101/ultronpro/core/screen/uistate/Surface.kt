package com.wangzan101.ultronpro.core.screen.uistate


/**
 * A screen.(Cell phones, web pages...)A set of verbs for the same name:Name is... `<id>_<verbs>`,Parameter Structure Same,Description is given separately from the permitted value.
 * One copy will be given for each ability with a screen; when the port is not connected, the tool will still be registered (you can find it by name), but it will not be provided.
 */
class ScreenFamily(
    /** The id of the ability is also the prefix of the name of this set of tools. */
    val id: String,
    /** The prefix for reading the screen number of this screen; when the number cannot be recognized as to which screen it belongs to, press it. */
    val snapshotPrefix: String,
    /** The screen results show the fields "where" in the text. */
    val placeKey: String = APP_PLACE,
    /** press_key keys that can be pressed; null is not limited. */
    val keys: Set<Int>? = null,
    /** [keys] Description given to the model when not allowed. */
    val keysHint: String? = null,
    /** The experience path records its actions and replays them. */
    val routable: Boolean = false,
    /** The result in this set is a text tool, which can be adjusted by `ultronpro phone` in the sandbox. */
    val sandboxCallable: Boolean = false,
    /** The verbs are described in one of the screens (prompts/tools/<id>_K3KT.md) and the rest in a common template. */
    val ownPrompts: Set<String> = emptySet(),
    /** Instructions for the model when nothing is opened on this screen (feedback button). */
    val emptyHint: String = "empty_screen",
) {
    /** The name of the tool in this set that performs the [base] action. */
    fun tool(base: String) = "${id}_$base"

    companion object {
        const val APP_PLACE = "currentApp"
        const val SITE_PLACE = "currentSite"
    }
}

/** A screen connected to the port, provided by the screen capability. */
class Surface(
    val family: ScreenFamily,
    /** The screen reading and actions of this screen pass through it. */
    val screen: ScreenPort,
    /** Confirm how to write the declared app field on this screen: if not, throw ArgError, if yes, return the standard writing method. */
    val declaredTarget: (String) -> String,
    /** Confirm what the declared app field is written on this screen (used in the tool parameter description). */
    val targetNote: String,
    /** The current version of this screen written in the running status (such as the mobile version or computer version of the web page); if not, it is null. */
    val mode: (suspend () -> String?)? = null,
) {
    val id: String get() = family.id
}

/**
 * Which screen is being operated: when a call is in progress, it is the screen it works on ([enter] to [leave]); when there is no call in progress, it is the screen that was last successfully operated, and when the task starts, it is the first screen.
 * Only used to take the default value where the screen is not named (confirmation, takeover, verification of evidence, etc. interface stability); no calls are forwarded. Calls can be nested (actions in page scripts).
 */
class SurfaceFocus(val surfaces: List<Surface>) {
    init {
        require(surfaces.isNotEmpty()) { "need at least one surface" }
    }

    /** The screen that was last successfully operated. */
    @Volatile private var settled: Surface = surfaces.first()
    private val acting = ArrayDeque<Surface>()

    val current: Surface get() = synchronized(acting) { acting.lastOrNull() } ?: settled

    operator fun get(id: String): Surface? = surfaces.firstOrNull { it.id == id }

    /** When a call is started, it will be used on the [id] screen; if it is not a screen or is not specified, the current screen will be used. */
    fun enter(id: String?) {
        val s = id?.let(::get) ?: current
        synchronized(acting) { acting.addLast(s) }
    }

    /** When the call ends; [succeeded], its screen becomes the most recently operated screen, and the failed one is not counted. */
    fun leave(succeeded: Boolean) {
        val s = synchronized(acting) { acting.removeLastOrNull() } ?: return
        if (succeeded) settled = s
    }
}
