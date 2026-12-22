package com.wangzan101.ultronpro.core.screen.uistate

/**
 * Change traditional Chinese characters to simplified Chinese: the vocabulary lists for buttons, amounts, and prompts are all written in simplified Chinese. The traditional Chinese interface (delete → delete, checkout → checkout) must be changed first and then judged according to the same set of vocabulary lists.
 * Only the words that are used in the vocabulary list are collected; new words are added to the vocabulary list, so they must be added here.
 */
object Hant {
    internal const val TRADITIONAL ="A copy of the post-officer's current code for the post-officer interface after a purchase of the surplus reduction in the single-cycle counter is a simple red-coloured, detailed-coloured job contract for recognition evaluation of the request to purchase the purchase of the car and transfer the car to the money-transfer key for transfer to the horse-test account to find the memory check"
    internal const val SIMPLIFIED = "A single copy of the current number of the main recorder slot points after the purchase of the Euzu, the reduction or deletion of the single calendar, is a simple red tape, a copy of the Quiztort Book Bookboard, and a certificate of recognition is issued that the purchase fee is to be transferred to the forwarding silver key pre-sale account"
    private val MAP = TRADITIONAL.zip(SIMPLIFIED).toMap()

    fun fold(text: String): String {
        if (text.none { it in MAP }) return text
        return String(CharArray(text.length) { MAP[text[it]] ?: text[it] })
    }
}
