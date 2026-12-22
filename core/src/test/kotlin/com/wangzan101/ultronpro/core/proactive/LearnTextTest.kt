package com.wangzan101.ultronpro.core.proactive

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LearnTextTest {
    private fun auth(s: String) = LearnText.authCode(LearnText.nfkc(s))

    @Test fun loginCodesUnderOtherNamesAreCaught() {
        listOf(
            "Login code 482913", "Login code 482913", "Login code: 482913", "Login code is 482913", "Your login code is 4829",
            "482913 is your login code", "Authorization code A-482913", "Confirmation code 482 913", "Login code 4 8 2 9 1 3",
            "Login Code ４８２９１３", "Authentication 482913", "Login: 482913", "Login Code (482913)", "Login Code",
            "Password abc12345", "Zenium: hunter2x", "비밀번호 1234", "contraseña: abc12345", "senha 482913", "пароль qwerty12",
            "Authentication code 482913", "인증번호 482913", "인증 코드: 482913",
            "código de verificación: 482913", "Código de verificação 482913",
            "Код подтверждения: 482913", "Kode verifikasi 482913", "رمز التحقق 482913", "کد تایید ۴۸۲۹۱۳",
        ).forEach { assertTrue(it, auth(it)) }
    }

    @Test fun aBareEnglishCodeIsCaughtUnlessTheWordBeforeSaysOtherwise() {
        listOf(
            "Login code: 482913", "Your code is 482913", "Your Example ID Code is: 482913", "sign-in code 482913",
            "Your chat code: 482-913", "482913 is your login code", "482913 is your Example verification code",
            "code 482913", "Code: 4829", "code is 4829",
        ).forEach { assertTrue(it, auth(it)) }
        listOf(
            "zip code 10001", "Postal code: 100080", "error code 5001", "QR code 1234", "promo code 2024",
            "code review 2026", "barcode 12345678", "decode 12345", "10001 is your zip code",
            // The number of 4 digits in space only is more than half a year
            "Advent of Code 2026", "Summer of Code 2026", "Code 2026 Conference", "the code issue 12345",
        ).forEach { assertFalse(it, auth(it)) }
    }

    @Test fun codesThatAreNotCredentialsAndOrdinaryNumbersStay() {
        listOf(
            "Pickup code 482913", "Redemption code 482913", "Invitation code 482913", "Scan the QR code to receive 5000 points", "Postcode 100080", "Page number 1024",
            "Received 3500 yuan", "Order will be shipped in November 2026", "Error code 5001", "Phone number 4829", "Login code has been sent and is valid within 5 minutes",
            "Confirming 2026 class at the docks", "contraseña nueva enviada", "senha incorreta", "reset", "Password updated",
            // There's a number in the sentence after the word "code." It's not a code
            "senha alterada em 12 de novembro", "contraseña cambiada el 12 de noviembre", "kata sandi diubah pada 12 November",
        ).forEach { assertFalse(it, auth(it)) }
    }

    // Web sites, single numbers, telephones, as they are: that's what users are looking for
    @Test fun briefKeepsLinksAndLongNumbers() {
        val text = "Express delivery unit SF1234567890, telephone 138 2KT 5678, details https://example.com/a"
        assertEquals(text, LearnText.brief(text))
    }

    @Test fun theWholeGateStillIncludesTheMainFilter() {
        assertTrue(LearnText.sensitive("Authentication code 482913"))
        assertTrue(LearnText.sensitive("Login Code 482913"))
        assertFalse(LearnText.sensitive("Take the code 482913"))
        assertFalse(LearnText.sensitive("Friday 15:30 meeting"))
    }
}
