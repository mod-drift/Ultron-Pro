package com.wangzan101.ultronpro.calls

import com.wangzan101.ultronpro.i18n.ResFileTexts
import java.io.File
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CallFarewellPolicyTest {
    @Test fun recognizesCompleteDirectClosingsInNaturalSpeech() {
        listOf(
            "Goodbye. ", "Bye-Bye! ", "Bye bye", "Okay thank you bye", "Thank you and bye! ", "Goodbye and thank you! ",
            "Okay, then. Bye.", "I'm done here. I'll talk to you later. Bye.",
            "I'll hang up", "I'm hanging up.", "Hang up!", "You can hang up now.",
            "Please help me hang up the phone. ", "Please hang up the phone. ", "Please hang up. ", "You can end this call. ",
        ).forEach { assertTrue(it, CallFarewellPolicy.isExplicitCallerFarewell(it)) }
    }

    @Test fun seeYouAtAnAgreedTimeAndALoneGoodbyeCloseTheAssistantTurn() {
        listOf(
            "Hmm, okay. OK, thank you, see you on Friday. ", "Okay, thank you, bye! ", "Sorry to trouble you, bye! ",
            "Okay, I'll see you then.", "Thank you. See you tomorrow.", "I'll hang up and call you later. Bye.", "Okay, see you later",
            "Xie Xie, Nashu Gomi. ", "Good, Star Period Six Views",
            // The big Friday "Friday": The same regular style of the big fonts
            "Xie Xie Yun, Na week gomi. ", "Good, see the weekend. ",
        ).forEach { assertTrue(it, CallFarewellPolicy.isAssistantClosing(it)) }
        listOf(
            "So we'll meet and talk tomorrow?", "Can I see you Friday?", "Okay, 6:30 Friday night.", "Can you order me a Saturday at 6:30?",
            "You can say it again: see it again.", "How to say it, see it again.", "See it again", "Good, pay it.",
        ).forEach { assertFalse(it, CallFarewellPolicy.isAssistantClosing(it)) }
    }

    @Test fun ordinaryAcknowledgementsAndOpenEndedClosuresAreNotHangupConsent() {
        listOf("", "。", "Okay", "Okay, thanks.", "Sure", "I'm done.", "Let's do it.",
            "I'll talk to you later", "Bye", "Hang up", "It's okay. Thanks for the hard work", "Over").forEach {
            assertFalse(it, CallFarewellPolicy.isExplicitCallerFarewell(it))
        }
    }

    @Test fun questionsNegationsAndQuotesDoNotTriggerHangup() {
        listOf(
            "Would you like to see it again?", "Currently be able to disconnect the phone", "Can I do it again?", "Would you like to see it again?", "Can I do it again?",
            "Don't hang up the phone.", "Hold on.", "I haven't said goodbye yet", "I'm not asking you to hang up",
            "\"Bye.\"", "He said goodbye", "I'll have him hang up", "He said, \"You hang up.\"", "Please write down the word \"goodbye.\"",
            "Can you hang up and call me back? Bye", "It's okay. Don't hang up. Bye",
        ).forEach { assertFalse(it, CallFarewellPolicy.isExplicitCallerFarewell(it)) }
    }

    @Test fun traditionalChineseReportedOrSuggestedClosingsAreNotAssistantClosings() {
        // Repeat what you say and teach
        val reported = listOf(
            "And then, thank you, let's do this.", "When you meet the sales phone, you can say, \"Thank you, that's all we're talking about.\"",
            "For example, thank you, so let's do it.", "Please tell them we'll do this first.",
        )
        assertEquals(emptyList<String>(), reported.filter(CallFarewellPolicy::isAssistantClosing))
        listOf("Thank you. Let's do this.", "Thank you. That's all we're talking about.", "Thank you, then.").forEach {
            assertTrue(it, CallFarewellPolicy.isAssistantClosing(it))
        }
    }

    @Test fun talkingUpToHereIsAClosingNotReportedSpeech() {
        // "Speaks here" is the end, not "speaks" as a lesson; simple is the word
        listOf("Then we'll get to the point.", "Okay, that's it.", "Let's get to it.", "Thank you. We're gonna get to the point.").forEach {
            assertTrue(it, CallFarewellPolicy.isAssistantClosing(it))
        }
        listOf("You can say, \"That's all we're talking about.\"", "Tell them we're done here.").forEach {
            assertFalse(it, CallFarewellPolicy.isAssistantClosing(it))
        }
    }

    @Test fun aFarewellWithMoreBusinessStillLeavesTheCallOpen() {
        listOf(
            "Bye. I have a question later", "I'll hang up, but just check it out again", "Okay, three o'clock. Bye",
            "Bye. And ask me about the time", "I was joking about saying goodbye", "So, then. Bye. Hang on!",
            "Goodbye".repeat(60),
        ).forEach { assertFalse(it, CallFarewellPolicy.isExplicitCallerFarewell(it)) }
    }

    @Test fun recognizesMultilingualClosingsAndRejectsNegationsOrQuestions() {
        listOf(
            "Goodbye!", "Bye, thank you!", "Okay, thanks, bye bye.", "I'm hanging up now, bye!",
            "You can hang up now, thank you.", "That's all, see you later!",
            "Gracias, adiós.", "Au revoir, merci!", "Vielen Dank, auf Wiedersehen!",
            "Obrigado, tchau!", "Grazie, arrivederci!", "До свидания, спасибо!",
            "I'm sorry.", "감사합니다. 안녕히 계세요.",
            "धन्यवाद, अलविदा।", "شكرا، مع السلامة", "Terima kasih, sampai jumpa!",
            "Teşekkürler, hoşça kalın!", "Cảm ơn, tạm biệt!", "ขอบคุณครับ ลาก่อน",
        ).forEach { assertTrue(it, CallFarewellPolicy.isExplicitCallerFarewell(it)) }

        listOf(
            "Goodbye?", "Can I hang up?", "Don't hang up!", "Wait, hold on, bye!",
            "Bye, one more question", "Okay, thank you.", "Sounds good.",
            "Ne raccroche pas!", "Nicht auflegen, bitte!", "रुको, फ़ोन मत काटो",
            "He said goodbye.", "\"Goodbye\"", "'Goodbye'",
        ).forEach { assertFalse(it, CallFarewellPolicy.isExplicitCallerFarewell(it)) }

        assertTrue(CallFarewellPolicy.isAssistantClosing("Our time is almost up, let's wrap up here. Goodbye."))
        assertTrue(CallFarewellPolicy.isAssistantClosing("Have a great day!"))
        assertTrue(CallFarewellPolicy.isAssistantClosing("It's almost time. Let's do this"))
        assertTrue(CallFarewellPolicy.isAssistantClosing("زمان ما تقریباً به پایان رسیده، همین‌جا تمام می‌کنیم. خداحافظ."))
        assertTrue(CallFarewellPolicy.isAssistantClosing("Bye~"))
        assertFalse(CallFarewellPolicy.isAssistantClosing("Could you say goodbye?"))
        assertFalse(CallFarewellPolicy.isExplicitCallerFarewell("x".repeat(5000)))
    }

    @Test fun spanishClosingsOpenedWithAnInvertedExclamationMarkAreRecognized() {
        val assistant = listOf("¡Adiós!", "Gracias por su tiempo. ¡Hasta luego!", "Gracias, ¡adiós!")
        val caller = listOf("¡Adiós!", "Gracias, ¡adiós!")
        assertEquals(
            emptyList<String>(),
            assistant.filterNot(CallFarewellPolicy::isAssistantClosing).map { "assistant: $it" } +
                caller.filterNot(CallFarewellPolicy::isExplicitCallerFarewell).map { "caller: $it" },
        )
        // "'and then say goodbye. 'Wait,' or 'said,' or 'same sentence', and it doesn't count
        listOf(
            "¡Espera, adiós!", "¿Ya puedo colgar? ¡Adiós!", "¡No cuelgues!",
            "En español se dice ¡adiós!", "Él dijo: ¡adiós!",
        ).forEach {
            assertFalse(it, CallFarewellPolicy.isAssistantClosing(it))
        }
    }

    @Test fun everyLocalesTimeLimitClosingLineIsRecognized() {
        val folders = File("src/main/res").listFiles { f -> f.isDirectory && File(f, "strings_calls.xml").isFile }!!
            .map { it.name }.sorted()
        assertEquals(15, folders.size)
        folders.forEach { folder ->
            val line = ResFileTexts(folder, Locale.ROOT).strings.getValue("calls_closing_line")
            assertTrue("$folder: $line", CallFarewellPolicy.isAssistantClosing(line))
        }
        assertTrue(CallFarewellPolicy.isAssistantClosing("It's almost time. Let's do this"))
    }

    @Test fun uyghurFarewellsInBothScripts() {
        listOf("بولىدۇ، رەھمەت، خەير خوش", "ماقۇل، خەير خوش", "Bolidu, rehmet, xeyr xosh", "Maqul, tëlëfonni qoyuwëtey").forEach {
            assertTrue(it, CallFarewellPolicy.isExplicitCallerFarewell(it))
        }
        listOf("توختاپ تۇر، خەير خوش", "تېلېفوننى قويۇۋەتمەڭ", "خەير خوش دېگەن نېمە؟", "بولىدۇ", "Xosh dëgen nëme?").forEach {
            assertFalse(it, CallFarewellPolicy.isExplicitCallerFarewell(it))
        }
    }

    @Test fun ambiguousForeignWordsAloneAreNotCallerFarewells() {
        // Say hello to him
        listOf("Buen día", "Ciao!", "I'm sorry", "Colgar", "Desligar", "Hang up", "Пока", "End the call",
            "خوش", "Xosh", "خوش آمدید", "Xosh kelibsiz").forEach {
            assertFalse(it, CallFarewellPolicy.isExplicitCallerFarewell(it))
        }
        listOf("I'll hang up now, bye.", "You can hang up now.", "Vale, voy a colgar.", "Obrigado, vou desligar.",
            "Puedes colgar.", "I'm sorry. I'm sorry.").forEach {
            assertTrue(it, CallFarewellPolicy.isExplicitCallerFarewell(it))
        }
    }
}
