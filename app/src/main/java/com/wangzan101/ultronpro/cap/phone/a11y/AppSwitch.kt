package com.wangzan101.ultronpro.cap.phone.a11y

/** If the front desk switches to another bag, does that count as being "cut off"? */
internal object AppSwitch {
    /** [byTarget]: The new frontend is opened by the target app's own tasks (such as sharing to another app), and the wording should not be treated as interruption. */
    data class Switch(val packageName: String, val byTarget: Boolean)

    /**
     * Not considered to be cut off: system selector, file/photo selector, permission box ([partOfTask]), and target apps within their own tasks
     * Open the system settings page ([settingsPage], such as the city selection page provided by system settings). Other apps within the target task
     * (including pre-installed browsers and app stores) are still reported but marked as byTarget.
     * [sameTask] Only checks when the package name differs and the package is not a selector.
     * When the package name is the same, only [otherCopy]] is checked: If the same app has two copies (alternate account and work profile), and the top one is replaced with the non-target one, it is also considered to be taken away.
     */
    fun switchedTo(
        target: String?,
        current: String?,
        sameTask: () -> Boolean,
        partOfTask: Set<String>,
        settingsPage: (String) -> Boolean,
        otherCopy: () -> Boolean = { false },
    ): Switch? {
        if (target != null && current == target) return if (otherCopy()) Switch(current, byTarget = false) else null
        if (target == null || current == null || current in partOfTask) return null
        if (!sameTask()) return Switch(current, byTarget = false)
        return if (settingsPage(current)) null else Switch(current, byTarget = true)
    }
}
