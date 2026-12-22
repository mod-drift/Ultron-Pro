# Front Desk design

Date: 2026-11-23 Status: Direction is defined and full text is to be reviewed by users

## 1. Why do it?

Now, when ULTRON-PRO gets a sentence, it's handed over to the backstage job cycle (`AgentLoop`2KT `TaskRun`), running until the results are delivered. Only the conversation is enough, but the following three are not enough:

- ** uses a slow voice call and can't talk. ** voice model is followed by `ultronpro_request`, which is deleted until the mission is finally in effect; only one request is processed at the same time; the user cancels the task (`onBargeIn → cancelTask`) as soon as it opens; the task requires a response that says "go to the task page". The standard mode of "want" (heard to say) uses a master model or light model and starts with a full sentence and delays a stacking.
- **When typing to chat, the user can only stare at the task progress. ** Each message directly enters the task loop. There is no layer in the middle to first receive the user and then dispatch the work. Whether to interrupt or queue, the user needs to manually switch (`FollowUpMode`).
- **When AI answers a call, the model in the call cannot activate the background. ** It only has a dial-key tool, and the task information is read-only. There is no way to look back on things on the phone, and the user cannot send it a call midway.

Users want to look like: there's a permanent, responsive "front" dedicated to talking to people; it sends the work back to do it, and occasionally reports on the progress.

## 2. Positioning (determined by the user)

- **The front desk is the entrance to the ULTRON-PRO Unity. ** Chat, in-app voice calls, and AI calls are all answered by the front desk first. The three places have the same front desk, but the people they face and the way they speak are different.
- **The front desk is responsible for communicating with people only, not working (users) 11-23 The new version of the article is available in the English version.** It does this by talking, making ideas, responding, reproducing progress. It needs to know (the record of this session, the relevant memories, the current status of the tasks) by the code, which is put in the context every time, and the front desk does not look for it. AppThe front desk has only the tools to "communicate with the user and connect with the backstage": dispatch, supplement, convey, cancel, and then add a call to the phone.
- ** is a stand-alone front-officer of A, which follows the existing task system. There is no choice "to have AgentLoop also serve as front-office" because it is too heavy to answer; nor is there a "head-office acting as the main permanent agent, back-office agent" because the main task will take over the life of the mission and virtual screen, which will conflict with "online" at any time.

## 3. Target / non-target / anti-target

**Goal**
1. The user says everything, the front desk quickly gives the first reaction (text stream starting to output, voice starting to play). The target is text 1-2 in seconds, voice 2-3 opening in seconds (target value, not hard threshold).
2. When you run, the user can continue talking to the front desk, send new jobs, supplement or change needs, or cancel. Speaking does not cancel the job.
3. You can hold multiple back-office tasks at the same time in a session, subject to the existing parallel ceiling (`ParallelCapability`).
4. The key points in the backstage are picked out by the front desk: they are started, stuck, you need to answer or confirm, and they're done. The rest is left in the mission's Kari.
5. The answer is to ask the user in the conversation and then to hand over the answer. Confirm and take over (`WaitingConfirmation`2KTT3KT) the existing card and security gate; the front desk is only for alarms, directions, and not for user consent.
6. This is a three-site, one-tier desk for chats, voice calls and telephone calls, each of which is suitable for one level.

**Non-target (not done this time)**
- Active tasks, scheduled triggers, WeChat channels, remote MCP entrances (`startTrigger` / `startChannel` / `startMcp`). They will go directly to the backstage as usual for the time being, and will decide whether to go to the frontstage later.
- A revamp of the background task loop itself. Only add event exits and interfaces where needed, without changing its decision-making logic.
- Redesign of security policy. Confirm that gates and risk classifications remain the same as the existing ones.

**Anti-target (technically you can run, but if you do this you will fail)**
- The front desk is slow: too many tools or contexts are brought in, and it takes five or six seconds to reply to a sentence.
- Chatterbox at the front desk: The progress of each step is broadcast, interrupting the user, or reading out the coordinates and interface details.
- The front desk is finished: it is not finished yet, so the front desk says, "/ has been ordered." The front desk will only be able to say what it says about the results from the backstage.
- The front desk bypasses the background: the front desk can directly adjust the screen, send messages, and spend money.
- The first of these is a series of three sets: chat, voice, and phone, each of which writes a "Pied-Wait-Report" logic.

## 4. Structure

```
 User /
    │ Text or Voice
 ┌──▼───────────────────────────┐
 │ Accessories (Surface) │ Chat pages · Voice calls (Standard / real time)  TAI telephone
 └──┬───────────────────────────┘
    ♪ The word of the user ♪
 ┌──▼───────────────────────────┐
 │ Front desk FrontDesk (core)│ A light-volume dialogue cycle
 │- session record (this is the session) │
 - context: memory, task status (coded)
 │ - Scheduler: Send / progress check / to supplement / │
 ♪ Cancel / for reply ♪
 - reporting strategy: which backstage events are to be said to be
 └──┬──────────────▲────────────┘
    │ Send / to supplement / to cancel the backstage incident
 ┌──▼──────────────┴────────────┐
 Backstage: There's a TaskService/TaskRun, and each assignment is a mission
 └──────────────────────────────┘
```

