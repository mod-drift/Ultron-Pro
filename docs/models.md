# Model and login

CREDIT Chinese

ULTRON-PRO does not have a model, uses a model service of your choice: fill in a API Key, or log in with an account number. The main model supports the call tool.

## Add model

Opens the "model" in the settings (which will guide you when you first open App). The defaults for a number of common service providers are listed in the [README](readme/README.zh-CN.md) "Supported Model Service"; other service commercial directories are available on the "Customs" interface, OpenAI compatible, Anthropic, Gemini, OpenAI Responses interface.

1. Add service provider: Click in the directory, or dot to screen the "local model" "auform interface" below, into the fillout Key Page API Key. Local model(s)Ollama、LM StudioThe address prefilled the default port and changed it to the address of the machine.Key Not available;Cloudflare Workers AI Fill Account ID Replace the address.
2. The blogger says that the government is not a party to the law.ULTRON-PRO Read and save the list of models of the service provider. The recommended model (with the first hand and the first one) is then used once to make the main model available; the service provider keeps it as it is when it fails to pass, explains the reasons and gives the "master model". When the service provider does not provide the model list (or lists it as empty), use it. ULTRON-PRO The list of the built-in models; if not, the model in the internal list can be filled in hand. IDFill it out. Key The top pages are the addresses of this family. / Thinking Coding PlanThe local model is a local model. OllamaLM Studio Two) below is the interface address.API Key, account notes (autodefined interface first type, account notes changed to name); several models were written in step at the time of the test, all models obtained were listed on the same page after the test was completed (dissociated from chatable and other uses), point "completed" returned to the page that opened the directory (list of service providers, or the main model, alternative model options pages, the new model is selected immediately); "No test, save directly" only occurs when the test fails.ULTRON-PRO The selected model is first used for a test transfer, which is not changed by the original main model; it is no longer repeated by the main model; it is retested when the main model is changed from "reading" only. The model is retested from the list, the light model and the backup is not tested; the hand-filled model name (for any purpose, any backup, including the service provider details, "for" is used by hand) is tested once, and the image model is only answered; the provider who has been selected from the test deposit is assisted by the master model, and will also make the first call. The model group is set as the main model, automatically selected when the account is entered, and not tested.
3. The main model supports the tool call. Optional: the visual model (read interface, look-in button), the light model (feasible, easy to access, minor things like judging the ending, extracting memories, etc.), and the voice-to-text (see below).

The model used for reading is not marked here: the system synthesis of the phone's own voice in the Setup Model ›Read Answers, or the model that can be read by the provider, is added to the account number of the service provider (see below, "Voice Service"). The catalogue indicates that a model that can only read and cannot be spoken, and that "used" is placed in the details of the service provider simply to indicate that it cannot be spoken.

