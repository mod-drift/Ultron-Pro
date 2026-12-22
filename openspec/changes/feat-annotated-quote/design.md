# Design: multiple quotes and annotations (annotated quote)

## Context

Status:

- The Quoted can only be quoted as a whole: `ChatUi.quote: QuoteMessage.Quote?` (single), left slide / long-on-menu, a small bar above the box, and sent with the following sentence.
- Format (`QuoteMessage.compose`): `> [Quoting your earlier reply]` + `> ` per line + empty line + user with maximum 1000 words, ** as it is in userText** (without fields, without caches).
- "Selection text" already exists: long click select text selection system (`SelectionContainer`), only copying is possible.

This design combines "select text" and "quote" and expands "single references" to "multiparts + notes" to "pure text, unfielded, unmoved caches".

## Decision

### D1 data model (core)

```kotlin
// Within QuoteMessage.kt
data class AnnotatedQuote(val text: String, val note: String = "")   // note Empty = Pure Reference
data class Quotes(val from: From, val items: List<AnnotatedQuote>)
```

- All fragments are from the same message, shared `from` (ULTRON-PRO/You).
- The old type `Quote(from, text)` is reserved and is only used for parsing compatibility with the old format; new writing uses `Quotes` (single = `Quotes(from, [AnnotatedQuote(text)])`).

### D2 message format (numbered block, backward compatible)

```
> [Quoting your earlier reply]
> 1. Tomorrow morning there's a rain..
> Note: "Tomorrow" here is the day?
> 2. recommends an umbrella and a clear turn of afternoon.
> Notes:
> 3. Flow Level 5, take care of your clothes.

(User's additional free text)
```

Rules:

- The table header is unchanged (following `From.header`, where the model identifies "the quote + comment below").
- One line per paragraph `> N. ` begins with a citation; when the citation contains a line break, the continuation lines are still prefixed with `> ` (consistent with the existing single paragraph).
- A single line for notes `>    Comment:...`，**Note to empty and row omitted**(First in the example) 2 Leave the paragraph empty. → Do not write an comment line.
- End with an empty line followed by user free text (same as the existing quote + words structure of `compose`).
- The total number of citations follows `MAX_CHARS = 1000`, clip logic is multiplexed, and truncated according to the cumulative length; a single citation is ≤ 500 words, a single comment is ≤ 200 words (adjustable during implementation).

Precision Tags (Perfect Marks)`1.`、`Notes:`# I'm going to die by a single test:`compose → parse → Object` Round trip.`parse` At the same time, it is necessary to:

- Compatible with the old single paragraph format (unnumbered → treated as a reference without annotation);
- The numbering and the comment line are removed when unreading the "user free text" and the original title / is always clean.

### D3 status and sending (app)

- `ChatUi.quote` type changed from `Quote?` to `Quotes?` (to-be-listed), retained with session drafts (same as now).
- Three actions to add/delete/modify comments are added to `ChatSendOps` (extension of responsibilities of existing `quote()`).
- When sending, `QuoteMessage.compose(quotes, words)` is combined into one line and saved as `Turn.userText`; the sending path of new tasks/interruptions/answers remains unchanged.
- List is empty and uninputed Do not send (and now "only when quoted and not written").

### D4 selection entrance (customized selection toolbar)

- Under " Select Text " mode (`selecting == key`), provide `LocalTextToolbar` for messages, add a " Reference and Comment " action to the System Selection Toolbar (reserved copy of / all).
- Action Read: Message `from` and the full text `text` By `MessageTarget` holding;selections by toolbar status `TextRange` Got it. → Slice selected text → `AnnotatedQuote(Selected Text, note = "")` Append List → Exits the selection mode.
- ** portal (decided by spike) **: `TextToolbar.showMenu` does not use custom selection toolbar - Compose 1.7.6 only to give `Rect` and copy / paste, without selection. Amend to read `LocalSelectionRegistrar.current.subselections` + `Selection.toTextRange()` in the "Selection Text" mode, select text with `MessageTarget.text` slices, and a "reference and comment" button moves by the constituency, press the add-on list and exit the selection mode.

### D5 input area UI

- Above the input box: To-be-published list (each: maximum 2 lines of snippet summary + comment input box + ✕); enter free text as usual below.
- When single and unnoted, the visual deterioration is now the "one little strip" (left Blue Line + ✕), without adding a second UI.
- The comment input box is a single line with super long scrolling; the list can be scrolled when there are too many entries.

### D6 non-target / anti-target

- Non-target (v1): Select segments across multiple messages; drag and drop to sort; edit original citations; cite with figures/attachments; annotate rich text.
- Anti-goals: No storage fields, immutable history, and prompt word caching are added; no destruction of the display and parsing of existing single quotation text in old conversations; no addition of a second set of quotation UI in parallel with the existing single quotation.

## Relationship to existing PR

#1436 (left slide whole article reference) is the same function of ** as this feature, **, which is no longer a separate item: its left slide is the shortcut to the characteristic "reference whole article" and its code base (`MessageMenuHost` holds `quote` echo, `QuoteSwipe` gesture) is directly used as the foundation for this characteristic. The branch of #1436 is used as the starting point (or the modification of #1436) and ** is no longer a single combination of #1436**, which is done and measured as part of the cost feature.

## To be determined by those who implement it

- The specific maximum length of a single citation/annotation (the initial value is given above);
- Folding strategy when there are too many list entries;
- After D4 spike is confirmed, the specific implementation path and drop-in range of the selection toolbar will be revealed.
