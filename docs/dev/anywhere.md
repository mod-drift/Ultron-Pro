# Read-only web console: mobile read-only endpoint (ULTRON-PRO Anywhere P0)

This is the first phase of ULTRON-PRO Anywhere. This is only about **: Three read-only interfaces for the Web console. Browser pages and gateway sessions are in the gateway (`companions/relay/console.go`), where deployment and session details are available in LD0KL (English); design and structured discussions are available upstream in issue #372.

Read only - no work, no answers, no cancellations, and no settings on the mobile phone.

## Scope

- **Three new read-only endpoints are added to mobile phones**: conversation list, turns of a conversation (pagination), and running tasks.
- **No change to the execution path**: No new tools, no relaxation of approval, no payment and takeover; the existing task API is still used for answering, dispatching, and canceling tasks.
- **Gateway side**: `/app` page, login session and `/web/api` read-only proxy in `companions/relay/console.go`; the mobile phone is only responsible for the following endpoints.

## Trust Boundary

```text
Browser - HTTPS/Cookie - > relay gateway - WSS (System Pair Channel) - > mobile
                                   │
                          Save cell phone tokens for sessions in the memory of the gateway
```

- The phone still recognizes only `Authorization: Bearer <Phone Access Cards>`And...**Rejected tape `Origin` Request**- (Clears throat) DNS Re-lock. The gateway removes the browser. `Origin` and Cookie, replace the tokens saved at the Internet level and forward them.
- The gateway thus changes from "transparent " to "held a mobile phone token during a session"; the token does not drop, and the gateway is restarted or invalidated. The gateway can still see the content of the transfer (like the existing CLI /TMCP, not end-to-end encryption), and using its own credible gateway is a prerequisite.
- There is no new trust judgment for these three endpoints: they use the same `RemoteAccess` as the existing `/api/v1`, and the failure cooling and private address restrictions remain unchanged.

## HTTP Contract

The authentication method is the same as the task API (`RemoteAccess`), which failed to cool and the private address limit remains unchanged. Read-only endpoints are attached to `/api/v1`:

### `GET /api/v1/conversations?limit=20`

`limit` 1KT-50, default 20. Recent; no content dialogue.

```json
{
  "conversations": [
    { "conversation": "8f…", "title": "Order a high-level ticket.", "updated_at_ms": 1762400000000,
      "pinned_at_ms": 1762400001000, "turn_count": 6 }
  ]
}
```

### `GET /api/v1/conversations/{id}?from=0&limit=10`

- `limit` 1–10, default 8; when `from` is not passed, the last paragraph is returned (open the conversation to see the latest rounds first).
- Returned `from` The first step is to start the process.`total` is the total number of rounds; moving forward `from = Current from − limit`。
- Fields are cut off and marked with `truncated`: The original text of the user, the 2,000, the answer to 4,000, the comment 500, the single entry for 500, the most plug-in for 10. The cut-off number point does not cut half of emoji.
- A page can contain up to 10 rounds, and the total size of a single round is about 35 KB (estimated based on CJK 3 bytes/character). The entire page remains within 1 MiB of a single relay frame.

```json
{
  "conversation": "8f…", "title": "Order a high-level ticket.", "total": 6, "from": 4,
  "turns": [
    { "index": 4, "user_text": "I need you to sign it till the afternoon.", "outcome": "I've changed...", "status": "succeeded",
      "run_id": "…", "steers": ["By the way, choose the window"], "truncated": false }
  ]
}
```

`status` Consistent with the dialogue paper:`succeeded` / `unverified` / `failed` / `cancelled`。

### `GET /api/v1/running`

** includes ** launched on a mobile phone. `status` follows the mission API (`running`, `queued`, `paused`, `waiting_for_answer`, `needs_you`) and `needs_you` indicates that it is to be handled in person (responses, confirmations, taking over). Target 1,000 words, progress 500 words, exceeding `truncated`; maximum 20 bars.

```json
{
  "running": [
    { "conversation": "8f…", "goal": "Collating the to-dos at yesterday's meeting", "status": "running", "run_id": "…",
      "step": 4, "progress": "Reading the meeting minutes", "needs_you": false, "truncated": false }
  ]
}
```

`/api/v1`'s `capabilities` will be over `conversations`, `running`.

## Gateway side

Browser page, login session and `/web/api` read-only agent at `companions/relay/console.go`, as detailed in [`CONSOLE.md`](../../companions/relay/CONSOLE.md). Point: Browser logs in with the same phone, only the sign is stored in the gateway; only these read paths are allowed and only GET is allowed; the `conversations` control table is only enabled when `conversations`, `running` is on `capabilities` on `/api/v1`. Otherwise, the phone is moved up.

## Safety red line (this stage and beyond)

- Payment confirmation and takeover can still only be done on the mobile phone; remote operation must be started by asking.
- Model Key, OAuth token, lock screen PIN, and ADB key are never sent to the browser.
- Web sessions cannot be opened or expanded phone capabilities (accessibility, wireless debugging, Root, sandbox networking, application access list).
- The console can only read and cannot dispatch, answer, interrupt, or cancel via these endpoints.

## Known limitations

- Read-only: Cannot send messages, assign work, answer, interrupt, cancel, or change settings.
- There are no screens, files, file cards, running processes, scheduled tasks, memory/skill settings.
- The conversation content is read as it is: the screen marks, attachment lines, etc. sent by the user at that time are still in the text; each round is truncated (see the upper limit above), and the complete content is still only on the mobile phone.
- No streaming output; the answers seen by the caller only appear after the conversation has been written.
- List sorted by conversation file modification time; no search, top priority, or filtering by task yet.

## Verify

```sh
# Kotlin read-only API and App reading
./gradlew :core:test --tests "com.wangzan101.ultronpro.core.remote.CompanionApiTest" \
  :app:testDebugUnitTest --tests "com.wangzan101.ultronpro.chat.RemoteConversationReaderTest"

# compile
./gradlew :app:compileDebugKotlin
```

## Next step

P1 sends a message to the browser about / workers, interjects, answers, cancellations: apart from the controlled POST white list and CSRF at the gateway, it is also up to the task of API to handle normal conversations on the mobile phone - the existing remote access only recognizes `mcp-` prefix conversations and cannot be written directly on the phone. Screen previews, file segments, SSE are then left.
