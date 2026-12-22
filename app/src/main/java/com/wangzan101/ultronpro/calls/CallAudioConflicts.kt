package com.wangzan101.ultronpro.calls

import android.content.Context
import androidx.annotation.StringRes
import com.wangzan101.ultronpro.R
import com.wangzan101.ultronpro.core.device.VendorFamily
import com.wangzan101.ultronpro.device.DeviceProfiles

/**
 * Functions such as call recording and AI call assistant that come with the phone will first occupy the call audio (Android generally only allows one party to record a call at the same time),
 * ULTRON-PRO only communicates in one direction: the other party cannot be heard, or the other party cannot hear ULTRON-PRO. ULTRON-PRO cannot read the call audio when someone else is occupying it.
 * Therefore, users are prompted to turn it off on the settings page, suspected one-way call records and phone status; directly name those settings when they recognize the brand.
 */
internal object CallAudioConflicts {
    /**
     * Those settings that need to be turned off on this family of mobile phones (followed by the general prompt); those that cannot be recognized or have no special explanation are null, and only general prompts are given.
     * Add brand: add a line for that family, and add copy to the strings of each language.
     */
    @StringRes
    fun vendorHint(family: VendorFamily): Int? = when (family) {
        VendorFamily.Xiaomi -> R.string.calls_audio_conflict_hint_xiaomi
        else -> null
    }

    /** The call seems to be in one direction: the radio was cut off, ULTRON-PRO spoke but not once, or the voice of ULTRON-PRO was not taken away. */
    fun oneWay(record: CallRecord): Boolean {
        if (record.audioFailed) return true
        val r = record.audioReport ?: return false
        return (r.receivedAudioBytes > 0L && r.speechStarts == 0L) || (r.pipeWrittenBytes > 0L && r.deviceAcceptedBytes == 0L)
    }

    fun hint(context: Context, family: VendorFamily = DeviceProfiles.family): String {
        val generic = context.getString(R.string.calls_audio_conflict_hint)
        return vendorHint(family)?.let { generic + "\n" + context.getString(it) } ?: generic
    }
}
