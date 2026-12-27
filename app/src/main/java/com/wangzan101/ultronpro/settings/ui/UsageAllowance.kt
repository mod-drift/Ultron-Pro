package com.wangzan101.ultronpro.settings.ui

import com.wangzan101.ultronpro.diag.UltronProLog
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.wangzan101.ultronpro.R
import com.wangzan101.ultronpro.core.model.ModelError
import com.wangzan101.ultronpro.core.model.usage.AllowanceMoney
import com.wangzan101.ultronpro.core.model.usage.AllowanceSource
import com.wangzan101.ultronpro.core.model.usage.ProviderAllowance
import com.wangzan101.ultronpro.core.model.usage.ProviderAllowanceClient
import com.wangzan101.ultronpro.core.model.usage.ResetPeriod
import com.wangzan101.ultronpro.i18n.tr
import com.wangzan101.ultronpro.i18n.uiLocale
import com.wangzan101.ultronpro.settings.Provider
import com.wangzan101.ultronpro.settings.ProviderStore
import com.wangzan101.ultronpro.settings.allowanceKey
import com.wangzan101.ultronpro.settings.matchesAllowanceConnection
import java.text.NumberFormat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private val allowanceClient by lazy { ProviderAllowanceClient(ProviderStore.modelHttp) }

/** The status of a single balance query by a service provider: from loaded to a value (or found as null). */
internal class AllowanceQuery internal constructor(source: AllowanceSource?) {
    var value: ProviderAllowance? by mutableStateOf(null)
    var loading: Boolean by mutableStateOf(source != null)
}

/**
 * Check the service provider's limit on the portfolio: only run when opening the interface, the Key version ([revision]) has become invalid and restarted; When the list and keys may have been updated and the interface hasn't been reorganized yet, the result is [ProviderStore.matchesAllowanceConnection]
 * Only after verification did it land. No query source ([source] is null) will not run, loading will remain false.
 */
@Composable
internal fun rememberAllowanceQuery(
    provider: Provider, source: AllowanceSource?, store: ProviderStore, revision: Long,
): AllowanceQuery {
    val query = remember(provider.baseUrl, source, revision) { AllowanceQuery(source) }
    if (source != null) {
        LaunchedEffect(provider.baseUrl, source, revision) {
            val result = try {
                withContext(Dispatchers.IO) {
                    store.allowanceKey(provider, revision)?.takeIf { it.isNotBlank() }?.let { allowanceClient.query(source, it) }
                }
            } catch (error: ModelError) {
                UltronProLog.w("UltronProAllowance", "Service provider quota query failed (${source.name},[${error.javaClass.simpleName})")
                null
            } catch (_: IllegalArgumentException) {
                UltronProLog.w("UltronProAllowance", "Service provider quota request is invalid (${source.name})")
                null
            }
            // The list and key versions may have been updated, but the interface hasn't been reorganized yet.
            if (store.matchesAllowanceConnection(provider, revision)) {
                query.value = result
                query.loading = false
            }
        }
    }
    return query
}

internal fun allowanceText(value: ProviderAllowance): String = when (value) {
    is ProviderAllowance.Balance -> tr(R.string.usage_allowance_balance, value.amounts.joinToString(" · ", transform = ::formatAmount))
    is ProviderAllowance.KeyLimit -> {
        val remaining = value.remaining
        if (remaining == null) tr(R.string.usage_allowance_no_key_limit) else {
            val reset = when (value.reset) {
                ResetPeriod.Daily -> tr(R.string.usage_allowance_reset_daily)
                ResetPeriod.Weekly -> tr(R.string.usage_allowance_reset_weekly)
                ResetPeriod.Monthly -> tr(R.string.usage_allowance_reset_monthly)
                null -> null
            }
            listOfNotNull(tr(R.string.usage_allowance_key_limit, formatAmount(remaining)), reset).joinToString(" · ")
        }
    }
}

private fun formatAmount(money: AllowanceMoney): String {
    val number = NumberFormat.getNumberInstance(uiLocale()).apply {
        maximumFractionDigits = money.amount.stripTrailingZeros().scale().coerceIn(2, 12)
        minimumFractionDigits = 2
    }
    return "${number.format(money.amount)} ${money.currency}"
}
