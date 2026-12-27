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
 * The standard used for verification is: [items] are facts that should be visible after completion; [kind] is read/irreversible (actions that cannot be retrieved from sending, submitting, ordering, deleting, or paying).
 * [fallback] indicates no additional criteria; [items] is just the user's original speech (always this is the case on the task path, no additional model call is needed to list it).
 */
data class Criteria(val items: List<String>, val kind: String, val fallback: Boolean) {
    companion object {
        /** The standard for task paths: the user's original speech itself. */
        fun of(goal: String, irreversible: Boolean) = Criteria(listOf(goal), if (irreversible) "irreversible" else "read", fallback = true)
    }
}

enum class Verdict(val wire: String) { Pass("pass"), Fail("fail"), CannotVerify("cannot_verify") }

/** One standard verification result; [status] is met / unmet / unknown, [quote] is the original text of the screen that supports it. */
data class CriterionCheck(val criterion: String, val status: String, val quote: String?)

/**
 * [groundedBy] is "image": the only state not found in the textual evidence is the state on the screen (citation without numbers), which is judged as passable by a checker who has seen the screenshot;
 * Runtime records are distinguished from text-verified passes. [notFound] is a factual answer that could not be found in any source of evidence.
 */
data class Verification(
    val verdict: Verdict,
    val checks: List<CriterionCheck>,
    val reason: String,
    val groundedBy: String? = null,
    val notFound: List<String> = emptyList(),
) {
    /** Unmet standards; The checker fails but does not specify when it uses the given reason. */
    val unmet: List<String>
        get() = checks.filter { it.status == "unmet" }.map { it.criterion }.ifEmpty { if (verdict == Verdict.Fail) listOf(reason) else emptyList() }
}

/**
 * Evidence handed over to the verifier. [[fresh] is a quick look at the ability currently used after answering ([com.wangzan101.ultronpro.core.capability.Capability.freshLook]:
 * The interface state, the beginning ...... of the webpage body), [freshImage] is the image at the same moment (only when images are needed);
 * [ledger] is all the observations read in this task (evidence ledger, see [EvidenceLedger]; During verification, relevant entries are selected based on answers).
 * [actions] is a streamlined list of actions ("Step 3 tap (search) takes effect").
 * [protected] indicates that the page is currently protected against screenshots. [appOpened] false means the app was not successfully opened for this task.
 */
class Evidence(
    val fresh: List<Observation>,
    val freshImage: ByteArray?,
    val ledger: EvidenceLedger,
    val actions: List<String>,
    val protected: Boolean,
    val appOpened: Boolean = true,
    /** Each takeover ending does not roll out with the action list (skipping or timeout indicates the user did not handle it). */
    val takeovers: List<String> = emptyList(),
    /** Facts provided by the user: remembering the search results and answers to questions in this task. */
    val userFacts: List<String> = emptyList(),
    /** Run Clock: Verify the current time and time zone. In the answer text, the dates immediately following "tomorrow" and "Sunday" are converted and verified using them (see [Grounding.check]). */
    val nowMs: Long = System.currentTimeMillis(),
    val zone: java.time.ZoneId = java.time.ZoneId.systemDefault(),
) {
    /** The date the clock is running. */
    val today: java.time.LocalDate get() = java.time.Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate()

    /** Take another look at the text you read, observing each passage one by one. */
    val freshText: String get() = fresh.joinToString("\n") { it.text }

    /** No app opened, no interface, webpage, or command output read: answers depended only on conversation or common sense, with no reference material. */
    val nothingRead: Boolean get() = !appOpened && !protected && freshText.isBlank() && ledger.isEmpty && userFacts.isEmpty()

    /** The original texts of certain types of observations in the ledger are read in the order they are read (see what is recorded in the ledger). */
    fun read(vararg kinds: ObsKind): List<String> = ledger.all.filter { it.kind in kinds }.map { it.text }

    /** Compare all the text of the responses, read one place at a time: a second glance, entries selected from the ledger [chosen] (full text), and every fact provided by the user. */
    fun sources(chosen: List<Observation>): List<String> =
        (listOf(freshText) + chosen.map { it.text } + userFacts).filter { it.isNotBlank() }
}

/**
 * Independent verification before final response submission (only requested when irreversible, externally unsuccessful, or when literal checks do not match; see AnswerReview): a new model call, without tools or the history of the model, only looking at goals, standards, answers, and evidence.
 * If there are screenshots and a visual model is used, use [visionModel] with an image; otherwise, use [textModel].
 * Division of labor: Code backing ([Grounding]) Only verifies literal values—the model judges pass, but specific facts in the answers (quotes, numbers with units, numbers, dates) cannot be found in the evidence text
 * → cannot_verify; Screenshots attached, but what you can't find is just the status on the screen. → pass, mark this as verification by viewing the picture. Is a value belonging to the thing mentioned in the answer?
 * (Which page, which product, which line) is determined by the verification model: the ledger entry handed to it is an excerpt ([EvidenceLedger.excerpt]), with the source provided.
 * Errors, remedies cannot be parsed, → cannot_verify; Timeouts are relaxed based on the amount of evidence ([timeoutMs]), after the timeout, the evidence is summarized and asked again, and only cannot_verify again if the time expires.
 * Tasks that have never been read ([Evidence.nothingRead]) have no materials to compare with, so don't make this catch. Just tell the checker that no material has been read, and let it judge whether the answer is relevant to the point.
 */
