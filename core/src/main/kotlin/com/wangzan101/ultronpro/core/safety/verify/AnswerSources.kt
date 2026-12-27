package com.wangzan101.ultronpro.core.safety.verify

import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonNames

/**
 * One source of the response: pointing back to an observation in the evidence ledger ([obsId], see [com.wangzan101.ultronpro.core.screen.observation.Observation.id]),
 * No matter what it is (an interface, a page, a file, a command output, a reply).
 * [kind] is the type of observation ([com.wangzan101.ultronpro.core.screen.observation.ObsKind.wire]; In old records, it was screen / web / app_ai / output / fact);
 * [source] is the ability to grant it (not in the old record); [place] is where it is read (App package name, "Website Domain" or URL, command or file), [title] is the title of that page itself;
 * [step] is at which step it is read; [mediaIds] is the screen number saved in that step (not empty).
 */
@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class AnswerSource(
    @JsonNames("entryId") val obsId: Int, val kind: String, val place: String?, val title: String?, val step: Int,
    val mediaIds: List<Int> = emptyList(), val source: String? = null,
)

/** The source of the answer is found by code, not written by the model: the few observations in the evidence ledger that match the facts in the answers. */
object AnswerSources {
    /** At most, this many places are listed. */
    const val MAX = 6

    /**
     * [media] is the screen number saved at each step (step → number). List these observations when the answer contains relevant facts;
     * When there are no valid facts in the answer ('Bluetooth turned on'), use the last observation point, which is where the answer states the result. Nothing has been read before, and time is empty.
     */
    fun of(ledger: EvidenceLedger, goal: String, answer: String, media: Map<Int, List<Int>>): List<AnswerSource> {
        val hits = ledger.supporting(goal, answer).ifEmpty { listOfNotNull(ledger.all.lastOrNull()) }
        return hits.map { AnswerSource(it.id, it.kind.wire, it.where, it.title, it.step, media[it.step].orEmpty(), it.source) }
            .takeLast(MAX)
    }
}
