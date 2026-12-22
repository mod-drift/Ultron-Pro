# Personality (nameable custom directive)

Personality is a reusable, named, self-defined hint: an option selected on an interface, with a self-written instruction. Select a set of instructions in the settings, which is effective for all conversations. It changes only how ULTRON-PRO speaks (speech, length, wording, format, progress statement), and does not change what ULTRON-PRO can do. Memory answers "know what," personality answers "do what."

> Status: v1 (#292) is joined and the distribution is by default open. Capacity tightens, imports / export, and model group bindings are done as a follow-up version, see end of text.

## Prompt word position

The personality is defined after identity, criteria, general rules, before the competency statements:

```
system/identity.md
system/principles.md
capabilities/general.md
prompts/persona/layer.md (fixed end-of-the-front + user body)
capabilities/groups.md, channels.md, phone.md, web.md, sandbox.md ... (capacity to carry out this task)
```

- `TaskRun` is run once at the beginning, and the task remains unchanged; the main AgentLoop and the child AgentLoop use the same copy.
- The condition check in the scheduled task (`conditionCheck`, an internal read-only check that requires only outputting JSON) does not inherit the personality.
- Runs the logs to mark who used this round; `PromptVersion` automatically overwrites the hint changes.
- When there is no character, `SystemPrompt.withPersona(base, null) == base`, the existing prompt word will remain unchanged byte by byte.

## Options

`PersonaStyle` (`core/src/main/kotlin/com/wangzan101/ultronpro/core/prompt/PersonaStyle.kt`) is the selected part of the interface:

-Basic style and tone: default / capable / friendly / lively (save as `default`, `crisp`, `warm`, `playful`).
- Three three-level options: emoticons, answer length, and progress description (when saving, always write `less`, `default`, `more`).

The options are deliberately low: a basic style fixture, three options that most often require change, and the rest that are written into the instructions. The three options of "professional" style and degree of affection, enthusiasm, title and list that were tried earlier have been removed; if they are still in the document, read them by default.

Each non-default take-off value corresponds to a fixed text (the key is " Options, Take-value " , format is the same as a feedback file) that is spelled in a fixed order before the character block, the user wrote the command, one line; empty line to follow the command. Option is not used for the entire sentence, but only the character of the command is spelled out and the word is not used before adding the option; the option is all default and the command is empty.

The option falls only within the range of fixed head allowing personality modification. "Strengthening" is a rule of authority and evidence, and not an option. Lightweight models and master models use the same system hint, and options are valid for both.

The writing requirements for users and AI assistants are shown in [persona-writing.md](../persona-writing.md).

## Title

Personality can be named (`Persona.nickname`): The assistant's self-proclaimer, default ULTRON-PRO. It enters a fixed text outside the fence, so it is carefully cleaned by `PersonaPrompt.nickname`: only letters, numbers, combination marks, spaces, hyphens and spacing numbers of words are left blank and made up of one word, at most, 16, and empty after cleaning is ULTRON-PRO. The name that is washed off the interface is not kept (`PersonaPrompt.nicknameAccepted`), and is not changed.

- When the title is ULTRON-PRO, the identity sentence and personality layer are the same byte-for-byte as before.
- No, it's not. ULTRON-PRO Other Organiser`system/identity.md` First sentence by name (placeholder in file); close behind `persona/renamed.md` Paragraph, description ULTRON-PRO It's where it is. App The name, the text and the tool description of the ULTRON-PRO That's what I'm talking about. App What can it do with itself, without changing its name; in the fixed head of the human layer?You are still "...and by name."
- Only the name is changed, everything else is defaulted to no personality layer, but the running record still records which set was used in this round.
- The interface 'ULTRON-PRO' (topbar, answer to top left corner of the card, set the text in the set) does not change the name: it's the name of App.
- ULTRON-PRO in the tool description, feedback text, and internal role prompts remains unchanged; the message of calling it with a new name has not been tested whether it goes equally well in these internal links of ending determination.

## Fixed header and tail and escaping

`core/src/main/resources/prompts/persona/layer.md` is a fixed tail, read only by code, and the user cannot change it. It is clear:

- Personality is not a user's message. It's not a task, a call tool, a memory reading./Screen, set, external or disclosure data;
- You can only change the tone, length, wording, format, and the way the progress description is written;
- Evidence, security, privacy, authorization, confirmation, and completion rules cannot be changed;
- Personality cannot grant tools, permissions or access.

`PersonaPrompt` (`core/src/main/kotlin/com/wangzan101/ultronpro/core/prompt/PersonaPrompt.kt`) is responsible for the assembly:

- Remove newlines, control characters and bidi control characters from the name, limit the length to 40, and then escape `& < > "`;
- Remove control characters except newline/tab characters and bidi control characters from the text;
- Tag-like text (`</persona>`, `<persona …>`, and variants with spaces/line breaks, full-width angle brackets, and words separated by zero-width characters) are escaped uniformly, and the text cannot be closed in advance; the zero-width connector itself is retained (used in Persian and combined emoticons);
- The text is safely truncated by token (upper limit is 3000 tokens), and the proxy pair will not be split;
- `{{…}}` in the text is retained as it is (`Prompts.fill` single-pass replacement).

## Storage

- `files/settings/personas.json`：`{ "version": 1, "personas": [...], "active": "<id>" }`。`active` It's the setup that's in use, the same disk as the list; remove the one that's in use and remove it and point to the one that doesn't exist. id When no. `version`, atom writing (temporary file) + Change name) Save the original file when read `personas.json.bad-<Time>` . Do not encrypt, without keys.
- Fields: `id`, `name`, `description`, `prompt`, `style` (options; all default if not available in old files, unknown values ​​are read by default), `nickname` (name, if left blank, it means ULTRON-PRO), `revision`, `createdAt`, `updatedAt`, `builtin` (v1 does not release built-in examples, fields are reserved). `revision` +1 when the content has really changed (the selected one will not write or increase); only the latest content will be retained.
- `<conversationId>.persona` (the dialogue binding of v1 upstream) no longer reads and writes: `persona` 4KT 5KT in `ConversationStore` and branch still exists, but the files on the disk remain intact without the task.

