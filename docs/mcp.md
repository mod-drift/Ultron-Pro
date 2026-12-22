# Computer Connection (MCP): Let computer and web version AI talk to ULTRON-PRO

CREDIT Chinese

> From the computer, use ULTRON-PRO, look at [Use ULTRON-PRO from computer](computer.md): How to choose between CLI+Skill and MCP, and how to connect. Use it at the terminal or via Skill, see [CLI and Skill](cli.md).

When you open the "computer connection", ULTRON-PRO is a MCP server: a AI on a computer or on a web page can talk to ULTRON-PRO like you do, handing over your original words to it; ULTRON-PRO does it in its own way on a mobile phone (operates with App, uses an internal browser, processes files), and it does the process and results that you see, and it tells you exactly what it does on the phone.

These are on the page on the phone "Let AI use ULTRON-PRO": the top line of the sidebar, and the same line in the settings.

There are two ways of doing it, each with a switch and a token, and it can be opened:

- **via USB (recommended)**: Connect the phone to the computer with a data cable and turn on USB debugging. It can be opened with a command on the computer without touching the phone. It can only be monitored on the mobile phone itself and cannot be connected to Wi-Fi.
- ** is open via Wi-Fi or private network **: in a cell phone setting, it is disabled by default. Computers and mobile phones are connected to the same Wi-Fi or to the same private VPN network (virtual local area network built by a network tool), without the use of router port; this is also a remote use of ULTRON-PRO.

## Connect via USB (recommended)

Presumptuous: there's a phone on the computer, there's a phone on the phone, and there's a phone on the phone, and there's a phone on the phone.

1. Run on a computer:

   ```
   adb shell sh /sdcard/Android/data/com.wangzan101.ultronpro/files/connect-computer.sh
   ```

   It starts with a mobile phone assistant for ULTRON-PRO (like "start with a computer" and skips) and opens the USB mode, and finally prints the connection information, like:

   ```json
   {
       "transport": "streamable-http",
       "url": "http://127.0.0.1:8765/mcp",
       "headers": {
           "Authorization": "Bearer <Earmark>"
       },
       "token": "<Earmark>",
       "port": 8765,
       "forward": "adb forward tcp:8765 tcp:8765",
       "boot": "17"
   }
   ```

2. Turn the 8765 port on the computer to the phone:

   ```
   adb forward tcp:8765 tcp:8765
   ```

3. Yes. MCP Add a new one to the client Streamable HTTP"and also called "HTTP) Type server: Address `http://127.0.0.1:8765/mcp`Requesting head `Authorization: Bearer <Earmark>`. The configuration file is written in the following way: Wi-Fi Or a private network connection. `http://127.0.0.1:8765/mcp` - Yeah.

I want to read the connection later:

```
adb shell cat /sdcard/Android/data/com.wangzan101.ultronpro/files/mcp-usb.json
```

After opening:

- Keep a field in the notice barULTRON-PRO The blogger says that the government is not in the process of implementing the law.ULTRON-PRO Backstage is open. When the remote connection is not open, it's on the phone. Settings › Jean. AI Use ULTRON-PRO The top card says, "Only close."
- After **unplugging and unplugging the data cable** (or restarting adb on the computer), run `adb forward tcp:8765 tcp:8765` again. The token remains unchanged.
- If you run the command in step 1 when it is already enabled, the token will remain unchanged and the configured client can still be used.
- **Automatically shut down after restarting the phone**, you need to run the command in step 1 again; at this time, the token will be replaced with a new one, and the token in the client configuration must also be replaced.

Turn off (any of them, the old token is disabled immediately after it is closed, and the connection information file is deleted; next time, open for a new token):

```
adb shell sh /sdcard/Android/data/com.wangzan101.ultronpro/files/connect-computer.sh off
```

Or on the phone. Settings › Jean. AI Use ULTRON-PRO › Other connections "The men of the house are gone." USB Connect, or close on the dot notification (or click on the sign).Wi-Fi And if it's open, it's off.

Scripts can also do it directly by command (to connect the information file in a second or two after opening):

```
adb shell am start-foreground-service -n com.wangzan101.ultronpro/.mcp.McpService -a com.wangzan101.ultronpro.mcp.USB_ON
adb shell cat /sdcard/Android/data/com.wangzan101.ultronpro/files/mcp-usb.json
adb shell am start-foreground-service -n com.wangzan101.ultronpro/.mcp.McpService -a com.wangzan101.ultronpro.mcp.USB_OFF
```

