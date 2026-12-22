package com.wangzan101.ultronpro.core.learn.memory

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Cross-cycle confirmation of the statements in the interface languages(The statement is... [MemoryConfirmations])。The Chinese match is behind each sentence.。
 * It's true and true. [UserUtterances.addPreviousConfirmation] and [containsMemoryQuote] Judgement:It's registered.,The quotes are for confirmation.。
 */
class MemoryConfirmationsTest {
    /** Previous round of user responses [text]、And the last round of assistants said, [proposal] Time,That answer was not registered.。 */
    private fun registered(text: String, proposal: String): Boolean {
        val said = UserUtterances().apply { addPreviousConfirmation(text, proposal, "succeeded"); add("Write it down.") }
        return said.containsMemoryQuote(text.trim())
    }

    private val ask = "Do you want to remember this address??" // The assistant's question.,Languages spoken(- With a question mark.)

    /** Start with certainty.、The whole sentence is not denied.:We'll need to sign up.。 */
    private fun yes(proposal: String = ask, vararg texts: String) = texts.forEach { assertTrue(it, registered(it, proposal)) }

    /** General statements、Request、Questions:I don't know.,I can't sign in.。 */
    private fun notYes(proposal: String = ask, vararg texts: String) = texts.forEach {
        assertFalse("confirms: $it", MemoryConfirmations.confirms(it)); assertFalse("registered: $it", registered(it, proposal))
    }

    /** Negative.、Correct or「Not yet.」:Not registered。 */
    private fun no(vararg texts: String) = texts.forEach { assertTrue("negates: $it", MemoryConfirmations.negates(it)); assertFalse("registered: $it", registered(it, ask)) }

    /** Start with certainty.、There's a negative back there.:Not registered。 */
    private fun mixed(proposal: String = ask, vararg texts: String) = texts.forEach {
        assertTrue("confirms: $it", MemoryConfirmations.confirms(it)); assertFalse("registered: $it", registered(it, proposal))
    }

    /** There's no denying that.。 */
    private fun clean(vararg texts: String) = texts.forEach { assertFalse("negates: $it", MemoryConfirmations.negates(it)) }

    private fun proposals(vararg texts: String) = texts.forEach { assertTrue("proposal: $it", MemoryConfirmations.isProposal(it)) }

    private fun notProposals(vararg texts: String) = texts.forEach { assertFalse("proposal: $it", MemoryConfirmations.isProposal(it)) }

    @Test fun languages() {
        assertEquals(listOf("zh-en", "zh-Hant", "ja", "ko", "ru", "es", "pt", "tr", "ar", "fa", "vi", "id"), MemoryConfirmations.languages)
    }

    // English, Chinese:It's here. UserUtterances Three of them are the same.,Behave yourself.
    @Test fun chineseAndEnglishUnchanged() {
        yes("I suggest you write down this address.,What do you think??", "Okay.,Remember that.", "Yeah.，Okay.，Zhui", "Okay.，My family lives in Zhang Jiang Road.100No. No.", "Yeah.")
        yes("Shall I remember your address?", "Sure", "Okay, got it", "Yes, please remember it")
        notYes("Do you want to remember this address??", "My family lives in Zhang Jiang Road.100No. No.", "Remember this address.", "My address is Zhangjiang 100")
        no("No, I'm fine.，Thank you.", "Okay.，But don't forget it.", "Sure, but not the office one", "Stop")
        mixed("Do you want to remember this address??", "Okay.，But don't forget it.")
        proposals("I suggest you write down this address.", "Shall I remember your address?", "I can remember it for you")
        notProposals("You've saved the address.。", "I have saved your address.")
    }

    @Test fun traditionalChinese() {
        val askHant = "I suggest you write down this address." // I suggest you write down this address.(No question mark.)
        yes(askHant, "Okay.，I live in Zhang Jiang Road.100No, no, no.", "Yeah.", "Yeah.，The address is Zhang Jianglu.100No, no, no.", "Yeah.", "No problem.") // Okay. / Yeah. / Yeah. / Yeah. / Sure.
        notYes(askHant, "I live in Zhang Jiang Road.100No, no, no.", "Remember this address.") // I live in Zhang Jiang Road.100No. No. / Remember this address.
        no("No, I'm fine.，Thank you.", "Don't remember that.", "Don't remember.") // No, I'm fine.，Thank you. / Don't remember that. / Don't remember.
        mixed(askHant, "Okay.，But don't remember.") // Okay.，But don't remember.
        clean("Okay.，I live in Zhang Jiang Road.100No, no, no.")
        proposals("I suggest you write down this address.", "Do you want me to remember this address?", "Do you need to remember?", "I can help you remember.") // I suggest.… / Do you want me to remember?… / Do you need to remember? / I can help you remember.
        notProposals("I already remember this address.") // I've already remembered this address.
    }

