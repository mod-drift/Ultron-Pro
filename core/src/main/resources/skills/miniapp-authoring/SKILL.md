---
name: miniapp-authoring
display: Make small apps
description: When users want to create or modify a small tool that can be used long-term (ledger, list, tracker): how to write the list, how to assemble the interface, how to incremental modifications
aliases: ["Make small apps", "Make a little tool", "Make an account book", "Make a list", "Make a tracker", "Modify minor applications", "Add features to the mini app", "mini app"]
terms: ["Small applications", "Gadgets", "Ledger", "Checklist", "Tracking", "Clock in", "Record", "Price marking", "Pickup code", "Add field", "Interface changes"]
---
## When to do it

- When a user wants a small tool to repeatedly record and review in the future (ledger, check-in, clock-in, tracker, price tracking, pickup code), they can create a mini-app, or if the user says, "Make this a mini-app."
- Just give the result once (calculating an account, organizing a table, creating a document) directly, no small apps. User preferences and facts ("I don't eat cilantro") are memorized; The first is how to handle things later.
- Use existing mini-apps if they can run (they are listed in the startup mini-app index, or `miniapp_open` list all without IDs); If you want to add features, modify them; don't create a new one for the same thing.
- Creation and modification are only through `miniapp_save`. If you don't have this tool on hand, honestly tell the user that it won't be changed this time, let alone say it's already done.

## Two things to ask first

If the user only says one sentence ("Help me with bookkeeping"), use `ask_user` to clarify one or two points that most affect the approach. If the user has already made it clear, don't ask:

1. **What to record and what to see**: What fields are available for each record (amount, category, date, notes, etc.), and what summaries or charts you want to see.
2. **Where does the data come from**: Users record it themselves on the interface, have ULTRON-PRO record it in conversations, or automatically (regularly check the web or app, or record notifications when an app appears). Only those automatically remembered will write the data source.

Do it when asked; don't read the entire list to users for confirmation.

## List app.json

The entire manifest is a JSON object. Unfamiliar keys will be rejected; Default values do not need to be written.

