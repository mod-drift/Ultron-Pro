#Multi-paragraph quotations and comments: Select multiple sections from a long reply, write a comment for each, and send them back at once

## Why

ULTRON-PRO's response is often long (analysis, reporting, multistep programmes)

- The full ** message ( "reference" to left slide or long menu) cannot be used to capture the concerns;
- Only one quote can be placed above the input box at a time, and you cannot collect multiple quotes at once;
- To say "what does this mean?" "Where did this come from?", it's hard to read the original.

The result is either a general quote (the model cannot capture the exact point) or a series of rounds. Users want ** as a long-form document: paragraph by paragraph, paragraph by paragraph, ** back at once.

One sentence: multiple questions in the ** response, one selection, one comment, one question. **

## What Changes

- Add a new "** citation and comment on **" portal: After selecting a text in the "Select Text" mode, the System Selection Toolbar will be given an "Quote and Annotated" action to send selected footage to the ** to be distributed list above the input box, with ** (first version limited to multiple sections in the same message).
- To-be-sent list: Each item = original text fragment + optional comment input box + delete (✕); order = selection order, no drag and drop sorting. Comment left blank = pure quote.
- When sending, the list + user-enabled free text in the input box is spelled as a ** message from **: multiple paragraphs of the `Refer to + Note' are shown in block text, using the current pure text style ** as userText**, without fields, without caches.
- Existing single references are added to the same list: long-term "Quote " + #1436 (with this feature, no more separate items), single = one in the list without comment, and UI does not do two sets.

## Capabilities

### New Capabilities

- `annotated-quote`: Multiple paragraph quotations and annotations - select multiple paragraphs from one message, attach optional comments to each paragraph, and form a numbered block of text to be sent with the next message.

### Modified Capabilities

- `quote` (existing references): for single references read one entry in the list of pending entries from " one entry above the single input box " , the data model is expanded from a single bar to a list, and format is compatible backwards (the text of a single reference already in the old dialogue is routinely analysed and displayed).

## Impact

- core: `QuoteMessage` adds multi-segment type and `compose/parse` (numbered block format, backward compatible with the old single-segment format).
- app: `ChatUi.quote` from a single bar list; Selection Text mode provides a custom selection toolbar (add `reference and comment ' action to read selected text); add a new list of UI (session + comment + delete) to the input box; send a path to spell the list in the message.
- Behavioural change: one more action after the text is selected; references from a "fine note" to a "multiple list of comments"; sending a drop-off logic is unchanged.

Non-Goals and counter-target see design.
