# Other AIs use ULTRON-PRO: give the words to the front desk, and give it everything the front desk sees.

Status: Program, to be confirmed. Branch `external-ai-desk`, hold KK1KT.

## Target

ULTRON-PRO in Claude, ChatGPT, Today, and directly in ULTRON-PRO, with the same sense:

- **Communication**: The user says something in other AI, and the ULTRON-PRO front desk receives this sentence. How to understand it, how to send it, and whether to ask first are all decided by the front desk, just like typing in ULTRON-PRO.
- **Know what you can and cannot do**: Just ask ULTRON-PRO. The front desk already relies on the ability index to answer this question; payment and confirmation can only be done on the mobile phone, and the front desk will explain it as usual.
- **Know what has been done, progress, and results**: What can be seen by the front desk (task cards, recent steps, what is waiting for you, results, files) can be seen by other AIs, using the same text.

** principle: There is only one front desk. ** other AI is not the second front desk, but a second front desk entrance, which is paralleled by chat pages, voice conversations. Next time, the external interface is not changed by the ability of ULTRON-PRO; every corner of the front desk of ULTRON-PRO is polished, and other AI is used.

## Not in range

- How to connect remotely: USB, Wi-Fi, Tailscale, self-built gateway, OAuth authorization, access token, all remain unchanged.
- The MCP protocol layer (handshake, version, error format of `core/mcp/McpRpc.kt`) remains unchanged, only the tools hanging on it are changed.
- The front desk itself (showing rules, reporting strategies, taskboards) is not externally modified, but is marked with a "entry" mark.
- The information channels (Web-Scred, Telegram, Slack, Discord) and the time-bound mission: now also go straight through the front desk, and can follow the same path later, this time without moving. See “Before”.

## Current situation and problems

### Two sets of agreements

| | ULTRON-PRO Front desk (chat pages, voice calls) | Other AI |
|---|---|---|
| The entrance | `DeskRegistry.desk(conversationId)`, one permanent desk per session | `McpTaskTools` + `RemoteTaskService`, another set |
| Dealing | Users' originals are in the front desk, which sends the list (text by word, understanding other than words, following the results of the previous one) | AI, write for yourself, goal, go straight to the mission |
| Rules | One message is sent once, the same thing is not repeated, the next word is answered, the last word is done | Three-word `INSTRUCTIONS` |
| What can I do? | Capability index `DeskToolIndex`, each wheel with | One word |
| Progress | Taskboard `DeskBoard`: Status, number, recent steps, what are you waiting for (issues and options) | Recent developments, steps |
| Result | Response, debriefing, end-up, document cards, pictures, small-use cards | A text + verify |
| Tools | Front desk 6 | About 25 (task 7, file 2, export 1, lightscreen unlocking 3, call 5, small application KK6KT) |

### The ability is also less.

Other AIs are sent by `RunOrigin.Mcp`, with sub-agents: no time-fix, no device file and authorized folder, no notification summary, no access to the owner's channel, no pictures and audio video. Other AIs are "not able to feel the integrity of ULTRON-PRO" for half the reason.

### Seen on the real machine (2026-12-15, Honor)

- ** sent the same thing to 4 a few times. ** page version AI let ULTRON-PRO go to soda music to watch the ad guide VIP. After the first breakup, the user placed a "go from breakpoint" on the phone and successfully led it; the web page AI could not see and re-issue 3 every time, each time, it hit "App was occupied by another task" and waited for 120 to fail. The "Same thing" in front desk is not working here, because it is not a front desk.
- **-to-one AI rewrites it as a bubble ** from the user, sourced from "Computer Handover" (which is actually a web version of Claude), which shows internal error code `app_in_use_by_other_task`.
- ** task number requires the AI to compile the UUID** (`request_id`), which is recorded as a regular string of `d4e5f6a7-8b9c-…`.

## Solution

### 1. An entrance: take out the round at the front desk from the chat page

The logic of running the chat page front-office round is to be found in `app/.../chat/ui/DeskChatOps.kt`: the word received from the user, modeling the text front desk at the moment, checking the original words (`DeskWords`), streaming back, saving this and the tasks sent to `status = desk` as a `sendFiles`, attachments directly (`sendFiles`). These parts, which are not related to interfaces, are moved to `app/.../frontdesk/` (telephoned `DeskTurns`), which is adjusted by chat pages and external access:

