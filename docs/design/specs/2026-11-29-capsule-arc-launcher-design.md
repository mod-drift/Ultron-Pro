# Suspension Capsule: Click to open a circle of fan-shaped entrances, which will remind you of emergencies.

Date: 2026-11-29. Prototype: `docs/design/prototypes/2026-11-29-capsule-launcher.html` (see A sector)

## Why

Now the capsule is a chat card: the top sentence, the next entry box, and the other thing you want to do is to recognize the little text link in the card. Users think the style is out of date. The capsule is a ULTRON-PRO, which is a ** shortcut to other App: a little bit, the usual thing is put on the side, and it can be reached at a moment; it is not an entry point, but a reminder, and it is taken directly.

You have consulted the fork (yangzhanyu1994/ULTRON-PRO) quarter-round menu: yes, but there are buttons over and over, and then roll back, and each button has a floating window that is at great risk on the barrier-free float. We use only the shape of "flank" to get access and to make our own decisions.

## What it looks like now (confirmed by reading the code)

- The capsules and cards are both floating windows (`cap/phone/a11y/OverlayHost`) with accessible services, without the permission to "show the upper layers of other applications"; and the `CapsuleController` piped two windows: the capsule itself, and the `panelWindow` (card).
- Gestures (`CapsuleGestures.kt`, DoubleTap.kt, the latter has been deleted with this design):
  - Click: Click when the time limit is double-clicked and then `expand()` expands the card. Free cards are free, and alarms are marked with an ablaze before today 's alarm dialogue.
  - Double-click: `previewScreen()` Take a screenshot of the current screen and put it into the card preview, and ask this screen.
  - Long press: Press and hold to speak (`CapsuleTalkOps.beginTalk`), release to speak.
- Urgent matter: `CapsuleKind.needsYou` (to take over, to confirm, to answer, to move your hand), when the capsule turns orange and expands into a line of words (pill), click it to expand the card, and the card contains that thing.
- Actions already in the card: voice call (`voiceChat`), hidden capsule (`hideCapsule`, which is equivalent to setting the capsule mode to off, and how to retrieve it by playing a sentence).
- "A common task" in `settings/RecommendedTasks.kt` (`RecommendedTaskStore`): a header, a hint, can be taken with a field (`fillIn`).

## Goal/Do Not Do/Anti-Goal

Objective
- Click the capsule to fan out a circle of entrances, and click again to get what you want to do.
- When something urgent happens, the capsule is a direct reminder; click it to deal with the matter without going through the fan.
- When the mission is running or just finished, there's an extra "/ to see the results" in the fan, and there's no need to find another.
- Entrances can be changed and sorted in settings.

Do not do
- B welt vertical arrangement, C small panel: the user has selected A, no switch is left without doing it.
- The appearance and logic of the cards themselves (chat cards, progress cards, result cards, takeover bars) remain unchanged; the fan shape just changes its way in.
- The forked animated sphere (CapsuleOrb) and task edge light (TaskEdgeLight) are not moved.
- Do not add permissions, do not "show other applications uppermost"

Counter-target
- Sector buttons are pressed against each other, tap into the app below, or cut off at the edge of the screen.
- When there is an emergency, it will be covered by a fan or you have to click more to see it.
- Clicking on capsules is noticeably slower than now.
- Users cannot find the capsule after it is hidden.
- Existing abilities disappear: ask this screen, press and hold to talk, voice call, hide, everything you could do before can still be done after upgrading.

## Plan comparison

A. ** (use, user selected) **: The entrance is on the side of the capsule, rowed in arc, the icon is on the arc, the text label is on the inside of the screen. The most like "Spring out of the capsule" with a good one-hand thumb; the price is to stretch the entrance at a time and temporarily cover a piece of the screen.

B. sideding: The entrance is lined up by the capsule. It's more tight, but it looks like a normal menu, and the user feels wrong. It's not working.

C. panel: Click on a small card with a grid. Similar to the one that is now used, it's called "old." Not used.

This is compared to the above: one floating window per button (the fork approach) - multiple windows, layers and touch ducts, where fork has had problems. Do not apply; see window below.

## Design (determined part)

**Entrance (after clicking on the capsule, from top to bottom)**

| Location | The entrance | When? | Where are you going? |
|---|---|---|---|
| 1 | Status: Check the progress. 3/7 /. Check the results | There's a job running or just finished, and it's still there | The card that the microscope will now be active |
| 2 | Ask this screen (most prominent) | Always | Now double-click the thing: put the screen in the card preview, wait for what you want to ask |
| 3 | Talk | Always (speaks are not displayed when not required) | Start with a click, start with a word of automatic dispatch |
| 4 | Typing | Always | Now click the open card and enter the box to get the focus |
| 5 | Common Tasks | Always | A small list of commonly used tasks; no points to be filled out directly, and those to be filled in first in the card |
| 6 | Hide (lightest colour) | Always | `hideCapsule`: Set the capsule mode to close, prompt to retrieve from the shortcut disk or settings |

