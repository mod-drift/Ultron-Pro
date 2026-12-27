package com.wangzan101.ultronpro.chat.ui

import com.wangzan101.ultronpro.memory.RunNotes

/** What the interface can do for the task service; it is implemented by TaskService on the real machine, and is replaced by recording calls in the test. */
interface TaskActions {
    fun start(goal: String, conversationId: String)
    /** The words inserted into its dialogue while the task is in progress; [messageId] is used to follow the direction of this sentence. */
    fun steer(conversationId: String, messageId: String, text: String) = start(text, conversationId)
    /** If the task is in progress, queue the next thing in this dialog; persist it first, and return false if it fails. [startIfIdle] If it is false, just place the order, and do not rush to start the task before the original story. */
    fun enqueueFollowUp(conversationId: String, messageId: String, text: String, startIfIdle: Boolean = true): Boolean {
        start(text, conversationId)
        return true
    }
    /** Cancel a queue that has not yet started; returns false if it has already started. */
    fun cancelFollowUp(conversationId: String, messageId: String): Boolean = false
    /** When you open this conversation, take out the next item listed below it that has no tasks running and start it. */
    fun drainFollowUps(conversationId: String) {}
    fun withdrawSteer(conversationId: String, messageId: String): Boolean = false
    /** In parallel tasks, let the service display the task of this conversation (just display: the external status flow follows it). */
    fun show(conversationId: String) {}

    // The button in the application carries the on-screen dialogue and only acts on the task of that dialogue; it is invalid if it no longer has a task.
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
    /** Switch the sound of the current app for this conversation task (restore/quiet again); it will not move if there is no task. */
    fun togglePipSoundIn(conversationId: String) {}
}

/** The memory and skill prompt buttons on the result card are implemented by memory storage and personal skills on the real machine (reading and writing are in the background thread), and are replaced by record calls in the test. */
interface LearningActions {
    suspend fun undo(token: String): Boolean
    fun viewSkill(draftId: String)
    suspend fun restoreSkill(name: String)
    suspend fun deleteSkill(name: String)
    /** Prompt changed (remove that line after revoking or approving): Save the conversation and notify the interface. */
    suspend fun save(notes: RunNotes)
}
