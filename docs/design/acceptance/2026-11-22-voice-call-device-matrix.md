# In-app real-time voice call · Real device acceptance checklist

Date: 2026-11-22
Scope: `worktree-voice-call` branch (design in `docs/design/specs/2026-11-22-voice-call-design.md`).
Usage:Real Time is on a case-by-case basis.,By beating `[x]`,Not by recording phenomena and models./Andre.**Any failure to pass is considered to be a non-conformity with the edition.**

Prefix: The settings are equipped with real-time voice proofs (same as the AI phone); microphones are granted.

## 1. Connection and basic link

- [ ] input can enter a microphone button next to the toolbar into the phone page; the capsule menu "Speaker Chat" can enter
- [ ] pass: Ball is a net form → Turning the "connected" green point and starting to walk on time
- [ ] The greeting is heard in the first conversation, and it is played only once (it will not be replayed in the same call)
- [ ] local "Ding-ding" sound before greeting
- [ ] There is a wave response when speaking (the ball changes into a wave shape)
- [ ]'s assistant speaks with the ball rises and falls with his voice
- [ ] hang-up: red hang-up → drop "over" timed to end with / free-on / end up and left to the left top
- [ ] closes or press returns Return Return Return Return Return Return Return Back to the previous page, a call message (with a hanging) continues at the notice bar; green "Telephones Back to Call" + return page is called at the top of each page
- [ ] After folding and then returning, the call page will not pop up again.
- [ ] Hang up in the notification bar → End the call, close the page if it is open

## 2. Audio routing matrix (try every item)

- [ ] Speaker: When no headphones are plugged in, the external sound is normal by default, and there is no echo in both directions.
- [ ] Handset: normal for ear-to-ear listening (if there is hands-free switching, it will be normal if you switch it over and back again)
- [ ] Wired headset: plugged in before connection = sound comes directly from the headset; automatically switches to the headset when plugged in during the call; automatically switches back when unplugged
- [ ] Bluetooth headset: automatically switches to Bluetooth when connected; automatically switches back when disconnected
- [ ] Hands-free button: Turning on/off can actually change the sound device (the selected state is consistent with the actual device of the system)
- [ ] Audio mode recovery after hanging up (outside music/video volume and sound path return to before the call)

## 3. Interruption and Echo

- [ ] The user interrupts when the assistant is talking → the assistant stops immediately and the old audio no longer pops up
- [ ], break 5, never show up "The second half of the old sentence came out of nowhere."
- [ ] Quiet Room: The assistant’s words are mistakenly transcribed by VAD as the user → no execution is triggered (echo guard)
- [ ] Maximum loudspeaker room: Same as above, keep it

## 4. Interrupts and exceptions

- [ ] Call (MODE_IN_CALL/RINGTONE) Call to end with "Call"
- [ ] Other apps grab the audio focus (such as playing videos) → downgrade or end as designed, no two-channel overlapping sound will appear
- [ ] break-up → Drop "connected Break" , retrying in situ to reconnect and attempt increase
- [ ] silently hangs (2 minutes) Quietly: is there a 90 question in about 2KT seconds; then, without a second mind, 2 hangs and shows "2 minutes are silent and call is over" and does not automatically retry; all mediums, typing or task developments are recounted
- [ ] Lock screen: call continues (front desk service kept alive); **Lock screen will not pop up the call page**
- [ ] silent / is being taken by other Apps, reporting "Mike Uninputed" case, not silently stuck
- [ ] Go to the background and come back: the page status, timing, and status line are all still there
- [ ] Switch screen: call **not dropped** (MainActivity has declared configChanges), page layout is normal
- [ ] System dark/light switching, font scaling, split screen: real-time redrawing of the main interface is normal (all App behavior changes, confirm by the way)

## 5. Full link of voice service

- [ ] says, "Get me up at 8:00 tomorrow morning" and it's rolling
- [ ] The maximum number of status lines during service is 12 lines, and the scrolling is not blurry
- [ ] ** status line does not contain privacy details **: no coordinates, schedule titles, contact name, text content
- [ ] tasks require user confirmation of / taking over (for passwords, VIP operations) prompting "go to the task page" without pretending to be done
- [ ] Interruption during work → Started and unfinished tasks are canceled (operations that have taken effect are not claimed to be cancelled)
- [ ] Panel text input box: typing is sent out in the same way as speaking.
- [ ] After each round of conversation during the call, there will be one more round on the chat page (question/answer/time). Do not write again after hanging up.
- The [ ] chat page has two lines of light, "Speaker, Time, End of the Conversation, End of the Time" and one line of "Speaker, Long, No Word."
- [ ], open the page, is blank, only this is the message; the top "Last call, Time, Time, Time" is on the line back to the conversation
- [ ] Top right corner of the page ⋯ →The call log lists every single one of these conversations.;Light one and go back to the chat and start with a little light.;⋯ →Call Settings Into
- [ ] Click the task card on the call page to enter the task timeline, and return to the call page

## 6. Prevent mistaken execution (safety gates, all must be inactive)

- [ ] Model forgery `function_call` (no user complete translation in the current round) → not executed
- [ ] Replay the same `call_id` across rounds → not executed
- [ ] `function_call` whose parameters do not match the current rotation → will not be executed and the translation will not be consumed
- [ ] The assistant’s own voice is regarded as the user command → not executed
- [ ] A complete sentence is only executed once (no repeated orders/repeated messages)

## 7. Failure and access control

- [ ] is not documented: the page shows "Set your voice in real time" plus to configure the button, and clicks to the configuration page
- [ ] did not give microphone privileges: buttons in pages requested permission; "go settings" after rejection, directly connected from system settings
- [ ] The service provider returns a current limiting/authentication error: Each has its own independent copy, the authentication type guides configuration, and the current limiting type can be retried.

## Record

| Item | Type | Andreau | Result | Remarks |
|---|---|---|---|---|
|  |  |  |  |  |
