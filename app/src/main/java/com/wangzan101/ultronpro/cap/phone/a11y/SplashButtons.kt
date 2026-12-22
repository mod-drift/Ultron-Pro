package com.wangzan101.ultronpro.cap.phone.a11y

import android.content.Context
import com.wangzan101.ultronpro.core.screen.uistate.SplashMemory
import java.util.concurrent.ConcurrentHashMap

/**
 * All the Apps on this phone that are on the "jumping" button are in a small SharedPreferences in this machine
 * Key is the name of the package, and the value is a line-separated id. ULTRON-PRO screen shares one with the user's own screen; read and left in the memory without touching disks when opening App.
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
        /** Maximum number of records for each App: the same App uses several advertising SDKs in rotation, and the button ids are different; if you remember too many, you will need to check several times in each round. */
        const val MAX_IDS = 3

        @Volatile private var instance: SplashButtons? = null
        fun of(context: Context): SplashButtons =
            instance ?: synchronized(this) { instance ?: SplashButtons(context.applicationContext).also { instance = it } }
    }
}