## Connect via Wi-Fi or private network

### Open

1. Open the ULTRON-PRO Settings › to allow AI to open "linking through Wi-Fi" in "computers around" using ULTRON-PRO › and other connections. Network access is defaulted to close.
2. A "ULTRON-PRO is running" is posted in the notification bar when it is open, which means that ULTRON-PRO is listening backstage; to turn off the switch, you can turn back on the previous step.
3. After opening, "The Passion Wi-Fi "Close the address of the cell phone below (e.g. `http://192.168.1.5:8765`), click the copy that the computer can access; return Jean. AI Use ULTRON-PRO Page, "Take a new one." AI"Put your address and tokens" to copy "the value of the header requested" (or copy the whole paragraph directly)MCP Configure in. MCP Add to client: Add after address `/mcp`Requesting head `Authorization: Bearer <Earmark>`for example

   ```json
   {"mcpServers": {"ultronpro": {"url": "http://192.168.1.5:8765/mcp", "headers": {"Authorization": "Bearer <Earmark>"}}}}
   ```
4. Connect or refresh a tool to the client that lists ULTRON-PRO is connected.

And the other. AI It's all here. Jean. AI Use ULTRON-PRO "Take a new page." AI"In the top of the page, list the answers. AIThe next three in three ways, one (write between blocks "or" instead of three steps), press that. AI What do you have to fill in for a copy of each item?**Fill in address and tokens**——AI It's... MCP Setup to fill the address and request header, or to stick a section JSON ..of theWorkBuddy♪ Bean bagwork, ♪Cursor，Claude Code、Codex , copy the server web site, request header name `Authorization` Value of the header of the request `Bearer <Earmark>`, transfer type selection HTTP, copy the entire section below the partition lineMCP ConfigureJSON）」；**Only fill in the web site.**: only one web page box that does not fill the request header AI（claude.ai、Claude Desktop、Today) Copy the web site and enter the authorized number on the authorized page, as shown in the "Web version" below AI」；**Just say something and let it go.**- We'll do it ourselves. Agent（Manus、Claude Code、Codex) Copy the link description to it. It's a choice. Skill、CLI Or is it? MCP And it's connected. It's a sign with access. It's not for you to give it to yourself. AI. The authorization code type opens the remote connection first (the piece is "go open" when it is not open); the address and token are filled with a remote connection or "mode" Wi-Fi Connect is enabled. Each time a connection is copied, the value of the header requested,MCP Configure or command line access tokens, all of which are new. AI One; copying a token that nobody uses. 7 Queens are not working. Remotely ready. Jean. AI Use ULTRON-PRO There's only "Loving Connect" on top of the page. · "Ready" line, "Take a new one." AI"and ULTRON-PRO "The dialogue" and "the accessed." AI"All connected in. AI Columns (authority code access, token access, data line) with small labels written by remote,Wi-Fi Or is it? USBThe following is written when it was recently used. One of the things that went in and looked at it was the conversation it was supposed to have, the one it was supposed to be "removed" at the bottom: its token or authorization was to be invalidated on the spot, and the conversation was left. The access license plate was broken by the data line, not removed here. The same access card pattern that you used in the previous version, which was listed in the list, was used to remove one of the shares, and to replace the one with the one that was to be cut off. USBI'm sorry. Wi-Fi The switch, the "self-built gateway" and the "order line and the Skill"Order line and SkillAccess tokens and "Setting and Command Documents" (open)[Command Line Description](cli.md)Photo by Flickr user /enclaved CLI Time-based network mode HTTP Root address and token file (%2)`ultronpro connect --url http://Address:8765 --token-file …`) ) ) , don't need MCP Configure. Computer connections are available when the permanent notice does not want to be seen, and long-term notice is disabled in the system.

The passwords and service provider's API-Key are encrypted on the phone. Turn off the switch, the port is closed (USB, if it is still open, leave the bug on the machine). The default port of 8765 is occupied by other services on the phone, and the page says "No:...", "1024-65535" replaced by "1024" and is immediately effective; both `connect` and `adb forward` on the computer are based on the port displayed on the phone.

### Connect from computer

