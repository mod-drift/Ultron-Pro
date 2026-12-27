package com.wangzan101.ultronpro.voicecall

import android.content.Context
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** The sound-producing device for voice calls. Speaker; Earpiece/Wired/Bluetooth are all "private listening devices" (the sound is not played externally). */
enum class RouteDevice { Speaker, Earpiece, Wired, Bluetooth }

/**
 * Hands-free routing decisions, pure functions, fully testable.
 *
 * Strategy, three states [speakerRequested]:
 * - `true` (User needs to be hands-free): Use the speaker when present, and return to private mode when not present.
 * - `false` (User turns off hands-free): Optimal privacy - wired > Bluetooth > earpiece, only leave speaker (tablet form) if no private device is available.
 * - `null` (not yet expressed, automatic): Wired > Bluetooth > Speaker - the plugged-in headset is almost always the one that the user has just connected and takes over directly;
 * No one is listening to the assistant, so it automatically skips the earpiece.
 * The decision itself has nothing to do with the SDK: [sdkInt] is only shunted at the landing layer (API 31+ setCommunicationDevice, following speakerphone switch),
 * Parameters are retained in the signature so that the call site does not have to write a separate branch.
 */
fun chooseRoute(available: List<RouteDevice>, sdkInt: Int, speakerRequested: Boolean?): RouteDevice {
    val set = available.toSet()
    if (speakerRequested == true && RouteDevice.Speaker in set) return RouteDevice.Speaker
    when {
        RouteDevice.Wired in set -> return RouteDevice.Wired
        RouteDevice.Bluetooth in set -> return RouteDevice.Bluetooth
    }
    return when {
        speakerRequested == false && RouteDevice.Earpiece in set -> RouteDevice.Earpiece
        RouteDevice.Speaker in set -> RouteDevice.Speaker
        RouteDevice.Earpiece in set -> RouteDevice.Earpiece
        else -> RouteDevice.Speaker
    }
}

/**
 * Call hands-free routing: Put [chooseRoute] decisions down to system audio.
 *
 * - API 31+: Only select targets from system communication devices ([AudioManager.availableCommunicationDevices]), setCommunicationDevice selects accurately;
 * USB accessories in the media output are not legal communication devices and will be rejected by the system if selected. Hang up clearCommunicationDevice to restore default.
 * - API 29–30: speakerphone switch (the selection of private device is automatically completed by the system according to the connection status); hang up and restore the switch state before the call.
 * - The selected state always reads the actual communication device of the system ([route] only reflects the system reading and does not record its own intention).
 * - AudioDeviceCallback hot-swappable: re-determined and applied when devices are added or removed; API 31+ also has communication device change monitoring and synchronization system reselection.
 * Monitoring has session generation, and callbacks left over from old sessions after reopening are ignored.
 *
 * Assembly sequence: First let the call audio implementation enter MODE_IN_COMMUNICATION([VoiceCallAudio.requestCallAudio]), then [begin];
 * After hanging up, [end] first restore the route, and then abandonCallAudio to exit the mode. This class doesn't touch audio mode and focus (that's the domain of VoiceCallAudio).
 */
// isSpeakerphoneOn/isWiredHeadsetOn/isBluetoothScoOn has been deprecated, but they are the only implementation path for API 29–30, 31+ do not go here
@Suppress("DEPRECATION")
class VoiceCallAudioRoute(context: Context) {
    private val appContext = context.applicationContext
    private val manager = appContext.getSystemService(AudioManager::class.java)

    private val _route = MutableStateFlow(RouteDevice.Speaker)
    /** The currently effective sound device reads the actual status of the system, which is not "the status we want". */
    val route: StateFlow<RouteDevice> = _route

    private val lock = Any()
    private var active = false
    private var speakerRequested: Boolean? = null // No statement: Automatic - the plugged-in headset takes over, otherwise it is played (see chooseRoute)
    private var legacySpeakerBefore = false

    /** API 31+: Whether explicit communication device coverage has been successfully set for this call; if the rejection fails, the old coverage will be cleared accordingly. */
    private var explicitOverride = false

    /** Each begin activation is incremented; callbacks left over from the old session after reopening are ignored based on the old generation. */
    private var sessionGen = 0L

    /** Whether the hot-swap callback is successfully registered; if it fails, end will not pick up an unmounted listener. */
    private var hotPlugRegistered = false

    /** API 31+ communication device change monitoring; the handle is recorded only after successful registration. */
    private var commListener: AudioManager.OnCommunicationDeviceChangedListener? = null

