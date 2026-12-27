package com.wangzan101.ultronpro.cap.phone

import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.AlarmClock
import android.provider.MediaStore
import com.wangzan101.ultronpro.core.learn.knowledge.AppKind
import com.wangzan101.ultronpro.core.learn.knowledge.AppKindLookup
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Ask the system which app is responsible for a certain type of app on this phone: standard app categories and those that can handle these actions.
 * No manufacturer's bag name is written; the phone calls the shots for itself. The packages you can see are determined by the `<queries>` listed in the list of apps that can be launched.
 */
class SystemAppKinds(private val context: Context) : AppKindLookup {
    override suspend fun holders(kind: AppKind): List<String> = withContext(Dispatchers.IO) {
        val pm = context.packageManager
        fun main(category: String) = Intent(Intent.ACTION_MAIN).addCategory(category)
        val intents = when (kind) {
            AppKind.CALCULATOR -> listOf(main(Intent.CATEGORY_APP_CALCULATOR))
            AppKind.CALENDAR -> listOf(main(Intent.CATEGORY_APP_CALENDAR))
            AppKind.CAMERA -> listOf(Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA))
            AppKind.CLOCK -> listOf(Intent(AlarmClock.ACTION_SHOW_ALARMS))
            AppKind.GALLERY -> listOf(main(Intent.CATEGORY_APP_GALLERY))
            AppKind.CONTACTS -> listOf(main(Intent.CATEGORY_APP_CONTACTS))
            AppKind.DIALER -> listOf(Intent(Intent.ACTION_DIAL))
            AppKind.MESSAGES -> listOf(main(Intent.CATEGORY_APP_MESSAGING))
            AppKind.EMAIL -> listOf(main(Intent.CATEGORY_APP_EMAIL))
            AppKind.BROWSER -> listOf(main(Intent.CATEGORY_APP_BROWSER))
            AppKind.MAPS -> listOf(main(Intent.CATEGORY_APP_MAPS))
            AppKind.MUSIC -> listOf(main(Intent.CATEGORY_APP_MUSIC))
            AppKind.FILES -> if (Build.VERSION.SDK_INT >= 29) listOf(main(Intent.CATEGORY_APP_FILES)) else emptyList()
            AppKind.WEATHER -> if (Build.VERSION.SDK_INT >= 31) listOf(main(Intent.CATEGORY_APP_WEATHER)) else emptyList()
            AppKind.RECORDER -> listOf(Intent(MediaStore.Audio.Media.RECORD_SOUND_ACTION))
            // Notes only have roles (ROLE_NOTES), and regular apps can't check if someone else is the owner: hand them over to the display name layer
            AppKind.NOTES -> emptyList()
        }
        val byIntent = intents.flatMap { i -> runCatching { pm.queryIntentActivities(i, 0).map { it.activityInfo.packageName } }.getOrDefault(emptyList()) }
        byIntent.distinct()
    }
}
