package com.wangzan101.ultronpro.core.safety.verify

import com.wangzan101.ultronpro.core.model.Author
import com.wangzan101.ultronpro.core.screen.observation.ObsKind
import com.wangzan101.ultronpro.core.screen.observation.Observation
import com.wangzan101.ultronpro.core.model.ChatModel
import com.wangzan101.ultronpro.core.model.Message
import com.wangzan101.ultronpro.core.model.ModelJson
import com.wangzan101.ultronpro.core.model.ModelJson.field
import com.wangzan101.ultronpro.core.model.Part
import com.wangzan101.ultronpro.core.model.Role
import com.wangzan101.ultronpro.core.prompt.Prompts
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import com.wangzan101.ultronpro.core.screen.vision.ImageOps
import com.wangzan101.ultronpro.core.screen.vision.ModelImage

/**
 * Standards for comparison during verification: [items] are facts that should be visible after completion; [kind] is read / irreversible (having done things that cannot be recovered, such as sending, submitting, placing an order, deleting, and paying).
 * [fallback] means that there is no separate standard, and [items] is just the original user's word itself (this is the way the task path goes, and no other model is used to column).
 */
data class Criteria(val items: List<String>, val kind: String, val fallback: Boolean) {
    companion object {
        /** The criterion used for the task path: the user’s original words themselves. */
        fun of(goal: String, irreversible: Boolean) = Criteria(listOf(goal), if (irreversible) "irreversible" else "read", fallback = true)
    }
}

enum class Verdict(val wire: String) { Pass("pass"), Fail("fail"), CannotVerify("cannot_verify") }

/** A standard check result; [status] is met / unmet / unknown, [quote] is the original screen text that supports it. */
data class CriterionCheck(val criterion: String, val status: String, val quote: String?)

/**
 * [groundedBy] is "image": only the status on the screen (citations without numbers) cannot be found in the textual evidence, which will be passed by the verifier who has seen the screenshot;
 * In the running record, it is distinguished from the pass verified by text. [notFound] is an answer that is not found in any source of evidence.
 */
data class Verification(
    val verdict: Verdict,
    val checks: List<CriterionCheck>,
    val reason: String,
    val groundedBy: String? = null,
    val notFound: List<String> = emptyList(),
) {
    /** Criteria not met; use the reason given when the validator fails but does not indicate which one. */
    val unmet: List<String>
        get() = checks.filter { it.status == "unmet" }.map { it.criterion }.ifEmpty { if (verdict == Verdict.Fail) listOf(reason) else emptyList() }
}

/**
 * Evidence handed to the verifier. [fresh] is to take a fresh look at the capability you are using recently after answering ([com.wangzan101.ultronpro.core.capability.Capability.freshLook]:
 * Interface status, the beginning of the web page text...), [freshImage] is the picture at the same time (only available when attaching pictures);
 * [ledger] is all the observations read in this task (evidence ledger, see [EvidenceLedger]; when checking, select relevant entries according to the answers),
 * [actions] is a streamlined list of actions ( "step 3 tap (search) effective").
 * [protected] means that the current page is protected from screenshots. [appOpened] is false, indicating that the app has not been successfully opened in this task.
 */
