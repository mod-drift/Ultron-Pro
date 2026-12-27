package com.wangzan101.ultronpro.calls.persona

import com.wangzan101.ultronpro.voice.cascade.PlannedTurn
import com.wangzan101.ultronpro.voice.cascade.TurnPlanner
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** A prepared sentence: [whenText] is for the decision-making service to see "when the other party says something." */
data class PlanLine(val id: String, val whenText: String, val say: String)

/**
 * Preparatory lines and sentence selections for the person making the call.
 *
 * - When dialing [prep], let the thinking model write two JSONs in parallel: the intention and the possible response of the other party after hearing the intention, and the details that may be asked during the entire phone call (resident Q&A);
 * Once written, it is handed over to the session for synthesis (see [bind]). Before writing is complete, or when it cannot be written, each round is given to the model for imagination.
 * - After the other party finishes saying a sentence ([turn]): the decision-making service uses prepared responses, resident Q&A, common sentences on the card, "just respond" and "has nothing to do with this matter" (when focus is on)
 * Choose one from "Another response"; if the probability is enough ([threshold]), just broadcast the prepared sentence, otherwise add a sentence first (when the other party asks, add the sentence "Think about it") and then give it to the model to think about.
 * The decision service is limited to [decideTimeoutMs], and it will be deemed unselected when the time limit is reached.
 * - After each sentence, the background predicts another round of possible responses from the other party based on the call history ([next]).
 *
 * Just say what you say without touching the sound; use the model as written, and the speaking requirements are all in the prompt words (see [PersonaPrompt]).
 */
