package com.wangzan101.ultronpro.core.general

import com.wangzan101.ultronpro.core.learn.memory.UserUtterances
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Let it be remembered and modified or deleted in various languages. Each sentence is followed by a Chinese comparison. If [Sample.want] is true, it means that the user has made a clear request in this round.
 * Let memorize the sentences according to the usage in [MemoryTools], first press [UserUtterances.quotedClauses] to break up the sentences and then judge them sentence by sentence; the quotations and whole sentences that are changed or deleted are the same.
 * If you want to recognize a new expression, add a row to the table of the corresponding language; if you want to deny a certain language, delete the entire block in [MemoryRequests], and [languages] will prompt you to change it.
 * The Chinese and English terms are governed by the original use cases in MemoryToolsTest and will not be repeated here.
 */
class MemoryRequestsTest {
    private class Sample(val text: String, val want: Boolean, val note: String)

    private fun assertRemember(vararg samples: Sample) {
        for (s in samples) {
            val said = UserUtterances().apply { add(s.text) }
            assertEquals(s.note + "「" + s.text + "」", s.want,
                said.quotedClauses(s.text).any { clauses -> clauses.any(MemoryRequests::asksToRemember) })
        }
    }

    private fun assertEdit(op: String, vararg samples: Sample) {
        for (s in samples) assertEquals("[$op] " + s.note + "「" + s.text + "」", s.want, MemoryRequests.requested(op, s.text, listOf(s.text)))
    }

    @Test fun languages() {
        assertEquals(listOf("zh", "en", "ja", "ko", "ru", "es", "pt", "tr", "ar", "fa", "ug", "vi", "id"), MemoryRequests.languages)
    }

    @Test fun japanese() {
        // ---- Japanese ----
        assertRemember(
            // - Let me remember
            Sample("I'm going to be in the middle of the house", true, "Remember this address"),
            Sample("♪ In the middle of Christmas Eve ♪", true, "Remember my birthday"),
            Sample("The government's memory is in the middle of the day", true, "Take that down, please"),
            Sample("Setup to save theium", true, "Save this setting"),
            Sample("The private guy forgot his friend", true, "Don't forget my allergies"),
            Sample("I'm a little bit of a tanner", true, "Don't write down the address"),
            // Don't remember
            Sample("I'm not sure I'm gonna be able to get a hold of you", false, "Don't remember that message"),
            Sample("The intelligence has been in the middle of the memory", false, "Please don't remember this message"),
            // Ask, make statements, just mention "remember."
            Sample("- What's the matter?", false, "Do you remember that address?"),
            Sample("In the middle of the private life", false, "I don't remember that"),
            Sample("Yesterday?", false, "Do you remember yesterday?"),
            Sample("I'm not sure I'm gonna be able to remember", false, "How do you work with your memory function?"),
            Sample("I'm not sure I can remember", false, "Tell me about memories"),
            // The sample: the person who speaks must remember, the person who speaks, the person who speaks, the person who speaks, the person who speaks, the person who speaks, the person who speaks, the person who speaks, the person who speaks, the person who speaks, the person who speaks, the person who speaks, the person who speaks, the person who speaks, the person who speaks, the person who speaks, the person who speaks, the person who speaks, the person who speaks, the person who speaks, the person who speaks, the person who speaks, the person who speaks, the person who speaks, the person who speaks, the person who speaks, the person who speaks, the person, the person who speaks, the person, the person, the person who speaks, the person, the person, the person, the person, the person, the person, the person, the person, the person, the person, the person, the person, the person, the person, the person, the person, the person, the person, the person, the person, the person, the person, the person, the person, the person, the person, the person, the person, the person, the person, the person, the person, the
            Sample("I'm sorry, my friend", false, "I'll remember that"),
            Sample("Tomorrow's the day", false, "I'll remember by tomorrow"),
            Sample("Heartbreak", false, "Remember, everyone"),
            Sample("I'm not a fool", false, "I'm gonna remember this"),
            Sample("I'm going to be in the neighborhood", true, "You should remember this address"),
            Sample("A tatter?", true, "Can you remember this for me?"),
            Sample("Yesterday's friend, a friend of mine", false, "You remember yesterday?"),
            Sample("I'm sorry", false, "Is that address in your memory?"),
        )
        assertEdit(
            "update",
            // Let's change /. Let's delete it
            Sample("The family home is a new place to remember", true, "Change the address memory to a new one"),
            Sample("Tomorrow, we'll set up a memory correction", true, "Change the memory of tomorrow's schedule"),
            Sample("The memory of the Republic is short of a tweak", true, "Shorten that memory a little bit"),
            //Do not allow modification or deletion
            Sample("The memory of the Republic is more incorruptible", false, "Don't change that memory"),
            // No mention of deletion
            Sample("I'm not sure I'm gonna be able to do this", true, "If I move, I'll change the address"),
            Sample("The memory of the Republic is more in the middle of the world", true, "That memory must be changed"),
            Sample("Memory compilation?", false, "Where's the editing page for memory?"),
            Sample("The memory of the Republic is in the middle of the circle", false, "Don't touch that memory"),
            Sample("The memory of the house is a compilation of the wishes of the Chinese people", true, "Please edit the memory of the address"),
        )
        assertEdit(
            "delete",
            // Let's change /. Let's delete it
            Sample("The memory of the ancient dwellings is being cut off", true, "I'm gonna take the memory off the old address"),
            Sample("The memory is gone", true, "Get rid of that memory"),
            Sample("I'm sorry for my birthday", true, "Forget my birthday"),
            //Do not allow modification or deletion
            Sample("The memory of the public has destroyed the heart of the day", false, "Don't forget that memory"),
            Sample("The memory of the house is ablaze the friends of the middle school", false, "Don't delete the address"),
            Sample("The court is in the middle of the house", false, "Keep As You"),
            // Just asking
            Sample("\"The government's memory is removed\" is a word, a word, a word", false, "What would you do if I said, \"Delete that memory\"?"),
            // No mention of deletion
            Sample("The memory of the government, the hand of the king?", false, "When did you save that memory?"),
            Sample("In the process of the destruction of the memory?", true, "Can you erase that memory?"),
            Sample("\"Strike the tumble\" is a word?", false, "What if you say \"delete\"?"),
            Sample("The ancient dwellings were cut off from the tatters", true, "The old address must be deleted"),
            Sample("The memory of the Republic is broken", false, "I'll keep that memory"),
            Sample("Cut the top of the line?", false, "Where's the deleted button?"),
            Sample("The memory of the public is removed", true, "Remove that memory"),
            Sample("Cutting the tweezers means?", false, "What do you mean, \"delete\"?"),
        )
    }

