package com.wangzan101.ultronpro.core.model

import com.wangzan101.ultronpro.core.model.Author
import com.wangzan101.ultronpro.core.model.Message
import com.wangzan101.ultronpro.core.model.Part
import com.wangzan101.ultronpro.core.model.Role
import org.junit.Assert.assertEquals
import org.junit.Test

class TokenEstimateTest {
    @Test fun hanAndLatin() {
        // 8 non-Chinese characters / 4 = 2; 4 Chinese characters × 0.75 = 3
        assertEquals(5, TokenEstimate.of(listOf(Message(Role.User, listOf(Part.Text("abcdefgh Open Settings")), Author.UltronPro))))
        // The name and parameters to be used by the tool, the results of the tool are included
        val call = Part.ToolCall("c1", "tap", "{}")
        val result = Part.ToolResult("c1", "12345678", isError = false)
        assertEquals(4, TokenEstimate.of(listOf(Message(Role.Assistant, listOf(call), Author.UltronPro), Message(Role.Tool, listOf(result), Author.UltronPro))))
        assertEquals(0, TokenEstimate.of(emptyList()))
    }

    @Test fun imagesCountFixed() {
        val big = "A".repeat(400_000)
        assertEquals(1000, TokenEstimate.of(listOf(Message(Role.User, listOf(Part.Image(big)), Author.UltronPro))))
        assertEquals(2001, TokenEstimate.of(listOf(Message(Role.User, listOf(Part.Image("x"), Part.Text("abcd"), Part.Image("y")), Author.UltronPro))))
    }

    @Test fun cjkPunctuationFullWidthKanaHangulCountAsWide() {
        // """A"" "A"" "A"" "A"" "A"" "A"" "A" "A" "A" "A"" "A" "A" "A" "A" "A" "A" "A" "A" "A" "A" "A" "A" "A" "A" "A" "A" "A " "A" "A" "A " "A" "A " " "A" " "A " " " "A" " "A " " , "A " " " "A " " " " " "A " " " " " " " "A " , " " " " "A " " " " " " " " " " " " " " " " " " " " " " " " " " " " " " " " " " " " " " " " " " " " " " " " " " " " " " " " " " " " " " " " " " " " " " " " " " " " " " " " " " " " " " " " " " " " " " " " " " "
        assertEquals(6, TokenEstimate.of("I'm sorry"))
        assertEquals(1, TokenEstimate.of("abcd"))
    }

    @Test fun imagesWithSizeCountByPixels() {
        // Original resolution 1224x2700 and compressed 580x1280 (long edge 1280)
        val (w, h) = com.wangzan101.ultronpro.core.screen.vision.ModelImage.scaled(1224, 2700)
        assertEquals(580 to 1280, w to h)
        assertEquals(4407, TokenEstimate.of(listOf(Message(Role.User, listOf(Part.Image("x", width = 1224, height = 2700)), Author.UltronPro))))
        assertEquals(990, TokenEstimate.of(listOf(Message(Role.User, listOf(Part.Image("x", width = w, height = h)), Author.UltronPro))))
    }
}
