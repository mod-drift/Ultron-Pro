# prompts/: Prompts published with the app

All fixed text seen by the model is here; the code no longer writes strings; Unified `core.prompt.Prompts` / `core.prompt.Feedback` reading.
The `{{Name}}` in the text is filled in by the code that reads it (limit, optional value, on-screen name, etc.); missing it will result in an error.

## Layering

| Table of Contents | What is | Where to enter | Who reads |
|---|---|---|---|
| `system/identity.md` | P0 Identity and Posture: Acting on behalf of the user, within the user's authorization, reading before acting, not pretending, just saying |if you don't know System prompt start | `SystemPrompt.identity()` |
| `system/principles.md` | P1 General Principles: Whose word counts, how to complete tasks, answers with evidence, encounters obstacles, finds items, safety; Valid for all screens and all abilities | Immediately following the identity | `SystemPrompt.identity()` |
| `persona/layer.md` | Fixed starting and ending of user personalities: Personalities can change tone/length/wording/format, but cannot change evidence, security, authorization, confirmation, tool rules, nor user messages or authorized actions; The main text is filled in by the user, entering `<persona>` blocks | After the guidelines and general rules, before the capability explanation | `PersonaPrompt.layer()` |
| `persona/style.md` | Personality options correspond to fixed sentences (basic style, friendliness, enthusiasm, emojis, titles and lists, response length, progress notes), each with a key "Options." Value"; Just write how to speak, not what can you do | In the personality block, the command written by the user is before | `PersonaPrompt.layer()` |
| `capabilities/` | P2 Ability descriptions, each ability is one segment; `general.md` are general tools (failure reports, follow-ups, confirmations) and the overall rules for how tasks end. General tools are always present, so they are always placed after the guidelines; `groups.md` Specify which entry entry for several sets of tools (only list the entrances assigned to this task); `handover.md` is the verification process that appears after expanding the screen group, handing it to the user and before order sending; Mobile, web, and sandbox sections only work after expanding in that group; `app-access.md` is the app access rule, only connected to a link after the phone when the user has disabled the app System prompt | `SystemPrompt.assemble()` |
| `tools/` | P3 Each tool has a description (description in the tool definition): how to use, parameters, and how to handle results; When multiple tools share a template, specify `promptFile` | in the tool Tool definition | Tools themselves |
| `entries/` | A brief description of the entry tool when it is stored in its set (one or two sentences: what to do, what other tools will be used after calling); After expanding, switch back to the full text of `tools/`, with the parameter remaining | Tool definition | `ToolRegistry` |
| `feedback/` | Tool results and feedback from the main loop to the model: prompts, error explanations (`failure.<Error code>`), reminders, source tags for references; One key per key | Tool results, context message | Tools, `AgentLoop` |
| `roles/` | Internal role prompts: verification, description screen, positioning, memory extraction, route matching, skill drafts, organizing demonstrations into skills, app knowledge supplement, outcome judgment after submitting answers, AI actions of the mini app, parameter extraction from notifications for mini app data sources, drafting improvement suggestions for the mini app | Each character's own request | Each character |

App, site knowledge, and skills are not here; see `knowledge/` and `skills/`.

## Where to Put It

- The higher you go, the more general and neutral: system/ does not specify specific tools, apps, or technologies; Only write in that capability description if a certain ability is valid.
- If you bind it to a tool (how to use it, parameter meanings, how to handle results), write it into `tools/<Tools>.md`, not system/.
- Rules that only apply when a certain ability is present are written into the `capabilities/<Ability>.md`, with the same switch as that set of tools.
  If a line in the paragraph requires the use of a tool with other capabilities, write `<!-- needs: Tool name -->`: Only that tool is provided to keep this line.
- `system/` Do not click any tool name (checked by testing; Words like tap and back are not counted as English words).
- The description text in the tool results is written into `feedback/tools.md`, and the main loop writes it itself into `feedback/loop.md`; The key is unique in both files, and each key must have code in use.
- Each piece of feedback is self-contained: no spaces at the beginning or end, and the code does not use it to spell it with other characters (`+` or string templates); If you want to group, write the separator in the template and use `{{Occupancy talisman}}` to fill in the other line.
- The system prompt within a task only changes when expanding a set of tools (cache causes each set to expire at most once); Things that change each round (steps, time, which app you're in) don't go into the fixed text here.

## Format

- `tools/`, `system/`, `capabilities/`, `roles/`: A file is a piece of original text, with the trailing and trailing spaces removed when read.
- `feedback/*.md`: Can begin with a `<!-- Explanation -->`; Each bar starts with a single line `## Key` (keys use lowercase letters, numbers, `_`, `.`),
  From below to the next article is the original text, which can be multi-line; blank lines at the beginning and end do not count (so line breaks used for separators should be written in the middle of the template).

## Size

The number of bytes (UTF-8) for each layer is written in the gold sample `core/src/test/resources/prompt-surface/sizes.txt`, for reference only, without a hard upper limit:
The growth after each change appears in the submission differences. Before adding content, check if you can delete the old ones; If it becomes noticeably larger, explain why in the submission.

## After the change

All the text the model sees is golden: `core/src/test/resources/prompt-surface/` (system prompts, tool definitions, feedback, roles) and
`loop-snapshots/` (message sequence from the dummy model playback). Intentional changes are regenerated using `./gradlew :core:test -PupdateSnapshots`,
Reviewed together in the submission; If changes affect model behavior, let's start with a review and comparison. The `prompt_version` in the run log is a summary of the system's prompt and tool definitions for this task,
When comparing evaluation results, prompt versions are distinguished accordingly.

## Tool name

- One screen tool each for mobile phones and web pages (`phone_*`, `web_*`, verbs and parameters are the same); Verbs with the same name share `tools/<Verb>.md` templates, and the `{{Verb}}` in the template is replaced with the tool name of the set;
  When a screen wants its own description, write `tools/<Screen>_<Verb>.md`.
- `capabilities/general.md` Tools without naming any capability (checked by testing); "Which channel to choose" is written in the `channels.md`, only when there are more than two screens.
- Knowledge, skills, and tool names mentioned in prompts must all be currently registered (checked by testing). The old name before the change is changed from `LegacyNames` to the new name according to the rules,
  It is only used to read old things (saved routes, run records, personal skills and practices); when the model calls the old name, it only prompts the new name and does not execute it on its behalf.
