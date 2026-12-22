# Task: screen map

> ** is implemented on the basis of **:`openspec/changes/feat-screen-map/design.md` (D1-D10), which corresponds to each article of the plan.
> ** branch **: `worktree-screen-map` (independent worktree, do not move main). One-time completion, no duration.
> Missions are listed in order of dependence and each task is independently measurable and independent; and with TDD (defeating failure test).

## Global Agreement

- New module: core side `com.wangzan101.ultronpro.core.screen.map`; app side downloaded disk `app/src/main/java/com/wangzan101/ultronpro/knowledge/`.
- Reuse `RouteAnchors.texts(snapshot)` for screen recognition (fixed skeleton: remove numbers, remove lists/scrollable content, remove input boxes, remove user-typed words, leaving only title bar/label/button).
- Screen identity certainty: screen id = `sha256(app + "\u0000" + First bone anchor signature.)` Pre-Concept 16 hex;reconstructing the same operating records twice → Bytes Same (as a whole) `rebuild`）。
- Serialization using kotlinx.serialization (example: `RouteCodec` of `core/learn/replay/Route.kt`).
- Test command: core single test `./gradlew :core:test`; app single test `./gradlew :app:testDebugUnitTest`.
- Chinese submission information, each task is submitted separately.

## Review Focus (the specifications are not written, but the input that is most likely to bite people, each item is nailed by the test of the assigned task)

1. ** recognizes the **: When two screens share a common text such as "Fixure / returns to / settings", it must not be relied upon to make two screens the same - rareness must be given down (task 2 test).
2. ** below the threshold does not guess **: When only a blurted anchor is available on a screen, or when this is not available in a chart, `identify` must return to None, rather than hard-matching the nearest screen (task 2 test).
3. ** One Page Two Structures **: The Bones still match (covering threshold < 1.0); The Bones are deformed to two screens when they are true to disjoint (task 2, 3 test).
4. The old ** page update is the old **: a retry without a drop screen is not correct and does not continue (task 7 test).
5. ** reading and writing failure is equal to **: When a / file is damaged by / conflict, the recognition and injection are normally emptied without impact on the mission (task 6 test).

---

### Task 1: Screen entity + deterministic screen id (core)

**Files:**
- Create: `core/src/main/kotlin/com/wangzan101/ultronpro/core/screen/map/ScreenNode.kt`
- Test: `core/src/test/kotlin/com/wangzan101/ultronpro/core/screen/map/ScreenNodeTest.kt`

**Interfaces:**
- Produces (used for subsequent tasks):
  - `enum class TransitionEffect { NAVIGATED, STATE_CHANGED, NONE, LEFT_APP, UNKNOWN }`
  - `data class Transition(val action: String, val target: String?, val effect: TransitionEffect, val to: String?, val count: Int = 0, val offTrack: Int = 0)`，`key()` = `(action, target, effect, to)`
  - `data class ScreenNode(val id: String, val app: String, val name: String = "", val anchors: Map<String, Int> = emptyMap(), val levels: Map<String, Int> = emptyMap(), val transitions: Map<String, Transition> = emptyMap(), val visits: Int = 0, val status: String = "provisional")`
  - `object ScreenId { fun of(app: String, signature: String): String }` —— sha256 truncation before 16 hex
  - `object ScreenNodeCodec { fun encode(n: ScreenNode): String; fun decode(s: String): ScreenNode }`

- [ ] **1.1 Write failure test**: `ScreenNodeTest`——`ScreenId.of` is the same as input twice, different apps/signatures, stable (does not change with time); `ScreenNodeCodec` round-trip (encode→decode equals the original object); `Transition.key()` five-tuple is consistent.
- [ ] **1.2 Failed to run test to confirm** (class does not exist). Run: `./gradlew :core:test --tests "*ScreenNodeTest"`, expect FAIL.
- [ ] **1.3 implements `ScreenNode.kt`**: the above table type + `@Serializable` annotation, `ScreenId.of` is truncated by `sha256(app + "\u0000" + signature)` to 16 hex, `key()` is calculated internally by `Transition`.
- [ ] **1.4 Run the test to confirm it passed**.
- [ ] **1.5 Submit**：`feat(screenmap): Screen Entity and Determination Screen id`