- 2-5 is "Fix fixed" and can be changed in settings (see below); 1 and 6 cannot be replaced.
- ** fixes four (user-decided) **s: No task is going on, the conversation followed by the empty card. With a mission (run, wait, etc.), ** opens a new ** dialogue, which is taking place at the same time as the mission, without plugging in or interrupting it; the task only goes through the state entrance. Can the new conversation move the phone immediately, following the rules of the cell seat (`docs/design/specs/2026-11-28-phone-seats-design.md`). The same is true of the "a common task" that was replaced in the settings.
- "Typ" opens a chat card, never the one on the back page (that one does not enter a box).
- When there are several things in the status entry at the same time, only the one the capsule is talking about at the moment (the one selected by `CapsuleModel`) is displayed, which is consistent with what you see when you click on the capsule now.
- The state entrance is expressed as the capsule looks like at the moment (my judgment: during the review, it was pointed out that each existing state must have a way out, and the number of sectors should not exceed 6):
  - Running and other conditions (`Running`, `Held`): check the progress · 〈task name〉.
  - Done, Not Done, Stopped (`Done`, `Failed`, `Cancelled`): View the result · 〈Task Name〉 · 〈Done/Not Done/Stopped〉.
  - The background web page is running (`KeptPage`): View the background web page.
  - There are reminders (notices)`Notice`: Look at the alarm. · N Line. It's the way to go: write in today's reminder dialogue and open it.
  - Neither: Not displayed.
- The text follows the App language and follows the existing translation process.

**Urgent**
- `needsYou` time capsule changes into a reminder (orange, one line of text) as it looks now. At this time, click it to directly expand the card of that matter without making a fan shape.
- An emergency occurs when the fan is open: when the fan is closed, the capsule becomes a reminder.

**gesture**
- Single click: Expand the fan immediately without waiting for the double-click time limit; when the fan is open, click on the capsule or outside to close it.
- **Double-click to remove (user determined)**: Ask this screen to be changed to click in the sector after clicking. Remove DoubleTap along with its wait.
- Long press: Press and hold to speak, the same as now (it can be turned off in the settings, and long press will do nothing).
- Dragging, edge semicircle, full screen hiding, quick settings tile: the behavior remains unchanged. When welding the semicircle, the first click will still only restore the complete capsule.

**Fan-shaped appearance**
- Follow which way the capsule stops: Expand it to the left when it stops on the right side, and mirror when it stops on the left side.
- When the capsule is close to the top or bottom of the screen, the entire arc moves into the screen to ensure that every button is within the screen and does not press the status bar and navigation bar.
- The arc lengths are different when there are 5 and 6 entrances (5 in the prototype have a radius of 124 and a span of 150°, and 6 have a radius of 165 and a span of 160°, converted by dp); there is no overlap between buttons, labels and adjacent buttons.
- When the fan is expanded, the capsule itself moves out of the way (fade out). The same is true when clicking on the entrance to open the card. The capsule comes back after the card is folded.
- There is no mask on the back, and the App below is still visible; there is a short animation effect when expanding/folding, reducing the dynamic effect that appears directly when it is opened.
- Both dark and light colors must be visible (buttons have their own background color, regardless of the content below).

**Window**
- The fan shape is drawn in one floating layer window, not one for each button. The window only covers the area where the fan is located; clicking outside the button in this area will collapse the fan in the same way as clicking outside, and this click will not be passed to the following App.
- The lower sector of screen reading (TalkBack) is a set of buttons, which are read in order from top to bottom. Each button reads the full text of the label (including the task name and progress of the status entry).

**Settings › Suspension Capsule › Entrance after clicking on the capsule** (Add a new page)
- There are four fixed ones that can be dragged and sorted, and each one can be replaced by one of the candidates: new conversation, voice call, teaching ULTRON-PRO, opening ULTRON-PRO, a certain common task (send that one directly).
- The status portal and the hidden entry are marked as "Autonomous" and cannot be replaced or deleted.
- Switches "Long by capsules," default.

## Leave it to implementers

- The fan-shaped motion curve, duration, and specific sizes of buttons and labels are based on ULTRON-PRO’s existing design.
- The sector window is open using the existing `panelWindow` or a separate section, which is coded, provided that the two above windows are met.
- Whether the small list of common tasks uses cards or small pop-up layers next to the fan shape is determined according to the implementation cost, and the appearance refers to the prototype.
- The status entry numbers (3/7) show what they can get from the existing `CapsuleRun`, and if they don't, just say "Look at the progress, the mission name."

## Acceptance

- Unit test: How to spell the entrance list (with or without tasks, running/finishing, voice off, changing entrances), not opening the fan when there is an emergency, and closing the fan when there is an emergency.
- Real phone: left and right sides, top/middle/bottom of the screen, 5 and 6 entrances, dark and light colors, TalkBack, reduce dynamic effects; click on each entry to enter the right one; click on the fan-shaped blank space to close it and do not click on the app below; after hiding, it can be retrieved from the tiles and settings.