- `send(conversationId, text, attachments, via)`: Run a round of front desk, save this round, return to the front desk and the mission.
- The chat page only leaves interface matters: page presence, cards, and stop button.

Logical: each session is a chat line (chat page and external entrance shared, hung on the dialogue, not on the entrance), model the present and paste history, check the originals, answer the current pattern and save the wheel and dispatch, header, and a direct list with an attachment. Only the interface is left on the chat page: pages are open, cards, progress bars, stop keys. ** moves as it is, does not change **, holds it with the existing tests on the chat pages, independently check and receive it, and then takes the external entrance.

This way the outside entrance and chat page are the same ** code, **, which does not go either way. This is how voice calls are taken, and this is how the chat page is handled.

### 2. A text of “what the conversation looks like”

Other AIs want to see what they see at the front desk. They don't have external formats, nor are they suitable for each card type: each one of them is written in a text, and it's only two sources, and it already exists:

- **Wheels saved**（`ConversationStore`- Every round. `userText`、`outcome`、`status`、`result`Steps, documents: What is said, what is done. `core/agent/Conversation.kt` "The history of the work model."The user said…」「ULTRON-PRO repliedThe Chinese language is used in the English language.
- **Things being done** (`DeskTaskView` of `FrontDesk.active`): stage, rank, recent steps, what you are waiting for (original question, options, or the step to be done on the mobile phone). The writing method follows `DeskBoard.render`, which is the part that the front desk reads every round.

This text is on `core/frontdesk` (tentatively `DeskTranscript`), which is shared in front background and external access. ** will be added to the card, so long as it is written into text, it automatically sees ** outside, without changes to the external interface.

Documents, pictures, audio and video, small-application cards: Write a line (name, size, location), a file number, to be taken with a file tool; images are returned directly by the file tool by image, and the other side, AI, is visible and can be shown to the user.

**What does third-party AI get. ** When the front desk responded, he had four items on hand. Give them all and distribute them where they should be given:
- This conversation (what was said in each round, results, documents) and what is being done: given every time `ultronpro_send`, `ultronpro_read` is called;
- Capability index (`DeskToolIndex`): put the server description when connecting, generated now from the same source;
- This is a list of memories and user applications: following the `ultronpro_send` round back, which is what the front desk used to do when it returned.

** moves in constant numbers. ** boards no longer list only the most recent 3 entries. The working boards of the front desk are notes at the end of each request, not in history, so they are given the entire journey (the first step was to find that only new is given by the cursor, and the next round of the front desk is never seen before); the three AIs with the `ultronpro_read` cursor, press "all new developments since the last " and neither goes away.

**Each round indicates from which entrance.** In the same conversation, the user might be ULTRON-PRO ♪ In the typists, in the typists ♪ Claude It says, "Yes." ChatGPT It says that all are the same, equal in weight, and the latest sentence is followed.`via`) in text, "(in ULTRON-PRO "I'm not going to be able to get a good job." Claude"The front desk and the three parties." AI The same thing is seen, nobody will take what they say from elsewhere as a strange thing. There is no more multi-entry coordination: the same conversation is always rounded back, chat pages and external access are in the same line of response.

**The progress is given as is. ** There are two copies of the progress that the front desk knows, and they are given as they are. What the third-party AI gets is the same as what the front desk sees:
- Real-time: The stage, ranking, recent steps, and what you are waiting for (original text of the question, options, or the step to be done on the mobile phone) of everything in `FrontDesk.active`, that is, the progress bar and question card on the chat page;
- The following is a list of the most recent posts in the website: the desk's reply, the full text of the conversation, or the phrase "unfinished" at the end, the accompanying documents and pictures.

AI cannot speak for itself, so "when to get it" depends on when it comes to seeing: it returns with a `ultronpro_read` on this round, as it does with a chat page; it changes after the end of the round, and it is given on the phone at the next time it looks at it, and it is notified on the phone by 7.

