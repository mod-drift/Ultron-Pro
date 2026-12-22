# Design: Cross-screen loop primitive `do_each`

## Context

The current mass capacity matrix (explore) concludes:

| Tools | Screen | Shape | Can you recycle? |
|---|---|---|---|
| `do_steps` | Single Screen | Linear batch (with expect condition) | No (specify same screen) |
| `phone_run` | Crossscreen | Linear sequence (30 command, re-targeting article by article) | Yes |
| `web_script` | Web | A full JS program | Yes (threshold: writing procedure) |
| `phone_wait` / `web_wait_for` | Screens | Conditions are waiting | - (can save the question, but be left behind) |

True record evidence (in the form of a document)`20261114-223716-79pbvk`"Look at the ads for benefits":35 Wheel = 3 An ad. ×(Waiting for a round of questioning) ~5 + Off ×3 + - Yes. ×1); distribution of tools `wait` 9`phone_observe` 8`phone_tap` 12`phone_wait` 2`do_steps` 0`phone_run` 0;inputs token 15K→148K(History) O(N²)95% Cache.

Hole to fill: no "cross screen" shape on the side of the phone; no "repeated" on the decision-making level→"The teachings of mass are taught by `effect`/`guard` Pull backwards.

## Goals / Non-Goals

**Goals：**

- A `do_each` original language, not related to the surface, means a crossscreen cycle such as "Opening the Zoomback XN".
- Declarative, low threshold - like `do_steps` it is an array of steps, not a JS program.
- The loop body reuses the step semantics of `do_steps` (expect conditional waiting, local verification, stop on failure, controlled action gate).
- Decision-making level: The language level is the church "repeat do_each" and is not operational.

**Non-Goals：**

