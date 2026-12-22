package com.wangzan101.ultronpro.core.run

import com.wangzan101.ultronpro.core.cap.discord.DiscordApiException
import com.wangzan101.ultronpro.core.cap.slack.SlackApiException
import com.wangzan101.ultronpro.core.cap.telegram.TelegramApiException
import com.wangzan101.ultronpro.core.cap.telegram.TelegramHttpException
import com.wangzan101.ultronpro.core.cap.wechat.WechatApiException
import kotlinx.coroutines.CancellationException
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.IOException
import java.net.SocketTimeoutException

/** The same set of algorithms for sending exceptions through four channels: if the server explicitly rejects it, it will be counted as a failure, if the network IO is counted as uncertain, and the rest will be counted as a failure. */
class SendOutcomeOfTest {
    @Test fun apiRejectionsFailOnEveryChannel() {
        for (e in listOf(
            WechatApiException(1, "x"), TelegramApiException(400, "x"),
            DiscordApiException(403, message = "x"), SlackApiException("channel_not_found", "x"),
        )) assertEquals(e.javaClass.simpleName, SendOutcome.Failed, sendOutcomeOf(e))
    }

    @Test fun networkIoIsUncertainAndLocalErrorsFail() {
        assertEquals(SendOutcome.Uncertain, sendOutcomeOf(SocketTimeoutException()))
        assertEquals(SendOutcome.Uncertain, sendOutcomeOf(IOException("reset")))
        assertEquals(SendOutcome.Uncertain, sendOutcomeOf(TelegramHttpException(502)))
        assertEquals(SendOutcome.Failed, sendOutcomeOf(IllegalStateException()))
    }

    @Test(expected = CancellationException::class) fun cancellationIsRethrown() {
        sendOutcomeOf(CancellationException("stop"))
    }
}
