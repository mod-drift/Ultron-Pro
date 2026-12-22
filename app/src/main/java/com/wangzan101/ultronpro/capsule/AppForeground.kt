package com.wangzan101.ultronpro.capsule

import android.app.Activity
import android.app.Application
import android.os.Bundle
import com.wangzan101.ultronpro.cap.phone.shell.ScreenOffFocusActivity
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Does ULTRON-PRO have its own interface (a dialogue page, web-page take-over page, etc.) see at this point: onStart, Activity, which is already in the onStop.
 * During screen transfer and other reconstructions, the old one is stopped first and the new one is started again. The process does not count as leaving the front desk. It is registered by the App when it starts and is only called back on the main thread.
 */
class AppForeground : Application.ActivityLifecycleCallbacks {
    private var started = 0
    /** The number of instances stopped due to rebuilding and new instances have not yet been started. */
    private var recreating = 0
    private val _visible = MutableStateFlow(false)
    val visible: StateFlow<Boolean> = _visible.asStateFlow()

    override fun onActivityStarted(activity: Activity) {
        if (activity is ScreenOffFocusActivity) return
        if (recreating > 0) recreating-- else started++
        _visible.value = started > 0
    }

    override fun onActivityStopped(activity: Activity) {
        if (activity is ScreenOffFocusActivity) return
        if (activity.isChangingConfigurations) recreating++ else started = (started - 1).coerceAtLeast(0)
        _visible.value = started > 0
    }

    override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
    override fun onActivityResumed(activity: Activity) = Unit
    override fun onActivityPaused(activity: Activity) = Unit
    override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
    override fun onActivityDestroyed(activity: Activity) = Unit
}
