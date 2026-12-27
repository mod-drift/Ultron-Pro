<!-- translated-from: README.md @ 95cf18d43425 -->

<div align="center">

<img src="../media/logo.svg" alt="ULTRON-PRO Logo" width="112" height="112" />

# ULTRON-PRO

**專為 Android 打造的自主個人 AI 助手**

</div>

ULTRON-PRO 能在背景虛擬螢幕上操作 App、讀寫手機資料、瀏覽網頁、執行 Linux 工具、處理語音與 AI 電話，並可透過 CLI 或 MCP 連接電腦。敏感操作始終需要你的核准。

## 概覽

ULTRON-PRO 是專為 Android 打造的自主個人 AI 助手。它能操作 App、使用手機資料、瀏覽網頁、執行 Linux 工具、處理電話，並連接電腦用戶端。

## 運作方式

每個請求都進入同一條任務管線：FrontDesk 分派對話與語音通話，TaskCenter 排隊執行，AgentLoop 呼叫模型並執行受保護的工具，Outbox 可靠地交付結果。

## 功能

主要功能包括背景手機控制、直接讀取手機資料、內建瀏覽器、Linux 沙箱、懸浮膠囊、語音與 AI 電話、小應用、記憶與技能、排程任務、訊息頻道、通知摘要、模型群組和匯出。

## 架構

倉庫分為 core（純 Kotlin 引擎）、app（Android 宿主）、companions（CLI、飛書連接器、Tailscale 與自建中繼）、plugins、eval、tools 與 docs。

## 遠端存取與隨附工具

可使用 Python CLI 與 Agent Skill，透過 USB、Wi-Fi/區域網路、Tailscale 或自建 Go 中繼接入 MCP，並可連接飛書機器人。

## 安全與驗證

詢問模式會在風險步驟前確認。自主模式跳過日常提示，但付款、電話、對外傳送、刪除、應用程式解除安裝、敏感資料存取和權限變更始終需要核准。最終回答會經過來源驗證。

## 系統需求

聊天、瀏覽網頁和檔案任務需要 Android 10 或更新版本；手機控制需要 Android 12 或更新版本（建議 Android 14+）；Linux 沙箱與離線語音辨識需要 arm64-v8a；語言模型需支援工具呼叫。

## 建置與測試

需要 JDK 17、Android SDK Platform 36 和 Build Tools 35.0.0。可執行 core 測試、app 測試、偵錯建置和 tools/check.sh。簽署發佈步驟見 docs/dev/release.md。

## 設計與標識

介面預設使用深色黑曜石與石墨表面搭配電光青強調色。應用程式 ID 為 com.ultronpro.app；舊版本無法原地升級，需重新設定或匯入資料。

## 內建知識與模型供應商

下方清單由 ./gradlew updateReadme 依原始碼產生。應用程式內建 App、網站和技能知識，並支援多種模型供應商預設以及自訂 OpenAI 相容、Anthropic、Gemini 和 OpenAI Responses 介面。

## 文件

使用者指南與開發文件位於 docs/，包括架構、功能、MCP、CLI 和發佈說明。

## 授權與署名

本專案採用 Apache License 2.0。請保留 LICENSE、NOTICE、licenses/THIRD_PARTY_NOTICES.md 以及各隨附程式的聲明。
