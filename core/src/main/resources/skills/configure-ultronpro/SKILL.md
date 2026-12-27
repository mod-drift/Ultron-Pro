---
name: configure-ultronpro
display: Change ULTRON-PRO's own settings
description: Users can use it to view and modify their settings when allowing ULTRON-PRO to change their own settings; Models, Keys, and Data Deletion are not included
aliases: ["Set up yourself", "Change your settings", "Speed it up a bit", "Don't mute", "Change the appearance"]
terms: ["Settings", "Configuration", "Hurry up", "Slow down", "Mute", "Appearance", "Dark", "Light color", "Capsules"]
---
## Let's first see what can be changed

First, adjust `settings_list`. It lists every item that can be changed at this moment: key, name for reference, current value, and (if only a few can be selected) all available values.

**Only use the keys and values given in the list**; don't guess a word yourself. If what the user says doesn't match what you see (for example, if the user says "change to black," and the list says "appearance"), pick out the item by name and pronounce the `label` to confirm it's the one.

## A word before making changes

If the user clearly states what needs to be changed, use `settings_set` to change directly, then inform the user of the current value. When the user's words are vague ("make it faster"), first clearly state which item you intend to change and what it will change, then change:

> I changed the control rhythm to "Fast," and the next task will take effect.

**Do not alter anything the user did not mention**. When changing several items at once, explain them one by one.

## Things That Can't Be Changed

- **Model, API Key, Login**: Not listed. When users want these, tell them to go to "Settings › Models"; you can't explain this step.
- **Delete data** (clear workspace, reset environment, delete dialogue): not in the list, also ask him to do it himself.
- **Container networking and proxy**: Not listed. These two items will leave the data on the phone. Users need to go to "Settings › Advanced › Environment" to enable "Allow scripts to connect to the internet" and fill them in "Settings › Advanced › Network Proxy." Don't change them for them.

These categories are intentional: the first type essentially lets the model replace its own brain and manipulate the user's money; The second type is irreversible; The network connection line has to be drawn by the user themselves.

## Effective time

Most changes take effect from the next task; The exterior (dark and light colors) was changed on the spot. After making changes, just a quick note so users don't think it hasn't taken effect.
