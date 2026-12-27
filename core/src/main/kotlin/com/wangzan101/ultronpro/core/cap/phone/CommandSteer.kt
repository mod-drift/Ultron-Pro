package com.wangzan101.ultronpro.core.cap.phone

/**
 * When the system commands the task of the specialized tool (tap, swipe, type, press keys, open the app), the result prompts you to switch back to that tool: the dedicated tool does it on the ULTRON-PRO screen,
 * After finishing, the effect will be verified; the input sent by the shell will not be verified. The first time, only remind and carry it out as usual; After this task reminder, if you do not execute any orders for these types of tasks,
 * Only replied with that reminder ([refuses]). Sharing text with the shell is never executed; it points to the tool for sharing text. Commands such as checking status and reading settings are not affected.
 *
 * Typing ([Purpose.Type]) Exception: Hidden input boxes in self-drawn interfaces like Flutter/WebView, where barrier-free node actions cannot be written, only shell `input text`
 * Able to write; Typing itself is also the safest and most read-back-validated, so multiple executions are allowed without rejection due to [steered] (#371).
 */
internal object CommandSteer {
    enum class Purpose(val feedbackKey: String) {
        Gesture("system_command.use_tap"), Type("system_command.use_type"), Key("system_command.use_key"), Launch("system_command.use_launch"),
        Share("system_command.use_share"),
    }

    /** [purpose] commands are not executed this time: sharing is never executed; The rest will not be executed after the task has already been reminded ([[steered]) — typing ([Type]) is an exception, allowing multiple entries. */
    fun refuses(purpose: Purpose?, steered: Boolean): Boolean =
        purpose == Purpose.Share || (purpose != null && purpose != Purpose.Type && steered)

    /** Each subcommand in the command segment `input …` (can be preceded by input source and -d screen number). */
    private val INPUT = Regex("""(?:^|[;&|(\s])input\s+(?:(?:touchscreen|touchpad|keyboard|mouse|stylus|trackball|dpad|gamepad|joystick|rotaryencoder|touchnavigation)\s+)?(?:-d\s+\S+\s+)?([a-z]+)""")
    private val LAUNCH = Regex("""(?:^|[;&|(\s])(?:am\s+(?:start|start-activity)\b|cmd\s+activity\s+start(?:-activity)?\b|monkey\s+(?:.*\s)?-p\s)""")
    private val GESTURES = setOf("tap", "swipe", "draganddrop", "motionevent", "press", "roll")
    /** Starting is sharing: write the action fully (android.intent.action.SEND) or just write -a SEND. */
    private val SHARE = Regex("""(?:android\.intent\.action\.SEND|-a\s+["']?SEND)(?![A-Za-z_])""")
    /** Sharing files (with STREAM): the tool for sharing text can't handle it, so it starts as usual. */
    private const val STREAM = "android.intent.extra.STREAM"

    /**
     * Which type of specialized tool the command is imitating; None of them are null. When typing and tapping are both within the same command, it counts as typing (the point is what to type);
     * Share text is at the top: it never executes.
     */
    fun purpose(command: String): Purpose? {
        val subs = INPUT.findAll(command).map { it.groupValues[1] }.toSet()
        val launches = LAUNCH.containsMatchIn(command)
        return when {
            launches && SHARE.containsMatchIn(command) && STREAM !in command -> Purpose.Share
            "text" in subs -> Purpose.Type
            subs.any { it in GESTURES } -> Purpose.Gesture
            subs.any { it == "keyevent" || it == "keycombination" } -> Purpose.Key
            launches -> Purpose.Launch
            else -> null
        }
    }
}
