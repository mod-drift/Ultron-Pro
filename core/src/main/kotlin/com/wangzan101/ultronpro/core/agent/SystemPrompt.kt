package com.wangzan101.ultronpro.core.agent

import com.wangzan101.ultronpro.core.capability.PromptEnv
import com.wangzan101.ultronpro.core.capability.PromptSections
import com.wangzan101.ultronpro.core.prompt.PersonaPrompt
import com.wangzan101.ultronpro.core.prompt.Prompts

/**
 * System prompts: P0 Identity (prompts/system/identity.md), P1 General Guidelines (system/principles.md, no-name tool),
 * Connect to the general rules of general tools (capabilities/general.md, general tools are always there), then connect to the core and the paragraphs given by each capability.
 * Paragraphs only appear when that set of tools appears in the tool list sent to the model in this task: the explanation and tool come from the same judgment.
 * Fight once at the start of the quest, and the character remains unchanged within the quest.
 */
object SystemPrompt {
    /**
     * [assistant] is the assistant's self-designation (the "title" in personality), default ULTRON-PRO; Before entering the prompt, here it is cleaned by [PersonaPrompt.nickname].
     * If it is not ULTRON-PRO, use it in the identity sentence, followed by a note: ULTRON-PRO is the name of the app; in the following text and tool description, ULTRON-PRO refers to the app and itself.
     * When it is ULTRON-PRO, it is the same byte before this parameter.
     */
    fun identity(assistant: String = PersonaPrompt.DEFAULT_NICKNAME): String {
        // The address fell outside the fence, so I cleaned it myself again, not expecting the caller to wash it
        val name = PersonaPrompt.nickname(assistant)
        return listOfNotNull(
            Prompts.fill(Prompts.system("identity"), mapOf("assistant" to name)),
            if (name == PersonaPrompt.DEFAULT_NICKNAME) null else Prompts.fill(Prompts.read("persona/renamed.md"), mapOf("assistant" to name)),
            Prompts.system("principles"),
            read(GENERAL),
        ).joinToString("\n\n")
    }

    /** After identity, norms, and general rules, the personality layer follows; Returns as it is when it has no personality. */
    fun withPersona(base: String, layer: String?): String = if (layer == null) base else "$base\n\n$layer"

    /**
     * Generate language instruction paragraphs based on language preferences.
     * When a specific language is selected (such as English), it instructs the model to think, explain the steps, use the tool's intent, and ultimately respond in that language.
     * When empty or system adaptive, instructs the model to strictly follow the language of the user's prompt.
     */
    fun languageDirective(languageTag: String?): String {
        val tag = languageTag?.trim()?.lowercase()
        return when {
            tag == null || tag.isEmpty() || tag == "system" ->
                "## Communication & Reasoning Language\nAlways mirror the language of the user's prompt for all internal thinking, progress notes, tool call reasons, and final replies."
            tag.startsWith("en") ->
                "## Communication & Reasoning Language\nYou must think, formulate all progress notes, tool call reasons, and final replies in English."
            tag.startsWith("zh") ->
                "## Language Settings \n All thought processes, actions, intentions, execution progress, and final replies are in Chinese."
            tag.startsWith("ug-latn") ->
                "## Til belgilimisi\nBarliq oylinish, ilgirilesh xatirisi, qoral ishlitish sewebi we axirqi jawabni Uyghur Latin Yëziqi (ULY) bilen Uyghurche yëzing. Ereb yëziqini ishletmeng."
            tag.startsWith("ug") ->
                "## تىل بەلگىلىمىسى\nبارلىق ئويلىنىش، ئىلگىرىلەش خاتىرىسى، قورال ئىشلىتىش سەۋەبى ۋە ئاخىرقى جاۋابنى ئۇيغۇرچە (ئەرەب يېزىقىدا) يېزىڭ."
            tag.startsWith("ja") ->
                "## Language Settings \n All thoughts, progress notes, tool reasons, and answers should be in Japanese."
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

    /** Attach the language instruction layer after the base prompt. */
    fun withLanguage(base: String, languageTag: String?): String {
        val directive = languageDirective(languageTag)
        return if (directive.isBlank()) base else "$base\n\n$directive"
    }

    /**
     * The group round: indicates this is a group chat, and the person speaking now is not the user themselves. If not the person, write the other person's ID in this group ([[member]),
     * The model won't treat group members as users or share their stories with them.
     */
    fun inGroup(base: String, owner: Boolean, member: String): String = "$base\n\n" +
        if (owner) Prompts.system("group_owner") else Prompts.fill(Prompts.system("group_member"), mapOf("member" to member))

    fun assemble(identity: String, sections: List<String>): String = (listOf(identity) + sections).joinToString("\n\n")

    private const val GENERAL = "general"

    /** A paragraph explaining the ability. */
    internal fun read(name: String): String = Prompts.capability(name)
}

/**
 * The core self section is listed before each ability: the groups that have just been used enter through which entry (groups, only the entrances assigned to this task; After expanding, keep it as usual, with fewer system prompts);
 * When there are more than two screens, how to choose and how to coordinate between the two screens (channels); Handover after unfolding the screen and handing it to the user before placing and sending orders;
 * How to read the action result when it comes with a built-in screen (inline-screen); Multiple steps at once (batch).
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
