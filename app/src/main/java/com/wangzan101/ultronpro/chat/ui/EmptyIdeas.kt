package com.wangzan101.ultronpro.chat.ui

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.MediaStore
import android.provider.Settings
import androidx.compose.ui.graphics.vector.ImageVector
import com.wangzan101.ultronpro.R
import com.wangzan101.ultronpro.i18n.tr
import com.wangzan101.ultronpro.i18n.uiLocale
import com.wangzan101.ultronpro.settings.RecommendedTask
import com.wangzan101.ultronpro.ui.theme.UltronProIcons
import kotlin.random.Random

/**
 * An example in an empty dialogue: Click to fill in the prompt word [task] into the input box, and write the title of [task] on the capsule; [icon] is a small gray line icon.
 * [scene] is used to stagger the same type; [promoId] is not empty and is promotion. After clicking, it will no longer be ranked first.
 */
internal data class Idea(val task: RecommendedTask, val icon: ImageVector, val scene: String? = null, val promoId: String? = null)

/** Empty conversations can contain at most a few examples. */
internal const val EMPTY_IDEAS = 3

/** Example of the fillup when the case library is not available: Text + What system action does it use to find App, any Android cell phone? No use of App is found. */
private class Seed(val id: String, val text: Int, val intent: () -> Intent, val icon: ImageVector)

private val seeds = listOf(
    Seed("maps", R.string.chat_idea_maps, { Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=coffee")) }, UltronProIcons.Car),
    Seed("camera", R.string.chat_idea_camera, { Intent(MediaStore.ACTION_IMAGE_CAPTURE) }, UltronProIcons.Camera),
    Seed("sms", R.string.chat_idea_sms, { Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:")) }, UltronProIcons.Message),
    Seed("news", R.string.chat_idea_news, { Intent(Intent.ACTION_VIEW, Uri.parse("https://example.com")) }, UltronProIcons.Search),
    Seed("dark", R.string.chat_idea_dark, { Intent(Settings.ACTION_SETTINGS) }, UltronProIcons.Moon),
    Seed("music", R.string.chat_idea_music, { Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_MUSIC) }, UltronProIcons.Video),
    Seed("email", R.string.chat_idea_email, { Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_EMAIL) }, UltronProIcons.Message),
    Seed("screenshot", R.string.chat_idea_screenshot, { Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_GALLERY) }, UltronProIcons.Photo),
    Seed("meeting", R.string.chat_idea_meeting, { Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_CALENDAR) }, UltronProIcons.Calendar),
)

/** The promotions clicked by the user are recorded here and will no longer be ranked at the top in the future. */
internal object PromoSeen {
    private const val PREFS = "chat_empty_state"
    private const val KEY = "promos_done"
    fun all(context: Context): Set<String> = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getStringSet(KEY, emptySet()).orEmpty()
    fun mark(context: Context, id: String) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        prefs.edit().putStringSet(KEY, prefs.getStringSet(KEY, emptySet()).orEmpty() + id).apply()
    }
}

/**
 * Example of arranging empty dialogues: Promotions that have not been clicked are first; the remaining positions are randomly selected from the case library, and each scene is as different as possible;
 * If the case library is not enough (those apps are not installed on the phone), use examples of system actions to supplement it.
 */
internal fun pickIdeas(promos: List<Idea>, library: List<Idea>, random: Random, filler: () -> List<Idea>): List<Idea> {
    val out = promos.take(EMPTY_IDEAS).toMutableList()
    val pool = library.shuffled(random).toMutableList()
    while (out.size < EMPTY_IDEAS && pool.isNotEmpty()) {
        val used = out.mapNotNullTo(HashSet()) { it.scene }
        val next = pool.firstOrNull { it.scene !in used } ?: pool.first()
        out += next
        pool -= next
    }
    if (out.size < EMPTY_IDEAS) out += filler().shuffled(random).take(EMPTY_IDEAS - out.size)
    return out
}