class Evidence(
    val fresh: List<Observation>,
    val freshImage: ByteArray?,
    val ledger: EvidenceLedger,
    val actions: List<String>,
    val protected: Boolean,
    val appOpened: Boolean = true,
    /** The ending of each takeover does not roll out with the action list (skipping or timeout indicates that the user has not processed it). */
    val takeovers: List<String> = emptyList(),
    /** Facts given by the user: memory retrieval results, answers to questions in this task. */
    val userFacts: List<String> = emptyList(),
    /** Run the clock: verify the moment and time zone. The answer is closely linked to the date of Sunday, which is checked against it (see [Grounding.check]). */
    val nowMs: Long = System.currentTimeMillis(),
    val zone: java.time.ZoneId = java.time.ZoneId.systemDefault(),
) {
    /** The date the clock is running on. */
    val today: java.time.LocalDate get() = java.time.Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate()

    /** Take another look at the text you read, and observe each paragraph. */
    val freshText: String get() = fresh.joinToString("\n") { it.text }

    /** Did not open the App, nor read any interface, web page or command output: the answer can only be based on conversation or common sense, and there is no reference material. */
    val nothingRead: Boolean get() = !appOpened && !protected && freshText.isBlank() && ledger.isEmpty && userFacts.isEmpty()

    /** The original text of certain types of observations in the ledger, in the order they are read (see what is recorded in the ledger). */
    fun read(vararg kinds: ObsKind): List<String> = ledger.all.filter { it.kind in kinds }.map { it.text }

    /** Can compare the entire text of the answer, read one at a time: a second glance, the selected entry [chosen] (full text) in the ledger, each fact given by the user. */
    fun sources(chosen: List<Observation>): List<String> =
        (listOf(freshText) + chosen.map { it.text } + userFacts).filter { it.isNotBlank() }
}

/**
 * Independent verification before the final answer is handed over (only ask it if you have done something irreversible or external, or if the literal verification is inconsistent, see AnswerReview): a new model call, without tools, without the history of the working model, only looking at the goals, standards, answers and evidence.
 * When there are screenshots and a visual model is provided, use [visionModel] and attach pictures, otherwise use [textModel].
 * Division of labor: The code bottom line ([Grounding]) only verifies the literal text - the model passes but the specific facts in the answer (citations, numbers with units, numbers, dates) cannot be found in the evidence text
 * → cannot_verify; Attached is a screenshot, but the only thing I can’t find is the status on the screen → pass, marked as verification by looking at the picture. Does a value belong to the thing mentioned in the answer?
 * (Which page, which product, which row) is determined by the verification model: the ledger entry handed to it is an excerpt ([EvidenceLedger.excerpt]), with the source.
 * Error, reply cannot be parsed → cannot_verify; the timeout is relaxed according to the amount of evidence ([timeoutMs]), after the timeout, the evidence is streamlined and asked again, and it cannot_verify until it still times out.
 * The task ([Evidence.nothingRead]) which was not read at all had no material to compare with, and did not do this in the background, but only told the verification that it had not read any material and that it was for it to judge whether the answer was relevant.
 */
