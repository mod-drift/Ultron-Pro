---
name: feishu
display: Flying Book Message
description: reads in flying books, returns, sends to groups or individuals; it also shows how the personal conversations that are being carried out by the computer connectors are handled
aliases:
apps: ["feishu"]
sites: ["feishu.cn"]
terms: ["Fly Book", "Call," "Punished," "Et," "Readed", "Logs Documents", "Conconnector"]
---

## When to use

Users use this skill when they read, find, return, send a message to a group or individual. Users use this skill when they say "send messages" but call them, and use them here; they use this App skill when they call other Apps.

## Entrance

- The Feishu App on your mobile phone can be opened using existing mobile operating tools, just like other apps.
- The private message transferred from the Feishu connector on the computer is a normal task and is processed according to the task text; the connector is responsible for sending the final reply back to Feishu.

## Steps

1. ** to talk to **: Targets are found by group name, annotated name or recent news; when the same group and individuals are in high numbers, open the information check header, member or e-mail box, and do not make any mistakes.
2. ** reads **: Opens the session to read the text and flips it up when necessary; notes the sender, time, whether @ has you, whether attachments or cloud documents are linked. Not read according to the list red point.
3. ** draft **: Write as intended. Users only give the manuscripts; users send them when they want to, and do so without asking again.
4. ** sends **: Enter the text to the right session; the @ selector for the group conversations that needs @ people using flying books does not hit a string that looks like a name.
5. ** checks **: The bubble that was found in the message after it was sent, confirming that there was no red exclamation sign or "failure to send." The group also looks at the right group.

## The unique place of Feishu

- The input box for group conversations and monochambers differs: the @ for group conversations, the talking and the quotes are all above the input box, and confirmation is given whether the current "Reaction to a Article" or "New Messages" are available.
- The word "read" represents only the other party, and does not mean that it has replied; do not take the read state as evidence.
- After opening the cloud document link, you will see another set of interfaces. When reading the document content, do not regard it as the chat text.
- A prompt will be left after the message is withdrawn. The preview before the withdrawal cannot be regarded as the still existing message.

## Private chat transferred from computer connector

- The text of such tasks is derived from a computer's flybook connector.
- When there is no explicit reply, do not claim that "a flyer has been sent"; it can be said that "the answer is written, the connector will be sent back".
- Do not write webhook, token, or App Secret in replies, logs, or tool parameters.

## How to calculate it (verify evidence)

Read: The points and the time are from the body of the session that is opened. Send: The message is available in the session, the recipient is in the / group and the content. The connector is transferred to the task: reply to the content and does not create the message.

## When to stop and hand it over to the user

The user is stopped when login, sweep, entering a authentication code or the recipient of the same name / has more than one possible choice.
