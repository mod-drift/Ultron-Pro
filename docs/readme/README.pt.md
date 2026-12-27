<!-- translated-from: README.md @ 95cf18d43425 -->

<div align="center">

<img src="../media/logo.svg" alt="ULTRON-PRO Logo" width="112" height="112" />

# ULTRON-PRO

**Um agente pessoal de IA autônomo para Android**

</div>

O ULTRON-PRO opera aplicativos em uma tela virtual em segundo plano, usa os dados do telefone, navega na web, executa ferramentas Linux, trata chamadas e conecta-se ao computador via CLI ou MCP. Etapas sensíveis sempre exigem sua aprovação.

## Visão geral

O ULTRON-PRO é um agente pessoal de IA autônomo para Android. Ele controla aplicativos, usa dados do telefone, navega na web, executa ferramentas Linux, atende chamadas e conecta-se a computadores.

## Como funciona

Todas as solicitações passam por um único fluxo de tarefas: o FrontDesk encaminha chat e chamadas de voz, o TaskCenter enfileira execuções, o AgentLoop chama o modelo e executa ferramentas protegidas, e o Outbox entrega os resultados.

## Recursos

Inclui controle do telefone em segundo plano, acesso direto aos dados do telefone, navegador integrado, sandbox Linux, cápsula flutuante, chamadas de voz e de IA, miniaplicativos, memória e habilidades, tarefas agendadas, canais de mensagens, resumos de notificações, grupos de modelos e exportação.

## Arquitetura

O repositório é dividido em core (mecanismo Kotlin puro), app (host Android), companions (CLI, conector Feishu, Tailscale e relay próprio), plugins, eval, tools e docs.

## Acesso remoto e complementos

Use a CLI em Python e a Skill para agentes, MCP via USB, Wi-Fi/LAN, Tailscale ou um relay Go próprio, e o conector Feishu.

## Segurança e verificação

O modo Perguntar confirma etapas de risco. O modo Autônomo dispensa avisos rotineiros, mas pagamentos, chamadas, envios externos, exclusões, desinstalações, dados sensíveis e alterações de permissão sempre exigem aprovação. As respostas finais passam por verificação.

## Requisitos

Chat, navegação e arquivos exigem Android 10 ou superior; controle do telefone exige Android 12 ou superior (recomendado 14 ou superior); sandbox Linux e reconhecimento de voz offline exigem arm64-v8a; o modelo precisa suportar chamadas de ferramentas.

## Compilação e testes

Requer JDK 17, Android SDK Platform 36 e Build Tools 35.0.0. Execute os testes de core e app, a compilação de depuração e tools/check.sh. A assinatura de versão está em docs/dev/release.md.

## Design e identidade

O design usa superfícies escuras de obsidiana e grafite com destaques ciano elétrico. O ID do aplicativo é com.ultronpro.app; uma instalação anterior não pode ser atualizada no local.

## Conhecimento integrado e provedores de modelos

As listas abaixo são geradas por ./gradlew updateReadme a partir do código-fonte. O aplicativo inclui conhecimento de apps, sites e habilidades e suporta muitos provedores predefinidos e endpoints personalizados compatíveis com OpenAI, Anthropic, Gemini e OpenAI Responses.

## Documentação

Os guias do usuário e a documentação de desenvolvimento ficam em docs/, incluindo arquitetura, recursos, MCP, CLI e lançamento.

## Licença e atribuição

O projeto usa a Licença Apache 2.0. Preserve LICENSE, NOTICE, licenses/THIRD_PARTY_NOTICES.md e os avisos dos componentes incluídos.
