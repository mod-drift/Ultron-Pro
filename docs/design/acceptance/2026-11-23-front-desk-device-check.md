# Front desk (chat/voice call/AI phone)·Real machine acceptance record

Date: 2026-11-23
Scope:`front-desk` Branch(See you at the design. `docs/design/specs/2026-11-23-front-desk-design.md`,See you at the plan. `docs/design/plans/2026-11-23-front-desk.md` Task 11)。
Usage: The machine runs automatically by `LiveRunTest#runDesk`, and then it hits `[x]`; the key to call is the "True-to-Purpose" sign, which is asked to call, and writes the steps left to the owner. ** counts any failure to pass as a negative. ** does not meet the test

Test environment: Anjo 14 test machine; perf package (unable to debug and pre-compilate as in the release version: `./gradlew :app:assemblePerf` → `adb install -r` → `adb shell cmd package compile -f -m speed com.wangzan101.ultronpro`). The front and backstage tasks are based on a master model (set by light models as "to the main model") that is already installed on the mobile phone; mission parallel switches, so the parallel cap is 1.

Security constraints: Only harmless, revocable work on the machine (opening pages, checking weather, opening calculators for a glance); no message, no call to the real person, no payment, no deletion, no change in the account number and system set-up.

## How to run

```bash
# test kit ( will not use connectedAndroidTest: to unload App and clear the owner's data )
./gradlew :app:assembleDebugAndroidTest
adb install -r -t app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk

# A scenario: DeskScript steps are separated by ||
#   say:<Word>        Type-Searching on Chat Page,When the front desk is finished with the wheel.
#   wait:running|queued|needsyou|idle|tasks=N|report
# home Exit to the desktop (subsequent reporting should be thorough: write back session + notification)
#   sleep:<sec> / notifications
adb shell am instrument -w -r -e class com.wangzan101.ultronpro.acceptance.LiveRunTest#runDesk \
  -e deskRun desk-chat -e deskWaitSec 240 [-e deskParallelMax 1] \
  -e deskScript "'say:...||wait:running||...'" \
  com.wangzan101.ultronpro.test/androidx.test.runner.AndroidJUnitRunner
# Result: result.txt, log.txt, screenshots of each step under the App external file directory acceptance/<deskRun>/ step-NN.png
```

Each of the cycles in `result.txt` (send to the first word), `firstTaskMs` (send to first dispatch), answer, which, which, which, and which tools, small labels are sent; `saved*` is the wheel that is saved by this session (the report that is returned in the pocket is `desk_report`).

## 1. Chat page

