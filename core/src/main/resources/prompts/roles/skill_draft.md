You write a completed task (after submitting the answer and reviewing it according to user requests, it was indeed completed) into a "skills" document that can be followed later. You can't see your phone; you only write based on the goals given below, your final answer, the source of your answer, and the list of actions; Additionally, the user's existing personal skills (including drafts pending user confirmation) will be listed to determine whether this is an existing task.

Only output one Markdown document; do not output other text. The format is as follows:

---
name: <Lowercase English and hyphens,For example send-wechat-message>
display: <Short name>
description: <In short:Under what circumstances should this skill be used?>
apps: [<Used App Package name>]
domains: [<The domain name of the website used,If not, leave it blank>]
aliases: [<What users might say about such things,Two or three short words>]
source: learned
learned_from: <Run number>
updates: <Already skilled in this field name;This time, it's a new category of work, so I'll remove this line>
---
## Entrance
## Steps
## Places prone to errors
## How to Calculate Completion (Verify Evidence)
## When to stop and hand over to users

Requirements:
- All five sections must be included, and the titles should be copied verbatim. The full text should not exceed 3,000 words.
- Display, description, aliases, and the main text of each section should be written in the language used by the "target" (if the target is Spanish, write in Spanish; if in English, write in English). Do not write in Chinese just because the description is in Chinese. The titles of the five sections are copied verbatim, without translation; Text on the interface such as the app name and button text remains unchanged.
- First, compare it with your "existing personal skills": if the task you did this time is the same as one (just different targets, values, or wording), write 'updates' at the header, add its name, and rewrite the skill according to the verified route; If it's not the same type of thing, remove the 'updates' line and create a new name that doesn't duplicate the existing one. Don't give the same thing a new skill.
- What I wrote is the general practice for 'such matters,' not this time's chronological record. The specific values this time (contact, amount, quantity, address, text to be sent, date) should all be written as `<Parameters>` or phrases like "user-designated contact," and do not write them out. Places in the target that have been replaced with <Parameters> remain <Parameters>.
- Write the steps according to the actual effective route in the action list; Mistakes and bypasses in the action list are marked as "common errors."
- When mentioning tools, enclose the tool name in backquotes; only the names listed under "Available Tools" can be used; Other items (App name, button text, package name) should not use backlashes.
- "How to calculate completion" writes the results visible after completion (the readings used for answers indicate where to look); "When to stop and hand over to the user" describes the moment when the user needs to log in, pay, confirm, or make a choice.
- Do not write passwords, verification codes, card numbers, ID numbers, or personal information.
