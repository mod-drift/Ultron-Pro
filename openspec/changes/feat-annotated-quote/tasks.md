#Task: Multiple quotes and annotations (annotated quote)

> ** is implemented on the basis of **:`openspec/changes/feat-annotated-quote/design.md` (D1-D6), which corresponds to each article of the plan.
> ** branch **: New feature branch with head #1436 (left slide reference), starting #1436 (`refs/pull/1436/head`); #1436 does not merge alone, finish with this feature and measure with it.
> ** execution mode **: TDD, written down for failure test before realization; individual task is detectable and submitted independently; information submitted in Chinese.

## Global Agreement

- Plain text storage: The new format stores `Turn.userText` as it is, without adding fields, immutable history and prompt word cache (D6 anti-target).
- Backward compatibility: old single-line reference format (unnumbered) is routinely analysed and displayed; new numbered format only appears when " multiple segments " or " noted " (D2).
- The cumulative upper limit of citations is `MAX_CHARS = 1000`; a single citation is ≤ 500 words, a single comment is ≤ 200 words (D2, adjustable during implementation).
- Test commands: core `./gradlew :core:test`; app `./gradlew :app:testDebugUnitTest`.
- Chinese submission information, each task is submitted separately.

## Review Focus (spec does not say, but the input that is most likely to bite people, each is pinned by the test of the assigned task)

1. ** does not parse **: a single quote (unnumbered) from history message must be shown and stripped as it is (task 1, 4 test).
2. **Empty Notes Do Not Leave Lines**：`note` The entries are empty,compose No output `Notes:` Okay, otherwise... compose→parse I don't think it's right. 1 - It's a test.
3. ** quotes are transposed to / number **: parse cannot be miscalculated as a new entry (task 1 test) when the cross line citation starts with "1. " .
4. ** is empty / that cannot read **: When the selection is empty or not read, no empty entries can be added to the list (task 5 test).
5. ** empty list does not send **: Sends the list back to false (task 2 test) when it is empty and free text is not attached.

---

### Task 0: Spike - Confirm that the system selection can capture the selected text (not TDD, output decision-making)

**Files:** Temporary branch test, will not be formally submitted; the conclusion is written back to D4 of design.md.

- [ ] provides `LocalTextToolbar` outside the "Select Text" mode (`MessageArea`) with a "Refer" action, read `TextRange` from the toolbar status, and use `MessageTarget.text` slices to select text, and `Log` to type it out.
- [ ] Truth: Select a text →t→ → → log is the selected paragraph (not the full text).
- [ ] Adjudication to conclusion 1, returns to designK2KT: it is feasible to follow up with the custom selection toolbar; it is not feasible (to get `TextRange`) to read the KK4KT constituency by using the "Floating `Refer to this paragraph' button by the selection of the selection of the selection of the text mode".

### Task 1: core multi-segment type + compose/parseQuotes (pure Kotlin, TDD)

**Files:**
- Modify: `core/src/main/kotlin/com/wangzan101/ultronpro/core/agent/QuoteMessage.kt`
- Test: `core/src/test/kotlin/com/wangzan101/ultronpro/core/agent/QuoteMessageTest.kt`

**Interfaces:**
- Consumes: Existing `From`, `MAX_CHARS`, `clip`.
- Produces:
  - `data class AnnotatedQuote(val text: String, val note: String = "")`
  - `data class Quotes(val from: From, val items: List<AnnotatedQuote>)`
  - `fun compose(quotes: Quotes, words: String, max: Int = MAX_CHARS): String`
  - `data class ParsedQuotes(val quotes: Quotes?, val words: String)`
  - `fun parseQuotes(text: String): ParsedQuotes`
- Format (numbered blocks, only when " multiple paragraphs " or " noted " ; single paragraphs without annotation to remove old single article format):
  ```
  > [Quoting your earlier reply]
  > 1. Tomorrow morning there's a rain..
  > Note: "Tomorrow" here is the day?
  > 2. recommends an umbrella and a clear turn of afternoon.
  >
  You want an umbrella?
  ```
  Tag: Entry Line `> N. `;renewal of multiple quotations `> ` + 3 Space + text;notation lines `> ` + 3 Space + `Notes:`(Blank note full line omitted).