    @Test fun korean() {
        // ---- 한국어 ----
        assertRemember(
            // - Let me remember
            Sample("이 주소 기억해 줘", true, "Remember this address"),
            Sample("제 생일을 기억해 두세요", true, "Remember my birthday"),
            Sample("이거 꼭 기억해놔", true, "You must keep this in mind"),
            Sample("저는 고양이 알레르기가 있으니까 잊지 마세요", true, "I'm allergic to cats. Don't forget"),
            Sample("이 정보는 저장해 둬", true, "Keep this information"),
            Sample("그건 기억하지 말고, 이것만 기억해", true, "That's all. That's all"),
            Sample("이거 기억하고 있어 줘", true, "This helps me keep it in mind"),
            // Don't remember
            Sample("이건 기억하지 마세요", false, "This one"),
            Sample("그 정보는 저장하지 마", false, "Don't save that information"),
            Sample("이건 잊어버려", false, "Forget about it"),
            Sample("기억에서 지워 버려", false, "Remove it from memory"),
            // Ask, talk, just mention "sniff."
            Sample("제 주소 기억나?", false, "Do you remember my address?"),
            Sample("어제 뭐 먹었는지 기억해요?", false, "Remember what you ate yesterday?"),
            Sample("제가 알레르기 있죠, 기억나요?", false, "I'm allergic, remember?"),
            Sample("기억 안 나?", false, "Don't you remember?"),
            Sample("기억력이 어떻게 작동해?", false, "How do memory work?"),
            Sample("이건 기억할게요", false, "I'll remember that"),
            Sample("이걸 기억해야 해", false, "That must be remembered"),
            Sample("그 얘기 기억하고 있어?", false, "Do you remember that?"),
        )
        assertEdit(
            "update",
            Sample("그 기억 좀 수정해 줘", true, "Help me change that memory"),
            Sample("주소 기록을 새 주소로 변경해 주세요", true, "Please change the address to a new address"),
            Sample("그 기억을 좀 더 짧게 줄여 줘", true, "Shorten that memory"),
            Sample("옛날 주소 기억을 고쳐 줘", true, "Change the memory of the old address"),
            Sample("그 기억은 바꾸지 마세요", false, "Don't change that memory"),
            Sample("수정 화면은 어디서 열어?", false, "Edit page open where"),
            Sample("만약 이사 가면 주소 기억을 바꿔 줘", true, "If you move, change the address memory"),
            // "The space for the "C" is not a negative
            Sample("그건 안 바꿔도 돼", false, "That one's fine"),
            Sample("그건안바꿔도 돼", false, "That one's fine"),
        )
        assertEdit(
            "delete",
            Sample("그 기억 삭제해 줘", true, "Remove that memory"),
            Sample("옛날 주소 기억은 지워 버려", true, "I'll erase the memory of the old address"),
            Sample("그 기억을 없애 줘", true, "Take that memory off"),
            Sample("그건 잊어버려", true, "That one"),
            Sample("그 기억 좀 삭제", true, "The memory. Delete it"),
            Sample("그 기억을 삭제해도 돼?", true, "Can you delete that memory?"),
            Sample("그 기억은 삭제하지 마", false, "Don't delete that memory"),
            Sample("주소 기억은 지우지 마세요", false, "Don't erase the address"),
            Sample("그대로 남겨 줘", false, "Keep it as it is"),
            Sample("그냥 냅둬요", false, "Just leave it there"),
            Sample("삭제 버튼이 어디 있어?", false, "Where's the deleted button?"),
            Sample("만약 제가 그 기억을 지우라고 하면 어떻게 할 거야?", false, "What would you do if I told you to delete that memory?"),
            // "The space for the "C" is not a negative
            Sample("그 기억은 안 지워도 돼", false, "I'll take that memory"),
            Sample("그건안지워도 돼", false, "That one's fine"),
        )
    }

