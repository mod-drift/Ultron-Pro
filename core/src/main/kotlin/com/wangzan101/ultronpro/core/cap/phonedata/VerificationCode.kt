package com.wangzan101.ultronpro.core.cap.phonedata

/**
 * Find the verification code in a text message: first look for the 4–8 digits next to words like "verification code/check code/dynamic code/code/OTP" (both front and back are accepted);
 * Messages without these characters are not considered verification code messages. phone_data_read kind=sms_code use it to pick out the latest verification code SMS.
 */
object VerificationCode {
    private const val WORDS = "\u9a8c\u8bc1\u7801|\u6821\u9a8c\u7801|\u52a8\u6001\u7801|\u52a8\u6001\u5bc6\u7801|\u786e\u8ba4\u7801|\u5b89\u5168\u7801|\u767b\u5f55\u7801|verification code|security code|one-time code|passcode|code|OTP"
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