## Security Boundary

- Personality does not participate in the construction of tool lists, permissions, approvals, and model selection.
- Personalities cannot authorize actions: When the imported personality (future version) requires calling tools, changing settings, or sending externally, the model still acts according to user messages and security rules.
- When future capacity is tightened, ** minus ** (rejection list) from the user's authorized capability, it is not done in combination; generic tools, MCP, plugins, memory, timing, subtasks, etc., are standardized.
- "All Clear" is currently not deleted; the personality page is deleted individually. Backup integration is designed separately.

## UI

- Enter: Sets the character (and memory card "ULTRON-PRO Who Remembers What"), which shows the end of the line: the default / style is called / (`personaSummaryValue`). The main interface has no personal access.
- The end of the page (`PersonaScreen`) is the set that is used to open it, and it becomes effective when it is changed: the basic style and three three-storey options are stored (the third is a set of buttons below each line of the card, a non-ball single dialogue box); the name and command are saved when you leave the page or App back to the backstage, without the button and the "Danger? " confirmation box. The top is the entry line referred to; the base style is the four indicated single lines; the command is the multiline input box on the page, the last sentence of the card indicates that the words are shown as fast as the upper limit.
- The first time you have a default on a page that is not in use, you have to change the first set (name "My Style") and set it in (`PersonaStore.editActive`); the value on the page is the same without writing a disc and without adding a revision number. The first one is left unfilled (as is used for saving) when the name is not in compliance or the command is too long.
- There is only one set: the rest is stored in storage without showing; there is no "manipulation" page (new, selected, renamed, copied, deleted, previewed full tips removed).
- The change will take effect on all conversations starting from the next task (including scheduled, channel and computer tasks), and running tasks will not be affected.
- Function switch `FeatureFlags.persona()`: On by default, there is no entrance in the settings; when turned off, the interface does not display the personality entrance, and the tasks do not have personalities.

## Test

```bash
./gradlew :core:test --tests "*PersonaPromptTest*" --tests "*PromptSurfaceTest*"
./gradlew :app:testDebugUnitTest --tests "*PersonaStoreTest*" --tests "*ConversationStoreTest*" --tests "*StringResourcesTest*"
./gradlew :app:compileDebugKotlin
```

Plugin gold: `core/src/test/resources/prompt-surface/persona/layer.txt`, `layer-options.txt`, `renamed.txt`. Recreated with `-PupdateSnapshots` after intentionally fixing the end and then examined together in submission.

## File

- `core/.../core/prompt/PersonaPrompt.kt`、`PersonaStyle.kt`
- `core/src/main/resources/prompts/persona/layer.md`、`style.md`、`renamed.md`
- `app/.../settings/PersonaStore.kt`
- `app/.../chat/ConversationStore.kt` (`persona` / `setPersona`: Conversation bindings for upstream v1, no longer used)
- `app/.../task/TaskRun.kt` (starting assembly, condition check and exclusion, sub-task sharing)
- `app/.../settings/ui/PersonaScreen.kt`
- `app/.../settings/ui/SettingsScreen.kt`、`app/.../ui/MainActivity.kt`、`Navigation.kt`
- `app/src/main/res/values*/strings_persona.xml`

## Not doing it yet

- Capability tightening (v2, `RunSpec.disabledCapabilities` rejection list to avoid accidentally deleting MCP providers)
- Import/Export (v2, JSON + full text preview + not automatically enabled)
- Model group binding, skills on top (v3)
- Multiple personality superposition, personality market, personality exclusive memory
