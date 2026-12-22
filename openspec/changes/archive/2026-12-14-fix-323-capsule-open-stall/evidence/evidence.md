# fix-323-capsule-open-stall Evidence collection timeline (2026-11-14)

## Code and unit test (native)

- `OverlayMotionTest`: 8/8 passed (4 collapsed scenes are original, 4 expanded scenes are new this time:
  `reducedMotionSkipsTheOpenAnimation`、`normalAnimationFinishesBeforeOpenTimeout`、
  `missingFramesCannotKeepTheOverlayOpeningForever`、`openSystemSlowMotionGetsEnoughTimeToFinish`）。
  Outcome document: `overlay-motion-unit-tests.xml`.
- `./gradlew :app:testDebugUnitTest :core:test`: All passed (BUILD SUCCESSFUL).
- `./gradlew :app:compileDebugAndroidTestKotlin`, `:app:assembleDebug`: passed.

## Real machine (Huawei Mate X2 / TET-AN50 / HarmonyOS 4.2 / API 31, USB)

Target: Run `CapsuleWindowDeviceTest` (repeal the frame and add a new extended geometrical assertion). ** failed to implement and the environment was blocked, as recorded:

1. First `connectedDebugAndroidTest` (class filter CapsuleWindowDeviceTest): both examples are available
   `IllegalStateException: ULTRON-PRO accessibility service is not enabled` (DeviceSupport.kt:50) failed.
   In line with the DeviceSupport document: instrumentation starts to stop App, accessibility services are recorded as collapsed and no longer automatically re-locking, and the new instrumentation is not available
   The ‘Down and Back’ of `rebindAccessibility()` should be triggered by the ‘Down and Back’ re-locking’ of `rebindAccessibility()`.
2. Manual re-locking attempt (both invalid):
   - `settings put secure enabled_accessibility_services` write back - note the first mistake in writing the short form
     `com.wangzan101.ultronpro/.a11y.UltronProAccessibilityService`, then complete
     `com.wangzan101.ultronpro/com.wangzan101.ultronpro.a11y.UltronProAccessibilityService` (DeviceSupport matches the string in full form);
   - Take off → force-stop → put back; complete off/on cycle; extended interval (5s/15s) cycle;
   - Walk system setting UI (interception + visual model navigation): →  T  T KK1KT (status "service stopped")→
     "Use the ULTRON-PRO switch → to confirm whether the bullet window "does ULTRON-PRO allow access to the service?" →
3. The system has been in a state of `Bound services:{} / Binding services:{com.wangzan101.ultronpro/...UltronProAccessibilityService}`,
   `Crashed services:{}` is empty; App process survives (`dumpsys activity services` does not have the service ServiceRecord, but it is not a service)
   The binding never reached the application side) and logcat did not show signs of re-testing.
4. Means of recovery: Rebooting the approximate rate will clear the hanging-up, but this is a PIN lock and adb cannot be unbroken (AGENTS.md is known)
   Re-launching will lock up follow-up sessions and is not implemented.
5. Three running back during this period, connected testing, also failed to obtain examples at service() (environmental issues, not introduced by this change -
   The first failure occurred on a new package before any source code change was installed; the change did not touch the accessible / service path).
6. In the process, a test infrastructure bug (with PR): App own recovery logic
   (`core/device/shell/RecoveryPermissions.kt` `PermissionCommands.accessibilityService`) Write
   `enabled_accessibility_services` It's in short form.`Package Name/.a11y.UltronProAccessibilityService`) and
   `DeviceSupport.rebindAccessibility()` matches only the full string -- anything that App automatically fixes a running machine, and then the machine is a full-scale, and the machine is a full-time, complete, and it is a complete, complete, and complete, complete, and complete
   Retouching was also omitted silently (this is confirmed by the SPMN log; the maintainer also mentioned in 41468b39 that the pixel test is not yet in place
   The need for accessibility is now in operation”.
   The problem of hanging the machine is independent of the bug: after repair, the replacement cycle is valid, but the tie on the side of the system is still unclear
   The test still does not reach the conclusion.

The real machine does not have the environmental conditions to run the equipment (accessibility is tied to the death of a card after the stop of instrumentation, which is being suspended)
ROM does not retry again. Device testing (including new `openedCardReachesFullCenteredGeometry`) needs to be accessible and normal
Rebelled equipment for execution - upstream CI/ Maintainer Real Machine was running CapsuleWindowDeviceTest (512KT, a0c1ea33)
PR is clearly stated.

## Attachment: #323 Original symptom and code side alignment

- Reporter (Honor 30 Pro+ / HarmonyOS 4.2, v0.1.33–0.1.37): The software screen expanded by clicking the floating ball is incomplete (zoomed out, offset to the side);
  Point x right half; capsules hidden behind the card, and then it's back in the middle -- circle.
- Code alignment: `OverlayMotion` has a timeout when closing the path (`runOverlayClose`) + watchdog (97053397) + forced to be invisible after closing
  (ce037717)+Pixels Return; Expand Paths for `repeat(SETTLE_FRAMES){ withFrameNanos{} }` and `animateTo(1f)`
  No protection, frame stop or permanent card intermediate, and `opened()` (→`cardOut`, window visibility sync) does not perform and side window capsule continues to be painted
  — Three symptoms can be interpreted in a uniform manner by the "Rooming Card Middle" (post-departer zooming ≈ transformOrigin points to the middle scaling value of the stopover edge).
- This fix does not rely on recurrence: the guard is proved by the single test `awaitCancellation` (frame stop) scene, and the behavioral impact is only the snapTo(1f) after timeout,
  The finality is consistent with the natural completion of animation.