### 2.5 No truncation, no hard writing: the long result is a summary + document, and every step you have done is included

This is changed by ULTRON-PRO itself, chat pages and triad AI.

**Current situation. ** There are several hard-coded upper limits on the front desk level, which will cause information loss:
- When the task result is handed over to the front-end model, it is cut off to 1800 words (`DESK_RESULT_MAX_CHARS`), and the end is marked with `[truncated: …]`. The front-end uses `read_task_result` to read it one by one according to the offset; when the latest result is added to the history, it is cut off to 12000 words (`DESK_SEED_LATEST_MAX_CHARS`).
- In each step, the text of the quotation sign (App name, contact person, title) was deleted and the word 40 (`deskLine`, `DESK_LINE_MAX_CHARS`) was intercepted: "Open the "cud" music and become "open".
- A maximum of 60 steps can be recorded for one thing, and earlier ones are discarded (`DESK_STEPS_MAX`); only the most recent 3 items are listed on the task board (`DESK_RECENT_LINES`).
- Long reports are bubbles that fill the whole screen in the chat.

**Change to . **
- **What people see is the summary, and the long stuff is the document. ** The final answer to the task is a paragraph for people to read: conclusion, main points, and what the user is asked to do. It is up to the working model to decide whether there is too much content and whether it should be written into a separate document. There is no word count line or bottom-out threshold, and the closing rules of the task are written in. The document is written in Markdown, and the summary clearly states what is in the document.
- ** documents follow the dialogue in ULTRON-PRO: The dialogue is a document card and the sidebar "File" page is also available in the document viewer for ULTRON-PRO; user point sharing or "to the phone" is exported to "downloading /ULTRON-PRO". The `share_file` is now exported to the public download folder and split into two steps: task exchange is to put the dialogue (document card + "File" page); and to export to the download folder is another step, and users share or explicitly say "to the phone".
- **What the front desk gets is the summary and document entries, without truncation. ** When the user asks for details in the document, the frontend reads the entire document (replacing `read_task_result` that reads by offset); `result_of` hands over the next task to the document itself (put it into its workspace).
- **The progress is the original words written in the task**, the content in quotation marks will not be deleted, and the word count will not be cut off.
- ** has done every step. ** "dos" is based on the running record (which is durable, restarting also), not on the memory to intercept the list of 60 steps; how the taskboard is displayed, the data is not lost.
- Removed `clipForDesk`, `[truncated: …]` and read by offset.

The long result of the chat page changes from "whole bubbles" to "summary + document card" and is an interface change, starting with the prototype.

### 3. There are only three tools available to the outside world

