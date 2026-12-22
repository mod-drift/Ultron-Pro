package com.wangzan101.ultronpro.settings.ui

import com.wangzan101.ultronpro.core.remote.RelayGateway

/** Reason for pairing failure: The gateway rejected the pairing code, the gateway limited the flow, or something else (not connected, the gateway returned another error). */
enum class RelayFailure { PairingRejected, PairingRateLimited, Generic }

/**
 * The reasons for the "twinning" steps are all the more indicative: 401/403 plus invalid_pairing_code is the rejection of the pair, access_denied is the frequent match
 * If the connection cannot be connected, the gateway returns other errors, or the returned content is incorrect, it will be a general failure. When operations such as switching on and off and unpairing fail, the general prompt will be displayed and will not be affected.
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