### 4.1 Foreground loop

- Placed in core, it is a new lightweight loop that does not reuse `AgentLoop`. The underlying parts are directly reused: model adjustment (`ModelCaller`), failure switching (`Failover`), context compression, language judgment (`ReplyLanguage`), and prompt word layering.
- The input is in two ways: a user's sentence, or a backstage event. Both trigger a round of responses from the front desk; the backstage event can be judged " no words".
- The maximum number of tool rotations per round (there is an upper limit, similar to `LlmBrain.maxToolRounds`). Tool calls do not block the background: the dispatch tool returns immediately after dispatching, without waiting for the task to end.
- ** life cycle (user determined) **: The front desk follows the conversation and does not follow a call. It is based on the application level, one desk at each session. In the call, the front desk can see the conversation before the conversation (after compression). After hanging up, the work that goes on continues; the later "you have to answer" and the final result is written back from the front desk and sent a message.
- When the user speaks again while replying in the front desk, the round of the front desk session will be invalidated (the voice will be stopped), but the background tasks that have been sent out will not be affected.

### 4.2 Front-end tools

**No query tools (modified by user 11-23)**: The front desk does not have tools such as online search, memory check, and progress check.
- Task status: In each round, the code puts the current status of each task in this session (number, title, in progress/queuing position/requires you to process/ended, one sentence of progress) into the context of the front desk, and the front desk looks at it and says.
- Memory: Every time the user speaks, the code retrieves the relevant memory according to this sentence and puts it into the context (marked as background information, not instructions).
- Those who want to check information or surf the Internet will be assigned to the backend.

The **scheduling tool** is only used to communicate with users and the backend:

| Tools | What for? | Reaching existing mechanisms |
|---|---|---|
| Pie-o | Write a complete mission target to the backstage and return the task number immediately | `TaskService.start(...)`, same as VoiceCallTaskLauncher (deleted) |
| Additional Directive | Send a user's new message to a job in progress | `SteerCoordinator.steer` |
| Cancel | Cancel a task | `TaskService.cancel(runKey)` |
| Send the answer | Give back the user's answer to the backstage question | Existing `WaitingInput` answer portal |

The target is to be completed (with context in the front desk dialogue) when the backstage mission does not see the front desk dialogue.

** who's target author (my decision) **: The backstage uses the mission target as the user's original (`UserUtterances`), relying on which the memory reference check, `skill_save` is relied; the voice security gate 3 also requires that the request must be a substring by the user. So the delivery tool needs two fields:
- `User Word`: The original sentence, which the user has said, can be multiple sentences, taken by number from the front page of the code, without the model being rewritten. Only this paragraph can be inserted `UserUtterances`And it's the only one who's going through the gate.③。
- `Front desk supplement`: Background and organization of the front desk, clearly marked when the task context is in "the note from the front desk, not the user's original words".

The answer to `WaitingInput` is also the same: the user must have said it back. This means that the existing trust line is not loose. The interface between `TaskService.start` and the task assembly needs to be modified.

### 4.3 Background events → foreground

- The front desk subscribes to the tasks by task number of its own `TaskState`, as was the case with the original VoiceCallRoute (deleted), without specifying a global flow.
- Status changes are first classified into several types of events in the code: **started, stage progress (throttling), stuck and needing your processing, asking you to answer, success, failure, cancellation**, and then handed over to the front desk.
- **The reporting strategy is a code rule and is not left to the model to make on-the-spot decisions. ** Start, answer to be answered, processed to be processed, and final status must be reported; stage progress is not reported by default, and will only be reported when the user asks or there is no news for a long time. The front desk model is responsible for putting the matters to be reported into words.
- The progress text follows the `stripVoiceLineDetails` type of cleaning: the coordinates are removed, and the details in quotation marks are not catchy.

### 4.4 One session hangs multiple tasks

- `TaskCenter.byConversation` now defaults to one task per session. Every job dispatched by the front desk must be distinguishable from the session where the front desk is located, and can be hung back to this session. **The practice is left to the implementation**: You can open a sub-session for each task and hang it on the foreground session (the original VoiceCallRoute is to create a new session), or you can extend TaskCenter to allow multiple tasks in one session. No matter which way, the chat page must be able to hang the cards of each task back to the foreground conversation.
- The upper limit of parallelism follows `ParallelCapability`. If the queue is exceeded, the queue information will be announced to the front desk.

### 4.5 Entry Adaptation

