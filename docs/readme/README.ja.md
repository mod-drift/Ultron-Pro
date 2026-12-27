<!-- translated-from: README.md @ 95cf18d43425 -->

<div align="center">

<img src="../media/logo.svg" alt="ULTRON-PRO Logo" width="112" height="112" />

# ULTRON-PRO

**Android 向けの自律型パーソナル AI エージェント**

</div>

ULTRON-PRO はバックグラウンドの仮想ディスプレイでアプリを操作し、スマートフォンのデータを読み書きし、Web を閲覧し、Linux ツールを実行し、音声と AI 通話を処理し、CLI や MCP でパソコンと接続します。重要な操作には常に承認が必要です。

## 概要

ULTRON-PRO は Android 向けの自律型パーソナル AI エージェントです。アプリの操作、スマートフォンデータの利用、Web 閲覧、Linux ツール、通話、パソコンとの連携を行います。

## 仕組み

すべてのリクエストは共通のタスクパイプラインを通ります。FrontDesk がチャットと音声通話を振り分け、TaskCenter が実行を待ち行列に入れ、AgentLoop がモデルを呼び出して保護されたツールを実行し、Outbox が結果を確実に届けます。

## 機能

主な機能は、バックグラウンドのスマートフォン操作、スマートフォンデータの直接利用、組み込みブラウザー、Linux サンドボックス、フローティングカプセル、音声と AI 通話、ミニアプリ、記憶とスキル、スケジュールタスク、メッセージングチャネル、通知ダイジェスト、モデルグループ、エクスポートです。

## アーキテクチャ

リポジトリは core（純粋な Kotlin エンジン）、app（Android ホスト）、companions（CLI、Feishu コネクター、Tailscale、セルフホストリレー）、plugins、eval、tools、docs で構成されます。

## リモートアクセスとコンパニオン

Python CLI と Agent Skill を使い、USB、Wi-Fi/LAN、Tailscale、またはセルフホストの Go リレー経由で MCP に接続できます。Feishu コネクターも利用できます。

## 安全性と検証

確認モードでは危険な操作の前に確認します。自律モードでも、支払い、通話、外部送信、削除、アンインストール、機密データへのアクセス、権限変更には常に承認が必要です。最終回答は出典の検証を受けます。

## 動作要件

チャットと Web 閲覧には Android 10 以上、スマートフォン操作には Android 12 以上（Android 14 以上を推奨）、Linux サンドボックスとオフライン音声認識には arm64-v8a が必要です。モデルはツール呼び出しに対応している必要があります。

## ビルドとテスト

JDK 17、Android SDK Platform 36、Build Tools 35.0.0 が必要です。core テスト、app テスト、デバッグビルド、tools/check.sh を実行できます。リリース署名の手順は docs/dev/release.md にあります。

## デザインとアイデンティティ

既定のデザインはダークな黒曜石とグラファイトの面に電光シアンのアクセントです。アプリ ID は com.ultronpro.app で、以前のインストールはそのままアップグレードできません。

## 組み込み知識とモデルプロバイダー

下の一覧は ./gradlew updateReadme がソースから生成します。アプリにはアプリ、Web サイト、スキルの知識が組み込まれ、多くのプロバイダープリセットと、独自の OpenAI 互換、Anthropic、Gemini、OpenAI Responses エンドポイントに対応します。

## ドキュメント

ユーザーガイドと開発者向けドキュメントは docs/ にあります。アーキテクチャ、機能、MCP、CLI、リリース情報を含みます。

## ライセンスと帰属

本プロジェクトは Apache License 2.0 で提供されます。LICENSE、NOTICE、licenses/THIRD_PARTY_NOTICES.md、および同梱コンポーネントの通知を保持してください。