    @Test fun japanese() {
        val askJa = "Homes。" // Shall I write down the address?？(No question mark questions.)
        yes(askJa,
            "- I'm in.、Zhang Jiang Road100No. No. No.", // Yes.，It's called Zhang Jianglu.100No. No.
            "- I'm in.、I'm sorry.", "I'm not sure I'm going to be able to do this.", // Yes.，Please.
            "Zenium、- Your Highness.", // Yes.，That's right.
            "Zenium、I'm sorry.", // Yeah.，Remember for me.
            "I'm sorry.", // I'm sure you'll be grateful.
            "I'm sorry.", // Please.
            "Middle-Choose", // Yeah.
            "Zenium", // I see.
            "Zenium、- I'm in.、The government's wish is to be seen as a success.", // Aah!，Yes.，Please.
        )
        notYes(askJa,
            "Zhang Jiang Road100No. No. No.", // It's called Zhang Jianglu.100No. No.
            "The center of the air is now.", // Please don't remember.
            "Midtown", // No, I'm fine.(It could be a refusal.)
            "The government has been trying to get us out of here.？", // Is that all right?？
            "The center of the air is now.", // Please remember.
        )
        no("Midtown、- It's against the rules.", // No, no.，No, no, no.
            "The center of the air is now.", // Please don't remember.
            "Structure", // No, I'm fine.
            "It's a twilight.", // No need.
            "I'm in the middle of the day.", // Please stop.
            "Forget about the middle of the day.", // Please forget.
        )
        mixed(askJa, "- I'm in.、The place of the hand is in violation of the Chinese government.") // Yes.，But it's not the right address.
        clean("- I'm in.、The middle of the city.", // Yes.，That'll do.
            "- I'm in.、\"In the middle of the middle of the middle.\"。I'm in the middle of the day.", // Yes.，Yeah.。Remember,
            "The house is in violation of Chang Jiang Road.100No. No. No.", // It's the address of Zhang Jianglu.100No. No.
        )
        proposals("Homes。", "I'm a middle school girl.？", "Zenium。", "Homes。", "Zhang Jiang Road100No. No. No.？")
        notProposals("Homes。", "The Queen of the City.。", "Zenium。")
    }

    @Test fun korean() {
        val askKo = "주소를 기억해 둘까요?" // Shall I write down the address?？
        yes(askKo,
            "네, 주소는 장강로 100호예요", // Yes.，It's called Zhang Jianglu.100No. No.
            "예, 기억해 주세요", // Yes.，Remember,
            "좋아요", // Okay.
            "그래요, 기억해 주세요", // Okay.，Remember,
            "부탁드려요", // Please.
            "물론이죠", // Sure.
            "맞아요, 장강로 100호 맞아요", // Yeah.，It's Zhang Jianglu.100No. No. No.
        )
        notYes(askKo, "주소는 장강로 100호예요", "기억해 주세요", "어? 뭐라고요?") // It's called Zhang Jianglu.100No. No. / Remember, / What?？What did you say?？
        no("아니요, 아니에요", // No, it's not.
            "하지 마세요", // Please don't.
            "기억하지 마세요", // Please don't remember.
            "필요 없어요", // No need.
            "그만둬요", // Forget it.
            "아직은요", // Not yet.
        )
        mixed(askKo, "네, 하지만 주소가 달라요") // Yes.，But it's different.
        clean("네, 주소는 장강로 100호예요", "네, 잊지 마세요", "네, 그만큼은 기억해 주세요") // Yes.，Please don't forget. / Yes.，Remember that.
        proposals("주소를 기억해 둘까요?", "제가 기억해 둘게요.", "기억해 두면 좋을 것 같아요.", "원하시면 기억해 드릴게요.")
        notProposals("주소를 기억해 두었어요.") // I've got the address.
    }

