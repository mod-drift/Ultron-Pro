# PC CLI and Agent Skill

CREDIT Chinese

> From the computer, use ULTRON-PRO, look first at [Use ULTRON-PRO from computer](computer.md): How to choose between CLI+Skill and MCP, and how to link it.

CLI Call the normal on the phone. HTTP Tasks API,Direct task, check the status.;This interface is currently frozen(No new functionality)。MCP Not this way.:The long run. MCP It's like a user. ULTRON-PRO Talk.,Give it to the front desk.,See[Computer Connection(MCP)](mcp.md)。CLI No need. MCP SDK, handshake, tool discovery or MCP Client configuration.Skill Tell the computer. Agent How? CLIand handling queries and reporting on the real results;It's on the phone. ULTRON-PRO The responsibility for planning and implementation remains with the Government.

```mermaid
flowchart LR
    Skill["Computer Agent + Skill"] --> CLI["ULTRON-PRO CLI"]
    Shell["User / Shell Script"] --> CLI
    subgraph 1KT["Android phone same listening and monitoring "]
        API["RemoteTaskApi · /api/v1"]
        Shared["RemoteTaskService . Common Job Example "]
        Hub["RemoteTaskHub ..Same Job Index "]
        Engine["TaskService / TaskRun / AgentLoop"]
        API --> Shared
        Shared --> Hub --> Engine
    end
    CLI 5KT->|"HTTP, which can be forwarded via ADB to "| API
```

## Installation and maintenance

Installation, upgrade, retreat and unloading [CLI / Skill Installation Guide](computer-install.md)。CLI and MCP Usually, two or one. Cell phones need to be used. task API v1,Official APK From v0.1.23 Start offering.

Just pretend. Skill Time,Down there. `ultronpro` Representative `python3 <Directory of skills>/ultronpro/scripts/ultronpro_cli.py`（Windows Use `py -3`）。

## Connect to mobile phone

The ADB mode requires Android platform-tools. The data line or wireless ADB that is already paired and connected can be; wireless ADB requires this computer to match, connect to and be displayed as `device` in `adb devices`. ULTRON-PRO does not match the computer with the direct LAN access below.

```bash
ultronpro devices --json
ultronpro connect --device SERIAL --json
ultronpro doctor --device SERIAL --json
```

Only one online device can be omitted; it also supports the existing ANDROID_SERIAL environment variable. Multi-equipment does not guess targets, and connections fail to switch to another cell phone. `connect` calls ULTRON-PRO to write to the official startup script on the phone, open the computer connection and start the assistant that you want; this action is not submitted to the business task. The rest of the commands only read the current connection.

Every call to reread the current token, port and opening number, apply for your `adb forward tcp:0` temporary port and delete the forward after completion. The token is only stored in process memory and the original output of the start script is not forwarded to the terminal. CLI exits without closing the mobile phone service or stopping the job in progress.

When the same mobile phone is debugged, you can connect to `ultronpro connect --package com.wangzan101.ultronpro.dev`. It is a connection option, accepted by each sub-command that goes to ADB, and the subsequent command continues to specify the same package name. Connect to `com.wangzan101.ultronpro` when `--package` is omitted. If both versions are connected to a computer, set a different listening port for them. `--package` is used for ADB connection, and cannot be used with `--url`.

CLI processes port forwarding without the need to manually forward a fixed port following the MCP step. The same phone is inserted and re-emerged in ADB; the phone is restarted or the computer connection switch is closed before the `connect` is run.

There are other programs on the computer that are used to create default ADB server ports (usually 5037) and to assign a separate server port to ULTRON-PRO when it conflicts with the ADB:

```bash
ultronpro --adb-server-port 5038 devices --json
ultronpro --adb-server-port 5038 connect --device SERIAL --json
```

It's and `--device` Same as connection options,Every sub-order is accepted. This is on the computer. ADB Port of server,On the phone. ULTRON-PRO The listening port is irrelevant.,I can't. `--url` Use same. Do not specify a custom adb Your choice.(Including `ANDROID_ADB_SERVER_PORT` Environmental variables). After changing the server port,Wireless ADB The device is to be reset on this server. `adb -P 5038 connect`. Some cell phones are unplugged USB It's restarted. `adbd`,By USB The cell phone assistant who started the operation will quit.;Yes. ULTRON-PRO After the wireless calibration match in the inside,The phone ends up pulling its own assistant.

You can also use the LAN / private network connection that is visible in your mobile phone settings:

