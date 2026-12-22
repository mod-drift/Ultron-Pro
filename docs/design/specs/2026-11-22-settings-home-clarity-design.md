# Set up streamlined design of homepage information

## Goals and reasons

Sets the first page to only take the portal navigation and current status display, and reduces the repetition of the title, the list of the subheadings of the details page, and avoids the text-swinging and line-bullying. Users have confirmed the direction of the first page in local demo.

## Scope

- Change only the entry to set the front page and the " Everything's Ready" success card.
- Removes static subheadings from the front page of the 16 entry; the success status card does not show "Model configured. Cell phone operation available".
- Retain all entries, groups, icons, click callbacks, switches, status capsules, end-of-line dynamic values and version numbers.
- Exception status cards continue to display specific issues, handling instructions, and repair buttons.

## non-target

- Do not modify task running, advanced and other secondary and tertiary pages.
- Does not change the shared interface or default styles of list rows, status cards.
- String resources are not deleted; the same copy may still be used by other pages.
- No adjustments to navigation structure, font size, spacing, colors or icons.

## Implementation method

The list line calls on the first page omits static subtitle, rather than hides subheadings across the board. The " Everything Ready " status card only sends empty subheadings without problems; there are problems with keeping the current StatusCopy.banner content. This limits changes to the front page without affecting other callers.

## Verify

Add a new Compose test that covers all available entry points on the first page, asserting that static subheadings are missing; the existing tests continue to verify dynamic status, navigation, switches and abnormally repaired tips. Run `SettingsScreenTest` real-time target testing and check the final diff to confirm that there are no secondary, tertiary page changes.
