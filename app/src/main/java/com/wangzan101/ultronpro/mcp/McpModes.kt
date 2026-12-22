package com.wangzan101.ultronpro.mcp

import com.wangzan101.ultronpro.settings.McpSettings
import com.wangzan101.ultronpro.settings.McpUsbSettings
import com.wangzan101.ultronpro.settings.RelaySettings

/**
 * Local monitoring shared by LAN and USB: If LAN is on, all network cards will be bound; if only USB is on, only loopback will be bound.
 * The remote gateway uses an independent outlet without changing the local listening range; for all three switches, the "closure" will be closed together.
 * Do not touch the Android interface, test on the computer.
 */
object McpModes {
    /** The computer opens the USB mode via adb (`am start-foreground-service -a`). */
    const val ACTION_USB_ON = "com.wangzan101.ultronpro.mcp.USB_ON"
    /** Turn off the USB mode on the computer via adb. */
    const val ACTION_USB_OFF = "com.wangzan101.ultronpro.mcp.USB_OFF"
    /** The announcement is "Closed": local listening and remote access are closed. */
    const val ACTION_TURN_OFF = "com.wangzan101.ultronpro.mcp.TURN_OFF"

    enum class Listen { Off, LoopbackOnly, PrivateNetworks }

    fun listen(network: Boolean, usb: Boolean): Listen = when {
        network -> Listen.PrivateNetworks
        usb -> Listen.LoopbackOnly
        else -> Listen.Off
    }

    /** Which switch is changed for the action received by the service; other actions (including no action) are not changed, only the current status of the switch is changed. */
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
