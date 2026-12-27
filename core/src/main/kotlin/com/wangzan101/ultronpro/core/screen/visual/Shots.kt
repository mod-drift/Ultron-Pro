package com.wangzan101.ultronpro.core.screen.visual

import com.wangzan101.ultronpro.core.prompt.Feedback
import com.wangzan101.ultronpro.core.tool.RECALL_KEEP
import com.wangzan101.ultronpro.core.tool.ToolExecution
import com.wangzan101.ultronpro.core.tool.refExpired
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** Recently [RECALL_KEEP] second read screen, for view_past_screens review; Protected pages and payment pages do not retain images. */
internal class Recall(val id: Int, val step: Int, val app: String?, val png: ByteArray?, val elementsText: String)

/**
 * Screen numbers and playbacks shared across multiple screens: screenshotId counts up uniformly in a task, view_past_screens can be found on any screen.
 * [step] is the round in which this call occurs (the "Nth step" of the loop). Looking back at the step in the record.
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
     * Treat the screenshotId of the image as a snapshotId (often when viewing the image): the frame number is only for viewing back, not for clicking.
     * Screen reading numbers is never purely numeric; pure numbers that do not exceed the number of images already sent are this kind of error; Truthfully specify which one to use.
     */
    fun idAsSnapshot(o: JsonObject): ToolExecution? {
        val p = o["snapshotId"] as? JsonPrimitive ?: return null
        val n = p.content.trim().toIntOrNull() ?: return null
        if (n < 1 || n > lastId) return null
        return refExpired(Feedback.format("screenshot_id_as_snapshot", "id" to n), "screenshot_id")
    }
}