class CallPlanner(
    private val cfg: CallPersonaConfig,
    /** The task text (goal, required questions, background, boundary) given to the model. */
    private val task: String,
    /** This type of things that the other party often asks on the phone (provided by the scene template) are not null. */
    private val commonAsks: String?,
    private val chat: suspend (system: String, user: String) -> String?,
    private val decide: suspend (state: Map<String, String>, instructions: String, options: Map<String, String>) -> Pair<String, Double>?,
    private val threshold: Double,
    private val log: (String) -> Unit = {},
    private val decideTimeoutMs: Long = DECIDE_TIMEOUT_MS,
    private val prepTimeoutMs: Long = PREP_TIMEOUT_MS,
    dispatcher: kotlinx.coroutines.CoroutineDispatcher = Dispatchers.IO,
) : TurnPlanner {
    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    private val card = cfg.card
    private val thinking = PersonaPrompt.spoken(card.thinking, cfg).orEmpty()
    private val okay = PersonaPrompt.spoken(card.okay, cfg).orEmpty()
    /** Commonly used sentences on the card: id → (when to use it, what to say); leave it alone if it is not filled in or cannot be spoken. */
    private val kit: Map<String, PlanLine> = listOfNotNull(
        PersonaPrompt.spoken(card.hear, cfg)?.let { PlanLine(KIT_HEAR, PersonaPrompt.HEAR, it) },
        PersonaPrompt.spoken(card.wait, cfg)?.let { PlanLine(KIT_WAIT, PersonaPrompt.WAIT, it) },
        PersonaPrompt.spoken(card.whoami, cfg)?.let { PlanLine(KIT_WHO, PersonaPrompt.WHOAMI, it) },
    ).associateBy { it.id }

    @Volatile private var purpose: String? = null
    @Volatile private var replies: List<PlanLine> = emptyList()
    @Volatile private var faq: List<PlanLine> = emptyList()
    @Volatile private var opening = true
    @Volatile private var prepare: ((String) -> Unit)? = null
    private val transcript = java.util.Collections.synchronizedList(mutableListOf<Pair<Boolean, String>>())
    private var nextJob: Job? = null // guarded by this

    /** Line preparation starts in the background when dialing; [close] stops when the call ends. */
    fun start() {
        scope.launch {
            try {
                prep()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                log("prep failed: ${e::class.simpleName}")
            }
        }
    }

    /** Write in, responses, and resident Q&A. If the entire copy has not been written, false is returned, and the call is continued as usual. */
    suspend fun prep(): Boolean = coroutineScope {
        val user = buildString {
            append("Task: \n").append(task)
            if (commonAsks != null) append("\n\n").append(commonAsks)
            append("\n\n Owner information: \n").append(PersonaPrompt.profile(cfg))
        }
        val t0 = System.currentTimeMillis()
        val faqJob = async { ask(PersonaPrompt.FAQ, user) }
        val plan = ask(PersonaPrompt.PLAN, user)
        val faqJson = faqJob.await()
        purpose = (plan?.get("purpose") as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
        replies = lines(plan?.get("replies"), REPLY_PREFIX)
        faq = lines(faqJson?.get("faq"), FAQ_PREFIX)
        log("prep purpose=${purpose != null} replies=${replies.size} faq=${faq.size} +${System.currentTimeMillis() - t0}ms")
        offer(listOfNotNull(purpose) + replies.map { it.say } + faq.map { it.say })
        purpose != null || replies.isNotEmpty() || faq.isNotEmpty()
    }

    override fun bind(prepare: (String) -> Unit) {
        this.prepare = prepare
        offer(listOf(thinking, okay) + kit.values.map { it.say } + listOfNotNull(purpose) + replies.map { it.say } + faq.map { it.say })
    }

    private fun offer(texts: List<String>) {
        val p = prepare ?: return
        texts.filter { it.isNotBlank() }.distinct().forEach(p)
    }

    override fun said(text: String) {
        if (text.isBlank()) return
        transcript += true to text
        // The opening remarks and the response after the introduction have been prepared when dialing.
        if (opening || text == purpose) return
        synchronized(this) {
            nextJob?.cancel()
            nextJob = scope.launch { next() }
        }
    }

    override suspend fun turn(heard: String): PlannedTurn {
        transcript += false to heard
        val recent = recent()
        if (opening) {
            opening = false
            val p = purpose ?: return PlannedTurn.Live(okay)
            val r = timed { decide(mapOf("Recent conversations" to recent, "The other party just said" to heard), PersonaPrompt.OPENING_INTRO, PersonaPrompt.OPENING_OPTIONS) }
            log("opening choice=${r?.first} p=${r?.second}")
            return if (r != null && r.first == "go" && r.second >= threshold) PlannedTurn.Say(p) else PlannedTurn.Live(okay)
        }
        val lines = LinkedHashMap<String, PlanLine>()
        (replies + faq + kit.values).forEach { if (it.whenText.isNotBlank() && it.say.isNotBlank()) lines.putIfAbsent(it.id, it) }
        val options = LinkedHashMap<String, String>()
        options[NOISE] = PersonaPrompt.NOISE
        options[BACKCHANNEL] = PersonaPrompt.BACKCHANNEL
        lines.values.forEach { options[it.id] = it.whenText }
        if (lastLine() != null) options[REPEAT] = PersonaPrompt.REPEAT
        options[ASK] = PersonaPrompt.ASK
        options[OTHER] = PersonaPrompt.OTHER
        val r = timed { decide(mapOf("Task" to task, "Recent conversations" to recent, "The other party just said" to heard), PersonaPrompt.TURN_INTRO, options) }
        log("turn choice=${r?.first} p=${r?.second}")
        if (r == null || r.second < threshold) return PlannedTurn.Live(okay)
        return when (val id = r.first) {
            NOISE, BACKCHANNEL -> PlannedTurn.Quiet
            REPEAT -> lastLine()?.let { PlannedTurn.Say(it) } ?: PlannedTurn.Live(okay)
            ASK -> PlannedTurn.Live(thinking)
            else -> lines[id]?.let { PlannedTurn.Say(it.say) } ?: PlannedTurn.Live(okay)
        }
    }

    /** The background predicts what the other party will say in the next round and replaces the previous round's response; the new sentence is synthesized first by the conversation. */
    private suspend fun next() {
        val known = faq.joinToString("\n") { "- " + it.whenText }
        val user = buildString {
            append("Task: \n").append(task)
            if (known.isNotEmpty()) append("\n\nPrepared questions and answers: \n").append(known)
            append("\n\nCall history: \n").append(recent(limit = 20))
        }
        val got = lines(ask(PersonaPrompt.NEXT, user)?.get("replies"), REPLY_PREFIX)
        if (got.isEmpty()) return
        replies = got
        offer(got.map { it.say })
    }

    /** A true statement we made recently (not counting the words). */
    private fun lastLine(): String? = synchronized(transcript) {
        transcript.lastOrNull { (us, text) -> us && text != thinking && text != okay }?.second
    }

    private fun recent(limit: Int = 6): String = synchronized(transcript) {
        transcript.takeLast(limit).joinToString("\n") { (us, text) -> (if (us) "Our side:" else "Opponent:") + text }
    }

    private suspend fun ask(head: String, user: String): JsonObject? {
        val text = try {
            withTimeoutOrNull(prepTimeoutMs) { chat(PersonaPrompt.planSystem(head, cfg), user) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log("plan request failed: ${e::class.simpleName}")
            null
        }
        return parseJson(text)
    }

    /** The decision service is called once within a time limit; it will be null when timeout or error occurs. Its network request does not necessarily respond to cancellation. Start a separate coroutine and wait, and ignore it when the point is reached. */
    private suspend fun timed(call: suspend () -> Pair<String, Double>?): Pair<String, Double>? {
        val job = scope.async { runCatching { call() }.getOrNull() }
        val r = try {
            withTimeoutOrNull(decideTimeoutMs) { job.await() }
        } catch (e: CancellationException) {
            // The planner has been closed (the call ended): when it is not selected; the caller itself is canceled and thrown out as usual
            if (job.isCancelled && currentCoroutineContext().isActive) null else throw e
        }
        if (!job.isCompleted) job.cancel()
        return r
    }

    override fun close() {
        scope.cancel()
    }

    companion object {
        /** The maximum amount of time you can wait for preparing each line is this long; after the opening, when the other party responds, you just think about it before you finish it. */
        const val PREP_TIMEOUT_MS = 30_000L
        /** You can wait this long to select a sentence at most, and when the time comes, add a sentence and let the model think about it. */
        const val DECIDE_TIMEOUT_MS = 2_000L

        private const val REPLY_PREFIX = "r_"
        private const val FAQ_PREFIX = "f_"
        private const val KIT_HEAR = "k_hear"
        private const val KIT_WAIT = "k_wait"
        private const val KIT_WHO = "k_who"
        private const val NOISE = "noise"
        private const val BACKCHANNEL = "ack"
        private const val REPEAT = "repeat"
        private const val ASK = "ask"
        private const val OTHER = "other"

        internal fun parseJson(text: String?): JsonObject? {
            if (text.isNullOrBlank()) return null
            val m = Regex("\\{.*\\}", RegexOption.DOT_MATCHES_ALL).find(text) ?: return null
            return runCatching { Json.parseToJsonElement(m.value) as? JsonObject }.getOrNull()
        }

        /** A set of sentences written by the model; the id is prefixed, only letters and numbers are underlined, and duplication is removed, so that it will not collide with the fixed options. */
        internal fun lines(e: kotlinx.serialization.json.JsonElement?, prefix: String): List<PlanLine> {
            val seen = HashSet<String>()
            return (e as? JsonArray).orEmpty().mapNotNull { x ->
                val o = x as? JsonObject ?: return@mapNotNull null
                fun str(key: String) = (o[key] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
                val say = str("say")
                val whenText = str("when")
                if (say.isEmpty() || whenText.isEmpty()) return@mapNotNull null
                var id = prefix + str("id").replace(Regex("[^A-Za-z0-9_]"), "_").take(40).ifEmpty { "x" }
                while (!seen.add(id)) id += "_"
                PlanLine(id, whenText, say)
            }
        }
    }
}
