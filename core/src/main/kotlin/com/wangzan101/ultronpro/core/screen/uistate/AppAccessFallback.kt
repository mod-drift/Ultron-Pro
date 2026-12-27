package com.wangzan101.ultronpro.core.screen.uistate

import com.wangzan101.ultronpro.core.device.access.AppAccessDenied

/** Screen readers should do their best to cover the bottom line, and deny permissions should not be downgraded to 'no content.' */
internal fun Exception.rethrowAppAccess() {
    if (this is AppAccessDenied) throw this
}

/** Normal gathering failures can result in downgrading; Permission denial and revocation must return to the caller. */
internal suspend inline fun <T> screenAttempt(body: () -> T): T? = try {
    body()
} catch (e: kotlinx.coroutines.CancellationException) {
    throw e
} catch (e: Exception) {
    e.rethrowAppAccess()
    null
}
