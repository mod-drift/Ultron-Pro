package com.wangzan101.ultronpro.cap.phone.a11y

import android.content.Context
import com.wangzan101.ultronpro.core.screen.uistate.SplashMemory
import java.util.concurrent.ConcurrentHashMap

/**
 * The IDs of the "Skip" button for app startups remembered on this phone (see [SplashMemory]) are stored in a small SharedPreferences on the device,
 * The key is the package name, and the value is the line wrap-separated ID. The ULTRON-PRO screen shares a portion with the user's own screen; Read-through data stays in memory, and when opening apps, it doesn't touch the disk.
 */
internal class SplashButtons private constructor(context: Context) : SplashMemory {
    private val prefs = context.getSharedPreferences("splash_buttons", Context.MODE_PRIVATE)
    private val cache = ConcurrentHashMap<String, List<String>>()

    override fun ids(pkg: String): List<String> = cache.getOrPut(pkg) {
        prefs.getString(pkg, null)?.split('\n')?.filter(String::isNotBlank).orEmpty()
    }

    override fun remember(pkg: String, id: String) {
        val now = (listOf(id) + ids(pkg)).distinct().take(MAX_IDS)
        if (now == ids(pkg)) return
        cache[pkg] = now
        prefs.edit().putString(pkg, now.joinToString("\n")).apply()
    }

    companion object {
        /** Each app can record at most: the same app uses several advertising SDKs in rotation, with different button IDs; If you remember too much, you have to check several times each round. */
        const val MAX_IDS = 3

        @Volatile private var instance: SplashButtons? = null
        fun of(context: Context): SplashButtons =
            instance ?: synchronized(this) { instance ?: SplashButtons(context.applicationContext).also { instance = it } }
    }
}
