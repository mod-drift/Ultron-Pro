---
name: skill-authoring
display: Write skills
description: (It's a regular practice to do things like that.)Time:
aliases: ["Skill-authoring"]
terms: []
---
## When?

- ,Answer first.,
- The skills are the kind of thing to do later.,,
- Only one who can write skills. `skill_save`,Tell the user it's not gonna be saved.,

## Let's check if there's any.

1. Use `skill_search`
2. I have a personal skill.(personal)That's what it is.:Use `skill_read` Read full text,Change it on its basis., version
3. Only built-in skills match.:,Another name is written as your skills.,

## Let's get this straight.

The user gave only one vague word.()Time,First `ask_user` Ask one or two of the most influential things.:Where? App ,,

## How?

The whole is a document:Five bars on the head.,Title written.,The full text is not greater 4000

```
---
name: order-coffee
display: Coffee.
description: Users will order a coffee to take out or to take them to their own.
aliases: ["[\"Coffee.\"", "Get a cup of coffee."]
---
## The entrance.
## Steps
## It's a place where you can make mistakes.
## How do you get it done?
## When to stop, give it to the user.
```

- name ,Tell me what it is.;display
- description ,Write in what the user might say. aliases:
- Where do you start?(Which one? App);Step-by-step numbered sentences,One step at a time.,,
- Every time something changes.(Name, amount, address, text to be sent)Written `<Parameters>` or "User-assigned Contacts",Don't write dead.
- It's a bit of a mistake to write the wrong point and the way around.;How do you figure it out? Where can you see it when you're done?;
- Inverted numbers are used only for toolnames,App
- I'll be quick.:The model will not be written.,

## Skills for importing elsewhere

- User gave links(GitHub SKILL.mdzip,or `owner/repo`):Use `skill_import`,source (), › ,;,Ask the users which ones to bring. skills
-  › Skills › ,
- , ULTRON-PRO :I'm just gonna change it to the top.,Use `skill_save` ,Get rid of something that has nothing to do with this place.(),

## Save and tell users

1. Use `skill_save` Save:markdown It's the whole document.,quote
2. Result ok :, › ,
3. And then it went down again, for whatever reason.;,
4. : › ;If you want to change your name, you can save another one by your new name.,

## How do you get it done?

`skill_save` Back ok,The name is the one that was saved.;,
