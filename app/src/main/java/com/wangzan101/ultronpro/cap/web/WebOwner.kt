package com.wangzan101.ultronpro.cap.web

import android.content.Context
import com.wangzan101.ultronpro.cap.web.cdp.WebDevtools

/** The page in the process includes the DevTools session entry point, site registration form, total tag limit, and the page left in the background: provided by the app, shared by the settings page and all tasks. */
interface WebOwner {
    val webDevtools: WebDevtools
    val webSites: SiteRegistry
    /** The upper limit of the total number of tags shared by the tag pools of each task. */
    val tabBudget: TabBudget
    /** The page that remains in the background after the task ends (up to one page globally). */
    val pageKeeper: PageKeeper

    companion object {
        fun of(context: Context): WebOwner = context.applicationContext as? WebOwner
            ?: error("the Application (${context.applicationContext.javaClass.name}) must implement WebOwner to give the browser's shared state")
    }
}
