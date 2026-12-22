# Design: screen map - a clickable page structure diagram for each App, given to the model with APP.md

## Context

The current state of the art (explore) link:

```
Job Start RouteMatcher Find Path (Standing similar to + in text)
  └─ Replayer Unmodified model stepback: screen per step → "Package" + Front-Strench anchor(Most3Paragraph Stable Text) + Element Selector Only Hits
       → ActionExecutor Implementation → It's a "change after action." / Backscreen anchor; no match. Diverged(i) Return Model
RunLearning: Drafting skills / Extracting memory / Draft App knowledge (testing / to / archive)
Run Records → RunEvent.ActionTarget{step, tool, argsJson, target(Selector), before/after(Anchors), effective, ...}
anchor RouteAnchors.texts(snapshot): Package name + stabilize text (go numbers, list content, enter box, go user type, remove 3)
KK0KT<x>/APP.md(text description) +KKKK4KT injection (for model when entering App)
```

Half (relay + anchor + self-learning + screen model + knowledge injection). The missing is ** per App, a clickable screen chart of **: screen entity, cross-tape survival, relative navigation, identity confidence, and **, which uses it as a "page structure" to share with APP.md.

## Core cognition (determining identity caliber and storage)

1. The ** page structure is fixed, and changes in content text **: the identity of the screen = the fixed skeleton (titlebar, label, button, navigation), not the content (list entry, input, user type). Each screen is a ** structure page **, and the content changes without affecting it.
2. **: The screen map is a "page structure" for the model: the screen map is a "page structure" for App, injected with `APP.md`; `APP.md` is a text description (what is this App, pit, technique) and the screen chart is a page structure (what pages are there, where dots go). A pair of complementarys.
3. **, a separate ** for each App, grows from learning to learning, and becomes more and more.

## Goals / Non-Goals

**Goals：**

- One clickable screen image for each App: node = structure page (name + anchor point + level + transfer edge), edge = click navigation (click
- Graphs are deterministically reconstructed from running records; screen recognition zero model calls; names/levels are cached once by model markers; levels are based on votes.
- The diagram follows the APP.md injection model: after identifying which screen is now, give "where are you + the way out of this screen + this App screen list and how to go"
- Replaying image: Full path zero model known to call; double-check and drop screens every step; fail to return "where to leave X+ on screen."
- Relative navigation: current screen → target screen Find the path in the picture, cut the common prefix, and segment the target that has not been completely traversed.
- Misidentification (Mismerge / Misattribution) must be 0.

**Non-Goals：**

- Do not use offline crawlers to pre-crawl the App (do not click through the App in advance, use it while growing).
- No device layer/home screen image (Android starts direct by package name, not required).
- Instead of replacing the existing curated knowledge (APP.md) and route system - screens are " page structure " layers, complementary to APP.md (description), the route continues to function.

**Anti-target (failed if done):**

- Wrong screen / to wrong App: Mistake is worse than not to recognize -- misdirect the model to the wrong place, not to think it was just not helpful.
- Identity determination relies on model labeling on a screen-by-screen basis, leading to out-of-control costs: zero model calls for screen recognition; name/level labeling is cached once and is not marked on a screen-by-screen basis.
- The screen image saves the words typed by the user/save the content/save the coordinates as the identity: only the fixed skeleton + semantic goals are saved.

## Decisions

### D1: Screen entities and images

Screen node (per App, a structure page):

```
Screen {
  id           // hash(app + First anchor signature), certainty, recreate the whole bytes
  app // package name slug
  name // synonym (model sign a cache; default can take a place name from anchor)
  anchors // Stabilization Bones Text Collection (cross-access merger) + each landed count
  levels // home/top/inner votes (majority, tie None)
  transitions  // (Actions, Semantic Targets, Effects, Which screen?) → count + off_track
  visits, status // provisional | confirmed
}
```

Transfer side of effect {navigated, state_changed, none, left_app, unknown}: Changed but not changed = state_changed, changed screen = navigated, jumped to another App = left_app.

### D2: Screen recognition (identity) - fixed skeleton + rarity, zero model call

For Current `ScreenSnapshot` Smoke.**Stable skeleton text collection. S**(Reuse) `RouteAnchors.texts`: Go to numbers, go to lists/Scrollable content, enter boxes, typed text to users, with title bar only/Tab/button) against the saved screen, press `(Multiple, Coverage, Rareness)` Sort most like, trust below threshold returns None。

- Coverage = |S ∩ anchors| / |anchors|;species = Σ 1 / max(1, How many screens did that text appear?)— "Yes, I am."/"Returns" are everywhere, hardly evidence.
- It's a program, it's not a model; below the threshold is "not known" and it's not guessed.
- The skeleton caliber is the core of D: the content will change, but the skeleton will not change, so only the skeleton will be recognized for screen recognition and mapping.

### D3: Semantic name/level - not included in this version (decided)

