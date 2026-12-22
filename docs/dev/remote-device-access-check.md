# Remote screen lighting and unlocking verification

Date: 2026-10-31. Based on main, submit `65e82c0d01ac0f016db76cde4c76cb9a3c03183c` (0.1.16).

> Later: The remote and the machine's unlock switch has been synthesized Set a "lightscreen and unlock" switch for cell phone operations, which is opened by default and the lock is in line; the "connect to computer" page no longer has "long-range light screen and unlock" and the Tailscale and gateway no longer have single awakening unlock switches. The record is kept below.

## Scope and layering

- Remote screen opening/unlocking is turned off by default on the mobile phone, and credentials can only be configured locally on the computer connection settings page.
- `core/device/DeviceAccess.kt` is responsible for the serial preparation process and actual status verification; platform input and identification are provided by Android adaptation.
- `app/settings/DeviceAccessSettings.kt` encrypts the atomic store using a separate Keystore key, retains a non-secret state, and does not cache decrypted credentials.
- `DeviceTools` provides status, screen lighting, and unlocking interfaces, rejects all parameters, and uses the original MCP authentication; it does not enter the model tool directory or task history.
- `TaskGate` maintains the original logic and is automatically released after being truly unlocked. The main screen device management is independent of the Agent virtual screen.
- The settings page uses existing groups, rows, buttons and input components, corresponding to Chinese and English resources; old credentials are not restored or displayed, and the screenshot prohibition flag is set when editing.

## Automatic verification

Building the environment:JDK 17、Android SDK 36* Reissued for technical reasons. Gradle/AGP/Kotlin Version.

```sh
./gradlew :core:test :app:testDebugUnitTest \
  :app:assembleDebug :app:assembleDebugAndroidTest
```

Final result: core 2416 Item, app JVM 977 Item, no failure, no error; 2 has been tested in core. Covers reliance direction, document consistency, Chinese/English resource, original return and new functionality testing.

Add new authentication coverage: default shutdown, no assistant, first locking of borders, flash screens such as a t-bar, command success but actual unlighting, unsupported lock, PIN/ password process, after entering, after entering, permanently suspending and calling after misdirection, canceling, manually unlocking /'s licence, loss of encrypted storage and key, invalidating old request by means of a warrant update, MCP parameter / authentication restrictions, original screens being removed from the PIN control and SIM/ unknown control.

## Android 16 test machine

Validation of original distribution and data retention through a stand-alone ULTRON-PRO Dev (Applying the logo `com.wangzan101.ultronpro.dev`, a debugging package for application of the logo, not within this change). Development of USB MCP uses a stand-alone port 18765; no original model Key or other private data is copied.

The user only configures a real screen document on the phone, and the test script does not read or output the document

| Phase | interactive | keyguard_showing | device_locked | ready |
| --- | --- | --- | --- | --- |
| Start | true | false | false | true |
| Turns off and locks | false | true | true | false |
| Remote Light Screen Return awake | true | true | true | false |
| Remote PIN unlock back unlocked | true | false | false | true |

The persistent position before submission was monitored and the successful position cleared proved that the evidence was actually passed rather than only detected as being unlocked.

The `pinEntry` of the Anjo original lock screen is a self-drawn `com.android.keyguard.PasswordTextView`, which does not declare editable. The rules are released by the original ID, class name and password sign, the rest only recognize the password sign, the edit box matching the type of input and the regression test; the text of the control is not followed by the blind point of the coordinates, nor is the control text read.

`DeviceAccessSectionTest` does not show input values after the real machine is passed: double-entry confirmation, saving conditions and save. Tests only use the simulation data in the independent cache, without overlaying the real configuration. The first test page is not in the front desk and restarts from the development front desk after it has been terminated, resulting in OK (1 test). The test package is removed after validation.

## Explicit unverified parts

- The real-time check is available on the user PIN; no changes have been made to the lock type of the cell phone. Therefore, the slide and password scene are covered by automatic tests without password /, and the authentication has not been individually switched on the real-time.
- Password supports 4–64 printable ASCII characters, PIN is 4–16 digits; does not support pattern, SIM PIN or unknown manufacturer credential page.
- Starting an existing ULTRON-PRO MCP after a reboot but before unlocking for the first time is not supported.
- The real machine record above is earlier than the change "KK0KT window only by the key to the certificate" (`ShellService.injectTo`); the change is to rerun the PIN unlock on the real machine and verify that there are other windows above the lock screen that return to `input_failed` and do not enter.
- No incorrect PIN was intentionally submitted to the real machine; stopping retry after failure is verified by automatic testing.
- There are no changes to the original task payment/confirmation strategy, no model configuration for verification or execution of external App tasks.

The cell phone used to take steps to see [Computer connection description](../mcp.md).