- Do not repeat the identification/planning phase during runtime (subsequent direction; this design only leaves the summary form without identification logic).
- Do not change `web_script` (reserved as an escape port for any program that cannot be covered by do_each).
- No parallel sub-agents, "A one agent." (That's a parallel issue, handing over).

## Decisions

### D1: The loop structure surface has nothing to do, only item positioning and action execution dispatch

`do_each` It's a tool (`Verb.DoEach`The next one is the next one. → Skip done → Execute Cyclical → Discontinuation of judgement → (a) The following are the main areas of the project:

- **item positioning**: The mobile phone matches on the a11y tree (role/text/resourceId + optional container), and the web page matches on the DOM (cssSelector/role/text).
- **Action Execution**: Go to the existing `ActionExecutor` (`phone_tap`/`web_tap` already share the execution and recording path).

`mixed_surface` determines that to follow `do_steps`: item and body in `do_each` must be on the same screen and mixed directly.

### D2: Loop Head = visible `@item`, not hidden "open"

The loop is a complete single-entry step series of **, with the first step usually "opening the current entry" and using a special reference to `@item` as the item that is located in this cycle; the last step "return list" is written by the model itself in body (usually `back`). This is more flexible than "engine invisible opening + hidden return":

- "Try it up.→Say hello.→Return:`body = [ tap @item, tap "Say hello.", back ]`。
- "Runting in situ" (rolled collection, batch read, not leaving list): `body` does not use `@item`, nor `back`, which is the same.

** was replaced by **: The hidden engine open/return - less template for `@item` - but more obfuscated by blocking the variant "some cycles do not open / and do not return" and adding an `navigate` field to the switch.

### D3: Parametric shape (draft, prototype will be collected later)

```
do_each(
  item: ItemPattern,        // {role?, text?, resourceId?, cssSelector?} Press screen to fetch fields
  body: [Step],             // Steps per article; available @item
  until?: Until,            // {count: N} | {text: ...} | Default "no more entries and reveal "What the hell?"
  skip?: Skip,              // {text_matches: ...} Skip the item in your life
  reveal?: "scroll"|"none", // Scroll more when undoed entries are not found on the current screen (list task default) scroll）
  max_items?: N,            // Security ceiling (deficient from ceiling per redeployment)
)
```

`Step` Reuse `do_steps`/`phone_run` Step shape (tap/type/scroll/swipe/key/back/wait/assert/observe) and with `expect`/`expect_gone`/`wait_stable` Conditions are waiting -- so that the "button" is in the middle of the ad. body One step in the way, not the outside. 14 Second round of questions.

### D4: round-by-round guard and compact summary

Each cycle follows the normal execution and recording path, following the `BatchRunner` stop rule: body step failure, app transition, need for visual review, expect failure, until hit - all stopped and recorded in which step. ** key **: After the model is given a ** compact summary, **, not step-by-step:

```
{ done: 3, failed: 0, skipped: 0, stopped_at: null,
  per_item: [ {i:1, ok, note:"Say hello."}, {i:2, ok, ...}, {i:3, ok} ] }
```

The model calls back to the end of the N article, and the N wheel is turned into a 1 wheel -- this is the return of the "think once, execute many times" falling on token.

### D5: Boundary with existing tools (a one-sentence criterion for teaching models)

| scene | Use |
|---|---|
| Identification of steps within one screen (filling a form) | `do_steps` |
| A few screens of a fixed line. Go over | `phone_run` |
| ** does multiple entries (opening operation back) for the same action | **`do_each`** |
| Any application / data transformation / multiple tags (pages only) | `web_script` |

`do_each` does not replace `do_steps`/`phone_run`, which is "linear"; `do_each` is "cycle". `web_script` is permanently retained, but `do_each` has deteriorated to a very small number of random program mouths after covering 90% of its "lines-by-point" usage.

### D6: The decision-making layer only talks about the language (does not move the runtime)

1. `capabilities/batch.md` Add: "When the same action is done for multiple entries (dot-by-dot operation returns, e.g. greeting each other, receiving benefits by each article), do it at a time with `do_each`, and not at a turn
2. `feedback/loop.md` It's... `guard.same_state` Exempt fromIf you are deliberately going through items one by one, carry on."...and then, "...going through items one by one, **put the remaining items in one do_each call instead of doing them one at a time**
3. Add a new `tools/do_each.md` with a true example of the type of delivery (telephone greeting back x N).
4. Do not move: do not add a "continuous 3 repeat action" test, and do not add a new schedule phase.

## Risks / Trade-offs

- ** "Find Next, Skip Done" is the hardest thing about the engine, ** (see Q1): Every time a ref changes, it has to be weighed by the text/resourceId/ position, and the same name is not the same. The prototype runs through this point and then finalizes.
- ** failure synonym **: failed to deliver a greeting, stopped or jumped on? Default "Stop and Reporting" (Security), `on_error: skip` as optional (see Q4).
- ** Return List does not always back**: body is the last step written by a model, and the engine is only responsible for "repositioning item after return, if not stopping" and does not guess how the model returns.
- ** changed the word "repeat" from a card dead signal to a mass signal, possibly releasing the exemption from **: guard when it was "by article" and then "using do_each" instead of "a model that misjudges a loop and is actually circular, the `do_each`-based until/max_items is not so limited as to be worse than it is now.

## Migration Plan

Add a tool + two text changes for the hint, and no stock data migration. Rolling back = Unsubmitting; the model will not be transacted before being taught to `do_each`, and the behaviour is consistent with today.

## Open Questions

- **Q1 Stabilisation Key (protocol validated) ✅）**：item What's the heavy key? How does it distinguish between the same name entries? Prototype. `core/.../agent/EachCursor.kt`（+ `EachCursorTest`Run through:**`role|name`♪ The same name is retreating ♪ `role|name#k`(Serial number of container)**. Key findings:`resourceId` In reality. a11y It exists in a tree but...**List Entry Consistency**——N The same card. widget Type,resourceId It's the same. It doesn't make any difference. 1 and 2 "Priority" is denied. resourceId」。ref Every snapshot re-aligns, not working. The only name entry key is not related to location (the list is also re-numbered); the real name is only at the bottom of the position. The remaining border: the list scrolls / The location key will expire when the entry is removed - to be included Q2（reveal）。
- **Q2 reveal Semantics (prototype validated) ✅**`ScrollCursor` Run-off conditions = "Just once, and this time there's nothing new on the screen. contentKeycontentKey`role|name`) cross-roll stabilization: the entry key of the roll-out screen is unchanged and not redacted;`ordinal`Positions depend on, roll over, fail as cross-screen. Boundaries: same name entry condensed into "do it once" -- element information is not enough to cross the scroll to distinguish between two same-name entries, and root is more detailed. item Match Jean contentKey The only, not by keys.
- **Q3 In situ cycle (protocol validation) ✅）**: do not open a loop (rolled collection, batch read)/(Received)**No new mechanism required.**— Executor only cares about "this is not working" and moves up the list when removing it in situ, but contentKey No change. The cruise is heavy.v1 Direct support.`body` No, I'm fine. `@item`/`back` .`EachRunnerTest.inPlaceRemovalDedupsWhenItemsShiftUp`）。
- **Q4 on_error(Pretocol validated) ✅）**：`stop`"Safe default, failed one." done, leave it to the upper level to try again, and then stop doing it) `skip`"And I remember my failure. doneKeep doing the back. v1 Exposure;`EachRunner.OnError` Run through both. Summary includes `done/failed/stoppedAt/perItem`。
- **Q5 Relationship with do_steps**: Will do_steps eventually converge to the `count=1` special case of `do_each`, or will it coexist in the long term? This design coexists first, and then converges after observation and use.