The screen identity is described by the bone-mounted anchor, **, which is the name of the screen, and there is no need to allow visual models to mark a synonym for the screen. `ScreenNode.name` / `ScreenNode.levels` fields are kept and the current version is left blank for subsequent displays if necessary. Levels (home/top/inner) do not vote in the same version.

### D4: Mapping - replay running records, deterministic, real-time read-only

- End`RunLearning` Replaying this run `RunEvent` Flow:`ActionTarget` It's... before/after Each visit / The real-time side runs in the same logical memory (without writing disks) and ends up in the disc — the conclusion is that there is no "one but one" to repeat.
- Screen id Use `hash(app + First anchor signature)`, reset to fix → Whole reconstruction is the same bytes (verifiable, integral) `rebuild` Again.
- The building materials are the backbone anchor of `ActionTarget.before/after`; if rare, "scatter of the whole skeleton text of each screen" is required to expand the operation record capture (compatible with the existing recording format and fielded).

### D5: Playback and connection

- Play back each step: Read the screen → `identify(snapshot)` to identify the current screen and check it with the `before` anchor point of that step of the route (recognized screen == expected screen, or the anchor point is still hit); after executing the action, `identify` identifies the screen drop, if the screen drops unexpectedly, try again (if it still doesn’t work, then Diverged).
- The current return case is being upgraded from "N" to "X (or not recognized) on screen, from which the Tuley passes through these paths to /'s target screen."

### D6: Relative navigation

Gives the current screen to `a` and target screen to find the shortest path for `a→b` in the diagram:

- If two routes have a common prefix, cut off the common part (continue from the current screen) - there is no need to start over from the beginning when changing routes.
- This is the core of "better-smart": the route is a description of the whole path, and the map is the middle of the puzzle.

### D7: merge gate / confidence

Two levels must be used for 0 (as `screen-map` self-check / tests, not as running indicator):

- **wrong-merge**: Two screens marked with different semantic names are regarded as the same screen.
- **wrong-owner**: The event is returned to the wrong App (allowed by system / unknown, but not remembered).

The sub-trust recognition returns None, which is also a function of the level running.

### D8: Storage and injection - given to the model with APP.md

- **Storage**: One structure file for each App, placed together with `APP.md` (`knowledge/apps/<x>/`). The image is generated by the machine and is writable (saved separately from the read-only curated `APP.md`, see below).
- **Injection**: When the model enters the App (now the step of injecting `APP.md`), **inject together**:
  - `APP.md` - text explanation (what it is, pitfalls, techniques).
  - Screenshot - Page structure (which pages, points, where to go), replaying as a compact " map " text section, cut off over a long period (the list of elements cannot be squeezed out).
- ** writes **: Atom writing + revision verification (following the `AppKnowledgeFiles` / `FileRouteStore` precedent); reading and writing failure is equivalent to "no screenshot" and the job is the same - all failures are counted without impact on the job.
- Specific placement: curated in `resources/knowledge/apps/<x>/` (read-only), the screen image grown by self-learning is written in the writable area `files/knowledge/apps/<x>/` (same level as `files/knowledge/app-drafts/` of AppKnowledgeFiles), merge the two when injecting.

### D9: Update of page and "One Page Multistructure"

** page changes (update /) - not by version, by "Return safe if you can't recognize": **

- Playback screen + element selectioner only hit + drop screen check: old route does not misread new page, only "failable return model"; continuous miss decommissioning route, LRU phase-out (as it stands).
- The screen is not matching → Return "not known" and back to normal screen; the new structure was re-enacted (self-healing) during subsequent normal tasks.
- Screening of the vote (default count, hierarchy): Old evidence is naturally replaced by new evidence without a visible "/ version expired" field.
- From 'nearest 'when needed N The sub-runs of the window are fully rebuilt (confirmity), with the old screens being automatically phased out for a long time.

**Two structures on one page - three levels of processing according to the degree of difference:**

1. Changed to content (empty list vs has content): Like skeleton, only bone structure, without impact.
2. The structure changes but the sharing skeleton (with / without banner, login state, folding development, AB variant): the covering threshold < 1.0 tolerates part of the missing part; the anchor = and aggregates + count, stabilizes part weight, and occasionally the fraction is subject to rare drops .
3. The structure is really disjoint (both skeletal skeletal, such as two sets of navigations after the login): split into two screens (which are more than separate, not wrongly) and the figure "this page has two types of A/B" and identifies which one is going.

**: The break-up is only redundant (innocent, followed by a condensation of anchors); the missharing = two different pages are considered one, navigational error (danger). merge gate (wrong-merge must stop 0) from only "wrong" and the direction of the break-down is not set as a threshold.

### D10: Decision left to the builder (can be self-determined, does not affect the direction)

- The specific format (JSON, serialized into compact text when injected) and file name of the screen structure file.
- The "Oilpoint Signature" method for screen id (the previous clips are accompanied by Hash / and a full skeleton assembly of Hash).
- The confidence threshold for screen recognition and the initial value of the "regulating / overtook /" weight (the default, the true tone) is given first.
- Truncation/folding strategy of screen images during injection (complete skeleton vs. only the currently reachable screens).
