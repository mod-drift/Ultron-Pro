## 1. Expand path guard

- [x] 1.1 `CapsuleCardContent.kt`: Added `runOverlayOpen(reduceMotion, animate)` (`withTimeoutOrNull((CARD_IN_MS * scale) + OPEN_GRACE_MS)`, scale is MotionDurationScale, `coerceAtMost(10f)`), `OverlayMotion`’s open branch segment (SETTLE Wait, `opened()`, `animateTo`) are included in the guard; timeout `snapTo(1f)` and make up for `opened()`, `openedCalled` is guaranteed to be exactly once; the behavior of closing the animation branch remains unchanged
- [x] 1.2 Confirm that side window `CapsuleOverlay` (constant `open = true`) automatically benefits from the same composable, no call point changes

## 2. Unit testing

- [x] 2.1 `OverlayMotionTest` supplements `runOverlayOpen` with four scenarios: normal completion without being cheated, reduceMotion returning directly, missing frame (`awaitCancellation`) timeout placement, slow motion magnification conversion (maximum magnification is cut off to 10 times)

## 3. Real machine forensics (Huawei Mate X2 / HarmonyOS 4.2)

- [ ] 3.1 Existing `CapsuleWindowDeviceTest.closedCardLeavesNoPixelsBehind` By modification (returning of frame) -**Blocked**: The facility is barrier-free instrumentation It's stuck.Binding Hang up, do not try again, restart solveable but PIN It's locked. adb The two equipment examples are not available; see also the details evidence.md
- [ ] 3.2 `CapsuleWindowDeviceTest` Added expanded geometry assertion: `capsule-card` node after clicking card, bounds left and left symmetry (the middle tolerance difference), not below the expected lower limit of the slot; real machine ran and left a screenshot - documented and compiled; this machine was blocked as above, pending implementation of equipment that is normally accessible
- [x] 3.3 Evidence dropped `evidence/`: timeline + screenshots (whether to release with PR is decided by the user) - Timeline and single test results have been dropped, real machine screenshots are not available because the use case cannot be executed.
- [x] 3.4 (discovered during implementation) Fixed the test infrastructure bug where `DeviceSupport.rebindAccessibility()` only recognizes the complete component name and does not match the short form written by the App itself (`PermissionCommands.accessibilityService`), causing rebinding to be skipped.

## 4. Construction and finishing

- [x] 4.1 `./gradlew :app:testDebugUnitTest` (full version) and `:app:assembleDebug` passed
- [x] 4.2 Submit (Chinese submission information), push fork, establish PR association #323, the first screen of the text gives actual measurement evidence; truthfully state that the original frame stop cannot be reproduced, and the guard is proven by single testing and code paths (PR #621)