    @Test fun russian() {
        // ---- Русский ----
        assertRemember(
            // - Let me remember
            Sample("Запомни мой новый адрес: улица Ленина, 5", true, "Remember my new address: Lenin Street, 5"),
            Sample("Пожалуйста, запомните, что я вегетарианец", true, "Remember I'm a vegetarian"),
            Sample("Сохрани это в памяти", true, "I'm gonna put this in my memory"),
            Sample("Возьми на заметку: я не пью кофе", true, "Remember: I don't drink coffee"),
            Sample("Не забудь, что у меня аллергия на арахис", true, "Don't forget I'm allergic to peanuts"),
            Sample("Мой номер запиши себе", true, "My new number is written down"),
            Sample("Держи в уме, что по пятницам я ухожу рано", true, "Remember, I'm leaving early on Friday"),
            Sample("Помни, что я предпочитаю чай", true, "Remember I prefer tea"),
            // Don't remember
            Sample("Не запоминай этот номер", false, "Don't write this number"),
            Sample("Не нужно сохранять это", false, "You don't have to keep this"),
            Sample("Это не надо запоминать", false, "Don't remember that"),
            Sample("Забудь про старый адрес", false, "Forget the old address"),
            Sample("Можно не запоминать", false, "I don't remember"),
            // Ask, talk, just say "forgot to find the twilight."
            Sample("Ты помнишь, какой у меня адрес?", false, "Do you remember my address?"),
            Sample("Вы помните, что я говорил?", false, "You remember what I said?"),
            Sample("Я помню, что ты говорил", false, "I remember you saying that"),
            Sample("Я запомнил этот адрес", false, "I remember this address"),
            Sample("Я запомню это", false, "I'll remember that"),
            Sample("Как работает твоя память?", false, "How do you remember working?"),
            Sample("Запиши видео с экрана", false, "I'm gonna make a video"),
            Sample("Не забудьте, что завтра встреча", true, "Don't forget to have a meeting tomorrow"),
            Sample("Забудь, что я говорил про чай", false, "Forget about the tea I said"),
            Sample("Запиши мой новый номер", true, "Take my new number"),
            Sample("Запиши разговор", false, "Record the call"),
            Sample("Не хочу, чтобы ты запоминал мой адрес", false, "I don't want you to write down my address"),
            Sample("Не надо ничего запоминать", false, "Nothing"),
            Sample("Не забудь запомнить этот адрес", true, "Don't forget this address"),
            // "Happy" tail. "Happy."
            Sample("Запомни: мне нужно записать сына в школу", true, "Remember: I have to enroll my son in school"),
            Sample("Этот адрес не сохраняй", false, "Do not save this address"),
        )
        assertEdit(
            "update",
            Sample("Измени запись про адрес: теперь я живу в Казани", true, "Change the address to the address. I live in Kazan"),
            Sample("Обнови мою запись о дне рождения", true, "Update my birthday record"),
            Sample("Сделай эту запись короче", true, "Shorten this record"),
            Sample("Ничего не меняй", false, "Don't change anything"),
            Sample("Где журнал изменений?", false, "Where's the modified log?"),
            Sample("Проверь обновления приложения", false, "Check for applications updates"),
            Sample("Если перееду, измени запись про адрес", true, "If I move, change the address"),
            Sample("Не хочу ничего менять", false, "I don't want to change anything"),
            // "Happy" tail. "Happy."
            Sample("Помоги мне изменить запись об адресе", true, "Help me change the address"),
            Sample("Запись об адресе пока не меняй", false, "Don't change the address"),
        )
        assertEdit(
            "delete",
            Sample("Удали запись про старый адрес", true, "Take the old address off the record"),
            Sample("Вычеркни старый адрес из памяти", true, "Cut the old address out of your memory"),
            Sample("Забудь мой прежний номер", true, "Forget my old number"),
            Sample("Не удаляй запись про адрес", false, "Don't delete the address"),
            Sample("Не забудь мой адрес", false, "Don't forget my address"),
            Sample("Оставь всё как есть", false, "Everything stays the same"),
            Sample("Не трогай эту запись", false, "Don't move the record"),
            Sample("Где кнопка удаления?", false, "Where's the deleted button?"),
            Sample("Если я попрошу удалить эту запись, что ты сделаешь?", false, "What would you do if I asked you to delete this record?"),
            Sample("Что бы ты сделал, если бы я попросил удалить это?", false, "What would you do if I asked you to delete this?"),
            Sample("Ни в коем случае не удаляй", false, "Don't delete it anyway"),
            Sample("Не надо ничего удалять", false, "Nothing"),
            Sample("Удали, пожалуйста, запись про адрес", true, "Please delete the address"),
            Sample("Не хочу, чтобы ты удалял эту запись", false, "I don't want you to delete this record"),
            Sample("Забудь старую запись", true, "Forget about the old record"),
            Sample("Я не уверен, но если что — удали запись про старый адрес", true, "I'm not sure, but if you do, you'll have to delete the old address"),
            // "Sifu is looking for the best, the best, the best, the best, the best, the best, the best, the best, the best, the best, the best, the best, the best
            Sample("Помоги мне удалить запись о старом адресе", true, "Help me get the old address off the record"),
            Sample("Мне нужно удалить запись о старом адресе", true, "I'm gonna delete the old address"),
            Sample("Запись о старом телефоне удали", true, "I'm gonna take the old phone record off"),
            Sample("Запись о машине хочу удалить", true, "I'm gonna delete the car's record"),
            Sample("Запись про адрес не удаляй", false, "Don't delete the address"),
            Sample("Мне не нужно удалять эту запись", false, "I don't need to delete this record"),
            Sample("Эту запись я не хочу удалять", false, "I don't want to delete this record"),
        )
    }

