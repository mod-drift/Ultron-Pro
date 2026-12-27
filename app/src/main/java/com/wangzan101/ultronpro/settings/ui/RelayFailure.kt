package com.wangzan101.ultronpro.settings.ui

import com.wangzan101.ultronpro.core.remote.RelayGateway

/** Reasons for pairing failure: gateway rejected pairing code, gateway throttling, or something else (did not connect, gateway returned something else). */
enum class RelayFailure { PairingRejected, PairingRateLimited, Generic }

/**
 * At the "pairing" step, the gateway explicitly states different reasons: 401/403 plus invalid_pairing_code means the pairing code was rejected, access_denied is due to too frequent pairing;
 * If you can't connect, the gateway returns something else incorrectly, or the return content is incorrect, all are considered general failures. If the toggle or unpair operation fails, a general prompt will be used and will not be affected.
 */
internal fun relayFailure(pairing: Boolean, e: Throwable): RelayFailure {
    val failure = e as? RelayGateway.Failure ?: return RelayFailure.Generic
    return when {
        !pairing -> RelayFailure.Generic
        failure.unauthorized -> RelayFailure.PairingRejected
        failure.rateLimited -> RelayFailure.PairingRateLimited
        else -> RelayFailure.Generic
    }
}
