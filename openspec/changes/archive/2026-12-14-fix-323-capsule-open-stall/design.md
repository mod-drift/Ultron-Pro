## Context

`OverlayMotion``CapsuleCardContent.kt:272-314`)is the effect of the two float windows of the capsule: motion alone `graphicsLayer` Zoom/The path to be closed is reinforced by three rounds:`runOverlayClose` Use `withTimeoutOrNull((CARD_OUT_MS * scale) + CLOSE_GRACE_MS)` Bottom frame stop (MotionDurationScale Press maximum 10 After timeout `snapTo(0f)` + `closed()`; plus door dog (97053397) and the obscurity of the underlying image of the float after closing (ce037717. Expand the path ()`open = true` ) There's no timeout:

```kotlin
if (shown.value == 0f) repeat(SETTLE_FRAMES) { withFrameNanos { } }   // Frame Stop → Suspend permanently
opened()                                                                // cardOut=true、syncWindowVisibility
shown.animateTo(1f, tween(CARD_IN_MS, easing = UltronProMotion.Decelerate)) // Frame Stop → Card in the middle value
```

The card window. `onOpened` Backtrack. `cardOut` Set true♪ Side window ♪ `CapsuleOverlay` So stop drawing that capsule and sync the window visibility. The frame stops in SETTLE Phase → `opened()` Not implemented → Keep painting the capsules on the side.#323 "Standing ball behind." Window status stuck. opening;frame stops animateTo Phase → The card is parked. 0.6–1.0 between the scaling,`transformOrigin` Point to the side of the stop (symptoms: incomplete picture, right-handed down).`CapsuleOverlay`- Yes, I am. `open = true`♪ The same place ♪ SETTLE Wait for the same reason, and the frame stop will never show up.

It's a good opportunity to report. 30 Pro+ / HarmonyOS 4.2;local real-time Mate X2 / HarmonyOS 4.2 Same OS Family, which can be taken as evidence of conduct (repeated frame not required, state level code is available).

## Goals / Non-Goals

**Goals:**
- Anti-stuck when the expanded path and collapsed path are at the same level: Regardless of whether the frame clock is stopped or not, the open branch of `OverlayMotion` reaches the final state within a limited time (`shown = 1f`, `opened()` has been called).
- The branches with permanent openings to the side windows are also guarded.
- `OverlayMotionTest` mirrors four types of scenes (normal, animation off, missing frame timeout, slow motion magnification).
- Real machine forensics, folding the broken frames and returning + full geometry in the expanded state (full size, centered, no cropping).

**Non-Goals:**
- Docking/centering geometry algorithms (`CardDocking`, `CapsuleDocking`) are not changed.
- The existing protection of the collapsed path is not changed, and the window management (the semantics of `syncWindowVisibility`) is not changed.
- The government has not managed to deal with interactive competitions such as "user-point capsules during the closure of animation" (status quo behaviour remains).
- Do not open a case for #323 reporting other symptoms of the model (wireless debugging and reconnection).

## Decisions

1. ** mirror `runOverlayClose` for `runOverlayOpen`, instead of setting the entire `LaunchedEffect` timeout. **
   Put the side. `runOverlayClose(reduceMotion, animate)` A ready test mode already exists (`runTest` A direct checkup function,`awaitCancellation` The frame stops) and expands the side-script of this shape:`runOverlayOpen(reduceMotion, animate)` Internal `withTimeoutOrNull((CARD_IN_MS * scale) + OPEN_GRACE_MS)` "Strap it in."SETTLE Wait + `opened()` + `animateTo`* The whole period. Timeout returns falseIt's a good use for a change. `snapTo(1f)` Go down and make sure. `opened()` Only once. Alternative (overall) LaunchedEffect Set withTimeoutOrNull♪ Will put ♪ reduceMotion The branch is also involved and the amount of time-out is mixed with the management of the co-ordinated process, which is less measurable than the function.

2. **`opened()` "Perigramming before starting, and then "overtimed"snap The blogger says that the government is not going to make a difference.**
   The normal path order is the same (SETTLE → `opened()` → animateTo): `cardOut` position synchronizes with window visibility before the animation start, which is the same as the current situation. The timeout path starts with `snapTo(1f)` and then then supplements `opened()`: there is no next frame when the frame stops, the sequence affects the state - first, turn `shown` back to position, then the status machine is set and the back-up window is the direct end. Use a `var openedCalled` to ensure that no repetition (`syncWindowVisibility` non-sing from `onOpened` should occur only once).

3. ** timeout `CARD_IN_MS * scale + OPEN_GRACE_MS`, `OPEN_GRACE_MS` follows 500ms. **
   Expands animated 240 ms, equal to the 180 ms; grace is the same as slow-action system, `coerceAtMost(10f)`. The two path constants are named independently, not shared, and avoid subsequent unilateral adjustments.

4. ** side window branch reuses the same `runOverlayOpen`. **
   `CapsuleOverlay` It's... `OverlayMotion(open = true, …, onClosed = {})` Share with cards composableGuards are on the line. `OverlayMotion` The internal side benefits automatically and without changing the call point separately.snap Overhead) , acceptable — it should have been shown all the time.

5. ** real-time evidence is tested with existing pixels + Add geometrical assertion, without adding a new dependency. **
   `CapsuleWindowDeviceTest` Has passed ULTRON-PRO Self-accessible services for float nodes,`UiAutomation.takeScreenshot` Full pattern of the pixels. Expand geometrical assertion in the same mode: click the card and extract it from an accessible tree. `capsule-card` Nodes bounds, the assertion .a) Node within screen, left and right side symmetry (horizontally, tolerance difference by density Conversions”;bThis is a statement that is not only a matter of the right level of protection. #323 I'm sorry. 1 - I'll have a half-opener./"The government is not going to be able to stop the process."

## Risks / Trade-offs

- [On real devices, the expansion animation occasionally exceeds 240ms+500ms (heavy load) and is misjudged to time out] → The timeout is only `snapTo(1f)`. The final state is completely consistent with the natural end of the animation. The only difference that the user sees is that the animation jumps to full size; the state machine placement is the purpose.
- [`opened()` is called later on the timeout path than the normal path, and the side window is drawn a little longer] → Strictly better than the status quo (never dropped); 500ms-magnitude capsules show no functional impact.
- The value of the guards is supported by a single-measured `awaitCancellation` scene + status machine code path; the real-time evidence covers "recovering the normal roll-out of /" and "opening the final geometry correct" (the original frame is not recovered as it is actually stated in PR).
- [The geometrical assertion is fragile under the different zoom slots of /] The assertion is that only the default slot, the vertical main screen scene, is agreed to in the environment as tested by the existing equipment (`GestureTapTestActivity` + `CapsuleMode.Always`).

## Migration Plan

Single PR integration to main, no data migration; rollback = revert single submission.

## Open Questions

(N-Attendance parameters, call points, test shapes have been determined against the side of the collection
