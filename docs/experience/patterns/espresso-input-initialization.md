# Compose real device test fails during input initialization

The first run of two LD0KLs is reported at `Espresso.onIdle` initialization. No clicks or long presses have been made. This result cannot be considered a copy function.

Checking the ** test APK** deciphered Espresso version. The indirect 3.5.0 entry of this Compose test took an unusable reflection entry on the SDK 37 machine; the [Release Notes for Espresso 3.7.0](https://developer.android.com/jetpack/androidx/releases/test#espresso-3.7.0) lists the fixes. Only `androidTestImplementation` specifies the fixation version, re-establishes and embedding test APK, reruns the same example; no adjustment is required to the hidden API policy of the mobile phone.

Once validated: The same SDK 37 device, the same Dev application, after covering only the test kit, then the response copy used (personal assistant retired and the example deleted) went from initialization failure to adoption of two, including the assertion of a clipboard with long presses, drags, full selection and full copy.

The other failure occurred before the application of the example. Another failure occurred when the ** clipboard that just covered the installation was read back to **: the clipboard of the same mobile phone (`ClipboardManager`) was allowed to write, but refused to read it because the test window had not yet been focused, claiming to have been read by null. After waiting for `Activity.hasWindowFocus()`, the test was rechecked by "Scope-Equisition Zooming " . This time-series question was not related to the initialization of Espresso; if text was read but not in the right range, the constituency of the returning component should be checked.
