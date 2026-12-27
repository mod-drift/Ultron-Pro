package com.wangzan101.ultronpro.core.screen.uistate

/**
 * Replace traditional Chinese characters with simplified Chinese: the word lists for buttons, amounts, and prompts are all written in simplified Chinese. Traditional Chinese interfaces (delete→ delete, checkout, →checkout) should be changed first, then judged by the same set of words.
 * Only words that can be used in the vocabulary list are included; If you add new characters in the vocabulary list, you need to add them here as well.
 */
object Hant {
    internal const val TRADITIONAL ="Individual purchases of surplus internal reductions and deletion orders are issued after the document is issued, and the main report is submitted to the machine, the current code is confirmed, the red contract is finely arranged, the payment group is registered, the document is recognized, the certificate is evaluated, the account is requested, the purchase fee is appreciated, the vehicle is transferred and transported, the payment is received, the money and silver are canceled and the key is pre-quota, and the horse verification account is recorded"
    internal const val SIMPLIFIED = "Individual purchases of excess and internal deletion orders are processed after the dispatch of the order, the main report is processed and recorded, the machine channel point is the current code, the number is confirmed, the red contract is finely arranged, the payment group is completed, the registration is recognized, the system is established, the evaluation is requested, the goods are purchased, the reward vehicle is transferred, the transport and delivery is received, the money and silver are canceled and the key is pre-quota, the horse is verified, the account is processed, the storage is restored, the system is restored"
    private val MAP = TRADITIONAL.zip(SIMPLIFIED).toMap()

    fun fold(text: String): String {
        if (text.none { it in MAP }) return text
        return String(CharArray(text.length) { MAP[text[it]] ?: text[it] })
    }
}
