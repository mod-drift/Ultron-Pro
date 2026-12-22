package com.wangzan101.ultronpro.core.learn.teach

import com.wangzan101.ultronpro.core.learn.skills.PersonalSkill
import kotlinx.coroutines.CancellationException

/**
 * One-time arrangement: sort out skills and write them in for confirmation.
 *
 * If the user abandons this demonstration during the summary period, or has started a new demonstration, he will not write anything - the draft that the model has returned cannot be placed in the pending confirmation.
 * Otherwise, an unclaimed draft will appear in the skill list. The write disk itself is checked again by the caller in the same lock session,
 * Two [current] tests here just showed "no more going down" earlier.
 */
object TeachSummary {
    sealed interface Outcome {
        /** The draft has been written to be confirmed; [byModel] indicates whether the text was written by a model. */
        data class Drafted(val draftId: String, val skill: PersonalSkill, val byModel: Boolean) : Outcome

        /** This demonstration is still there, but no usable draft has been compiled. */
        data object Failed : Outcome

        /** The session has been discarded or replaced with a new one, and nothing has been written. */
        data object Abandoned : Outcome
    }

    /**
     * @param current Is this still a demonstration?
     * @param build Leave it to the model or local machine for sorting
     * @param store is written to be confirmed and recorded in the session; false must be returned when the session is no longer this time
     * @param newId The number of the new draft
     */
    suspend fun run(
        current: () -> Boolean,
        build: suspend () -> TeachDraft.Result?,
        store: (String, TeachDraft.Result) -> Boolean,
        newId: () -> String,
    ): Outcome {
        if (!current()) return Outcome.Abandoned
        val result = try {
            build()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
        if (result == null) return if (current()) Outcome.Failed else Outcome.Abandoned
        if (!current()) return Outcome.Abandoned
        val id = newId()
        val stored = try {
            store(id, result)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            false
        }
        return when {
            stored -> Outcome.Drafted(id, result.skill, result.byModel)
            current() -> Outcome.Failed
            else -> Outcome.Abandoned
        }
    }
}
