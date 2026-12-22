# Install ULTRON-PRO using the AI assistant on your computer

CREDIT Chinese

This document is written to AI assistant who can execute the command on the ** computer: the phone is connected to the computer with USB, and the assistant follows the next step, and adb is loaded and set on the phone with adb. People can do as they want, and copy every command directly.

This guide first deals with mobile phones. When a mobile phone is set up, it needs access to a computer, it is then used directly to configure the selected entry by LD0KL or LD1KL, without re-installing and authorizing the mobile phone.

If you are a user: connect your phone to a computer with a data line, open the USB debugging on your phone (in the developer's option, the switch not written in this article is still moving, some of which removes the data from your phone), then send this to the AI assistant on the computer:

```
Please follow the https://github.com/mod-drift/Ultron-Pro/blob/main/docs/install-with-agent.md step and install ULTRON-PRO on the Android phone via USB.
```

If you are an assistant to AI: Read the "rules" first, then start with the 1 step when you need to install and set your cell phone; only use the above entry when you have access to a computer.

## Rules

1. ** only installs and sets ULTRON-PRO. ** only does what it writes, and does nothing else.
2. ** does not touch the unrelated system settings. ** does not change settings that are not written in any of these files, such as lock screens, screen overtime, displays, sound, networks, other switches in developers ' options.
3. ** does not unload any mobile phone, App does not clear the data on the application. ** can not even ULTRON-PRO itself. If you need to unload, explain why, let the user decide and do it.
4. ** does not touch the user model APIK2KT. ** does not ask for it, does not enter for the user, does not send it via adb. Key is filled in by the user in ULTRON-PRO.
5. ** needs to stop and tell the user when the phone is on the line. ** says what will happen on the screen, which button will be on the point, and continues until the user has agreed. Do not use adb to simulate or input to confirm the system security frame for the user, including allowing USB to debug and allowing wireless debugging on this network.
6. ** starts with a short explanation in the user ' s language about what to do and why. When the ** command fails, the original error is shown to the user, and the possible reason is up.
7. The following command is written by shell of macOS (macOS, Linux, Windows or Git Bash). In Windows, rewritten by the same meaning.

The package name is written below as `com.wangzan101.ultronpro`.

## Step 1: Check prerequisites

### 1.1 adb

```
adb version
```

Success: Output `Android Debug Bridge version ...`.

When adb is not found, the user is told to download "SDKK2KT" (with Windows, macOS, Linux versions) from the Anjo website, and to unpress it and add the directory to PATH; it can also install platform-tools with a system package manager.

### 1.2 The mobile phone is connected and authorized

```
adb devices
```

Success: ** is a ** device in the list, in the state of `device`.

- The status is `unauthorized`: Please look at the mobile phone screen, click "Approve" in the box "Can USB Debug?" (can you tick "All Allow this Computer") and restart `adb devices`.
- List is empty: Please confirm that data lines can transmit data (some wires can only be charged), that the "Developer Options" and "USB debug" have been opened on the phone and that the USB use is selected as "Processing" is tested. The way to open the USB debug is to see the 1, 2 steps of LD0KL.
- Multiple devices: please leave only for the user ULTRON-PRO The one, or the one that's on, and every order that comes after it. `adb -s <Serial number> ...`。

### 1.3 Android version

```
adb shell getprop ro.build.version.sdk
```

- API 28 and below (Android 9 and below): Prompts the user that the system version is too low and requires at least Android 10 to install ULTRON-PRO, and then stops the installation.
- API 29 to 30 (Android 10, 11): ULTRON-PRO can be installed for surfing the Internet, working with files and chatting. Tell the user that mobile phone operation requires Android 12 (API 31) and above, and ask whether to continue the installation.
- 31 to 33 (Android 12, 13): Can perform tasks, but the input focus of the home screen may be briefly lost during background operations. 34 and above (Android 14+) best.

### 1.4 Processor architecture

```
adb shell getprop ro.product.cpu.abi
```

- `arm64-v8a`: Linux sandbox available.
- Other values: ULTRON-PRO is functional, except for the Linux sandbox (sets will show "this device is not supported". Just tell the user to continue.

## Step 2: Download the latest APK

Get the latest version from the GitHub interface, select a full-structure package with a name like `Ultron-Pro-v0.1.N.apk` to download it with the `browser_download_url`:

```
URL=$(curl -fsSL https://api.github.com/repos/wangzan101/ULTRON-PRO/releases/latest \
  | grep -o '"browser_download_url": *"[^"]*/Ultron-Pro-v[0-9.]*\.apk"' \
  | sed 's/.*"\(https[^"]*\)"/\1/' | head -n 1)
echo "$URL"
curl -fL -o Ultron-Pro.apk "$URL"
```

Success: `$URL` is a `https://github.com/mod-drift/Ultron-Pro/releases/download/v0.1.N/Ultron-Pro-v0.1.N.apk`, `curl` is not misreported and there are downloaded `Ultron-Pro.apk`s in the current directory.

If there is a jq on the computer, use it to resolve the JSON more steadily; as it is, use the `assets` name to match the `Ultron-Pro-v0.1.N.apk`.

The package (replace the `[0-9.]*\.apk` above with `[0-9.]*-arm64\.apk`) can also be changed to the one whose name ends with `arm64-v8a`: the original library with only this structure, smaller size, same function.

Linking to GitHub: Please open LD0KL in the browser, download APK manually, tell you where the file is and continue from 3 step.

## Step 3: Installation

```
adb install -r Ultron-Pro.apk
```

Success: The last line is `Success`.

- Some mobile phones are posted via USB, and will pop up the confirmation box on the phone. Please look at the phone and "permissive" or "installed" when it appears. Commands will wait until the user has been counted.
- In case of failure, show the original error text to the user. Common:
  - `INSTALL_FAILED_UPDATE_INCOMPATIBLE`: A copy of ULTRON-PRO with a different signature (such as the version compiled by yourself) is already installed on the phone. To install the new one, you can only uninstall the old one first. The dialogues and settings in the old one will be lost. Explain this and ask the user if they want to uninstall it themselves; do not uninstall it for the user. The user uninstalls and then runs the installation command.
  - `INSTALL_FAILED_VERSION_DOWNGRADE`: The ULTRON-PRO on the phone is newer than the one to be installed. There is no need to install it. Go directly to step 4.
  - `INSTALL_FAILED_USER_RESTRICTED` or `INSTALL_FAILED_ABORTED`: Users refuse to use their mobile phone or are systematically barred from installing via USB. Users are requested to find and open switches such as "USB installation" in the developers 'options and then try again.
  - `INSTALL_FAILED_INSUFFICIENT_STORAGE`: The phone has insufficient storage, please clear some space.

## Step 4: Notification Permissions (Android 13 and above)

ULTRON-PRO uses a notification to inform the user about the task progress and ask the user to take over. SDK skips this step when it is smaller than 33.

```
adb shell pm grant com.wangzan101.ultronpro android.permission.POST_NOTIFICATIONS
```

Success: No output.

## Step 5: Turn on ULTRON-PRO’s accessibility services

Only if the user needs a mobile phone to operate App and the system is Anjo 12+. Anjo 10, 11 or skips only chats, web pages and files, without treating unconnected access as installed.

ULTRON-PRO is used to read the service access interface, do a little bit. Open it through the adb Direct Writing System (KKK) settings because: without App installed from the application store, users are often stopped by the system with "restricted settings" when they are manually opened in the system settings; this problem is not encountered through adb writing.

The name of the service component for ULTRON-PRO (`UltronProAccessibilityService` from `app/src/main/AndroidManifest.xml`):

```
com.wangzan101.ultronpro/.a11y.UltronProAccessibilityService
```

It's the same as the complete `com.wangzan101.ultronpro/com.wangzan101.ultronpro.a11y.UltronProAccessibilityService`; both are recognized when there is no ULTRON-PRO in the judgement list.

**Do not overwrite other accessibility services that the user has turned on. ** Read the existing list first, add ULTRON-PRO at the end if there is no ULTRON-PRO (separated by colon), and then write it back:

```
ME=com.wangzan101.ultronpro/.a11y.UltronProAccessibilityService
CUR=$(adb shell settings get secure enabled_accessibility_services | tr -d '\r')
echo " currently: $CUR"
case ":$CUR:" in
  *":$ME:"*|*":com.wangzan101.ultronpro/com.wangzan101.ultronpro.a11y.UltronProAccessibilityService:"*)
    NEW="$CUR" ;;
  *)
    if [ -z "$CUR" ] || [ "$CUR" = "null" ]; then NEW="$ME"; else NEW="$CUR:$ME"; fi ;;
esac
adb shell settings put secure enabled_accessibility_services "'$NEW'"
adb shell settings put secure accessibility_enabled 1
adb shell settings get secure enabled_accessibility_services
```

Success: The last line of output contains ULTRON-PRO components, and the original services are still in place.

Note: `settings get` for never-written output `null`, to be considered empty list; a single quote is added to the list when writing back because some service names contain `$` symbols.

## Step 6: Battery Whitelist

Add ULTRON-PRO to the system's white-saving list so that back-office tasks, timed missions, are not cut off by the system:

```
adb shell cmd deviceidle whitelist +com.wangzan101.ultronpro
```

Success: Output `Added: com.wangzan101.ultronpro` (also when it is inside).
If this phone doesn't recognize `cmd`, switch to `adb shell dumpsys deviceidle whitelist +com.wangzan101.ultronpro`, it's the same effect.

Inspection:

```
adb shell cmd deviceidle whitelist | grep com.wangzan101.ultronpro
```

## Step 7: Launch ULTRON-PRO’s Mobile Assistant

Open ULTRON-PRO first (all applications need to be used to initialize App and connect scripts):

```
adb shell am start -n com.wangzan101.ultronpro/.ui.MainActivity
```

You can also use `adb shell monkey -p com.wangzan101.ultronpro 1`. When you open it first, ULTRON-PRO will guide the user to add a model; you can let the user point "show it later" or something, jump over and put the model in the 8 step.

Anjo 10, 11 or when only chatting, web pages and files are used, App is opened and then directly to 8 step; mobile phone assistants are used only to operate mobile phones App, without having to set "cellular operation" in place.

When a mobile phone is needed, the goal is to get the KK3KT identity (uid 2000) of adb to the KK1KT's built-in assistant. Wireless debugging matching and USB debugging can provide this identity: a system can match a functional wireless debug page; when a page is deleted, it is activated directly with USB and does not need a pair.

### First check whether the wireless debugging page exists

Before you start matching, do a read-only test:

```
adb shell cmd package resolve-activity --brief -a android.settings.WIRELESS_DEBUGGING_SETTINGS
adb shell dumpsys package com.android.settings | grep -iE 'wireless.?debug|AdbWireless|AdbPairing'
```

- The first one returns `No activity found`, and the second one has no output: this page no longer exists in the system. Tell the user that there is no need to look for it in the settings, and no need to repeatedly turn on the wireless debugging switch and other pairing codes, and just do B below.
- Found activity or related components: the page may exist, continue to A. If the user still cannot enter the pairing page, or the pairing code does not appear after the switch is turned on, use B instead and do not switch the switch repeatedly.
- The error or output of the command cannot be judged: the original error is shown to the user; this does not prove that the page has been deleted. USB is connected and authorized to use B directly, without having to drill the private realization of the system for judgement.

When no start-up method is selected, the distinction is explained to the user:

- **A. Pairing wireless debugging (recommended, one-time setting)**: Pair on the mobile phone; retain relevant authorization, wireless debugging and when network conditions are met, it can automatically resume after restarting without a computer.
- **B. Start with USB**: Plug in the cable and run it once, no pairing is required; before the next restart, if the assistant stops or ULTRON-PRO is updated, ULTRON-PRO will restart it by itself; each time the phone restarts, it needs to be connected to the computer to run (unless A can automatically restore).

When the phone is installed and running, there is also a road: please click "Shizuku" in the "connection mode" to set the cell phone operation. (Shizuku is authorized to use it when installed and authorized. This is not done without matching, without computers, with Wi-Fi or with mobile data; ULTRON-PRO will not start Shizuku itself, and the user will start Shizuku once the phone is restarted. User does not refer to Shizuku.

You can also start with B and configure A to facilitate recovery. This is ULTRON-PRO matching for mobile phone assistants, without automatically matching the computer to wireless ADB or opening access to the computer; see 10 step for computer access.

### Optional: Allow ULTRON-PRO to modify system settings

This authorization allows ULTRON-PRO to open it itself when it has a wireless debugging capability available, for automatic recovery; ** is not a prerequisite for USB starter, and will not bring deleted pairs back to **. It indicates that it changes the access status of the cell phone and then executes it with the user's consent; if the user does not agree, it does not affect B:

```
adb shell pm grant com.wangzan101.ultronpro android.permission.WRITE_SECURE_SETTINGS
adb shell dumpsys package com.wangzan101.ultronpro | grep 'WRITE_SECURE_SETTINGS: granted'
```

Success: `granted=true` in second output.

### A. Paired wireless debugging

1. Confirming that the tests above did not find evidence of the page being deleted, the wireless debugging was opened:

   ```
   adb shell settings put global adb_wifi_enabled 1
   adb shell settings get global adb_wifi_enabled
   ```

   Success: The second output is `1`. Cell phones are connected to Wi-Fi (not connected to the Internet). If the phone pops up "Does this network allow wireless debugging?" Please click "Approve" and tick "At all times allow for use on this network." If read back, then `0`, most of which is not allowed by Wi-Fi or the user is not allowed in the cartridge. When the switch is open, but still has no coded bullet window, do not repeat this setting and use B.

2. Tell the user: Open in ULTRON-PRO Set the cell phone operation, enter the Set Cell Phone Operation wizard (set the model when it first opens ULTRON-PRO; click on the tip of the status card on the top of the page when the wizard does not appear, or "wire debug" in the "connection mode" that sets the phone operation. The wizard checks the developers' options, USB debugging and wireless debugging, which are already open.

3. You can't match the user until the user says it's a match. Andre. 11 and aboveULTRON-PRO Recognize the cell phone's settings page (including the original Andre) and 5 When the steps are already accessible, the button for this step in the wizard is "open the twinning window": after the user points, the user points out that the user is not able to access the window.ULTRON-PRO Opens the wireless debugging and twinning window to read the pairing and the system ejected remains a user point. In other cases, users use the "fibration pairing device" on the system 's "wire debugging" page to put the screen on the screen 6 Bit pairing ULTRON-PRO In the notice.

4. How do you get stuck at each step?

### B. Boot with USB

Presupposition: ULTRON-PRO opens it at least once, and it writes the startup script on the phone. Check the file and read the script, confirming it was the startup script created by ULTRON-PRO; do not modify it:

```
adb shell ls /sdcard/Android/data/com.wangzan101.ultronpro/files/
adb shell cat /sdcard/Android/data/com.wangzan101.ultronpro/files/usb-start.sh
```

The list of files should include `usb-start.sh`. Run when plugging in a line (and the "copy" from the ULTRON-PRO wizard):

```
adb tcpip 5555; sleep 3; adb wait-for-device; adb shell sh /sdcard/Android/data/com.wangzan101.ultronpro/files/usb-start.sh
```

`adb tcpip 5555` allows the phone to open the adb port on this machine until next time it is restarted; when the assistant gets up, ULTRON-PRO will remember it with his own `127.0.0.1:5555`, and the hand will play "Can USB debug?" Please click "Always allow" and "Appliced" (by the user). Then, before the next restart, the assistant stops or ULTRON-PRO updates, and ULTRON-PRO will restart it itself without taking over the computer. `adb tcpip` has failed to do so, and does not affect the starter, but does not have this automatic recovery.

- The prompt file does not exist: open ULTRON-PRO with the command above, and try again in a few seconds. Or else, the ULTRON-PRO version on the phone may not have this feature, and instead use A.
- Prompt `ULTRON-PRO was updated or reinstalled`, `ULTRON-PRO helper did not start` or `is not running`: Open ULTRON-PRO once, let it regenerate the script according to the current APK, and then run the same command.
- After unplugging, refer to the assistant status in the phone; if the phone operation becomes not ready and does not recover by itself, reconnect to the computer and run this command, or use the paired A to recover.
- The local port will be closed after restarting the phone: If A does not successfully restore the assistant, you need to connect to the computer and run this command again; after restarting, open ULTRON-PRO first.
- Do not run `connect-computer.sh` in order to pair or start the mobile assistant. It is used for computer access in step 10. It will start the local service and generate a token. It will only run when the user explicitly requests computer access.
- From the command. `adb tcpip 5555` Here. ULTRON-PRO I'm on my cell phone.`127.0.0.1`It's not for computer access. Don't run anymore. `adb connect <Cell phone.IP>:5555`And not to get a computer to a mobile phone network. ADB When the cost process is replaced: it may be subject to Wi-Fi AP Segregation effects.ULTRON-PRO I'm using my own pairs and connections to the cell phone. `127.0.0.1`No, I'm not. AP The isolation effect does not require a change in router setup for this purpose.

### Confirm that it has started

Processes can be used to perform ancillary checks:

```
adb shell ps -A -o USER,PID,NAME | grep -i ultronpro
```

`shell ... com.wangzan101.ultronpro:helper` and `u0_aXXX ... com.wangzan101.ultronpro` are usually seen. Processes do not amount to a hand-over having been completed; finally, please open the settings for ULTRON-PRO to see the line "Approgrammable" for "Cyberphone Operations"; models are also equipped and there are no other problems, and the top status card shows "All Ready". If the status card points to a problem with mobile phone operations (e.g. "The mobile phone operation has not been set up "The mobile phone is having problems", then they are processed or reworked as described on the card or as shown in the "Attttractive Problems" below.

## Step 8: Add model

Tell the user: in ULTRON-PRO Open in Settings › Model, add a service provider and fill it in. API Key, dot "test and save"; or "entry with account" above the add service directory→ ChatGPT →"Use ChatGPT Go on, use it. ChatGPT Account login (needs) Plus or Pro）。

**This step is completely operated by the user on their mobile phone. ** Do not ask for Keys, enter or send Keys via adb.

## Step 9: Check the results

```
adb shell dumpsys package com.wangzan101.ultronpro | grep versionName
adb shell settings get secure enabled_accessibility_services
```

Success: The first displays the version number of the current installation; when the 5 step is performed, the second should include the ULTRON-PRO component. When skipping the mobile phone operation settings, the second component is not required to appear.

When accepting tasks are required, it is recommended that the user personally send a simple task in ULTRON-PRO. Users who have been configured to operate a mobile phone can try:

```
Open the settings and tell me what the Andreau version is
```

Only users who configure chats, web pages and files can ask a normal question first. If you do not have a job, the result should be " Installed and Settings Checked, Task Performance Not Valid " .

## Step 10 (optional): Use ULTRON-PRO from your computer (CLI + Skill or MCP)

Only when a user requests a computer access.**CLI + Skill and MCP Usually, two or two, without both configurations.** Follow user-designated accesses and Skill location;stabling, press[Use from computer ULTRON-PRO](computer.md)The selection table is clearly selected.

- **CLI + Skill**: Install according to the Skill part of the installation guide, without installing pipx or global CLI first; skip the MCP configuration below after completing the connection check. The CLI can be installed separately when you only need a terminal/script.
- **MCP**: Continue with the USB steps below without installing the CLI or Skill. The mobile phone connects through ADB forwarding; for other connection methods, see [Computer Connection (MCP)] (mcp.md).

ADB Operation always follows the first 1 Step selected mobile phone:CLI / Skill The order is the same. `--device SERIAL`Down there. adb Commands to follow. `adb -s <Serial number> ...`. Only a true job acceptance is requested by the user to submit the test assignment.

1. Open. This command will also try to start the 7 step mobile phone assistant if needed:

   ```
   adb shell sh /sdcard/Android/data/com.wangzan101.ultronpro/files/connect-computer.sh
   ```

   Success: And finally, "Computer access over USB is on, and print a tape `url`、`headers`、`token` It's... JSON. Open the prompt file once when it does not exist ULTRON-PRO(No.) 7 The orders in the steps) wait a few seconds to try.

2. Port forwarding:

   ```
   adb forward tcp:8765 tcp:8765
   ```

3. Read the tokens whenever you need them:

   ```
   adb shell cat /sdcard/Android/data/com.wangzan101.ultronpro/files/mcp-usb.json
   ```

4. Try to connect it

   ```
   curl -s http://127.0.0.1:8765/mcp \
     -H "Authorization: Bearer <Earmark>" \
     -H "Content-Type: application/json" \
     -H "Accept: application/json, text/event-stream" \
     -d '{"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2025-06-18","capabilities":{},"clientInfo":{"name":"curl","version":"1"}}}'
   ```

   Success: This only proves that the service can reach, access and MCP handshakes, and that the AI client can load the configuration or modeling task.

5. MCP Client configuration: one Streamable HTTP(Real writing) `http`) Type server, address `http://127.0.0.1:8765/mcp`Requesting head `Authorization: Bearer <Earmark>`. Below is the common one. JSON Example, actually using the format requested by the selected client:

   ```json
   {
     "mcpServers": {
       "ultronpro": {
         "type": "http",
         "url": "http://127.0.0.1:8765/mcp",
         "headers": { "Authorization": "Bearer <Earmark>" }
       }
     }
   }
   ```

   Add ULTRON-PRO to the client-specific client and configuration range, and keep other entries; only when the user is to configure the current assistant will you write to your own MCP configuration. You need to tell the user when restarting or reloading, and then confirm that the client can find the ULTRON-PRO tool; when this check is not complete, write " Client Load Unvalid " explicitly. Do not paste the tokens in the dialogue when the user does not ask for it.

Tell the user:

- After unplugging and plugging the data cable (or restarting adb), run `adb forward tcp:8765 tcp:8765` again. The token remains unchanged.
- After restarting the phone, the USB mode will be turned off, and the first command must be run again; at this time, the token will be replaced with a new one, and the token in the MCP configuration must also be replaced.
- Turn off: `adb shell sh /sdcard/Android/data/com.wangzan101.ultronpro/files/connect-computer.sh off`, or the ULTRON-PRO settings › let AI turn off "connected through USB" with other connective means, or "closed" on a dot notification. Turn off the old token immediately.

## FAQ

| phenomena | What do we do? |
|---|---|
| There's no cell phone in `adb devices` | Change a line that can transmit data; confirm "USB debug" on the phone; select the use of USB as "file transfer"; and remove it once. |
| Status is `unauthorized` | Please ask the user to "permisse USB debugging" on the phone. Do you want to "permisse" the bullet box? No bullet frames were found: one time, or insert it after the developer option has "debugging USB" in the list. |
| Installation stopped | See if there is a confirmation box on your mobile phone; open a switch such as " Install through USB" in the developers 'option (if any). For different signatures, see 3 steps, unmounting is a user-determined decision. |
| The barrier was turned off again in a while | Do the 5 step again. If you pair it with a wireless debugging, ULTRON-PRO will reopen it itself. |
| The mobile assistant is not running after restart | A: Connect to Wi-Fi for a while, ULTRON-PRO will recover itself; no way to rebug the "wireless debug" in the "connection" to set the cell phone operation. Only B: Run the first 7 step again with the computer, or change to A. |
| I can't get it in there. GitHub | Please open in browser [Releases](https://github.com/mod-drift/Ultron-Pro/releases/latest) Manual Download APK, and then `adb install -r <APK File Path>`。 |
| Wireless debugging won't open | The cell phone is connected to Wi-Fi; it is allowed to be debugged on this network in a frame. It is really not possible to use B. |
| MCP client is not connected to ULTRON-PRO by USB (step 10) | Run `adb forward tcp:8765 tcp:8765` again (every time after you have pulled out the data line). If your mobile phone is restarted, run the command that was opened at the 10 step and put on a new token. |
| MCP Manual forwarding `cannot bind`, or not back ULTRON-PRO (b) The right to work (art. 10 Step) | On the computer. 8765 Port is occupied by another program. A free port forwards, for example. `adb forward tcp:18765 tcp:8765`, the configuration address is changed to `http://127.0.0.1:18765/mcp`- No, no, no, no. |

## Finally: Give the user a summary

After all is done, tell the user in the language:

- **: Current APK version; which components are selected for computer access, which are actually installed, which CLI/Skill version of tag and where it is installed, or which MCP target client; the Skill/MCP tool for installation, connection check, Agent, and authentic mission performance, respectively. Notification rights, accessibility, cell white list and mobile phone assistant report to the actual range required, skipping or unverified photo.
- ** users are also about to do a **: Add a model to a mobile phone when it is not configured; mobile phone operations are required and A is selected to complete matching, only B is used to alert the helper to restart. To verify a real task, the user sends a simple task or accepts it as mandated. If 10 is done: CLI/Skill users see KK0KL, ADB rerun `connect` after the mobile phone is restarted; MCP users indicate whether the client 's client has been loaded, USB has to re-send and update the command card after re-plugging.
