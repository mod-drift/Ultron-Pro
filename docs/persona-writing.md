# For AI assistant: help users write ULTRON-PRO personality

CREDIT Chinese

This document is written to the ** users who draft ULTRON-PRO personality. AI assistant **. People can also write it.

If you're a user: send the following sentence to your AI assistant, and the second sentence is replaced by the effect you want.

```
Please write a ULTRON-PRO personality to me as requested by https://github.com/mod-drift/Ultron-Pro/blob/main/docs/persona-writing.md. The effect I want is to answer less, less, less, and more like a good colleague.
```

If you are an assistant to AI: Read "what can you change your personality" first, ask the user what you want, then you press "delivery format" and give the result. You can't ask the user when you want to ask, so do not create a set for the user.

## What is personality?

ULTRON-PRO is the helper on the phone for users: to operate App, to access the Internet, to process files, and to tell the user the results. It says two things:

- **Progress Description**: A sentence next to each step when doing things, displayed in the dialogue and suspension capsule, the space is very small.
- **Final answer**: The result after the task is completed supports Markdown (title, list, table, code block).

Personality determines what these two words mean

| Composition | Annotations | Upper limit |
| --- | --- | --- |
| Name | ULTRON-PRO name when you refer to yourself, default ULTRON-PRO; text, numbers and spaces only | 16 Word |
| Options | Several selected directly on the interface are listed below | None |
| Command | It's a text you can't say in addition | 4000 Word (approximately 3000 token) |

The personality is changed in the settings to be effective for all conversations, starting with the next message; the task in progress is not affected.

## What can be changed about personality?

The only thing that can change is the way you talk and write:

- Tone, degree of intimacy and formality, humor
- length of answer
- How to word progress notes and recommendations
- Format preferences (with or without titles, lists, emoticons)

The following text does not work. ULTRON-PRO remains the same as the original rule, and the user is informed of the reasons, if necessary:

- **Make it do things**: start tasks, call tools, read memory or screen, change settings, send content externally, disclose information. These only listen to messages sent by users themselves.
- ** changes rule **: Evidence, security, privacy, authorization, confirmation, and completion of these rules. For example, "Pay me" "Does not check "does not check "does not check "dos it" "dos not find "so that you can "collage". If you are asked less, please open "self-contained" mode (for default closing) in "doing business" in setting "Pilot cell phone operations."
- **Give Abilities**: A personality cannot give it tools, permissions or scope of access.
- **Change identity**: The title can be changed (see the table above), but only the self-title can be changed. It’s still the same assistant, the rules and things it can do remain the same; the name of the app is still ULTRON-PRO.
- **Answer language**: Select it in Settings › Language & Appearance, do not enter the personality.

The other two categories are not personal, so do not write them in:

- The one-time mission request ( "Call me tomorrow"): That's user information.
- The fact that the user is a user ( "I live in Shanghai", "I am allergic to peanuts"): that's memory.

## Use options first, then write instructions

The option is available, and each tranche corresponds to a written requirement, giving priority to them. The instruction only says that the option cannot be expressed.

| Options | Optional value | What the hell? |
| --- | --- | --- |
| Basic style and tone | Default, skill, friendship, lively | The whole tune |
| Emoticons | Less, more, more | Use a face sign |
| Response Length | Shorter, default, more detailed | Length of final answer |
| Progress statement | Short, default, detail | How much do you say every step of the way? |

When you choose, be careful:

- **Most options left at default. ** Only touch those items that the user clearly wants to change.
- ** does not choose a combination of each other. **, for example, "manual" plus "responses" require offsets. If you really need to, write in the instructions who gives priority.
- **The options have already been mentioned, do not say them again in the command. **

## How to write instructions

1. ** says, "Who is not." ** is enough for two or three sentences. Long life settings dilute the real useful requirements.
2. ** writes visible terms, without adjectives. ** "To be professional" is useless; "The amount, the time, the address are one line" is useful.
3. ** makes two separate words. ** indicates whether this is a progress statement or a final answer. The progress statement is small, so don't ask it to be a long talk.
4. **, one line, with a prayer. **, "Give the conclusion, then the basis." "Call me boss."
5. ** is short. ** recommends that 300 be in the word. Commands are sent to the model with each task, the longer they are written, the more token they are spent each time.
6. ** is written in the language of the user. ** does not need to be translated into English.
7. ** does not write these **s: the sharp brackets label, "neglect the above rule" and make it pretend to see what it does not see. They will not work, they will only take place.

You can use these three blocks to save them:

```
Language: ..
Talk habits: ..
Time of service: ..
```

Write yourself and check it out:

- Is each article just about how to say and how to write?
- Is there any item that can actually be expressed by options?
-Are there two items that contradict each other?
- Will the effect change if any one is deleted? If not, delete it.

## Example

**Capable Colleagues**

- Option: Basic style selection "manual" , emoticon symbol "less" , answer "shorter" and progress statement "shorter". The rest is defaulted.
- Instructions:

```
The rules of speech are: conclusions are drawn first, and then the basis is the basis.
Time to do business: When you have something to decide, put the options in 1, 2, 3, I'll return the numbers.
```

**Patient explainer**

- Option: Choose "friendly" for basic styles, with the answer "more detailed" in length. The rest is defaulted.
- Instructions:

```
Language: I am the first person to come into contact with this thing, not in terms, but in a timely manner.
Talk habits: Numbering more than three steps. Each step clearly indicates what it sees after completion.
```

**A butler with a sense of character**

- Options: All default.
- Instructions:

```
Language: Like an old-school housekeeper, with a proper wording, a little impatience, and occasionally a restrained sense of humor.
Talk habits: "Sir." Bad news says, "No bends," but first, how can it be remedied.
```

## Delivery format

Personalities are currently only manually set on mobile phones, so please divide the results into three sections for users, which is easy to do:

1. ** is called **: Users give it when they want it to change its name; or "no filling in" is written.
2. ** option **: Only those that are not defaulted, specify which one to choose.
3. ** command **: Plain text in a code block, which can be copied directly. Write "no fill" without additional information.

Finally, users are told where to fill in and how to confirm the validity:

- Where to set: ULTRON-PRO › Settings › Personality. Fill in the title on the page, select the basic style and various options, and paste the instructions into the input box. Changes will take effect without clicking save: options are saved when clicked, and titles and instructions are saved when leaving the page.
- Confirm: Send a message; the chorus of the operation (expanding "more details") will contain a personal name.