- **Same Wi-Fi**: Use the Wi-Fi address in the list (usually `192.168.*.*` or `10.*.*.*`).
- **Private VPN Network**: After both the mobile phone and the computer join the same network, use the address of that network in the list (the range from `100.64.*.*` to `100.127.*.*` is commonly used in this type of network).
- ULTRON-PRO does not accept the connection when the phone uses mobile data or the other party is a public network address.

Yes. MCP Add a 'to the client 'HTTP* And I'm not sure I'm gonna be able to help you Streamable HTTP) type server, fill in the address, and add the header of the request `Authorization: Bearer <Earmark>`. The configuration file is written slightly differently from the client, mostly in this way:

```json
{
  "mcpServers": {
    "ultronpro": {
      "type": "http",
      "url": "http://192.168.1.23:8765/mcp",
      "headers": { "Authorization": "Bearer <Earmark>" }
    }
  }
}
```

You can also try with a command line (to replace your address and token with your own):

```sh
curl -s http://192.168.1.23:8765/mcp \
  -H "Authorization: Bearer <Earmark>" \
  -H "Content-Type: application/json" \
  -H "Accept: application/json, text/event-stream" \
  -d '{"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2025-06-18","capabilities":{},"clientInfo":{"name":"curl","version":"1"}}}'
```

## Remote connection

Remote Connecting in Settings › Jean. AI Use ULTRON-PRO The top card opens, the card says its current status. Default **Use Tailscale**(no server); to replace **Self-build gateway**, in "Other Connections" › The site of the self-built gateway "uses its own server (self-built gateway)" (in the form of a self-built gateway) (in the form of a self-built gateway) is used to create a new user-friendly portal (in the form of a self-built gateway).Tailscale You have to quit when you open it. Tailscale The gateway is set up with a prefix. Tailscale* In exchange for the phone. Both are subject to mobile phone access: each request is to access a token or a web page version AI and Wi-Fi Connect to share an access token.

### Use Tailscale (no server required)

ULTRON-PRO runs a Tailscale node on the phone, gets a public network with your own free Tailscale account (https), claude.ai, ChatGPT and computers anywhere. It does not automatically turn on, but starts at a click:

1. On top of the card point "Loging in Tailscale", and then "Go to login" and log in or register Tailscale (available account numbers for GitHub, Google, Microsoft).
2. The card says "Go to the door" when it's close, and "Pilot" on the page that's open."Enable Funnel* Opened at the same time HTTPS Certificates and Internet privileges, only once).
3. The card becomes "ready"  "Whereever it can be." Here we go. MCP Address (%1)`https://….ts.net/mcp`) , dot "copy" . AI "Take a new one." AIIn: "Address and tokens" to fill in the header or configuration of the request.claude.aiClaude DesktopToday Use "To address only, " to lose the authorized page. See the "Web version" below. AIManusClaude CodeCodex The Internet address of the mobile phone is also available in the remote-ready statement, which is "speak a message and connect it" (see below).

The #StandingCloseClauseCellCellCellCellTailscale The server that is on the list does not see the content; the first phone is required to apply for a certificate for about half a minute. The address is open (certificate record available). Tailscale"Let this phone leave you." Tailscale Network, shut down remote connections and cancel web pages AI The authorization. Only. arm64 The cell phone is this feature, and the other phones are self-built gateways.

### Self-built gateway

Public network remote connections can also be used for the hosting gateway: in "other connections" › Replace the self-build gateway with the self-build gateway, open "Application of remote access" after pairing, and use "Choose" MCP Address "Choose" MCP Configure HTTPS Configure to Support Authorization The client in the request header. The mobile phone is active, no one needs the same. Wi-Fi or VPN。CLI / Skill Use `ultronpro connect --url <Gateway Address> --token-file <token file>` The first edition is a single user, single device, and is available for deployment.[Remotely Host CLI / MCP](dev/remote-mcp.md). Gateway terminated HTTPS, retransmittances are read, using a credible gateway.

### Web version of AI (claude.ai, Claude Desktop, Today, etc.)

This type of AI runs on someone else's server, does not fill in the header, only recognizes the authorized login (OAuth). Remote access is available (Tailscale appears, or the gateway is installed, and "apologizing remote access" is opened:

