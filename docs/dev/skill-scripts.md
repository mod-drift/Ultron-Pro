# Sandbox script

Skills and website knowledge can be carried with scripts, which can be placed under the `scripts/` in their respective directories. When these directories are packed, they appear under `/opt/ultronpro/skills/` in the sandbox
Runs by `run_bundled_script` in the sandbox. Parameters:

- `source`: the directory where the script is located, that is, the `scriptSource` given in the results of `knowledge_read` and `skill_read`, for example `skills/documents`;
- `script`: the script path in the directory, such as `scripts/extract_pdf.py`;
- `args`: Argument array (up to 50), handed to the script as it is, without going through the shell;
- `timeoutSec`: time limit, 1–600 seconds, default 60.

Interpreters are selected by extension: `.py` with python3, `.mjs`, `.js` with node, `.cjs` with node, `.sh` with sh, `.bash` with bash (`ScriptManifest.interpreterFor`).

## Imported skills

Skills imported from elsewhere(See `architecture.md`"Import skills elsewhere.")Sync in `/opt/ultronpro/skills/imported/<Name>/`,`source` Write `imported/<Name>`。
They are stored as they are, without a list of their own, and ULTRON-PRO is imported to generate a copy of it (`SkillDeps.manifest`, only in the sandbox, in the original language):

- The interpreter is by extension. If there is no extension, look at shebang (python, node, bash, sh), and write it in the `interpreter` of the manifest item.
- You're gonna have to clean it out of your script.:Python It's... import(Remove the stylized and skill-carrying modules.,Common import Change name to pip Synchronising folder,Like `PIL` → `pillow`)、`requirements.txt`、`package.json` It's... dependencies、JS It's... `require` / `import`,And the orders in the text.(Like `markitdown`、`bash`). Written `apk:<Package>`、`py:<pip Synchronising folder>=<import Synchronising folder>`、`npm:<Package>`。
- I'll fill up any scripts of this skill for the first time.:`apk add`,Alpine There's a match. `py3-<Synchronising folder>` It's the priority.,Other `pip install --break-system-packages`;npm Packaging in `/opt/ultronpro/node_modules`,The skills catalogue can be found up. The process is documented.,No more in-services this time;If you can't, you can't. You need to get something online.,As with the other orders, "Accepted scripts to network."(Default Open);I can't close the time.,It'll tip to open.


There is currently a script in the warehouse:

| Script | Location | What for? | What can I get you? |
|---|---|---|---|
| `scripts/extract_pdf.py` | `skills/documents/` | Text type PDF to remove words from, by page, by metadata, by writing files; scanned files not processed | Alpine Package |

The above position is under `core/src/main/resources/`. Scripts are all accompanied by `--help`, exiting as non-0 when an error occurs, and writing a cause for a standard error.

## `scripts/manifest.json`

Each directory with script has a `scripts/manifest.json`, an array, one for each script:

```json
[
  {"file": "scripts/extract_pdf.py", "runnable": true, "needs": ["apk:py3-pypdf"]}
]
```

- `file`: The path of the script relative to the directory; items that are not relative paths within the directory will be discarded.
- `runnable`: whether it can be run in a sandbox. `false` scripts are only used to indicate what is missing, and `run_bundled_script` will reject them.
- `reason`: optional, the reason given when `runnable` is `false`.
- `needs`:depends on the list.`apk:<Package Name>` It means you need this. Alpine Package(It must be. `SANDBOX_PACKAGES` Lee.);`net` This means that there is a need for networking.
- `network`: Is there a connection? For `true`, `run_bundled_script` refuses to run and hints to open when users turn off "Authorize Script Networking" (by default) in setting up advanced ZoomKT.

The resolution and the "can run at this time" determination are `core/.../knowledge/ScriptManifest.kt`; the list, the scripts mentioned in the document and the scripts are correct and checked by `BundledScriptsManifestTest`.

## Running environment

Sandbox based on Alpine 3.22,`SANDBOX_PACKAGES`(`core/.../cap/sandbox/SandboxPackages.kt`)List & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & APK A self-attended package,The complete list is based on that.:Python and Node Operating environment(with pipnpm Waiting for the pack.);Package for processing documents and pictures(Like PDF For taking scripts. py3-pypdfpoppler-utilspy3-pillow,and Chinese fonts);Common command line tool(Like curlzipgitjq);And get the cell phone to handle local time. tzdata
These packages are loaded with the APK environment (`tools/sandbox/build-runtime.py`, see `tools/sandbox/README.md`) at the time of construction; when the package changes, the version of the operating environment changes and the cell phone starts automatically unpacking.
