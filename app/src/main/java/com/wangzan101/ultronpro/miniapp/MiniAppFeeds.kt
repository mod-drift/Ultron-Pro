package com.wangzan101.ultronpro.miniapp

import android.content.Context
import com.wangzan101.ultronpro.core.miniapp.FeedState
import com.wangzan101.ultronpro.core.miniapp.Feeds
import com.wangzan101.ultronpro.core.miniapp.MiniAppStore
import com.wangzan101.ultronpro.core.trigger.TriggerDefinition
import com.wangzan101.ultronpro.task.TriggerRuntime
import java.time.ZoneId
import java.util.UUID

/**
 * Switch the data source of the small application (Design Draft §9.1). The opening of timing and web page conditions = arrange a common plan ([Feeds.trigger]), and the plan number is recorded in [FeedState];
 * Cancel the corresponding plan when closing or deleting the mini application. The notification class only changes [FeedState] and distributes it on the notification side ([NoticeFeedDispatcher]). Nothing is arranged here;
 * Align notification listening via [NoticeFeedListener.sync] after each switch (enable the component when there is an open notification class, please bind it to the system).
 * A switch consists of several steps (arrangement of plans, change of registration, removal of old plans), and the entire object is serial.
 */
object MiniAppFeeds {
    /** Turn on the data source [feedId] of [appId]; [apps] is the application package name bound to the notification class (other types will be saved and not used). */
    @Synchronized fun enable(context: Context, appId: String, feedId: String, apps: List<String>): Result<Unit> =
        try { switch(context).enable(appId, feedId, apps) } finally { NoticeFeedListener.sync(context) }

    /** Close a data source: cancel its plan, the bound application will remain, and will still be there next time it is opened. */
    @Synchronized fun disable(context: Context, appId: String, feedId: String) =
        try { switch(context).disable(appId, feedId) } finally { NoticeFeedListener.sync(context) }

    /** When deleting the mini application (Task 23): Remove all its plans, including those that can no longer be found in the registration. */
    @Synchronized fun removeAll(context: Context, appId: String) =
        try { switch(context).removeAll(appId) } finally { NoticeFeedListener.sync(context) }

    /**
     * After the current version is changed (new version saved, design draft §11.3; rollback successful, §11.4; all passed the save callback of [MiniApps]):
     * Open data sources are rearranged according to the current version, and those that do not have the current version are closed; return the ID of the data source that cannot be reopened.
     */
    @Synchronized fun resync(context: Context, appId: String): List<String> =
        try { switch(context).resync(appId) } finally { NoticeFeedListener.sync(context) }

    private fun switch(context: Context): FeedSwitch {
        val app = context.applicationContext
        val mini = MiniApps.get(app)
        return FeedSwitch(
            mini.store,
            conversationFor = mini::conversationFor,
            schedule = { TriggerRuntime.schedule(app, it) },
            unschedule = { TriggerRuntime.remove(app, it) },
            planned = { TriggerRuntime.list(app) },
            zone = ZoneId.systemDefault(),
            newId = { "feed-" + UUID.randomUUID() },
        )
    }
}

/**
 * The rules of [MiniAppFeeds] do not touch Android: scheduling, canceling plans, making plans, and finding binding dialogs are all given by the caller.
 * [conversationFor] gives the conversation bound to the small application (if not, create a new one and bind it), and the Run of the data source is written there.
 */
internal class FeedSwitch(
    private val store: MiniAppStore,
    private val conversationFor: (String) -> String?,
    private val schedule: (TriggerDefinition) -> Unit,
    private val unschedule: (String) -> Unit,
    private val planned: () -> List<TriggerDefinition>,
    private val zone: ZoneId,
    private val newId: () -> String,
) {
    fun enable(appId: String, feedId: String, apps: List<String>): Result<Unit> = runCatching {
        val entry = store.entry(appId) ?: throw NoSuchElementException("no mini app $appId")
        val feed = store.manifest(appId).feeds.firstOrNull { it.id == feedId }
            ?: throw IllegalArgumentException("mini app $appId has no feed $feedId")
        val old = entry.feeds[feedId] ?: FeedState()
        if (feed.on.notification != null) {
            store.update(appId) { e -> e.copy(feeds = e.feeds + (feedId to old.copy(enabled = true, apps = apps))) }
            return@runCatching
        }
        val thread = conversationFor(appId) ?: throw NoSuchElementException("no mini app $appId")
        val plan = Feeds.trigger(appId, feed, thread, newId(), store.clock(), zone)
        // New first queued and re-registrations: up to one more plan when the midway failed (by deleting small applications) miniappId I'm not gonna register, but I'm not on the line.
        schedule(plan)
        try {
            store.update(appId) { e -> e.copy(feeds = e.feeds + (feedId to old.copy(enabled = true, apps = apps, triggerId = plan.id))) }
        } catch (e: Exception) {
            runCatching { unschedule(plan.id) }
            throw e
        }
        // Open again (changed time, changed version): the old one is dropped
        old.triggerId?.takeIf { it != plan.id }?.let(unschedule)
    }

    fun disable(appId: String, feedId: String) {
        val state = store.entry(appId)?.feeds?.get(feedId)
        val ids = setOfNotNull(state?.triggerId) +
            planned().filter { it.miniappId == appId && it.miniappFeed == feedId }.map { it.id }
        ids.forEach(unschedule)
        if (state != null) updateIfPresent(appId) { e ->
            e.copy(feeds = e.feeds + (feedId to (e.feeds[feedId] ?: state).copy(enabled = false, triggerId = null)))
        }
    }

    fun removeAll(appId: String) {
        val entry = store.entry(appId)
        val ids = entry?.feeds?.values?.mapNotNull { it.triggerId }.orEmpty().toSet() +
            planned().filter { it.miniappId == appId }.map { it.id }
        ids.forEach(unschedule)
        if (entry != null) updateIfPresent(appId) { e ->
            e.copy(feeds = e.feeds.mapValues { (_, s) -> s.copy(enabled = false, triggerId = null) })
        }
    }

    /**
     * Current and planned alignment (after the new version is saved, the design § 11.3; back off, § 11.4 "Returns the data source to the version"): The plan contains the target and time of the death of the version, and the change of version is to be re-ordered.
     * If it is open, close it first and then open it according to the current list (the old plan will not be retained if the type changes); if it is not in the current list, it will only be closed, and the bound applications will be retained. Return the id that failed to be reopened.
     */
    fun resync(appId: String): List<String> {
        val entry = store.entry(appId) ?: return emptyList()
        val declared = store.manifest(appId).feeds.map { it.id }.toSet()
        return entry.feeds.filterValues { it.enabled }.mapNotNull { (feedId, state) ->
            disable(appId, feedId)
            if (feedId !in declared) return@mapNotNull null
            feedId.takeIf { enable(appId, feedId, state.apps).isFailure }
        }
    }

    /** Forget it if the mini application is deleted during this period: the plan has been withdrawn. */
    private fun updateIfPresent(appId: String, f: (com.wangzan101.ultronpro.core.miniapp.MiniAppEntry) -> com.wangzan101.ultronpro.core.miniapp.MiniAppEntry) {
        try {
            store.update(appId, f)
        } catch (_: NoSuchElementException) {
        }
    }
}
