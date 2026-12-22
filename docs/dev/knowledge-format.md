#Format of built-in knowledge and skills

CREDIT Chinese

Knowledge and skills are published on App, which is placed under `core/src/main/resources/`, `knowledge/apps/`, `knowledge/sites/`, `skills/`; the user ' s own personal skills are drafted by ULTRON-PRO on his cell phone; App knowledge is supplemented by a list of only facts (starting with each "-") and is also written on facts, not writing practices and regulations, and attached to APP.md (see `docs/dev/architecture.md` "Knowledge and Skills").

Three files, one thing:

| Documentation | What the hell? | Whatever |
|---|---|---|
| `knowledge/apps/<id>/APP.md` | What is this App, how the interface is organized, what functions, what can you see? | Conduct, methods of doing things |
| `knowledge/sites/<Main Domain Name>/SITE.md` | What is this site, how it is organized, what functions, and public interfaces? | Conduct, methods of doing things |
| `skills/<id>/SKILL.md` | What do you do with something like that? (Renewable, cross-App/) | Special practices in a certain industry, in a particular class |

## Common requirements

- ** only writes about the fact that ** is the subject of authorization, confirmation, suspension, and "do not create" "for the user" rules, which are not written in the knowledge.
- ** writes ** in its own language. None of these formats are used as "Providence" or "General Rule" or "Providence" or "Process" or "scope/stops/features".
- **Description of skills not to be quoted**. Skills can be named. App/Website(`app:<id>`、`site:<Domain Name>`),App/The website notes don't show "Customs." XX The skills.
- The ** phenomenon is written as a ** phenomenon. "The first page of the Internet Griely's "outs" and the bottom labels of the "outs" are two entry points, the former entering the delivery channel" rather than "no bottoms".
- The interface says "interface" "page" "entry" "button" and not "screen".
- The main text should not exceed 2500 words; large sections of information (site name code table, URL format, search syntax) should be placed in `references/`, and clearly indicate when to read which attachment in the main text.
- Keep facts such as package names, domain names, URLs, interface addresses, and field names as they are; it is better not to write down uncertain facts.

## APP.md

```markdown
---
name: bilibili # directory name , lowercase alphanumeric hyphen
display:, KITT
description: Video, Live and Dynamic ( does not exceed 60 The , says this App can do )
packages: ["tv.danmaku.bili", "com.bilibili.app.in"]
package_aliases: ["International edition | com.bilibili.app.in"]     # Optional:Which one of them is called the "A" package?
aliases: 2KTB station ", " Beep-kick "]
sites: ["bilibili.com"]            # Optional:Corresponding web knowledge
open:. Name used when opening App
pace: 1KT 3KT, which is a : option, limits the operation to ( too fast, can be stopped, verify or exit )
links: [" homepage | bilibili://... |tv.danmaku.biliK6KTK#
---
## What is
A couple of :s, this App, which service , offers, each of which is a few separate packages.

## Interface
Main pages, bottom labels, search entrances, and where are the common functions?

## Function
- **Function name**: Where to enter; whether to log in; what information can be seen (price, status, fields).

## Common processes
The only thing that you can tell is that ( is often asked to do, and you transfer, search, and search for ). The steps are written in the main text, which is more than ;, and which attachments are written in the `references/` Annex , body, when the steps are more than ;, against the specific menu name.

## Known phenomena
The entry, common window, load or refresh features are easy to mix.
```

## SITE.md

```markdown
---
name: bilibili.com # Main domain name
display:, KITT
description: Video, Search and User Home Page
domains: ["bilibili.com", "b23.tv"]
aliases: ["BStop!", "bilibili"]
apps: 3KTbilibili"]K# Optional App knowledge
Address for open: bilibili.com # when open
mode: desktop                      # desktop / mobile:Which page?
pace: 1KT 2KT, which is a limited access to :, which is too fast to see and too much to stop )
links: ["..."] # Optional
---
## What is

## Pages and URLs
The main page, the web site is written in ( with parameters, the ), the search portal.

## Function
- **Function name**: Which page it is on; whether to log in; what information can be seen.

## Interface
Optional address, parameters, return format for the public interface of :.

## Known phenomena
Optional.
```

