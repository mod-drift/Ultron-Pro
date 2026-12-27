package com.wangzan101.ultronpro.core.frontdesk

/** A report for the front desk is: [event] is a change in the backend task, and [title] is the short name given to this task when assigning an order. */
data class DeskReport(val event: DeskEvent, val title: String)

/**
 * At this moment, I followed the front desk entry (chat page, voice call, phone ......), and presented my report in my own manner.
 * Returning false means the entry point is offline and no explanation is given; When interrupted by a user halfway through, he threw [kotlinx.coroutines.CancellationException].
 */
interface DeskSurface {
    suspend fun deliver(report: DeskReport): Boolean
}

/** A backup plan when there is no entry point online: write back to this session, send notifications, and the app layer implements this. */
interface DeskSink {
    suspend fun record(conversationId: String, report: DeskReport)
}