- [x] assigns a job to start App ( "Open the system settings, tell me what the 2 menu items are before setting the front page"): answer the desk, hang up the taskcard, the card is in operation
  - Opening time: The order dispatching round is 2.4–3.4 s (2.5 s for this item; 4.3 s for the previous time). The design goal is that the text is opened within 1–2 seconds (target value, not a hard threshold). **The order dispatching round is exceeded**: The front-end model first calls the order dispatching tool, gets the result, and then prints the text. This round trip takes about 1.6–2.5 s on the current main model. The round of only replying but not placing orders is 1.2–2.1 s, which is within the target.
  - ** passes (accepted) **. Send a single round opening beyond the target and accept it by target value rather than threshold. See `Issues found' 4.
- [x] mission asks for a connection while running ("How about today's weather in Beijing?"): "Leave in line for /" and "Leave in line for 1"
- [x] asks "Where did that go?": Front desk answer by taskboard (/ weather row 1 in reading). ** has no call to any tool **
- [x] says "to 3": "The one where the backup is running, the small label above the reply "added to "See the first two of the setup page"; the task ends with a return to 3
  - Notes:The word for the small label is "added."<Mission Title>」」,The plan says "accompanied.",The meaning is the same.
- [x] Two at the same time.(Parallel ceiling 1,`deskParallelMax=1`):The second one shows "Call in line." · I'm sorry. 1 "One.",The receptionist says, "Wait in the first position.";The second one starts automatically after the first one.,Both.
- [x] answers ("Show me a little tool with a cell phone, which one to open, start with and ask me."): "Do you want to handle the card," the front desk asks in a chat, "Do you want to open which?"; back to the counter behind the "calculator" and forward to the task ("The small label has been answered"), the task is to turn the calculator on and return
- [x] The task is completed when the page is no longer available (return to the desktop): report write back session (save as `desk_report` in one line) concurrent notification (Ruling H)
- Only one notification for each ** job is given when the ** page is not in place, and the ** is not notified for the start of the queue ( "started" only to return the session) and the text of the notification is pure text, without `**` or something (see "Is found" for 2, 3; re-check desk-notify3 as measured by running judgement)
- In-situ stop-and-see the user (ibid., "Recovery"), send back to the desktop: only the "needs your answer" message in the notice bar (with the reply box and the "Calcator" "Clock" button) and only the desk question returns (`desk_report`, "Question:..."), and ** does not have a second notification to ** (see "Question found" 6, recheck desk-ask-away)
- [x] Reconfirmation: The moment the mission was dispatched, the service was not taken over, the cards were not in line, nor were the "still in line" (see "Is there a Problem" 1)

## 2. Voice call · Standard mode (listen → think → speak)

**Waiting for real machine (the owner needs to be present to speak). ** It is impossible to speak for the owner on a real machine; the following links have been covered by the single test (`VoiceDeskBridgeTest`: dispatch orders and return immediately, two things run at the same time, when the background wants to answer, ask and forward it in the call, the final state is only said once, and handed to the back after hanging up; `CascadeVoiceSessionTest`, `VoiceCallSessionTest`: interrupting only interrupts the playback; the interface is provided by `VoiceCallPageTest` 12/12 Tested on a real machine).

Steps:
1. First, select the "standards" (listen, think, say the selected models) in the "Setting the Zip-Stamp Model, Zip-Speech, Zip-Speech-Speech" and then enter the phone pages from the phone buttons on the chat pages, and then wait for the "connected" to the phone.
2. The blogger says, "Open the settings to see the Android version."
   - [ ] The front desk will speak within 2-3 seconds and say that it has been dispatched; a task card will appear on the call page.
3. The mission went on to say, "How is the weather today in Beijing?"
   - [ ] The front desk responded as usual (sent the second item or said it was checking), without getting stuck or waiting for the first item.
4. The blogger says that the government is not going to allow the government to take a stand on the issue.
   - [ ] The front desk immediately stopped broadcasting; both tasks were **not canceled** (cards are still being processed).
5. Wait till the mission is completed.
   - [ ] As a result, I only said it once during the call.
6. Send another one (such as "open the calculator for a look") and hang up immediately after that.
   - [ ] The task continues after hanging up; after completion, the result is written back to the session that initiated the call (`desk_report` line), and a notification is received.

## 3. Voice call · Real-time mode (when real-time configuration is available)

** is on the live voice (need to have the owner present to open the phone) The ** step is exactly the same as Section II, except that the 1 step is changed to "real time (higher)" in the "Setting the Zodiac Model, Zoan, Zoan, Zo, Zo, Zo, Zo, Zo. See another (Ruling P): Real time protocol takes back results when no hint is entered by the Model Recall Tool -
- [ ] When the background wants to answer, the model asks it in the call; after the host answers, the task can be continued in time (note the approximate number of seconds from the answer to the task continuation).
- Passed: Every item in steps 2-6 of Section 2 is true in real-time mode, and in the above step, the model asked a question, and the task continued after the host answered (the seconds are recorded as actual).

## 4. AI phone

** is waiting for the truth (needs the owner to be present; no real number). ** automatically receives and receives no calls or answers to any real call. The link is individually covered: `PhoneDeskTest` (opening only ask_owner, returning immediately, returning the host to prompt the model instead of word-for-word, withdrawing the call after call, returning the next call when no hint is entered, etc.) and `OwnerQuestionsTest` (please enter the host 's message, reply to the reply box, only answer at the time of notification).

Steps (a second phone of the owner or a trusted acquaintance is required as the "other side"):
1. The second cell phone (or let it in) was called by a AI phone and the "other" asked a question that only the owner could take the advice, such as "Is it convenient tomorrow at 3 p.m.?"
   - [ ] The owner received a notification with a reply box on his mobile phone, and the original text of the question was in it; this request for instructions was also included in the corresponding conversation.
2. In the response box of the notification, return "facilitation".
   - [ ] During the call, ULTRON-PRO uses its own words to tell the other party (not reading it word for word), and the other party can hear it.
3. And back in the session.
   - [ ] Requests that have already been answered will no longer be forwarded again.
4. Let the "other" ask another question (such as "What day after?") that the owner will not return and will hang up.
   - [ ] The notification for the second request for instructions will pop up as usual (the first one that has been answered will no longer remain in the notification bar).
   - This unresponsive request after [ ] has been suspended was revoked: its notice disappeared and the line in the session "The call is over and the question is withdrawn without going back"; then the reply in the session will not be forwarded to any call.

## 5. Smoke subset

The plan says that the agreement for the name "release-smoke-test" cannot be found in the warehouse; running according to the existing smoke-smoke collection `eval-smoke`:

- [x] 2/2 completed (`smoke-settings-version`, `smoke-impossible-menu` all ended as expected), no new failures; false success 0.

## Issues found

1. **(Fixed)The mission just started with a line.,The front desk said, "We're still waiting."** The status of mission service before taking over is `Idle`,The task panel. `Idle` You'll be in line.;The result of the billing is "starting." The card will flash "in line.",The front desk also said, "The mission is still in line," when it comes to the board.:`FrontDesk` Update taskboard,`Idle` And the port says it's not in the line of departure.(`queuePosition == null`)It's...,I'm doing it.;That's a long line.(Port is in position.)Same as usual. Single-scale measurements. `FrontDeskTest.startingTaskIsNotShownAsQueued` / `idleTaskWithAQueuePositionIsQueued`
2. The ** page is not available and receives two notifications for the same job, and the line starts with a "started." The ** front desk is the only sound that it is running with:
   - Only one desk is running the ** this time, and the mission will not be "work done" when `DeskRegistry.reportsEnding` is going to say the end. The task is not done by the name of `DeskRegistry.reportsEnding`: the port that identifies it by the number of the operation (`followedTaskOf`), and then the user cancels the front desk without saying (`ReportPolicy.saysEnding`), and the task is done. The task service is asked by the word `UltronProApp.deskReportsEnding`, and the task package does not refer to the front desk.
   - In other cases, tasks are still sent by yourself: another task that is opened by typing directly after the end of the sub-session, the result of the supplement after the process is gone (`restored`), the foreground session has been deleted, and it is not a task sent by the front desk.
   - The first version was judged by the `deskParent` mark on the sub-session, and the above ones were suppressed to zero notifications; after the reviewer pointed out, it was changed to judge by running.
   - The start, queue, and progress in the bottom path are only written back to the session, and no notifications are sent; the judgment is only made in `ReportPolicy.notifies`.
   - Retrometry (desk-notify2, fix first edition; desk-notify3, run judgement; two items, caps 1, second item queued back to the desktop): only two notice columns, one for each; the "start done" of the second item appears only in the session.
3. ** (retched) background notification contains a Markdown mark. ** notification body is replaced by an off-the-shelf `MarkdownModel.toPlainText`; the line that returns the session is reserved in the original language and the chat page is always rendered. The main text of the circular is "...the number shown is 405."
4. ** (known gaps, accepted) is slow in the opening round of the list. ** is a single wheel of 2.4-3.4 s, target 1-2K7KT; see section I. Design is that the target value is not a hard threshold and the item is recorded as adopted (acceptable).
5. ** (not related to this branch) `ChatAttachmentsTest.rejectedAttachmentsShowTheirIndividualReasons` failed on main. ** #797 changed the attachment ceiling file from "200 MiB" to "200 MB" by slot, and the test still asserts "MiB". The one that tested 65/66 was the one that tested the chat kit device.
6. The ** (retched) page is not available and users are asked to answer, confirm, take over, and two notifications are received. The ** task is "you need to handle" with a reply box or confirmation, take over button, and the front pocket is " ask you...". The change is to the one that keeps the task (the security process and button are all on it), and the questions are only written back. The task is not sent again when the condition is not met, but still the one in front. The test is in `ReportPolicy.notifies`. The retrospecting of desk-ask-away: is only the one that you need to answer.

## Record

| Item | Type | Andreau | Result | Remarks |
|---|---|---|---|---|
| Chat Page 10 Items | Andre 14 tester | 14 | Pass | Send single-wheel opening 2.4-3.4K2KT (Target 1-2K5KT, accepted) to return to 1.2-2.1KK8KT |
| Smoke collection | Andre 14 tester | 14 | Pass | eval-smoke 2/2 |
| Voice calls. Standard | | | - Wait for the real thing | We need to talk to the master |
| Voice calls . Real time | | | - Wait for the real thing | It's a master's opening and real time configuration |
| AI telephone | | | - Wait for the real thing | The owner's presence is required. No real number |
