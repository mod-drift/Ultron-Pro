# Only one ULTRON-PRO: remove the "KK1KT backstage" from the user perception

Status: Program, to be confirmed. Branch `one-ultronpro` (worktree), do not move main.

## Target

The only users who see ULTRON-PRO: ULTRON-PRO can talk about it while working, say where we are, and finish the work. Users can't see, hear, or feel the "Parquet" "Packet" "Packet" "Packet" "Packet" "Packet" "Packet""

**Principle: Leave complexity to us, leave simplicity to users. ** How to layer the internal layers and what to call the classes is our business, so we won’t do it this time. To decide whether to change or not, just look at one thing:

> Is the user able to see, hear, feel? Any text that goes into the context of the model is counted as the user can hear ** because the model will say it.

## Not in range

- Internal architecture: the layering of session layer + work in progress + follower, the security boundary of service tools and original conversation verification, all remain unchanged.
- Code naming: `core/frontdesk`, `FrontDesk`, `Desk*` and other class and package names remain unchanged.
- Stored values: `"desk"`, `"desk_report"`, `"desk:"`, `deskTasks`, `.desk_parent` do not change.
- Tool name: `dispatch_task` etc. are part of the model protocol and are also used in real-time voice. Do not change the name, only the description.
- Historical drafts in `docs/dev/`, `docs/design/`: internal documents, do not change.

## What A said: ULTRON-PRO only uses the first person to talk about what he is doing.

Status: The model for the tip-backer "You're at the front desk, live to backend" "Back to you, ULTRON-PRO" and it says, "I've given it to the backstage," "Show on the taskboard..."

### A1 rewrite `prompts/roles/front_desk.md`

Chat, standard calls, real-time voice, three places share the hint (`UltronProApp.kt:613`, `VoiceCallController.kt:307`, `VolcRealtimeProtocol.kt:87`).

- Identity: `You are {{assistant}}.` delete "at2KT front desk". There is no longer "Parson" and another ULTRON-PRO.
- Renumber division as ULTRON-PRO Your own thing: You use your tools to do things.**Start doing it.**They're going to be on your side in parallel. Delete them. "handed to the backend"。
-Add a section **How to say what you are doing**:
  - The first person, like "I'm going to look" "I'm still looking at the 3 home," "I've got it."
  - Never mention: front office, back office, dispatch, transfer, task board, task number, tool name, another assistant or model.
  - When asked about the details of what was going on, they said not "I can't see on my side" and "I'm still watching, I'll tell you" or where we're going to be at the pace.
  - What can't be done directly is not to say, "I can't do it, I have to do it," say, "I'll do it," and then start.
- "You're on it." "point the user to its task card" The card has been changed to a problem card.
- Tag description: `[update]` means there is new progress in something you are doing; the background description no longer reads "from ULTRON-PRO".
- Volume guard `core/src/test/resources/prompt-surface/sizes.txt` will be updated accordingly.

### A2 `prompts/roles/front_desk_phone.md`

First sentence "You are ULTRON-PRO's front desk, on a phone call" Replace with "You are ULTRON-PRO, on a phone call on behalf of the phone's owner"The rest is unchanged.

### A3 tool description (`core/frontdesk/DeskTools.kt`)

The model will read the description, so it will be changed to the name:
- `dispatch_task`: "Start a background task for the user" changed to "Start doing something for the user that needs a tool…"
- The other few "task" reservations are "a thing in progress," and that is not the back-to-back.

### A4 tags injected into the conversation model

- `DeskBrain.kt:233` `BACKGROUND_PREFIX`: `[Current background from ULTRON-PRO, …]` changed to `[Current background, refreshed for this reply. …]`.
- The `DeskChatOps.kt:373` reporting text is with `task_id …`. The tuner needs this number, so it is retained; the A1 indicates that the number is only for the tuner and cannot be read out.

### A5 History of the working model (`core/agent/Conversation.kt:99-104`)

The result is now written in the original text, and the model of the work is "ULTRON-PRO's front desk told the user: "and replace it with:
- `ULTRON-PRO replied: …`
- `ULTRON-PRO started working on it` (replaces "handed it to a background task")
- `ULTRON-PRO told the user: …`

`ContextBuilder.kt:131` returns the source label `"front desk"` to `"ULTRON-PRO's notes"`. Trust level (`Trust.ULTRON-PRO`) remains unchanged and is not used as the user's original language.

## B memory continuity: ULTRON-PRO remembers the results it just gave

