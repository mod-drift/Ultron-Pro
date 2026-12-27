package com.wangzan101.ultronpro.cap.phonedata

import android.app.Notification
import android.content.Context
import com.wangzan101.ultronpro.UltronProApp
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Notifications existing in the notification bar. When notification access permission is connected, it is taken directly from the listening service (regardless of whether active capabilities are enabled); If not connected, the built-in assistant will run the device
 * `dumpsys notification --noredact` Take the original text. None of them were available, so the error was reported. notices_read (the records and summaries accumulated over the past two days of active ability) remain as before.
 */
internal class NotificationData(private val context: Context, private val shell: ShellBroker) {
    suspend fun read(args: JsonObject): JsonObject {
        val q = args.s("query")
        val pkg = args.s("key")
        val limit = args.limit(50)
        val active = runCatching { (context.applicationContext as UltronProApp).proactive.activeNotifications() }.getOrNull()
        if (active != null) {
            val items = active.asSequence()
                .filter { pkg == null || it.packageName == pkg }
                .map { sbn ->
                    val e = sbn.notification.extras
                    Triple(sbn, e.getCharSequence(Notification.EXTRA_TITLE)?.toString(),
                        (e.getCharSequence(Notification.EXTRA_BIG_TEXT) ?: e.getCharSequence(Notification.EXTRA_TEXT))?.toString())
                }
                .filter { (_, t, x) -> q == null || listOfNotNull(t, x).any { it.contains(q, ignoreCase = true) } }
                .sortedByDescending { it.first.postTime }
                .take(limit)
                .map { (sbn, t, x) -> buildJsonObject {
                    put("app", sbn.packageName); put("time", iso(sbn.postTime))
                    t?.let { put("title", it) }; x?.let { put("text", it) }
                    put("ongoing", sbn.isOngoing); put("key", sbn.key)
                } }.toList()
            return okResult { put("source", "listener"); put("count", items.size); put("notifications", JsonArray(items)) }
        }
        val out = shell.run("dumpsys notification --noredact")?.takeIf { it.first == 0 }?.second
            ?: return failResult("notifications_unavailable",
                "ULTRON-PRO has no notification access and the built-in helper is not running. Pull down the notification shade on screen instead.")
        // dumpsys formats vary: you can cut by NotificationRecord, selecting only the package name, title, and a few lines in the body
        val items = out.split("NotificationRecord(").drop(1).mapNotNull { block ->
            val p = Regex("pkg=(\\S+)").find(block)?.groupValues?.get(1) ?: return@mapNotNull null
            val title = Regex("android\\.title=\\S+ \\((.*)\\)").find(block)?.groupValues?.get(1)
            val text = (Regex("android\\.bigText=\\S+ \\((.*)\\)").find(block) ?: Regex("android\\.text=\\S+ \\((.*)\\)").find(block))?.groupValues?.get(1)
            if (pkg != null && p != pkg) return@mapNotNull null
            if (q != null && listOfNotNull(title, text).none { it.contains(q, ignoreCase = true) }) return@mapNotNull null
            buildJsonObject { put("app", p); title?.let { put("title", it) }; text?.let { put("text", it) } }
        }.distinct().take(limit)
        return okResult { put("source", "shell"); put("count", items.size); put("notifications", JsonArray(items)) }
    }
}
