<!-- translated-from: README.md @ 95cf18d43425 -->

<div align="center">

<img src="../media/logo.svg" alt="ULTRON-PRO Logo" width="112" height="112" />

# ULTRON-PRO

**面向 Android 的自主个人 AI 助手**

</div>

ULTRON-PRO 能在后台虚拟屏幕上操作 App、读写手机数据、浏览网页、运行 Linux 工具、处理语音和 AI 电话，并可通过 CLI 或 MCP 连接电脑。敏感操作始终需要你的批准。

## 概览

ULTRON-PRO 是一个面向 Android 的自主个人 AI 助手。它会操作 App、使用手机数据、浏览网页、运行 Linux 工具、处理电话，并连接电脑客户端。

## 工作方式

每个请求都进入同一条任务管线：FrontDesk 分派对话与语音通话，TaskCenter 排队运行，AgentLoop 调用模型并执行受保护的工具有，Outbox 可靠地交付结果。

## 功能

主要功能包括后台手机控制、直接读取手机数据、内置浏览器、Linux 沙箱、悬浮胶囊、语音与 AI 电话、小应用、记忆与技能、定时任务、消息渠道、通知摘要、模型组和导出。

## 架构

仓库分为 core（纯 Kotlin 引擎）、app（Android 宿主）、companions（CLI、飞书连接器、Tailscale 和自建中继）、plugins、eval、tools 与 docs。

## 远程访问与配套工具

可使用 Python CLI 与 Agent Skill，通过 USB、Wi-Fi/局域网、Tailscale 或自建 Go 中继接入 MCP，并可连接飞书机器人。

## 安全与验证

询问模式会在风险步骤前确认。自主模式跳过日常提示，但支付、电话、对外发送、删除、应用卸载、敏感数据访问和权限变更始终需要批准。最终回答会经过来源验证。

## 系统要求

聊天、浏览网页和文件任务需要 Android 10 或更高版本；手机控制需要 Android 12 或更高版本（推荐 Android 14+）；Linux 沙箱和离线语音识别需要 arm64-v8a；语言模型需支持工具调用。

## 构建与测试

需要 JDK 17、Android SDK Platform 36 和 Build Tools 35.0.0。可运行 core 测试、app 测试、调试构建和 tools/check.sh。签名发布步骤见 docs/dev/release.md。

## 设计与标识

界面默认使用深色黑曜石与石墨表面搭配电光青强调色。应用 ID 为 com.ultronpro.app；旧版本无法原地升级，需要重新配置或导入数据。

## 内置知识与模型服务商

<!-- generated:knowledge:start -->
<!-- 这一段由 ./gradlew updateReadme 生成，不要手改 -->
| 类别 | 内置 |
|---|---|
| **App** | Alibaba、Alipay、Amazon、Android settings、Baidu、The Hundred Families are called 'Baijia'、Bilibili、BOSS Zhipin、ChatGPT、Chrome、Obtained、Dianping、Discord、TikTok、A letter was sent by air、GitHub、Gmail、Google Calendar、Google Maps、Instagram、JD.com、Immediately、Quick、LinkedIn、Meituan、Meituan Waimai、Netflix、Pinduoduo、QQ、QQ Mailbox、QQ Music、Reddit、Slack、Spotify、Taobao、Telegram、TikTok、Today's Headlines、Uber、Uber Eats、WeChat、Weibo、WhatsApp、X、Idle fish、Little black box、Xiaohongshu、YouTube、Zhihu |
| **网站** | Railway 12306、1688、Amazon、Search on Baidu、Bilibili、Google Calendar、Ctrip travel、Dianping、Douban、TikTok、GitHub、Instagram、JD.com、Gmail、Google Maps、Meituan、Taobao、Telegram、Baidu Tieba、Baidu trending search、Weibo、Sogou WeChat、WhatsApp、Xiaohongshu、The cosmos、QQ Music、YouTube、Zhihu、BOSS Zhipin |
| **通用做法**（技能） | The app comes with built-in functions、Change ULTRON-PRO's own settings、Organize the content into text、Processing PDF documents、Find out one thing、Messages and mail、Make small apps、Write skills |
<!-- generated:knowledge:end -->

<!-- generated:providers:start -->
<!-- 这一段由 ./gradlew updateReadme 生成，不要手改 -->
内置 DeepSeek、Qwen、Alibaba Cloud Bailian Token Plan、Kimi、Zhipu、Zhipu Coding Plan、SiliconFlow、Volcengine Ark、Volcengine Ark Coding Plan、Volcengine Ark Agent Plan、MiniMax、StepFun、Tencent Hunyuan、Baidu Qianfan、OpenRouter、OpenCode Go、Anthropic、Gemini、OpenAI、xAI、Mistral、Groq、Cloudflare Workers AI、Ollama、LM Studio 等服务商预设；其他服务商选「自定义」，OpenAI 兼容、Anthropic、Gemini、OpenAI Responses 接口都能接。
<!-- generated:providers:end -->

下方清单由 ./gradlew updateReadme 根据源码生成。应用内置 App、网站和技能知识，并支持多种模型服务商预设以及自定义 OpenAI 兼容、Anthropic、Gemini 和 OpenAI Responses 接口。

## 文档

用户指南与开发文档位于 docs/，包括架构、功能、MCP、CLI 和发布说明。

## 许可证与署名

本项目采用 Apache License 2.0。请保留 LICENSE、NOTICE、licenses/THIRD_PARTY_NOTICES.md 以及各配套程序的声明。
