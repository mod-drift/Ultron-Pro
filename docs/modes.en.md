# Autonomous and Ask

[CREDIT Chinese](modes.md) | English

When ULTRON-PRO works for you, one switch decides which low-risk steps it checks with you first: "Autonomous mode" in the "While working" group under Settings › Phone control. It is **off by default (Ask first)**. Missing or corrupted settings also fall back to Ask.

| Mode | Behaviour |
|---|---|
| **Autonomous** (off by default) | Ordinary screen actions (tapping buttons, scrolling, typing ordinary text, opening pages) no longer ask step by step. Payments, calls, outward sends, deletions, app uninstall or data clearing, permission changes and tool-declared risk actions still require your approval. The gap between outward actions in a batch is still kept. |
| **Ask** (default) | Low-risk steps run as usual; mandatory actions show a confirmation card first. |

## Mandatory approvals

Whatever the switch says, these actions always need your explicit approval for that step:

- Payments, orders, transfers, and a confirmation while the page shows an amount to pay;
- Placing, answering and hanging up phone calls;
- Outward sends and submissions: messages, SMS, posts, forms, contacting people;
- Destructive actions: delete, clear, revoke, swipe to delete;
- Uninstalling an app, clearing app data, and modifying root commands;
- Granting or changing permissions and changing system settings;
- Tool-declared risk actions, and actions where the target cannot be determined.

The confirmation card says what will be done. You can approve just this once or decline; a free tool-declared risk action can also offer "Allow for this task", which stops asking for the same action on the same target for the rest of this task and expires when the task ends. Payments always ask every time. Things only you should do, such as payment passwords, logging in and verification codes, still hand over to you.

## Rules by source

- Changing the switch applies to all later tasks; a running task follows it from its next step, but mandatory approvals still ask.
- Group chats, tasks from a computer via CLI / MCP, and child tasks never do mandatory actions (`approval_unavailable`).
- Owner tasks from a chat channel or a scheduled trigger ask you in your channel; with no reachable channel the step is skipped and reported plainly, and the rest continues.
- An unattended phone task cannot ask you, so it skips mandatory actions.
- Whatever the switch says, tasks from a computer via CLI / MCP, tasks whose conversation contains notification text written by someone else, and evaluation runs that answer confirmations automatically always run in Ask.

You are responsible for actions you approve and for low-risk actions ULTRON-PRO runs for you in Autonomous mode. Check results for anything important; see the [disclaimer](disclaimer.en.md).
