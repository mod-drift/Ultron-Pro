package com.wangzan101.ultronpro.cap.phone.shell

/**
 * launch_app Whether the process can be terminated when cold=true. Ending the process will also clear the app's status on any screen,
 * So as long as it has a task outside the ULTRON-PRO screen (even in the background), it won't end and will start normally.
 */
enum class ColdStart {
    RESTART, WARM, IN_USE;

    companion object {
        fun decide(taskDisplays: List<Int>, agentDisplay: Int, visibleOnMain: Boolean): ColdStart = when {
            visibleOnMain -> IN_USE
            taskDisplays.any { it != agentDisplay } -> WARM
            else -> RESTART
        }
    }
}
