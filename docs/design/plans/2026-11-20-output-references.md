# Output reference Implementation Plan

> Achieved: 2026-11-20, submitted 843 f76869, 7 edc0747f.

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Let the model in `/workspace` Documents produced in the country (charts)/Report/Audio/The blog is a video of the video that shows the people who are talking about the Internet, and is used in the chat like the user attachment.

**Architecture:** Three small pieces...① From the model. Markdown It's coming out. `/workspace/...` Reference (pure logic,JVM (a) Measurable;② Parsing the reference to "type" + The host's file"③ Chat Page Reuse `AttachmentMessage` Photo Grid/File card rendering, lighting. `FileViewerScreen`. Add a hint to guide the model.

**Tech Stack:** Kotlin + Jetpack Compose; commonmark (already dependent) does Markdown parsing; `SandboxPort.hostPath` does path parsing; `ViewerKinds`/`AttachmentMessage`/`FileViewerScreen` reuse.

**Spec:** `docs/design/specs/2026-11-20-output-references-design.md`

## Global Constraints

- The reference is the `/workspace/...` path itself, without introducing a URL scheme or adding a new line of text convention.
- Session level: Reuse the current `workspace: () -> String` (conversation ID). It will be cleared when the conversation ends and will not be persisted across sessions.
- The sandbox security boundary is not changed: the parsed path still needs to pass `SandboxPaths.normalize` / `hostPath` (cross-border and link escapes are not counted as references).
- All new strings go to `R.string`, and 11 languages are added (i18n test will check).

## Review Focus

| Enter / case | Expected behaviour |
|---|---|
| References are `![alt](/workspace/a.png)` (photograms) or `[Synchronising folder](/workspace/a.csv)` (link) | Both of them. `/workspace/...` |
| nudity in text `/workspace/c` (not Markdown image / link) | Not as Reference |
| Path belt `..`, or `hostPath` returns to null (/ across the border does not exist for /) | It's not replaying, it's not crashing |
| File is. csv/.pdf/.py and so on | Draw file cards (not photo grids), start previews |
| File does not exist (after session is cleared) | The card shows "defunct" or "directly unrendered, unfailing |

---

### Task 1: Extract the `/workspace` reference in Markdown (pure logic)

**Files:**
- Modify: `app/src/main/java/com/wangzan101/ultronpro/ui/MarkdownModel.kt`
- Test: `app/src/test/java/com/wangzan101/ultronpro/ui/MarkdownModelTest.kt` (append if it already exists)

**Interfaces:**
- Produces: `fun MarkdownModel.workspaceRefs(markdown: String): List<String>` — Returns the path starting with `/workspace` in the `destination` of all `Image`/`Link` nodes in Markdown (in order of appearance, deduplicated, leaving the `/workspace` prefix intact).

- [ ] **Step 1: Write failing tests**

```kotlin
@Test fun workspaceRefsExtractsImageAndLink() {
    assertEquals(
        listOf("/workspace/a.png", "/workspace/b.csv"),
        KK0T(" graphs ![Figure](/workspace/a.png) and [Report](/workspace/b.csv)"),
    )
}
@Test fun workspaceRefsIgnoresBareTextAndHttp() {
    assertEquals(emptyList<String>(), MarkdownModel.workspaceRefs("File in /workspace/c In, out of chains. https://x.com/a.png"))
}
@Test fun workspaceRefsDeduplicates() {
    assertEquals(listOf("/workspace/a.png"), MarkdownModel.workspaceRefs("![x](/workspace/a.png) ![y](/workspace/a.png)"))
}
```

- [ ] **Step 2: Run test to confirm failure**

Run: `./gradlew :app:testDebugUnitTest --tests "com.wangzan101.ultronpro.ui.MarkdownModelTest"`
Expected: compilation failed. / `workspaceRefs` is not defined

- [ ] **Step 3: Implement `MarkdownModel.workspaceRefs(markdown: String): List<String>`**

The remaining Markdown (code block, plain text) naturally does not produce Image/Link nodes, and does not require special treatment.

- [ ] **Step 4: Run the test to confirm it passed**

Run: Idem
Expected: PASS

- [ ] **Step 5: Commit**

```bash
git add app/src/main/java/com/wangzan101/ultronpro/ui/MarkdownModel.kt app/src/test/java/com/wangzan101/ultronpro/ui/MarkdownModelTest.kt
git commit -m "feat(markdown): I'm taking it out of the response. /workspace References"
```

---