class Verifier(
    private val textModel: ChatModel,
    private val visionModel: ChatModel?,
    /** The screenshot is sent according to the unified encoding of [ModelImage]; when it is empty, the screenshot is sent as it is. */
    private val ops: ImageOps? = null,
) {
    /** It is only worth attaching the picture if you have a visual model. */
    val wantsImage: Boolean get() = visionModel != null

    /**
     * [earlierGoals] is a statement made by several users in previous rounds of this conversation (only the user's original words, nothing in the working model), and is used to understand the point of reference when asking questions.
     * Goals, answers, screen readings, and action lists are all untrustworthy materials. They are compiled into a JSON object and sent out. The line breaks in it cannot forge new paragraphs.
     */
    suspend fun verify(goal: String, criteria: Criteria, answer: String, evidence: Evidence, earlierGoals: List<String> = emptyList()): Verification {
        val chosen = evidence.ledger.forAnswer(goal, answer)
        val reads = evidence.sources(chosen)
        if (evidence.protected && reads.isEmpty()) return cannot("The result pages are protected by the system screen. They can't see the image. They can't verify it")
        val image = evidence.freshImage?.takeIf { visionModel != null && !evidence.protected }
        val model = if (image != null) visionModel!! else textModel
        val v = when (val first = ask(model, goal, criteria, answer, evidence, chosen, EvidenceLedger.EXCERPT_CHARS, earlierGoals, image)) {
            is Asked.Done -> first.v
            is Asked.Failed -> return cannot(first.reason)
            // Long, long missions with evidence can easily be timed out: streamline and ask again
            Asked.TimedOut -> when (val second = ask(model, goal, criteria, answer, trimmed(evidence), chosen, TRIM_EXCERPT_CHARS, earlierGoals, image)) {
                is Asked.Done -> second.v
                is Asked.Failed -> return cannot(second.reason)
                Asked.TimedOut -> return cannot("Verification timeout")
            }
        }
        return when (v.verdict) {
            Verdict.Pass -> when {
                // No rule-by-line checkup for every standard
                v.checks.size < criteria.items.size -> v.copy(verdict = Verdict.CannotVerify, reason = NOT_EVERY_CRITERION)
                evidence.nothingRead -> v
                else -> backstop(v, goal, answer, reads, imageSent = image != null, evidence.today)
            }
            // Then the question above was not standardised, but rather, fail was unreliable against the words of the "no end" and "no end"
            Verdict.Fail -> if (criteria.fallback && earlierGoals.isNotEmpty()) v.copy(verdict = Verdict.CannotVerify, reason = FOLLOW_UP_UNCLEAR)
                else if (v.reason.isBlank()) v.copy(reason = FAIL_WITHOUT_REASON) else v
            Verdict.CannotVerify -> v
        }
    }

    private fun cannot(reason: String) = Verification(Verdict.CannotVerify, emptyList(), reason)

    private sealed interface Asked {
        class Done(val v: Verification) : Asked
        class Failed(val reason: String) : Asked
        data object TimedOut : Asked
    }

    private suspend fun ask(
        model: ChatModel, goal: String, criteria: Criteria, answer: String, evidence: Evidence, chosen: List<Observation>, budget: Int,
        earlierGoals: List<String>, image: ByteArray?,
    ): Asked {
        val body = request(goal, criteria, answer, evidence, excerpts(goal, answer, chosen, budget, evidence.today), earlierGoals)
        val parts = listOfNotNull(Part.Text(body), image?.let { ModelImage.part(it, ops) })
        var unparsed = false
        return try {
            withTimeoutOrNull(timeoutMs(body.length, if (image != null) 1 else 0)) {
                // Reply to error resolution; ask again when read, only JSON; not yet
                ModelJson.completeParsed(model, PROMPT, listOf(Message(Role.User, parts, Author.UltronPro)), ::parse).also { unparsed = it == null }
            }?.let { Asked.Done(it) } ?: if (unparsed) Asked.Failed("The checker's response cannot be deciphered") else Asked.TimedOut
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Asked.Failed("Error with verification: ${e.message ?: e::class.simpleName}")
        }
    }

    /** Streamlined evidence for re-questioning after timeout: the current screen and screenshots are retained, only the most recent actions are retained, and each paragraph is truncated; excerpts of ledger entries are subject to a smaller word limit ([TRIM_EXCERPT_CHARS]). */
    private fun trimmed(e: Evidence) = Evidence(
        trimmedFresh(e.fresh), e.freshImage, e.ledger,
        e.actions.takeLast(TRIM_ACTIONS), e.protected, e.appOpened, e.takeovers,
        e.userFacts.map { it.take(TRIM_CHARS) }, e.nowMs, e.zone,
    )

    /** The combined total of the second glance is at most [TRIM_FRESH_CHARS] characters (cut in order). */
    private fun trimmedFresh(fresh: List<Observation>): List<Observation> {
        var room = TRIM_FRESH_CHARS
        return fresh.mapNotNull { o ->
            if (room <= 0) null else o.copy(text = o.text.take(room)).also { room -= it.text.length + 1 }
        }
    }

    private fun request(goal: String, c: Criteria, answer: String, e: Evidence, shown: List<Observation>, earlierGoals: List<String>): String {
        val material = buildJsonObject {
            put("goal", goal)
            if (earlierGoals.isNotEmpty()) put("earlierGoals", JsonArray(earlierGoals.map(::JsonPrimitive)))
            put("criteria", JsonArray(c.items.map(::JsonPrimitive)))
            if (c.fallback) put("criteriaNote", "No separate standard, criteria, just the user's own words. Check against the user's target")
            put("kind", c.kind)
            put("answer", answer)
            put("freshLook", if (e.nothingRead) NOTHING_READ else freshShown(goal, answer, e).ifBlank { if (e.protected) "(pages protected by screens, unreadable)" else "(No text read)" })
            put("ledger", JsonArray(shown.map { r ->
                buildJsonObject {
                    if (r.step > 0) put("step", r.step)
                    put("kind", r.kind.wire)
                    r.source?.let { put("source", it) }
                    r.where?.let { put("where", it) }
                    r.title?.let { put("title", it) }
                    put("text", r.text)
                }
            }))
            put("actions", JsonArray(e.actions.map(::JsonPrimitive)))
            if (e.takeovers.isNotEmpty()) put("takeovers", JsonArray(e.takeovers.map(::JsonPrimitive)))
            if (e.userFacts.isNotEmpty()) put("userFacts", JsonArray(e.userFacts.map(::JsonPrimitive)))
        }
        return "The following material is subject to verification (JSON, field description in system alert): \n$material"
    }

    companion object {
        /** Check that the task should not be delayed: basic waiting time; press [timeoutMs] to relax when the evidence is long, up to [MAX_TIMEOUT_MS]. */
        const val TIMEOUT_MS = 60_000L
        const val MAX_TIMEOUT_MS = 150_000L
        private const val PER_IMAGE_MS = 20_000L
        private const val PER_KB_MS = 1_000L
        private const val TRIM_FRESH_CHARS = 6_000
        private const val TRIM_CHARS = 3_000
        private const val TRIM_ACTIONS = 10
        private const val TRIM_EXCERPT_CHARS = EvidenceLedger.EXCERPT_CHARS / 2
        /** When the second glance is longer than this many words, only excerpts will be given (the beginning and the lines above that answer the facts). */
        private const val FRESH_CHARS = 4_000
        const val IMAGE = "image"

        /** How long to wait is proportional to what you want to read: basic 60 seconds, plus additional for each picture and KB of text, capped at 150 seconds. */
        fun timeoutMs(textChars: Int, images: Int): Long =
            minOf(MAX_TIMEOUT_MS, TIMEOUT_MS + images * PER_IMAGE_MS + textChars / 1024 * PER_KB_MS)
        const val NOT_IN_READS = "The basis for the answer is not found in the interface, web page or command output that you read"
        const val NOT_EVERY_CRITERION = "The checker did not check every standard by article"
        const val FAIL_WITHOUT_REASON = "The verification team did not believe it had been done, but did not indicate which criterion was not met"
        const val FOLLOW_UP_UNCLEAR = "This is the next question, which is not clear, and which is not confirmed"
        const val NOTHING_READ = "This mission did not open App, nor did it read anything"
        const val TRUNCATED = "The answer is based on the text that was cut off on the screen (end of ...), only a partial view, not complete verification"
        private val STATUSES = setOf("met", "unmet", "unknown")

        val PROMPT: String by lazy { Prompts.role("verifier") }

        /**
         * Ledger entries handed over to the verification model: each entry is replaced with an excerpt ([EvidenceLedger.excerpt]), and the rows that answer the facts must be left, and no entry is lost.
         * First click on the [EvidenceLedger.EXCERPT_CONTEXT] lines before and after. If the total number of words exceeds [budget], reduce the number of lines before and after. If it exceeds, cut each line to an average share (at least [EvidenceLedger.MIN_EXCERPT] words).
         */
        internal fun excerpts(goal: String, answer: String, chosen: List<Observation>, budget: Int, today: java.time.LocalDate? = null): List<Observation> {
            val hits = chosen.map { Grounding.hitLines(goal, answer, it.text, today) }
            for (ctx in EvidenceLedger.EXCERPT_CONTEXT downTo 0) {
                val ex = chosen.mapIndexed { i, r -> EvidenceLedger.excerpt(r.text, hits[i], ctx) }
                if (ex.sumOf { it.length } <= budget) return chosen.mapIndexed { i, r -> r.copy(text = ex[i]) }
            }
            val cap = maxOf(EvidenceLedger.MIN_EXCERPT, budget / chosen.size.coerceAtLeast(1))
            return chosen.mapIndexed { i, r -> r.copy(text = EvidenceLedger.excerpt(r.text, hits[i], 0, cap)) }
        }

        /** Give it to the person who checks the model to take another look: it is not as it is for a long time, but has longer lines for the beginning and the corresponding answers to the facts. */
        private fun freshShown(goal: String, answer: String, e: Evidence): String {
            val t = e.freshText
            if (t.length <= FRESH_CHARS) return t
            return EvidenceLedger.excerpt(t, Grounding.hitLines(goal, answer, t, e.today), 1, FRESH_CHARS, withHead = true)
        }

        /**
         * The bottom line after passing the model judgment (see [Grounding.check] for rules): only check the literal, not what the value belongs to. When the text does not match: Attached is a screenshot, and the only thing that does not match is the status on the screen (citations without numbers;
         * The citation also requires that the answer has been matched in the text elsewhere). If you have seen the picture, the pass will be counted, and it will be recorded as verification by looking at the picture; the number and date can be written in words, if they do not match, it will be rejected.
         * [today] is the date of the running clock (relative dates are converted according to it, see [Grounding.check]). It is also used for offline recalculation of recorded runs.
         */
        internal fun backstop(v: Verification, goal: String, answer: String, screens: List<String>, imageSent: Boolean, today: java.time.LocalDate? = null): Verification {
            val g = Grounding.check(goal, answer, screens, today)
            val ok = when (g.found) {
                true -> true
                false -> false
                // There is no recordable in the answer, or only a number-to-point, no quote: at least one met quote is on screen
                null -> v.checks.any { it.status == "met" && it.quote != null && Grounding.quoteInReads(it.quote, screens) }
            }
            val missing = g.unmatched.map { it.text }
            val result = when {
                ok -> v
                imageSent && g.unmatched.all { it.visualOnly } && (g.anchored || g.unmatched.none { it.kind == Grounding.Kind.Quote }) ->
                    v.copy(groundedBy = IMAGE, notFound = missing)
                else -> v.copy(verdict = Verdict.CannotVerify, reason = NOT_IN_READS, notFound = missing)
            }
            //Based on the truncated text on the screen (ending with ...): only part of it is seen, and the whole picture cannot be verified
            return if (result.verdict == Verdict.Pass && Grounding.builtOnTruncated(answer, screens)) result.copy(verdict = Verdict.CannotVerify, reason = TRUNCATED) else result
        }

        /**
         * The first readable JSON object in the reply (see [ModelJson]: tolerance of code blocks, words before and after, key name writing); returns null when the conclusion is missing or unknown.
         * If there is a conflict between each conclusion and the general conclusion, the individual conclusions will be counted.
         */
        internal fun parse(text: String): Verification? {
            val obj = ModelJson.firstObject(text) ?: return null
            val verdict = when ((obj.field("verdict", "result", "conclusion") as? JsonPrimitive)?.contentOrNull?.trim()?.lowercase()?.replace('-', '_')?.replace(' ', '_')) {
                "pass", "passed" -> Verdict.Pass
                "fail", "failed" -> Verdict.Fail
                "cannot_verify", "cannotverify", "unknown" -> Verdict.CannotVerify
                else -> return null
            }
            val checks = (obj.field("checks", "criteria_checks", "results") as? JsonArray).orEmpty().mapNotNull { c ->
                val o = c as? JsonObject ?: return@mapNotNull null
                val criterion = (o.field("criterion", "criteria", "item") as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf(String::isNotEmpty) ?: return@mapNotNull null
                val status = (o.field("status", "state") as? JsonPrimitive)?.contentOrNull?.trim()?.lowercase()?.takeIf { it in STATUSES } ?: "unknown"
                val quote = (o.field("quote", "evidence") as? JsonPrimitive)?.takeIf { it.isString }?.content?.takeIf(String::isNotBlank)
                CriterionCheck(criterion, status, quote)
            }
            val reason = (obj.field("reason", "explanation") as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
            val effective = when {
                checks.any { it.status == "unmet" } -> Verdict.Fail
                verdict == Verdict.Pass && checks.any { it.status == "unknown" } -> Verdict.CannotVerify
                else -> verdict
            }
            return Verification(effective, checks, reason)
        }
    }
}

