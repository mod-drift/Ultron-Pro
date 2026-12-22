## ADDED Requirements

### Requirement: The expansion animation reaches the final state within a limited time
Scramble-scramble expansion effect (card roll-out, window appearance)SHALL Reaching terminal within a limited time: animated value arrived 1, expand the callback completed. Frame clocks are down (waiting that frame's hanging starting does not return)MUST NOT Keeps the expansion in the middle or makes the rollout done back never execute.

#### Scenario: Expansion remains in place when frame stops
- **WHEN** The frame clock stalls during the floating layer expansion process (the suspension point of waiting frames will no longer be restored)
- **THEN** After exceeding the time limit converted by the animation duration and system animation speed magnification, the animation value directly returns to 1, and the expansion completion callback is called exactly once

#### Scenario: Normal expansion is not affected
- **WHEN** The frame clock is normal and the system is not slowing down.
- **THEN** The expansion animation will finish naturally according to the original duration, and the animation value reaches 1. The expansion completion callback will be called as usual before the animation starts, without any intervention.

#### Scenario: There is enough time for the system to slow down
- **WHEN** The system animation speed multiplier is greater than 1 (slow motion)
- **THEN** The pocket time limit is converted according to magnification (maximum magnification is calculated as 10 times), and the normal slow-motion expansion is not interrupted by the pocket

#### Scenario: Directly in position when turning off animation
- **WHEN** The system turns off animation (reduce motion)
- **THEN** Expand without playing animation, directly get into position and call the expansion completion callback without taking the timeout path

### Requirement: The card geometry of the expanded final state is complete
The visible status of SHALL after the card is completed is geometrically consistent with the design: the card is squared by the zoom slot, horizontally centered on the main screen, uncut or is semi-opened.

#### Scenario: After expansion, the card is completely centered
- **WHEN** Click on the card of the floating capsule in portrait mode on the main screen and the default zoom level and wait for the expansion to complete
- **THEN** The entire card area is within the screen, the left and right edges are generally symmetrical (centered), and the visible height is not less than the lower limit of the expected height of the gear.
