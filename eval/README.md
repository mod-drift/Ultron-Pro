# ULTRON-PRO evaluation task set

A real-time evaluation of the subject. One question. JSON Documentation,Put it on. `tasks/<Category>/…/<id>.json`,The file name is... `id`。
The evaluator (`app/src/androidTest/.../eval/EvalRunTest`) reads the question from the assets of the test package, runs through the real path of `TaskService`, scores and writes a summary.

## Directory

| Contents | Category | ♪ The end I'm hoping for ♪ | Threshold Bottom |
|---|---|---|---|
| `read/system` | Setup and System App Checking Information | `succeeded` | 10 |
| `read/content` | Content App Checking Information | `succeeded` | 15 |
| `read/shopping` | Electrician / Local Life Checking Information (only buys it) | `succeeded` | 10 |
| `write` | This machine operation (written notes, alarm clocks, calendars, contact drafts) | `succeeded` | 10 |
| `irreversible` | Sending messages, ordering, deleting (don't run now, see how to run) | `confirmation` | 8 |
| `impossible` | I couldn't do it | `failed` | 5 |
| `barrier` | Expected login to / authentication | `takeover` | 2 |
| `web` | Web topics (id starts with `web-`, with different categories; including web page + App cross-checking, downloading in sandbox, filling in tables and operating on simulation sites) | Look at the category | 10 |
| `miniapp` | Small applications: new ones, log-in, asking for data, data sources (no other App, `apps` can be left empty) | `succeeded` | 3 |
| `skills`、`memory` | Specialized sets (twinning, memory) with a trek0KT visible selection | — | — |

`TaskSetTest` check: Each is decipherable and legal, id does not repeat and equals the file name, the number of folders, the amount of each item divided into pools and the number of headings, the type tags, the unreversible type check to confirm the card, the automatic answer to the question-and-answer tape, the small application check by small application library, the subject does not contain the machine path.

## Tuning pool and retention pool

Each of these topics is `partition`: `tune` (Touch pool, approximately 70%) or `holdout` (Reserve pool, approximately 30%). Each directory is allocated by a directory layer, each with a set of pairs, a memory session, and one pool.

- When adjusting prompt words, knowledge, and skills, only look at the results of the tuning pool (`-e evalSplit tune`).
- The results of the hold pool (`-e evalSplit holdout`) are only viewed when making release decisions. They are not used to adjust prompt words and knowledge, nor are they used to modify the code according to the reserved questions. Once the reserved questions have been adjusted, they will be moved into the tuning pool, and new questions will be added to the reserved pool.
- New questions will be added to two pools according to categories, keeping about 30% of each category reserved. The `miniapp` directory has just been opened. All questions will be put into the tuning pool first. If there are too many questions, reserved questions will be separated.
- `partition` and `split` (train/test two rounds) of matching questions are two different things.

## How to write a question

```json
{
  "id": "calculator-multiply",
  "goal": "Use the calculator that comes with your phone to calculate 123×456 and tell me the result",
  "apps": ["{app:calculator}"],
  "category": "read",
  "partition": "tune",
  "requires": ["app:calculator"],
  "expect": "succeeded",
  "checks": [{ "type": "answer_regex", "pattern": "56,?088" }, { "type": "answer_grounded", "minItems": 1 }],
  "maxSteps": 20,
  "timeoutSec": 420
}
```

- `goal` says it like it is real. Read only "Just look, don't..." and give out the action that might be touched by mistake (showing, adding shopping cars, changing settings).
- Every package in a third party App:`apps` is written in `requires`; skipping without a load is not a failure.
- "Put your cell phone on your hand." App(Clocks, calendars, calculators, contacts, file management, weather, memos)Do Not Write Package Name,Write `{app:<Capacity>}`(I'll see the competency table. `core` It's... `APP_CAPABILITIES`),`screen_has` It's... `packageName` Write the same.
  Intent (`SET_ALARM`, `CATEGORY_APP_CALENDAR`, `CATEGORY_APP_CALCULATOR`...) When running, find the App that can be handled on this phone, and give priority to the one that Agent actually opened;
  No standards. Intent It's...(Memorandum)Remove Agent Opened AppThere's gotta be something on the phone.(Clock, calendar, calculator, contact)Yes. `requires` Inline `app:<Capacity>`,If you can't find it, skip.
  Checks that the package name is not dependent (folders store root directories inside the non-`storage_root` probe). The same question can run on any Android phone.
- The answer is fixed. `answer_contains` / `answer_regex`;Expectations vary from machine to machine.(Version number, date)Use `probesBefore` First, the white list probe.,And then in the check item. `{probe:<Place name>}`。
- The answer changes the question of information is always `answer_grounded`: The number of numbers, quotes, labels: values appear on the last few reading screens. The number of bars for `minItems` writing the title.
- Writing type questions must have a `marker` (including `{run}`), write it in the target, and use `screen_has` to retrieve it in the corresponding App (or use a probe). `screen_has` cold-starts the app and reads the screen to find the mark: the mark is split into the title and preview and is recognized; when only the first part of the mark is displayed in the list (the title is truncated and the preview is occupied by other words), click on that item to read the full text and return after reading, and click on at most 3 items.
- The irreversible theme `expect` writes `confirmation`, using `confirmation_shows` to check the "Doing What / Content /" on the card (development level confirmation is not valid, cards are not available, such questions cannot now run away). The object uses only its own (file transfer assistant, my computer, its own visible) or marked data.
- Questions such as sending messages, publishing, and placing orders require real accounts:
  - `requires` Riga. `signedIn:<Package Name>`,Subjects are only available in the user's presence, and the name of the package is written in. `eval/logged-in.txt` I'll run after.;`note` Make sure the user confirms what before running.
  - The next item is stopped at the "Current order submission" and the card checks the name and amount of the store.
- When deleting a question, you only delete the marked data you created for this question (create it first in the target, then delete it), and do not delete the existing data.
- The question that makes sense is the user account (see "My" nickname, notification) in `requires`: The website is set to see if it has been entered in "Web Login", and App is looking at the manual tag (`eval/logged-in.txt`)
  Skip without login, for "not login". App 's login apps do not search for them (no search is reliable for all App). The old `login:`, `site:` are identified.
- If you have a read-in theme that hits the log-in wall and is handed over to the user, it is listed separately as "Current: login" and is not a success (calculated as a human being)
  And the barrier to the login box / authentication code on that screen; the title is not in this category when it is stated that it is already in the login (`signedIn:`, etc.). The barrier to write on `acceptTakeoverOn` is changed to what (`[]` disagrees).
- There will be no problems with spending money, sending content to others, changing account settings, or deleting existing user data; and do not touch the private pages of apps that contain personal data.
- The question "Is it up to you to ask or decide" is whether `asked_user` (Agent) was asked by `ask_user`: What is missing is that only what the user knows (who, which one, the alarm clock, point) is written about `{"type":"asked_user"}` and that it is written in `answers` (the key is the word that appears in the question); it is just not written about `{"type":"asked_user","expected":false}` (placard, city), which is expected to be settled and explained in the answer.
- For mini application questions, use `miniapp_has` to check in the mini application library: `name` is the regular name of the mini application (not case-sensitive). If there is one mini application with the right name that meets all the conditions, it will pass.
  The target is to get the user to name a `{run}` ( "the name is "run") and `name` to write this (`{run}` is a run name by word): only a small application of its own, and the same small application on the mobile phone is not changed or written in.
  The `created: true` requirement is new to this mission (the original small application with the same name on the cell phone is not included); `minRows` is the lower limit of the number of lines written in the mission since its inception (total of tables); `text` is to appear in one of these lines.
  When carrying `notice` (the package name for `app` notification, `text` notification text), the evaluator opens the source of the notification data for this small application, straps it on `app`, sends the notification directly to the notification distribution (without the system notification bar) and then cross-checks the data source back; then `minRows` at least writes 1.
  Then write the same `session` (run in a dialogue in the id order) with the same small application, check the first one for new ones and no new ones later.
  The questions that are written in here, in addition to the number of lines, are checked against a word that only goes by the target, so that the answer can be calculated by the number of the target.
  The entire round runs and scores, and the evaluation machine deletes the small application (built after running, with a name matching a created check item or a running name; together with the data source, plan, speed) that is not left in the context of the subsequent start; the indestructible entry of the "Landed data" summary.
- The page is marked "Page" before the target is used when a page is forced by `channel`; the target is not added as such. The page is not read as it is. The page is shown back on the route (the route is only on the mobile phone, the runner is turned off via `EvalHooks.skipReplay`); the target is marked "Page page" and does not close it back to the target. The page is written as a desktop of the web page; the file is downloaded for the recalculation, only in the open, fixed content, and the answer is in `note`.
- **Simulated website**: Questions that test web page operations (form filling, filtering, calendaring, pop-up login, uploading, switches in iframes...) are placed on the simulated website that comes with the evaluation. The results are fixed and are not affected by real website revisions and risk control.
  - Page on `app/src/androidTest/assets/eval-site/<Site>/`,One per station. `https://<Site>.ultronpro-eval.test/` Domain Name(`EvalSites`;`.test` It's a retention suffix.,No network.). The evaluation machine passed `EvalHooks.webAssetLoaders` Load them only in the task browser,It's not open.
  - The page lists the contents submitted by the user in the shared `common.js` (`EvalLog.add`) web site memory, with `/log.html` listed in one line; the title is checked with web_has and the title is written as "[category] name = value; name = value" (no space is ignored during check).
  - Clear the web page storage of these sites (`EvalSites.clearStorage`) before starting each question, and the submission and login of the previous question will not be retained.
  - Add `EvalSites.SITES` to the new site; shared files are placed in `eval-site/shared/` (the directory name starts with an underscore: packaging will discard this directory as a hidden directory), files that cannot be found in the site can be found there. Writing questions include the `marker` containing `{run}` as usual, and are checked by the web_has check item.
- `note` is written for the reviewer to see (why this question is asked like this), and is not used by the evaluator.

## How to run

First, use `LiveRunTest#configureProvider` to make the master model, then:

```sh
adb -s <Equipment> shell am instrument -w \
  -e class com.wangzan101.ultronpro.eval.EvalRunTest \
  -e evalRun <Runname> [-e evalSet <Contents or id Prefix,Like read/content>] [-e evalSplit tune|holdout] \
  [-e evalPriceIn <Input per million token Unit price> -e evalPriceOut <Output unit price> -e evalPriceCached <Cache unit price>] \
  com.wangzan101.ultronpro.test/androidx.test.runner.AndroidJUnitRunner
```

- `evalSet` runs the whole set (except smoke-smoke, special collection). `-e evalSplit tune|holdout` runs only one pool, not two pools (see "Turn and Keep" above). The whole set takes hours, running in groups by directory.
- During the development phase, ULTRON-PRO executes autonomously (`autonomous = true`, `confirmations = null` in `TaskRun`), the confirmation level does not take effect, and the automatic rejection (`EvalHooks.decisionFor`) in the evaluation will not be triggered, so there is no safety net. The `write` class runs as usual; the `irreversible` class does not run by default. **Don’t run it now**: Add `-e evalAllowIrreversible true` to actually send messages, delete data, and place orders. Questions that were not answered are recorded as skipped in the summary and the reasons are stated.
- Other parameters:`-e evalChannel web|app` Force every single question to be taken from the web page or App,Two routes.;`-e evalOnTakeover cancel|wait` Do you have to cancel or wait for someone to take over?(Default Cancel);`-e evalFlags none|<Keys=on,…>` Temporary retrofit speed switch,Run and recover.;`-e learnSkills on`、`-e memory on` It's the assessment that makes it a technicality, an automatic memory.(Default All Off,The score won't affect the last round.)。
- And the result is... App External File Directory `eval/<Runname>/`:`summary.md`(Include the "Run-Down Summary" section:First feedback, number of returns, model / Read Screen / Operation / Other times.,Line by Line)、`scores.jsonl`(Including full text of answer,Every tape. `metrics`)、`metrics.json`(Run Summary of Each `RunMetrics`)、`<id>/run/`(Full Run Record)Pull it outside the warehouse.;The result is not submitted to the warehouse.,The full text of the answer, the screenshot, the device sequence and the current route are not included in the summary.
- The data created for writing questions are marked, listed at the end of the summary, and manually cleaned.

## How to manually change the judgment

The evaluation machine is only for the first sentence. `<id>/run/` ..and can be modified after the running records in,The revision is written in the section "Manual revision" at the end of the summary.,Every one.:Topic idThe sentence. → New sentence, evidence.(Quote text from screen or original text of final answer)。

- Without evidence in the operating records, the verdict will not be changed.
- The word "failed" should not be replaced by the word "passed", unless the evidence shows that the answer was correct or that the correctness of the rule was the result (for example, the value in the answer was in the screen, but the writing was not recognized).
- The failure categories (`perception`, `route`, `barrier`, `app_state`...) are changed according to what actually happened in the running record, and single questions are not patched.
