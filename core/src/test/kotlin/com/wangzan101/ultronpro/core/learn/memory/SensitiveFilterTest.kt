package com.wangzan101.ultronpro.core.learn.memory

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class SensitiveFilterTest {
    @Test fun passwordWithDigitsHit() {
        assertEquals("password", SensitiveFilter.hit("The payment code is 123456"))
        assertNotNull(SensitiveFilter.hit("Portal ban: 8866"))
        assertNotNull(SensitiveFilter.hit("123456 is my password"))
        assertNull(SensitiveFilter.hit("Users will look for a customer's uniform when they forget the password")) // Only keywords without digital letters
    }

    @Test fun verificationCodeHit() {
        assertNotNull(SensitiveFilter.hit("Authentication code 4821"))
        assertNotNull(SensitiveFilter.hit("Credit card. CVV. It's 1234"))
        assertNotNull(SensitiveFilter.hit("PIN: 0000"))
    }

    @Test fun idNumberHit() {
        assertEquals("id_number", SensitiveFilter.hit("My ID 110105, 1949 1231002 X"))
        assertEquals("id_number", SensitiveFilter.hit("ID No. 44308900111239"))
    }

    @Test fun idFormatWithBadDateOrCheckDigitNotId() {
        assertNotEquals("id_number", SensitiveFilter.hit("Single 440308199001011234")) // Checkpoint is wrong
        assertNotEquals("id_number", SensitiveFilter.hit("Single 110105194913310021")) // 13 Month
    }

    @Test fun fullWidthAndSpacedDigitsHit() {
        assertNotNull(SensitiveFilter.hit("Authentication code 1 2 3 4"))
        assertNotNull(SensitiveFilter.hit("The payment code is 123456"))
        assertEquals("id_number", SensitiveFilter.hit("ID card 110105, 1949 1231002X"))
    }

    @Test fun pinAndOtpNeedDigits() {
        assertNotNull(SensitiveFilter.hit("otp 552211"))
        assertNull(SensitiveFilter.hit("pin this note to the top"))
        assertNull(SensitiveFilter.hit("PIN: abcd"))
    }

    @Test fun luhnCardHit() {
        assertEquals("card_number", SensitiveFilter.hit("Card number 4111111111111111"))
        assertEquals("card_number", SensitiveFilter.hit("Card number 4111 1111 1111 1111"))
        assertEquals("card_number", SensitiveFilter.hit("Card No. 62220200112233446")) // 19 bit, passing Luhn
    }

    @Test fun nonLuhnLongNumberNotHit() {
        assertNull(SensitiveFilter.hit("Order number 4111111111111112"))
    }

    @Test fun phoneAndAddressAllowed() {
        assertNull(SensitiveFilter.hit("My cell number, 13800138000"))
        assertNull(SensitiveFilter.hit("Send it to the Zhangjiang Road in Pudong"))
        assertNull(SensitiveFilter.hit("The user's mother wrote in her tweets \"Mom\" for her birthday, 1960-05-01"))
        assertNull(SensitiveFilter.hit("User has put a top on pinned and planned for the 2024 year")) // pin. Words
    }

    @Test fun apiKeyHit() {
        assertEquals("api_key", SensitiveFilter.hit("key. It's sk-" + "a1B2c3D4e5F6g7H8i9J0k1L2"))
    }

    @Test fun englishVariantsHit() {
        assertNotNull(SensitiveFilter.hit("my password is hunter2"))
        assertNotNull(SensitiveFilter.hit("Passcode: 7788"))
        assertNotNull(SensitiveFilter.hit("the verification code was 552211"))
        assertNotNull(SensitiveFilter.hit("security code 998"+"7"))
    }

    @Test fun passwordWithSymbolsHit() {
        assertEquals("password", SensitiveFilter.hit("WiFi password is P@ssw0rd!"))
        assertNotNull(SensitiveFilter.hit("The password is Abc@1234"))
        assertNotNull(SensitiveFilter.hit("The password is my_pass123"))
        assertNotNull(SensitiveFilter.hit("The password is 'qwe!123'"))
        assertNotNull(SensitiveFilter.hit("P@ssw0rd! My password!"))
        assertNotNull(SensitiveFilter.hit("my password is C0rr3ct!Horse"))
    }

    @Test fun quotedPasswordHit() {
        assertNotNull(SensitiveFilter.hit("The email code is... \"abc12345\""))
    }

    @Test fun symbolRulesDoNotFlagDescriptions() {
        assertNull(SensitiveFilter.hit("Password is 12-32 bit")) // Pure digital belt separator: length
        assertNull(SensitiveFilter.hit("password is n/a"))
        assertNull(SensitiveFilter.hit("Password is \tkökt")) // Variable, not the password itself
        assertNull(SensitiveFilter.hit("The password is <your-password>"))
        assertNull(SensitiveFilter.hit("My password can't be reset online")) // The abbreviation is not a symbol in the code
    }

    // The following three rules are general rules, not individual cases: when changing the width or narrowing of regular rules, any writing method that is broken will be reported.

    /** Any type of quotation marks that the signed password package is in, the keywords in front or in the back, Chinese or English, must be blocked; the type of quotation marks should not determine whether to block or not. */
    @Test fun symbolPasswordInAnyQuoteHit() {
        val quotes = listOf("\"" to "\"", "'" to "'", "“" to "”", "‘" to "’", "「" to "」", "『" to "』")
        val secrets = listOf("abc!12345", "UltronPro_2024", "Home-5G#88", "p@ss-123", "zz!9yy8")
        for ((open, close) in quotes) for (secret in secrets) {
            val q = "$open$secret$close"
            for (text in listOf("The password is $q", "WiFi password is $q", "Mailbox password: $q", "my password is $q", "password: $q", "${q} is my password")) {
                assertEquals(text, "password", SensitiveFilter.hit(text))
            }
        }
    }

    /** Variable names, template placeholders, and coding only refer to the password, not the password itself: no matter which way it is written, it is not blocked. */
    @Test fun placeholdersAreNotPasswords() {
        val placeholders = listOf(
            "\$DB_PASSWORD", "\${WIFI_PASS}", "<your-password>", "<hidden>", "%WIFI_PASS%", "{{wifi_password}}", "[REDACTED]", "******",
        )
        for (p in placeholders) for (text in listOf("The password is $p", "WiFi password is $p", "password: $p", "my password is $p")) {
            assertNull(text, SensitiveFilter.hit(text))
        }
    }

    /** A paragraph with only numbers and delimiters talks about length and rules, not passwords. */
    @Test fun digitOnlyRangesAreDescriptions() {
        for (text in listOf("Password is 12-32 bit", "Password is 1-2-3 bit", "Password is 8~16 bit", "Password is 6/8 bit", "password is 8-64 characters")) {
            assertNull(text, SensitiveFilter.hit(text))
        }
    }
}