---

### Task 2: Screen recognition `ScreenRecognizer` (core, pure function zero model call)

**Files:**
- Create: `core/src/main/kotlin/com/wangzan101/ultronpro/core/screen/map/ScreenRecognizer.kt`
- Test: `core/src/test/kotlin/com/wangzan101/ultronpro/core/screen/map/ScreenRecognizerTest.kt`

**Interfaces:**
- Consumes: `ScreenNode`, `RouteAnchors.texts` (`core/learn/replay/Route.kt`, signature `fun texts(s: ScreenSnapshot): List<String>`)
- Produces:
  - `data class Recognition(val id: String, val confidence: Double, val matched: Set<String>)`
  - `fun identify(texts: Set<String>, nodes: List<ScreenNode>, confidenceMin: Double = 0.5): Recognition?` —— Press `(Multiple, Coverage, Rareness)` Sort best, confidence below threshold returns null;See design D2。

**Rareness**：`rarity(text) = 1.0 / max(1, The text How many nodes? anchors Come in.)`；`confidence = Coverage`（|S∩anchors| / |anchors|) and the rare weighting, with the specific weight given first `0.5*Coverage + 0.5*Rareness is one.`♪ Real time re-align ♪design D10）。

- [ ] **2.1 Write failed test**: `ScreenRecognizerTest` coverage——
  - Multiple anchors on the same screen are hit, yes; one anchor is missing (coverage still meets the standard) and still is (a page and two structures are "missing" banner);
  - Universal text ( " OK" "Return") appears on multiple screens with rare downgrading rights, not because it recognizes two screens as the same (Review Focus #1)
  - Only blur anchor point / no screen in the picture → returns null (Review Focus #2).
- [ ] **2.2 Run test to confirm failure**.
- [ ] **2.3 Implement `identify`**: First filter out the skeleton text collection according to the caliber of `RouteAnchors.texts`, and then sort by coincidence/coverage/rarity; if it is lower than `confidenceMin`, return null.
- [ ] **2.4 Run the test to confirm it passed**.
- [ ] **2.5 Submit**：`feat(screenmap): Screen recognition (Bonest anchor)+Overwrite+Rareness+Trust)`

---

### Task 3: Map building `ScreenMapBuilder` (deterministic reconstruction from running records)

**Files:**
- Create: `core/src/main/kotlin/com/wangzan101/ultronpro/core/screen/map/ScreenMapBuilder.kt`
- Test: `core/src/test/kotlin/com/wangzan101/ultronpro/core/screen/map/ScreenMapBuilderTest.kt`

**Interfaces:**
- Consumes: `ScreenNode`, `Transition`, `RunEvent.ActionTarget` (`core/run/record/RunEvent.kt`, including `before/after: Anchors`, `tool`, `target`), `RouteAnchors`
- Produces:
  - `class ScreenGraph(val app: String, val nodes: Map<String, ScreenNode>)`，`fun nodes(): List<ScreenNode>`
  - `class ScreenMapBuilder { fun apply(runId: String, events: List<RunEvent>): Map<String, ScreenGraph> }` - returns "app slug graph"; visit/ screens and transfers side (effect is classified in design D1).

**effect category** (`RunEvent.ActionTarget` two adjacent anchor points): before package name ≠ after package name → LEFT_APP; after screen id ≠ before screen id → NAVIGATED; effective and on the same screen → STATE_CHANGED; otherwise NONE.

- [ ] **3.1 Write failure test**: Give a synthetic `RunEvent.ActionTarget` sequence (two screens, one click to change the screen), and assert that the output map: the screen id is confirmed, the transferred edge action/target/effect/to is correct, and the visits count is correct; **The same batch of events is run twice → the two `Map` are the same byte after serialization** (deterministic, design D4).
- [ ] **3.2 Run test to confirm failure**.
- [ ] **3.3 Achieved `apply`**: in order of events visit before/after（`ScreenId.of(app, First bone anchor signature.)` Screen, signature = Stable stratification of skeleton text;matched Time status provisional→confirmed、anchors Count +1、levels Counting of votes; shifting sides key Go to count again.
- [ ] **3.4 Run the test to confirm it passed**.
- [ ] **3.5 Submit**：`feat(screenmap): Rebuild screenchart from the operational record certainty`

---

### Task 4: Relative navigation `ScreenGraph.path`

**Files:**
- Modify: `core/src/main/kotlin/com/wangzan101/ultronpro/core/screen/map/ScreenMapBuilder.kt` (or disassemble `ScreenGraph.kt`)
- Test: `core/src/test/kotlin/com/wangzan101/ultronpro/core/screen/map/ScreenGraphTest.kt`

**Interfaces:**
- Consumes: `ScreenGraph` (Task 3)
- Produces:
  - `fun ScreenGraph.path(from: String, to: String): List<Transition>?` —— BFS shortest path; return null if unreachable
  - `fun commonPrefix(a: List<Transition>, b: List<Transition>): Int` —— Common prefix length (for playback to connect to the common part of the picture, design D6)

- [ ] **4.1 Write failure test**: Return the correct transfer sequence if the path exists; return null if it is unreachable; `commonPrefix` gives the correct length when the two paths have a common prefix.
- [ ] **4.2 Run test to confirm failure**.
- [ ] **4.3 Implementation**.
- [ ] **4.4 Run the test to confirm it passed**.
- [ ] **4.5 Submit**：`feat(screenmap): Figure relative navigation and public prefix`

---

### Task 5: Map rendering `ScreenMapRender` (compact map text for the model)

**Files:**
- Create: `core/src/main/kotlin/com/wangzan101/ultronpro/core/screen/map/ScreenMapRender.kt`
- Test: `core/src/test/kotlin/com/wangzan101/ultronpro/core/screen/map/ScreenMapRenderTest.kt`

**Interfaces:**
- Consumes: `ScreenGraph`、`ScreenNode`
- Produces:
  - `fun renderPosition(graph: ScreenGraph, currentId: String?): String` - "You are on the X screen" (or you cannot recognize the space of the time)
  - `fun renderMap(graph: ScreenGraph, currentId: String?, maxScreens: Int = 12, maxChars: Int = 1200): String` —— Screen List + Move side from the current screen ( "points") X → Present. YThe list of elements cannot be squeezed out, but the list of elements is not cut.design D8）

- [ ] **5.1 Writing Failed Test**: Render the "screen name" + From the current screen, "Steps" `maxScreens`/`maxChars` cutting;charting empty/The blogger says that he is not aware of the fact that he returned to the empty string or that he is in the "no map" position.
- [ ] **5.2 Run test to confirm failure**.
- [ ] **5.3 Implementation**.
- [ ] **5.4 Run the test to confirm it passed**.
- [ ] **5.5 Submit**：`feat(screenmap): Screencharts rendered into compact maps for models`

---

### Task 6: Store `ScreenMapStore` / `FileScreenMapStore` (core interface + app placement)

**Files:**
- Create: `core/src/main/kotlin/com/wangzan101/ultronpro/core/screen/map/ScreenMapStore.kt` (interface)
- Create: `app/src/main/java/com/wangzan101/ultronpro/knowledge/FileScreenMapStore.kt`
- Test: `app/src/test/java/com/wangzan101/ultronpro/knowledge/FileScreenMapStoreTest.kt`

**Interfaces:**
- Consumes: `ScreenGraph`、`ScreenNodeCodec`
- Produces:
  - `interface ScreenMapStore { fun load(app: String): ScreenGraph?; fun save(app: String, graph: ScreenGraph); fun apps(): List<String> }`
  - `FileScreenMapStore(dir: File)` - download `files/knowledge/apps/<app-slug>/screens.json`, atomic write + revision verification (precedent `AppKnowledgeFiles`); read failure/damage → `load` returns null

- [ ] **6.1 Write failure test**: save → load round-trip; atomic write (write half of the old file without damaging the old file); revision conflict does not overwrite; damaged file → load returns null without throwing (Review Focus #5).
- [ ] **6.2 Run test to confirm failure**.
- [ ] **6.3 Implementation of interface and placement**.
- [ ] **6.4 Run the test to confirm it passed**.
- [ ] **6.5 Submit**：`feat(screenmap): Screenboard Dropboard (atom writing)+revision）`

---

### Task 7: Playback and pick up pictures (`Replayer` recognizes the screen + retries if it falls on the wrong screen + returns the copy)

**Files:**
- Modify: `core/src/main/kotlin/com/wangzan101/ultronpro/core/learn/replay/Replayer.kt`
- Modify: `core/src/main/kotlin/com/wangzan101/ultronpro/core/agent/RouteReplay.kt`
- Test: `core/src/test/kotlin/com/wangzan101/ultronpro/core/learn/replay/ReplayerScreenMapTest.kt`

**Interfaces:**
- Consumes: `ScreenRecognizer.identify` (task 2), `ScreenGraph`/`ScreenMapStore` (task 3/6), existing `Replayer` (`core/learn/replay/Replayer.kt`)
- Produces: `Replayer` Every step of the way. `identify` Check before Screen (Recognitioned Screen) == Expected, or anchor still hit; after movement `identify` Unexpectedly drop screens again (still wrong) Diverged）；`RouteReplay` The return case is from "No. N Step failure to "Flind screen" X + The way out of this screen."`ScreenMapRender.renderMap`）。

- [ ] **7.1 Writing Failed Test**: Wrong screen → Try again. → Still Wrong Diverged and `executed` Semantics Correct (Symmetrical)Review Focus #4;and right. → Completed; return case contains "Left on screen" X / This is where we can go."
- [ ] **7.2 Run test to confirm failure**.
- [ ] **7.3 Implementation**: Connect `identify` to the before/after check of each step of `Replayer.run`; add an error screen and try again; spell `renderMap` for the Diverged branch of `RouteReplay.run`.
- [ ] **7.4 Run the test to confirm it passed** (and run `:core:test` in full to confirm that the existing playback test has not been changed).
- [ ] **7.5 Submit**：`feat(screenmap): Backplay Diagram (Class recognition)+Error Retry+Return the map)`

---

### Task 8: Knowledge injection (screenshot along with APP.md)

**Files:**
- Modify: `core/src/main/kotlin/com/wangzan101/ultronpro/core/agent/AgentLoop.kt` (`injectKnowledge` and `appendRuntimeState` area)
- Modify: `core/src/main/kotlin/com/wangzan101/ultronpro/core/agent/ContextBuilder.kt` (if injected here)
- Test: `core/src/test/kotlin/com/wangzan101/ultronpro/core/agent/AgentLoopScreenMapTest.kt`

**Interfaces:**
- Consumes: `ScreenMapStore.load`、`ScreenRecognizer.identify`、`ScreenMapRender.renderPosition/renderMap`
- When Produces: enters a App (available), `APP.md` is added to the screen (page structure); first, when you recognize the current screen, give "where you are" and then "screen list + how to get from here".

- [ ] **8.1 Write failure test**: Give an App with an existing image and a recognizable snapshot, and assert that the injection context contains APP.md text + screen image text; when the image is empty/failed to read, it will not be injected, and the task will continue as usual.
- [ ] **8.2 Run test to confirm failure**.
- [ ] **8.3 Implementation**: Add `renderMap` after the existing `injectKnowledge` path (`APP.md` injection point); bring `renderPosition` in `runtimeState`.
- [ ] **8.4 Run the test to confirm it passed**.
- [ ] **8.5 Submit**：`feat(screenmap): Enter App Always. APP.md Injecting Page Structure`

---

### Task 9: Closing long graph (`RunLearning` replay running record update graph)

**Files:**
- Modify: `core/src/main/kotlin/com/wangzan101/ultronpro/core/agent/RunLearning` (or `app/.../task/RunLearning.kt` corresponding wiring)
- Modify: `app/src/main/java/com/wangzan101/ultronpro/task/TaskRun.kt` (where `RunAftermath` is handed over, `events` is passed to the long picture)
- Test: `core/src/test/kotlin/com/wangzan101/ultronpro/core/agent/RunLearningScreenMapTest.kt`

**Interfaces:**
- Consumes: `ScreenMapBuilder.apply` (Task 3), `ScreenMapStore.save` (Task 6), `RunAftermath.events`
- Produces: In the background stage of task ending, replay this `events` to get the **screen/side fragments seen during this run**, and merge them with the saved images** by screen id** (same as id → anchors/visits/transitions count accumulation, status provisional→confirmed; new id → append) → drop; failure only counts and does not affect the task (design D4).

- [ ] **9.1 Write failure test**: For a section of `events` that runs successfully, the App graph adds a new corresponding screen/transfer edge after the assertion ends; `events` is empty or the graph writing fails, it will not be thrown, and it will not affect the task ending.
- [ ] **9.2 Run test to confirm failure**.
- [ ] **9.3 Implementation**: Call `ScreenMapBuilder.apply` + `ScreenMapStore.save` in `RunLearning.learn` (or the final background coroutine), packaged in `guarded`.
- [ ] **9.4 Run the test to confirm it passed**.
- [ ] **9.5 Submit**：`feat(screenmap): Replay long run logs after task`

---

### Task 10: merge gate self-test (wrong-merge / wrong-owner reset to zero)

**Files:**
- Create: `core/src/main/kotlin/com/wangzan101/ultronpro/core/screen/map/ScreenMapMergeGate.kt`
- Test: `core/src/test/kotlin/com/wangzan101/ultronpro/core/screen/map/ScreenMapMergeGateTest.kt`

**Interfaces:**
- Consumes: `ScreenNode`, `ScreenRecognizer` (Task 2)
- Produces:
  - `fun wrongMerge(nodes: List<ScreenNode>, labeled: Map<String, String>): List<Pair<String, String>>` - returns the pair "recognized as one screen but marked with a different name" (should be empty)
  - `fun wrongOwner(events: List<RunEvent>, graphs: Map<String, ScreenGraph>): List<String>` - Return entry for "incidental error App" (should be empty)

- [ ] **10.1 Write failure test**: Construct two nodes with different names, but the anchor points overlap so high that they will be recognized as the same screen by `identify` → `wrongMerge` is not empty (blocked by access control); the event is returned to the wrong App → `wrongOwner` is not empty; normal data → both are empty.
- [ ] **10.2 Run test to confirm failure**.
- [ ] **10.3 Implementation**.
- [ ] **10.4 Run test to confirm it passed**.
- [ ] **10.5 Submit**：`feat(screenmap): merge gate Self-inspection`

---

## Closing

- [ ] Full regression: `./gradlew :core:test :app:testDebugUnitTest` (`:core:cliTest` if necessary) green.
- [ ] is smoked (before distribution): a task with a map runs back and confirms "entry to App injection screen" with three entries; forensics enter `evidence/`.
- [ ] The Chinese submission history has been divided into tasks; three copies of proposal/design/tasks are available under `openspec/changes/feat-screen-map/`.
