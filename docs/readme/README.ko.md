<!-- translated-from: README.md @ 95cf18d43425 -->

<div align="center">

<img src="../media/logo.svg" alt="ULTRON-PRO Logo" width="112" height="112" />

# ULTRON-PRO

**Android용 자율 개인 AI 에이전트**

</div>

ULTRON-PRO는 백그라운드 가상 화면에서 앱을 조작하고, 휴대폰 데이터를 읽고 쓰며, 웹을 탐색하고, Linux 도구를 실행하고, 음성 및 AI 통화를 처리하며, CLI나 MCP로 컴퓨터와 연결합니다. 민감한 작업에는 항상 승인이 필요합니다.

## 개요

ULTRON-PRO는 Android용 자율 개인 AI 에이전트입니다. 앱 조작, 휴대폰 데이터 사용, 웹 탐색, Linux 도구 실행, 통화 처리, 컴퓨터 연결을 수행합니다.

## 작동 방식

모든 요청은 하나의 작업 파이프라인을 거칩니다. FrontDesk가 채팅과 음성 통화를 라우팅하고, TaskCenter가 실행을 대기열에 넣으며, AgentLoop가 모델을 호출하고 보호된 도구를 실행하며, Outbox가 결과를 안정적으로 전달합니다.

## 기능

주요 기능은 백그라운드 휴대폰 제어, 휴대폰 데이터 직접 사용, 내장 브라우저, Linux 샌드박스, 플로팅 캡슐, 음성 및 AI 통화, 미니 앱, 기억과 스킬, 예약 작업, 메시징 채널, 알림 요약, 모델 그룹, 내보내기입니다.

## 아키텍처

저장소는 core(순수 Kotlin 엔진), app(Android 호스트), companions(CLI, Feishu 커넥터, Tailscale, 자체 호스팅 릴레이), plugins, eval, tools, docs로 구성됩니다.

## 원격 액세스 및 컴패니언

Python CLI와 Agent Skill을 사용하며 USB, Wi-Fi/LAN, Tailscale 또는 자체 호스팅 Go 릴레이를 통해 MCP에 연결하고 Feishu 봇도 연결할 수 있습니다.

## 안전 및 검증

확인 모드에서는 위험한 단계 전에 확인합니다. 자율 모드에서도 결제, 통화, 외부 전송, 삭제, 앱 제거, 민감한 데이터 접근, 권한 변경에는 항상 승인이 필요합니다. 최종 답변은 출처 검증을 거칩니다.

## 요구 사항

채팅, 웹 탐색, 파일 작업에는 Android 10 이상이 필요합니다. 휴대폰 제어에는 Android 12 이상(Android 14 이상 권장)이 필요합니다. Linux 샌드박스와 오프라인 음성 인식에는 arm64-v8a가 필요하며, 모델은 도구 호출을 지원해야 합니다.

## 빌드 및 테스트

JDK 17, Android SDK Platform 36, Build Tools 35.0.0이 필요합니다. core 테스트, app 테스트, 디버그 빌드, tools/check.sh를 실행할 수 있습니다. 서명 릴리스 절차는 docs/dev/release.md에 있습니다.

## 디자인 및 아이덴티티

기본 디자인은 어두운 흑요석과 흑연 표면에 전기 청록색 강조색을 사용합니다. 앱 ID는 com.ultronpro.app이며 이전 설치는 제자리 업그레이드할 수 없습니다.

## 내장 지식 및 모델 제공자

아래 목록은 ./gradlew updateReadme가 소스에서 생성합니다. 앱에는 앱, 웹사이트, 스킬 지식이 내장되어 있고 여러 모델 제공자 프리셋과 사용자 지정 OpenAI 호환, Anthropic, Gemini, OpenAI Responses 엔드포인트를 지원합니다.

## 문서

사용자 가이드와 개발자 문서는 docs/에 있으며 아키텍처, 기능, MCP, CLI, 릴리스 정보를 다룹니다.

## 라이선스 및 저작자 표시

이 프로젝트는 Apache License 2.0으로 제공됩니다. LICENSE, NOTICE, licenses/THIRD_PARTY_NOTICES.md 및 동봉 구성 요소의 고지를 유지하세요.
