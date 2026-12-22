# Plug-in example

Both examples are given in the Flying Book, which corresponds to two types of plugin system:

| Contents | Form | What can I do now? | Dependency |
|---|---|---|---|
| [`com.example.feishu/`](com.example.feishu/) | capability pack (Capacity Pack) | `manifest.json` is a purely skilled plugin that can be installed directly; `manifest.full.json` added a webhook tool, which is old shape and is not available (see below) | Skills; tools |
| [`com.example.feishu-connector/`](com.example.feishu-connector/) | connector (external connector) | Only a manifest shape sample showing the installation guidance for / command / status field; no App in code, App not accept `kind: "connector"` now | — |

## Relationship with the official Feishu connector

Official book connectors run on computers (`ultronpro-feishu` /T2KT) to convert the book into a ULTRON-PRO mission and send back the results. As required, it belongs to `kind: "connector"`, ** does not move the code into App**.

`com.example.feishu/` is another route: a capacity package loaded in App, which provides flying book skills and selects a custom robot to send a direct message to webhook. Both can be added to:

- Private chat messages are received through the computer connector;
- The webhook tool in the "proactive" capability kit is regularly reminded and the group is informed
- Read and reply to messages using the Feishu App or connector on your phone.

## Install skill version

1. Generate zip:

   ```bash
   python plugins/examples/com.example.feishu/build.py
   ```

   The product is in `plugins/examples/com.example.feishu/dist/com.example.feishu-skill-0.1.0.zip`.

2. Opens the Settings for Advanced Plugin Plugin in App. Select this zip plugin.
3. When enabled, `skill_search` can find `com.example.feishu/feishu`, `skill_read` can read and the main text will be marked with "third party plugin skills".

## Tool version

App has supported plugin-loading tools (official plugin KK0KL is a tool plugin that can be installed. `build.py` is also a form of `com.example.feishu-full-0.2.0.zip` that is created at the same time, and is also written earlier. Current verifications reject: tool scripts must be `.sh` (`script_not_sh`, for example `send.py`), with only `run-scripts`, `rewrite-prompt` (`invalid_permission`, for example `sandbox.run`, `network`). To be able to load, replace scripts with `.sh`, with permission to `run-scripts`, using the `ultronpro.translate` writing method.

## connector sample

`installDocs`/`command`/`statusApi`KTK from the shape of the plan. The official flybook connection is already in the warehouse ([`companions/ultronpro-feishu`](../../companions/ultronpro-feishu/), LD1KL), taking the computer to the `/api/v1` without plugins. The checker accepts `kind: "capability"` only, so this example cannot be installed and only used for shape reference.

## Security Agreement

- Neither skills nor tools can change App global settings, model/Key, personal skills or other plug-in data.
- webhook, secret should not be written to logs or conversations; sample tools read from parameters.
- Example: Only the official robotic domain name of the flybook is called; scripts do not retest and follow random jumps.
