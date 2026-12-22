package com.wangzan101.ultronpro.core.safety.verify

import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonNames

/**
 * One source of the answer: refers back to an observation in the evidence ledger ([obsId], see [com.wangzan101.ultronpro.core.screen.observation.Observation.id]),
 * No matter what it is (an interface, a page, a file, a piece of command output, a piece of reply).
 * [kind] is the type of observation ([com.wangzan101.ultronpro.core.screen.observation.ObsKind.wire]; in the old record it is screen / web / app_ai / output / fact);
 * [source] is the ability to give it (the old record is not available); where is [place] read (App package name, "web domain name" or web site, command or file), and [title] is the title of the page;
 * [step] is the reading step; [mediaIds] is the screen number saved at that step (not empty).
 */
@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class AnswerSource(
    @JsonNames("entryId") val obsId: Int, val kind: String, val place: String?, val title: String?, val step: Int,
    val mediaIds: List<Int> = emptyList(), val source: String? = null,
)

/** The source of the answer is found in the code, not written in the model: the few observations in the evidence ledger that match the facts of the answer. */
object AnswerSources {
    /** At most, this many places are listed. */
    const val MAX = 6

    /**
     * [media] is the screen number saved in each step (step → number). List these observations when there are valid facts in your answer;
     * There is no truth in the answer ( "Bluetooth opened"), and this is where the answer is. Nothing is read out of date.
     */
    fun of(ledger: EvidenceLedger, goal: String, answer: String, media: Map<Int, List<Int>>): List<AnswerSource> {
        val hits = ledger.supporting(goal, answer).ifEmpty { listOfNotNull(ledger.all.lastOrNull()) }
        return hits.map { AnswerSource(it.id, it.kind.wire, it.where, it.title, it.step, media[it.step].orEmpty(), it.source) }
            .takeLast(MAX)
    }
}