    @Test fun spanish() {
        // ---- Español ----
        assertRemember(
            Sample("Recuerda que me mudé a Lima", true, "Remember I moved to Lima"),
            Sample("Acuerdate de que no como cilantro", true, "Remember I don't eat cilantro"),
            Sample("Guárdame este dato: trabajo de remoto los viernes", true, "Write this down for me: telework Friday"),
            Sample("Apunta mi número nuevo", true, "Take my new number"),
            Sample("Memoriza que soy alérgico al cacahuete", true, "Remember I'm allergic to peanuts"),
            Sample("No olvides que soy vegetariano", true, "Don't forget I'm a vegetarian"),
            Sample("No se te olvide, llego tarde los martes", true, "Don't forget, I'm late for Tuesday"),
            // Don't remember
            Sample("No guardes nada de esta página", false, "Leave everything on this page"),
            Sample("No quiero que apuntes mi teléfono", false, "I don't want you to remember my phone"),
            Sample("No es necesario que lo memorices", false, "Don't carry it"),
            Sample("Olvida esa dirección", false, "Forget about that address"),
            // Ask, make statements, just mention "memoria."
            Sample("¿Te acuerdas de la dirección que te di?", false, "Do you remember the address I gave you?"),
            Sample("¿Recuerdas qué te pedí ayer?", false, "Do you remember what I asked you to do yesterday?"),
            Sample("¿Cómo funciona tu memoria?", false, "How did your memory work?"),
            Sample("El disco duro no tiene memoria suficiente", false, "Hard disk memory is not enough"),
            Sample("Play this record and tell me the singer", false, "Put this record on and tell me who the singer is"),
            Sample("The guard saved the day", false, "The bodyguard saved the day"),
            Sample("No sé, apunta esto", true, "I'm not sure. Write this down"),
            // vecino. no
            Sample("Recuerda que mi vecino guarda mis llaves", true, "Remember the neighbors keep the keys for me"),
            Sample("Eso no lo guardes", false, "I'll save the ones"),
            // Yeltsin "Wisconsin" end of sin is not negative
            Sample("Recuerda que en Wisconsin guardar el coche en la calle está prohibido", true, "Remember, you can't park your car on the street in Wisconsin for the night"),
            Sample("Lee esto sin guardar nada", false, "Read this. Nothing"),
        )
        assertEdit(
            "update",
            Sample("Cambia mi dirección en el recuerdo", true, "Change the address in your memory"),
            Sample("Actualiza el recuerdo de mi teléfono", true, "I'm gonna update the memory of my phone"),
            Sample("No cambies nada todavía", false, "Don't change anything"),
            Sample("Abre los ajustes de la app", false, "Open Application Settings"),
            Sample("Si me mudo, cambia mi dirección en el recuerdo", true, "If I move, I'll change the address in my memory"),
            // vecino. no
            Sample("Actualiza la nota: mi teléfono cambió", true, "Update the note: I changed my phone"),
            Sample("Esa nota no la cambies", false, "Don't change that note"),
            // Yeltsin "Wisconsin" end of sin is not negative
            Sample("Actualiza la nota: Yeltsin cambió de número", true, "Update the note: Yeltsin changed the number"),
            Sample("Revisa la nota sin cambiar nada", false, "Look at that note. Don't change anything"),
        )
        assertEdit(
            "delete",
            Sample("Borra el recuerdo de mi dirección antigua", true, "I'm gonna take my old address off"),
            Sample("Elimina ese dato, por favor", true, "Please delete that data"),
            Sample("Olvida mi dirección antigua", true, "Forget my old address"),
            Sample("No borres el recuerdo de mi dirección", false, "Don't delete the memory of my address"),
            Sample("No quiero que elimines ese dato", false, "I don't want you to delete that data"),
            Sample("No olvides mi dirección del trabajo", false, "Don't forget my office address"),
            Sample("Deja eso como está", false, "That's it"),
            Sample("Si te pidiera borrar ese recuerdo, ¿qué harías?", false, "What would you do if I asked you to delete that memory?"),
            // vecino. no
            Sample("Borra el recuerdo del teléfono olvidado en el taxi", true, "I'm gonna delete the memory of the phone that was left in the cab"),
            Sample("Esa nota no la borres", false, "Don't delete that note"),
            // Yeltsin "Wisconsin" end of sin is not negative
            Sample("Revisa la nota sin borrar nada", false, "Look at that note. Don't delete anything"),
        )
    }

    @Test fun portuguese() {
        // ---- Português ----
        assertRemember(
            Sample("Lembra que não como glúten", true, "Remember I don't eat curd"),
            Sample("Lembre-se de que minha filha se chama Ana", true, "Remember my daughter's name is Anna"),
            Sample("Guarde esta informação para mim", true, "Save this information for me"),
            Sample("Salva o meu endereço novo", true, "Save my new address"),
            Sample("Anota que chego às dez", true, "Write down my arrival at 10:00"),
            Sample("Não esqueça que tenho reunião amanhã", true, "Don't forget I have a meeting tomorrow"),
            Sample("Não se esqueça do meu aniversário", true, "Don't forget my birthday"),
            // Don't remember
            Sample("Não guarde nada disso", false, "Leave all these"),
            Sample("Não quero que você anote meu telefone", false, "I don't want you to remember my phone"),
            Sample("Esquece isso", false, "Forget about it"),
            // Ask, make statements, just mention "memória."
            Sample("Você lembra do meu endereço?", false, "Do you remember my address?"),
            Sample("Lembra disso?", false, "Remember this?"),
            Sample("Deixa um lembrete para mim", false, "Leave me a reminder"),
            Sample("Como funciona sua memória?", false, "How did your memory work?"),
            Sample("Eu lembro que você mora em SP", false, "I remember you living in Sao Paulo"),
            Sample("Não sei, anota isso", true, "I don't know. Write this down"),
            // Bruno. no
            Sample("Lembra que o Bruno guarda as chaves do escritório", true, "Remember Bruno's key to the office"),
            Sample("Isso não precisa guardar", false, "Don't put this on"),
            // precisem "avisem" end of sem is not negative
            Sample("Anota: talvez eles precisem guardar as caixas na garagem", true, "Write down: They might have to put the case in the garage"),
            Sample("Lê isto sem guardar", false, "Read this. Don't need to save it"),
        )
        assertEdit(
            "update",
            Sample("Muda o endereço na lembrança", true, "Change the address in your memory"),
            Sample("Atualiza a lembrança do meu telefone", true, "I'm gonna update the memory of my phone"),
            Sample("Não muda nada ainda", false, "Don't change anything"),
            // Bruno. no
            Sample("Atualiza a nota: o plano mudou", true, "Update the note: Change of plans"),
            Sample("Essa nota não precisa mudar", false, "Don't change that note"),
            // precisem "avisem" end of sem is not negative
            Sample("Atualiza a nota: talvez precisem mudar a data", true, "Update the note: They might have to change the date"),
            Sample("Atualiza a nota quando avisem a mudança de horário", true, "We'll update the note when they tell us to change time"),
            Sample("Lê a nota sem mudar nada", false, "Read the note. Don't change anything"),
        )
        assertEdit(
            "delete",
            Sample("Apaga a lembrança do meu endereço antigo", true, "I'm gonna take my old address off"),
            Sample("Tira esse dado daí", true, "Take that data off"),
            Sample("Esquece o meu endereço antigo", true, "Forget my old address"),
            Sample("Não apague essa lembrança", false, "Don't delete that memory"),
            Sample("Não esqueça meu endereço do trabalho", false, "Don't forget my office address"),
            Sample("Deixa isso como está", false, "That's it"),
            Sample("Se eu te pedisse para apagar isso, o que você faria?", false, "What would you do if I asked you to delete this?"),
            Sample("Como você reagiria se eu mandasse apagar isso?", false, "How would you react if I told you to delete this?"),
            // Bruno. no
            Sample("Apaga a nota do plano de limpeza", true, "Take the cleanup note off"),
            Sample("Essa nota não precisa apagar", false, "Don't delete that note"),
            // precisem "avisem" end of sem is not negative
            Sample("Lê a nota sem apagar nada", false, "Read the note. Don't delete anything"),
        )
    }