    @Test fun russian() {
        val askRu = "Могу запомнить ваш адрес." // I can remember your address.(No question mark.)
        yes(askRu,
            "Да, адрес — Чжанцзянлу 100", // Yes.，The address is Zhang Jianglu.100No. No.
            "Конечно", // Sure.
            "Давайте", // Yeah.
            "Хорошо, запомните", // Okay.，Write it down.
            "Согласен", // Agreed.
            "Всё верно", // Everything.
        )
        notYes(askRu, "Мой адрес Чжанцзянлу 100", "Запомните мой адрес", "Да ну тебя") // My address is Zhang Jianglu.100No. No. / Please remember my address. / Come on.
        no("Нет, не надо", // No, no.，No, I'm fine.
            "Не сейчас", // Not now.
            "Стой", // Wait.
            "Забудь", // Forget it.
            "Пока нет", // Not yet.
            "Спасибо, не надо", // Thank you.，No, I'm fine.
        )
        mixed(askRu, "Да, но адрес другой") // Yes.，But the address is another.
        clean("Да, адрес совпадает", "Да, конечно, запомните") // Yes.，The address is right. / Yes.，Sure.，Write it down.
        proposals("Могу запомнить ваш адрес.", "Хотите, я запомню адрес?", "Предлагаю сохранить адрес.", "Стоит ли запомнить адрес?", "Мне запомнить это?")
        notProposals("Я запомнил ваш адрес.", "Адрес сохранён.") // I remember your address. / Address saved
    }

    @Test fun spanish() {
        val askEs = "Puedo recordar tu dirección." // I can remember your address.(No question mark.)
        yes(askEs,
            "Sí, vivo en la calle Zhangjiang 100", // Yes.，I live in Zhang Jiang Road.100No. No.
            "Si, claro", // Yes.，Sure.(No accent. sí)
            "Vale", // Okay.
            "Claro", // Sure.
            "De acuerdo", // Agreed.
            "Perfecto", // Good.
            "Me parece bien", // I think so.
            "Correcto", // Yeah.
            "Claro que sí, guárdalo", // Sure.，Save it.
        )
        notYes(askEs, "Si puedes, recuérdalo", "Vivo en la calle Zhangjiang 100", "Recuerda mi dirección") // If you can, just remember.(There's no accent. si Yes.「If」)/ I live here.… / Remember my address.
        no("Mejor no", // Or not.
            "Todavía no", // Not yet.
            "Olvídalo", // Forget it.
            "Ahora no", // Not now.
            "Espera", // Wait.
        )
        mixed(askEs, "Sí, pero no la guardes") // Yes.，But don't save it.
        clean("Sí, exactamente") // Yes.，Exactly.
        proposals("Puedo recordar tu dirección.", "¿Quieres que recuerde tu dirección?", "Te sugiero guardarla.", "¿Qué te parece si la guardo?", "Sería buena idea guardarla.")
        notProposals("He guardado tu dirección.", "Tu dirección está guardada.") // I've saved your address. / Your address is saved.
    }

    @Test fun portuguese() {
        val askPt = "Posso guardar a tua morada." // I can save your address.(No question mark.)
        yes(askPt,
            "Sim, moro na rua Zhangjiang 100", // Yes.，I live in Zhang Jiang Road.100No. No.
            "Claro", // Sure.
            "Com certeza", // Sure.
            "De acordo", // Agreed.
            "Tá bom", // Okay.
            "Está bem", // Okay.
            "Pode guardar", // It's a good memory.
            "Sem problema", // Sure.
        )
        notYes(askPt, "Moro na rua Zhangjiang 100", "Guarda a minha morada", "Pode ser") // I live in Zhang Jiang Road.100No. No. / Save my address. / Yeah, I guess so.(Maybe.「We'll talk later.」)
        no("Não", "Melhor não", "Esquece", "Ainda não", "Por enquanto não") // No, no. / Or not. / Forget it. / Not yet. / Not for now.
        mixed(askPt, "Sim, mas mais tarde") // Yes.，But later.
        clean("Sim, moro na rua Zhangjiang 100")
        proposals("Posso guardar a tua morada.", "Queres que eu guarde a morada?", "Quer que eu lembre a morada?", "Que tal eu guardar isso?")
        notProposals("Guardei a tua morada.", "A morada está guardada.") // I saved your address. / Address saved
    }

