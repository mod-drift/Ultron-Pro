package com.wangzan101.ultronpro.core.screen.uistate

import com.wangzan101.ultronpro.core.device.access.AppAccessDenied

/** The screen is read with all due diligence and cannot be used to minimize the right to refuse to be downgraded to nothing. */
internal fun Exception.rethrowAppAccess() {
    if (this is AppAccessDenied) throw this
}

/** Ordinary collection failure can be downgraded; permission denial and cancellation must be returned to the caller. */
internal suspend inline fun <T> screenAttempt(body: () -> T): T? = try {
    body()
} catch (e: kotlinx.coroutines.CancellationException) {
    throw e
} catch (e: Exception) {
    e.rethrowAppAccess()
    null
}
