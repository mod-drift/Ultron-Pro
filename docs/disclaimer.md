# Disclaimer & Data Privacy

CREDIT Chinese

## Beta Description

- This is an early public beta version, the functions and interface are still changing rapidly, and there may be incompatible changes when upgrading.
- The main test is currently being done on an Andrey 14 phone.
- ULTRON-PRO will operate third-party apps and websites for you, please read the disclaimer below first.

## Disclaimer

- Using automated methods to operate third-party apps and websites may violate their user agreements and run the risk of having their functions restricted and your account banned. Please use your own judgment and risk.
- The actions you agree to (and those that ULTRON-PRO does for you in autonomous mode) are in your hands. Please turn off the autonomy mode and check the results (see [Autonomy and queries](modes.md)).
- This is a Beta software, provided as it is, without any guarantee (see KK0KL for further details).

## Data and Privacy

- **No servers for ULTRON-PRO. ** Your words, screen content, and screenshots will only be sent to the model service provider you configured yourself.
- Keys such as API Key are encrypted with Android Keystore and stored on the phone. Memories, user portraits, conversations, running records, and token usage only exist on this machine; when you turn on Android system backup or switch to a new phone, they (without the key) will be brought to your backup or new phone.
- Checks for updates and downloads to update the image listed in the default GitHub and "Regard to downloading" (presets several commonly used GitHub downloads, which can be added, deleted or turned off only by GitHub). Verify the name, version and signature before installation.
- The built-in browser accesses the website you let it go to; the sandbox is connected to the Internet by default and can be turned off in the settings when not needed.

## Licenses and Third-Party Components

ULTRON-PRO is published in [Apache License 2.0](../LICENSE), and copyright declaration is available in [NOTICE](../NOTICE).

Third party components retain their respective licences. See [THIRD_PARTY_NOTICES.md](../licenses/THIRD_PARTY_NOTICES.md)There you go.APK It's in there. PRootGPL-2.0-or-later,static link tallocLGPL-3.0-or-later(c) Independent enforceable procedures compiled `libproot.so``libproot_loader.so`ULTRON-PRO Run them only in a sub-process; source address and validation values in [`tools/sandbox/sources.lock`](../tools/sandbox/sources.lock), patch in `tools/sandbox/patches/`Yes, it is. `tools/sandbox/build-native.sh` Recompilation. The operating environment of the sandbox (in the case of the sandbox)Alpine Linux 3.22 (a) The minimum root file system and software package) APK Release, with corresponding source package, as used [`tools/sandbox/README.md`](../tools/sandbox/README.md)
