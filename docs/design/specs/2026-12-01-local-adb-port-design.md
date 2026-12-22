# Native adb port: you can launch the mobile assistant without wireless debugging

## Intention

Cell phones are operated by an in-house assistant (`com.wangzan101.ultronpro:helper`). The assistant is no longer in the process of re-booting, and now ULTRON-PRO is only pulling it up on its own: Wireless debugging + pair. No wireless debugging access to a cell phone (no phone in Nubian, Andre 10 or below) can only take the USB start-up order, so the assistant stopped, ULTRON-PRO was updated, the cell phone was restarted, and the user was asked to plug in and run on the computer once in a while. This is too high for ordinary users.

The goal is to reduce the number of plugs on these phones to "one at a time": the assistant stopped, the ULTRON-PRO was updated, the ULTRON-PRO was pulled up in the backstage and the user was not able to feel it.

## Goals / What not to do

- Target: The user plugs in once (after powering on), and before the next restart, if the assistant stops or ULTRON-PRO is updated, ULTRON-PRO can restart the assistant without relying on the computer.
- Target: This is a mechanism that exists in the original version of Android (AOSP) and is a common approach that can be used by all Android phones; phones with wireless debugging will still give priority to the existing pairing route.
- Do not: No plug-in when the machine is turned on. adbd restarts and returns to USB, which is needed to keep the listening port under root (`persist.adb.tcp.port`), and is already "started with root" to cover this situation.
- Not: Change existing wireless debugging pairs, Shizuku, root routes.

## Principle

Angrean adbd, apart from USB, can also be tapped at the TCP port: the computer runs through USB once, `adb tcpip 5555`, adbd is restarted as "USB + TCP 5555" until next time it is launched. This port is run by the old adb authentication (RSA key), not the wireless calibration TLS pair:

1. Linking to adbd to AUTH TOKEN (a random number).
2. Client signs back to AUTH SIGNATURE with its own RSA private key; the key is connected directly if it is trusted.
3. If you are not trusted, the client sends AUTH RSAPUBLICKEY (public key + name), your mobile phone "Can you debug USB?", and the user asks for "Always allowed" and then clicks to put the key in the system's trust list, which is then directly linked.

ULTRON-PRO's ready-made adb identity (`AdbIdentity`) is RSA-2048, which is already used in public key format (`adbPublicKey`) matching, and is used here. ULTRON-PRO is connected to its own machine, `127.0.0.1:5555`, without passing through Wi-Fi, and is not affected by AP isolation, and not even Wi-Fi.

## Practice

### 1. Connection: Support old RSA authentication

`AdbConnection` is now receiving AUTH when handshakes. UNAUTHORIZED ( "not a wireless debug port")

- Received AUTH TOKEN: Sign back to SIGNATURE with an identity private key: Sign to 20 by token in PKCS#1 8KT format for SHA-1.
- TOKEN (signature not recognized): Send RSAPUBLICKEY, then wait for CNXN. This step is subject to user permission on the phone, and the time is out to 60 seconds, during which interface hints " always to tick the phone box, point is allowed."
- CNXN received: Connected, multiplexed like TLS route.

The handshake itself distinguishes between two types of ports: the wireless debug port for STLS and the tcpip port for AUTH, without any other judgement.

### 2. One command: open port + start assistant

No additional branch of guidance, follow the existing USB start-up command and add the beginning:

```
adb tcpip 5555; sleep 3; adb wait-for-device; adb shell sh /sdcard/Android/data/com.wangzan101.ultronpro/files/usb-start.sh
```

- When `adb tcpip` returns, adbd is often not restarted yet. Directly `wait-for-device` will be released immediately. The next one will hit `error: closed` (confirmed by the real machine), so it will stop for 3 seconds. `sleep 3` can be used in bash, zsh, and PowerShell.
- Connect with a semicolon: `adb tcpip` fails (for example, the system does not allow it), still start the assistant and return to the current USB route.
- Fixed port 5555 (`AdbConnectPort.TCPIP_PORT`), no scanning or caching.

### 3. Authorization: Ask the assistant once when handing over

When the computer's assistant hand-over (no match, no root, no Shizuku), the engine only asks once in the process: using a pair of keys attached to `127.0.0.1:5555`, the signature is not recognized as a public key, the mobile phone "permissive to USB debug" and the user point allows the "authorised port" to be recorded. The port is unconnected, nothing happens, as it is now.

### 4. Resurrection Assistant: The engine is ranked first in wireless debugging

- `HelperRestart` added `HelperRestart.LocalPort`: when the local port is authorized, the assistant can be restarted after it is stopped. The order is: after pairing with wireless debugging, go to `HelperRestart.Wireless`, then to `HelperRestart.LocalPort`, and again to `HelperRestart.UsbCommand`.
- When the watchdog starts the assistant, the local port has been authorized and starts from 5555 (no Wi-Fi or wireless debugging required). `BuiltinShellManager.launchHelper` and the local port share the same exec/handover code, but the connection method is different.
- Unable to connect (the port is closed, probably after a restart): If there is no pairing, it will report `BuiltinShellFailure.UsbHelperStopped`, and the interface will still give the USB command; if the key is not recognized (UNAUTHORIZED), the authorization mark will be cleared. Once paired, continue wireless debugging.
- `RecoveryPolicy` only restores after booting, without any changes. After the ULTRON-PRO was updated, the existing restart logic started the engine, so it naturally followed the above path.

### 5. Interface

No new page. The successful and set pages give new instructions (`HelperRestart.LocalPort` languages): Before the restart assistant stops, ULTRON-PRO updates it without plugging; after rebooting the plug-in, run the command again. The rest of the text treats `HelperRestart.LocalPort` as `HelperRestart.UsbCommand` processing (show USB command cards, skip wireless debug steps).

### 6. What can be done in the future

- For mobile phones that cannot recognize wireless debugging (Android 10 and below, the settings page cannot be opened, and manufacturers are known to have removed this item), put the USB command in front of the boot.
- For radical system management in the background, the completion page prompts you to add ULTRON-PRO to the auto-start and power-saving whitelist.

## Risk (only mentioned, without limitation)

- After `adb tcpip` is turned on, adbd monitors 5555 on all network cards, and devices in the same LAN can connect to this port. The other party still needs to click Allow on the phone to connect, but a port that can be tried will be exposed under public Wi-Fi. Automatically closes after restarting.
- Running `adb tcpip` will restart adbd. The running processes started by adb will be taken away (including the previous assistant), and the command will then restart the assistant.

## Test

- Single test: Old-fashioned authentication can be connected with a recognized key signature; if the unrecognized key is `offerKey`, hand over the public key and be allowed to connect, otherwise it will report UNAUTHORIZED; the engine only asks for authorization once when handing over the assistant from the computer; when authorized but not paired, the assistant is started through the local port, and `BuiltinShellFailure.UsbHelperStopped` is reported when the port is not opened.
- Real device (Nubian, no wireless debugging), verified:
  1. After running as an assistant, ULTRON-PRO passed the 127.0.0.1:5555 key and the mobile phone "permissed to debug USB" allowing the authorization to be recorded.
  2. Kill the assistant process, ULTRON-PRO, and get it back in seconds through the port.
  3. Overwrite install new ULTRON-PRO, did not open ULTRON-PRO, assistant 5 to get up on your own in seconds.
  4. The port and assistant are still in the air after the extraction, the off-screening of 3.
- Real device (Honor, USB): After confirming `adb tcpip` without pausing, `wait-for-device` will hit `closed`. After adding `sleep 3`, it will be normal.
- Not verified yet: prompts and recovery after restarting the phone.