- [ ] **1.1 Writing Failed Test**（`QuoteMessageTest` Add: Unannotated `compose(Quotes(ULTRON-PRO,[AnnotatedQuote("Tomorrow...")]), words)` With old `compose(Quote(ULTRON-PRO,"Tomorrow..."), words)` bytes equal; multiple round-trip `parseQuotes(compose(q, words))` Revert `q` and `words`;no empty comments are generated `Notes:` rows; Multiline quotations/First line by `1. ` Start Entry round-trip No serials;cumulative over- 1000 Press `clip` Interrupted;`parseQuotes` Read old single-line format → `Quotes(from,[AnnotatedQuote(text)])`；`parseQuotes("Check the weather.")` → `quotes==null, words=="Check the weather."`。
- [ ] **1.2 Run test to confirm failure**. Run: `./gradlew :core:test --tests "*QuoteMessageTest"`, expecting FAIL (type does not exist).
- [ ] **1.3 Implementation** `AnnotatedQuote`/`Quotes`/`compose`/`parseQuotes` in `QuoteMessage.kt`; old `Quote`/`compose(Quote,…)`/`parse` is retained as is (the old consumer is not moved).
- [ ] **1.4 Run the test to confirm it passed**.
- [ ] **1.5 Submit**：`feat(quote): Multiple quotes and comments for message type, combination and resolution`

### Task 2: Status migration ChatUi.quote → Quotes? and send (app, TDD)

**Files:**
- Modify: `app/src/main/java/com/wangzan101/ultronpro/chat/ui/ChatUiState.kt`（`:266`、`:274`、`:282`、`:287`、`:330`）
- Modify: `app/src/main/java/com/wangzan101/ultronpro/chat/ui/ChatSendOps.kt` (`quote`/`clearQuote`/`send` and all `quote` in the editing path)
- Modify: `app/src/main/java/com/wangzan101/ultronpro/chat/ui/ChatViewModel.kt`（`:518`）
- Modify: `app/src/main/java/com/wangzan101/ultronpro/chat/ui/ChatComposer.kt`, `ChatScreen.kt`, `ChatDraftOps.kt` (all `quote` references, `rg "\.quote\b"` positioning)
- Test: `ChatSendOps` related tests under `app/src/test/java/com/wangzan101/ultronpro/chat/ui/` (add if they already exist)

**Interfaces:**
- The types of `ChatUi.quote` and `ComposerDraft.quote` are changed to `Quotes?` (`applyTo`/`draft()`/`rebuildForConversation` will be changed accordingly).
- `ChatSendOps` changes to list operations:
  - `fun quote(from: From, text: String)` → Add `AnnotatedQuote(text)` to the existing list (supplied for old signatures, left slide / long by "reference"); empty text is not added.
  - `fun addAnnotated(from: From, text: String, note: String = "")` → Add annotated entries (for selection entry).
  - `fun removeQuote(index: Int)`, `fun updateNote(index: Int, note: String)`, `fun clearQuote()` (clear the list).
- Send: `QuoteMessage.compose(ui.quote, words)` in `send` to `compose(ui.quotes, words)`; `ui.quote != null` judgement to "List is not empty".
- Edit path (`parts.quote`, from `ChatBranch`): v1 Flatten multi-paragraph quotes into combined text during editing (retaining content, losing structure), and does not add a UI for editing multi-paragraphs.

- [ ] **2.1 Write failure test**: `ChatSendOps` single test - add/delete/change comments/clear; empty text is not appended; empty list and no input send returns false; after sending, `userText` is equal to the numbered text of `compose(quotes, words)`.
- [ ] **2.2 Run test to confirm failure**. Run: `./gradlew :app:testDebugUnitTest --tests "*ChatSendOps*"`, expecting FAIL.
- [ ] **2.3 Implementation** For the above types and functions, `rg "\.quote\b"` must be changed one by one to ensure that the app is compiled and passed.
- [ ] **2.4 Run the test to confirm it passed**.
- [ ] **2.5 Submit**：`feat(quote): Quote status extended from single to open list and access sent`

### Task 3: Input area list UI (QuoteChip → QuoteList, app)

**Files:**
- Modify: `app/src/main/java/com/wangzan101/ultronpro/chat/ui/MessageMenu.kt`（`QuoteChip` `:187`）
- Modify: `app/src/main/java/com/wangzan101/ultronpro/chat/ui/ChatComposer.kt` (rendering `QuoteChip`)

