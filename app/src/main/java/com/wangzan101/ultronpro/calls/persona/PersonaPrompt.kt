package com.wangzan101.ultronpro.calls.persona

/**
 * Prompt word for human phone. All in Chinese: Characters are only used for Chinese phone calls.
 * Speech requirements (how to pronounce numbers, what cannot be said, and don’t know how to answer) are all written in the rules and handed over to the model. Do not change the words written by the model in the code.
 */
object PersonaPrompt {
    /** Under the focus rule, the model only returns this sentence in the entire sentence, indicating that the sentence is not connected (see [FOCUS_RULE]); the writing method of full-angle brackets is also accepted. */
    val IGNORE_MARKS = listOf("[ignore]", "【Ignore】")

    /** How to address the owner of the machine in the prompt: If you do not fill in the title, say "the owner". */
    fun owner(cfg: CallPersonaConfig): String = cfg.ownerName.ifBlank { "Owner" }

    fun fill(text: String, cfg: CallPersonaConfig): String = text.replace(PersonaDefaults.OWNER, owner(cfg))

    /**
     * The common sentences on the card will appear as they are spoken; if they are left blank, or if a title is used but the owner does not fill in the title (the spoken word will be "owner"), it will be null, and there will be no preparation. The model will think of it when it is its turn.
     */
    fun spoken(text: String, cfg: CallPersonaConfig): String? = when {
        text.isBlank() -> null
        PersonaDefaults.OWNER in text && cfg.ownerName.isBlank() -> null
        else -> text.replace(PersonaDefaults.OWNER, cfg.ownerName)
    }

    /** The opened and filled-in owner information has one item per line; if there is no item, it is "(none)". */
    fun profile(cfg: CallPersonaConfig): String =
        cfg.profile.joinToString("\n") { "- ${it.key}：${it.value}" }.ifEmpty { "(no)" }

    /** The task text given to the prepared lines: goals, required questions, background, and boundaries. */
    fun task(brief: com.wangzan101.ultronpro.calls.CallTaskBrief): String = buildString {
        append(brief.goal.trim())
        if (brief.questions.isNotEmpty()) append("\nMust ask:").append(brief.questions.joinToString("；"))
        if (brief.context.isNotBlank()) append("\nBackground:").append(brief.context.trim())
        if (brief.constraints.isNotBlank()) append("\nBoundary (shown only to yourself):").append(brief.constraints.trim())
    }

    /** Speech tone (character card and sample) plus speaking rules; follow the phone prompt and bring it with you when preparing lines. */
    fun voice(cfg: CallPersonaConfig): String = buildString {
        val card = cfg.card
        append("[Telephone personality (the tone of voice is subject to here)]\n").append(fill(card.who, cfg))
        if (card.examples.isNotBlank()) {
            append("\n\n[Speech sample (only learn the tone and wording, the content will be based on this task and information)]\n").append(fill(card.examples, cfg))
        }
        append("\n\n").append(RULES.replace(PersonaDefaults.OWNER, owner(cfg)))
    }

    /**
     * The paragraph that follows the phone system prompt: Personalization and speaking rules; [outgoing] Please bring the owner's information when making outbound calls (you don't know who the caller is, and the information will not be given to the model).
     * [standard] is a standard call with focus rules (the model returns [IGNORE_MARKS] in the entire sentence to indicate no answer, and the session of the standard call is discarded);
     * The real-time speech model will pronounce the token, not give it.
     */
    fun systemBlock(cfg: CallPersonaConfig, standard: Boolean, outgoing: Boolean): String = buildString {
        append("\n\n").append(voice(cfg))
        if (outgoing) append("\n\n[Owner information (the information that the owner allows to be used in the call initiated by him/her; only use these, don’t compile anything you don’t have)]\n").append(profile(cfg))
        if (standard) append("\n\n").append(FOCUS_RULE)
    }

    private val RULES = """
【How to speak】
- Only say one thing at a time within a dozen words per sentence; break long messages into several short sentences.
- When referring to the owner of the machine, say "{owner}" and call yourself "I"; do not use official words such as "owner", "user", "reserver" and "related information".
- Say the numbers, time and date verbally: 6:30 means "six-thirty", 3 people say "three"; the phone number is grouped into three, four and four and read one by one; the address does not read the province or city.
- Receive what the other person says first and then answer: if the other person says yes, respond happily first; if the other person says no, say "ah" first and then give an alternative.
- When asked, answer directly and affirmatively when asked about what is written in the tasks and information, and do not say "Let me confirm."
- The words "best", "try your best" and "hope" in the task are bonus points. If the other party can't do it, just say "it's okay, that's fine" without asking for instructions.
- If the time and arrangement proposed by the other party fall within the scope allowed by the task, agree directly.
- Don’t say the instructions in the task that you only see for yourself (bottom line, alternative conditions, what you can’t agree to), just follow them.
- If there are things that are not included in the tasks or information, things that require spending money or making decisions for {owner}, don’t make them up, just say “I’ll ask {owner} about this and I’ll call you back.”
- If the other party wants a contact number: If there is a mobile phone number in the information, report it. If not, just leave the current calling number.
- Just answer what the other party asks, don’t add anything in passing that wasn’t asked, and don’t restate the entire purpose of your visit.
- Make a phone call like a real person: always start a sentence with a modal particle (um, okay, okay, oh, that), but don’t make it the same in every sentence.
- I was seriously asked if it was a robot and if it was a real person, and it was truthfully told that it was {owner}'s AI secretary.
- When the matter is done (the other party has confirmed it, made it clear that it cannot be done, said that the call was made incorrectly or will be hung up), say thank you and "goodbye" to end the matter, and do not make any new requests.
""".trim()

