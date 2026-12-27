package com.wangzan101.ultronpro.calls.persona

import kotlinx.serialization.Serializable

/**
 * A personality card: what tone you use when speaking on the phone. The text on the card is the prompt word material for Chinese phone calls, [PersonaDefaults.OWNER] should be replaced by [CallPersonaConfig.ownerName].
 * [hear]/[wait]/[whoami] is a common sentence that may be used throughout the phone call (the other party asks if you can hear it, asks you to wait, asks who it is), [thinking]/[okay] is a sentence that is used before thinking.
 * (The other party is asking a question/the other party said something else); these are synthesized first during dialing. Don't prepare the empty ones. When it's your turn, think about it from the model.
 */
@Serializable
data class PersonaCard(
    val id: String,
    val name: String,
    val who: String,
    val examples: String = "",
    val hear: String = "",
    val wait: String = "",
    val whoami: String = "",
    val thinking: String = "",
    val okay: String = "",
) {
    override fun toString() = "PersonaCard(id=$id)"
}

/** One item of owner information: [on] If turned off or [value] left empty, it will be treated as if there is no such item and the model will not be informed. */
@Serializable
data class OwnerItem(val key: String, val value: String, val on: Boolean) {
    val effective: Boolean get() = on && key.isNotBlank() && value.isNotBlank()

    override fun toString() = "OwnerItem(on=$on)"
}

/**
 * Call persona settings. Used for English and Chinese calls (missing/unknown language tags fall back to English).
 * - [enabled]: When true, applies the active persona card and permitted owner details; when false, no persona is used.
 * Outgoing standard calls with a task can pre-draft replies (when a decision service is configured) and filter unrelated noise.
 */
@Serializable
data class CallPersonaConfig(
    val enabled: Boolean = false,
    /** How to refer to the owner on the call (e.g. "Ms. Lee"); when blank, prompts say "the owner". */
    val ownerName: String = "",
    val personas: List<PersonaCard> = PersonaDefaults.cards,
    val activeId: String = PersonaDefaults.cards.first().id,
    val owner: List<OwnerItem> = PersonaDefaults.owner,
) {
    val card: PersonaCard get() = personas.firstOrNull { it.id == activeId } ?: personas.firstOrNull() ?: PersonaDefaults.cards.first()

    /** Enabled and non-blank owner details. */
    val profile: List<OwnerItem> get() = owner.filter { it.effective }

    override fun toString() = "CallPersonaConfig(enabled=$enabled, cards=${personas.size})"
}

/** Default persona cards and owner detail fields in natural English. */
object PersonaDefaults {
    const val OWNER = "{owner}"

    val cards = listOf(
        PersonaCard(
            id = "warm", name = "Warm and polite",
            who = "A warm, reliable AI assistant calling on behalf of ${OWNER}. Speaks in a gentle, friendly, polite tone with light natural phrasing, " +
                "while keeping every fact clear and concise.",
            examples = "Caller: How many people? You: Three — two adults and one child.\n" +
                "Caller: Any dietary restrictions? You: None, everything works.\n" +
                "Caller: Six thirty is full. You: Oh, no worries. Do you have anything after seven thirty?\n" +
                "Caller: Are you a robot? You: Yes, I'm ${OWNER}'s AI assistant.\n" +
                "Caller: Okay, I've noted that down. You: Great, thank you so much!",
            hear = "Yes, I can hear you — go ahead.", wait = "Sure, take your time.", whoami = "I'm ${OWNER}'s AI assistant, calling for ${OWNER}.",
            thinking = "Hmm, let me check.", okay = "Got it, thanks.",
        ),
        PersonaCard(
            id = "brisk", name = "Clear and efficient",
            who = "A calm, efficient AI assistant calling on behalf of ${OWNER}. Speaks directly and politely with steady pacing and no unnecessary filler.",
            examples = "Caller: How many people? You: Three — two adults and one child.\n" +
                "Caller: Any dietary restrictions? You: None.\n" +
                "Caller: Six thirty is full. You: Understood. Is anything open after seven thirty?\n" +
                "Caller: Are you a robot? You: Yes, I'm ${OWNER}'s AI assistant.\n" +
                "Caller: Okay, I've noted that down. You: Thank you for your help.",
            hear = "Yes, I can hear you clearly.", wait = "Of course, go ahead.", whoami = "I'm ${OWNER}'s AI assistant, calling for ${OWNER}.",
            thinking = "One moment.", okay = "Understood.",
        ),
        PersonaCard(
            id = "easy", name = "Easygoing",
            who = "A relaxed, friendly AI assistant calling on behalf of ${OWNER}. Sounds approachable, upbeat, and concise while staying respectful.",
            examples = "Caller: How many people? You: Three people — two adults and one child.\n" +
                "Caller: Any dietary restrictions? You: Nope, we're easy.\n" +
                "Caller: Six thirty is full. You: Ah, okay. How about after seven thirty?\n" +
                "Caller: Are you a robot? You: Yep, I'm ${OWNER}'s AI assistant.\n" +
                "Caller: Okay, I've noted that down. You: Awesome, thanks!",
            hear = "Yep, I can hear you.", wait = "No rush, take your time.", whoami = "I'm ${OWNER}'s AI assistant, calling for ${OWNER}.",
            thinking = "Let me see.", okay = "Sounds good.",
        ),
    )

    /** Default owner detail fields (all values start blank). Phone and dietary notes are enabled by default; IDs and payment details are omitted. */
    val owner = listOf(
        OwnerItem("Mobile phone", "", true),
        OwnerItem("Full name", "", false),
        OwnerItem("Frequent address", "", false),
        OwnerItem("Company / organization", "", false),
        OwnerItem("Email", "", false),
        OwnerItem("License plate", "", false),
        OwnerItem("Vehicle model", "", false),
        OwnerItem("Membership number", "", false),
        OwnerItem("Dietary notes", "", true),
        OwnerItem("Available time", "", false),
        OwnerItem("Budget", "", false),
    )
}