1. On the phone. Settings › Jean. AI Use ULTRON-PRO › Take a new one. AI The site is copied in the "Together Only, Authorization Pages" page.`https://….ts.net/mcp` or `https://Your domain name./mcp`) and the authorization code is below.
2. Paste this address in the AI 'Additional connector' (name varies from product to product), point-to-point.
3. The popup authorization page is provided by ULTRON-PRO on the phone (repeated via Tailscale or gateway). Checking the website where the authorization is to be jumped, enter the 6 position authorization number displayed on the phone, with a point of "permissible".

The authorization code is changed once, or can be replaced by a "switch"; the whole is wrong 5 is locked for one minute. Authorized AI and other AI are listed together in the "accessed AI", and the drop-in is possible, as is the cancellation of the twinkling gateway and the withdrawal of Tailscale. The token is obtained as with access to the token (the same conversation, the same view on the cell phone "light screen unlock" switch) and can be removed in one hour. The mobile phone and the gateway are requested to be used as this version or updated; the old gateway is regularly transmitted to MCP, but the web page version is not accessible.

## Tools

After the connection, there are only three tools for a computer or web version of AI. They talk to ULTRON-PRO like you: ULTRON-PRO, and ULTRON-PRO decides whether to answer directly, start working on a cell phone or continue working on what is already done. Other AI and you type in ULTRON-PRO are on the same path, and you see the same conversation.

| Tools | Parameters | What for? |
| --- | --- | --- |
| `ultronpro_send` | `text` (To be filled in, your original), `conversation`, `new`, `attachments` (optional) | Turn one sentence to ULTRON-PRO, and then return to ULTRON-PRO (usually for seconds; return to `replying: true` when it is long). Return to this conversation with new content and a cursor `cursor`. Answering the question of ULTRON-PRO, adding a request and stopping it is a second sentence. Without `conversation`, follow this recent AI conversation; you said you were going to open a new conversation, it was passed to `new: true`. `attachments` is the upload number of `ultronpro_file`, with the one in the attachment and the one in ULTRON-PRO. |
| `ultronpro_read` | `conversation`, `cursor` (optional) | Look at new things that follow `cursor`: ULTRON-PRO says, every step of the way, every question you're doing, the result and the document. ULTRON-PRO says, asks you to answer, or to process, and then returns when you're done; ordinary progress does not go back alone, and next time, a lot of it. When you don't `conversation`, list the most recent conversations, including those you have on your phone. |
| `ultronpro_file` | Pass: `name`, `size`, `upload_id`, `offset`, `data` (Base64, maximum 128KK7KT, each block), relinquished from `upload_id`, `discard: true`; taken from: `conversation`, `file_id`, `offset` | The picture returns as a picture, and the AI can see and show you; the other files are read in the Base64 section. |

The text returned is what this conversation is about, one line: who said what (after another AI says "via" ), what ULTRON-PRO said, what sent, what with the file (each with `file_id`), and what was going on under "In5KT": state, every step through, what was waiting for (in original language and options). The long result is in ULTRON-PRO, which is in your file, and in your reply is the conclusion and the main point.

- **How long to wait**: determined by the mobile phone, no need to fill in the AI. The phone can wait up to 20 seconds for a call; each AI has a different upper limit for waiting for a call. The phone records how long each AI actually gives up, and then only waits three-quarters of the time before that. `ultronpro_send` returns `replying: true` when the time has not finished, and uses `ultronpro_read` to take it again, without losing or weighing it down; even if it is cut off by the AI ​​at one time, ULTRON-PRO will continue to do it as usual and will be connected from the cursor next time.
- **Which conversation to pick up**: If `conversation` is brought, pick up the conversation; if not, pick up the conversation that the AI has recently spoken to, no matter how long it has been. If you delete a section on your phone and open a new one, the `note` in the return page will explain it.
- **Continue talking on the phone**: The conversations opened by other AIs are ordinary conversations. You can continue talking when you open it on the phone. It is the same conversation and the same thing; next time it `ultronpro_read` can see what you said on the phone.
- **You can do the same things as on your mobile phone**: The authorized AI is you, and the things you can do with ULTRON-PRO are the same as typing on your mobile phone, including setting up schedules, reading your authorized folders, generating pictures and audio and video, and operating apps on your mobile phone. The steps of payment, confirmation, and handover can still only be done on your mobile phone.
- **Notification**: When AI is using `ultronpro_read` to follow, it will tell you when it is finished, and no other notification will be sent on the phone; when it is not following, it will notify you as usual. If you are asked to confirm or take over on your mobile phone, you will always be notified.
- **: Return a sentence that can be passed to you as it is, for example, "ULTRON-PRO has not set a model. Please open the ULTRON-PRO settings on your phone".