The use on the model page is for ** master model ** (doing, supporting tool calls) and ** model ** (description interface, visual positioning; new configuration is not used, the "master model" is optional; ** lightweight model ** (judging, extracting memory, understanding intent, etc.), does not set up and works as usual, and is included in the "advanced settings" on the same page.
The model is not available: the list of models of service providers is written on it, and it is not written (many of the transit and self-construction services are not written) and the self-defined service provider defaults that it cannot see. Click a model in the details of the service provider, there is a "seeable" switch under the panel, and you say so, and the list can be changed. When the master model looks at the model, the cut-off chart is attached to it, without having to call another image model; the main model (or "use the master model") is chosen to calculate the main model and you say it can read it and recover.

## Service provider: add in one place, select according to purpose

All the service providers are in the "Setting the Zero Models": chat providers, voice accounts to be taken individually, and the search service that fills in Key is on this page, each line, and says what this Key can do (chat, graphics, videos, listen, talk, real time, search). The top is "The phone is free" (the cell phone is self-reading and self-reading).

The following is the "Add service provider" directory: search by name and do what you can with the following sift (all, chat, drawing, video, voice, search); the already completed sign "Accepted" and clicks for details to open it. Key Pages; voice-only pages, search-only pages, video-only pages (Clin) to fill in their own pages Key Page. Below is a list of service providers with three small buttons in one row: login with account numbers, local models (Performance)OllamaLM Studio, custom interfaces; only defined interfaces are left when sifting "out" (OpenAI The line does not appear when you start the search. If you cannot find a "autometric interface" below the line. The main model, the visual model, the light model, the alternative model selection page also has the "add service provider" at the bottom, the server page (the directory is sifted "chat" ) is opened, and the successful choice page is added; there is no service provider at the first hand, and the "configuration model" page is the directory (when the main model card is not used, a post-main model is automatically selected and the card appears below the service provider); it is not desirable to match now, but the bottom of the dot "later later" is also advanced. App, the message is sent with a reminder that there is still a lack of a model, followed by " Settings › The model is attached. When a server doesn't have a service, the server page says why to pick up, and the next is "adder." Some of them have to open a different account number (e.g., the voice of the volcano ark requires a soybean voice control). App ID and TokenThe directories say "to take care of it" alone.

Pictures, video model pages only include service providers who can actually do this: can you come out with a picture, video-read the internal service list, not by interface type (only chatting) DeepSeek It doesn't appear on the photo page. / Video models are selected directly, and the last line is a manual list of model names outside the list; the selected line is the "test painting" (the "test-generated" page, which actually generates a minimum video, billed by the provider), and the result is written on this button: it works, failed, and the reason for failure is written below the line. One can do without a hand-held list of "can do, not answer" families, and then it is called to fill them directly. Key; always at the bottom there is a line "Add service providers" to open a filtered directory by pressing a chart or video.

| Service provider | Figure (first-time model) | Video |
| --- | --- | --- |
| Ari Yen Yen Yen | All-China 2.7, thousands of questions (wan2.7-image, qwen-image-2.0, etc.) | Man-sheng, Tu-Sheng (wan2.7-t2v, wan2.7-i2v, etc.) |
| The volcano ark | Seedream（doubao-seedream-5-5-261028） | Seedance |
| Thinking | glm-image、cogview-4、cogview-3-flash | CogVideoX（cogvideox-3、cogvideox-flash） |
| Silicon flow | Qwen-Image、Kolors、Qwen-Image-Edit | 10,000-song (Wan-AI/Wan2.2-T2V-A14B et al., 720P) |
| MiniMax | image-01 | Hydraulics (MiniMax-Hailuo-2.3 etc., 6 or 10 seconds) |
| OpenAI | gpt-image-1 | Sora |
| Google Gemini | gemini-2.5-flash-image | — |
| xAI | grok-imagine-image-2.0 | — |
| Clint | — | kling-4.0, kling-4.0-flash (at the video page address of `https://api-singapore.klingai.com` and the KCKK4KT) |

The one where you talk to the pictures, the video. Key, only official address: the holocaust address (Bremen) Token PlanThe volcano ark. Coding / Agent PlanIdeas. Coding Plan) can only be chatted, not in pictures, videos. The transit, self-built figure service is connected with a "defined interface" above the directory (see also below).OpenAI The only video can be used by the videomaker who fills in his own video page. Key The page (which is a list of pages that you can do, or the video page that you can do, you can't do) is stored and the first model is selected. The services that you used to add to the video pages are in the same group as usual, and you can choose and delete them.

## View task cost

When using the DeepSeek official API, the details of its mission are opened after the end of the mission, and the "cost" is shown in "more details" and is estimated in the RMB, which is not opened separately. Other service providers do not calculate the price and do not show the line. ULTRON-PRO shows the peak price range for the working day, based on the official price list and the recorded model of this round. Some requests cannot be estimated, and the amount is marked "partly" by the actual deduction. The DeepSeek bill is based on the actual deduction.

## Jev decision model (optional)

Configures in the Setup of the Pixar Model, Advanced Settings, Pyro-Decision Model, Jev, by default, off, without changing the choice of the main model, the viewing model or the lightweight model.

| Service provider | Full Request Address | Default Model ID |
|---|---|---|
| TypeSafe | `https://api.typesafe.ai/v1/systemone` | `jev-1.14.0` |
| OpenRouter | `https://openrouter.ai/api/v1/systemone` | `typesafe/jev-1.14` |
| Ariyun Plumbing Token Plan | `https://token-plan.cn-beijing.maas.aliyuncs.com/compatible-mode/v1/systemone` | `decision-model` |
| Custom | Fill in full System One compatible interface addresses | By Service Provider |

Fill in the service provider ' s API Key, opening the switch and clicking on the "Saving" for the next task. Switching the provider to preset to refill the corresponding Key. "test connections" only send fixed greetings for classification, do not send chats or screens, and do not save or open configurations; this test may also count on the service commercial volume. Custom addresses must use HTTPS, which is allowed on this machine and local area network service, HTTP; chat interface `/chat/completions` cannot be used directly here.

When it is open, Jev is used to use the historical route selection when experience is replayed, sending requests, candidate route templates and parameters drawn from the original language. API Key and configuration encryption is stored on the phone. The main model is still responsible for planning, text generation and tool calls, and Jev does not directly operate the mobile phone or replace the confirmation level.

When there is no suitable candidate, no single parameter can be extracted, no probability, no interface error or time lapse, all return to the original model process. When Jev explicitly chooses not to repeat the route, it skips back and continues to be planned by the main model. After closing and saving, new tasks are no longer called on Jev; the configuration of the start-up task is used. The request is recorded by model name on the volume page; the `jev_route` in the running record indicates whether decision-making, skipping back or back. This version does not have access to the picture, Box positioning, step-by-step interface action selection or memory generation.

## Speech to text

Press the talking recognition model in "Setting" › Model › Voice › A voice input is selected. The voice recognition is defaulted on the cell phone, with word being given and without charge. A server's voice model is selected when the phone is not spoken or is not recognized: it is written in your amount; only names are listed in the list as voice models; where there is no hand-written modeling, it is not listed in the "voice service" (see "speaker" below).ULTRON-PRO It'll suggest you come here and choose a model that doesn't change to a model that costs money.

This page and the photo, video model page are the same: "No" on the top; "This mobile phone" is a set of voice bags that are systematically identified and downloaded, each writing the word out or the word out, whether to network, what language to listen to, and the last line of "voice packs" is downloaded and deleted; a group of models that can be transcribed by the provider; a "say one word" on the right of the selected line, and "can use" or "fail" on the end of the button, and the word or cause of failure is written below the line; and the "Add serviceer" at the bottom opens the sifted catalogue.

### Offline voice package

When a mobile phone does not have a self-identified voice model that is useful and does not want to use a server, it can download an off-line voice package: it is recognized that it is done on the phone, that it can be held up without the Internet, that it does not leave the phone, and that it is not expensive.

- ** "Set the › model, › voice, › voice, input the › voice bag". Each voice bag is in one line, with a recognized language and size (the good writing "down" ), with a right button: download, cancel (with progress), delete; new versions are "update" and "delete" and the file is "reduced" when they come in; the one that is recommended for your interface language is at the top, marked "recommended". Only 64 position ARM (arm64) is supported, and the other cell phones do not show this line. The downloading of the good speech bag appears in the voice-in-in-aid "this cell phone".
- ** downloads **: dot "downloads". The source is in turn the GitHub image you set in "about" (on-line), the ULTRON-PRO page, the original repository of the model (HuggingFace, fixed version), and the walk "Set up the high-level network agent" (Standing the image) with mobile data or hot spots. You can ask first, write sizes when you move data. You can cancel at any time, then drop down. If the download fails, the button becomes "tick"; you cannot connect to GitHub to open the bottom of the page "Dick through mirror" and try again.
- **Each file must match the size and check value provided in the App** before it can be installed.
- **What's the space?**SenseVoice Small About 240 MBDolphin Base About 104 MBWhisper Base About 161 MBWhisper Small About 375 MB;retain before downloading 50 MB Left or right. The voice packs are not backed up, the phone is changed or redownloaded after the backup is restored, the previous option is left, the label "needs to download" is kept, and can be used directly.
- **: When ** selects "automatic" for voice-to-mouth text, the phone is still used when it is identified; it is used when it is loaded, either by a voice bag recommended to this language, or by any one installed. It can also be selected directly in the "this phone" or at the end of the "back-up" or put in the "speech-to-back" and then left to take over when the cloud model is not connected. Off-line recognition is done, not by talking.
- **: The "hearing" on the application and AI phone calls can also be used, but only if you can follow the whole line (SenseVoice, Dolphin, etc.), Whisper is too slow to use or is not on the list of calls. The voice pack is lined up at the top of the chain, the selected cloud-end recognition is in the back: the machine failed to load or the sentence was not written in time, and the sentence was changed to the cloud, and the phone was constantly running.
- **Traditional Chinese**: When selecting Traditional Chinese, the characters recognized are currently Simplified Chinese.
- When the voice bag is deleted, ask first; when the voice input is choosing it, it returns to "automatic" (system recognition is available, or else other voice packages are used).

## Voice service provider

The account numbers for the voice input, the reading answers, the model used for voice calls are added to the "Setting the › model, the › server." (The voice account point is the original voice service page). A service provider fills in a Key, which is all identified, synthesized, real-time models below.

- **This phone · Free**: The phone comes with speech recognition and system reading (TTS), no need to fill in anything.
- ** from chat account **: If the chat service that has been added to the Model is commercial with a voice service with the same Key, its voice model will automatically be included in this group, marked "automatic", and used to borrow the Key directly from the chat account, without filling in. Key will not be listed in the generic format: Key from the Volcan Ark (text) and Key from the Bean bag Voice Control Desk is two sets, with an intellectual spectrum CodingKKK8KT without voice; Ali Yunbunprocing TokenK11KT is used for one-time recognition only.
- **Built-in, just fill in the Key to use**:

| Service provider | What can I do? | To fill |
| --- | --- | --- |
| Ali Yun Ying | Identification (including speaking while speaking), reading | API Key, Geographical (Beijing / Singapore), Operational Space (non-fillable) |
| Volcanic engines | Bean bag recognition, bean bag reading, bean bag talking in real time | API Key, or App ID plus Access Token |
| MiniMax | Speak | API Key, territory |
| Silicon flow | Recognize, read | API Key |
| Thinking | Recognize, read | API Key |
| Mi, MiMo | Speak | API Key |
| ♪ To make the clouds | Recognize (includes 8k telephone sound), read | SecretId、SecretKey |
| Tafty | Recognize, read | App ID、API Key、APISecret |
| OpenAI | Recognize, read, speak in real time | API Key |
| Google Gemini | Recognize, read | API Key |
| Azure Speech | Recognize, read | API Key, geographical (e.g. eastasia) |
| ElevenLabs | Recognize, read | API Key |
| Deepgram | Recognize, read | API Key |
| Groq | Recognize, read | API Key |

- Most service providers can pull the complete model list; if they cannot pull it, use the built-in model, or you can fill in the model name manually.
- The ** Advanced **: "OpenAI Compatibility" fill-in address and Key, which can be used to identify, read and speak in real time; "Self-building Identification Service" is a flow-based recognition service deployed in your own network, with only an address and no account number; it can also be "authenticized".

## Log in with your account (no need to fill in the Key)

The "Add service provider" directory is marked "entry by account" and the three households that are able to log in to the panel, and then click on the browser to log in and back to ULTRON-PRO, where they can see the account number, the available model and then be directly modelled.

- **ChatGPT**（Plus or Pro, with your package: "Use" ChatGPT Go on, log in the browser.
- **xAI / Grok** (SuperGrok or X Premium+ subscription): Open the xAI confirmation page in your browser, check the short code displayed on your phone and agree. This login borrows the public login entrance of the xAI official command line tool. It is not specially opened by xAI for ULTRON-PRO.
- **OpenRouter**: OpenRouter official authorization for third-party applications. After agreeing, OpenRouter will give ULTRON-PRO a Key that belongs to you (the name is ULTRON-PRO), and the usage will be deducted from your OpenRouter balance; if you no longer want to use it, delete it on the Keys page of OpenRouter.

The only way to get off the phone is to clear the login on this phone.

## Check balance and usage

Opens this dialogue in the dialogue panel, the main model of the dialogue is shown in the "current model" area, and the balance of its service provider: DeepSeek, Kimi and Silicon-based flow display account balances, OpenRouter shows the remaining amount of expenditure that is currently available for Key; other service providers cannot find the balance and look at its network. If entered with ChatGPT, xAI accounts, the official page is opened with "managing usage" in the details of the service provider.

The history of this machine records the Token usage of ** setting › Token using **, which can be viewed by date.

## Thinking intensity

Use ChatGPT Login, loginxAI Login or Responses Model for interfaces, in Settings › Model › The idea is to use the "thinking intensity" in the advanced setup.OpenAI Compatibility,Anthropic MessagesGemini The interface model can also be adjusted when the server indicates the slotting of the model in the model list. Default service provider default; the "master model" is selected also following its strength, and the same model is clearly selected separately. The slot preference is given to the list reported by the service provider (see table).Anthropic The list of models shows which slots are supported, and the model that can only be considered on a budget basis has no slot; only if there is no report Responses Category I provides manual options, with actual support based on service-end,OpenAI Compatibility,AnthropicGemini No. More intensity is usually slower and more consuming. token

When you want to change the intensity of a conversation, you need to click "+" in the dialogue, "think" (when the main model is in the slot). It only affects the next task of the dialogue; selecting "default" follows the thinking strength of the main model. The "change model" of the same panel can give this dialogue a separate model.

## Response speed

Opens the Setup Model Zoom Servicer, clicks on a specific model in a OpenAI (API Key) or a ChatGPT service provider, selects the "response speed" in the "used" panel. By default, you can also choose Fast or Ultrafast to use the "set" in the service end setting. This setting is saved by the service provider and model and is effective for the various uses for which the model is used. The acceleration slot is authorized by OpenAI by model, project or subscription, and may increase the cost or package of API. When the service provider rejects a certain slot, you can cut back the "default".

## Context window and compression

Opens " Context and compression " , by purpose, in the " Setup of the Zilong Model Advanced Settings " . The window is empty, automatically calculates when the selected model is empty, and the compression trigger is empty; it can also be filled in the token number separately. The trigger is requested as a whole and contains system hints, tool definitions and messages. For example, when a window is filled with 1,000,000, the trigger is 967,000, and the KK3KT can be filled with an advance compression. Only numbers are written when the window is empty. The range allowed and the actual effective values are shown in the interface, and a residual amount is set to trigger the compression.

Sets to save by service provider and model, share the uses of the same model with the next task. Save after "replace " will restore automaticity. Later, the re-selection of the model will result in window changes of hours, and the actual trigger will be limited to the extent allowed by the new window. Window coverage will affect only local budgets, and the service will have its own context cap.

## Use the model running on your own computer or local area network

When adding a service provider, select a "local model" or a "custom interface" with interface addresses that fill in the initials of `http://`, such as `http://192.168.1.10:11434/v1` (a cell phone and the computer are under the same Wi-Fi). The address of this machine and local area network is not prompted; addresses that are not encrypted and are not in local area networks will remind that API Key and the content of the dialogue may be seen by people in the same network and can be used with `https://`.

## Network proxy

I don't want to start the whole thing. VPN, and when you need a proxy to connect to the model service, in Settings › Advanced › The Web Agent will fill out an address:`http://Host:Port` or `socks5://Host:Port`（`socks5h` Okay, I'll give you the domain names. `http://User:Password@Host:Port`. The address is encrypted on the mobile phone and only protocols, hosts and ports are shown on the interface.

- The proxy is taken: the modem (dialogue, voice-to-speech, connection test), the column model, the amount of the query service provider, the change of tokens when entering the account, downloading updates in App, the built-in browser, and the command in the "Run-in-the-Net" (where access is allowed).
- Always directly connected: this phone and the address in the LAN (localhost, 127.x, 10.x, 172.16–31.x, 192.168.x, 100.64–127.x, names ending in `.local`, `.lan`, machine names without dots), so local models such as Ollama and LM Studio are not affected.
- When the agent cannot be connected, or the agent rejects the account and password, it will be directly said that it is a problem with the agent, not that the key or model is wrong.
- The initial agent (first encrypted with the agent itself) for `https://` only uses the command in the " running environment " , and the ULTRON-PRO owns the same connection; to leave the agent all the way to use `http://` or `socks5://`.
- The embedded browser needs a single agent supported by a cell phone, WebView; the account coded SOCKS proxy browser is not used. The line in both settings will show the browser's direct connection.

## Automatic rotation of multiple API Keys

The same service provider can fill in more Key: separate the API Key input box by commas, semi-colons or line breaks, or add API Key to the service details.

- When there are multiple available keys, requests are sent among them in turn.
- Some guy. Key When rejected, the request was reissued for a maximum of one attempt.`429`The one that cooled for a while. `Retry-After`Just don't give it to me. 60 (sec) The cooling automatically returns to rotation;`401``403`Key The label is not available, it appears as "rejected" in the service details, and the problem is resolved by "re-enabled" to return to rotation or remove it and then add it. It is not available. Key And then the request comes first, and once it works, it automatically returns to the rotation; the others are rejected. Key The blogger says that the government is still trying to "re-enabled" by hand.
- When all Keys are tried but still rejected, the original error will be handled (leave it to backup if there is a backup model).

## Backup model

In the "Setting the Zoo Model, Advanced Settings, Backup Models", you can add backup models for use, for example, in the main model, in order, and the main model cannot be taken over in time.

- When current limit, server 5xx, network error, Key is invalid, quota is used up, model does not exist or is unavailable, tool is not supported, login fails, switch to the next backup; when content is rejected, context is too long, request itself is wrong, it will not switch, and the error will be reported as it is.
- After switching to the backup model in a mission, use it for the remaining steps of the mission; start again from the main model in the next mission. You don’t necessarily have to wait for it first when the main model is still cooling down under current limit: if it has to wait for more than 5 seconds, and the backup backup can wait up to 5 seconds, ask the backup first; if the backup doesn’t answer, then go back and wait for the main model to finish cooling down and ask it.
- When the entire chain fails, the error message states where the main model and each backup are wrong.

## Model group

Several models (which could be from different service providers) are placed in a group where the group and specific models are presented in parallel where the main model, the visual model, and the light model are selected.

- Where does ** build the ** "System Group" in the Setup of the Pyro-Model + Advanced Settings? When you create a new **, fill in a name (e. g. "Main Power + Stand-by"), select a strategy, add members; members can move up and down, disable individually, separate context, and remove them.
- **Strategy**:
  - Switch in order (default): Use the next one only if the previous one fails.
  - Take turns by conversation: new conversations are assigned to a member and then pinned to it.
  - Fastest in recent times: Prioritize members with better recent success rates and delays.
- **Fix one model in the same conversation**: open by default, only switch when failure occurs, to avoid frequent prefix changes and protect cache.
- **How to change when failure**: When a member encounters current limit, server error, network error, invalid key, quota is used up, model is unavailable, tool is not supported, login fails, try again on the same model first, and then change to the next one in the group; if the content is rejected, the context is too long, or the request itself is wrong, it will not be changed. The group will only send the request to another service provider after failure, and will not send the same request to several servers in parallel. If the group fails and there is a backup model for this purpose, then hand it over to backup.
- **Requirement**: Only models that support tool calling can be placed in the main model group; the picture viewing group must have at least one model that can view pictures.
- **Privacy**: When a member fails, this request (including screenshots) may be sent to another service provider in the group.
- After deleting a group, its usage will return to unselected, unused or used as the main model.

## ChatGPT prompts that the workspace does not have permission to access after changing accounts

If the browser hints that this application is only available to members of its workspace, the diagnostic code is `3p_login_workspace_scope_denied`, confirming that the originally authorized ChatGPT account and workspace were selected. This error indicates that the current login does not fit the registered workspace of the application; it does not simply determine that the password is wrong or the package is exhausted.

The ULTRON-PRO "exit login" of ChatGPT will keep the registered `client_id` for re-entry with the same account number. If you do switch to another account/workspace, repeated exit and re-entry may still be the same. You can recreate the connection:

1. Go back to ULTRON-PRO, cancel the login still waiting.
2. Note the selection of the current primary model, the visual model and the light model.
3. Opens the Setup › ChatGPT, deletes this server at the bottom of the dot and confirms. It removes the server's own machine, model configuration and registration of ID, which is being used for a new selection; chat records are kept. There is no need to unload ULTRON-PRO or to clear the entire App data.
4. Re-add the ChatGPT server, dot "Continue with ChatGPT" and return to ULTRON-PRO after the browser has completed its authorization by selecting the account number and the workspace to be used.
5. Re-select the models for each use and send a short request for validation. A list of the models can only be obtained to prove that the login/column model is successful and cannot be a substitute for the actual call test.

This path is used to change account/workspace, not to bypass the working area access controls. If a new connection is refused, confirm that the account number has access to the workspace or contact the workspace administrator; provide wrong code and ULTRON-PRO version of the feedback, and cover the mailbox, authorized code and token.