    private val hotPlug = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>) = refresh()
        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>) = refresh()
    }

    /** Call start: Take over routing and register hot plug and communication device change monitoring. Repeatable call (idempotent); [speaker] is only given by the hands-free switch on the interface. */
    fun begin(speaker: Boolean? = null) {
        synchronized(lock) {
            if (!active) {
                active = true
                val gen = ++sessionGen
                explicitOverride = false
                legacySpeakerBefore = manager.isSpeakerphoneOn
                // The system monitoring registration may throw an exception, so do not break through the status collector of the main thread; registration failure only means that there is no callback, and the routing is implemented as usual
                hotPlugRegistered = runCatching {
                    manager.registerAudioDeviceCallback(hotPlug, null)
                }.isSuccess
                if (Build.VERSION.SDK_INT >= 31) {
                    // When the system changes the selection of communication equipment, it only reads back the release and does not make new decisions to avoid fighting with the user/system's choice; the callbacks of the old generation are directly ignored.
                    val listener = AudioManager.OnCommunicationDeviceChangedListener { device ->
                        synchronized(lock) {
                            if (!active || gen != sessionGen) return@synchronized
                            routeOf(device)?.let { _route.value = it }
                        }
                    }
                    commListener = runCatching {
                        manager.addOnCommunicationDeviceChangedListener(appContext.mainExecutor, listener)
                        listener
                    }.getOrNull()
                }
            }
            speakerRequested = speaker
        }
        refresh()
    }

    /** Hands-free switch: Request to go out or return to private device. */
    fun setSpeakerRequested(requested: Boolean) {
        synchronized(lock) { speakerRequested = requested }
        refresh()
    }

    /** Hang up: Restore the route before the call and remove the monitoring. Can be called repeatedly (idempotent); each step is done independently, and if one step fails, the rest of the cleanup will not be skipped. */
    fun end() {
        synchronized(lock) {
            if (!active) return
            // After setting false:end first, the late hot-plug/communication device callback will return immediately and the device will never be selected again.
            active = false
            sessionGen++
            explicitOverride = false
            if (hotPlugRegistered) {
                runCatching { manager.unregisterAudioDeviceCallback(hotPlug) }
                hotPlugRegistered = false
            }
            commListener?.let { listener ->
                if (Build.VERSION.SDK_INT >= 31) {
                    runCatching { manager.removeOnCommunicationDeviceChangedListener(listener) }
                }
                commListener = null
            }
            runCatching {
                if (Build.VERSION.SDK_INT >= 31) {
                    manager.clearCommunicationDevice()
                } else {
                    manager.isSpeakerphoneOn = legacySpeakerBefore
                }
            }
        }
    }

    /** After hot plugging or external routing change: Re-decision, application, and flash the actual selected state of the system into [route]. */
    private fun refresh() {
        val decision = synchronized(lock) {
            if (!active) return
            val available = availableDevices()
            available to chooseRoute(available, Build.VERSION.SDK_INT, speakerRequested)
        }
        applyLocked(desired = decision.second, available = decision.first)
    }

    private fun applyLocked(desired: RouteDevice, available: List<RouteDevice>) {
        if (Build.VERSION.SDK_INT >= 31) {
            if (routeOf(manager.communicationDevice) != desired) {
                // Only find targets from system communication devices: USB accessories in the media output are not legal communication devices and will be rejected if they are handed over to setCommunicationDevice.
                val target = manager.availableCommunicationDevices.firstOrNull { routeOf(it) == desired }
                // The device may be unplugged between enumeration and setting, or the system may reject the selection: even if an IllegalArgumentException is thrown, it will not crash.
                val selected = target != null && runCatching { manager.setCommunicationDevice(target) }.getOrDefault(false)
                synchronized(lock) {
                    if (selected) {
                        explicitOverride = true
                    } else if (explicitOverride) {
                        // I have set explicit override before, but refused this time: clear the old overlay and leave it to the system default, don't leave it on the wrong device
                        if (runCatching { manager.clearCommunicationDevice() }.isSuccess) explicitOverride = false
                    }
                }
            }
        } else {
            val wantSpeaker = desired == RouteDevice.Speaker
            if (manager.isSpeakerphoneOn != wantSpeaker) {
                runCatching { manager.isSpeakerphoneOn = wantSpeaker }
            }
        }
        synchronized(lock) {
            if (active) _route.value = readSystemRoute(available)
        }
    }

    /** The current actual communication device of the system; when the communication device cannot be read, the last value is retained, and the available set is not used to guess the receiver/speaker. */
    private fun readSystemRoute(available: List<RouteDevice>): RouteDevice {
        if (Build.VERSION.SDK_INT >= 31) {
            return routeOf(manager.communicationDevice) ?: _route.value
        }
        return when {
            manager.isSpeakerphoneOn -> RouteDevice.Speaker
            manager.isWiredHeadsetOn -> RouteDevice.Wired
            manager.isBluetoothScoOn -> RouteDevice.Bluetooth
            RouteDevice.Earpiece in available -> RouteDevice.Earpiece
            else -> RouteDevice.Speaker
        }
    }

    /** Devices that can participate in decision-making: API 31+ only recognizes system communication devices; API 29–30 uses all media output (behavior unchanged). */
    private fun availableDevices(): List<RouteDevice> =
        if (Build.VERSION.SDK_INT >= 31) {
            manager.availableCommunicationDevices.mapNotNull { routeOf(it) }.distinct()
        } else {
            manager.getDevices(AudioManager.GET_DEVICES_OUTPUTS).mapNotNull { routeOf(it) }.distinct()
        }

    private companion object {
        fun routeOf(device: AudioDeviceInfo?): RouteDevice? = when (device?.type) {
            AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> RouteDevice.Speaker
            AudioDeviceInfo.TYPE_BUILTIN_EARPIECE -> RouteDevice.Earpiece
            AudioDeviceInfo.TYPE_WIRED_HEADSET,
            AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
            AudioDeviceInfo.TYPE_USB_HEADSET,
            -> RouteDevice.Wired
            AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
            AudioDeviceInfo.TYPE_BLE_HEADSET,
            AudioDeviceInfo.TYPE_HEARING_AID,
            -> RouteDevice.Bluetooth
            AudioDeviceInfo.TYPE_USB_DEVICE,
            AudioDeviceInfo.TYPE_USB_ACCESSORY,
            -> RouteDevice.Wired
            else -> null
        }
    }
}