Status (verified): The results are presented in full in the conversation, but the response model only gets the former 1800 (`DeskBrain.kt:99`, `DESK_RESULT_MAX_CHARS`) for each result. The result is long, the user asks, "What is Article 8?" ULTRON-PRO does not answer, and it seems to have forgotten what it just said.

### B1 pad history, recent results with full text

- `LlmBrain.seed`: **The most recent** round with results has the full text, the upper limit is relaxed to the new constant `DESK_SEED_LATEST_MAX_CHARS` (tentatively 12,000 words, determined by single test and real machine). Older results are still cut at 1800 words.
- Impact on prompt word caching: every time a new result comes, the previous one changes from full text to truncated, the prefix changes once, and the cache becomes invalid once. It only happens when there are new results and is acceptable.
- Both the chat page and standard calls (`CascadeEngine.kt:105`) use `seed` and benefit from it together.

### B2 real-time voice remains as is

Real-time voice protocols limit the total length of the tool result, which is the source of the 1800 word cap (`DeskLines.kt:6`). Real-time voice is a short version of the text, and this time it is not moving; this is a known limit that is stated in the document.

### B3 was asked for details when applying

No code changes: The taskboard has been taken with the latest 3 step (`DESK_RECENT_LINES`). Using the A1 statement guide, ULTRON-PRO is given to answer the progress if no details are available and no layers are exposed.

## C interface and documentation

- **C1** Settings › Phone › Subtitle for "Want." `call_mode_think_note`，12 In English, the English language is the only language that you can use for chatting and answering conversations. "The model ULTRON-PRO replies with in chat and calls"The rest of the language goes to that.
- **C2** # # I'm sorry `voicecall_ended_background`"Please return to the front desk and continue" and replace it with "Please return." ULTRON-PRO The blog also provides a good idea of the way in which the government is doing business.
- **C3** `docs/features.md` I'm sorry. 86 Sections and `docs/features.en.md` I'm sorry. 74 Section: amend the title to read: "Playing and talking: talking and stopping at any time"/ "Talk while it works: interrupt or stop anytime". The text is ULTRON-PRO For the main language, write as now: Answer, read the progress sheet above the box, ask you to put the card in the conversation, and complete the results in the conversation. Delete the words "one or two words" and "task" are outdated.

## D to be determined: "To process" is another page

The status quo: The "go and deal" on the cards and the "see details" in the progress notes open up the conversation. The type-words there are directly talking to the thing itself, without going through the `ChatViewModel.kt:190`, so the behavior is different from the main conversation.

Options:
1. ** maintains the status quo **: Consider it "the scene where ULTRON-PRO does this." The interface simply makes it look like a live conversation, not another conversation (title, return, empty state).
2. ** has been changed to a read-only process page, **: only steps and images, stop; confirmation and taking over of the question card for the main dialogue is completed, and additional requests are made to return to the main dialogue.

This is the most important change, not in this branch, and when you have a plan, you can go out of the program. A, B, C don't depend on it.

## Anti-regression

Add a Guard Test (Performance)core: Spell back-words (in English)`DeskPrompt.user` and the language,`DeskPrompt.phone`）、`BACKGROUND_PREFIX`、`DeskTools` and `Conversation.context` For the output of the return and reporting cycles, it's said it doesn't exist. `front desk`、`backend`、`background task`、`Front desk.`、`Backstage.`. Whoever writes the internal story into the text that the model can read will fail directly.

The test is now available with the following:
- `DeskPromptTest`
- `ConversationTest`: asserts the word "front desk"
- `VolcRealtimeAgentToolsTest`: asserted the word "front desk"
- `DeskBrainTest`: Supplement the use case of B1, the latest full text, earlier truncation
- `DocsConsistencyTest`
- `prompt-surface/sizes.txt`

## Verify

1. `./gradlew :core:test :app:testDebugUnitTest --continue`
2. It's a real thing
   - Ask ULTRON-PRO to make a long list (more than 1800 words) in the chat. After finishing it, ask for a certain item at the end, and you should be able to answer it.
   - The answer to the question "Where did you see it?" was the first person who said that there was no front, back, taskboard, number.
   - Ask it to do something hands-on and listen to what it says to start.
   - Standard calls and real-time voice calls take one turn each, see what you say.
   - Setting page subtitle; Chinese prompt when the call is switched to the background.

## Landing order

One branch, three times: A (speaks) → B (rememory continuum)→ C (interface and document). Run the test every time you submit it. Match main is up to you, not push it far.