```bash
ultronpro --url http://PHONE:8765 --token-file /path/to/private-token-file doctor --json
```

The token file contains only access tokens, which are saved by the user by private files. URL uses the server root address or `/api/v1`, not filling in `/mcp`; URL is not allowed to embed. CLI does not follow HTTP redirecting, use no environment HTTP proxy. Servers follow private network limits; the local area network HTTP links are not encrypted themselves and can use ADB or a trusted private group network.

## Read-only screen via ADB

```bash
ultronpro screen --device SERIAL --json
# Debug version installed side by side
ultronpro screen --device SERIAL --package com.wangzan101.ultronpro.dev --json
```

`screen` Authorized ADB Here. shell Organisation ULTRON-PRO APK Read screen entrance in,Read Shows(Including ULTRON-PRO Virtual screen)Up-to-date accessible windows and control trees,Each window belt `display_id`It's open with Andre. `UiAutomation` Capacity Connection,And then... `FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES`,During Screen Read ULTRON-PRO Access to services is on track;The system brought it. `adb shell uiautomator dump` It's a way to suppress other barrier-free services.,Will let ULTRON-PRO Disconnect for now,So don't replace it. The system can't report any error when it's connected.,The way that you don't return is suppressed.

Read-only:No clicks, no input, no settings,Nor does it require task service on your mobile phone.(And its subcontrols)Do not output text and description,Only `password: true`;Maximum single 2500 Controls,60 Layer,Maximum text per paragraph 1000 Character,Whole Output Approximation 100 10,000 characters;Read first the window that gets the focus. Overtime `truncated` Really?,`truncated_by` - Which one?(`nodes``depth``text``output`),We'll see about the results. `node_count` and `truncated`. Another interface automating session returns when occupied `screen_unavailable`(`reason` Yes `connect_failed`),On the phone. 15 Read back in seconds `timeout`. The entry should be included ULTRON-PRO Version;Old version returned `reason` `outdated_app` and hint to update,ADB Error `adb_failed`,Output is not the result of a read screen `unreadable`,The original output on the phone is not taken as a result. Only LAN is used.(`--url`)There was no such order.

## Troubleshoot App notifications not being received

```bash
ultronpro notification-doctor --device SERIAL --package com.example.app --json
```

Some App When the notice is not received, use it. ADB Read this. App The notification is related to a configuration that does not require tasking services on a mobile phone.`--dependency Package Name` The government has also been able to provide information on the content of the project.`--listener Package Name/Class Name` Checking the authorization and binding of a certain notification of listening services.`--user ID` View other Android users or alters (default) 0. It doesn't open App, do not change the settings or return the content of the notification. The report does not reveal a problem, but does not indicate that the notification will be delivered.`--url`This order was not given.

## Task command

```bash
ultronpro --device SERIAL task run --goal-file task.txt --json
ultronpro --device SERIAL task status TASK_ID --json
ultronpro --device SERIAL task wait TASK_ID --timeout 45 --json
ultronpro --device SERIAL task answer TASK_ID --text-file answer.txt --json
ultronpro --device SERIAL task steer TASK_ID --text "I'll just add, just sort out today's news." --json
ultronpro --device SERIAL task cancel TASK_ID --json
ultronpro --device SERIAL task list --limit 10 --json
ultronpro --device SERIAL task export TASK_OR_RUN_ID --json
```

Simple text can also be used for `--goal` /K2KT; file parameter is a `-` reading standard input. `run --conversation CONVERSATION_ID` creates the next task in the same remote dialogue, and `answer` answers only the current query. Keep the mcp- prefix to the existing dialogue to fit the already sent ID; this historical prefix does not represent CLI walk MCP protocol.

`run` returns the task ID. The end of the task. `wait` waits for 50 seconds at a time, changes status or returns at the end of the task; if it is already waiting for answers or the mobile phone to take over, return immediately. The budget is still running out and does not fail, cancel, or resubmit. Cancelling the returned `accepted` only indicates that the request has been given to the task service; inquiries must be made to cancelled to report that it has been cancelled.

`steer` In `running` Additional requirements for remote missions,Keep Same Job ID Context;And support. `--text-file`(Documentation or `-` Standard Inputs)Up top. 4000 character. Return `accepted: true` and `message_id` Only means that inbox is accepted;Use `status` Query `steers` I'm sure he's the one who got the message. `state`: `received` For receipt,`joined` To add context to current task,`not_applied` Not used before termination or cancellation.`joined` Not to say that the request has been successfully implemented. The action being implemented will be completed first.,The additional request would not reverse what had been done.

