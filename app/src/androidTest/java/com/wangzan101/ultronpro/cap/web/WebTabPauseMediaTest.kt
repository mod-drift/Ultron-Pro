package com.wangzan101.ultronpro.cap.web

import android.view.WindowManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.webkit.WebViewAssetLoader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.coroutines.resume

/** Real machine test: When the label is still there and there is no place to turn off its sound on the interface, stop the media on the page (to leave the browser page). */
@RunWith(AndroidJUnit4::class)
class WebTabPauseMediaTest {
    private val instr = InstrumentationRegistry.getInstrumentation()
    private val ctx = instr.targetContext
    private lateinit var host: WebHost
    private lateinit var tab: WebTab

    @Before
    fun setUp() {
        val bounds = ctx.getSystemService(WindowManager::class.java).currentWindowMetrics.bounds
        val dpi = ctx.resources.displayMetrics.densityDpi
        instr.runOnMainSync {
            host = WebHost(ctx, bounds.width(), bounds.height(), dpi)
            val assets = WebViewAssetLoader.AssetsPathHandler(instr.context)
            tab = WebTab(ctx, "t1", "task-1", listOf(WebViewAssetLoader.Builder().addPathHandler("/assets/", assets).build()))
            host.attach(tab)
            // Script play() without user gestures; release this limit in the test
            tab.view.settings.mediaPlaybackRequiresUserGesture = false
        }
    }

    @After
    fun tearDown() {
        instr.runOnMainSync {
            tab.destroy()
            host.close()
        }
    }

    private suspend fun js(script: String): String = withContext(Dispatchers.Main) {
        suspendCancellableCoroutine { c -> tab.view.evaluateJavascript(script) { c.resume(it) } }
    }

    /** The number of media being played at the moment: in the main document and the same source iframe, the media has not been paused and has been played. */
    private suspend fun playing(): Int = Json.parseToJsonElement(js(
        "(function(){var n=0;function w(d){var m=d.querySelectorAll('video,audio'),f,i;" +
            "for(i=0;i<m.length;i++)if(!m[i].paused&&m[i].currentTime>0)n++;" +
            "f=d.querySelectorAll('iframe');for(i=0;i<f.length;i++){try{if(f[i].contentDocument)w(f[i].contentDocument)}catch(e){}}}" +
            "w(document);return n})()",
    )).jsonPrimitive.int

    /** The status of the two audios at this moment, used for diagnosis: whether it is paused, error code, readyState, and the number of seconds it has been played. */
    private suspend fun states(): String = js(
        "(function(){var f=document.querySelector('iframe'),b=f&&f.contentDocument?f.contentDocument.getElementById('b'):null;" +
            "function s(x){return x?[x.paused,x.error?x.error.code:0,x.readyState,Math.floor(x.currentTime*10)]:null}" +
            "return JSON.stringify([s(document.getElementById('a')),s(b)])})()",
    )

    @Test
    fun pausesMediaInThePageAndSameOriginFrames() = runBlocking<Unit> {
        assertTrue("load media.html", tab.load("https://appassets.androidplatform.net/assets/web-fixtures/media.html"))
        // Same source, the one in iframe, waits for its document to be loaded
        val frameReady = "(function(){var f=document.querySelector('iframe');return !!(f&&f.contentDocument&&f.contentDocument.getElementById('b'))})()"
        withTimeout(15_000) { while (!js(frameReady).toBoolean()) delay(100) }
        // Mute Play
        js("(function(){var f=document.querySelector('iframe');" +
            "[document.getElementById('a'),f.contentDocument.getElementById('b')].forEach(function(x){x.muted=true;x.loop=true;x.play()});return 0})()")
        val started = withTimeoutOrNull(15_000) { while (playing() < 2) delay(100); true }
        assertTrue("Both audio is not on the air: " + states(), started == true)
        assertEquals("One in the main document and one in the same source, iframe", 2, playing())

        instr.runOnMainSync { tab.pauseMedia() }

        withTimeout(5_000) { while (playing() != 0) delay(100) }
    }
}