`pace` It's a fact of the site.,It's not a model rule.:Only write. `careful`,It means the site limits the speed with which a visitor views it.(Turn pages, click details too fast or too much to be stopped, to verify.);There's no limit to not writing. `careful` Website,ULTRON-PRO Stop longer before changing pages on the same site(About 10–22 sec,The more you look, the longer you look.,Up to 30 sec),But the default is not limited to a few pages in one task.(You'll have to stop and ask people about the tasks you read, put together and the tasks that nobody's on next to.;The maximum number of pages is still in place.,`PagePacing.Limits.pageCap` It's only effective when it's worth it.). Verify while constructing:App And the website.(You can't write skills.),value is not created.

App It's... `pace` It's the same thing.:Yes. `careful` It's... App Limit the speed of an account operation(It's too fast. Too much to turn will be stopped.,I'm not even getting out of the login.)ULTRON-PRO Here. App Lee recognized it by its name.(`packages` Whichever one of them counts.),Every step of the way, it stops longer.(New Screen Covenant 2.5–5 sec,And press this screen for a period of time to read.,Up to 15 sec;Same screen, then the appointment. 1–2 sec),I'm gonna scratch it down a little bit.,And it's slower to type.;Default does not limit the number of screens to one task(The mechanism for the maximum number of screens is still in place.,`AppPacing.screenCap` It's only effective when it's worth it.). None of this is done when the rhythm selection is run in the settings.

The site directory can be marked with a `scripts/`: Site command (. js with the head of `/* ultronpro-command`) or sandbox script (listed in `scripts/manifest.json`).

## SKILL.md

The same format as self-settled personal skills (see `prompts/roles/skill_draft.md`):

```markdown
---
name: pdf-text
display: for PDF text
description:, a word of :, and what's the condition of using this skill?
aliases: ["Read it. PDF", "PDF Translating"]
App knowledge name used by :
sites: [] # Optional web-based knowledge name used by :
---
## Entrance
## Steps
## Where to go wrong
## How to calculate it (verify evidence)
## When to stop and hand it over to the user
```

Skills to write "such things" regardless of trade or type; can be accompanied by `references/` attachments and `scripts/` scripts.

## Retention and removal of header fields

Remove: `risk`, `status`, `updated`, `verified_on` (metadata not used for running).
`terms` is reserved for skills only; App and website is based on `aliases`.

## Imported skills

The skills imported from other places are read in Agent Skills (head of `name`, `description`, options for `license`, `compatibility`, `allowed-tools`, `metadata`; text is free)
The five sections above are not required to be saved as they are; also recognize extension fields such as Claude Code (relayed after index description), `disable-model-invocation` (not indexed in opening).
ULTRON-PRO has its own skills shared in zip, so only the head field of ULTRON-PRO is moved into `metadata`, and other tools can be installed directly.

## How does Agent use these files?

The knowledge (App, website) and skills have a pair of "reading for /" tools:

| Tools | What? | Parameters |
|---|---|---|
| `knowledge_search` | App and website knowledge, maximum 10 | `query`; optional `kind` (`app` / `site`) |
| `knowledge_read` | Read one. App Or website knowledge,Or its attachments. | `name`(Written `app:<id>`、`site:<Domain Name>`);Optional `file_path`(`references/` Annex to the letter) |
| `skill_search` | Skills, built-in and user-specific skills checked, maximum 10 | `query` |
| `skill_read` | Read a full skill or an attachment to it | `name` (can be written in `skill:<id>`, personal skills `personal:<id>`); optional `file_path` |
| `skill_import` | Import skills from user-to-user links and put them directly into my skills trial | `source` (link to or from original user language or `owner/repo`); optional `skills` |

- When entering an App or website, its knowledge text has been automatically given to the model. `knowledge_read` is mainly used to read attachments or read Apps/websites that have not yet been entered.
- The results of `knowledge_read`, `skill_read` will list executable scripts and their `scriptSource`; use `run_bundled_script`(`source`, `script`, `args`) to run in the sandbox, see `docs/dev/skill-scripts.md`.
- The site command runs by name, as does the site 's site command.
- The tool name appearing in the knowledge, skills, and prompt words must be the currently registered tool and will be checked by the test.

