---
name: skill-authoring
display: Write skills
description: When users want to create, import, or modify a skill (a fixed method for doing a certain task), they use: how to write, how to check for plagiarism, how to save
aliases: ["Create skills", "Create new skills", "Write down a skill", "Preserve skills", "Import skills", "Change skills", "skill"]
terms: ["Skills", "Method", "Process", "Steps", "Template", "This will be done in the future", "Stored skills", "Import", "Rewrite"]
---
## When to write

- Write this when the user clearly wants to "create a skill," "save this practice," "import this section as a skill," or "modify a certain skill." Just talk about the method or ask if it can be done. Answer first, don't keep it yourself.
- Skills are written about how to do things later, not one-time facts or preferences. "I don't eat cilantro" is memory, not a skill.
- Only `skill_save` can write down skills. If you don't have this tool on hand, just tell the user you can't save this time, don't say it's already saved.

## First, check if there is one

1. Use `skill_search` to look up this kind of thing once as described in the way.
2. A personal skill is exactly like this: reading the entire text with `skill_read`, modifying it based on it, retaining its name and the version you read. Don't start over the same kind of thing.
3. Only built-in skills match: built-in skills cannot be changed. When users want different approaches, they can name themselves as their skills and tell them which one they will follow in the future.

## Explain clearly before writing

When a user only gives a vague sentence ('Help me build a coffee order' skill), first use `ask_user` to clarify one or two points that most influence the approach: which app or website to use, which step to stop, and whether there are fixed requirements. Confirm the key points to save in several rows for the user before saving them. If the user has clearly explained the method or posted the full content, there is no need to ask further.

## How to write

The entire document is a document: the header adds five sections, the title is written as is, and the entire text should not exceed 4,000 words.

```
---
name: order-coffee
display: Order coffee
description: Users order a cup of coffee for delivery or self-pickup
aliases: ["Order coffee", "Buy a cup of coffee"]
---
## Entrance
## Steps
## Places prone to error
## How is it considered successful?
## When to stop and hand over to users
```

- 'name' uses lowercase English letters, numbers, and hyphens to clearly indicate what kind of thing it is; display is a short Chinese name.
- Description: Write 'When will it be used' in one sentence, and include the user's possible statements in the aliases: Whether it will be used in the future depends entirely on these two points.
- Write where the entry entry starts (which app, website, or search); Write a short sentence with a numbered step, one action per step, write the button or page name, but not the coordinates.
- Write the changes each time (name, amount, address, text to send) as `<Parameters>` or "User-Specified Contact," without writing it in a dead box.
- Write about points prone to errors and ways to avoid them; How to calculate and write, and where can you see the results after completion? When to stop writing moments that require users to log in, pay, confirm, or make choices.
- Backticks should only be used to enclose tool names; App names and button text should not use backlashes. Do not write passwords, verification codes, card numbers, or other people's private information.
- Better to shorten than to length: If the model knows how to do it, don't write about it; just write about the unique practices and pitfalls of this kind of thing.

## Import skills from elsewhere

- The user provides a link (GitHub repository or directory, SKILL.md, zip, or `owner/repo`): use `skill_import`,source to copy the link written by the user. It is saved as-is (along with scripts and reference files), placed in "Settings › Skills," and started testing directly. The results tell users that they have been added and can be disabled or deleted one by one there; Don't rewrite it yourself. Skills in the repository often show results, and users ask which ones to bring and adjust again.
- Users can also paste links, select files, or folders themselves in "Settings › Skills › Import Skills" and tell them this is the right path.
- The user posted a note, process, or explicitly asked you to "rewrite it as a ULTRON-PRO skill": then rewrite it in the above format and save it in `skill_save`. Keep the method itself, remove anything unrelated (commands from other apps, tools you can't use on your phone), and add one or two sentences to the original meaning for missing sections. Do not bring in accounts or passwords from the original text.

## Save and Tell Users

1. Save with `skill_save`: markdown is the entire document. Quotes copy the user's original instructions for creating or modifying the skill this time.
2. Only if the result is OK is it considered saved. Based on the results, tell the user what the skill is called, whether it was newly created or modified, and you can see it in "Settings › Skills." Next time you encounter this kind of thing, you will try it first.
3. If the result fails, change it according to the reason and save it again; If it still doesn't work, honestly say you haven't saved it or why, and don't say it's already built.
4. Renaming or deleting can't be done here: please delete the old one in "Settings › Skills"; If you want to change the name, save a new copy under the new name, and then ask the user to delete the old one.

## How to Calculate Success

`skill_save` Return OK, the name in the result is the one you want to save; The answer says the name, create or modify, and the result is consistent.
