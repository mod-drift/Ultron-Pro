package com.wangzan101.ultronpro.core.screen.visual

import com.wangzan101.ultronpro.core.prompt.Feedback
import com.wangzan101.ultronpro.core.tool.RECALL_KEEP
import com.wangzan101.ultronpro.core.tool.ToolExecution
import com.wangzan101.ultronpro.core.tool.refExpired
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** The most recent [RECALL_KEEP] screen reads are for view_past_screens to review; no pictures are left on protected pages and payment pages. */
internal class Recall(val id: Int, val step: Int, val app: String?, val png: ByteArray?, val elementsText: String)

/**
 * Screen numbers and review shared by several screens: screenshotId is counted upwards in a task, and view_past_screens can be found no matter which screen it is.
 * [step] is the wheel of this call ( "N Step" of the cycle) and looks back at step in the log.
 */
internal class Shots {
    var step = 0
    var lastId = 0
        private set
    val recalls = ArrayDeque<Recall>()

    fun next(): Int = ++lastId

    fun remember(r: Recall) {
        recalls.addLast(r)
        while (recalls.size > RECALL_KEEP) recalls.removeFirst()
    }

    /**
     * Treat the screenshotId of the screen as snapshotId (this is often done when looking at pictures): the screen number is only used for review, not for clicking.
     * The screen reading number is never a pure number. It is a mistake if it is a pure number and does not exceed the screen number that has been sent. Please tell the truth which one should be used.
     */
    fun idAsSnapshot(o: JsonObject): ToolExecution? {
        val p = o["snapshotId"] as? JsonPrimitive ?: return null
        val n = p.content.trim().toIntOrNull() ?: return null
        if (n < 1 || n > lastId) return null
        return refExpired(Feedback.format("screenshot_id_as_snapshot", "id" to n), "screenshot_id")
    }
}
