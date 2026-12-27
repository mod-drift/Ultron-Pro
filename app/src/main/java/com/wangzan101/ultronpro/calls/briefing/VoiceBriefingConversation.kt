package com.wangzan101.ultronpro.calls.briefing

import com.wangzan101.ultronpro.calls.CallMsg
import com.wangzan101.ultronpro.calls.CallText
import com.wangzan101.ultronpro.calls.CallTextError

import com.wangzan101.ultronpro.calls.CallPolicy
import com.wangzan101.ultronpro.calls.CallTaskBrief
import com.wangzan101.ultronpro.calls.VolcRealtimeEvent

/** Control is recognized only from a complete current owner turn, never model text. */
internal object VoiceBriefingAuthorization {
    const val PHRASE = "I'm done, you go and fight"
    private val zhPattern = Regex("\u6211\u8bf4\u5b8c\u4e86[\uff0c,\u3001\\s]*\u4f60\u53bb\u6253[\u3002.!\uff01]?")
    // Speech recognition often puts a period between two sentences (I'm done. Make the call.), and just like Chinese, only ignores the blanks and punctuation between the two sentences.
    private val enPattern = Regex("(?i)(?:i['\u2019]?m|i am)?\\s*done[,.!;\\s]+make the call[.!]?")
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
                append("Original explanation: \n Target:").append(it.goal)
                if (it.questions.isNotEmpty()) append("\nMust ask: \n").append(it.questions.joinToString("\n"))
                if (it.context.isNotEmpty()) append("\nBackground:").append(it.context)
                if (it.constraints.isNotEmpty()) append("\nLimitations:").append(it.constraints)
                append("\nAdditional dictation (if there is any conflict, the owner’s later narration shall prevail): \n")
            }
        }.orEmpty()
        val full = original + ownerTranscript
        if (full.length > CallTaskBrief.MAX_CONTEXT_CHARS) {
            throw VoiceBriefingFailure(CallMsg.BRIEF_TOO_LONG())
        }
        // Keep every owner instruction verbatim, including corrections and boundaries. Model
        // clarifications never enter the task as if they were owner-confirmed facts.
        return CallTaskBrief(goal = "Handle this phone task according to the host's complete oral instructions", context = full).validatedSnapshot()
    }

    companion object {
        const val PROMPT = "You are the phone assistant ULTRON-PRO. Now I only have a conversation with the phone owner to explain the task before dialing, and there is no dialing yet." +
            "Briefly ask about the mission objectives, necessary questions, background, and uncommitted items; only ask the truly missing questions one at a time." +
            "The host's modifications cover the previous statement. Any suggestions you make must be stated as suggestions and do not turn speculation into facts." +
            "The host may speak multiple times, continue or modify the explanation after a pause; pauses, failure to recognize the content, understanding of the task, or your own summary do not mean the explanation is over." +
            "Continue to listen until the owner expressly authorizes it. Do not say \"the explanation is complete\" or \"it is over\" or urge the owner to finish. Do not decide for the owner that it is finished." +
            "Do not claim to have dialed or completed the call and do not perform any phone control. The master will only authorize it if he says alone, \"I'm done, you go and fight.\"" +
            "Don't say this for the owner, and don't let the owner use other affirmations instead. Let me start by saying: Please explain what you are going to do on this call. I am listening."
        const val GREETING = "Please explain what this call is about. I'm listening."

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

        /** The owner has already filled in the explanation, and it is attached to the prompt for context only; the language is the same as [promptFor]. */
        fun briefContext(brief: CallTaskBrief, languageTag: String?): String =
            if (CallPolicy.isChineseLanguage(languageTag)) {
                "\nThe following is the explanation that the owner has filled in, for context only: \nTarget: ${brief.goal}\n" +
                    "Required questions: ${brief.questions.joinToString("；")}\nBackground: ${brief.context}\nRestrictions: ${brief.constraints}"
            } else {
                "\nThe owner has already filled in this briefing; use it only as context for this conversation:\nGoal: ${brief.goal}\n" +
                    "Must ask: ${brief.questions.joinToString("; ")}\nBackground: ${brief.context}\nConstraints: ${brief.constraints}"
            }
    }
}

internal class VoiceBriefingFailure(val safeMessage: CallText) : Exception(safeMessage.model), CallTextError {
    override val text: CallText get() = safeMessage
}
