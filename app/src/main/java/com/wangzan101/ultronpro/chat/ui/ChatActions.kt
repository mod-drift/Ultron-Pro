package com.wangzan101.ultronpro.chat.ui

import com.wangzan101.ultronpro.memory.RunNotes

/** What the interface can do for the task service; it is implemented by TaskService on the real machine, and is replaced with record calls in the test. */
interface TaskActions {
    fun start(goal: String, conversationId: String)
    /** The words inserted in its dialogue while the task is in progress; [messageId] is used to follow the destination of this sentence. */
    fun steer(conversationId: String, messageId: String, text: String) = start(text, conversationId)
    /** When the task is in progress, queue the next thing in this conversation; persist it first, and return false if it fails. [startIfIdle] If false, only place the order and do not start before the original task. */
    fun enqueueFollowUp(conversationId: String, messageId: String, text: String, startIfIdle: Boolean = true): Boolean {
        start(text, conversationId)
        return true
    }
    /** Cancel a queue that has not started yet; return false if it has started. */
    fun cancelFollowUp(conversationId: String, messageId: String): Boolean = false
    /** When opening this conversation, take out the next thing listed below it and there is no task running and start it. */
    fun drainFollowUps(conversationId: String) {}
    fun withdrawSteer(conversationId: String, messageId: String): Boolean = false
    /** When running parallel tasks, let the service display the task of this conversation (just display: the external status flow follows it). */
    fun show(conversationId: String) {}

    // The buttons in the application carry the dialogue on screen and serve only the task of the dialogue; they are no longer valid without the task.
    fun cancelIn(conversationId: String)
    fun resumeIn(conversationId: String)
    fun takeOverIn(conversationId: String)
    fun handBackIn(conversationId: String)
    fun finishedMyselfIn(conversationId: String)
    fun skipIn(conversationId: String)
    fun answerIn(conversationId: String, text: String)
    /** [key] is the declaration to which the card belongs. */
    fun approveIn(conversationId: String, key: Int)
    fun declineIn(conversationId: String, key: Int)
    /** Agree, and no more questions will be asked about similar tasks in this task; the default is the same as [approveIn]. */
    fun approveForTaskIn(conversationId: String, key: Int) = approveIn(conversationId, key)
    /** Switch the sound of the current App for this dialogue task (restore/quiet again); it will not move if there is no task. */
    fun togglePipSoundIn(conversationId: String) {}
}

/** The button for memory and skill prompts on the result card; on the real machine, it is implemented by memory storage and personal skills (reading and writing are in the background thread), and in the test, it is replaced by a record call. */
interface LearningActions {
    suspend fun undo(token: String): Boolean
    fun viewSkill(draftId: String)
    suspend fun restoreSkill(name: String)
    suspend fun deleteSkill(name: String)
    /** The prompt has been changed (remove that line after revoking or approving): Save the conversation and notify the interface. */
    suspend fun save(notes: RunNotes)
}