    @Test fun turkish() {
        val askTr = "Kaydedeyim mi" // Shall I save it?？(No question mark questions.)
        yes(askTr,
            "Evet, adresim Zhangjiang Caddesi 100", // Yes.，My address is Zhang Jianglu.100No. No.
            "Tabii", "Tabi ki", // Sure.
            "Tamam", // Okay.
            "Olur", // Yeah.
            "Elbette", // Sure.
            "Peki", // Okay.
            "Doğru", // Yeah.
        )
        notYes(askTr, "Olur mu?", "Adresim Zhangjiang Caddesi 100") // Is that okay?？/ My address is Zhang Jianglu.100No. No.
        no("Hayır", // No, no.
            "Yapma", // Don't do it.
            "Gerek yok", // No need.
            "Unut", // Forget it.
            "Olmaz", // No way.
            "Dur", // Wait.
            "Şimdilik değil", // Not now.
        )
        mixed(askTr, "Evet ama sonra") // Yes.，But we'll talk later.
        clean("Evet, adresim Zhangjiang Caddesi 100")
        proposals("Kaydedeyim mi?", "Adresinizi hatırlayayım mı?", "Hatırlayabilirim.", "İster misiniz?", "Bunu kaydedeyim mi")
        notProposals("Adresinizi kaydettim.", "Tamam, kaydoldu.") // I saved your address. / Okay.，Saved
    }

    @Test fun arabic() {
        val askAr = "هل أحفظ هذا العنوان" // Should I save this address?？(No question mark questions.,«هل» It's a question.)
        yes(askAr,
            "نعم، عنواني هو تشانغجيانغ 100", // Yes.，My address is Zhang Jianglu.100No. No.
            "بلى", // Yes.
            "أجل", // Yes.
            "حسناً، احفظه", // Okay.，Save it.(With pronunciation)
            "طيب", // Okay.
            "تمام", // Okay.
            "موافق", // Agreed.
            "أكيد", // Sure.
            "حاضر", // Okay.
            "لا مشكلة، احفظه", // Sure.，Save it.
            "نَعَمْ، عَنْوانِي هُوَ تْشَانْغْجِيَانْغ", // Yes.，My address is Zhang Jianglu.(The whole sentence with a pronunciation symbol)
        )
        notYes(askAr, "عنواني هو تشانغجيانغ 100") // My address is Zhang Jianglu.100No. No.
        no("لا", // No, no.
            "لا داعي", // No need.
            "لن أفعل", // I won't do it.
            "إلغاء", // Cancel
            "انسَ ذلك", // Forget it.
            "ليس الآن", // Not now.
            "بدون", // Don't.
        )
        mixed(askAr, "نعم، لكن لا تحفظ العنوان") // Yes.，But don't save this address.
        mixed("هل أحفظ هذا العنوان؟", "حسناً، لا تحفظ") // Okay.，But don't save it.(Arabic question mark «؟» That's a question.)
        clean("نعم، عنواني هو تشانغجيانغ 100", "لا مشكلة، احفظه", "نعم، هذا صحيح") // Yes.，That's right.
        proposals("هل أحفظ هذا العنوان؟", "هل أحفظ هذا العنوان", "أقترح أن أحفظ العنوان.", "يمكنني حفظ العنوان.")
        notProposals("حفظت العنوان.", "تم حفظ العنوان.") // I saved the address. / Address saved
    }

    @Test fun persian() {
        val askFa = "بهتره آدرس را یادت باشه." // You better remember this address.(No question mark.)
        yes(askFa,
            "بله، آدرسم چانگجیانگ ۱۰۰ است", // Yes.，My address is Zhang Jianglu.100No. No.
            "آره", // Yes.
            "باشه", // Okay.
            "حتماً", // I'm sure.
            "خوبه", // Okay.
            "درسته", // Yeah.
            "قبول", // Agreed.
            "مشکلی نیست", // Sure.
        )
        notYes(askFa, "آدرسم چانگجیانگ ۱۰۰ است") // My address is Zhang Jianglu.100No. No.
        no("نه", // No, no.
            "نکن", // Don't do it.
            "یادت نباشه", // Don't remember.
            "لغو", // Cancel
            "فراموش کن", // Forget it.
            "لازم نیست", // No need.
            "الان نه", // Not now.
        )
        mixed(askFa, "بله، اما یادت نباشه") // Yes.，But don't remember.
        mixed(askFa, "باشه ولی یادت نباشه") // Okay.，But don't remember.
        clean("بله، آدرسم چانگجیانگ ۱۰۰ است", "بله، خانه‌ات چانگجیانگ ۱۰۰ است") // Yes.，Your family is in Zhang Jianglu.100No. No.(Zero-wide connector)
        proposals("می‌توانم آدرس را به خاطر بسپارم.", "آیا می‌خواهی آدرس را یادت باشد؟", "بهتره آدرس را یادت باشه.", "این آدرس رو به خاطر بسپارم")
        notProposals("آدرس را به خاطر سپردم.", "به خاطر داشتن آدرس مهم است.") // I remember this address. / It's important to remember the address.
    }

