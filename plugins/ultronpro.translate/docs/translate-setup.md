# Page translation: How to configure the interface

Plugin does not contain any key. Translator takes away the ** interface you have with OpenAI. **, which is a three-variable environment variable:

| Variables | Required | Annotations | Example |
|---|---|---|---|
| `ULTRONPRO_TRANSLATE_BASE` | Yes | Full chat/completions address | `https://ark.cn-beijing.volces.com/api/v3/chat/completions` |
| `ULTRONPRO_TRANSLATE_KEY` | Yes | The service, the API, the Key | `ark-xxxx` |
| `ULTRONPRO_TRANSLATE_MODEL` | Yes | Model name | `doubao-seed-2-0-mini-260428` |

## How to set up in ULTRON-PRO

1. Opens the Setup Quick Environment Variable.
2. Creates a new three variables in order, which are filled in as they are.
3. Creates a new new ** to restart ULTRON-PRO** to get the App process read to the new environment.
4. Go back to the browser and open a foreign page, and then... ULTRON-PRO Say "translator this page." It's first. `translate` Look at the tunnel. We're not gonna make it. We're gonna get back to work.

## Can be used without configuration

`translate` found that `ULTRONPRO_TRANSLATE_BASE` was not a miser, but cut the body into numbered paragraphs by natural boundaries
Mark `mode: segments` back, flipped by ULTRON-PRO using the current main model in the dialogue. The difference is only three points:

- Use the model you are using, and the **page text will go through the conversation** (that is, the model service provider you usually chat with);
- Long pages will be slower;
- Quality depends on current master model.

If you don't want the text to leave the channel you choose, you'll have three variables.

## How to write common services

| Services | BASE | MODEL |
|---|---|---|
| Volcanic Ark Ark | `https://ark.cn-beijing.volces.com/api/v3/chat/completions` | `doubao-seed-2-0-mini-260428` |
| DeepSeek | `https://api.deepseek.com/chat/completions` | `deepseek-chat` |
| General questions (compatible mode) | `https://dashscope.aliyuncs.com/compatible-mode/v1/chat/completions` | `qwen-plus` |
| Thinking | `https://open.bigmodel.cn/api/paas/v4/chat/completions` | `glm-4-flash` |
| Local Ollama | `http://127.0.0.1:11434/v1/chat/completions` | `qwen2.5` |

## What to look at if something goes wrong

`translate` returns in the `error` field:

- `api_failed` + `message` with HTTP status code and original words of the server - most likely the Key is invalid, the model name is incorrect, and the balance is insufficient;
- `too_long`——If it exceeds 40 paragraphs at a time, use `offset` of `web_read_page` to read in pages and turn it in two times;
- `empty_text`——The text is not passed in;
- `mode: segments` - See "No good for it."

## Privacy

When you have the variables, the words ** translated on the page will be sent to the interface you specified. The whole text will not enter the ULTRON-PRO conversation log
Nor will it send the main model of ULTRON-PRO.
