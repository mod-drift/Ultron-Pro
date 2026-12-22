# Agent fast path

CREDIT Chinese

For the computer, AI Agent: install ULTRON-PRO and connect mobile phones in a fixed step below, without weighing the options. For a full description, see [Install](computer-install.md) and [CLI](cli.md).

## 1. Parse the latest version tag

```sh
curl -s https://api.github.com/repos/wangzan101/ULTRON-PRO/releases/latest   # Remove tag_name
```

```powershell
(Invoke-RestMethod https://api.github.com/repos/wangzan101/ULTRON-PRO/releases/latest).tag_name
```

The following is `<tag>`, which is the value (e.g. `v0.1.31`), and `<ver>` is the version number (e.g. `v`) that is removed.

## 2. Choose Skill, CLI or MCP

- You are. MCP Client (addable) MCP Server:**Default MCP**Skip the no. 1、3、4 Step, press the bottom."5. Use MCP Connect." MCP You're like a user. ULTRON-PRO Talk to the user on the phone. ULTRON-PRO It's the same dialogue, the same capacity.
- MCP cannot be added, but Skill is supported: Install Skill, which comes with CLI script.
- Neither of these can be executed but can execute the order: the CLI:`pipx install 'git+https://github.com/mod-drift/Ultron-Pro.git@<tag>#subdirectory=companions/ultronpro'`.

## 3. Install Skill

`<Directory of skills>` It's your use. Agent The skills catalogue, by which Agent (a) Identification of the document of the individual;Skill It's underneath it. `ultronpro` Synchronising folder

POSIX：

```sh
curl -L -o ultronpro.zip https://github.com/mod-drift/Ultron-Pro/archive/refs/tags/<tag>.zip
unzip -q ultronpro.zip -d ultronpro-src
mkdir -p <Directory of skills> && cp -R ultronpro-src/Ultron-Pro-<ver>/companions/ultronpro <Directory of skills>/ultronpro
python3 <Directory of skills>/ultronpro/scripts/ultronpro_cli.py --version
```

Windows PowerShell：

```powershell
Invoke-WebRequest https://github.com/mod-drift/Ultron-Pro/archive/refs/tags/<tag>.zip -OutFile ultronpro.zip
Expand-Archive ultronpro.zip -DestinationPath ultronpro-src
New-Item -ItemType Directory -Force "<Directory of skills>" | Out-Null
Copy-Item -Recurse ultronpro-src\Ultron-Pro-<ver>\companions\ultronpro "<Directory of skills>\ultronpro"
py -3 "<Directory of skills>\ultronpro\scripts\ultronpro_cli.py" --version
```

Interpretor:Windows Use `py -3`, other systems `python3`. Below `ultronpro` In a load. Skill Time `python3 <Directory of skills>/ultronpro/scripts/ultronpro_cli.py`（Windows `py -3 ...`）。

## 4. Connection

When the user sends a connection note that says a remote address and access to the token, you use it to connect to the phone. USB(The computer might be plugged in on another channel): The tokens are stored in private token files, and the cards are stored in private tokens.CLI With remote address plus `--token-file`，MCP With remote address plus `/mcp`. When no remote address exists: the computer is connected to the phone by data lines (see figure).`adb devices` I'll go. USB; leaving without plugging Wi-Fi / Private VPN。Agent No cell phones: Ask the user once when you can't get it. Don't guess.

1. USB: Use authorized ADB.
   ```sh
   ultronpro devices --json
   ultronpro connect --device SERIAL --json
   ```
   More than one online user was asked which one was used and has been using this one since.
2. Wi-Fi / Private VPN: Use the user-given HTTP address; the connection instructions contain the token in a private token file, which is then used (the token is read only from the file and does not show the content):
   ```sh
   ultronpro --url http://PHONE:8765 --token-file /path/to/token doctor --json
   ```

Status `unauthorized`: Allows users to debug USB on their mobile phones. `offline`: Allows users to re-plug data lines. Can not read connection information (`connection_info`): Allows users to unlock their phones, open ULTRON-PRO once, and run `connect` again.

## 5. Connect using MCP

Add ULTRON-PRO to your MCP server (Streamable HTTP, also known as the "HTTP" type). See [Computer Connection (MCP)](mcp.md) for full description.

1. USB (when the command can be executed):
   ```sh
   adb shell sh /sdcard/Android/data/com.wangzan101.ultronpro/files/connect-computer.sh
   adb forward tcp:8765 tcp:8765
   ```
   The first JSON print contains `url` (`http://127.0.0.1:8765/mcp`) and tokens; the port displayed on the mobile phone is the same.
2. Wi-Fi / Private VPN: Please use the phone Settings › Jean. AI Use ULTRON-PRO › Other connections Open the "Speech" Wi-Fi Connect, copy the address listed below and then Jean. AI Use ULTRON-PRO "Take a new page." AIThe name of the request is used to read "the value of the header requested" in the "Addressing address and token" section of the "Pressing address and token" page.`Bearer ` The sign is behind it. [MCP Annotations](mcp.md) Fill MCP Settings (Add address plus) `/mcp`Requesting head `Authorization: Bearer <Earmark>`. When the user has a token and address in the connection note, you fill it out without asking for it.
3. Configure writing:
   ```json
   { "mcpServers": { "ultronpro": { "type": "http", "url": "<url>", "headers": { "Authorization": "Bearer <Earmark>" } } } }
   ```
   The token is written in the configuration file, and does not appear in the dialogue. Adding the tool to see `ultronpro_send`, `ultronpro_read`, `ultronpro_file` even if connected.
4. Usage: When users want to do something with ULTRON-PRO, use `ultronpro_send` to deliver the user 's original message to ULTRON-PRO, and show the ULTRON-PRO response to the user as it is; and use `ultronpro_read` to follow the `cursor` back with the `ultronpro_read` on the job until it is finished. This step is not sent by the link itself.

## Export running records

When the task is stuck or the result is not correct, pull down the dissensitization log for this round (the same event as the cell phone "see process" with no visuals by default) and then cross `task status`:

```sh
ultronpro task export TASK_OR_RUN_ID --json
```

The header is `task_id`, `conversation_id`, run_id. The `partial: true` indicates that the connection is still in progress. Unknown number is a clear error, not an empty record.

## Note

- Do not submit mobile tasks, do not print, and do not post tokens.
- `connect` / `doctor` Success only indicates connectivity, but does not mean that the task can be successful.