- ** chat page **: If the bubble in the conversation becomes the front desk, the backstage task is inserted in the dialogue in the form of a taskcard, with the current task details and progress being clicked. Manually cut the "interpol / queue" switch off and be judged by the front desk. ** interface is to be developed first from the local HTML prototype and only after user confirmation
- **Apply voice calls**: in standard mode `LlmBrain` Replaced by a front desk; former VoiceCallRoute The blockages were removed and replaced by a forwarding dispatch tool.**Real-time mode (third-party real-time voice model, user determined)**: A real-time model of its own current station, which is responsible for speaking and judging.core The movement control tools at the front desk are available to it (design, supplement, cancel, convey); the mission progress is carried to it by systematic information, and the relevant memories are inserted in its hints at the beginning; `ultronpro_request` And the "silent, forwarding only the original" phrase (the text is not the same as the original text).`AGENT_TOOLS_PROMPT`Change to a hint for the front-office role. core The same code in which a back-office event is pushed back to the real-time model in the form of a tool result or system message according to the ability of the protocol. Real-time mode acceptance lists are identical to standard. Users only interrupt the front desk and do not cancel the task.
- ** calls confirm and take over (my decision) **: This time no confirmation card is added to the page. The reception desk says "This step requires you to click on your cell phone" and the user cuts to the taskcard and maintains the call from the existing front desk service (`VoiceCallService`) in the back. The check-in check-up is to confirm that the sound and the call remain after the cut-off; the embedded confirmation card in the page is placed later, and the original is available.
- **AI Phone**: It is facing a third party, please see 5.1 for the rules.

### 4.6 Model and Speed

- The frontend uses a lightweight model (`ModelRole.Light`) by default. If it is not matched, it will return to the main model. Users can change it in settings (my decision).
- Voice: Respond flow generation, immediately after the cut-off, and play-by-show (available) `SentenceSplitter`; the service provider that can make a current synthesis is fluent. The problem of slow synthesis is measured by the service provider’s ability to achieve it, and the whole sentence is returned to synthesis if it is not detected.

### 4.7 Prompt words

- Add a layer of front-end roles according to the existing layer (newly added under `prompts/roles/`). Content: The identity of ULTRON-PRO; the boundaries of responsibilities of the front desk (only communication, no work: answer those who can answer based on the context, send out those who need to adjust tools, and do not tell the results for the back office); how to write complete goals when assigning tasks; how to highlight key points and talk about progress. The voice scene is then superimposed with `SPOKEN_STYLE`.
- The background judge says, "Do you answer or send," and the intention of the background is repeated. The reservation remains unchanged until the front desk is stabilized and the decision is made to close it

## 5. Scope (Decided by the user: no installments, done in one go)

Chat pages, voice calls in application, AI phone is a plan. Chat pages interface is first available from the local HTML prototype, and then you can confirm it.

Acceptance and inspection:
- **Voice call**: You can continue chatting after assigning a task; you can hang up two things at the same time; the user will not cancel the task if you ask; you can ask in the call when you want to answer in the background; the final status of the task is said, and only once.
- **Chat page**: Within a second or two, you will see the front desk start to reply; background tasks are interspersed in the conversation in the form of cards; the manual interrupt/queuing switch is removed, and the front desk will judge instead; the results of completed tasks after hanging up the call will be written back to the session.
- **AI Call**: See 5.1.

As is the practice of the project, local run single (`:core:test :app:testDebugUnitTest`) and then perf packages are installed for real machine validation (`LiveRunTest` runs on its own).

### 5.1 AI front desk on the phone (my decision)

The phone was a third party, and the other person's words were not the user's words, so:
- The phone receptionist cannot do anything based on what the other person says. It has only one tool: **Ask User**. The goals, rules, and current status of the task to which the call belongs are put into its context by code; there is no memory retrieval or network search.
- **: The front desk writes questions into the call and sends a notice. The user answers in the session, and the answer is pushed back as a reminder, and the front desk forwards them to the other. Before the user answers, the front desk says to the other side, "I'll confirm, wait" or closes the phone with `CallPolicy`.
- The existing dial key tools, maximum duration, and farewell sentences remain the same.

## 6. Constraints

- Designed according to universal Android, no special cases (CLAUDE.md) are written for any model.
- No new service providers will be added.
- The new interface text must be completed in all UI languages.
- When the function is unavailable, the entrance must be found and guide the user to set it up, and cannot disappear silently (for example, when there is no lightweight model, return to the main model and give a prompt).
- Changed to split files by responsibility, instead of piling them into already large files such as `TaskRun` / `ChatViewModel`.

## 7. Considered options

| Programme | Take it or leave it | Conclusions |
|---|---|---|
| A Independent Front Floor, backstage to continue existing tasks | We'll change the chat pages with one more layer; but we'll talk fast, we'll barely move backstage, we'll share three | ** selects this (user-set) ** |
| B, let AgentLoop be the front desk | Context, memory, hints; but too heavy, preparation, intent, review are on the way, slow to respond, and the two roles are difficult to mix | No choice |
| C is the main permanent mission at the front desk, and the back desk agent (SpawnAgent) | The most structurally similar to the existing code; but the main mission will take over the mission life cycle and virtual screen, and the sub-agents will have to be transformed into more than a pie, which is, in fact, a A with a heavier shell | No choice |

## 8. Left to implementation

- The specific name and parameters of the scheduling tool.
- To multitask a session, use subsession or extend TaskCenter (4.4).
- Details of event classification and progress throttling duration.
- Length and compression strategy for foreground session records.
- How to inject background events into the real-time model in real-time mode (tool results or system messages) depends on the capabilities of each protocol.
