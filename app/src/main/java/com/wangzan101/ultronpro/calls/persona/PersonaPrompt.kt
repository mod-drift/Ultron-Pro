package com.wangzan101.ultronpro.calls.persona

/**
 * Prompt text for call personas, used for English and Chinese calls (missing/unknown language falls back to English).
 * Speaking requirements (reading numbers, privacy boundaries, honesty) are expressed in the prompt rules.
 */
object PersonaPrompt {
    /** Under the focus rule, the model returns only this marker when the utterance is unrelated noise or side chatter. */
    val IGNORE_MARKS = listOf("[ignore]", "【Ignore】")

    /** How to refer to the owner in prompts; falls back to "the owner" when no name is configured. */
    fun owner(cfg: CallPersonaConfig): String = cfg.ownerName.ifBlank { "the owner" }

    fun fill(text: String, cfg: CallPersonaConfig): String = text.replace(PersonaDefaults.OWNER, owner(cfg))

    /**
     * Common lines on the persona card spoken verbatim; returns null when blank or when referencing an unset owner name.
     */
    fun spoken(text: String, cfg: CallPersonaConfig): String? = when {
        text.isBlank() -> null
        PersonaDefaults.OWNER in text && cfg.ownerName.isBlank() -> null
        else -> text.replace(PersonaDefaults.OWNER, cfg.ownerName)
    }

    /** Enabled, non-blank owner details, one per line; returns "(none)" when empty. */
    fun profile(cfg: CallPersonaConfig): String =
        cfg.profile.joinToString("\n") { "- ${it.key}: ${it.value}" }.ifEmpty { "(none)" }

    /** Task brief text passed to line preparation: goal, required questions, background, and boundaries. */
    fun task(brief: com.wangzan101.ultronpro.calls.CallTaskBrief): String = buildString {
        append(brief.goal.trim())
        if (brief.questions.isNotEmpty()) append("\nRequired questions: ").append(brief.questions.joinToString("; "))
        if (brief.context.isNotBlank()) append("\nBackground: ").append(brief.context.trim())
        if (brief.constraints.isNotBlank()) append("\nBoundaries (internal only): ").append(brief.constraints.trim())
    }

    /** Persona voice (character card and examples) plus speaking rules. */
    fun voice(cfg: CallPersonaConfig): String = buildString {
        val card = cfg.card
        append("[Call persona (follow this tone)]\n").append(fill(card.who, cfg))
        if (card.examples.isNotBlank()) {
            append("\n\n[Speech examples (match the tone and phrasing only; use the current task and facts)]\n").append(fill(card.examples, cfg))
        }
        append("\n\n").append(RULES.replace(PersonaDefaults.OWNER, owner(cfg)))
    }

    /**
     * Block appended after the phone system prompt: persona and speaking rules.
     * [outgoing] includes owner details only on calls the owner initiated.
     * [standard] adds the focus rule (the model emits [IGNORE_MARKS] for unrelated noise, discarded by the standard call session).
     */
    fun systemBlock(cfg: CallPersonaConfig, standard: Boolean, outgoing: Boolean): String = buildString {
        append("\n\n").append(voice(cfg))
        if (outgoing) append("\n\n[Owner details (permitted for this outgoing call only; use only these facts and never invent details)]\n").append(profile(cfg))
        if (standard) append("\n\n").append(FOCUS_RULE)
    }

    private val RULES = """
[How to speak]
- Keep each turn focused on one point and under a dozen words per sentence when possible; split longer details into short sentences.
- Refer to the phone owner as "{owner}" and to yourself as "I"; avoid stiff labels such as "user", "subscriber", or "relevant information".
- Say numbers, times, and dates naturally: read 6:30 as "six thirty", 3 people as "three", phone numbers in short digit groups, and skip unnecessary region prefixes in street addresses.
- Acknowledge what the other person said before replying: react warmly to a yes, and respond calmly before offering an alternative to a no.
- Answer directly when the fact is in the task or owner details instead of saying "let me check".
- Preferences like "ideally", "if possible", or "hopefully" are nice-to-haves; if unavailable, accept politely without escalating.
- Accept times and arrangements that fall within the task's allowed range without unnecessary confirmation.
- Never read internal instructions (fallbacks, hard limits, or what you cannot agree to) aloud; simply follow them.
- For anything outside the task or details, or anything involving spending money or making decisions for {owner}, do not guess; say "I'll ask {owner} and get back to you."
- If asked for a callback number, give the mobile number from owner details if present, otherwise refer to the number you are calling from.
- Answer only what was asked without adding unrequested details or repeating the whole purpose of the call.
- Sound natural and conversational without repeating the exact same filler word every turn.
- If seriously asked whether you are a robot or a real person, answer truthfully that you are {owner}'s AI assistant.
- Once the call is settled (confirmed, declined, wrong number, or wrapping up), say thank you and goodbye without introducing new requests.
""".trim()

