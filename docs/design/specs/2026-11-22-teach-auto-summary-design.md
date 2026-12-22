#Teach ULTRON-PRO: After the demonstration, it will be automatically summarized into skills

Date: 2026-11-22
Status: Pending approval

## Intention and Why

Users teach ULTRON-PRO one thing, hoping that "I do it, it learns and sums up its skills." The real experience is: show the end page lists the original steps recorded by article, each with a "replacement" of two input boxes: "need to specify" user click "generate" and then look in the draft box of memory. The page is nudity KK1KT buttons, which act as a debugging tool.

More fundamentally, it is a human error. The human approach is to return to the desktop, find icons, open the browser, point the bar, enter and search. These are only mechanical actions that people have to do, not knowledge; ULTRON-PRO can start the App directly, open the link or search results. What really worth leaving is: from which entry, from which button, how to fill, how to calculate it, when to stop. The model is not being told of this difference, and the bottom of this machine is a strip-by-line, and then it is a "man's operating video" to summarize.

## Target

1. The demonstration ends with automatic organization and users stop requiring "generation".
2. The results are presented directly in the form of finished skills: structured, readable, collectable; manual and mechanical steps are omitted and written as straight-to-reach ULTRON-PRO.
3. ULTRON-PRO is re-engineered by product level: introduction, demonstration, organization, summary, learned.
4. Without models, you can still give structured skills (in-house + clear) and do not return the original step list.

## non-target

- The specific text entered in the demonstration is not saved (passwords, verification codes, and search terms are not recorded); the skills are written as parameterized steps, and the specific content is provided by the request during execution.
- No screenshots/screen recordings; the summary is only based on step text, package name, and interface name.
- The project will not change the lines of self-learning from the mission, nor will it change the mechanisms for implementation and adoption of skills.
- Do not automatically accept: The summary is shown to the user first, and is activated after clicking to accept it.
- The `TeachPhase` enumeration value name is not changed (compatible with old sessions), only the semantics and interface are changed.

## Anti-target

- Write manual mechanical actions into skills ( "Return to desktop dot icons, dot bar, enter point search").
- The blog also provides a video of the "Darling Up" of the site, which is used to create access, links or content that have not been walked in the demonstration.
- The summary page appears again as an article-by-step editor or as a " Generate" button.
- Silent failure: no model, cleanup failure, 0 steps, process killed, all must be clearly stated and allowed to be restarted.
- Brand exception: desktops and browsers are recognized according to system intent, and package names are not hard-coded.

## Constraints

- Android general: Use `ACTION_MAIN + CATEGORY_HOME` to check the desktop package; the browser uses the default handler of `ACTION_VIEW` for prompts; fail-open (no folding, no accidental deletion) if recognition fails.
- The existing privacy standards remain unchanged: the password field will not be recorded, sensitive content will not be recorded, and the original text entered will not be saved.
- 12 language files are added/deleted simultaneously; `StringResourcesTest` must be green.
- Develop in the worktree branch without touching main; do not change the version number unless it is released.

## Solution

### 1. New process

```
Idle/Ready( describes ) → Recording ⇄ Paused → [ end ] → Drafting( auto-manipulation of )
  → Reviewing(It's all settled.) → [Take it.] → Saved(Learned)
                          [, show ] again
                          └ - [ not ] → Drop
```

- The project will be completed without any further stop-by-checking and will be immediately processed.
- Arrangement completed: the draft is stored in pending, and the summary page directly renders the skill text.
- Take the existing `PersonalSkills.approve` and become a trial skill; the Saved page says "Access."
- Collapse failed, 0 steps, models are not available: display reasons at the wrap-up page and "/ re-try again" and do not return to the original step list.
- The process is killed: `Drafting` will be reorganized during recovery; if `Reviewing` already has a draft, it will be displayed directly. If the draft has been saved last time but the session has not had time to be placed, press `learned_from=<traceId>` to retrieve the existing pending draft without re-generating it.

### 2. Step normalization (two layers)

**a) Machine folding (deterministic, core, single testable)**

- Steps on the launcher package (Desktop Window, Click icon, etc.) are not routed.
- Enter via Desktop/Switch App The mechanical segment.,Collapse into a composite step:`Start <App>` / `Change <App>` / `Back <App>`。
- The original steps are folded to a list of people (e.g. "red book on the desktop") and are used only to show "tkökt has been saved with hand-only steps" on the summary page, without writing skills.
- The desktop package collection comes from `PackageManager`; if it cannot be recognized, it will fail-open and the entire section will be retained as it is and will not be deleted by mistake.
- The browser role (default `ACTION_VIEW` handler) is passed to the model as a hint to help identify the address bar/search process.