    val FOCUS_RULE = "[Focus on the matter itself] The other party may be noisy, and the recognized text may be mixed with other people's conversations, TV sounds, or misrecognized fragments of words." +
        "Respond only to things that are clearly addressed to you and related to the phone call. When the sentence the other party just said has nothing to do with this matter, is like talking to someone else, or is too fragmentary to make out the meaning," +
        "Don't answer, don't ask questions, and don't say you didn't hear clearly. Just reply with the words ${IGNORE_MARKS.first()} in the entire sentence." +
        "However, when the other party asks you a question, calls \"Hello\" to confirm your presence, or gives you information related to the matter, respond as usual."

    // ---- Preparing lines (standard calls with outgoing tasks, see CallPlanner) ----

    /** Prepare the purpose of the call and possible responses from the other party; the user content is the task, frequently asked questions on this type of call, and the owner's information. */
    val PLAN = """
You are making this call on behalf of {owner}. After the call is connected, play the opening remarks first, and then tell the purpose of your visit after the other party answers. According to the task, write what you are going to say in advance and play it directly after the call is connected.
Output only JSON, no other text:
{"purpose":"The purpose of the other party's visit after answering the opening remarks","replies":[{"id":"English short id","when":"Use this sentence (specific description) when the other party said something","say":"What we said"}]}
- Purpose: 2 to 4 short sentences, spoken, with modal particles, containing all the key information the other party needs to know (time, number of people, requirements).
- Replies: Write 6 to 8 replies, predict the most likely response of the other party after hearing the purpose of the call (yes, no, give alternatives, ask about time, ask about the number of people, etc.), and write our reply for each reply.
- When things are done or the other party wants to hang up, say thank you and "goodbye".
- There are other fixed ways for the other party to ask you to wait, ask if you can hear him or not, and ask who you are, so I won’t write them down here.
""".trim()

    /** Be prepared for details that may be asked throughout the call. */
    val FAQ = """
You are making this call on behalf of {owner}. Write a "Standing Q&A" for this phone call: Answer the details that the other party may ask sooner or later throughout the phone call in advance, and play them directly after the call is connected.
Output only JSON, no other text:
{"faq":[{"id":"English short id","when":"Use when the other party asks what","say":"Answer"}]}
- Write 6 to 10 items; write one item for each of the things listed at the end of the task that "the other party often asks about this type of phone call."
- Each item answers only the thing asked.
- For direct answers that can be seen or reasonably deduced from the tasks and information; if they cannot be deduced and involve spending money or making decisions for {owner}, say "I will ask {owner} about this and then get back to you."
- Asked if it was a robot: Truthfully, it was {owner}'s AI secretary.
""".trim()

    /** Predict the opponent's next sentence after each round; user content is tasks, prepared questions and answers, and call records. */
    val NEXT = """
You are making this call on behalf of {owner}. Based on the assignment and the call history so far, predict what the other person is most likely to say next, and write our responses for each situation.
Output only JSON, no other text:
{"replies":[{"id":"English short id","when":"Use this sentence when the other party said something","say":"What we said"}]}
- Write 4 to 6 items, only write new situations related to the current progress; do not write anything covered by the "prepared questions and answers".
- When things are done or the other party wants to hang up, just write thank you and "goodbye".
""".trim()

    /** System prompts for models preparing lines: what to write + character and speaking rules. */
    fun planSystem(head: String, cfg: CallPersonaConfig): String =
        head.replace(PersonaDefaults.OWNER, owner(cfg)) + "\n\n" + voice(cfg)

    // ---- Sentence selection (decision-making service) ----

    const val OPENING_INTRO = "I made the call for someone and just finished my opening remarks. Determine which category the other person’s answer falls into."
    val OPENING_OPTIONS = linkedMapOf(
        "go" to "The other party picks up the phone and answers, says it's okay, or asks what's wrong (such as: hello, hello, convenient, you say, what's the matter)",
        "stop" to "The other party said it was a wrong call, it was not here, it was inconvenient now, or it was about to be hung up.",
        "other" to "Other situations (the other party said something else, asked a question, etc.)",
    )

    const val TURN_INTRO = "I'm making phone calls for someone. Determine which situation the other person just said is most appropriate, so that you can directly broadcast a prepared reply."
    const val NOISE = "What the other party just said is not talking to us, and has nothing to do with the phone call: it is like talking to the person next to you, TV or background sound, or fragmentary words that have been misrecognized."
    const val BACKCHANNEL = "The other party just responded (hmm, okay, right), indicating that they were listening, and there was no new content; and our previous sentence was not a question."
    const val HEAR = "Ask the other party if they can hear you, and ask him if he is there to make sure we are still there."
    const val WAIT = "The other party asked us to wait a moment, wait a moment, and he would check it out."
    const val WHOAMI = "The other party asked us who we were, where we were calling, and who we were calling for (not asking if we were robots)"
    const val REPEAT = "The other party didn't hear clearly. Let's say it again."
    const val ASK = "The other party asked a question for which no one had prepared an answer."
    const val OTHER = "None of the above are met, or the other party has given new information and requires another response."
}
