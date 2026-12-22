package com.wangzan101.ultronpro.calls.briefing

import com.wangzan101.ultronpro.calls.CallMsg
import com.wangzan101.ultronpro.calls.CallText
import com.wangzan101.ultronpro.calls.CallTextError

import com.wangzan101.ultronpro.calls.CallPolicy
import com.wangzan101.ultronpro.calls.CallTaskBrief
import com.wangzan101.ultronpro.calls.VolcRealtimeEvent

/** Control is recognized only from a complete current owner turn, never model text. */
internal object VoiceBriefingAuthorization {
    const val PHRASE = "I'm done. You go ahead"
    private val zhPattern = Regex("I'm done.[，,、\\s]*You go ahead.[。.!！]?")
    // Voice recognition always ends between two sentences.(I'm done. Make the call.),The Chinese language is the same as the English version of the article, which leaves only two sentences blank and points.
    private val enPattern = Regex("(?i)(?:i['’]?m|i am)?\\s*done[,.!;\\s]+make the call[.!]?")
    fun matches(event: VolcRealtimeEvent.UserTranscript): Boolean {
        if (!event.isFinal || !event.isCompleteFinal || !event.isCurrentTurn) return false
        // Ignore only ordinary whitespace and punctuation separating these two exact clauses.
        // Quotes, extra words, negation, conditional statements and quoted examples all fail closed.
        val text = event.text.trim()
        return text.matches(zhPattern) || text.matches(enPattern)
    }
}

internal class VoiceBriefingConversation(initialBrief: CallTaskBrief?) {
    private val initial = initialBrief?.validatedSnapshot()
    private val turns = mutableListOf<String>()
    private var terminal = false

    val ownerTranscript: String get() = turns.joinToString("\n")

    /** A null return means keep listening. A snapshot can be returned at most once. */
    fun accept(event: VolcRealtimeEvent.UserTranscript): CallTaskBrief? {
        if (terminal || !event.isFinal) return null
        if (!event.isCompleteFinal) throw VoiceBriefingFailure(CallMsg.BRIEF_NOT_FULLY_RECOGNIZED())
        // The shared provider event deliberately has no turn identity/sequence. Never reorder
        // a late correction by arrival time, or silently lose it by discarding it.
        if (!event.isCurrentTurn) throw VoiceBriefingFailure(CallMsg.BRIEF_ORDER_CHANGED())
        if (VoiceBriefingAuthorization.matches(event)) {
            if (event.hasUnresolvedPriorTurn) {
                throw VoiceBriefingFailure(CallMsg.BRIEF_EARLIER_INCOMPLETE())
            }
            val brief = snapshot()
            terminal = true
            return brief
        }
        // The provider normally emits one final per item. Consecutive repeated finals add no
        // instruction and cannot consume the task capacity twice.
        if (event.text.isNotBlank() && event.text.trim() != turns.lastOrNull()) turns.add(event.text.trim())
        if (ownerTranscript.length > CallTaskBrief.MAX_CONTEXT_CHARS) {
            throw VoiceBriefingFailure(CallMsg.BRIEF_TOO_LONG())
        }
        return null
    }

    fun cancel() { terminal = true }

    private fun snapshot(): CallTaskBrief {
        if (turns.isEmpty()) return initial ?: throw VoiceBriefingFailure(CallMsg.BRIEF_NOTHING_HEARD())
        val original = initial?.let {
            buildString {
                append("Original: \n target:").append(it.goal)
                if (it.questions.isNotEmpty()) append("\n must ask:").append(it.questions.joinToString("\n"))
                if (it.context.isNotEmpty()) append("\n background:").append(it.context)
                if (it.constraints.isNotEmpty()) append("\n limit:").append(it.constraints)
                append("\n adds (conflict is the master's later) to the oral statement: \n")
            }
        }.orEmpty()
        val full = original + ownerTranscript
        if (full.length > CallTaskBrief.MAX_CONTEXT_CHARS) {
            throw VoiceBriefingFailure(CallMsg.BRIEF_TOO_LONG())
        }
        // Keep every owner instruction verbatim, including corrections and boundaries. Model
        // clarifications never enter the task as if they were owner-confirmed facts.
        return CallTaskBrief(goal = "I'm gonna do this call as the owner says", context = full).validatedSnapshot()
    }

    companion object {
        const val PROMPT = "You're a telephone assistant, ULTRON-PRO. You're talking to the phone owner on the pre- dialup mission, but you're not dialling." +
            "Questions are briefly asked about the objectives of the mission, the necessary questions, the context and the matters that cannot be committed; only one question is asked at a time, which is really missing." +
            "The master's modification covers the earlier statement that any proposal you make must be a recommendation and does not give a factual account of speculation." +
            "The owner may have multiple conversations, and after the termination, he may not be able to complete the change or change the content; he may not be able to understand the content, and he may not be able to complete the assignment. " +
            "Hear continuously before the master has given his express authority, without saying `over' `over' or urging the master to end, or not for the master's decision to be finished." +
            "You can't claim to have dialed or done anything, and you can't do any phone control. The owner will only authorize it if he says \"I'm done.\"" +
            "And do not speak for the master, nor let him substitute another word of confirmation. First, say, \"I am listening to this call.\""
        const val GREETING = "Please tell me what this phone call is about. I'm listening."

        /** Prompts for explaining the dialogue: the Chinese interface uses the original Chinese prompts; other languages give the model English prompts and let it speak in that language. [greeting] is the opening line of the app. */
        fun promptFor(languageTag: String?, greeting: String = GREETING): String {
            if (CallPolicy.isChineseLanguage(languageTag)) return PROMPT
            val lang = java.util.Locale.forLanguageTag(languageTag!!).getDisplayLanguage(java.util.Locale.ENGLISH).ifBlank { "English" }
            return "You are phone assistant ULTRON-PRO. Right now you are only taking a pre-call briefing from the phone owner; no call has been dialed yet. " +
                "Speak concisely in $lang. Ask only one truly missing question at a time about goal, must-ask questions, context, or constraints. " +
                "Owner corrections override earlier statements. Never claim you already dialed or completed anything. " +
                "Wait until the owner says \"I'm done, make the call\" on its own to authorize dialing; never say it for them or suggest shortcuts. " +
                "Start by saying: $greeting"
        }

        /** The owner has filled out the explanation, and it is attached to the prompt only for context; the language is the same as [promptFor]. */
        fun briefContext(brief: CallTaskBrief, languageTag: String?): String =
            if (CallPolicy.isChineseLanguage(languageTag)) {
                "\nThe following is the explanation that the owner has filled in, for context only:\nGoal: ${brief.goal}\n" +
                    "Required: ${brief.questions.joinToString(";")}\nContext: ${brief.context}\nRestrictions: ${brief.constraints}"
            } else {
                "\nThe owner has already filled in this briefing; use it only as context for this conversation:\nGoal: ${brief.goal}\n" +
                    "Must ask: ${brief.questions.joinToString("; ")}\nBackground: ${brief.context}\nConstraints: ${brief.constraints}"
            }
    }
}

internal class VoiceBriefingFailure(val safeMessage: CallText) : Exception(safeMessage.model), CallTextError {
    override val text: CallText get() = safeMessage
}
