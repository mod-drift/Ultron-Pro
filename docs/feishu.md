# Connect to Feishu robot

CREDIT Chinese

The connection is running on a computer, planning and execution is still done by ULTRON-PRO on a mobile phone, without the public network Webhook service.

## Installation

Yes. Python 3.10+、pipxAnd turn on the robotics.**Flying Books Enterprise Self-Building Applications**and task API v1 It's... ULTRON-PRO Cellular End (Phone)APK v0.1.23 This edition supports flying books, not international editions. Lark. Computers and mobile phones are required to be accessed through the local area network or Tailscale When a credible private person VPN Exchange visits.

Execute in source directory:

```bash
pipx install ./companions/ultronpro-feishu
ultronpro-feishu setup
```

Cell Phone Opens Settings › Jean. AI Use ULTRON-PRO › Other Connections, open the Passes Wi-Fi Connect;return Jean. AI Use ULTRON-PRO Page, "Take a new one." AIThe "Putting Address and Earmark" copy of the "value of the header requested" in the "Plete Address and token" section of the "Pressing Name" page.`Bearer ` The last one is the token. AIThe address is a private address. `http://100.64.1.2:8765`, the port is shown on the mobile phone.USB Special tokens, models API KeyTailscale Auth Key It's not a substitute for it. This is a direct online, irresponsible version. USB/ADB Start.

## Select adding method

`setup` provides three portals:

1. ** scans create new **: The machine page and terminal displays the official UFO 2-dimensional code, which is used to scan the book, checking new applications and permissions and confirming them. The return application is stored on the machine and is not printed at the terminal.
2. ** links already apply **: Enter an existing App ID or leave blank and select application on the flight authorization page. Check for change before authorizing only the application that you are entitled to manage.
3. ** manually fills in **: Entering already existing App ID and AppK5KT, key input does not return; the following privileges and event settings are completed in the developers' backstage.

You can also use `ultronpro-feishu setup --mode create`, `--mode existing` or `--mode manual` directly. Plus `--no-browser` does not automatically open the browser, but still displays the 2D code and the link. Authorises to refuse, expire, and return information to not overwhelm the configuration when it is not complete. The 2D link is a temporary authorized material, not shared.

The scan is based on the official `register_app` and the smallest template (`preset: false`), and only two applications are declared, as follows:

| Type | Identification |
| --- | --- |
| Read the user's message to the robot | `im:message.p2p_msg:readonly` |
| Send Message as Apply | `im:message:send_as_bot` |
| Messages received v2.0 | `im.message.receive_v1` |

The scan confirmation page displays and is allowed. Depending on the tenant policy and application status, the robot, the long connection event mode, the release version or the administrator approval may still be needed; the scan does not circumvent these requirements. When manually accessing, the robot, application permission, subscription event, choose "use long connection to receive event" and issue changes and add to the application range.

The same application does not run another event consumer at the same time: the flymaster links to a cluster, is distributed by clusters, does not broadcast, and multiple clients are separated.

