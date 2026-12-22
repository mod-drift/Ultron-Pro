## Why

#323Glory 30 Pro+ / HarmonyOS 4.2: The card with a spot-suspending ball is in half-open -- the image is narrow, the image is sidelined ( "the software image open is not full screen"); the top right corner is a point ×The whole thing was shrunk to the edge of the dock, and half of it was left on the screen; the capsule was painted behind the card, and it was in the middle of the day. Three signs were revolving.v0.1.37 The reporter's rechecking is still in progress.`runOverlayClose` Timeout.97053397 The doorman, the dog.ce037717 Forced invisible after closing + PHYLINE CALMING TRANSITION )**The path of the spread is completely without any kind of guard.**`OverlayMotion` Lee. `repeat(SETTLE_FRAMES) { withFrameNanos {} }` and `animateTo(1f)` They are on the clock, and the layer is set up once it has not been set.`opened()` Not implemented,`cardOut` Unplaced (continues on the side of the capsule) The window visibility machine is stuck. opening, the card stops at the mid-scaling value.

## What Changes

- Add and collapse symmetrical frame stop guards to the expansion path of `OverlayMotion` `runOverlayOpen`: press `MotionDurationScale` to convert the timeout, use `snapTo(1f)` when the frame is stopped, and adjust `opened()` to ensure that the state machine (`cardOut`, `syncWindowVisibility`) can always be in place.
- The same `SETTLE_FRAMES` wait for the side window (`CapsuleOverlay`, constant `open = true`) is also included in the guard: the capsule will not be frame-stopped and never appear.
- Single test image `OverlayMotionTest`: four types of scenarios: normal animation, off animation, missing frame timeout, and system slow motion magnification.
- Real machine (Huawei Mate X2 / HarmonyOS 4.2, the same OS family as the reporting machine): Run the existing `CapsuleWindowDeviceTest.closedCardLeavesNoPixelsBehind` (return after closing the remaining frames), and add a new expanded state geometry assertion - the visible size of the card reaches the full size of the zoom gear, is horizontally centered, and has no edge cropping (section #323 point 1).

## Capabilities

### New Capabilities
- `capsule-overlay-motion`: Frame stop protection for the dynamic effect of the floating capsule floating layer (card expansion/folding, side window appearance) - both expansion and folding paths must reach the final state within a limited time, and the frame clock stop cannot jam the state machine in the middle.

### Modified Capabilities

(N-`openspec/specs/` does not have master specifications, and this change sets the specifications for this capability for the first time

## Impact

- `app/src/main/java/com/wangzan101/ultronpro/capsule/CapsuleCardContent.kt` (`OverlayMotion`, new `runOverlayOpen`)
- `app/src/test/java/com/wangzan101/ultronpro/capsule/OverlayMotionTest.kt` (new use case)
- `app/src/androidTest/java/com/wangzan101/ultronpro/capsule/CapsuleWindowDeviceTest.kt` (new expanded state geometry assertion; used for real machine forensics)
- Do not change the docking geometry, and do not change `CardDocking`/`CapsuleDocking`. They are pure functions and do not involve other floating layer behaviors.