- schema: write 1.
- name: a short name for someone to see. description: A sentence to show people.
- forUltronPro: One or two sentences shown to ULTRON-PRO about "when to use and which action" will be indexed at the start, showing only the first 60 characters, with important ones written first; If there is a monetary amount, specify which currency it is (e.g., "Unit of amount is yuan").
- tables: Table name → `{"columns": {Listed names → Column declaration}}`. Table and column names start with lowercase letters, using only lowercase letters, numbers, and underscores, with a maximum length of 40. Each table automatically has _id, _created, _updated (milliseconds), and _source (who wrote it), so don't declare it yourself.
- Column declaration: type is required; required (required, default is no); default(default value, time can be written as "now", date can be written as "today"); values(optional value for enum, required); ref (which table the ref column points to in this application).
- actions: Action name → Action declaration (same name rule for action names). Writing data is done through actions: interface, ULTRON-PRO, data sources, and scripts are all the same.
- feeds: Data source (if not listed, don't write it).
- uses: Additional abilities used (if not available, not listed).
- UI: interface entry, default ui/index.html. lib: Component library version, default is 1, no need to write it.

### Column type

| type | |, stored in the database When writing via an action, give |
|---|---|---|
| text | Text | String |
| number | Number | Number |
| money | Integer, one percent of the main unit (hereafter referred to as "minutes": 12.5, stored as 1250) | Primary units (YUAN, USD, EUR, ......), such as 12.5 |
| bool | 0 / 1 | true / false |
| time | Millisecond timestamp | "now", local time "2026-11-30T12:00", milliseconds, or only the date, "today" (that day at 0:00; When setting the filter boundary, compare it to the whole day, see filters) |
| date | yyyy-MM-dd text | "2026-11-30" or "today" |
| enum | A | A |
| ref | Another table _id | Integer |
| json | JSON text | Any JSON |
| file | Relative path under data/files/ | Relative path (select the interface using ultronpro.ui.pickFile) |

### Types of Movements

Each action must have a title (the name for others) and a kind.

| kind | What to do | The |to be written
|---|---|---|
| insert | Insert a row, check by column, and use the default value | for missing columns table; params optional: only these columns are accepted, not all columns are included; Once written, it must include a required column |, which has no default value
| update | Press _id to change the column | table; params optional: only these few columns of |
| delete | Press _id to delete a line | table |
| query | Taking row according to the condition | table, filters, orderBy, limit(1 to 1000) |
| aggregate | Group summary | table, groupBy, count: true, sum / avg / min / max (column named list), filters; The output columns are count, sum_<Column>, avg_<Column>... |
| ask_ultronpro | Assign the goal to ULTRON-PRO as a task with a user present | goal、params; Uses requires task |
| ai | Adjust the lightweight model once | prompt、params; then optional: the model returns JSON when the parameter is passed to this write action; uses must have AI |
| script | Run a Python script from the package in the sandbox | file、inputs、writes; Uses requires script |

- filters: Parameter name → "<Column> <Compare and match>", comparator = != < <= > >= like, e.g., `"from": "at >="`; Add the condition to the parameter given during the call. The boundary of the time column only provides date time comparisons, which correspond literally to the entire day: < is before that day, <= Until that day ends,> is after that day, > = starts from 0:00 on that day; So for 'to a certain day', write <=(`"to": "at <="`) to include that day. Write "<Column>" or "<Column> desc" by orderBy.
- In goal and prompt, use {{Parameter name}} to fill in the parameters for this call. **Each {{Name}} must be written into the params of this action**; otherwise, it cannot be saved. Templates only fill in values, not SQL.
- ask_ultronpro is for the button on the interface (ultronpro-ask): if ULTRON-PRO tries to set it yourself, it will be rejected, so you can do what needs to be done directly. In goal, clearly state where to view, which action to set to `miniapp_run` after viewing, and how to fill in parameters.
- When AI has 'Then', prompts require the model to return only one JSON object, with the key being the parameter for the write action.
- script:file is a Python file under scripts/ in the package, stored together with files. inputs is named → read-only SQL. First, run it well and write it together with the call parameters into a JSON file. The path is the first parameter of the script, and the content is {"params": ..., "inputs": {name: {"columns": [...], "rows": [...]}}}. The script does not touch the database, only typing {"writes": [{"action": write action, "params": {...}}], "message": "one-sentence explanation"}; Writes can only display actions listed in writes that declare actions, and the entire batch is limited to 60 seconds. In inputs, the money is the 'fen' (points), and the parameters written back should be reverted back to the main unit. Buttons on the interface use <ultronpro-run>: Phones without a sandbox cannot run scripts; they will automatically gray out and state the reason. Buttons you wrote yourself can't do this.

### Data Sources (Feeds)

Each entry: id (name rule), title, on (one of the three types below, exactly one of the following), then (which writing action is used), fill (fixed parameter, optional; The key must be the column that the then action holds, not an internal column like _created; The value of the notification class must also be converted to: the category must be in the enum values, the amount must be a number, and the _id for changes or deletions must be integer line numbers. Bad values that cannot be covered by regular or model errors during save, while the rest are checked during actual writes). Everything is turned off when installed, **only the user can open it**: open the mini app, click "Data Source" in the menu, and open each item one by one; The notification class also provides ULTRON-PRO with notification permissions (there are buttons on that page), and you can also choose which app notifications to record. If you can't open it, using any tool, system settings, or tapping the screen won't work, so don't try it; When the user is about to drive, tell them where to go.

1. **Timer**: `"on": {"schedule": {"dailyAt": ["09:00", "21:00"]}}` (weekdays can be added, 1 to 7 are Monday to Sunday) or `{"schedule": {"everyMinutes": 60}}` (at least 15). goal: Required field: Tasks the ULTRON-PRO does when no one is present (which webpage or app is opened, what is viewed); after retrieval, it is written to it via then.
2. **Webpage Requirements**: `"on": {"webCheck": {"condition": "Open a certain webpage to see if it's in stock", "everyMinutes": 60}}` (at least 15). condition is a read-only check, and only targets are executed when the condition is met; goal is required.
3. **Notice**: `"on": {"notification": {"apps": [], "match": "Regular Rules"}}`. Regular named groups (? <Listed names>…) Directly write the action parameter (the amount is taken as the main unit); Leave apps blank; after installation, users select their own options. When writing "ai": true, columns not retrieved in the regular script (required or optional, excluding those with default values) are supplemented by the lightweight model from the original notification, and uses must include ai; If all required fields are filled in but the model hasn't been filled, just write them out, leaving those columns blank. The notification body is foreign text and is treated as a parameter value. Every required parameter in the then action (columns required for insert without default values, _id for update and delete) must have a source: fill, regex named group, or "ai": true (the latter two only accept columns for the action); otherwise, an error will be triggered when saved. Notifications can only change or delete the fixed line in the fill; Each notification should be recorded as a stroke, followed by an insert.

### uses

- AI: AI actions and notifications for AI supplementation.
- task:ask_ultronpro action.
- script: script action.
- net: The page sends its own HTTPS request. External data is prioritized for data source and retrieved by ULTRON-PRO; It is only declared when the page itself is indeed going to call an HTTPS interface.

When importing someone else's small app, users see these capabilities one by one and don't write what they don't need.

## Interface

The entry file (ui/index.html) is a page of HTML, **only assembled with component libraries**: does not cite frames, nor cite other scripts, fonts, or images. Skeleton:

```html
<!doctype html>
<html lang="zh">
<head>
  <meta charset="utf-8">
  <meta name="viewport" content="width=device-width, initial-scale=1">
  <title>Ledger</title>
  <link rel="stylesheet" href="https://lib.ultronpro.local/1/ultronpro-ui.css">
  <script src="https://lib.ultronpro.local/1/ultronpro-ui.js"></script>
</head>
<body>
  … Component...
</body>
</html>
```

- **Pages cannot connect to the internet by default**: only two addresses are loaded, the package itself files (https://app.ultronpro.local/) and component libraries (ultronpro-ui.js and ultronpro-ui.css under https://lib.ultronpro.local/1/); Requests from other addresses (fetch, CDN, web images, and fonts) are all blocked. Clicking the link on the page will hand it over to the system browser to open. External data is prioritized for data sources, allowing ULTRON-PRO to retrieve it; Only when the page needs to call an HTTPS interface does it declare 'net' in uses. After declaring, the page can send HTTPS requests, and users will see this item during import.
- Colors, fonts, rounded corners, and shades follow ULTRON-PRO's theme; do not write your own color schemes; When formatting, write a small amount of CSS on the page, and use variables like var(--ultronpro-fg) or var(--ultronpro-accent) for color. The fixed text in the component is provided by ULTRON-PRO according to the user's language; Titles and tags written by the page themselves should be in the user's language.
- The component's query is the original read-only SQL, and what you see is the value stored in the database: **money column is a partition**; to display the primary unit, write amount / 100.0 in SQL; Time is milliseconds. The declaration action taken with action is already the main unit. **The component itself never converts the amount**: ultronpro-list, ultronpro-stat, ultronpro-chart, and ultronpro-calendar display the numbers given by the query; The amount entered in the ultronpro-form is the primary unit, and the original is left to the writing action.
- List query with _id and _source: delete and source tags based on them. For the source tag "Undo this entry," you need to know which table the row is in: for tables with action or delete actions, and if none exist, press the outermost SQL FROM table.
- Components refresh themselves after data changes, without writing refresh code. If there are enough components, no scripting is written; If you really need to write, just use the ultronpro interface below and write short.

### Component

| Tag | Property | What to do |
|---|---|---|
| <ultronpro-list> | query="SQL" or action="Query action"; item="Template"; delete="Delete action" | List rows, replace {{Column}} in item with the value of this row (the time column shows the local time). If not writing item, use · rising in various ranks; Click one row to expand all columns; Delete key points twice; Each line brings the source tag |
| <ultronpro-form> | table="Table"; action="Write action"; fields="Column, column"; labels="Name, Name" (optional, corresponds one-to-one with fields, do not write column names) | Generate input items according to the table structure (amount and number are number boxes, enum dropdown, bool switch, date selector, text is text box), and columns left blank are used as default values; The button is the title of the action; Clear and prompt |after submission
| <ultronpro-stat> | query="SQL"; label="Text"; format="money, number, or text" | A large number to retrieve the first row and column of the query; money displays two decimal places and does not convert (in SQL, divide by 100.0 first) |
| <ultronpro-chart> | query="SQL"; kind="line, bar, or pie"; x = "column"; y = "column" | Polylines, bars, pie charts; When x is in the time column, it is displayed as a date; Pie charts can have up to 8 pieces; any more are combined into "Other" |
| <ultronpro-checklist> | table="Table"; done="bool column"; label="Column"; update="Update action" | Check off a checklist to list the entire table, with unfinished items listed first; Check the box to change the done column via update (update params must have done columns) |
| <ultronpro-calendar> | query="SQL"; date="Column"; label="Column" | Calendar displayed by date column; the date column can be either date or time |
| <ultronpro-empty> | text="text" | A blank state prompt |
| <ultronpro-ask> | action="ask_ultronpro action"; params='JSON object' | The "Send ULTRON-PRO to Handle" button with the ULTRON-PRO label and text is the title of the action; No parameter written params="{}" |
| <ultronpro-run> | action="script action"; params='JSON object' | Run the button for this script action, the text is the action title, and after running, the message provided by the prompt script; If the phone has no sandbox, gray it out and state the reason; Only script actions are recognized; other types will report errors |
| <ultronpro-source-badge> | source="…"; batch="Unnumber", or table="table" row="_id" | Source tags for rows ("ULTRON-PRO recorded" or "automatically recorded") and "Undo this entry" (undo the batch inserted into this line); If the source is user, it will not be displayed; Lists, lists come with |

### Bridge: ultronpro on the page

Returns all Promises, recognizing only this one small app.

| Interface | Description |
|---|---|
| ultronpro.run(action, params) | Assign a declared action: params by name, money by main unit; Source is recorded as user. ask_ultronpro, ai, and script are also tuned by it, and use 'uses' to allow |
| ultronpro.query(sql, args) | A read-only SQL with args as an array, fill in the ?s in the SQL in order; Values are stored in the database (money is points); Up to 1,000 rows |
| ultronpro.schema() | Table structure and action list of this small app |
| ultronpro.onChange(cb) | If the data changes, it will retrace |
| ultronpro.undo(batch) | Undo a batch of | according to the cancellation number
| ultronpro.ui.toast / share / openFile / pickFile | A prompt: System Share, open the file in the file column, and let the user choose a file to save in data/files/ |

## New

`miniapp_save` Without id:manifest, give the entire copy; for each file in files, assign content (at least to the interface entry), and note write a sentence about what was done this time. Files do not contain app.json; lists are only provided through manifests. Before saving, it checks the checklist during runtime and runs the interface on an invisible page; If there are any issues, return them one by one, save nothing, and revise the original text before saving it.

Only if the result is OK is it considered done. A small app card will appear below the answer. Tell users what to call and how to use it; If there is a data source, follow the feedsOff in the results to tell the user where to open it (open the mini app→ menu → "Data Source"); For notification classes, ULTRON-PRO must also be notified of usage rights), so don't open it yourself. This conversation becomes its modified dialogue.

## When Modifying

1. First, use `miniapp_open` with ID to view business cards: tables and columns, actions and parameters, data sources, outline of interface files, and current version. When changing the interface, you can read the full text of that file with file. In the business card and the app.json read, **fields that are still default values** are omitted (required: false, unwritten params, empty feeds and uses, etc.).
2. Use `miniapp_save` with id and baseVersion (the version on the business card), only posting the changed parts:
   - Manifest Patch (JSON Patch for add, replace, remove, paths separated by /, and keys with /write ~1, ~ write ~0). **Use add to assign values to fields not appearing on the business card, do not use replace**: If the field is omitted and the replace cannot be found, it will fail.
   - Rename columns using move(from old column path, path new column path), data follows; Don't delete and add again.
   - For files, use edits:find to be a word-for-word paragraph in the original text, expect is the number of times it appears, not the entire rejection; New files or major changes to content; Delete files to delete: true.
   - **app.json Cannot be placed in files**; the manifest can only be modified via manifestPatch or manifest.
   - Changed the action name and column name, and changed all the necessary parts in the interface; otherwise, the test run would report an error.

   ```json
   {"id": "ledger-3f9a", "baseVersion": 4,
    "manifestPatch": [{"op": "add", "path": "/tables/entries/columns/budget", "value": {"type": "money"}}],
    "files": [{"path": "ui/index.html", "edits": [{"find": "<ultronpro-chart", "replace": "<ultronpro-stat label=\"Budget\" format=\"money\" query=\"SELECT sum(budget) / 100.0 FROM entries\"></ultronpro-stat>\n  <ultronpro-chart", "expect": 1}]}],
    "note": "Add budget fields and budget numbers"}
   ```
3. **Deleting columns, tables, changing column types, and deleting enum values will cause data loss**: Store as usual, `miniapp_save` return miniapp_needs_confirm and list the data that will be lost, without changing anything. At this point, use `ask_user` to ask the user what they will lose; After the user agrees, save again with confirmDestructive: true; if disagreed, change to a method that does not lose data (for example, just not displaying it on the interface). Without asking the user, they just took confirmDestructive and refused, still getting rejected.
4. Return to version conflict notes that the changes were changed elsewhere: reopen and redo the changes in the new version.
5. After saving it, inform the user what has been changed.

## Three Complete Examples

Each copy is a `miniapp_save` full parameter (manifest + files + note) for a new creation and read with `skill_read` file_path. Before doing it, read the one that most closely matches what you want to do, and write it down.

- examples/ledger.json: Ledger. One table, one entry / deletion / summary three actions, automatic posting of bank debit notifications; The interface includes monthly expense figures, accounting forms, categorized pie charts, and detailed lists.
- examples/price-watch.json: Price tracking. The two tables are linked with refs, queries and aggregate actions, ULTRON-PRO is sent daily to check current prices, and the "Check Now" button (ask_ultronpro); The interface features product lists with current prices, line lines, and bar charts.
- examples/parcel-codes.json: Pickup code panel. Express notifications automatically record pickup codes (regular pickup, AI adds pickup locations), only allowing changes to the "picked" action; The interface features forms for pending counts, checklists, and manual supplements.

## Places prone to errors

- Amount: the action parameter and the result of the declared action are the main unit (e.g., 12.5); The original SQL (component query, ultronpro.query, `miniapp_query` SQL, script inputs) is the partition.
- Each action must have a title; Write actions with tables; Columns in filters, orderBy, and groupBy must be inside the table (you can use _id, _created, _updated, _source).
- Every {{Name}} in the ask_ultronpro goal and AI prompt must be in the params.
- When net is not declared, do not request external addresses (fetch, CDN, web images) on the page; Don't write colors yourself.
- forUltronPro Clearly state when and which action is used, not just repeating the description.