Official reference: [Register SDK](https://github.com/larksuite/oapi-sdk-python) [Long Connection](https://open.feishu.cn/document/ukTMukTMukTM/uYDNxYjL2QTM24iN0EjN/event-subscription-configure-).

## Check, bind and run

```bash
ultronpro-feishu doctor
ultronpro-feishu run
```

`doctor` checks the mobile phone version and capabilities, flight book application authentication and local bindings separately. It does not send assignments, sends messages, does not prove that the event has been subscribed to or the actual task received, and the report indicates unverified parts.

The first run will show `/pair <One-time binding of the code>`In ten minutes.**Talk about the robot.**Send this command. Only users with their own code are allowed to control their mobile phones; they do not automatically take the first person to send a message or the person to whom the application is issued as owner. Unscheduled restarting the connection will change the code and the already bound user will not need to match again.

Send a simple read-only task to check the cell phone and return results. Keep the computer online, run the process; do not receive messages normally during hibernation and off. Ctrl+C stop connecting and do not cancel tasks already assigned to the mobile phone.

## Feishu command

| Message | Behaviour |
| --- | --- |
| Send Text Directly | Create a task; the current query can also be answered directly when it is displayed in a flying book. Existing tasks do not duplicate a new task. |
| `/status` | Query progress, problems or results. |
| `/answer Contents` | Answer the current queries that are shown in the flybook. If you have not seen the questions, use them first. `/status` Look. |
| `/steer Contents` | Additional requests for running tasks, requiring mobile phone support `task_steer`。 |
| `/cancel` | Request stopped; receipt of the letter is not considered cancelled, depending on the final state of the mobile phone. |
| `/new` | Following the end of the current mandate, a separate dialogue will be held in the next paragraph. |
| `/reset checked` | Check your cell phone first, then clear the unsure local trail; no cell phone assignments are cancelled. |
| `/help` | View commands. |

Ask, pause, need a mobile phone to take over and the final result will be automatically notified, and the normal steps will be viewed via `/status`. When referring to the message, the reference must be made before asking. Payment confirmation, login, authentication code and take-over are still processed on the mobile phone, and the connector does not provide a remote approval access. Only the phone explicitly returns to `verified: true` is called verification pass.

Only the text of private conversations with the bound user. The group message, attachments, other robotic messages, and more than five minutes of messages are not executed, and the same message that has been on the team but not yet processed will expire.

## Configure and upgrade

macOS/Linux Configure Defaults in `$XDG_CONFIG_HOME/ultronpro-feishu/config.json` or `~/.config/ultronpro-feishu/config.json`，Windows Put it on. `%LOCALAPPDATA%\ultronpro-feishu\config.json`. The path will be overwritten `--config Path` Before the sub-order. The proof is that it says:POSIX File Permissions 600, List of Contents 700；Windows Privately dependent on user directory NTFS permissions. Do not submit or share configuration directories. Tasks and results are passed through flying books.

SQLite saves account binding, messages go heavy, task / conversations may contain task text. Re-belt is required after application or mobile address, and the individual rotation token does not affect binding. Re-opening the connection before `setup` or `unpair` is done, and locking prevents the extra opening with configuration.

The connection installation update does not overwrite the user configuration, nor does it require modification or recompilation of ULTRON-PRO. The source code update runs `pipx install --force ./companions/ultronpro-feishu`, then does `doctor` and a read-only job acceptance. Checking for open API versions of 1 and capabilities before writing: Allows new response fields to stop matching operations when an unknown API version, task state or missing capability is not known. Future incompatible protocol changes require updating adapters without a silent retreat.

Message ID Long-term heavy. When the phone's written response is lost,**Do not automatically re-deal**;crashing while processing prevents new writing until the owner checks the cell phone and sends it `/reset checked`. New writing is blocked only if the writing results on the phone are not known: the letter of flight or notification failed only if the letter of flight failed to arrive, not for the unsure, the task is on the same path and the message, answer and command are still processed. The task interface for the cell phone is already supported. `"request_id"` Recovering the lost letter of return, and the completed task will be retained. 30 The day, the cell phone was rebooted and could still be traced; however, this version of the connection was not available at the time of submission `"request_id"`, so you do not commit to the entire chain just once. The old mission is not detected (e.g., outside the reservation period, deleted conversations or older cell phone versions) only to hint and not to recreate the task. UUID Reduced number of duplicate responses.

## Troubleshooting

| phenomena | Inspection |
| --- | --- |
| Cell phone returns `http_401` | Re-copy the network access token, stop the process, re-start setup, and restart. |
| The phone's not connected | Tailscale/ LAN connection,  net address, network access switch and real port. |
| Application pass without reply | The authentication does not equal the event to the event. |
| The locking codes are not responding | The first time I was in the country, I was in the middle of a conversation about the right robot, the new code of the current process, the 10-minute validity of the process. |
| SDK does not support the scan | Upgrade the /SDK, or choose a manual configuration. |
| The old mission can't be traced | Check your cell phone, `/reset checked`, do not automatically re-issue. |

Untie this machine: Stop the process and run `ultronpro-feishu unpair`. The manual configuration of the fixed `allowed_open_ids` is unaffected; this does not undo the flybook application itself or cancel the cell phone task.
