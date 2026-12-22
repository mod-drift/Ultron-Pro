package com.wangzan101.ultronpro.core.cap.phonedata

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class VerificationCodeTest {
    /** Common writing method: the code is after or before the keyword, recognized in both Chinese and English; text messages without keywords are not counted. */
    @Test
    fun findsCodeNextToTheKeyword() {
        assertEquals("482913", VerificationCode.find("Validation code 482913, used for login, valid for five minutes."))
        assertEquals("7731", VerificationCode.find("[A bank] Your dynamic code is: 7731, do not divulge."))
        assertEquals("590214", VerificationCode.find("590214 is your login code. It's valid in 10 minutes"))
        assertEquals("123456", VerificationCode.find("Your verification code is 123456. It expires in 10 minutes."))
        assertEquals("88231", VerificationCode.find("G-88231 is your Google code."))
        assertNull(VerificationCode.find("[Step delivery] Your package is in cabinet 12, please pick up the package to 3."))
    }

    /** Account tail number, time and other numbers do not compete with the verification code. */
    @Test
    fun prefersTheNumberByTheKeywordOverOtherNumbers() {
        assertEquals("246810", VerificationCode.find("The account login number 246810, 2025, [the final number of the caller] 1234, is valid."))
    }
}
