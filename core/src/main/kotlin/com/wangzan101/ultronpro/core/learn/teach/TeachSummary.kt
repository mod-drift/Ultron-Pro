package com.wangzan101.ultronpro.core.learn.teach

import com.wangzan101.ultronpro.core.learn.skills.PersonalSkill
import kotlinx.coroutines.CancellationException

/**
 * One-time organized arrangement: organize skills and write them down to be confirmed.
 *
 * If a user discards this demonstration during the summary period or has already started a new one, they write nothing—the draft that has already returned from the model cannot be placed in the pending confirmation list.
 * Otherwise, an unclaimed draft will appear in the skill list. The disk itself is verified again by the caller within the same lock,
 * The two [current] checks here only detect "no need to go further" a bit earlier (model calls are also an expense).
 */
object TeachSummary {
    sealed interface Outcome {
        /** The draft was written to be pending confirmation; [byModel] Indicates whether the main text was written by the model. */
        data class Drafted(val draftId: String, val skill: PersonalSkill, val byModel: Boolean) : Outcome

        /** This demonstration is still there, but no practical draft has been organized. */
        data object Failed : Outcome

        /** The session has been discarded or replaced with a new one, with nothing written down. */
        data object Abandoned : Outcome
    }

    /**
     * @param current is still this demonstration
     * @param Build is left to the model or local organization
     * @param store writes to be confirmed and records it in the session; False must be returned when the session is no longer this time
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