/** Read PackageManager and call it on the background thread. */
internal fun loadEmptyIdeas(context: Context, random: Random): List<Idea> {
    val pm = context.packageManager
    fun installed(pkg: String) = runCatching { pm.getApplicationInfo(pkg, 0); true }.getOrDefault(false)
    fun handler(intent: Intent): String? = runCatching {
        pm.queryIntentActivities(intent, PackageManager.MATCH_DEFAULT_ONLY)
            .map { it.activityInfo.packageName }.firstOrNull { it != "android" && !isOwn(context, it) }
    }.getOrNull()

    // Promotion: Focus on the Chinese interface with a little red book and a short-term chat with a little bit of a little bit of a little bit of a little bit of a little bit of a little bit of a little bit of a little bit of a little bit of a little bit of a little bit of a little bit of a little bit of a little bit of a little bit of a little bit of a little bit of a little bit of a little bit of a little bit of a little bit of a little bit of a little bit of a little bit of a little bit of a little bit of a little bit of a little bit of a little bit of a little bit of a little bit of a little bit of a little bit of a little bit of a little bit of a little bit of a little bit of a little bit of a little bit of a little bit of a little bit of a bit of a little bit of a bit of a little bit of a bit of a bit of a little bit of a bit of a bit of a bit of a little bit of a bit of a bit of a little bit of a little bit of a bit of a little bit of a little bit of a bit of a little bit of a little bit of
    val zh = uiLocale().language == "zh"
    val seen = PromoSeen.all(context)
    val promos = ChatCopy.promos.mapIndexedNotNull { i, p ->
        val needs = when (p.kind) {
            ChatCopy.ExampleKind.Follow -> "com.xingin.xhs".takeIf { zh }
            ChatCopy.ExampleKind.GroupChat -> "com.tencent.mm"
            else -> null
        }
        if (p.kind.name in seen || (needs != null && !installed(needs))) return@mapIndexedNotNull null
        Idea(RecommendedTask("promo-$i", p.title, p.prompt), promoIcon(p.kind), promoId = p.kind.name)
    }
    val library = IdeaLibrary.load(context, uiLocale()).mapIndexedNotNull { i, e ->
        if (e.packages.none(::installed)) return@mapIndexedNotNull null
        Idea(RecommendedTask("idea-lib-$i", e.text, e.text), sceneIcon(e.scene), e.scene)
    }
    return pickIdeas(promos, library, random) {
        seeds.mapNotNull { seed ->
            handler(seed.intent()) ?: return@mapNotNull null
            val text = tr(seed.text)
            Idea(RecommendedTask("idea-${seed.id}", text, text), seed.icon)
        }
    }
}

/** ULTRON-PRO itself (as well as the development version and beta version) is not included in the sample App. */
private fun isOwn(context: Context, pkg: String) = pkg == context.packageName || pkg.startsWith("com.wangzan101.ultronpro")

private fun promoIcon(kind: ChatCopy.ExampleKind): ImageVector = when (kind) {
    ChatCopy.ExampleKind.Web -> UltronProIcons.Star
    ChatCopy.ExampleKind.Follow -> UltronProIcons.Person
    ChatCopy.ExampleKind.GroupChat -> UltronProIcons.Message
    ChatCopy.ExampleKind.Share -> UltronProIcons.Share
    ChatCopy.ExampleKind.Alarm -> UltronProIcons.Alarm
    ChatCopy.ExampleKind.Schedule -> UltronProIcons.Calendar
}

/** Scenario → icon of the case library. */
internal fun sceneIcon(scene: String): ImageVector = when (scene) {
    "food" -> UltronProIcons.Cup
    "shop" -> UltronProIcons.Bag
    "go" -> UltronProIcons.Car
    "fun" -> UltronProIcons.Video
    "social" -> UltronProIcons.Message
    "news" -> UltronProIcons.Search
    else -> UltronProIcons.Spark
}
