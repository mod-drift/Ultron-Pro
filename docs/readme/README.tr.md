<!-- translated-from: README.md @ 95cf18d43425 -->

<div align="center">

<img src="../media/logo.svg" alt="ULTRON-PRO Logo" width="112" height="112" />

# ULTRON-PRO

**Android için otonom kişisel yapay zekâ ajanı**

</div>

ULTRON-PRO arka planda sanal bir ekranda uygulamaları yönetir, telefon verilerini kullanır, webde gezinir, Linux araçlarını çalıştırır, aramaları yönetir ve CLI ya da MCP ile bilgisayarınıza bağlanır. Hassas adımlar her zaman onayınızı gerektirir.

## Genel bakış

ULTRON-PRO, Android için otonom bir kişisel yapay zekâ ajanıdır. Uygulamaları yönetir, telefon verilerini kullanır, webde gezinir, Linux araçlarını çalıştırır, aramaları yönetir ve bilgisayarlara bağlanır.

## Nasıl çalışır

Tüm istekler tek bir görev hattından geçer: FrontDesk sohbet ve sesli aramaları yönlendirir, TaskCenter çalışmaları sıraya alır, AgentLoop modeli çağırır ve korumalı araçları çalıştırır, Outbox sonuçları güvenilir biçimde iletir.

## Özellikler

Arka planda telefon denetimi, doğrudan telefon verisi, yerleşik tarayıcı, Linux sandbox, yüzen kapsül, sesli ve yapay zekâlı aramalar, mini uygulamalar, bellek ve beceriler, zamanlanmış görevler, mesajlaşma kanalları, bildirim özetleri, model grupları ve dışa aktarma içerir.

## Mimari

Depo core (saf Kotlin motoru), app (Android ana makinesi), companions (CLI, Feishu bağlayıcısı, Tailscale ve kendi barındırılan aktarıcı), plugins, eval, tools ve docs bölümlerinden oluşur.

## Uzaktan erişim ve yardımcı araçlar

Python CLI ve Agent Skill kullanın; USB, Wi-Fi/LAN, Tailscale veya kendi barındırdığınız Go aktarıcısı üzerinden MCP bağlayın ve Feishu botunu bağlayın.

## Güvenlik ve doğrulama

Sor modu riskli adımları onaylatır. Otonom mod rutin istemleri atlar, ancak ödemeler, aramalar, dışa gönderimler, silmeler, kaldırmalar, hassas veriler ve izin değişiklikleri her zaman onay gerektirir. Son yanıtlar kaynak doğrulamasından geçer.

## Gereksinimler

Sohbet, web ve dosya görevleri için Android 10 veya üzeri; telefon denetimi için Android 12 veya üzeri (14+ önerilir); Linux sandbox ve çevrimdışı konuşma tanıma için arm64-v8a gerekir. Model araç çağrılarını desteklemelidir.

## Derleme ve test

JDK 17, Android SDK Platform 36 ve Build Tools 35.0.0 gerekir. core testlerini, app testlerini, hata ayıklama derlemesini ve tools/check.sh betiğini çalıştırın. İmzalı sürüm adımları docs/dev/release.md içindedir.

## Tasarım ve kimlik

Tasarım koyu obsidyen ve grafit yüzeylerle elektrik camgöbeği vurgular kullanır. Uygulama kimliği com.ultronpro.app; önceki bir kurulum yerinde yükseltilemez.

## Yerleşik bilgi ve model sağlayıcıları

Aşağıdaki listeler ./gradlew updateReadme ile kaynaktan üretilir. Uygulama yerleşik uygulama, web sitesi ve beceri bilgisi içerir; birçok sağlayıcı ön ayarını ve özel OpenAI uyumlu, Anthropic, Gemini ve OpenAI Responses uç noktalarını destekler.

## Belgeler

Kullanıcı kılavuzları ve geliştirici belgeleri docs/ altındadır; mimari, özellikler, MCP, CLI ve sürüm bilgilerini içerir.

## Lisans ve atıf

Proje Apache License 2.0 ile lisanslanmıştır. LICENSE, NOTICE, licenses/THIRD_PARTY_NOTICES.md ve bileşen bildirimlerini koruyun.
