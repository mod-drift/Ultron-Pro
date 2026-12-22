# do_each adoption rate Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** When the model works step by step (open details → action → return and repeat ≥3 times), it receives mechanism-level do_each suggestions, resurrects the same_state/state_cycle guard dead code, and provides do_each instructions with realistic examples.

**Architecture:** Added a new pure state machine `EachLoopDetector` (core/agent) to identify repetitions according to the shape of the verb sequence. AgentLoop feeds it at the end of the round. After hitting it, add a reminder with `ctx.notice` and `track.markRecovery()` to return to the main model in the next step; at the same time, receive `arrived()`/`cycle()` in `OperationGuards.frame()` Two existing judgments (interface state dimension, complementary to shape dimension).

**Tech Stack:** Kotlin, JUnit4, Gradle (`:core` pure JVM module).

**Spec:** `docs/design/specs/2026-11-21-do-each-adoption-design.md`

## Global Constraints

- Universal AOSP behavior, only looking at verb sequence shapes and interface state hashes; **No App/Brand exceptions** are allowed.
- The prompt word change only adds to the sent message but does not change the sent message (prefix cache); few-shot increment <200 tokens.
- Feedback keys are unique between `feedback/loop.md` and `feedback/tools.md`, and each key must have code referenced with a `"<key>"` literal (`PromptLayoutTest.noOrphanFeedbackKeys` is mandatory).
- The test name must be consistent with the semantics of the assertion, and there should be no tests with names that do not live up to the facts.
- Work branch `worktree-do-each-adoption` (worktree), does not touch main; does not change the version number (not released).
- Use `./gradlew :app:testDebugUnitTest` for full regression (**Do not use naked `:app:test`, it will cause OOM**).

## Review Focus

1. `trail` in `frame()` must be updated before `arrived()` - in reverse order, cycle inhibition in `arrived()` uses old tracks (time series bug, test asserts that the final conclusion cannot be captured and must be covered by example).
2. `EachLoopDetector` should trigger when the sequence is exactly full (L=2 when the verb 6 is triggered, not until the window 15 is fully filled).
3. motif outside of a pure scrolling stream of `[Observe, Scroll]×N` and a double screen contrast will never be triggered (misrepresentation protection).
4. The first `cycleLadder` level 2→3 confirms that there are no other / tests in the repository that rely on the old 2 (all references for grep `cycleLadder`).
5. `eachLoop.reset()` is not missing when batch (do_steps) is staggered with one step: the half-serial sequence before batch cannot be spelled after batch.

---

### Task 1: Resurrect same_state / state_cycle guard

**Files:**
- Modify: `core/src/main/kotlin/com/wangzan101/ultronpro/core/safety/guard/OperationGuards.kt` (frame() 169-189 lines area)
- Modify: `core/src/main/kotlin/com/wangzan101/ultronpro/core/safety/guard/GuardRules.kt` (cycleLadder 57 lines + class comment circle line)
- Test: `core/src/test/kotlin/com/wangzan101/ultronpro/core/safety/guard/OperationGuardsTest.kt` (three tests on lines 114-183)

**Interfaces:**
- Consumes: Existing `OperationGuards.frame(id: String, hash: Long): List<GuardVerdict>`, `GuardRules.cycle(trail: List<Long>): Cycle?`, `GuardVerdict(code, severity, evidence, nudge)`.
- Produces: `GuardRules.cycleLadder(budget: Int?): List<Int>` changed to `[3, 4, lateStop(budget, 5, 6)]` (Task 3 does not depend on this task interface, but the same test file).

- [ ] **Step 1: Rewrite failed tests**

Rewrite three tests in `OperationGuardsTest.kt` (assumes restoration of the semantics corresponding to the test name; note that the cycle gate of `arrived()` remains the same - same_state is going around in circles - not to say, single-handedly, state_cycle, so the first test must be a ** irregular ** access sequence):

