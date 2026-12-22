# Using ULTRON-PRO from your computer

CREDIT Chinese

The AI tool on the computer (or you're in the terminal) can give one thing to ULTRON-PRO on the phone, check progress, answer questions, and get the results back. The computer says, "What to do, what to do on the phone, what to do with ULTRON-PRO. This page helps you select the entrance, the serial method, and then points to the specific steps.

AI Agent please look directly at [Agent fast path](agent-quickstart.md).

Presumpture for the end of a mobile phone: APK ([Releases](https://github.com/mod-drift/Ultron-Pro/releases/latest)), open a ULTRON-PRO once, and model it. Anjo 10 is allowed to talk to ULTRON-PRO, access the Internet, process the file, and it is required to operate a mobile phone App and complete the mobile phone operation settings (Andre 12+) by KK1KL.

## Step 1: Select the portal (CLI + Skill or MCP)

**Usually choosing one is enough**; when you want to access different clients at the same time, you can also use them together. The two entrances are different: through MCP, the AI ​​on the computer talks to ULTRON-PRO like you, and it is the same conversation and the same ability as when you use ULTRON-PRO on your mobile phone; CLI directly opens tasks and checks status, which is suitable for scripts.

| Your situation | Choose | Look |
| --- | --- | --- |
| A client supporting MCP (Claude2KT, claude.ai, ChatGPT, etc.) | **MCP**: ULTRON-PRO when MCP server | [Computer Connection (MCP)](mcp.md) |
| It's on the computer. Agent I can't add it. MCPBut it's got orders, support. Skill | **Skill**: Take your own CLI Scripts, no need to load them. CLI | [Install Skill](computer-install.md#skillInstall) |
| I want to send a mission in a terminal or a script. | **CLI**：`ultronpro` Command | [Install CLI](computer-install.md#cliInstall)，[Connect to Task Command](cli.md) |

When you can't: MCP, you can use MCP, or Skill.

## Step 2: Select the connection method (USB or Wi-Fi/VPN)

Both access points are available. The most convenient thing is to set up a mobile phone that allows AI to use ULTRON-PRO to replace a new AI "Speak a Word to Make it Connect" to copy the link description to the computer, to make it chooses and connect itself; to do the following steps when you do it.

| | USB (Recommended) | Wi-Fi / Private VPN |
| --- | --- | --- |
| When will it be used? | The phone is connected to the computer with data lines | I don't want to plug in, or people aren't near my phone |
| How? | A computer order, no phone; CLI, `connect`, will open it for you | On the cell phone Setup › to get AI to open "Wi-Fi Connection" in other connective ways, by default, off |
| It's on the computer | adb (Android platform-tools) mobile phone displayed in `adb devices` as `device` | Same phone as a Wi-Fi or the same private VPN network |
| Where's the wiretapping? | Only on the cell phone. Wi-Fi | Only local area network, private VPN network addresses, public network and mobile data not accepted |

Both codes have their own switches and tokens, which can be opened. Computers or web-based versions of AI can be opened. When they are not on the same network, AI opens remote connection (Tailscale or self-built gateway) to a card on the top of the ULTRON-PRO page. The connection is a clearly stated HTTP, which is used only in a network that you trust; the token is not sent to anyone else. Payments, operations that require your consent can only be handled on a mobile phone, and computer assignments are not intended for you.

## Step 3: Follow the instructions

- **CLI or Skill**: Press first[Installation, upgrade and unloading](computer-install.md)Let's get this thing together.[Connect to Task Command](cli.md)。
- **MCP**: Press [Computer Connection (MCP)] (mcp.md), there are step-by-step instructions for both USB and Wi-Fi/VPN connection methods.
- **: The KK0KL scan is created or associated with a robot, and tasks are assigned and results collected in the Flying Book private chat; the connection process on the computer is always on line.
- ** has AI assistant on the computer to install your **: When the phone is connected to the computer, the KK0KL note is given to it: it first loads the ULTRON-PRO on the phone; if you want access to the computer, it will be matched by the entry you choose.

## Computer taskbench (`ultronpro ui`)

If you do not want to knock on the command, run `ultronpro ui` on your cell phone, the computer browser opens a task desk: send a task, see the steps, answer queries, add requests, cancel tasks, and other incoming tasks are listed. Pages are defaulted to stop reading and cut back for updates; steps to take over are handled on the phone. The interface displays Chinese or English in the browser language.

The last 50 remote task is grouped on the left side. The request and response are shown in the center in turn. After the round is finished, the same dialogue will continue at the bottom. The "view" process, the mobile phone status and the progress observed on this page will be carried out above the round. The "closure" process will be closed. The bottom input box will be kept in the current draft. A new "discussion" will be required.

The left side also lists conversations that are stored on the mobile phone, including those directly initiated on the phone. Read more with "load more" and "load earlier rounds." Mobile missions can be viewed here, continue to ask questions on the phone or on the phone. Without going off, computers can read only all conversations, running records and recorded Trace texts, and all connections are the same.

Starts a round of "viewing" processes, readable mobile phone-saved run events and details of Trace. Trace lists the model requests, tool calls, time-consuming, input and caches, and first-hand changes by step; points "see requests and responses" read out the desensitive text by page. The contents of the record update the current page and toggle the draft of the input. Detailed recording needs to be opened in the developers ' options for debugging or performance testing. The page indicates the current availability when the record is not recorded, the record is cleaned or only part of the record.

If you want to work in another window, click a cell phone connection at the bottom left corner, open a "computer alarm" and allow notification in the browser. The desk only warns if you find that you need an answer, need a mobile phone to take over, finish or fail. Click notice returns to the session of the corresponding dialogue. The task status and normal step update shown on the first start is quiet.

Default closes the alarm. After opening, only one task table tab is left in the same browser, so that notification can be received by cutting to the back and several pages are only sent once. The computer system needs to allow browser notifications to be displayed. When the computer is dormant, the browser is hanging up a page or the mobile phone is disconnected, it is necessary to read the latest status after the connection is restored. When all task table tabs are closed or the browser is withdrawn, the alarm is suspended and the notification during the closure is not added when it is reopened.

The handheld to support the job recovery remembers the number submitted each time. If no reply is received at the time of the breakup, the current task desk will be checked by number if reconnecting. When the original task does not appear in the recent list, you can click "Find the original task". When the original task is not found, you can click " Try again with the same number". After the same tab is refreshed, the original request for checking will be maintained until it is recovered, retried successfully or manually abandoned.

- When using multiple ADB devices, select one on the page, or specify it with `ultronpro ui --device SERIAL` when starting; Wi-Fi/private VPN connections still use `--url` and `--token-file`.
- Just pretended. Skill Time `python3 <Directory of skills>/ultronpro/scripts/ultronpro_cli.py ui`（Windows Use `py -3`）。
- New tasks or queries can be accompanied by "add to the file " , or by posting pictures from the clipboard directly to the input box. Up to 9 files, which do not exceed 200 MiB; they can be removed before sending them, or they can be sent without text. Hand-held opportunities can be given to import the dialogue area and rename files automatically numbered.
- When the task exports the result file on the mobile phone, a download button with the file name and size will be displayed in that round. Click it to save a copy. As a result, the file is missing or has been modified, and an error will be reported. Attachments and downloads require that both the mobile phone and the task platform support it.
- If the browser does not open automatically, add `--no-open` to copy the link typed from the terminal to the local browser.
- The task desk only listens to random ports of the current `127.0.0.1`, which generate new links each time they are activated; the key in the link is access and is not sent to anyone else. The terminal closes the task desk by Ctrl+C and has been given a mobile phone to run.

## Export running records

When the task is stuck, the result is wrong, or another tool is left with a computer to de-sensitize the round of the phone with the same set of connections. It is the same event as the "see process" on the phone, and it is de-sensitized again; the default is not to have a screenshot file.

```bash
ultronpro task export TASK_OR_RUN_ID --json
```

JSON returns the `exportFormat` as 1, and indicates that `task_id`, `conversation_id`, run_id (and `task status` are the same dialog number). `partial` indicates that this round is still going on for true, and that the numbering is an event to date. The command fails and gives a clear error when it does not exist. Just one event, one row: `ultronpro task export ID --events`.

The "view process" in the task force is still the progress observed on this page, not the full flow of events. Download the same JSON on the task force, with OTLP Trace or a screenshot, and leave it for follow-up.