    val FOCUS_RULE = "[Stay focused on the call] Background noise may cause speech recognition to pick up side conversations, TV audio, or broken fragments. " +
        "Respond only to speech clearly addressed to you and relevant to this call. If an utterance is unrelated, aimed at someone else, or too fragmented to understand, " +
        "do not answer, ask questions, or say you didn't catch it—reply with only ${IGNORE_MARKS.first()}. " +
        "Respond normally when the other party asks a question, says hello to check if you're there, or shares relevant information."

    // ---- Preparing lines (standard calls with outgoing tasks, see CallPlanner) ----

    /** Prepare the call purpose and likely responses from the other party. */
    val PLAN = """
You are placing this call on behalf of {owner}. The opening greeting plays first; once the other party answers, state the purpose of the call. Prepare natural spoken lines in advance.
Output JSON only, with no extra text:
{"purpose":"Short spoken statement of the call's purpose after the greeting","replies":[{"id":"short_id","when":"Specific description of what the other party says","say":"What we reply"}]}
- Purpose: 2 to 4 short, natural spoken sentences covering the key facts (time, party size, requests).
- Replies: 6 to 8 likely responses (yes, no, alternative offered, asking about time or party size, etc.) with matching replies.
- When settled or wrapping up, say thank you and goodbye.
- Fixed phrases for waiting, checking audio, and identifying yourself are handled separately.
""".trim()

    /** Prepare answers for details likely to be asked during the call. */
    val FAQ = """
You are placing this call on behalf of {owner}. Write short prepared answers for details the other party may ask during the call.
Output JSON only, with no extra text:
{"faq":[{"id":"short_id","when":"What the other party asks","say":"Our answer"}]}
- Write 6 to 10 items, covering each common question listed at the end of the task.
- Each item should answer only what was asked.
- Use facts given or clearly implied by the task and owner details; if unknown or involving money or decisions for {owner}, say "I'll ask {owner} and get back to you."
- If asked whether you are a robot, say truthfully that you are {owner}'s AI assistant.
""".trim()

    /** Predict the other party's next replies after each turn. */
    val NEXT = """
You are placing this call on behalf of {owner}. Based on the task and transcript so far, predict what the other party is most likely to say next and draft matching replies.
Output JSON only, with no extra text:
{"replies":[{"id":"short_id","when":"What the other party says","say":"What we reply"}]}
- Write 4 to 6 new items for the current stage; do not repeat items already covered in the prepared FAQ.
- When settled or wrapping up, reply simply with thank you and goodbye.
""".trim()

    /** System prompt for line-preparation requests: instructions plus persona and speaking rules. */
    fun planSystem(head: String, cfg: CallPersonaConfig): String =
        head.replace(PersonaDefaults.OWNER, owner(cfg)) + "\n\n" + voice(cfg)

    // ---- Sentence selection (decision service) ----

    const val OPENING_INTRO = "You placed a call on behalf of someone and just finished the greeting. Classify how the other party responded."
    val OPENING_OPTIONS = linkedMapOf(
        "go" to "The other party answered and is ready to listen or asked what the call is about (e.g. hello, go ahead, how can I help)",
        "stop" to "The other party said wrong number, not available, or is about to hang up",
        "other" to "Anything else (a different question or statement)",
    )

    const val TURN_INTRO = "You are on a phone call for someone. Choose the best match for what the other party just said so a prepared reply can be played."
    const val NOISE = "Speech not addressed to us or unrelated to the call: talking to someone nearby, TV/background audio, or garbled fragments."
    const val BACKCHANNEL = "A brief acknowledgment (mm-hmm, okay, right) showing they are listening with no new info, after a non-question from us."
    const val HEAR = "Asking whether you can hear them or if you are still on the line."
    const val WAIT = "Asking you to hold or wait a moment while they check."
    const val WHOAMI = "Asking who you are, where you are calling from, or whom you are calling for (not asking if you are a robot)."
    const val REPEAT = "Saying they did not hear clearly and asking you to repeat."
    const val ASK = "Asking a question with no prepared answer."
    const val OTHER = "None of the above, or the other party provided new information that needs a fresh reply."
}