Line up, pause, question, take over and refuse to add to a final task (409); use `answer` for follow-up, taking over / approvals and processing on a mobile phone. The competition for the end of the task does not convert a request for additional tasks into a new task. Do not repeat a request when a loss is reported; search for the same task, and do not receive a message number and the factual report is uncertain. This entry requires a APK capability; the old APK will alert to upgrade and not back to a new task.

`export` Pull the de-sensitive records of this wheel that has landed by task or running record number(Same as the "viewing process" on the phone. `run.json` + `events.jsonl`,Go through it again.). Default one JSON Object,`exportFormat` Yes 1,It says in the head: `task_id``conversation_id`run_id;`events` is the event array.`partial` Yes true It's still going on.,This is about events to date.`--events` Change to first line with first and then with one event. Default does not contain a screenshot file,`media` Event number and step number only. Unknown number will fail and explain why;The self-started run on the phone couldn't be pulled. Old APK No, I'm not. run_export The ability is indicative of an upgrade.

Export to standard output only, no `--output` argument, to save a file, redirect, for example `ultronpro task export RUN_ID --events > run.jsonl`Plus. `--events` Output as it is NDJSON`--json` It's not working. Line break is fixed. LFWindows The same goes for the top.CLI Read maximum 32 MiBOver the Times `export_too_large`. Cell phone statement `run_export_chunks` The blog is also available.CLI Pull by block (maximum per block) 512 KiBAnd then it's coming together, so the local area network,USB The three connections with the relay can be exported beyond. 1 MiB Records of the mission, when the mission is running, when the record changes during the extraction, it's drawn from the top, and it's changed three times in a row. `export_changed`- We'll follow when the mission is over.

`task list` Use `--limit` Controls, range 1–50Default 10. There are earlier tasks with results `next_before`Pass it to me. `--before` Take the next page. This machine dialogues and runs the records tabs (in the form of a page)`offset` / `limit`Only below HTTP The first is the first time that the government has been able to provide access to the Internet.CLI No corresponding orders.

`--json` Make success and error individual JSON Object Writing stdout;Default output indentation JSON,Error writing stderr. Connect options and `--json` You can write before and after the order. Available `--request-timeout` Adjustment HTTP Timeout (Perhaps)1–120 seconds, default 15;The budget for reading pending requests is at least for the mission waiting time plus 5 sec.`--adb` Assign ADB Program (Default) `adb``--version` Show CLI Version.ULTRON-PRO Your own. `--package`(Designation) ULTRON-PRO Application IDNot for use `devices` and `notification-doctor``notification-doctor` It's... `--package` I mean, we're gonna do a sweep. App

| Exit Code | Meaning |
| --- | --- |
| 0 | Call successful; the task may still be running, waiting for users or not yet cancelled. |
| 1 | API Unequivocal rejection,, or Query to Task failed / cancelled。 |
| 2 | Enter, configure, connect or protocol is incompatible. |
| 4 | The writing results are not clear; they may have been accepted by mobile phones and no automatic retesting has been done. |
| 130 | Local reading of / was interrupted and no call was made to cancel the cell phone assignment. |

The hand-to-hand opportunity to support `task_recovery` saves the in-receipt record before execution. A new version of CLI generates lowercase UUID before sending it to a task number. The automated program can also save its own UUID, which is submitted via `task run --request-id UUID --goal ...`. When the return sign is lost, the exit code 4 contains a `task_id` error. Reconnecting to the same cell phone and running `ultronpro task status UUID` is available. If 404 is returned, use the original number, the original target, and the original dialogue parameter when trying again, if necessary. The same request returns the original task, and returns with a number. CLI10KT does not redo it automatically.

After the mobile phone process is restarted, the original response, verification status, cause of failure or cancellation can be read with the original number. The uncompleted task returns to `failed` and `failure_kind=interrupted`. De-dialogue removes the corresponding remote task, the old number returns to 410 or does not start the task again. The completed task record retains the 30 day, and most recently 1000, and then the same number is processed as new. The number in the memory cannot be returned before the upgrade. On the old mobile phone version, the normal submission is still available and the task needs to be checked after dropping back.

`doctor` only checks the state of connection to /API and available devices, which is clearly `model_configuration`. It does not call models or submit tasks, nor does it prove that real mobile phone operations have been received. The result is that `verified` is missing and the verification is unknown. The access boundary for payment confirmation, cell phone take-over and cell phone local tasks is shared with MCP.

