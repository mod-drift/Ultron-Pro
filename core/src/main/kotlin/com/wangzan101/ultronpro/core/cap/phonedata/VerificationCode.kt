package com.wangzan101.ultronpro.core.cap.phonedata

/**
 * Checking for a pass code from a text message: first, the 4-8 bits (both front and back) next to the words "Certification code / Dynamic code /code/OTP"
 * SMS messages without such words are not counted as verification code messages. phone_data_read kind=sms_code Use it to select the latest verification code text message.
 */
object VerificationCode {
    private const val WORDS = "Authentication Code|Verify|Dynamic Code|Dynamic Password|Confirm code.|Security code|Login Code|verification code|security code|one-time code|passcode|code|OTP"
    private val keyword = Regex("(?:$WORDS)", RegexOption.IGNORE_CASE)
    private val after = Regex("(?:$WORDS)[^0-9]{0,12}?(?<![0-9])([0-9]{4,8})(?![0-9])", RegexOption.IGNORE_CASE)
    private val before = Regex("(?<![0-9])([0-9]{4,8})(?![0-9])[^0-9]{0,12}?(?:$WORDS)", RegexOption.IGNORE_CASE)
    private val number = Regex("(?<![0-9])([0-9]{4,8})(?![0-9])")

    fun find(body: String): String? {
        if (!keyword.containsMatchIn(body)) return null
        after.find(body)?.let { return it.groupValues[1] }
        before.find(body)?.let { return it.groupValues[1] }
        return number.find(body)?.groupValues?.get(1)
    }
}