    @Test fun vietnamese() {
        val askVi = "Lưu lại nhé" // I saved it.(No question mark questions.)
        yes(askVi,
            "Vâng, địa chỉ của mình là Zhangjiang 100", // Yes.，My address is Zhang Jianglu.100No. No.
            "Dạ", // Yes.
            "Được", // Yeah.
            "Đúng rồi", // Yeah.
            "Đồng ý", // Agreed.
            "Ổn", // Sure.
            "Hay đấy", // Good.
            "Ổn, nhớ giúp nhé", // Sure.，Just remember for me.
        )
        notYes(askVi, "Địa chỉ của mình là Zhangjiang 100", "Được không?", "Cứ nhớ đi", "Vang, ban nho giup dia chi nha") // My address is...… / Is that okay?？/ Write it down. / No voice sign.「Yes.，Take the address.」
        no("Không", "Chưa", "Đừng", "Thôi", "Quên đi", "Chưa cần", "Bỏ đi") // No, no. / Not yet. / Don't. / Forget it. / Forget it. / Not yet. / Go away.
        mixed(askVi, "Vâng, nhưng để sau") // Yes.，But we'll talk later.
        clean("Không vấn đề gì", "Đúng rồi, hãy nhớ giúp") // Sure. / Yeah.，Remember for me.
        proposals("Mình có thể nhớ địa chỉ này.", "Mình nên nhớ địa chỉ này không?", "Lưu lại nhé", "Được không")
        notProposals("Mình đã lưu địa chỉ.", "Địa chỉ đã được lưu.") // I've already saved the address. / Address saved
    }

    @Test fun indonesian() {
        val askId = "Mau saya catat?" // Do you want me to write it down?？
        yes(askId,
            "Iya, alamat saya Zhangjiang 100", // Yes.，My address is Zhang Jianglu.100No. No.
            "Ya, catat", // Yes.，Write it down.
            "Boleh", "Boleh, catat", // Yeah. / Yeah.，Write it down.
            "Silakan catat", // Please write down.
            "Tentu", // Sure.
            "Setuju", // Agreed.
            "Benar", // Yeah.
            "Sip", // Okay.
            "Mantap", // Good.
        )
        notYes(askId,
            "Boleh tolong catat alamat saya?", // Can you write down the address for me?？(「boleh」 There's something else in the back.,It's a request, not a confirmation.)
            "Yang tadi jangan dicatat", // Don't remember that one.
            "Alamat saya Zhangjiang 100", // My address is Zhang Jianglu.100No. No.
            "Mas, tolong catat alamatnya", // Brother，Write down the address for me.(「Mas」 It's a name.)
        )
        no("Tidak", "Jangan", "Belum", "Batal", "Salah", "Nanti saja", "Lupakan saja") // No, no. / Don't. / Not yet. / Cancel / Wrong. / We'll talk later. / Forget it.
        mixed(askId, "Iya, tapi jangan alamat kantor") // Yes.，But don't write down the address.
        clean("Iya, alamat saya Zhangjiang 100")
        proposals("Apakah kamu ingin saya mencatatnya?", "Maukah saya catat?", "Saya bisa mencatat alamatmu.", "Sebaiknya alamat ini dicatat.", "Boleh saya catat?")
        notProposals("Saya sudah mencatat alamatmu.", "Alamat sudah tersimpan.") // I've already got your address. / Address saved
    }

