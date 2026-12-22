package com.wangzan101.ultronpro.core.agent

import com.wangzan101.ultronpro.core.capability.PromptEnv
import com.wangzan101.ultronpro.core.capability.PromptSections
import com.wangzan101.ultronpro.core.prompt.PersonaPrompt
import com.wangzan101.ultronpro.core.prompt.Prompts

/**
 * System prompt words: P0 identity (prompts/system/identity.md), P1 general principles (system/principles.md, no naming tool),
 * Connect to the general rules of general tools (capabilities/general.md, general tools are always there), and then connect to the paragraphs about the core self and each ability.
 * The paragraph only exists when that set of tools appears in the tool list sent to the model for this task: the instructions and tools come from the same judgment.
 * Spell it once at the beginning of the task, and the word in the task will not change.
 */
object SystemPrompt {
    /**
     * [assistant] is the assistant's self-proclaimed ( "named" by the person Gerry), defaulting on ULTRON-PRO; the tip is washed here by [PersonaPrompt.nickname] before entering the message.
     * Use it in the identity sentence when it is not ULTRON-PRO, followed by a description: ULTRON-PRO is the name of the App. ULTRON-PRO in the following text and tool description refers to this App and itself.
     * When ULTRON-PRO is the same as before without this parameter, byte by byte.
     */
    fun identity(assistant: String = PersonaPrompt.DEFAULT_NICKNAME): String {
        // It's just a name that's left outside the fence
        val name = PersonaPrompt.nickname(assistant)
        return listOfNotNull(
            Prompts.fill(Prompts.system("identity"), mapOf("assistant" to name)),
            if (name == PersonaPrompt.DEFAULT_NICKNAME) null else Prompts.fill(Prompts.read("persona/renamed.md"), mapOf("assistant" to name)),
            Prompts.system("principles"),
            read(GENERAL),
        ).joinToString("\n\n")
    }

    /** Follow the personality layer after identity, principles, and general rules; if there is no personality, return it as is. */
    fun withPersona(base: String, layer: String?): String = if (layer == null) base else "$base\n\n$layer"

    /**
     * Generate language instruction paragraphs based on language preferences.
     * When a specific language is selected (such as English, Chinese), it indicates that the model thinking, step instructions, tool intention and final reply are all in that language.
     * When the system is empty or self-adaptated, the indicator model follows strictly the language of the user ' s hint.
     */
    fun languageDirective(languageTag: String?): String {
        val tag = languageTag?.trim()?.lowercase()
        return when {
            tag == null || tag.isEmpty() || tag == "system" ->
                "## Communication & Reasoning Language\nAlways mirror the language of the user's prompt for all internal thinking, progress notes, tool call reasons, and final replies."
            tag.startsWith("en") ->
                "## Communication & Reasoning Language\nYou must think, formulate all progress notes, tool call reasons, and final replies in English."
            tag.startsWith("zh") ->
                "## Language Settings\nAll thinking processes, action intentions, execution progress and final responses are in Chinese."
            tag.startsWith("ug-latn") ->
                "## Til belgilimisi\nBarliq oylinish, ilgirilesh xatirisi, qoral ishlitish sewebi we axirqi jawabni Uyghur Latin Yëziqi (ULY) bilen Uyghurche yëzing. Ereb yëziqini ishletmeng."
            tag.startsWith("ug") ->
                "## تىل بەلگىلىمىسى\nبارلىق ئويلىنىش، ئىلگىرىلەش خاتىرىسى، قورال ئىشلىتىش سەۋەبى ۋە ئاخىرقى جاۋابنى ئۇيغۇرچە (ئەرەب يېزىقىدا) يېزىڭ."
            tag.startsWith("ja") ->
                "# Words set \n to think, to go, to be a guy, to answer the Japanese language in a way that is now in the middle of the debate #"
            tag.startsWith("es") ->
                "## Directiva de idioma\nDebes pensar, formular todas las notas de progreso, motivos de llamadas a herramientas y respuestas finales en español."
            tag.startsWith("ko") ->
                "## 언어 설정\n모든 생각, 진행 상황 메모, 도구 호출 이유 및 최종 답변은 한국어로 작성해야 합니다."
            tag.startsWith("ar") ->
                "## توجيه اللغة\nيجب عليك التفكير وكتابة جميع ملاحظات التقدم وأسباب استخدام الأدوات والردود النهائية باللغة العربية."
            tag.startsWith("fa") ->
                "## راهنمای زبان\nباید تمام افکار، یادداشت‌های پیشرفت، دلایل فراخوانی ابزارها و پاسخ‌های نهایی را به فارسی بنویسید."
            tag.startsWith("pt") ->
                "## Diretriz de idioma\nVocê deve pensar, formular todas as notas de progresso, motivos de chamada de ferramentas e respostas finais em português."
            tag.startsWith("id") || tag.startsWith("in") ->
                "## Arahan Bahasa\nAnda harus berpikir, menulis semua catatan kemajuan, alasan pemanggilan alat, dan balasan akhir dalam bahasa Indonesia."
            tag.startsWith("ru") ->
                "## Языковая директива\nВы должны думать, формулировать все заметки о ходе выполнения, причины вызова инструментов и окончательные ответы на русском языке."
            tag.startsWith("tr") ->
                "## Dil Yönergesi\nTüm düşünceleri, ilerleme notlarını, araç çağrı nedenlerini ve nihai yanıtları Türkçe olarak oluşturmalısınız."
            else ->
                "## Communication & Reasoning Language\nAlways mirror the language of the user's prompt for all internal thinking, progress notes, tool call reasons, and final replies."
        }
    }

    /** The base prompt word is followed by the language command layer. */
    fun withLanguage(base: String, languageTag: String?): String {
        val directive = languageDirective(languageTag)
        return if (directive.isBlank()) base else "$base\n\n$directive"
    }

    /**
     * The round in the group: Indicates that this is a group chat and whether the person speaking now is the user himself. If it is not the person you are, write the other person’s id ([member]) in this group,
     * The model will not treat group friends as users and tell group friends about users.
     */
    fun inGroup(base: String, owner: Boolean, member: String): String = "$base\n\n" +
        if (owner) Prompts.system("group_owner") else Prompts.fill(Prompts.system("group_member"), mapOf("member" to member))

    fun assemble(identity: String, sections: List<String>): String = (listOf(identity) + sections).joinToString("\n\n")

    private const val GENERAL = "general"

    /** A description of an ability. */
    internal fun read(name: String): String = Prompts.capability(name)
}

/**
 * The core own paragraphs are ranked before each ability: which entrance should be used to enter the groups that are expanded before use (groups, only the entrances given by this task are listed; they will be retained after expansion, and the system prompt words will change less);
 * How to choose when there are more than two screens and how to cooperate between the two screens (channels); handover after unfolding the screen and handing it over to the user and before placing the order and sending it out (handover);
 * How to read the action result when it has its own screen (inline-screen); multiple steps at a time (batch).
 */
internal object CoreSections : PromptSections {
    override fun sections(env: PromptEnv): List<String> = listOfNotNull(
        env.gate(SystemPrompt.read("groups")).takeIf { it.lines().size > 1 },
        SystemPrompt.read("channels").takeIf { env.screens >= 2 },
        SystemPrompt.read("handover").takeIf { env.openScreens >= 1 },
        SystemPrompt.read("inline-screen").takeIf { env.inlineScreen && env.openScreens >= 1 },
        SystemPrompt.read("batch").takeIf { DO_STEPS_TOOL in env.offered },
    ).map(env::gate)
}