```kotlin
@Test fun returningToTheSameScreenWithoutAnythingNewNudgesAtThree() {
    val g = OperationGuards()
    g.frame("s0", 1L)
    // Every time ( returns to the same screen via different new pages, , does not constitute a second ): to 1 without reminding , of the third reminder
    val out1 = listOf(2L, 3L, 4L, 1L).mapIndexed { i, h -> g.noteAction(); g.frame("a$i", h) }.flatten()
    assertTrue(out1.toString(), out1.none { it.code == "same_state" || it.code == "state_cycle" })
    val out2 = listOf(5L, 6L, 7L).mapIndexed { i, h -> g.noteAction(); g.frame("b$i", h) }.flatten()
    assertTrue(out2.toString(), out2.isEmpty())
    g.noteAction()
    val last = g.frame("b3", 1L)
    assertEquals(listOf("same_state"), last.map { it.code })
    assertEquals(Severity.Warn, last.single().severity)
    assertTrue(last.single().nudge!!.contains("do_each"))
}

@Test fun threeStateLoopIsCaught() {
    val g = OperationGuards()
    g.frame("s0", 1L)
    // 1→2→3 will remind you to circle when it completes three turns (trail reaches 9); there is no same_state in the whole cycle (said by the cycle channel separately)
    val seq = listOf(2L, 3L, 1L, 2L, 3L, 1L, 2L, 3L)
    val verdicts = seq.mapIndexed { i, h -> g.noteAction(); g.frame("s${i + 1}", h) }
    assertTrue(verdicts.dropLast(1).flatten().none { it.code == "state_cycle" || it.code == "same_state" })
    assertEquals(listOf("state_cycle"), verdicts.last().map { it.code })
    assertEquals(Severity.Warn, verdicts.last().single().severity)
}

@Test fun cycleStopFollowsTheStepBudget() {
    val g = OperationGuards(stepBudget = 30)
    g.frame("s0", 1L)
    // budget 30 → ladder [3, 4, max(6, 30/5)=6]: reminder at the 5th frame (rounds 3), 7th frame (rounds 4), stop at the 11th frame (rounds 6)
    var stopAt = 0
    val warnAt = mutableListOf<Int>()
    for (i in 1..11) {
        g.noteAction()
        val v = g.frame("s$i", if (i % 2 == 1) 2L else 1L)
        if (v.any { it.code == "state_cycle" && it.severity == Severity.Warn }) warnAt += i
        if (g.stop != null) { stopAt = i; break }
    }
    assertEquals(listOf(5, 7), warnAt)
    assertEquals(11, stopAt)
    assertEquals("state_cycle", g.stop?.code)
}
```

