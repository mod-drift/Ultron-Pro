# Output reference

> Achieved: 2026-11-20, submitted 843 f76869, 7 edc0747f (the status quo is what happened at that time).

## Intention

Models produce files (charts, reports, audio, transcribs, etc.) in sandbox `/workspace`, but now:

- The chats do not allow users to see / points directly - only `share_file` is copied to "Dick /ULTRON-PRO" and users have to look in the folder;
- To reference it in subsequent rounds, you can only remember the `/workspace/...` path yourself, which is unstable and unstable.

The user-attached attachments are already in place.`Annex:/workspace/inbox/...` Okay. + Chat Page `AttachmentMessage` Cards. The gap is the "model output" half.

## Target

The following is a list of the most important examples of the "simulation output" and "user-tape attachments" that are available in the same way as "references + talk to /" .

## non-target

- Do not introduce URL scheme (no `ultronpro://` and the like).
- No cross-session persistence: the workspace is isolated by conversation ID and cleared when the conversation ends (this is the current situation).
- The sandbox security boundary does not change (path normalization and link escape interception remain the same).

## Current status (confirmed)

- `/workspace` click "dialogue ID" to "`workspace: () -> String`" (`TaskTools`, comment on "workspace of this mission (Dialogue ID), "the default `"default"`."
- Enter Attachment Walk `AttachmentLines`（`Annex:/workspace/...` Text Lines)+ Chat Page `AttachmentMessage` Render.
- `share_file` to the host "download /ULTRON-PRO" and return to `savedAs` (a name, not a rebleable reference).
- The assistant reply is Markdown (`MarkdownText` rendering), but the renderer does not recognize the image/link in `/workspace/...`.

## Solution

Reuse the `/workspace` path itself as an "output reference" without creating a format. Three blocks:

1. ** Rendering **: Markdown Rendering of chat pages recognizes `/workspace/...` - Photo / Inline Audio, General File Drawing Card (repeated `AttachmentMessage`).
2. ** prompt **: Tell the model "`/workspace` files written, with Markdown images / links, are tuned in chats" and displayed with it rather than `share_file`.
3. ** Tool result **: The output type tool results feature the `/workspace/...` path (mostly the status quo is already in place, so that it is possible to harmonize).

## Decision point

- Reference = `/workspace/...` The path itself, not the URL scheme, not the new line text convention (the assistant reply is originally ​​Markdown).
- Session level: The current "ID cut" repeats the current status, and the conversation is over.
- The rendering layer reuses `AttachmentMessage`, pictures/audio inline, and ordinary file drawing cards.