## Task attachments and downloads

The task API states that `task_files`, CLI can upload local files along with the task and download the actual output of the round by task number. The maximum number of 9 files per batch, total 200 MiB. The file is transmitted by block and is imported fully into the dialogue area before sending the task. The answer is answered by asking and running to add text to the list.

```bash
ultronpro task run --goal "Check the list and export the results" --attach List.csv --attach Picture.png --json
ultronpro task status TASK_ID --json
ultronpro task download TASK_ID FILE_ID --output Check results.csv
```

`status` Returned `files` including numbering, name, byte and export of output files SHA-256CLI Creates the specified file after the target directory is verified and stored. A file with the same name will be kept.macOS and Linux Volumes not supported by hard links (e.g., exFAT) Copy with a unique creation. If this steppad is interrupted, the output file must be checked. The remote task index maintained by the mobile phone can be downloaded. The exported file can still be viewed from the mobile phone download directory after the job number is retained. When the attachment is submitted with a lost request, the original request number is followed. The task desk retry will follow the original upload number and order. CLI The command will be given a new upload number. If the original request is accepted, the hand will return. 409, the result can be retrieved by the original request number.

## Bright screen unlocking, calling and small applications

These commands go away from mobile phone tools (`PhoneTools`) on the HTTP interface. Cell phones are only available when they find a match (`device_control`, `calls`, `miniapps`, `miniapp_import`) in response; items that are not supported by a mobile phone will not appear, and CLI will report which capability is missing. The flash screen unlocking lock also requires the mobile phone to set the Zilong cell operation "Lightscreen Unlock" on (defaultly on) and return to `disabled` when it is off.

```bash
ultronpro device state --json                       # Read-only device state
ultronpro device wake --json                        # Light screen
ultronpro device unlock --json                      # Use the unlocking documents on the phone.
ultronpro call state --json
ultronpro call dial 10086 --sim-id 1 --task-file call-task.json --json
ultronpro call answer CALL_ID --json
ultronpro call hangup CALL_ID --json
ultronpro call takeover --json
ultronpro miniapp list --json
ultronpro miniapp authoring --json
ultronpro miniapp open APP_ID [--file PATH] --json
ultronpro miniapp query APP_ID --action ACTION [--params '{"k":"v"}'] --json
ultronpro miniapp query APP_ID --sql "SELECT ..." --json
ultronpro miniapp run APP_ID ACTION [--params '{"k":"v"}'] --json
ultronpro miniapp save request.json --json          # Textual ultronpro_miniapp_save Parameters for the
ultronpro miniapp import app.ultronproapp --json
```

The cell phone tool exits with the 1 when it returns to `"ok": false`, and the result is a `message` explanation.

## Browser Task Desk

```bash
ultronpro ui # Opens the task table in the machine browser
ultronpro ui --device SERIAL --no-open
```

`ultronpro ui` uses a page at a random port of `127.0.0.1` that is only available to this machine, assigns tasks, sees progress, answers queries, requests and cancellations to the same task set, and the interface displays Chinese or English in the browser language. At the end of the link, `#` is followed by the session key that is launched, which the browser does not send elsewhere; the service also checks Host and Origin, which are fixed in several operations. It is an interface for people and does not support KK5KT.

## HTTP Contract

The following paths are all under `/api/v1`, using the same Bearer authentication; the POST body is a application/json object. API returned failed by structifying the code/message and HTTP state, not returning the MCP envelope. Unknown fields are rejected.