| Tools | What for? |
|---|---|
| `ultronpro_send` | Give me a message. ULTRON-PRO. Parameters:`text`(Previously);`conversation`(optional, which dialogue to follow);`new`(optional, if the user says you want to start a new conversation, true`attachments`(optional,`ultronpro_file` Pass up the number. Return when this wheel is finished (usually in seconds); do not finish in the long hours when the caller is ready (the front desk is still back, or this line is in line), return "received, in the process" and the cruise sign, use `ultronpro_read` Take it. No heavy: dialogue number,ULTRON-PRO This round of words, what this conversation is doing, where are the cursors? |
| `ultronpro_read` | Look. ULTRON-PRO- Take it. `conversation`: new content after returning to the cursor (ULTRON-PRO Words, reports, changes in what is being done, results, documents) are not new.ULTRON-PRO When you talk, wait for something, and you come back when you have to finish it; the ordinary step is not to wake up alone, and you can give it with the next one, a lot of steps. `conversation`Lists the most recent dialogues (including those on mobile phones), each line: title, source, recent changes, what is being done. |
| `ultronpro_file` | Send in the document, remove the outcome document and follow the current segment upload download (`PendingUploads`, `RemoteTaskFiles`). |

Answering the question, adding a request and stopping the `ultronpro_send` is a sentence that is handled by the front desk according to its own rules (`answer_task`, `add_to_task`, `cancel_task`). No task number is required, nor does UUID have to be compiled by the other side.

The service end description (`INSTRUCTIONS`) should read:
- ULTRON-PRO is an assistant on a user phone; it is sent to it as a voice, using `ultronpro_send`, with the original user's words on it;
- **Show the user exactly what ULTRON-PRO says**, especially its questions and options, the steps the user needs to take on the mobile phone, and the results. Do not abbreviate or rewrite;
- Users follow with `ultronpro_read` while waiting; first look at ULTRON-PRO when the next sentence comes in;
- When ULTRON-PRO asks a question, answer directly if there is an answer in what the user has said. If not, ask the user and use `ultronpro_send` to reply;
- In the conversation, there may be words spoken by the user in ULTRON-PRO or other AIs. They are all spoken by the same person, whichever is latest;
- Payment and confirmation can only be done on mobile phones.

### 4. The front desk knows where the words come from.

The front line contains a few words for the App interface ( "Process is on input box" "Stand in card"). Add an entry sign like voice and mouth style: `DeskPrompt.user(…, via = "Claude")` more time (`prompts/roles/front_desk_via.md`):

- The user is talking to you in {{client}}, and the message is forwarded by it and treated as what the user himself said; it can make decisions for the user, and if it cannot answer, it will ask the user;
- Users cannot see your cards and progress bars. They have to tell you everything when they reply: what you are doing, what you want the user to do, and where to do it on the mobile phone;
-Other rules remain unchanged.

`DeskWords`: This is what the user said in this conversation.

### 5. The capabilities are the same as on the mobile phone

The outside entrance is only authorized by the owner or the owner. AI(Now that's it.)**The owner of the plane was the one who authorized it.**From computers, from other things AI There's nothing you can do because of the source, and there's no single switch for a source. So it's given a job.**The owner's mission.**`RunProvenance.ownerTask``OriginCapabilities` Same as on the phone, including time-setting, reading device files, generating photo videos, pushing to the owner's source, seeing and operating. ULTRON-PRO Your own interface. The same cell phone restrictions are applied to all sources.ULTRON-PRO Do not operate your own settings page and apply access pages) as is.`RunProvenance` Note a source (suspension) `via`, e.g. `claude`The line "Who sent" is read in the runbook, the mission card, and the line "Who sent it."

The only thing that you can do is look at the switch that sets the cell phone operation, the light screen and the lock. The payment, confirmation, and taking over can only be done on the phone.

### 6. How to display in ULTRON-PRO

- The external dialogue is the general conversation, with the sidebar marked from the source ( "from Claude") and the title starting from the front desk as usual.
- The bubble is the same thing that the other person is saying, "ThK0KT" in the line above; the same reply, the mission card, the same result, and the same type typed in ULTRON-PRO.
- Users can open this conversation on their phones at any time and say: "There is no such thing as "take over" from the same front desk, from the same conversation, from the same mission."
- Internal error codes no longer appear in the reply (this is a problem with the front desk report text itself, and both parties benefit together).

Interface changes are routinely prototyped, confirmed and then written.

### 7. Notification

The report is posted online without access (`DeskSink`: Write back a message, send a notice)

- What the user needs to do on the phone (confirm, take over, unable to unlock): Notify as usual.
- Done or not done: The same rule as the chat page, see if anyone is following you at the moment. If the third-party AI is following this conversation with `ultronpro_read`, it will not notify you. It will say it itself; if it is not following (its round has ended and the user has closed Claude), it will notify you. Not based on time.

### 8. How to answer the conversation

There are no MCPs here (`McpRpc` no session number) and they're all on the other side with `conversation`. The other side is not on the side. ** goes on this AI conversation, no matter how long it lasts; only users say they want to start a new conversation (`new: true`). It's the same thing that users have been talking about in ULTRON-PRO, which is the front desk.

### 9. What does the third-party AI see when something goes wrong?

It's all a word that passes to the user:
- ULTRON-PRO does not match the model: "ULTRON-PRO has not set the model, please open the ULTRON-PRO settings on your mobile phone."
- The mobile phone operation is not enabled and permissions are missing: the front desk will answer as usual, telling them what is missing and where to open it, just like in ULTRON-PRO;
- The ensuing conversation was deleted from the phone: a new paragraph was added and it was stated that "the previous dialogue was deleted, this is the new dialogue" ;
- ULTRON-PRO is not running: Unable to connect, ULTRON-PRO cannot control this layer, and the other party will report a connection failure.

## Exit stuff

- **MCP Tools**: The task tools in `McpTaskTools` (run, status, wait, answer, steward, cancel, list, export) and the `PhoneTools` (bright screen unlock, call, small application) hung on MCP are all replaced by the above three. Just say a few words and the front desk will do it.
- **`RemoteTaskService` / `RemoteTasks` This is the straight path to the mission.**：MCP Not anymore.CLI and computer (`companions/ultronpro`、`desk.js`It's still working. `/api/v1` It's... HTTP Interface, this freeze (without new functionality, without deletion, without modification) will be finalized later.
- **Small application writing tool** (open, save, import): None.
- ** connects to the computer page "Culture for Handing over" **: to talk outside the column.
- ** documents **: `docs/agent-quickstart*.md`, `docs/mcp*.md`, `docs/cli*.md`, "Send to AI on computer" are rewrited using three tools.

Existing `mcp-*` conversations remain history, do not migrate.

## Steps

Change the ULTRON-PRO itself (directly using ULTRON-PRO to benefit immediately and external access depends on it) and then connect to the outside.

1. ** does not cut and does not write the ** (2.5): the task end rule is changed to "A summary for people + model to decide whether or not to be a document"; `share_file` is split into "Put in dialogue" and "Export"; delete the cut and offset from the results, read the entire document in the front desk; move forward in the original language; "do what" is the basis for running records; the taskboard is changed to read new progress by cursor. The chat page "Summary + Document Card" starts with the original.
2. ** Front desk round takes out the chat page ** (`DeskTurns`): moved as it is, behaves as it is, all the chat pages are tested and accepted separately.
3. ** dialogue text ** (`DeskTranscript`): The front desk background and external entrance are shared, and the gold sample test nails the output.
4. ** external entrance to **: Three tools, service-end instructions (including competency index), entry signs, source `via`, master capabilities, dialogue succession, notification rules, error. Core single + gateway full link test.
5. **ULTRON-PRO Display in**"The Book of the Book." Claude: Prototype first, confirmed and changed.
6. ** exits from the **: replace the old MCP tool, freeze the HTTP interface, change the document and "copy to the computer AI".
7. ** real machine receiving ** (Honor via Tailscale with claude.ai and Today):
   - Submit a task that takes a few minutes, `ultronpro_read` will follow until it is completed, and the result will be the same as what you see on your phone;
   - The same sentence is sent twice, and the receptionist says "are already doing" and does not open the second;
   - ULTRON-PRO questions, in Claude, the task goes on; on the phone, Claude reads "A answered"
   - Say "stop," stop the mission and end it with a two-way line
   - Allow it to create a schedule, generate a picture, and read a file in an authorized folder;
   - The first step to confirm is a mobile phone that tells us that Claude reads "in the event that you identify something on your phone."
   - Open this conversation on your mobile phone and continue talking, Claude can see it if he reads it again;
   - Today's 30 seconds are running out of time and both `ultronpro_send` and `ultronpro_read` are returning on time.

## Later

The news channels and timing missions now bypass the front desk (`RunOrigin.Channel`, `RunOrigin.Trigger`). After this route, they can also be replaced by "put the conversation to the front desk": a set of behaviours, a code for all entry points.

## Price

- There is one more front-end model call for each sentence, with a delay of a few seconds, and the front-end token is recorded in the model used by ULTRON-PRO (the same as typing in ULTRON-PRO).
- The storage of such re-engineering applications from Claude Code directly glued to hundreds of KB codes is a problem; "Do me a small application" allows ULTRON-PRO to do it itself, which is already the capacity of ULTRON-PRO.

## Determined (2026-12-15)

1. The other side did not carry the dialogue number and then followed the recent AI conversation; the user said that it would be new.
2. The authorized sources are identical to those on the mobile phone, and the capabilities are unified and do not separate switches for the source.
3. The CLI interface with HTTP is frozen this time.
4. The small application writing tool is not left.
5. The three parties to AI can answer the user's question for ULTRON-PRO, and it can't answer the user itself.
6. The progress is as follows: the three AIs known to the front desk (real time phase, recent steps, what are they waiting for, the original results) are all visible.
7. No multi-entry coordination: one line of conversation in the same session; each wheel-marked entrance, the three parties, AI know that the same person speaks elsewhere.
8. Text only, no cards; run the text straight ahead.
9. Try to get three AIs to give the original ULTRON-PRO to the user without any distortion.
10. Interrupt and do not write: Long, long, or not to document, as the model judges; progress is the original; every step is being taken (see 2.5).
11. The document follows the dialogue in ULTRON-PRO and is exported to the download folder only when you want to.
12. `ultronpro_read` immediately returns the urgent matter, the normal progress is given the next time; the time will be fixed by the cell phone; if there is a mistake, a sentence will be passed to the user.
13. The edges of voice are not in this consideration, focusing on the core.
14. The three parties, AI, return with the `ultronpro_send` round each time they get the dialogue and what they're doing; the competency index is in the service-end note; the list of associated memories and small applications is on the `ultronpro_send`.
15. The progress is steady and uncertain: the front desk board is given the entire course (it is not going to go into history); the three AIs look at "all new developments since the last time" by their cursor.
16. `share_file` to "Put in the dialogue" and "Export to download."
17. The front round is moved out of the chat pages, independently checked and accepted, and then takes the external entrance; the sequence is changed to ULTRON-PRO itself, then to the external.

## Implementation record (2026-12-15, steps 1–4, 6)

- **Frontdesk Turns**: `app/frontdesk/DeskTurns.kt`. Each conversation has a `DeskLine` (reply queue, original words for verification, executor, title once), the chat page (`DeskChatOps`) and the external entry (`ExternalDeskEntry`) all take the same line from `UltronProApp.deskTurns`; the chat page only has the drawing interface. The assembly of the front-end model is moved to `frontdesk/TextDesk.kt` (`textDeskBrain`), and the external entrance is with `via`.
- **Talk text**: `core/frontdesk/DeskTranscript.kt`. `DeskTranscript` is written line by line (`User (via Claude): …`, `ULTRON-PRO: …`, dispatched things with `task_id`, files with `file_id`, and finally `In progress:` is the original task board), foreground background (`LlmBrain.seed`) and `ultronpro_send` / `ultronpro_read` The same set is used for return; `DeskFeed` is the cursor (how many rounds have been seen + how many steps have been seen for each thing, what status), it does not matter if new steps are saved, the status changes, or ULTRON-PRO speaks.
- **Entry mark**: `Turn.via` remembers who said this round of sutras; the front desk prompt word is an extra layer `roles/front_desk_via.md` (the user can only see the text, not the card and the progress bar, and must reply in full; on the mobile phone, you need to explain clearly where to do it one step at a time). When typing on the mobile phone, `via` is empty, and the prompt word does not change byte by byte.
- **Who to identify**: The OAuth authorized client is brought in through `RemoteAccess.Verdict.Pass(owner, client)` → `HttpRequest.accessClient`; the name reported in the MCP handshake is used to fill in the token. The external portal presses this key to remember its most recent conversation (`files/external-desk/latest.json`).
- **Three tools**: `core/mcp/McpDeskTools.kt`, the port is `core/remote/ExternalDesk.kt` (core/remote does not reference core/mcp). `McpRpc` was changed to recognize a `McpTools` interface to support image content. The MCP shook hands as usual when the phone was not picked up by the front desk, and there was not a single tool.
- **Notification**: When the AI waits in `ultronpro_read`, it will hang up a follow-up front entrance, the final report will be written into the conversation, and the notification will not pop up; if the person is required to take action on the mobile phone (`NeedsAction`), it will be returned to the pocket and the notification will be issued as usual.
- ** exits from **: `McpTaskTools` deletes; `PhoneTools`, `RemoteTaskService` only for frozen HTTP interfaces. Core testing is changed to `PhoneTools` and `/api/v1` (`PhoneDeviceToolsTest`, `PhoneMiniAppToolsTest`, `RemoteHttpFlowTest`), and the entire link test is changed to `ultronpro_send`. Documents (`mcp*`, `agent-quickstart*`, `cli*`, `computer*`) and "Replicating to computers" are replaced by MCP priority, three tools.
- **Difference from Article 14**: Related memories and small application lists are not returned separately with `ultronpro_send` - the frontend has them in its own context, and the frontend will say it when they are needed in the reply; what is returned is the dialogue text.
- ** 5 step ** (protocol `docs/design/prototypes/2026-12-15-via-other-ai.html`): The source small word moves into the bubble from above the bubble, and puts it on the bottom right of the last line, "Cables" "Category" "Category" comes "Strateful"; "Eyro" is only written in the same sentence as the source. The sidebar subtitles write the source when it is OK. Connecting the computer page "Culture to the mission" (opening task water) to "other AI dialogue" and click on the dialogue.

### Today Two radical cures after actual testing (2026-12-15)

- The ** round has only one comment. The ** front desk has taken a few steps: first, to say a piece, to see the results, and then to say a little bit more. The second, which was then to put everything together, was to be put back in the loop, and the second, which was to say again. (The fact is that I'm going to go back to the operation, and I'm going to start: I'm going to go to work.) Now, every new step in the brain is to tell the portal, the entrance is to change what it says; this step is not to speak, and the previous one is to speak back. This is the chat page, the voice, and the external entrance. The previous tip says, "When I see the results of the tool, that is the whole phrase."
- **How ​​long to wait is determined by the mobile phone. ** Remove `wait_s`: The other model does not know how long it will take for its client to give up (the actual measurement of Today is filled to 30 seconds, hitting its upper limit of 30 seconds, `502 in 30.051s`). A call can be held for up to 20 seconds (`ClientHolds.START_MS`); when the requested connection is closed by the other party, the mobile phone can see it (`ConnectionWatch`: both local monitoring and loopback connections through Tailscale can be seen, but those through the gateway cannot be seen). Note down how long it takes for the client to give up. After that, it only holds 3/4 of the time before that, and records it in `external-desk/holds.json`. Don’t lose even if you get pinched: ULTRON-PRO does as usual, next time I’ll pick it up from the cursor.

### AI, three parties, only "what"

Today The first step is to stop the phone, which I have to do to myself.1) "I" at the bottom right corner of the dot. ULTRON-PRO It was all handled by itself. It was our source: the connection is in the description. ULTRON-PRO The internal rules (payment, confirmation only on the mobile phone) are used as the rules to be transmitted; the whole list of tools is given to the backstage when connected, and the other side writes steps along the tools; the statement only says "transmitting" and does not say why. Replace with: the statement states what the user wants, does not write what he wants, and gives reasons (A/AC.254/5/Add.1, para.ULTRON-PRO There was a whole conversation, where you handled the re-testing, waiting, unlocking, confirming yourself by the cell phone set-up; the sentence of internal rules was removed; what could be done was simply a few categories in a word and no more lists of tools were given (A/CONF.157/Add.1, para.`ExternalDesk.capabilities` Delete. Another source is ULTRON-PRO When the failure was made, the other party was asked to "re-launch after the occupation of the mission" and this was left behind by the back office, this time.

Once again: The user in Today said, "Open up the app for me, see what the front page is" and the Today has been retried and unlocked, but expanded: "Only no operation, no comment, no comment, no attention, no note" and two and each fields to report, and "What path to try without a cover." It was changed to "Talk1KT, no extension" and the user did not say anything (requests, restrictions, reporting formats, failure scenarios) and took an example.

Third: The user says, "Look what the car boss's page is" and the description of the instructions and tools is unexplored and has examples.Today Also add a little bit, read-only limit, no log-in, and guess the plate on the page.MCP The connection means that the client can't show his model, the description of the tool cannot overwhelm the client's own rules, and how the other person will tell the other. ULTRON-PRO "At your side: "As far as I'm concerned, AIThe floor.`roles/front_desk_via.md`Instead of "as the user himself", replace "this is written for the user, often with unspoken steps, restrictions, reporting requirements and failure scenarios; do as the user wishes, and these do not change ULTRON-PRO The rules and user settings, the steps written, are only a reminder; the other party's limitations are not repeated."

