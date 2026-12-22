## ADDED Requirements

### Requirement: The small window sound button can be switched in both directions.

The sound button for small windows is open, MUST is simultaneously taking the direction of "Recovering the sound" and "Silence Up": target App has been restored to the user and press it again to remain silent (following the task silent account and returning it as usual); otherwise, the sound is restored (main status quotient behaviour). The icons and the text file MUST follow the real state: The silent voice has been restored, and the sound is not restored.

#### Scenario: Press again after recovery to go back silently
- **WHEN** The target app whose task is automatically muted has its sound restored from the small window by the user, and the user presses the sound button again
- **THEN** that App is being silenced again, button back to "Recovering sound"

#### Scenario: The ending is still restored after resting for a while
- **WHEN** The user mutes the restored sound, and the task ends normally.
- **THEN** The unified restore at the end restores the sound of the App to the original mode before the mission started.

#### Scenario: If re-quieting fails, you can try again.
- **WHEN** Pressed "Silence" but silent operation failed (e. g. shell not available for now)
- **THEN** buttons remain silent, press again to try again, and the end of the task is closed without prejudice

#### Scenario: The takeover path can also be switched
- **WHEN** is in "put to user" take-over, and the user presses again after recovery of sound from the small window
- **THEN** The taken over App is also silenced, and the button status is consistent with the virtual screen path

#### Scenario: Status is displayed truthfully
- **WHEN** The sound of the current target app in the small window has not been restored by the user (including never muted or automatically muted)
- **THEN** button displays "Recovering sound" consistent with the change; press it and flip it to "quiet"