### Task 2: Parsing the reference to "type + host file"

**Files:**
- Create: `app/src/main/java/com/wangzan101/ultronpro/chat/ui/WorkspaceRef.kt` (or merge into existing attachment file, see below)
- Test: `app/src/test/java/com/wangzan101/ultronpro/chat/ui/WorkspaceRefTest.kt`

**Interfaces:**
- Consumes: `MarkdownModel.workspaceRefs(markdown)`（Task 1）
- Produces:
  ```kotlin
  data class WorkspaceRef(val path: String, val host: java.io.File, val kind: ViewerKind)
  fun resolveWorkspaceRefs(sandbox: SandboxPort, workspace: String, refs: List<String>): List<WorkspaceRef>
  ```
  `kind` uses `ViewerKinds` (Image / Other), which can be subsequently merged; `host` is obtained by `sandbox.hostPath(workspace, ref, forWrite=false)` and is discarded by null.

- [ ] **Step 1: Write failure test** (use fake `SandboxPort`, `hostPath` returns `File` for existing paths, and returns null for out-of-bounds/`..`)

```kotlin
@Test fun resolveWorkspaceRefsDropsInvalid() {
    // fake hostPath: /workspace/a.png -> file, /workspace/../x -> null
    val r = resolveWorkspaceRefs(fake, "conv1", listOf("/workspace/a.png", "/workspace/../x"))
    assertEquals(listOf("/workspace/a.png"), r.map { it.path })
}
```

- [ ] **Step 2: Run test to confirm failure**

Run: `./gradlew :app:testDebugUnitTest --tests "com.wangzan101.ultronpro.chat.ui.WorkspaceRefTest"`
Expected: FAIL (type / function not defined)

- [ ] **Step 3: Implement `resolveWorkspaceRefs`**

For each ref: `SandboxPaths.normalize(ref)` first judgement still starts with `/workspace`, then `hostPath` is discarded with null; `kind = ViewerKinds.of(null, host.name)`.

- [ ] **Step 4: Run test confirmed.** → **Step 5: Commit**（`feat: Parsing /workspace Quote as Host File and Type`）

---

### Task 3: Chat page rendering output reference

**Files:**
- Modify: Rendering entry of assistant message (Message rendering near `ChatScreen.kt` or `MarkdownText.kt`), and rendering primitive of `AttachmentMessage.kt`
- Test: Manual verification + Task 1/2 of JVM testing (Compose UI does not build instrumentation)

**Interfaces:**
- Consumes: `MarkdownModel.workspaceRefs`（Task 1）、`resolveWorkspaceRefs`（Task 2）

- [ ] **Step 1: Connect the reference at the assistant message rendering**

If a `/workspace` reference is included in the model response, the photo (photogram) + file card (non-photogram) is rendered by `AttachmentMessage` under the Markdown text; click to open `FileViewerScreen` (repeated with existing open logic with workspace address).

- [ ] **Step 2: Manual/UI Authentication**: Let the model write `![Figure](/workspace/a.png)` and `[Table](/workspace/b.csv)`, confirm that the chat is replayed as a photo thumbnail and document card, and that the dot preview is available.

- [ ] **Step 3: Commit**（`feat: Chat Render /workspace Output citation`）

---

### Task 4: Prompt word guidance

**Files:**
- The relevant paragraph of the Modify: system hint "/ workspace" (sub-file under `core/src/main/resources/prompts/`)

- [ ] **Step 1: Add a guide**

Tell the model: a / file written to `/workspace`, written in Markdown `![Description](/workspace/xxx.png)` or `[Filename](/workspace/xxx.csv)` in the reply, is replayed in the chat; it is given preference to `share_file` when shown to the user.

- [ ] **Step 2: Run prompt-surface / DocsConsistency related tests**

Run: `./gradlew :core:test`
Expected:-related prompt Scanning Tests Update If available, the rest of PASS

- [ ] **Step 3: Commit**（`feat(prompt): Lead Model Reference /workspace Outputs`）

---

## Self-Review Conclusion

- Cover three small pieces of spec + prompt words, no omissions.
- Task 1 is pure logic, JVM testable, and is the anchor point of the entire link; Task 3 is Compose UI, mainly based on manual verification, so all testable logic (parsing/parsing) is moved to Task 1/2.
- Review Focus The five items fall into Task 1 (bare text/http will not be accidentally drawn, and duplicates will be removed), Task 2 (out of bounds/non-existence will be discarded), and Task 3 (non-media drawing cards, failure will not collapse).