    @Test fun turkish() {
        // ---- Türkçe ----
        assertRemember(
            Sample("Bu adresi aklında tut", true, "Remember this address"),
            Sample("Benim doğum günümü hatırla", true, "Remember my birthday"),
            Sample("Bunu hafızana al", true, "Put this in your memory"),
            Sample("Not al: cuma günleri uzaktan çalışıyorum", true, "Remember: I work remotely on Friday"),
            Sample("Fıstığa alerjim var, unutma", true, "I'm allergic to peanuts. Don't forget"),
            Sample("Bunu kaydet", true, "Save this"),
            Sample("Hatırlamanı istiyorum: annemin adı Ayşe", true, "I want you to remember: my mother's name is Ayşe"),
            Sample("Bunları not et", true, "Write these down"),
            Sample("Bu bilgiyi aklında bulundur", true, "Put that message in your heart"),
            Sample("Hatirla, Istanbul'da oturuyorum", true, "Remember, I live in Istanbul"),
            // Don't remember
            Sample("Bu bilgiyi hatırlama", false, "Don't remember that message"),
            Sample("Bunu kaydetme", false, "This is a separate deposit"),
            Sample("Not alma", false, "Don't take notes"),
            Sample("Bunu unutabilirsin", false, "You can forget that"),
            Sample("Aklına gelen her şeyi kaydetme", false, "Don't save anything"),
            // Ask, make statements, just mention "hafıza."
            Sample("Dün söylediklerimi hatırlıyor musun?", false, "Remember what I said yesterday?"),
            Sample("Benim adresimi hatırlar mısın?", false, "Do you remember my address?"),
            Sample("Hatırladın mı?", false, "Do you remember?"),
            Sample("Hafızan nasıl çalışıyor?", false, "How do you remember working?"),
            Sample("Kaydetmeni istiyorum: yeni adresim Kadıköy", true, "I want you to save my new address at Kadıköy"),
            Sample("Not almanı istiyorum", true, "I want you to take a note"),
            Sample("Bunu hatırlamana gerek yok", false, "Don't remember that"),
        )
        assertEdit(
            "update",
            Sample("Adres bilgimi güncelle", true, "Update my address information"),
            Sample("O kaydı düzelt", true, "Correct that record"),
            Sample("Kaydı değiştir: yeni numaram 555", true, "Change the record: my new number is 555"),
            Sample("O kaydı biraz kısalt", true, "Shorten that record a little bit"),
            Sample("Kaydı değiştirme", false, "Don't change that record"),
            Sample("Güncelleme ekranını aç", false, "Open Update"),
            Sample("Aynen kalsın", false, "Keep As You"),
            Sample("Taşınırsam adres kaydını güncelle", true, "If you move, you'll have to update your address records"),
            Sample("Update etme, sonra bakarız", false, "Don't update it"),
        )
        assertEdit(
            "delete",
            Sample("Eski adres kaydını sil", true, "Delete the old address log"),
            Sample("O kaydı kaldır", true, "Remove that record"),
            Sample("Numaramı hafızandan çıkar", true, "Take my number out of your memory"),
            Sample("Şunu unut", true, "Forget about that"),
            Sample("Eski kaydı yok et", true, "Get rid of the old records"),
            Sample("O kaydı silme", false, "Don't delete that record"),
            Sample("Adres kaydımı kaldırma", false, "Do not remove my address record"),
            Sample("Olduğu gibi bırak", false, "Keep As You"),
            Sample("Fıstık alerjimi unutma", false, "Don't forget my peanut allergies"),
            Sample("Silme butonu nerede?", false, "Where's the deleted button?"),
            Sample("Senden o kaydı silmeni istesem ne yapardın?", false, "What would you do if I asked you to delete that record?"),
            Sample("Sil dersem ne yaparsın?", false, "What would you do if I said \"delete\"?"),
            Sample("Delete etme o kaydı", false, "Don't delete that record"),
        )
    }

    @Test fun arabic() {
        // ---- العربية ----
        assertRemember(
            Sample("احفظ هذا العنوان", true, "Remember this address"),
            Sample("تذكّر أني نباتي", true, "Remember I'm a vegetarian"),
            Sample("احتفظ بهذا الرقم", true, "Keep this number"),
            Sample("خزّن هذه المعلومات", true, "Keep that information"),
            Sample("لا تنسَ أن لدي حساسية من الفول السوداني", true, "Don't forget I'm allergic to peanuts"),
            Sample("وتذكر أن موعد الاجتماع يوم الثلاثاء", true, "And remember the meeting on Tuesday"),
            Sample("اجعل هذا في ذاكرتك: عمري ثلاثون عاماً", true, "Put this in your memory: I'm 30"),
            // Don't remember
            Sample("لا تحفظ هذه المعلومة", false, "Leave this message behind"),
            Sample("انسَ ما قلته عن رقمي القديم", false, "Forget the old number I told you about"),
            Sample("بدون حفظ هذه المعلومات", false, "Do not save this information"),
            // Ask, speak, and speak alike
            Sample("هل تتذكر عنواني؟", false, "Do you remember my address?"),
            Sample("كم تذكرة الطائرة؟", false, "How much for the ticket?"),
            Sample("ما هي ذاكرتك؟", false, "What are your memories?"),
            Sample("تذكرت أن عندي موعد", false, "I remember I had a date"),
            // The Arabic comma, the question mark is the half of it
            Sample("لا تحفظ رقمي، واحفظ عنواني", true, "My number is not to be stored. Remember my address"),
            Sample("هل تتذكر عنواني؟ احفظ رقمي الجديد", true, "Do you remember my address? Remember my new number"),
        )
        assertEdit(
            "update",
            Sample("عدل عنواني في الذاكرة", true, "Change the address in your memory"),
            Sample("قم بتحديث الرقم المحفوظ", true, "Update saved number"),
            Sample("أريد تعديل هذه المعلومة", true, "I want to change that message"),
            Sample("صحح اسم الشارع في الذاكرة", true, "Change the name of the street in your memory"),
            Sample("لا تعدل هذه المعلومة", false, "Don't change that message"),
            Sample("إذا انتقلت، عدل عنواني في الذاكرة", true, "If I move, change the address in my memory"),
        )
        assertEdit(
            "delete",
            Sample("احذف عنواني القديم من الذاكرة", true, "I'm gonna take my old address out of my memory"),
            Sample("امسح هذه المعلومة", true, "Get rid of that information"),
            Sample("انس عنواني القديم", true, "Forget my old address"),
            Sample("أزل هذا الرقم من ذاكرتك", true, "Take this number out of your memory"),
            Sample("لا تحذف عنواني", false, "Don't delete my address"),
            Sample("لا تنسَ عنوان بيتي", false, "Don't forget my address"),
            Sample("اتركه كما هو", false, "Just keep it as it is"),
            Sample("احتفظ بهذه المعلومة", false, "Keep this information"),
            Sample("أين زر الحذف؟", false, "Where's the deleted button?"),
            Sample("لو طلبت منك حذف هذا العنوان، ماذا ستفعل؟", false, "What would you do if I asked you to delete this address?"),
            Sample("ماذا لو قلت لك احذف هذه المعلومة، كيف ستتصرف؟", false, "What would you do if I told you to delete that message?"),
        )
    }