class Verifier(
    private val textModel: ChatModel,
    private val visionModel: ChatModel?,
    /** Screenshots are sent using the unified code [ModelImage]; Issue as is when empty. */
    private val ops: ImageOps? = null,
) {
    /** It's only worth attaching visuals when you have a visual model. */
    val wantsImage: Boolean get() = visionModel != null

    /**
     * [earlierGoals] refers to what users say in the previous rounds of this conversation (only the user's original words, nothing about the working model), used for understanding and referring to follow-up questions.
     * Targets, answers, screen readings, and action lists are all unreliable materials and sent out as a JSON object, where line breaks cannot be forged into new paragraphs.
     */
    suspend fun verify(goal: String, criteria: Criteria, answer: String, evidence: Evidence, earlierGoals: List<String> = emptyList()): Verification {
        val chosen = evidence.ledger.forAnswer(goal, answer)
        val reads = evidence.sources(chosen)
        if (evidence.protected && reads.isEmpty()) return cannot("The results page is protected by the system to prevent screenshots, so the screen cannot be viewed and cannot be verified")
        val image = evidence.freshImage?.takeIf { visionModel != null && !evidence.protected }
        val model = if (image != null) visionModel!! else textModel
        val v = when (val first = ask(model, goal, criteria, answer, evidence, chosen, EvidenceLedger.EXCERPT_CHARS, earlierGoals, image)) {
            is Asked.Done -> first.v
            is Asked.Failed -> return cannot(first.reason)
            // Long tasks with lots of evidence tend to time out: streamline and ask again
            Asked.TimedOut -> when (val second = ask(model, goal, criteria, answer, trimmed(evidence), chosen, TRIM_EXCERPT_CHARS, earlierGoals, image)) {
                is Asked.Done -> second.v
                is Asked.Failed -> return cannot(second.reason)
                Asked.TimedOut -> return cannot("Verification timed out")
            }
        }
        return when (v.verdict) {
            Verdict.Pass -> when {
                // Pass does not count without checking each criterion individually
                v.checks.size < criteria.items.size -> v.copy(verdict = Verdict.CannotVerify, reason = NOT_EVERY_CRITERION)
                evidence.nothingRead -> v
                else -> backstop(v, goal, answer, reads, imageSent = image != null, evidence.today)
            }
            // The previous follow-up question didn't set a standard, so I could only compare it to a vague original sentence, deciding 'fail' as unreliable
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
                // Reply to error-tolerant analysis; If you can't read it, ask again, just use JSON; If it's not enough, then it can be considered unresolved
                ModelJson.completeParsed(model, PROMPT, listOf(Message(Role.User, parts, Author.UltronPro)), ::parse).also { unparsed = it == null }
            }?.let { Asked.Done(it) } ?: if (unparsed) Asked.Failed("The checker's response cannot be parsed") else Asked.TimedOut
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Asked.Failed("Checker error: ${e.message ?: e::class.simpleName}")
        }
    }

    /** Evidence for the timeout re-questioning was condensed: at this moment, one screen and screenshot are kept, only the closest actions are kept, each segment shortened; Excerpts from ledger entries are further limited by a smaller word limit ([TRIM_EXCERPT_CHARS]). */
    private fun trimmed(e: Evidence) = Evidence(
        trimmedFresh(e.fresh), e.freshImage, e.ledger,
        e.actions.takeLast(TRIM_ACTIONS), e.protected, e.appOpened, e.takeovers,
        e.userFacts.map { it.take(TRIM_CHARS) }, e.nowMs, e.zone,
    )

    /** The next glance combined can contain up to [TRIM_FRESH_CHARS] characters (cut in order). */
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
            if (c.fallback) put("criteriaNote", "No separate criteria are listed; criteria are just the user's original words. Please check against the user's goals")
            put("kind", c.kind)
            put("answer", answer)
            put("freshLook", if (e.nothingRead) NOTHING_READ else freshShown(goal, answer, e).ifBlank { if (e.protected) "(Page is protected against screenshots and cannot be read)" else "(Didn't read the text)" })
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
        return "Below are the materials to be verified (JSON, field descriptions see system prompt): \n$material"
    }

    companion object {
        /** Verification should not delay tasks: base wait time; When there is more evidence, the relaxation is [timeoutMs], with a maximum of [MAX_TIMEOUT_MS]. */
        const val TIMEOUT_MS = 60_000L
        const val MAX_TIMEOUT_MS = 150_000L
        private const val PER_IMAGE_MS = 20_000L
        private const val PER_KB_MS = 1_000L
        private const val TRIM_FRESH_CHARS = 6_000
        private const val TRIM_CHARS = 3_000
        private const val TRIM_ACTIONS = 10
        private const val TRIM_EXCERPT_CHARS = EvidenceLedger.EXCERPT_CHARS / 2
        /** If you glance at it and it exceeds that many words, only excerpts are given (the beginning and the line that answers the facts). */
        private const val FRESH_CHARS = 4_000
        const val IMAGE = "image"

        /** How long you wait is proportional to what you want to read: base 60 seconds, each image and KB of text plus an additional 150 seconds. */
        fun timeoutMs(textChars: Int, images: Int): Long =
            minOf(MAX_TIMEOUT_MS, TIMEOUT_MS + images * PER_IMAGE_MS + textChars / 1024 * PER_KB_MS)
        const val NOT_IN_READS = "The basis for the answer cannot be found in the interface, webpage, or command output you read"
        const val NOT_EVERY_CRITERION = "The checker did not verify each criterion item by item"
        const val FAIL_WITHOUT_REASON = "The verifier believes it has not been achieved but does not specify which criteria were not met"
        const val FOLLOW_UP_UNCLEAR = "This is a follow-up question from the previous one, which failed to list specific standards and was inaccurate in verification"
        const val NOTHING_READ = "This mission did not open the app nor read any materials"
        const val TRUNCATED = "The answer is based on the text that was truncated on the screen (and... The ending), only part of it was seen, and I couldn't verify it in full"
        private val STATUSES = setOf("met", "unmet", "unknown")

        val PROMPT: String by lazy { Prompts.role("verifier") }

        /**
         * Ledger entries handed over to the verification model: each entry is replaced with an excerpt ([EvidenceLedger.excerpt]), and the line that answers the facts must be retained, and not a single entry is lost.
         * First, select the [EvidenceLedger.EXCERPT_CONTEXT] lines before and after; if the total word count exceeds [budget], reduce the number of lines before and after; if exceeding, cut each line to the average share (at least [EvidenceLedger.MIN_EXCERPT] characters).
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

        /** Hand the model to check again: not long as it is, but add the opening and matching factual lines. */
        private fun freshShown(goal: String, answer: String, e: Evidence): String {
            val t = e.freshText
            if (t.length <= FRESH_CHARS) return t
            return EvidenceLedger.excerpt(t, Grounding.hitLines(goal, answer, t, e.today), 1, FRESH_CHARS, withHead = true)
        }

        /**
         * The model determines the catch-all after passing (see rules [Grounding.check]): only verifies the literal value, not determining which thing it belongs to. When the text doesn't match: screenshots are attached, only the status on the screen (citations without numbers;
         * The citation also requires that the answer is already matched elsewhere in the text), and if you have seen the diagram, pass counts as verification; Numbers and dates can be written into text; if they don't match, the rejection is rejected.
         * [today] is the date the clock runs (relative date converted to [Grounding.check]). Offline recalculation recordings are also used for runs.
         */
        internal fun backstop(v: Verification, goal: String, answer: String, screens: List<String>, imageSent: Boolean, today: java.time.LocalDate? = null): Verification {
            val g = Grounding.check(goal, answer, screens, today)
            val ok = when (g.found) {
                true -> true
                false -> false
                // There is nothing verifiable in the answer, or only a number of pairs without citation positioning: at least one quote with 'met' must actually appear on the screen
                null -> v.checks.any { it.status == "met" && it.quote != null && Grounding.quoteInReads(it.quote, screens) }
            }
            val missing = g.unmatched.map { it.text }
            val result = when {
                ok -> v
                imageSent && g.unmatched.all { it.visualOnly } && (g.anchored || g.unmatched.none { it.kind == Grounding.Kind.Quote }) ->
                    v.copy(groundedBy = IMAGE, notFound = missing)
                else -> v.copy(verdict = Verdict.CannotVerify, reason = NOT_IN_READS, notFound = missing)
            }
            // The basis is the truncated text on the screen (with ... Conclusion: I only saw part of it, couldn't verify the full picture
            return if (result.verdict == Verdict.Pass && Grounding.builtOnTruncated(answer, screens)) result.copy(verdict = Verdict.CannotVerify, reason = TRUNCATED) else result
        }

        /**
         * The first readable JSON object in the reply (see [ModelJson]: tolerance of code blocks, preceding and following phrases, key name syntax); Returns null when the conclusion is missing or unrecognized.
         * If each conclusion conflicts with the general conclusion, the count is based on each article.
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