| Method and Path | Enter / back |
| --- | --- |
| GET Root Path | API version, server version, capacity and input cap. |
| GET /device | Read-only device state; returns 503 when no device interface is provided. |
| POST /device/wake、/device/unlock | empty objects;light screen / unlocked with a file saved on a mobile phone. |
| GET /calls | Current call status. |
| POST /calls/dial | `number`, optional `sim_id`, `task` (calling mission statement). |
| POST /calls/answer、/calls/hangup | `call_id`。 |
| POST /calls/takeover | Empty object; host takes over the current call. |
| GET /miniapps、/miniapps/authoring | A small application list of / for the description. |
| POST /miniapps/open、/query、/run、/save、/import | View, query, act, save and import for small applications. |
| POST /uploads | `name` and bytes `size`, returns one-time `upload_id`. |
| POST /uploads/ID | `data` for `offset` and Base64 in order, with the highest 128 KiB per block of raw data, confirming `next_offset`. |
| POST /uploads/ID/discard | empty object, drop the attachment. The unused number is empty for no time. The 30 expires after a minute. |
| POST /tasks | `goal`, optional `conversation`, "KK2KT" and upload number list `attachments`. When requesting number, the same task number is returned. |
| GET /tasks/ID/files/FILE_ID?offset=N | Returns a piece of data from this byte shift of the output file from this round to `data`, the total byte of the file, the `size` and the next piece of `next_offset` (read to be null). |
| GET /tasks?limit=10 | Recent remote tasks; limit range 1-50. Returning to `next_before` as next page of `before` parameters on an earlier task. |
| GET /tasks/ID | Current status of task. |
| GET /tasks/ID/export | This round of de-sensitization logs, one JSON Object. Plus. `?events=jsonl` And Accept Inner belt. `application/x-ndjson` for NDJSON. Accept only `events` and `offset`- Take it. `offset=N` , and then the column is replaced by the section: returns the byte most offset 512 KiB It's... Base64 `data`Number of bytes, total `size``next_offset`♪ Read it out as nullAnd the whole thing. `sha256`Press `next_offset` Finish the clutter;`sha256` Inconsistent means the record has changed. 0 Replay. Recover response content `run_export_chunks` . |
| POST /tasks/ID/wait | timeout_s range 1-50, default 30; return status with changed. |
| POST /tasks/ID/answer | text; returns task_id with accepted. |
| POST /tasks/ID/steer | text; 202 returns task_id, message_id and accepted. Only running jobs are accepted. |
| POST /tasks/ID/cancel | empty object;K0KT, final task 200, return accepted, when accepted. |

The operation verification failed as 400, the task does not exist as 404, the current status cannot be answered as 409, and the task service refused to start with 503. Authentication, source and flow-limiting policy were shared with `/mcp`. The task control interface only recognizes the tasks that the computer has handed over. The status of the operation records returns to `"run_id"`, the task ID is maintained with the running of ID.

The mobile phone that supports the historical query reports in its discovery response to the `history` capability and to the `"history_enabled"` field (the new version is always `true`, leaving it to the old version of the computer). The computers on the connection can read the logs of the machine and run them without opening them. The old version returns to `403 history_disabled` when it has a "Look at the history"; missing conversations, running or requesting back to 404.

| Path | Back |
| --- | --- |
| /history/conversations | `conversations` lists the ID, the title and the update time, and `next_offset` points to the next page. |
| /history/conversations/C | `turns` contains requests, answers, `"run_id"` and `turn_index`, listed in the dialogue order on the page. `offset` counts from the latest round forward, `total` is the current total. |
| /history/conversations/C/runs/R | The running `events` and TraceK2KT belonging to this dialogue reports whether the archive exists and is still recorded. |
| /history/conversations/C/runs/R/bodies/S | Specifies the dissensitization request and reply body for Trace KK1KT, which is a page and `next_offset` as a subsequent character position. |

The saved wheel returns to `verified` only when it is actually verified that it is obsolete. The field is omitted when the old record lacks authentication information. The computer-issued wheel can be carried with `"source_task_id"`, even if it is cancelled in line and no running number is available.

Only `offset`, `limit` are accepted. The 20 item is defaulted on each page, up to 50; the text is default and up to 3,000 characters on each page. `next_offset` indicates that the last of the last pages is represented by null. Long dialogue text and display excerpts of running events are taken with `text_truncated` or `truncated`, respectively. History reads without adding a mobile phone task to the remote control index, and cannot answer, add or cancel a mobile phone task with its number.

## Development verification

```bash
./gradlew :core:test :core:cliTest :app:testDebugUnitTest :app:assembleDebug
# Python can be run alone; the specified interpreter is available -PultronproPython=/path/to/python3
python3 -m unittest discover -s companions/ultronpro/tests -v
```

Pure JVM Test coverage of shared services,API/MCP The government has also been able to provide information on the situation of the refugees, including the following:`cliTest`(Yes. Python 3.10+,No, I'm not. `check` Lee.,Run visible when needed)Run Real CLI Yeah. Kotlin HTTP Contract testing of services(Check CLI Only request `/api/v1`),And fake. ADB, drops, token changes, port clean-up and independence Skill Directory tests. None of this requires real machines or models. Key. The real machine is broken, the cell phone is restarted and the real thing is... Agent Implementation requires separate acceptance and inspection,These quarantine tests cannot be used instead.