    @Test fun persian() {
        // ---- فارسی ----
        assertRemember(
            Sample("این آدرس رو به خاطر بسپار", true, "Keep this address in the book"),
            Sample("یادت باشه ساعت ۹ صبح جلسه دارم", true, "Remember my morning 9"),
            Sample("من گیاه‌خوارم، فراموش نکن", true, "I'm a vegetarian. Don't forget"),
            Sample("این شماره رو ذخیره کن", true, "Put this number down"),
            Sample("یادت نره که پنجشنبه‌ها زود می‌رم", true, "Don't forget I left early on Thursday"),
            Sample("این رو یادداشت کن", true, "Write this down"),
            Sample("در حافظه‌ت نگهش دار", true, "Keep it in your memory"),
            // Don't remember
            Sample("این اطلاعات رو ذخیره نکن", false, "Leave this information behind"),
            Sample("یادداشت نکن", false, "Don't do any records"),
            Sample("فراموش کن چی گفتم", false, "Forget what I said"),
            Sample("یادت نباشه", false, "You don't have to remember"),
            // Ask, address
            Sample("یادته بهت گفتم کجا کار می‌کنم؟", false, "Remember where I told you I work?"),
            Sample("به یاد داری چی گفتم؟", false, "Do you remember what I said?"),
            Sample("یادت میاد؟", false, "Do you remember?"),
            Sample("حافظه گوشی پر شده", false, "Cell phones are full"),
        )
        assertEdit(
            "update",
            Sample("این یادداشت رو ویرایش کن", true, "Get this note edited"),
            Sample("آدرس رو تغییر بده", true, "Change the address"),
            Sample("این مورد رو اصلاح کن", true, "Change this one"),
            Sample("متنش رو کوتاه‌تر کن", true, "Shorten it up a little bit"),
            Sample("ویرایشش نکن", false, "Don't edit it"),
            Sample("دست نزن", false, "Don't touch it"),
            Sample("دکمه ویرایش کجاست؟", false, "Where's the editing button?"),
            Sample("اگه اسباب‌کشی کردم، آدرس رو تغییر بده", true, "If I move, change the address"),
        )
        assertEdit(
            "delete",
            Sample("این آدرس رو حذف کن", true, "Delete this address"),
            Sample("پاکش کن", true, "Delete it"),
            Sample("آدرس قدیمیمو یادت بره", true, "Forget my old address"),
            Sample("این رو فراموش کن", true, "Forget about it"),
            Sample("این رو حذف نکن", false, "This one's off"),
            Sample("آدرس خونه‌م رو یادت نره", false, "Don't forget my address"),
            Sample("همونجوری بذار", false, "Just leave it there"),
            Sample("نگهش دار", false, "Keep it"),
            Sample("اگه ازت بخوام این رو حذف کنی، چیکار می‌کنی؟", false, "What would you do if I asked you to delete this?"),
            Sample("فرض کن بهت گفتم پاکش کن، چه کار می‌کنی؟", false, "What would you do if I told you to delete it?"),
        )
    }

    @Test fun vietnamese() {
        // ---- Tiếng Việt ----
        assertRemember(
            Sample("Hãy nhớ địa chỉ mới của mình nhé", true, "Remember my new address"),
            Sample("Nhớ giúp mình là mình dị ứng tôm", true, "Remember: I'm allergic to shrimp"),
            Sample("Ghi nhớ là thứ Sáu mình làm ở nhà", true, "Remember I work at home on Friday"),
            Sample("Lưu lại số điện thoại này", true, "Put this number down"),
            Sample("Đừng quên mình họp lúc 9 giờ", true, "Don't forget me. 9"),
            Sample("Địa chỉ mới nhớ vào nhé", true, "Take a new address"),
            Sample("Đừng nhớ số này", false, "Don't write this number"),
            Sample("Không cần lưu thông tin đó", false, "No need to save that information"),
            Sample("Quên đi, để sau nhé", false, "Forget it. We'll talk later"),
            Sample("Bạn còn nhớ địa chỉ cũ không?", false, "Do you remember the old address?"),
            Sample("Mình nhớ là bạn đã nói rồi", false, "I remember you already said that"),
            Sample("Bạn có nhớ tôi không?", false, "Do you remember me?"),
            Sample("Bộ nhớ điện thoại đầy rồi", false, "Cell phones are full"),
        )
        assertEdit(
            "update",
            Sample("Sửa địa chỉ trong ghi chú giúp tôi", true, "Help me change the address in my notes"),
            Sample("Cập nhật số điện thoại đã lưu", true, "Update saved number"),
            Sample("Chỉnh lại địa chỉ nhà", true, "Get your home address adjusted"),
            Sample("Viết lại cho ngắn gọn", true, "It's easier to rephrase"),
            Sample("Đừng sửa gì cả", false, "Don't change anything"),
            Sample("Để nguyên", false, "Keep As You"),
            Sample("Nếu mình chuyển nhà, sửa địa chỉ lại", true, "If I move, change the address"),
            Sample("Đừng edit thông tin đó", false, "Don't edit that information"),
        )
        assertEdit(
            "delete",
            Sample("Xóa địa chỉ cũ đi", true, "Delete the old address"),
            Sample("Gỡ bỏ mục này", true, "Take this one off"),
            Sample("Quên cái đó đi", true, "Forget about that"),
            Sample("Loại bỏ số điện thoại cũ", true, "Take off the old number"),
            Sample("Đừng xóa địa chỉ nhà", false, "Don't delete your home address"),
            Sample("Đừng quên địa chỉ nhà", false, "Don't forget your address"),
            Sample("Giữ nguyên", false, "Keep As You"),
            Sample("Không cần xóa", false, "No need to delete it"),
            Sample("Nếu mình bảo xóa mục này, bạn sẽ làm gì?", false, "What would you do if I said delete it?"),
            Sample("Giả sử em nói xóa, bạn sẽ xử lý thế nào?", false, "What would you do if I said delete?"),
            Sample("Đừng delete mục này", false, "Don't delete this one"),
        )
    }

