---
name: android-settings
display: Android settings
packages: ["com.android.settings"]
aliases: ["System setup", "Phone settings", "Android Settings", "Settings", "Settings"]
sites: []
open: Settings
description: Android system settings to manage network, display, permissions, accounts, and system information
---
## What is it?
Android system built-in settings, package name `com.android.settings`.

## Interface
The homepage is a category list with a search box at the top; After clicking into a category, you will see subpages and detail pages layer by layer. The names, categories, and levels of settings vary depending on the system version and phone manufacturer; some manufacturers even add their own entry points. The text and appearance of the return button change with the page; whether to return to the homepage is determined by the page title and structure.

## Features
- **Search Settings Items**: The top search box allows you to find settings items directly by name.
- **Switch settings**: Wi-Fi, Bluetooth, airplane mode, positioning, etc. Sometimes the status of a switch is indicated only by color and position; the interface tree may not have explicit "on/off" text.
- **About the Phone**: Model number, system version, etc., and may also have serial number, IMEI, device name, etc. on the same page.
- **Permissions, Developer Options, Account, Security, System Update, Installation Source, Reset**: Modifications will actually change the device status.

## Known Phenomena
Tapping the switch immediately switches the state, so if you only want to know the current status, you need to read accessibility attributes or view screenshots, not just click.

On the ULTRON-PRO task screen, clicking on some items on the homepage list did not respond: on the Huawei Mate X2 (HarmonyOS 4.2), in tests, the "About Phone," "Battery," and "System and Updates" lines could not be accessed by element or coordinate points; The search box at the top can be opened; after entering the entry name, click on the search result to enter it.