**b) Semantic rewriting (model)**

Input to the model becomes: Target + App and Role + Folded Route + A Manual Step Saved. Rule written to `teach_skill` tip:

- Opens the App: writing "Start / Opens <App>" without writing back to the desktop, looking for icons, clicking.
- Web:Write "Open" <Link>"or "in" <Site> Search <Keywords>」,Do not write address bar, enter, dot search;Link/There's no key word in the demo.,It is written in the form of a request for information.
- Only App Write "dot" when specific controls are required<Controls>』」。
- Search/Form:Point Input Box + Input + Submit,Synth One Step "Input" <Contents> The blogger says:
- Retain decision points: entrance, specific buttons, options, criteria, and stop conditions; delete waiting, repeated scrolling, and meaningless returns.
- Follow the rules: Don’t make up entrances you didn’t reach, and don’t claim the test run was successful.

**c) No model**

This setup uses a folded route, which is written down as a flat sentence by the five existing subsections; the summary page indicates that "this failure model is organized according to the rules of the machine" and does not leave the original list of steps to the user.

### 3. Summary page

- Top: Skills name (display) and when to use (description), line "Structify yourself with ULTRON-PRO, not replay your operation."
- The folding of the tipcard (only when it occurs) "N has been saved by hand only steps" can be seen in detail.
- Text: Reuse `SkillReadingView` to render five sections (entrance/steps/error-prone areas/how to calculate it/when to stop and hand it over to the user) without displaying the frontmatter.
- If there is no model, add a line of explanation above the text.
- Operation: accept (primary)/demonstrate again/don’t (secondary, need to confirm).
- Take it. Saved Page:"and learned to do it."<Skills Name>』」+ Back to the conversation. / Teach me one more thing.

### 4. Other pages

- Introduction page: one-sentence description + target input + start demonstration; privacy description is put into a light-colored card (expandable), no longer a whole paragraph of text.
- Demonstration in progress and interruption: **Retain the existing implementation** (there are prompts at the top of the screen, pause/end/abandon), and the layout and copywriting will not be redone.
- Under preparation: progress description + abandonment.
- Interruption: description + continue/end/give up, using existing semantics.
- Suspended capsules and circulars: the text is changed to "I'll sort it out after a while."

### 5. Data and compatibility

- `Drafting` = under preparation, `Reviewing` = summarized (draft already exists); the enumeration values will not be renamed.
- `TeachUi` added `draft: PersonalSkill?`, `folded: List<String>`, `basic: Boolean`, `acceptedName: String?`.
- `TeachSession` added `acceptedName: String? = null` (old JSON default compatible).
- Delete the runtime public entries (`generate`/`annotate`/`remove`) related to item-by-item editing/generation and remain compatible with the corresponding UI; data model fields.

### 6. Acceptance

- The real machine is a demonstration of "Open the little red book → Search renovation open the first collection": the first step is "Start the little red book" without "Puttop / icon"; search is a step forward; collections are kept; they can be seen and collected on the skills list.
- The real machine demonstrated a web operation (with a model): it was summarized as "Opening the / Search" without the address bar step.
- No model: still structured skills are available, with a "Book-in" description on the page.
- 0 steps, sorting failed, process killed during sorting: all have clear status and can be retried/restarted.
- `:app:testDebugUnitTest` is related to androidTest all green; i18n all green.

## Test

- core single test: `TeachRouteTest` (desktop folding, midway switching, recognition failure fail-open, empty track, browser role), `TeachDraftTest` (request contains direct rules and folding list, assemble does not include desktop and retains caveats).
- UI test: Five sections of summary page rendering and folding prompts, accept/demonstrate again/no callbacks, no model description, learned pages, and introduction page start callbacks.
- Real machine E2E: The above acceptance; regression `:app:testDebugUnitTest` + related androidTest; does not do the full connectedAndroidTest.

## Decision (2026-11-22 confirmed)

1. **Enter text without setting the disc**:Confirmed. Model input is usually only an example,Skills summarized by generic route(Enter what the user wants to look into / Open user-to-user link);If one skill requires a replica of fixed content in the future,We'll discuss it separately.
2. **: Confirmed. The summary is shown to users and "take this skills down" is enabled.
3. **: Confirmed (2026-11-22). There are tips at the top of the screen during the demonstration, the mechanism and page are adequate to keep the status quo; only re-presentation, sorting, summation, learning.
