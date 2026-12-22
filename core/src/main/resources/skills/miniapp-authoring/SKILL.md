---
name: miniapp-authoring
display: Create small apps
description: Users have to make and change a small tool that can be used for the long term(Books, lists, trackers)Time:How does the list go? How does the interface go? How does it go?
aliases: ["Miniapp-authoring"]
terms: []
---
## When?

- ()A little application.,
- One result at a time.()- Right here.,()Remember.;
- You can use it first for the little applications you have.(The little app index for the start of the game.,or `miniapp_open` No, I don't. id List All);Change it if you want to add more functionality.,
- Make and change only `miniapp_save`,

## I'll ask you two things first.

The user said one thing.()Time,Use `ask_user` Ask one or two of the most influential things.,Users have made it clear that no more questions are asked:

1. ****:Which fields are on each record?(…),
2. **Where did the data come from?**: ULTRON-PRO Remember,Or do you remember it?(Time to go to web page or App  App When you get the notice, remember it.)

Just ask and do it.,

## List app.json

The whole list is one. JSON ;

- schema:Write 1
- name:description:
- forULTRON-PRO:Here. ULTRON-PRO ,It's going to be the opening index.,Show only before 60 Word,Write the first one in a tight line.;If you have a money, you can specify which currency.()
- tables:Table name → `{"columns": {Listing → Column Declaration}}`. Listing, listing, starts with lowercase letters,Lowercase letters, numbers, underlineds only,Maximum 40. Each table automatically has _id_created_updated(milliseconds)and _source(Who wrote it?),Don't make a statement.
- Column Declaration:type Required;required(Required,Default No);default(Default value,time Writable "now",date Writable "today");values(enum Optional value,Required);ref(ref Which table does it point to?)
- actions:Action Name → Action statement(Same name for action.):ULTRON-PRO
- feeds:Data sources(I don't have it.)
- uses:Additional capabilities used(I don't have it.)
- ui:Interface Entry,Default ui/index.htmllib:Component library version,Default 1,

### Column Type

| type | Courge. | When writing |
|---|---|---|
| text | Text | String |
| number | Number | Number |
| money | Integer,One percent of the main unit.(:12.5 Save As 1250) | Main unit(……),Like 12.5 |
| bool | 0 / 1 | true / false |
| time | millisecond time stamp | "now"Local time "2026-11-30T12:00"milliseconds,Or just the date,"today"(That day 0 Points;When you're filtering, you press that all day.,See filters) |
| date | yyyy-MM-dd Text | "2026-11-30" or "today" |
| enum | values One of them. | values One of them. |
| ref | The other watch in the line. _id | Integer |
| json | JSON Text | Any JSON |
| file | data/files/ Relative Path Down | Relative Path(Interface ultronpro.ui.pickFile Choose) |

### Action type

Every move has to be made. title(A name for people to see.)and kind

| kind | What for? | To write. |
|---|---|---|
| insert | Take a line.,Verify by Column,Default for missing columns | table;params Optional:Just a few columns.,Do not write all columns;Writes columns that contain the required unfilled values |
| update | Press _id Columns to be given | table;params Optional:Just a few of them. |
| delete | Press _id Delete a line | table |
| query | Line on Conditional | tablefiltersorderBylimit(1 Present. 1000) |
| aggregate | Group Summary | tablegroupBycount: truesum / avg / min / max(List of listings)filters;Output column called countsum_<Columns>avg_<Columns>… |
| ask_ultronpro | - Put it on. goal Send it. ULTRON-PRO A task when a user is present | goalparams;uses Yes. task |
| ai | Switch to light model. | promptparams;then Optional:Model back. JSON When the parameter is given to this writing action;uses Yes. ai |
| script | In the sandbox, in the bag. Python Script | fileinputswrites;uses Yes. script |

- filters:Parameter Name → "<Columns> <Comparer>",The comparator is = != < <= > >= like,Like `"from": "at >="`;The time bar boundaries are only given the date, literally, for the whole day.:< It was that day before.,<= Until the end of the day.,> After that day.,>= From that day on, 0 Light;So "someday" means "that day." <=(`"to": "at <="`)orderBy Write "<Columns>" or "<Columns> desc"
- goalprompt Inline {{Parameter Name}} **Every one. {{Name}} It's all about this action. params**,,I can't. SQL
- ask_ultronpro It's for the interface.(ultronpro-ask)It's for you.:ULTRON-PRO You'll be rejected if you switch it yourself.,goal  `miniapp_run`
- ai Yes. then Time,prompt We're gonna need only one model back. JSON Object,
- script:file It's in the bag. scripts/ Down Python Documentation,Whatever. files inputs It's a name. → Read-only SQL,Run and write one with the call parameters. JSON Documentation,Path is the first parameter of the script,The contents are... {"params": …, "inputs": {Name: {"columns": […], "rows": […]}}},Only play in the last line of the standard output {"writes": [{"action": Write Action, "params": {…}}], "message": "A note."};writes There's only action statements in there. writes Written Actions listed in,It's a whole bunch.,Time frame 60 sec.inputs - Yes. money Yes, I'm in., <ultronpro-run>:A cell phone without sandboxes can't run a script.,It automatically ash and explains why.,

### Data sources(feeds)

Every one.:id(Name rules)titleon(The next three just happen to be one.)then(By which action?)fill(Fixed Filled Parameters,Optional;If the key is... then Lines for Action,Do Not Write _created This internal column;The value of the notification class is converted to:The category must be in. enum It's... values Lee.,The amount must be the number., _id ,Check the rest while actually writing),**Only users can open it.**:Open small applications,,Open item by article;The notification class is there. ULTRON-PRO Notice of right of use(There's a button on that page.),,,Don't try.;When user wants to open,

1. **Time**:`"on": {"schedule": {"dailyAt": ["09:00", "21:00"]}}`(- Yeah. weekdays,1 Present. 7 Monday to Sunday.)or `{"schedule": {"everyMinutes": 60}}`(At least. 15)goal Required:No one was there. ULTRON-PRO I'm gonna do it.(Open which page or page App What are you looking at?),Take it back. then
2. **Web conditions**:`"on": {"webCheck": {"condition": "Open a page to see if there's any.", "everyMinutes": 60}}`(At least. 15)condition Read-only check.,When you're satisfied. goal;goal It's gonna be filled.
3. **Announcements**:`"on": {"notification": {"apps": [], "match": "The right."}}`. Regular Naming Group (?<Listing>…) Parameters for writing actions directly(The amount is the main unit.);apps Leave it empty.,Users are packed and write by their own choice. "ai": true Time,The column that was not picked up.(It's all filled and filled.,Not counting the defaults.)Complemented by lightweight model from the original notification,uses Yes. ai;The originals are filled in, the model is not filled in.,The columns are empty. The text of the notice is foreign.,is only a parameter value.then Every argument required for an action(insert Columns that need to be filled without defaults,updatedelete It's... _id)We all need a place to come.:fill I wrote it. The regular name group got it.,Or written. "ai": true(The last two are only action-only columns.),Otherwise, you can save the error. fill The line in the box.;I need to keep a note of every notice.,Answer insert

### uses

- ai:ai  ai
- task:ask_ultronpro
- script:script
- net:Pages By Yourself https ,By ULTRON-PRO Go get it.;Only the pages themselves do have to be adjusted. https

When importing a small application from another person,Users will see these capabilities on a case-by-case basis.,

## Interface

Entry file(ui/index.html)It's a page. HTML,**Only with the assembly library**:No frame quoted,:

```html
<!doctype html>
<html lang="zh">
<head>
  <meta charset="utf-8">
  <meta name="viewport" content="width=device-width, initial-scale=1">
<title>Account books</title>
  <link rel="stylesheet" href="https://lib.ultronpro.local/1/ultronpro-ui.css">
  <script src="https://lib.ultronpro.local/1/ultronpro-ui.js"></script>
</head>
<body>
…Component…
</body>
</html>
```

- **Page Default Not Connected**:Only two addresses were loaded.,The file in the bag.(https://app.ultronpro.local/)and the assembly library(https://lib.ultronpro.local/1/ Down ultronpro-ui.jsultronpro-ui.css);Request for another address.(fetchCDN, web images and fonts)All are stopped. Link points on the page are turned on by the system browser. Data sources are given priority outside,Jean. ULTRON-PRO Go get it.;The page itself does have to be changed. https Only when you're interfaced. uses The statement net,Pages can be sent after declaration https Request,The user will see this when importing.
-  ULTRON-PRO Subject,Don't write your own color.;Small when you want to type CSS It's on the page.,Colours var(--ultronpro-fg)var(--ultronpro-accent)  ULTRON-PRO By language of user;
- Component query It's the original read-only. SQL,The value of the library is seen.:**money Columns are divided**,To show the main unit is here SQL Inline amount / 100.0;time  action **The components themselves never convert the amounts.**:ultronpro-listultronpro-statultronpro-chartultronpro-calendar It shows the number of queries.;ultronpro-form The amount in it is the main unit.,
- List query Take it. _id and _source::Press actiondelete Table of Actions,I'm not gonna press it. SQL Outermost FROM
- The components are updated when the data changes.,;I really want to write it.,Only the ones below. ultronpro Interface,

### Component

| Tab | Properties | What for? |
|---|---|---|
| <ultronpro-list> | query="SQL" or action="Query Action";item="Templates";delete="Delete Action" | List Rows,item Lee. {{Columns}} Replace the value of this line(time Column shows cost-field time),Do Not Write item Time · Line up rows;Expand All Columns by Line by Click;Delete two points;Source tag per row |
| <ultronpro-form> | table="Table";action="Write Action";fields="Columns,Columns";labels="Name,Name"(Optional,and fields One-on-one.,Do not write to show listing) | Generate input items by table structure(enum Pull, pull.bool ),Unfilled columns with default values;Buttons are action. title;& & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & |
| <ultronpro-stat> | query="SQL";label="Text";format="moneynumber or text" | A big number.,Take query first row first column;money Show two decimals,No longer convert(SQL Division first 100.0) |
| <ultronpro-chart> | query="SQL";kind="linebar or pie";x="Columns";y="Columns" | ;x Yes. time Show as Date when Column;The most pies. 8 Blocks, |
| <ultronpro-checklist> | table="Table";done="bool Columns";label="Columns";update="Update Action" | Checklist,List the entire table,The unfinished business is in front of you.;Check update Change of action done Columns(update It's... params Yes. done Columns) |
| <ultronpro-calendar> | query="SQL";date="Columns";label="Columns" | Calendar by Date Column,date Columns can be date or time |
| <ultronpro-empty> | text="Text" | An empty state hint |
| <ultronpro-ask> | action="ask_ultronpro Actions";params='JSON Object' |  ULTRON-PRO ,- Yeah. ULTRON-PRO Tag,Text is action. title;No arguments params="{}" |
| <ultronpro-run> | action="script Actions";params='JSON Object' | Run the button for this script action,Text is action. title,I ran the tip script. message;This phone is ash when there's no sandbox and it says why.;Only admit it. script Actions,Other kinds of things can be misreported. |
| <ultronpro-source-badge> | source="…";batch="Unnumber",or table="Table" row="_id" | Line Source Tag(ULTRON-PRO )(Unload the insertions in this line);source Yes. user Do not show time; |

### Bridge:Page ultronpro

Return All Promise,

| Interface | Annotations |
|---|---|
| ultronpro.run(action, params) | Make a declared move,params By name.,money To the main unit;ask_ultronproaiscript And through it.,Press uses Let go! |
| ultronpro.query(sql, args) | One read-only SQL,args It's an array.,Fill in order SQL - Yes. ?;It's worth a lot of money.(money Yes, I'm in.);Most 1,000 Okay. |
| ultronpro.schema() | Table structure and action list for this small application |
| ultronpro.onChange(cb) | We'll be back when the data changes. |
| ultronpro.undo(batch) | Undo the batch with the revocation number. |
| ultronpro.ui.toast / share / openFile / pickFile |  file  data/files/ |

## New

`miniapp_save` No, I don't. id:manifest Give it to me.,files Here's every file in the room. content(At least the interface entrance),note files It's not going anywhere. app.json,The list is only valid. manifest ;,

Result ok I'm not doing it.,;Data sources available,Follow the results. feedsOff Tell the user where to open it.(Open small applications → Menu →;And you're gonna have to give it to the notifying class. ULTRON-PRO Notice of right of use),

## Change.

1. First `miniapp_open` - Yeah. id Look at the card.: file  app.json Lee.**Saved or Default Fields**(required: false params feeds and uses Wait.)
2. Use `miniapp_save` - Yeah. id and baseVersion(The version of the card.),Only the part that's changed.:
- List manifestPatch(JSON Patch It's... addreplaceremovemove,Path / Separate,in the key / Write ~1~ Write ~0)**Give value to fields that don't appear in the card add,Don't use it. replace**:Fields were saved.,replace
- Re-listing move(from Old Column Path,path New Column Path),Data follow.;
- File edits:find It's a piece of the original.,expect It's the number of times it appears.,I can't match the whole rejection.;New or significantly changed to content;Delete File to delete: true
- **app.json It can't be put in. files**,The list is only valid. manifestPatch or manifest
- ,Change the area you use in the interface.,

   ```json
   {"id": "ledger-3f9a", "baseVersion": 4,
    "manifestPatch": [{"op": "add", "path": "/tables/entries/columns/budget", "value": {"type": "money"}}],
"files": [{"path": "ui/index.html", "edits": [{"find": "<ultronpro-chart", "replace": "<ultronpro-stat label=\"Budget\" format=\"money\" query=\"SELECT sum(budget) / 100.0 FROM entries\"></ultronpro-stat>\n  <ultronpro-chart", "expect": 1}]}],
"note": "Add budget fields and budget figures"}
   ```
3. **enum Devalues discard data**:Keep it as it is.,`miniapp_save` Back miniapp_needs_confirm and list the data that will be lost, `ask_user` Ask User,What's it gonna cost you?;User consented to the tape confirmDestructive: true Save it again.,You can change the law without losing the data.(Like just not showing on interfaces.) confirmDestructive Not counting.,
4. Returning conflict statement changed elsewhere:Restart open,
5.

## Three complete examples

Each one is for a new one. `miniapp_save` Full Parameters(manifest + files + note),Use `skill_read` - Yeah. file_path ,

- examples/ledger.json: / Delete / ;
- examples/price-watch.json: ref  ULTRON-PRO (ask_ultronpro);
- examples/parcel-codes.json:(And the right code.,ai Rendering address) picked ;

## It's a place where you can make mistakes.

- Amount:Action parameters and declared actions result in the main unit(Like 12.5);Original SQL(Component queryultronpro.query`miniapp_query` It's... sql inputs)
- Every move. title;Write action. table;filtersorderBygroupBy The columns in it are in the watch.(Yes, it is. _id_created_updated_source)
- ask_ultronpro It's... goalai It's... prompt Every one of them. {{Name}} It's all there. params Lee.
- No statement. net Do not request an external address on the current page(fetchCDN);
- forULTRON-PRO Write when you're going to do it.,Don't just repeat it. description
