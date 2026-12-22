package com.wangzan101.ultronpro.core.cap.phone

/**
 * When system commands are used to do things that special tools do (click, slide, type, press keys, open apps), the results will remind you to switch back to that tool: special tools are done on the screen of ULTRON-PRO,
 * The effect will be verified after completion, but the input sent by the shell will not be verified. The first time you are reminded, it will still be executed; after this task is reminded, commands to do these types of things will not be executed.
 * Only reply to that reminder ([refuses]). Sharing text using the shell will never be executed, pointing to the tool for sharing text. Commands such as checking status and reading settings are not affected.
 *
 * Typing ([Purpose.Type]) exception: In the hidden input box of self-drawn interfaces such as Flutter/WebView, accessible node actions cannot be written in, only shell `input text`
 * Can be written; typing itself is also the safest and can be read back for verification, so multiple executions are allowed and will not be rejected due to [steered] (#371).
 */
internal object CommandSteer {
    enum class Purpose(val feedbackKey: String) {
        Gesture("system_command.use_tap"), Type("system_command.use_type"), Key("system_command.use_key"), Launch("system_command.use_launch"),
        Share("system_command.use_share"),
    }

    /** The command of [purpose] will not be executed this time: sharing will not be executed; the rest will not be executed after this task has been reminded ([steered]) - the exception is typing ([Type]), multiple times are allowed. */
    fun refuses(purpose: Purpose?, steered: Boolean): Boolean =
        purpose == Purpose.Share || (purpose != null && purpose != Purpose.Type && steered)

    /** Sub-commands for each `input …` segment of the command (with input source and -d screen number in front). */
    private val INPUT = Regex("""(?:^|[;&|(\s])input\s+(?:(?:touchscreen|touchpad|keyboard|mouse|stylus|trackball|dpad|gamepad|joystick|rotaryencoder|touchnavigation)\s+)?(?:-d\s+\S+\s+)?([a-z]+)""")
    private val LAUNCH = Regex("""(?:^|[;&|(\s])(?:am\s+(?:start|start-activity)\b|cmd\s+activity\s+start(?:-activity)?\b|monkey\s+(?:.*\s)?-p\s)""")
    private val GESTURES = setOf("tap", "swipe", "draganddrop", "motionevent", "press", "roll")
    /** Start sharing: write all actions (android.intent.action.SEND) or just write -a SEND. */
    private val SHARE = Regex("""(?:android\.intent\.action\.SEND|-a\s+["']?SEND)(?![A-Za-z_])""")
    /** Sharing is a file (with STREAM): the tool for sharing text cannot be used, and it will be counted as a normal startup. */
    private const val STREAM = "android.intent.extra.STREAM"

    /**
     * What type of specialized tool the command is emulating; neither is null. When typing and clicking are in the same command, they are counted as typing (what I want to talk about is what to use when typing);
     * Share text first: it will never be executed.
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