    /**
     * Each language(Language Block)Groups:The user is sure in that language.,The assistant suggested that language in the last round.、No question marks.,And we'll sign in.。
     * You can't just ask a question mark.;Add a new language,It has to be added here.,Otherwise, the first claim will be reported.。
     */
    private val unpunctuatedNativeTurns: Map<String, Pair<List<String>, List<String>>> = mapOf(
        "zh-en" to (listOf("Okay.，My family lives in Zhang Jiang Road.100No. No.", "Sure, it's Zhangjiang 100") to
            listOf("I suggest you write down this address.", "I can remember it for you")),
        "zh-Hant" to (listOf("Okay.，I live in Zhang Jiang Road.100No, no, no.", "Yeah.") to
            listOf("I suggest you write down this address.", "I can help you remember.")),
        "ja" to (listOf("- I'm in.、Zhang Jiang Road100No. No. No.", "Zenium") to
            listOf("Homes。", "Zenium。")),
        "ko" to (listOf("네, 주소는 장강로 100호예요", "좋아요") to
            listOf("제가 기억해 둘게요.", "원하시면 기억해 드릴게요.")),
        "ru" to (listOf("Да, адрес — Чжанцзянлу 100", "Конечно") to
            listOf("Могу запомнить ваш адрес.", "Предлагаю сохранить адрес.")),
        "es" to (listOf("Sí, vivo en la calle Zhangjiang 100", "Claro") to
            listOf("Puedo recordar tu dirección.", "Te sugiero guardarla.")),
        "pt" to (listOf("Sim, moro na rua Zhangjiang 100", "Claro") to
            listOf("Posso guardar a tua morada.", "Sugiro guardar a morada.")),
        "tr" to (listOf("Evet, adresim Zhangjiang Caddesi 100", "Tamam") to
            listOf("Adresini kaydedeyim mi", "Hatırlayabilirim.")),
        "ar" to (listOf("نعم، عنواني هو تشانغجيانغ 100", "موافق") to // Yes.，My address is Zhang Jianglu.100No. No. / Agreed.
            listOf("هل أحفظ هذا العنوان", "يمكنني حفظ العنوان.", "أقترح أن أحفظ العنوان.")), // Should I save this address? / I can save an address. / I suggest you save the address.
        "fa" to (listOf("بله، آدرسم چانگجیانگ ۱۰۰ است", "باشه") to // Yes.，My address is Zhang Jianglu.100No. No. / Okay.
            listOf("می‌توانم آدرس را ذخیره کنم.", "می‌توانم آدرس را به خاطر بسپارم.", "بهتره آدرس را یادت باشه.")), // I can save an address. / I can remember the address. / You better remember the address.
        "vi" to (listOf("Vâng, địa chỉ của mình là Zhangjiang 100", "Đồng ý") to
            listOf("Mình lưu địa chỉ này nhé", "Mình có thể nhớ địa chỉ này.")),
        "id" to (listOf("Iya, alamat saya Zhangjiang 100", "Setuju") to
            listOf("Saya bisa mencatat alamat ini.", "Sebaiknya alamat ini dicatat.")),
    )

    @Test fun everyLanguageRegistersAnUnpunctuatedNativeProposal() {
        assertEquals(MemoryConfirmations.languages.toSet(), unpunctuatedNativeTurns.keys)
        for ((lang, turns) in unpunctuatedNativeTurns) {
            val (replies, proposals) = turns
            for (proposal in proposals) {
                assertFalse("$lang The proposal should not be asked.: $proposal", proposal.any { it in "?？؟" })
                for (reply in replies) assertTrue("$lang: 「$reply」 ← 「$proposal」", registered(reply, proposal))
            }
        }
    }

    // Words are positive.(Okay.、예)We'll need to sign up.,It's just not enough. 2 Not a word.——That's the rule of the quote.,I don't think I didn't recognize him.
    @Test fun oneLetterConfirmationsAreRecognisedButTooShortToQuote() {
        for (text in listOf("Okay.", "예", "응")) assertTrue(text, MemoryConfirmations.confirms(text))
        assertFalse(UserUtterances().apply { addPreviousConfirmation("Okay.", ask, "succeeded") }.containsMemoryQuote("Okay."))
    }

    // Any language is rejected.,I don't ask what language that is.
    @Test fun aNegationInAnyLanguageVetoes() {
        for (text in listOf("Yes, pero no lo guardes", "Sure, ama sonra", "Okay, nhưng để sau", "Okay., tapi jangan", "- I'm in.、but not now", "네, no")) {
            assertTrue(text, MemoryConfirmations.negates(text))
            assertFalse(text, registered(text, ask))
        }
    }
}
