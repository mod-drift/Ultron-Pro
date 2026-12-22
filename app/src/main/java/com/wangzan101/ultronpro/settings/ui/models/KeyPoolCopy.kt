package com.wangzan101.ultronpro.settings.ui.models

import com.wangzan101.ultronpro.R
import com.wangzan101.ultronpro.i18n.tr
import com.wangzan101.ultronpro.i18n.trPlural

/**
 * In the text of the key pool in the model settings, select the number of statements according to the number of Keys (pure function, easy for testing).
 * Static copy written only once uses stringResource directly on the interface.
 */
object KeyPoolCopy {
    /** "N keys" ; other statements with numbers quote it, and the languages vary according to their own plural. */
    fun keys(count: Int): String = trPlural(R.plurals.model_keys_count, count)

    /** The title of the key area in the service provider details: no key, one key, and multiple keys. */
    fun sectionTitle(count: Int): String = when (count) {
        0 -> tr(R.string.model_keys_title)
        1 -> tr(R.string.model_keys_pool_one)
        else -> tr(R.string.model_keys_pool_many, keys(count))
    }

    /** Footnote below the key area: It is recommended to add another key when there is one key, and the rotation rules are explained when there are more than one key; there is no key when there is no key. */
    fun footerNote(count: Int): String? = when {
        count > 1 -> tr(R.string.model_keys_rotate_note)
        count == 1 -> tr(R.string.model_keys_add_more_note)
        else -> null
    }

    /** Add feedback when multiple keys are pasted in the Key pop-up window. */
    fun detectedAdd(count: Int): String = tr(R.string.model_keys_detected_add, keys(count))

    /** Feedback when multiple keys are pasted in the Key replacement pop-up window. */
    fun detectedChange(count: Int): String = trPlural(R.plurals.model_keys_detected_change, count)

    /** Feedback when multiple keys are pasted in the Key field of the access wizard. */
    fun detectedSetup(count: Int): String = tr(R.string.model_keys_detected_setup, keys(count))

    /** Add the confirmation button for the Key bullet window: more time to specify the number of the pair, one time to "saved". */
    fun addConfirm(count: Int, save: String): String =
        if (count > 1) trPlural(R.plurals.model_key_add_count, count) else save

    /** The subtitle of a line in the service provider list: When there are multiple keys in the pool, put the key pool description after [line]. When there is at most one key, it is [line]. */
    fun providerLine(line: String, count: Int): String =
        if (count > 1) tr(R.string.model_provider_line_pool, line, keys(count)) else line

    /**
     * Subtitles of the service provider entrance: no service provider connected, multiple keys in the pool, and only the number of service providers.
     * The number of service providers, according to the plural rule in the current language, is only one but the pool is not written as "1 providers".
     */
    fun providersSubtitle(providers: Int, keysInPool: Int): String {
        if (providers == 0) return tr(R.string.model_providers_none)
        val count = trPlural(R.plurals.models_providers_count, providers)
        return if (keysInPool > 1) tr(R.string.model_providers_keys_in_pool, count, keys(keysInPool)) else count
    }
}