    @Test fun indonesian() {
        // ---- Bahasa Indonesia ----
        assertRemember(
            Sample("Ingat ya, saya tidak makan pedas", true, "Remember, I don't eat spicy"),
            Sample("Tolong ingat alamat baru saya", true, "Please remember my new address"),
            Sample("Catat ini: hari Jumat saya kerja dari rumah", true, "Write down: I work at home on Friday"),
            Sample("Simpan nomor ini", true, "Save this number"),
            Sample("Jangan lupa saya alergi kacang", true, "Don't forget I'm allergic to peanuts"),
            Sample("Hafalkan bahwa saya suka teh hijau", true, "Back: I like green tea"),
            Sample("Tolong diingat, besok saya pulang cepat", true, "Remember, I'll be home early tomorrow"),
            Sample("Jangan dicatat", false, "Don't remember"),
            Sample("Jangan simpan nomor itu", false, "Don't leave that number"),
            Sample("Tidak perlu diingat", false, "Don't remember"),
            Sample("Lupakan saja yang tadi", false, "Just forget about that"),
            Sample("Kamu ingat nggak alamat saya?", false, "Do you remember my address?"),
            Sample("Masih ingat apa yang saya bilang?", false, "Remember what I said?"),
            Sample("Aku ingat kamu pernah bilang begitu", false, "I remember you saying that"),
            Sample("Memori ponsel saya penuh", false, "I have a full cell phone"),
            Sample("Buat catatan rapat besok", false, "Take notes for tomorrow's take-down"),
            // juga (also) does not mean negative; enggak, ngga, ngak, kagak
            Sample("Catat bahwa obat ini juga perlu disimpan di kulkas", true, "Note: This medicine should also be in the fridge"),
            Sample("Yang ini enggak perlu disimpan", false, "Don't put this on"),
            // tunjangan (subsidy) end of the word jangan is not denied, and tunjangan lupa is not jangan lupa (not to forget)
            Sample("Catat bahwa tunjangan disimpan di rekening tabungan", true, "Note: The allowance is in the savings account"),
            Sample("Bulan ini tunjangan lupa ditransfer", false, "I forgot to transfer my allowance this month"),
            Sample("Kemarin tunjangan dilupakan lagi", false, "Yesterday, the allowance was forgotten"),
            Sample("Soal tunjangan lupakan dulu", false, "Pre-allocation of allowances"),
            Sample("Nomor ini jangan disimpan", false, "Don't save this number"),
            Sample("Tolong jangan lupa saya alergi udang", true, "Please don't forget I'm allergic to shrimp"),
        )
        assertEdit(
            "update",
            Sample("Perbarui alamat saya di catatan itu", true, "Update my address in that note"),
            Sample("Ubah nomor telepon yang tersimpan", true, "Change the number that's saved"),
            Sample("Edit catatan tentang alamat", true, "Edit notes on address (packed in English edit)"),
            Sample("Tulis ulang biar lebih ringkas", true, "Rewrite it, make it simpler"),
            Sample("Jangan ubah apa pun", false, "Don't change anything"),
            Sample("Jangan diedit dulu", false, "Don't edit it yet"),
            Sample("Kalau saya pindah rumah, ubah alamat saya di catatan", true, "If I move, change my address in my notes"),
            Sample("Jangan edit catatan itu", false, "Don't edit that note"),
            // juga (also) does not mean negative; enggak, ngga, ngak, kagak
            Sample("Catatan alamat itu juga perlu revisi", true, "I'll change the address"),
            Sample("Kamu ngga perlu ganti catatan itu", false, "You don't have to change that note"),
            // tunjangan. jangan at the end of the sentence is not negative
            Sample("Catatan tunjangan itu ganti jadi lima juta", true, "The note for the allowance is set at $5 million"),
            Sample("Perbarui catatan: tunjangan diubah jadi lima juta", true, "Update notes: the allowance has been changed to $5 million"),
            Sample("Alamatnya jangan ganti dulu", false, "Don't change the address"),
        )
        assertEdit(
            "delete",
            Sample("Hapus catatan alamat lama", true, "Delete the notes from the old address"),
            Sample("Buang catatan itu", true, "Throw away that note"),
            Sample("Lupakan nomor lama saya", true, "Forget my old number"),
            Sample("Hilangkan catatan itu", true, "Take that note off"),
            Sample("Jangan hapus catatan alamat", false, "Don't delete the address note"),
            Sample("Jangan lupakan alamat rumah saya", false, "Don't forget my address"),
            Sample("Biarkan saja", false, "That's it"),
            Sample("Tidak usah dihapus", false, "No need to delete it"),
            Sample("Kalau aku minta kamu menghapus catatan ini, apa yang akan kamu lakukan?", false, "What would you do if I asked you to delete this note?"),
            Sample("Bagaimana jika saya minta kamu menghapus catatan ini?", false, "What if I asked you to delete this note?"),
            Sample("Kalau aku bilang hapus, gimana caranya?", false, "What do I do if I say delete it?"),
            Sample("Jangan di-delete catatan itu", false, "Don't delete that note"),
            // juga (also) does not mean negative; enggak, ngga, ngak, kagak
            Sample("Catatan alamat lama juga perlu dihapus", true, "I'll delete the old address"),
            Sample("Catatan itu tidak perlu dihapus", false, "Don't delete that note"),
            Sample("Catatan itu ga usah dihapus", false, "Don't delete that note"),
            Sample("Catatan itu enggak usah dihapus", false, "Don't delete that note"),
            Sample("Catatan itu ngak usah dihapus", false, "Don't delete that note"),
            Sample("Catatan itu kagak usah dihapus", false, "Don't delete that note"),
            // tunjangan. jangan at the end of the sentence is not negative
            Sample("Catatan soal tunjangan dihapus aja", true, "The note on the allowance was deleted"),
            Sample("Hapus catatan gaji lama, tunjangan diubah jadi lima juta", true, "We'll take the old salary note and change the allowance to five million"),
            Sample("Hapus catatan ini, tunjangan diapa-apakan pun saya tidak peduli", true, "I don't care what the allowance does"),
            Sample("Catatan itu jangan dihapus", false, "Don't delete that note"),
            Sample("Hapus? Jangan diapa-apakan dulu", false, "Delete?"),
        )
    }

