package com.wangzan101.ultronpro.core.agent

import com.wangzan101.ultronpro.core.model.ModelError
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ModelErrorReasonTest {
    @Test fun rateLimitHasStableFailureCode() {
        val failure = StopRules.modelFailed(ModelError.RateLimited(null))
        assertEquals(FailKind.Model, failure.kind)
        assertEquals(FailureCode.ModelRateLimited, failure.code)
        assertEquals(FailureCode.Network, StopRules.modelFailed(ModelError.Network()).code)
    }

    /** No model was found: the model name was known as which, where and what the model name was changed; the generic version was returned when it was not known. */
    @Test fun modelNotFoundNamesTheModel() {
        assertEquals(
            "The model \"gemini\" does not exist with this service provider. Go set up the Zolulu model, check the model name (to fill in the complete model, ID, for example, the model name for Gemini is similar to gemini-flash-latest) or change to the corresponding preset.",
            StopRules.modelFailed(ModelError.ModelNotFound("gemini")).reason,
        )
        assertEquals("The model was not found, please go to the Settings Pixar model to check the model name and Base URL for correctness.", StopRules.modelFailed(ModelError.ModelNotFound()).reason)
        assertEquals("No model \"gemini\" found", ModelError.ModelNotFound("gemini").message)
    }

    /** 404 It may also be that the gateway or relay service is saying something else: when there are original words, the original words are used, it is not determined that the model does not exist, and the point at the end of the sentence is not repeated; when there are no original words, it is the same as above. */
    @Test fun modelNotFoundCarriesWhatTheServerSaid() {
        assertEquals(
            "Call Modelgroup/rpaThe service responded:none of group/rpa's models is ready. It may be the model name is not correct, or the service is temporarily unavailable." +
                "Go set the Zippo model, check the model name (to fill in the complete model, ID, for example, with a model name similar to Gemini) or change to the corresponding preset.",
            StopRules.modelFailed(ModelError.ModelNotFound("group/rpa", "none of group/rpa's models is ready")).reason,
        )
        assertEquals(
            "Server response: The model `x` does not exist. Maybe the model name is wrong, or the service is temporarily unavailable. Please go to Settings › Models to check if the model name and Base URL are correct. ",
            StopRules.modelFailed(ModelError.ModelNotFound("", "The model `x` does not exist.")).reason,
        )
        val said = StopRules.modelFailed(ModelError.ModelNotFound("m", "gone")).reason
        assertFalse(said.contains("Cannot initialise Evolution's mail component"))
    }

    /** Quoting the original words of the server in the sentence, the three failures with the original words only remove the period at the end; the truncated ellipsis remains unchanged. */
    @Test fun quotedServerTextDropsOneTrailingPeriod() {
        fun reasons(detail: String) = listOf(
            StopRules.modelFailed(ModelError.ModelNotFound("m", detail)).reason,
            StopRules.modelFailed(ModelError.ChatGptNotEligible(detail)).reason,
            StopRules.modelFailed(ModelError.AccountPlanNotAllowed("ChatGPT", detail)).reason,
        )
        reasons("Not allowed.").forEach { assertTrue(it, it.contains("Not allowed。") && !it.contains("Not allowed.")) }
        reasons("Not allowed.").forEach { assertTrue(it, it.contains("Not allowed.") && !it.contains("Not allowed.")) }
        reasons("Not allowed").forEach { assertTrue(it, it.contains("Not allowed。")) }
        reasons("Too long…").forEach { assertTrue(it, it.contains("Too long…。")) }
        reasons("Wait...").forEach { assertTrue(it, it.contains("Wait...。")) }
    }

    /** This account is not a model that can be used, a model that does not support tools: specify which is it, where it is to be exchanged, or to open it in the back of the service provider. */
    @Test fun modelNotAvailableNamesTheModel() {
        assertEquals(
            "The model \"qwen-max\" account is not open or is not valid. Go set the Zilong model for a model or open it in the backstage of the service provider.",
            StopRules.modelFailed(ModelError.ModelNotAvailable("qwen-max", "not activated")).reason,
        )
        assertEquals(
            "The model \"gemma\" does not support the call tool, and the ULTRON-PRO works by means of a tool. To set the › model for a model that will call the tool.",
            StopRules.modelFailed(ModelError.ToolsUnsupported("gemma")).reason,
        )
    }

    /** When the thinking intensity is rejected by the server, the parameter error is retained and pointed to the gear setting, and the Base URL or interface type is no longer falsely reported. */
    @Test fun rejectedReasoningEffortPointsToTheActualSetting() {
        val detail = "Invalid value: 'ultra'. Supported values are: 'none', 'minimal', 'low', 'medium', 'high', 'xhigh', and 'max'."
        val reason = StopRules.modelFailed(ModelError.ReasoningEffortRejected(detail)).reason
        assertTrue(reason.contains(detail.dropLast(1)))
        assertTrue(reason.contains("Think intensity to default"))
        assertFalse(reason.contains("Base URL"))
        assertFalse(reason.contains("Interface Type"))
    }

    /** The entire chain failed: the main message is the error of the main model, followed by the status code and one-line summary of each model (MK-1 batch 2). */
    @Test fun chainFailedLeadsWithPrimaryAndListsTrail() {
        val primary = ModelError.RateLimited(null)
        val e = ModelError.ChainFailed(primary, listOf("inferx-main" to primary, "gemini-backup" to ModelError.Server(400)))
        val reason = StopRules.modelFailed(e).reason
        assertTrue(reason.startsWith(userReason(primary)))
        assertTrue(reason.contains("「inferx-main」 HTTP 429"))
        assertTrue(reason.contains("「gemini-backup」 HTTP 400"))
    }

    /** There is its own explanation for disconnection, and the Base URL is not mentioned; if it really cannot be parsed (the format does not match), it will prompt to check the Base URL and interface type. */
    @Test fun serverErrorIncludesQuotedDetailWhenPresentAndOmitsWhenBlank() {
        val withDetail = userReason(ModelError.Server(400, "Invalid schema: Pointer '/\$defs/Filter' does not exist."))
        assertTrue(withDetail.contains("HTTP 400: Invalid schema: Pointer '/\$defs/Filter' does not exist"))
        assertFalse(withDetail.contains("does not exist.)"))

        assertEquals("Model service error (HTTP 500), please try again later.", userReason(ModelError.Server(500, null)))
        assertEquals("Model service error (HTTP 502), please try again later.", userReason(ModelError.Server(502, "   ")))
        assertEquals("Model service error (HTTP 502), please try again later.", userReason(ModelError.Server(502, "<html><body>502 Bad Gateway</body></html>")))

        val redacted = userReason(ModelError.Server(400, "Invalid key sk-1234567890abcdef123456 or Bearer secretToken123456"))
        assertFalse(redacted.contains("sk-1234567890abcdef123456"))
        assertFalse(redacted.contains("secretToken123456"))
        assertTrue(redacted.contains("***"))
    }

    @Test fun streamCutIsNotBlamedOnConfiguration() {
        val cut = StopRules.modelFailed(ModelError.StreamCut()).reason
        assertTrue(cut.contains("The connection was cut up upstream"))
        assertTrue(cut.contains("After retrying"))
        assertFalse(cut.contains("Base URL"))
        assertFalse(cut.contains("Interface Type"))
        assertTrue(StopRules.modelFailed(ModelError.BadResponse("Fluid response is not legal JSON")).reason.contains("Check if Base URL matches the interface type"))
    }

    /** After the interface is installed with translation, the failure description generated by core will be taken from the interface text according to the failure code; the code and parameters will be left as they are. */
    @Test fun installedTranslationRendersEveryStopRule() {
        try {
            FailureTexts.localized = { "L:$it" }
            assertEquals("L:${FailureCode.StepLimit(5)}", StopRules.stepLimit(5).reason)
            assertEquals(FailureCode.NoAnswer, StopRules.noAnswer().code)
            assertTrue(StopRules.modelFailed(ModelError.Server(502)).reason.startsWith("L:Server"))
            assertTrue(StopRules.modelFailed(IllegalStateException("x")).code is FailureCode.ModelException)
        } finally {
            FailureTexts.localized = null
        }
    }
}

private fun userReason(e: ModelError): String = FailureTexts.text(FailureCode.of(e))
