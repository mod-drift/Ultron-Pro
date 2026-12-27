<!-- translated-from: README.md @ 95cf18d43425 -->

<div align="center">

<img src="../media/logo.svg" alt="ULTRON-PRO Logo" width="112" height="112" />

# ULTRON-PRO

**Un agente personal de IA autónomo para Android**

</div>

ULTRON-PRO opera aplicaciones en una pantalla virtual en segundo plano, usa los datos del teléfono, navega por la web, ejecuta herramientas Linux, gestiona llamadas y se conecta a tu ordenador mediante CLI o MCP. Los pasos sensibles siempre requieren tu aprobación.

## Descripción general

ULTRON-PRO es un agente personal de IA autónomo para Android. Controla aplicaciones, usa datos del teléfono, navega por la web, ejecuta herramientas Linux, atiende llamadas y se conecta con ordenadores.

## Cómo funciona

Todas las solicitudes pasan por una única canalización: FrontDesk enruta el chat y las llamadas, TaskCenter pone en cola las ejecuciones, AgentLoop llama al modelo y ejecuta herramientas protegidas, y Outbox entrega los resultados.

## Capacidades

Incluye control del teléfono en segundo plano, acceso directo a datos del teléfono, navegador integrado, sandbox Linux, cápsula flotante, llamadas de voz y de IA, miniaplicaciones, memoria y habilidades, tareas programadas, canales de mensajería, resúmenes de notificaciones, grupos de modelos y exportación.

## Arquitectura

El repositorio se divide en core (motor Kotlin puro), app (anfitrión de Android), companions (CLI, conector de Feishu, Tailscale y relé propio), plugins, eval, tools y docs.

## Acceso remoto y complementos

Usa la CLI de Python y la Skill para agentes, MCP por USB, Wi-Fi/LAN, Tailscale o un relé Go propio, y el conector de Feishu.

## Seguridad y verificación

El modo Preguntar confirma los pasos arriesgados. El modo Autónomo omite los avisos rutinarios, pero los pagos, llamadas, envíos externos, borrados, desinstalaciones, datos sensibles y cambios de permisos siempre requieren aprobación. Las respuestas finales se verifican.

## Requisitos

Se necesita Android 10 o posterior para chat, navegación y archivos; Android 12 o posterior para controlar el teléfono (se recomienda 14 o posterior); arm64-v8a para el sandbox Linux y ASR sin conexión; y un modelo compatible con llamadas a herramientas.

## Compilación y pruebas

Se necesita JDK 17, Android SDK Platform 36 y Build Tools 35.0.0. Ejecuta las pruebas de core y app, la compilación depuración y tools/check.sh. La firma de lanzamiento se describe en docs/dev/release.md.

## Diseño e identidad

El diseño usa superficies de obsidiana y grafito oscuros con acentos cian eléctrico. El ID de la aplicación es com.ultronpro.app; una instalación anterior no se puede actualizar in situ.

## Conocimiento integrado y proveedores de modelos

Las listas de abajo las genera ./gradlew updateReadme desde el código fuente. La aplicación incluye conocimiento de apps, webs y habilidades, y admite muchos proveedores predefinidos y puntos finales personalizados compatibles con OpenAI, Anthropic, Gemini y OpenAI Responses.

## Documentación

Las guías de usuario y la documentación para desarrolladores están en docs/, con arquitectura, funciones, MCP, CLI y publicación.

## Licencia y atribución

El proyecto usa la Licencia Apache 2.0. Conserva LICENSE, NOTICE, licenses/THIRD_PARTY_NOTICES.md y los avisos de los componentes incluidos.
