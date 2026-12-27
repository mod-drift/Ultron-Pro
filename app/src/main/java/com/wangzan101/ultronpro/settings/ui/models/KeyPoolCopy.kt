package com.wangzan101.ultronpro.settings.ui.models

import com.wangzan101.ultronpro.R
import com.wangzan101.ultronpro.i18n.tr
import com.wangzan101.ultronpro.i18n.trPlural

/**
 * In the key pool text in the model settings, select several places to describe the key (pure functions, convenient for testing).
 * Static copy written only once is directly used in the interface using stringResource.
 */
object KeyPoolCopy {
    /** 「N keys」; Other expressions with numbers are referenced by it, and each language changes according to its own plural rule. */
    fun keys(count: Int): String = trPlural(R.plurals.model_keys_count, count)

    /** In the service provider's details, the key section is titled: No key, one device, one device, one type. */
    fun sectionTitle(count: Int): String = when (count) {
        0 -> tr(R.string.model_keys_title)
        1 -> tr(R.string.model_keys_pool_one)
        else -> tr(R.string.model_keys_pool_many, keys(count))
    }

    /** Footnotes below the key area: When one key is used, advise adding more; when multiple, indicate the rotation rule; None when not equipped with a key. */
    fun footerNote(count: Int): String? = when {
        count > 1 -> tr(R.string.model_keys_rotate_note)
        count == 1 -> tr(R.string.model_keys_add_more_note)
        else -> null
    }

    /** Feedback on pasting multiple keys in the Add Key popup. */
    fun detectedAdd(count: Int): String = tr(R.string.model_keys_detected_add, keys(count))

    /** Feedback on pasting multiple keys in the key replacement popup. */
    fun detectedChange(count: Int): String = trPlural(R.plurals.model_keys_detected_change, count)

    /** Feedback from pasting multiple keys is pasted at the key input section in the access wizard. */
    fun detectedSetup(count: Int): String = tr(R.string.model_keys_detected_setup, keys(count))

    /** Add a confirmation button for the Key popup: specify the number for multiple rounds, and "Save" for one. */
    fun addConfirm(count: Int, save: String): String =
        if (count > 1) trPlural(R.plurals.model_key_add_count, count) else save

    /** Subtitle of a row in the provider list: When there are multiple keys in the pool, add a key pool description after [line]; if there is at most one, it is [line]. */
    fun providerLine(line: String, count: Int): String =
        if (count > 1) tr(R.string.model_provider_line_pool, line, keys(count)) else line

    /**
     * Subtitles for service provider entry: No service provider link, multiple keys in the pool, only number of service providers.
     * According to the plural rule of the current language, the number of providers is only one, but when there are multiple providers in the pool, it is no longer written as "1 providers."
     */
    fun providersSubtitle(providers: Int, keysInPool: Int): String {
        if (providers == 0) return tr(R.string.model_providers_none)
        val count = trPlural(R.plurals.models_providers_count, providers)
        return if (keysInPool > 1) tr(R.string.model_providers_keys_in_pool, count, keys(keysInPool)) else count
    }
}
