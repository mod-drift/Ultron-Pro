package com.wangzan101.ultronpro.mcp

import com.wangzan101.ultronpro.settings.McpSettings
import com.wangzan101.ultronpro.settings.McpUsbSettings
import com.wangzan101.ultronpro.settings.RelaySettings

/**
 * Local listening shared by LAN and USB: when LAN is on, all network cards are bound; when USB is on, only loopback is bound.
 * Remote gateways use independent outbound channels, without changing the local listening range; Each of the three switches controls its own functions, and the "Off" notification will turn off together.
 * Testing on a computer without touching the Android port.
 */
object McpModes {
    /** The computer opens USB via adb (`am start-foreground-service -a`). */
    const val ACTION_USB_ON = "com.wangzan101.ultronpro.mcp.USB_ON"
    /** The computer turned off the USB mode via adb. */
    const val ACTION_USB_OFF = "com.wangzan101.ultronpro.mcp.USB_OFF"
    /** "Off" on notifications: both local listening and remote channels are off. */
    const val ACTION_TURN_OFF = "com.wangzan101.ultronpro.mcp.TURN_OFF"

    enum class Listen { Off, LoopbackOnly, PrivateNetworks }

    fun listen(network: Boolean, usb: Boolean): Listen = when {
        network -> Listen.PrivateNetworks
        usb -> Listen.LoopbackOnly
        else -> Listen.Off
    }

    /** Which switch to change for the service received action; Other actions (including no action) remain unchanged, just press the switch to the current state. */
    fun apply(action: String?, network: McpSettings, usb: McpUsbSettings, relay: RelaySettings? = null,
        tailscale: com.wangzan101.ultronpro.settings.TailscaleSettings? = null) {
        when (action) {
            ACTION_USB_ON -> usb.enable()
            ACTION_USB_OFF -> usb.disable()
            ACTION_TURN_OFF -> {
                try { network.setEnabled(false) }
                finally { try { usb.disable() } finally { try { relay?.setEnabled(false) } finally { if (tailscale?.config?.value?.on == true) tailscale.setEnabled(false) } } }
            }
        }
    }
}
