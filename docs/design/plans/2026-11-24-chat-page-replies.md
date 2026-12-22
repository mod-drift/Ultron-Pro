# Chat page reply revision implementation plan

Prototype: `docs/design/prototypes/2026-11-24-chat-page-hifi.html` (user 11-24 accredited).

Target: Several responses after a sentence (compassion, outcome, old-style) are drawn into the same gray piece, with the results written; the work being done is not accompanied by a card into a conversation, but by a progress sheet above the input box; you are asked to have a question card in the conversation; the virtual window is sent to the front desk.

## Several items set by users

- The small window blocks the problem card: maintain the status quo (can be dragged and closed).
- The result is not to leave "see the process" below; it goes from the top right corner to the "what's going on in this conversation."
- Two things are shown on the screen at the same time: the small window shows the latest one; when more than one thing is being processed, the small window says which thing it is, and only one thing is not written.
- The top right corner, the Zen, also has a "Cell Settings" (the entrances in the settings are left).

## A reply looks like (`chat/ui`)

1. Front desk replies (`DeskReply`), reporting lines, old answers (`StatusCard` completed) are all provided with the same grey block: `colors.answer` + `UltronProShapes.AnswerBubble`, text complete Markdown; short typed width, long sheeted.
2. Remove the "ULTRON-PRO" (`TurnMeta`) and the "`ReplyActions`" button from the answer head; long-term, same-sex (copying, quoting, selecting text, branching).
3. The following responses to the same sentence are at 8; the middle line of time (Today, "14:02", and earlier, "21:30" / date yesterday) when two rounds were separated by 5 minutes or more.

## B Write the results in full and avoid paraphrasing at the front desk

1. `DeskEvent.Succeeded.answer` is not cut off; the one that is shown to the front desk model (`DESK_RESULT_MAX_CHARS`).
2. When the chat pages are open, the results are done without a front-office model, and are written in the original line (`desk_report`). The failure is still being done by the front-office (cause + next). If you do not say another word, the conversation is a problem card.
3. The bottom of the page when it is not available (`DeskNotifier`): no more writing in the conversation, no more progress, no more processing; written in the original language, no reason for writing; and the notification as it is.
4. `front_desk.md`: The word "one or two" is no longer limited to typing chats: answers to questions that can be answered directly are complete; short voice is run by `SPOKEN_STYLE`.

## C Progress bar and question card

1. `DeskTaskView` plus: `goal` (to be given to the background), `startedAt`, `steps` (at each step + time, maximum of `DESK_STEPS_MAX`), `need` (to ask what, options, what you want to do), `updatedAt`. The clock is injected by `FrontDesk`. `recent` left to the phone page.
2. `DeskTray` is changed to a prototype: close a line (state point, name, step at this point, time, `+N`, arrow); expand a single piece (name, stage capsule, original words, vertical steps and time; stop) "see details of the process ›" at the bottom.
3. `DeskTaskCard` is not drawn in the conversation. Each `NeedCard` that you have to handle is at the end of the conversation: you have to choose (question + option, click a direct answer to this) or you have to take over the / confirmation ( "Go deal with" the conversation, "Stop this."

## D The matter between the small window and the front desk

The front desk session is not part of a mission: take the last thing that's moved in the case of a case (in which / wants you to handle) and get the service to show it (in exchange), and the small window paints green / oranges by its stage; more than one is writing a name on a small window at the time of the meeting. Zoom in, closes it to the page and separates it by case.

## E Upper right corner ⋯

The top right-hand corner of the chat page is replaced by a pen to the ⋯: new conversation, call log (one click to the beginning of the line), this conversation (lists every item that has been sent by the front desk, points into its running records, does not enter it), calls settings. The call page is removed ⋯ (phones are from the chat page).

## F Ending

12 string; `./gradlew :core:test :app:testDebugUnitTest --continue`, `:app:compileDebugAndroidTestKotlin`; update instructions for front desk, chat pages in `docs/dev`; real opportunity only shows a harmless life; submit to main without pushing.
