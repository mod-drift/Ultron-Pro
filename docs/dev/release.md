# ULTRON-PRO releases

Release automation lives in `tools/release/release.py`. It requires Git, `gh`, JDK 17, Android SDK Platform 36 and Build Tools 35.0.0, Go, and a clean, current `main` branch.

1. `python3 tools/release/release.py prepare [VERSION]` increments the version, commits the version bump, builds release APKs, and verifies their package ID, version, and configured signing certificate. Without a configured signing key, Gradle emits unsigned APKs and `prepare` stops before publishing.
2. `python3 tools/release/release.py changes` lists commits since the latest release tag.
3. `python3 tools/release/release.py publish VERSION NOTES.md` pushes `main`, creates the version tag and GitHub release in `mod-drift/Ultron-Pro`, then confirms that both APK assets uploaded.

The APKs are `Ultron-Pro-vX.Y.Z.apk` (universal) and `Ultron-Pro-vX.Y.Z-arm64.apk` (arm64-v8a only). The update flow selects the architecture-specific asset when available and falls back to the universal one. Run the release-tool tests with `python3 -m unittest discover -s tools/release`.

## Signing setup

ULTRON-PRO uses the new application ID `com.ultronpro.app`. ULTRON-PRO's signing key and rotation lineage cannot authorize updates to this different Android package. Generate and securely back up a new release key before publishing the first release. Keep the keystore and passwords outside the repository.

Put the following properties in `~/.gradle/gradle.properties` (or the file selected by `GRADLE_USER_HOME`):

```properties
ultronReleaseStoreFile=/absolute/path/to/ultron-release.p12
ultronReleaseStorePassword=<keystore-password>
ultronReleaseKeyAlias=ultron-release
ultronReleaseKeyPassword=<key-password>
ultronReleaseCertSha256=<64-hex-digit-SHA-256-certificate-fingerprint>
```

`assembleRelease` signs the universal and arm64 APKs with this single key. The release script independently compares each APK's signer fingerprint with `ultronReleaseCertSha256`; never set that value from an untrusted build. Unsigned release artifacts can still be produced for local inspection, but cannot be installed as signed updates.

## Android identity migration

The Kotlin namespace and manifest component class names remain `com.wangzan101.ultronpro.*`; this preserves the original implementation's Android component identities. The installed package is now `com.ultronpro.app`, so Android treats it as a separate application. Existing ULTRON-PRO installs and their permissions, accessibility/assistant roles, ADB pairing, app-private data, and Keystore credentials do not transfer. Export supported data before uninstalling any prior installation.

The application checks the latest release in this repository. Until a release exists here, update checks will not find an installable ULTRON-PRO package.