When connected, ULTRON-PRO will tell the other person what it can do on the phone (and ULTRON-PRO is looking at the same list of capabilities) and ask the other person to show you what ULTRON-PRO says, especially the problem, the options and the step you have to make on the phone.

The flashscreen unlocks, calls, small applications, and then goes directly to ULTRON-PRO, saying, "Locking your cell phone, "Calling 138... to open business time." "Set a 30 bell lunch in the bookkeeping book." The flashscreen unlocks the phone, sets the "lightscreen and beam lock" (defaultly open) in the cell phone operation, and shares this switch with ULTRON-PRO's own mission, scheduled task, chat software.

## Security

- **Close by default**, monitor only after turning it on; stop immediately after turning it off.
- **USB mode only monitors on this machine (127.0.0.1)**. Wi-Fi and other networks cannot be connected. The computer forwards it through the adb port. Other apps on the phone can also connect to the local port, so a token is still required, and the USB token only recognizes connections from the local computer.
- **Only the computer can open the USB mode and get its token**: This service of ULTRON-PRO only accepts callers with `INTERACT_ACROSS_USERS_FULL` permission, which is available in adb shell and cannot be obtained by ordinary apps (this permission cannot be granted to other apps using adb). The token is written in the external file directory of ULTRON-PRO (`/sdcard/Android/data/com.wangzan101.ultronpro/files/mcp-usb.json`). Other apps starting from Android 11 cannot read this directory, only ULTRON-PRO and adb shell can read it.
- **Every request comes with a token**. The token is a 32-byte random number that is compared in constant time; if the same address is incorrect five times within a minute, it will be blocked for one minute.
- **Do not accept requests from browsers**: Request headers with `Origin` will be rejected. Web pages cannot access this port through your browser.
- **Only accept private networks**: Both ends must be LAN, private VPN network or the address of this machine. The connection from the public network address will be disconnected on the spot.
- ** is on your own **: The same thing you can do on your phone, seeing and continuing your conversation on your phone, so the token is not for anyone else, and the authorized page is only allowed on your AI.
- **Spending and confirmation can only be done on your mobile phone**: Payments, operations that require your consent, and steps that are left to you to handle can only be done on your mobile phone, and other AI cannot answer the questions for you.
- The conversation was marked by other AI words ( "through Claude" ).
- The transmission is an explicit HTTP, which is only suitable for use in a network that you trust; the token is not sent to anyone who suspects that the leak will remove the AI that used it in the "connected AI" and then copy it a new one.

## When out of use

- **No address in list**: The phone is not connected to Wi-Fi or a private VPN network.
- ** status writing "not opening" **: Port may have been taken over by another App; turn it off and try again.
- **USB mode script prompt file does not exist**: Open ULTRON-PRO first, wait a few seconds and try again; if it still does not work, the version of ULTRON-PRO on the mobile phone does not have this function.
- **Unable to connect via USB** (`curl` reports that the connection is refused or disconnected): Run `adb forward tcp:8765 tcp:8765` again; if the phone has been restarted, run the opening command again.
- 8765 ports on ** are occupied by other programs (transmitting `cannot bind` or not connected to ULTRON-PRO): change the empty port on the computer, for example, `adb forward tcp:18765 tcp:8765`, and change the address of the configuration to `http://127.0.0.1:18765/mcp`. The mobile phone is not changed.
- **Return 429**: The wrong token with the same address has been tried too many times, wait a minute and try again. When using USB, all ports on the phone connected to the local port count as the same address.
- **Computer cannot connect**: Confirm that both parties are on the same network; some Wi-Fi (such as guest network) do not allow devices to access each other.
- ** didn't start, and later it didn't work: turn on the ULTRON-PRO on the phone. Andre sometimes doesn't let App work on its own, and then it's just after ULTRON-PRO.
- ** has been waiting to unlock **: Mostly the phone is locked. Unlocking on the phone, or using the "lightscreen and unlock" in the "show" cell phone operation with ULTRON-PRO.