**Interfaces:**
- `@Composable fun QuoteList(quotes: Quotes, onRemove: (Int) -> Unit, onNote: (Int, String) -> Unit, modifier: Modifier = Modifier)`
- Each article: vertical line on the left + citation summary (`maxLines = 2`) + single-line comment input box (`TextField`) + delete ✕; when there is a single line and no comments, it will visually degrade to the existing `QuoteChip` (reuse its layout).
- Test tags: list `quote-list`, each item `quote-item-$index`, comment box `quote-note-$index`, delete `quote-remove-$index`.

- [ ] **3.1 Write failed test** (if the repo has a chat UI single test/real machine test directory, add it, otherwise use the real machine test of `testTag`): render 2 items → two `quote-item`; click delete → callback `onRemove(0)`.
- [ ] **3.2 Run test to confirm failure**.
- [ ] **3.3 Implement** `QuoteList`, replacing the `QuoteChip` call in `ChatComposer`.
- [ ] **3.4 Run the test to confirm it passed**.
- [ ] **3.5 Submit**：`feat(quote): List of references to be issued in input area (snippet) + Notes + Deleted)`

### Task 4: Send side display (SentQuote renders multiple segments, app)

**Files:**
- Modify: `app/src/main/java/com/wangzan101/ultronpro/chat/ui/MessageMenu.kt`（`SentQuote` `:214`）
- Modify: `app/src/main/java/com/wangzan101/ultronpro/chat/ui/ChatTurn.kt`（`:242`，`parse` → `parseQuotes`）

**Interfaces:**
- `@Composable fun SentQuote(quotes: Quotes, maxWidth: Dp)`: Light block above bubbles, rendering the "`maxLines=2`" word by article (with one line) "; visuals are consistent when single entries are not noted.
- `ChatTurn` uses `QuoteMessage.parseQuotes(…).quotes` to get the list and pass it to `SentQuote`.

- [ ] **4.1 Write failure test**: A single multi-segment message without annotation displays the same as the status quo; two messages with annotations display two blocks.
- [ ] **4.2 Run test to confirm failure**.
- [ ] **4.3 Implement** `SentQuote(quotes)` and change `ChatTurn`.
- [ ] **4.4 Run the test to confirm it passed**.
- [ ] **4.5 Submit**：`feat(quote): Rendering multiple references and comments above bubbles`

### Task 5: Selection entrance (customized selection toolbar + reference and annotation, app)

**Files:**
- Modify: `app/src/main/java/com/wangzan101/ultronpro/chat/ui/MessageMenu.kt` (Select text mode to provide `LocalTextToolbar`)
- Modify: `app/src/main/java/com/wangzan101/ultronpro/chat/ui/ChatScreen.kt` (action callback to `vm.addAnnotated`)

**Interfaces:**
- Press Task 0 Conclusion: Custom `TextToolbar`(or floating button) Add "reference and comment" action; action from `TextRange` + `MessageTarget.text` Slice selected text, tune `addAnnotated(from, Selected Text, note = "")` Other Organiser
- Selected text is empty after trimming → not appended (Review Focus 4).

- [ ] **5.1 Write failure test**: Select text → trigger action → one more item in the list, the content is equal to the selected fragment; select empty → the list remains unchanged.
- [ ] **5.2 Run test to confirm failure**.
- [ ] **5.3 Implement** entry and slicing logic.
- [ ] **5.4 Run test confirmed.**(Check a paragraph for genuine machine validation) → "Quote and comment."→ list).
- [ ] **5.5 Submit**：`feat(quote): Quote and comment on the list to be issued after text selection`

### Task 6: Documentation and Closing

**Files:**
- Modify: `docs/dev/ui.md` (reference section, by "select text citation and comment, multiple paragraphs sent over and over")
- Check `docs/features.md`/`features.en.md` to see if a sentence needs to be added (consistent with existing citation wording)

- [ ] **6.1 Update `docs/dev/ui.md`** Quoted paragraph, as it stands: Left slide/Long by the quote as a whole, select the quotes of the text "Refer and comment" and multiple paragraphs above the input box.
- [ ] **6.2 Full Test**: `./gradlew :core:test :app:testDebugUnitTest`, expect all green.
- [ ] **6.3 Submit**：`docs(dev): Quote as multiple paragraphs and can be commented upon`