And keep it. `backAndForthBetweenTwoStatesDoesNotStopProgress` As is(First mentioned 3 Back,3 Frame rounds=2 Do not trigger,The assertion. empty It's true.)。

- [ ] **Step 2: Run test to confirm failure**

Run: `./gradlew :core:test --tests '*OperationGuardsTest*' --console=plain -q`
Expected: FAIL - `returningToTheSameScreen…` cannot reach same_state, `threeStateLoopIsCaught` cannot reach state_cycle, `cycleStop…` is 0.

- [ ] **Step 3: Wire arrived()/cycle() into frame(), change ladder**

`OperationGuards.frame()` block to (sequence: trail first updated, then arrived, then cycle):

```kotlin
if (!same) {
    pageChanged()
    if (trail.lastOrNull() != hash) {
        trail.addLast(hash)
        while (trail.size > TRAIL_KEEP) trail.removeFirst()
    }
    if (seenStates.add(hash)) progress() else out += arrived(hash)
    out += cycle()
}
```

`arrived()`, the **, does not move ** (cycle gate maintains: "In a circle, cycle says, "Do not repeat here").

`GuardRules.cycleLadder` to `listOf(3, 4, lateStop(budget, 5, 6))`; turn between two or three states in class comment table (whole number)| 2、4 |The line should read "3, 4" and "N returns to the same state once it has not reached a new state" and "Return to the same state (no repetition in the circle, by the circle)".

- [ ] **Step 4: grep to confirm that there are no other dependencies on the old header 2**

Run: `grep -rn "cycleLadder" core/src --include="*.kt"`
Expected: has only two parts of `GuardRules.kt` (Definition) and `OperationGuards.kt` (Recall); no other threshold assumption.

- [ ] **Step 5: Run the test to confirm it passed**

Run: `./gradlew :core:test --tests '*OperationGuardsTest*' --console=plain -q`
Expected: PASS (with all existing tests of `backAndForth…`, `manyActionsWithoutANewScreen…` etc., which are retained).

- [ ] **Step 6: Commit**

```bash
git add core/src/main/kotlin/com/wangzan101/ultronpro/core/safety/guard/OperationGuards.kt core/src/main/kotlin/com/wangzan101/ultronpro/core/safety/guard/GuardRules.kt core/src/test/kotlin/com/wangzan101/ultronpro/core/safety/guard/OperationGuardsTest.kt
git commit -m "fix(guard): Take it back. same_state/state_cycle Decision,Roundup alerts the head 2→3"
```

---

### Task 2: EachLoopDetector pure state machine

**Files:**
- Create: `core/src/main/kotlin/com/wangzan101/ultronpro/core/agent/EachLoopDetector.kt`
- Test: `core/src/test/kotlin/com/wangzan101/ultronpro/core/agent/EachLoopDetectorTest.kt`

**Interfaces:**
- Produces:
  - `internal class EachLoopDetector`, `fun feed(verb: Verb?, ok: Boolean): Boolean` (this reminder returns true, at most once per task), `fun reset()`
  - Constants `EachLoopDetector.REPEATS = 3`, `MAX_MOTIF = 5`, `WINDOW = REPEATS * MAX_MOTIF`
- Consumes: `com.wangzan101.ultronpro.core.tool.Verb`。

- [ ] **Step 1: Write failing tests**

```kotlin
package com.wangzan101.ultronpro.core.agent

import com.wangzan101.ultronpro.core.tool.Verb
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EachLoopDetectorTest {
    private fun EachLoopDetector.feedAll(varbs: List<Verb>, ok: Boolean = true): List<Boolean> =
        varbs.map { feed(it, ok) }

    @Test fun openActBackThreeTimesFiresOnceAtTheNinth() {
        val d = EachLoopDetector()
        val rounds = List(4) { listOf(Verb.Observe, Verb.Tap, Verb.Back) }.flatten()
        val fired = d.feedAll(rounds)
        assertEquals(fired.indices.filter { fired[it] }, listOf(8))
    }

    @Test fun tapBackPairFiresAtTheSixth() {
        val d = EachLoopDetector()
        val fired = d.feedAll(List(4) { listOf(Verb.Tap, Verb.Back) }.flatten())
        assertEquals(listOf(5), fired.indices.filter { fired[it] })
    }

    @Test fun feedScrollingNeverFires() {
        val d = EachLoopDetector()
        assertFalse(d.feedAll(List(6) { listOf(Verb.Observe, Verb.Scroll) }.flatten()).any { it })
    }

    @Test fun twoScreenCompareNeverFires() {
        val d = EachLoopDetector()
        // There must be exactly one Back and at least one Tap in the motif: [Observe, Back] does not contain Tap and does not trigger
        assertFalse(d.feedAll(List(4) { listOf(Verb.Observe, Verb.Back) }.flatten()).any { it })
    }

    @Test fun failureBreaksTheStreak() {
        val d = EachLoopDetector()
        assertFalse(d.feedAll(List(2) { listOf(Verb.Tap, Verb.Back) }.flatten()).any { it })
        assertFalse(d.feed(Verb.Tap, false))
        // failed to refill 3 until the semi-stop before ( proved failed was not included in )
        val fired = d.feedAll(List(3) { listOf(Verb.Tap, Verb.Back) }.flatten())
        assertEquals(listOf(5), fired.indices.filter { fired[it] })
    }

    @Test fun usedDoEachDisarms() {
        val d = EachLoopDetector()
        d.feed(Verb.DoEach, true)
        assertFalse(d.feedAll(List(3) { listOf(Verb.Tap, Verb.Back) }.flatten()).any { it })
    }

    @Test fun nonScreenVerbBreaksTheStreak() {
        val d = EachLoopDetector()
        d.feedAll(List(2) { listOf(Verb.Tap, Verb.Back) }.flatten())
        d.feed(Verb.WebSearch, true)
        val fired = d.feedAll(List(3) { listOf(Verb.Tap, Verb.Back) }.flatten())
        assertEquals(listOf(5), fired.indices.filter { fired[it] })
    }

    @Test fun resetClearsHalfFormedStreak() {
        val d = EachLoopDetector()
        d.feedAll(List(2) { listOf(Verb.Tap, Verb.Back) }.flatten())
        d.reset()
        val fired = d.feedAll(List(3) { listOf(Verb.Tap, Verb.Back) }.flatten())
        assertEquals(listOf(5), fired.indices.filter { fired[it] })
    }
}
```

(`assertEquals` requires `org.junit.Assert.assertEquals` import.)

- [ ] **Step 2: Run confirmation failed**

Run: `./gradlew :core:test --tests '*EachLoopDetectorTest*' --console=plain -q`
Expected: FAIL - `EachLoopDetector` does not exist (write error).

- [ ] **Step 3: Implement `EachLoopDetector`**

Semantics (only reasonably achieved):

```kotlin
package com.wangzan101.ultronpro.core.agent

import com.wangzan101.ultronpro.core.tool.Verb

/**
 *, which identifies : as the recent verb sequence "Screen Detailed Actions Return" for motif, reminds [REPEATS] of do_each every time.
 * Only look at the shape but not the content; failure and non-screen verbs are interrupted; the model itself is disarmed when it uses do_each. Pure state machine, one instance per task.
 */
internal class EachLoopDetector {
    private val seq = ArrayDeque<Verb>()
    private var fired = false
    private var disarmed = false

    fun reset() = seq.clear()

    /** Verb to feed a round ([ok] for successful round); this reminder returns true (at most once per task). */
    fun feed(verb: Verb?, ok: Boolean): Boolean {
        if (verb == Verb.DoEach) disarmed = true
        if (verb == null || !ok || verb !in COUNTED) { reset(); return false }
        seq.addLast(verb)
        while (seq.size > WINDOW) seq.removeFirst()
        if (fired || disarmed) return false
        if (!repeating()) return false
        fired = true
        return true
    }

    /** The most recent [REPEATS] × l verbs are in l period, and the motif contains exactly one Back and at least one Tap (signature of opening details → action → return). */
    private fun repeating(): Boolean {
        for (l in 2..MAX_MOTIF) {
            if (seq.size < REPEATS * l) continue
            val window = seq.toList().takeLast(REPEATS * l)
            val motif = window.take(l)
            if (window.chunked(l).any { it != motif }) continue
            if (motif.count { it == Verb.Back } == 1 && Verb.Tap in motif) return true
        }
        return false
    }

    companion object {
        const val REPEATS = 3
        const val MAX_MOTIF = 5
        const val WINDOW = REPEATS * MAX_MOTIF
        private val COUNTED = setOf(
            Verb.Observe, Verb.ListElements, Verb.Tap, Verb.TypeText, Verb.ClearText,
            Verb.Scroll, Verb.Swipe, Verb.Back, Verb.PressKey,
        )
    }
}
```

- [ ] **Step 4: Run confirmation passed**

Run: `./gradlew :core:test --tests '*EachLoopDetectorTest*' --console=plain -q`
Expected: PASS (for example 8).

- [ ] **Step 5: Commit**

```bash
git add core/src/main/kotlin/com/wangzan101/ultronpro/core/agent/EachLoopDetector.kt core/src/test/kotlin/com/wangzan101/ultronpro/core/agent/EachLoopDetectorTest.kt
git commit -m "feat(agent): EachLoopDetector Recognize the verb shape of working article by article"
```

---

### Task 3: AgentLoop wiring + loop.repeating_items copywriting

**Files:**
- Modify: `core/src/main/kotlin/com/wangzan101/ultronpro/core/agent/AgentLoop.kt` (near `val track = StepTrack()` ~515 lines, single-step path `track.after(...)` ~779 lines, `batch()` beginning ~955 lines)
- Modify: `core/src/main/resources/prompts/feedback/loop.md` (add new key at the end)
- Modify (regenerate): `core/src/test/resources/prompt-surface/feedback-loop.txt`

**Interfaces:**
- `EachLoopDetector.feed/reset`, `EachLoopDetector.REPEATS`; `ctx.notice(source: String, text: String): Message` (ContextBuilder.kt:160); `Feedback.format(key, vararg vars)`; `track.markRecovery()` (StepTrack).
- Produces: feedback key `loop.repeating_items`, with placeholder `{{count}}`.

- [ ] **Step 1: Add feedback copy**

Add (self-contained, no blanks at the end, English):

```
## loop.repeating_items
Your last steps repeat the same cycle — open an item, act on it, go back — {{count}} times in a row. If items remain, finish them in one do_each call instead of one item per turn: item says how to recognize one entry (role/text/resourceId), body is the steps for ONE item with "@item" as targetText, ending with back.
```

- [ ] **Step 2: Wiring (three minor changes)**

a) `val track = StepTrack()` after: `val eachLoop = EachLoopDetector()`
b) One-step path `track.after(tools.verb(first.name),! isError, ran.verdicts.isNotEmpty() || advice! = null, exec.changed, false, exec.place?.KK5KT) '(~779 Line) Add:

```kotlin
if (eachLoop.feed(verb, !isError)) {
    history += ctx.notice(EACH_LOOP_SOURCE, Feedback.format("loop.repeating_items", "count" to EachLoopDetector.REPEATS))
    track.markRecovery()
}
```

c) The `batch()` function begins (before `val (parsed, problem) = BatchRunner.parse(...)`) with: `eachLoop.reset()` (Review Focus #5).

companion object plus: `private const val EACH_LOOP_SOURCE = "each loop"`. `Feedback` has already been included in the import file (StuckAdvice), `EachLoopDetector` and import are not required.

- [ ] **Step 3: Run PromptLayoutTest to confirm that the key has references and no orphans**

Run: `./gradlew :core:test --tests '*PromptLayoutTest*' --console=plain -q`
Expected: PASS (`noOrphanFeedbackKeys` found `"loop.repeating_items"` in code).

- [ ] **Step 4: Regenerate prompt word samples and run all prompt tests**

Run: `./gradlew :core:test --tests '*PromptSurface*' -PupdateSnapshots --console=plain -q && ./gradlew :core:test --tests '*PromptSurface*' --tests '*PromptLayoutTest*' --console=plain -q`
Expected: ' s first command re-generated `feedback-loop.txt`; second, PASS.
`git diff --stat core/src/test/resources/prompt-surface/` then confirmed that only `feedback-loop.txt` changes (if there are other documents changing, stop checking the reasons).

- [ ] **Step 5: Run AgentLoop related tests**

Run: `./gradlew :core:test --tests '*AgentLoop*' --tests '*StuckAdvice*' --console=plain -q`
Expected: PASS。

- [ ] **Step 6: Commit**

```bash
git add core/src/main/kotlin/com/wangzan101/ultronpro/core/agent/AgentLoop.kt core/src/main/resources/prompts/feedback/loop.md core/src/test/resources/prompt-surface/feedback-loop.txt
git commit -m "feat(agent): Repeated work by article 3 Retrieving a reminder do_each,Alarm Back to Main Model"
```

---

### Task 4: do_each.md few-shot

**Files:**
- Modify: `core/src/main/resources/prompts/tools/do_each.md` (example sentence at the end)
- Modify: `core/src/test/resources/prompt-surface/tools.txt` (and any rendering do_each described gold samples)

**Interfaces:**
- Consumes: None (plain copywriting); the op set of do_each body is based on the enum of `DoEach.kt:50` (tap/type/clear/scroll/swipe/key/back/wait/assert/observe, the parameter of `wait` is `whenText`/`timeoutMs`).
- Produces: No interface.

- [ ] **Step 1: Change example**

Existing example in `do_each.md`:

`Example — open each item, read its page, go back: do_each(item={"role":"Button"}, body=[{"op":"tap","targetText":"@item"},{"op":"observe"},{"op":"back"}], reveal="scroll").`

Replace (4 step real body, including waiting):

`Example — open each entry, tap Like on its page, go back: do_each(item={"role":"Button"}, body=[{"op":"tap","targetText":"@item"},{"op":"wait","whenText":"Like","timeoutMs":3000},{"op":"tap","targetText":"Like"},{"op":"back"}]).`

The rest of the text remains unchanged; the full segment is increased < 200 token.

- [ ] **Step 2: Regenerate the gold sample and run prompt test**

Run: `./gradlew :core:test --tests '*PromptSurface*' --tests '*PromptLayoutTest*' -PupdateSnapshots --console=plain -q && ./gradlew :core:test --tests '*PromptSurface*' --console=plain -q`
Note: `sizes.txt` gold is `PromptLayoutTest.layerSizesRendered` all of which must be regenerated with `--tests '*PromptLayoutTest*'`, only running `*PromptSurface*` will not update it.
Expected: PASS; `git diff --stat core/src/test/resources/prompt-surface/` only move files containing do_each descriptions (tools.txt, if the full text of the layer type gold-based tool may be available, checking diff content is indeed only an example).

- [ ] **Step 3: Commit**

```bash
git add core/src/main/resources/prompts/tools/do_each.md core/src/test/resources/prompt-surface/
git commit -m "docs(tools): do_each Example to include waiting 4 Step-real. body"
```

---

### Task 5: Full return

**Files:** None (verification task).

- [ ] **Step 1: core full quantity**

Run: `./gradlew :core:test --console=plain -q`
Expected: PASS。

- [ ] **Step 2: Full app (note not bare :app:test)**

Run: `./gradlew :app:testDebugUnitTest --console=plain -q`
Expected: PASS。

- [ ] **Step 3: Commit (if any fixes are found) and report**

Direct reports are not required: the submission list for two test missions green, branch `worktree-do-each-adoption` (`git log --oneline main..HEAD`). Real machine LiveRun (absence rate 1/3) is not included in this program and a user is required to be present to do it.