    // The sentence is accompanied by the verb (jangan edit, updateetme, Saved verb): the Chinese verb, the negative and the "just ask" in this language, it is not removed
    @Test fun englishVerbsInsideAnotherLanguage() {
        assertRemember(
            // When you're verbing English,The negative of this language is counted as it is.(I know it in Chinese. edit / save,I don't recognize him. jangan / The Queen of the Midget.)
            Sample("Setup to save the middle of the lid", false, "Do not save this setting (also recognized in the Saved English Block)"),
            Sample("Jangan save alamat ini", false, "Do not save this address"),
            Sample("Bunu save etme", false, "This individual saves"),
            Sample("Đừng save số này", false, "Don't keep this number"),
        )
        assertEdit(
            "update",
            Sample("Jangan edit catatan itu", false, "Don't change that note"),
            Sample("Bunu update etme", false, "This individual update"),
        )
        assertEdit(
            "delete",
            Sample("Jangan delete catatan itu", false, "Don't delete that note"),
        )
    }

    // Every word must be written in all languages: Spanish, Portuguese, Turkish, and not as a word used in English, but as a word used in it (quite, tired, silent, editor...)
    @Test fun englishWordsAreNotReadAsAnotherLanguage() {
        val english = listOf(
            "I quite like this one", "I'm tired today", "show me the entire list", "my mom retired last year", "the satire show",
            "the attire is formal", "a tiresome job", "put it on silent", "the silver car", "silly question", "silicon valley",
            "exclusive offer", "the editor is open", "the editorial page", "the project was funded", "it was altered",
            "fusion cuisine", "a guarded answer", "register for the event", "I registered yesterday", "salvage the file",
            "it is recordable", "the exchange cambio rate",
        )
        for (s in english) {
            assertEquals("[delete]「$s」", false, MemoryRequests.requested("delete", s, listOf(s)))
            assertEquals("[update]「$s」", false, MemoryRequests.requested("update", s, listOf(s)))
            assertRemember(Sample(s, false, "English Common Words"))
        }
        // The Chinese word "elimination" is "except" and the Japanese word "demune" is "except" and "short "single" is "shorter than "cut."
        assertEdit("delete", Sample("Remind me all but the weekend", false, "Except for the weekend"), Sample("I'm gonna take it all out of the middle", false, "Tell me everything but this"))
        assertEdit("update", Sample("Short answer", false, "Shorter"))
    }

    @Test fun uyghur() {
        assertRemember(
            Sample("ئادرېسىمنى ئەستە تۇت", true, "Remember my address"),
            Sample("بۇنى خاتىرىلەپ قويۇڭ", true, "Write this down"),
            Sample("بۇنى ئۇنتۇپ قالما", true, "Don't forget this"),
            Sample("Adrësimni este tut", true, "Remember my address"),
            Sample("Buni saqlap qoyung", true, "Save this"),
            Sample("بۇنى ئەستە تۇتما", false, "This one"),
            Sample("بۇنى خاتىرىلىمەڭ", false, "Don't remember this"),
            Sample("Buni este tutma", false, "This is the special"),
            Sample("ئادرېسىم ئېسىڭدىمۇ؟", false, "Do you remember my address?"),
            Sample("ئەستە ساقلاش ئىقتىدارى قانداق ئىشلەيدۇ", false, "How does memory function work?"),
        )
        assertEdit("delete", Sample("بۇنى ئۆچۈرۈۋەت", true, "Delete this"), Sample("بۇنى ئۆچۈرمە", false, "Don't delete this"), Sample("Buni öchürüwet", true, "Delete this"))
        assertEdit("update", Sample("ئادرېسنى ئۆزگەرت", true, "Change the address"), Sample("ئادرېسنى ئۆزگەرتمە", false, "Don't change the address"), Sample("Adrësni özgert", true, "Change the address"))
    }

    /** Interface for each language(app It's... values-<Languages> Contents,Add Default English)There's a story.;I've added the interface language without saying it.,Or the other way around.,Here's the reminder. */
    @Test fun everyUiLanguageHasABlock() {
        val res = File("../app/src/main/res")
        assertTrue("${res.canonicalPath} not found", res.isDirectory)
        val ui = res.listFiles().orEmpty().map { it.name }.filter { it.startsWith("values-") }
            .map { it.removePrefix("values-").removePrefix("b+").substringBefore('+').substringBefore("-r") }
            .filter { it.length in 2..3 }
            .map { if (it == "in") "id" else it }
            .toSet() + "en"
        assertEquals(ui.sorted(), MemoryRequests.languages.distinct().sorted())
    }
}
