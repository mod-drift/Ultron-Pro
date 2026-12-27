<!-- translated-from: README.md @ 95cf18d43425 -->

<div align="center">

<img src="../media/logo.svg" alt="ULTRON-PRO Logo" width="112" height="112" />

# ULTRON-PRO

**Agen AI pribadi otonom untuk Android**

</div>

ULTRON-PRO mengoperasikan aplikasi di layar virtual latar belakang, membaca dan menulis data ponsel, menjelajah web, menjalankan alat Linux, menangani panggilan, dan terhubung ke komputer melalui CLI atau MCP. Langkah sensitif selalu memerlukan persetujuan Anda.

## Ringkasan

ULTRON-PRO adalah agen AI pribadi otonom untuk Android. Ia mengoperasikan aplikasi, menggunakan data ponsel, menjelajah web, menjalankan alat Linux, menangani panggilan, dan terhubung ke komputer.

## Cara kerja

Semua permintaan melewati satu alur tugas: FrontDesk merutekan obrolan dan panggilan suara, TaskCenter mengantrekan eksekusi, AgentLoop memanggil model dan menjalankan alat yang dijaga, Outbox mengirim hasil secara andal.

## Kemampuan

Kemampuan mencakup kontrol ponsel latar belakang, data ponsel langsung, peramban bawaan, sandbox Linux, kapsul melayang, panggilan suara dan AI, aplikasi mini, memori dan keterampilan, tugas terjadwal, kanal pesan, ringkasan notifikasi, grup model, dan ekspor.

## Arsitektur

Repositori dibagi menjadi core (mesin Kotlin murni), app (host Android), companions (CLI, konektor Feishu, Tailscale, dan relay mandiri), plugins, eval, tools, dan docs.

## Akses jarak jauh dan pendamping

Gunakan CLI Python dan Agent Skill, sambungkan MCP melalui USB, Wi-Fi/LAN, Tailscale, atau relay Go mandiri, serta konektor Feishu.

## Keamanan dan verifikasi

Mode Tanya mengonfirmasi langkah berisiko. Mode Otonom melewati prompt rutin, tetapi pembayaran, panggilan, pengiriman keluar, penghapusan, pencopotan aplikasi, data sensitif, dan perubahan izin selalu memerlukan persetujuan. Jawaban akhir melewati verifikasi sumber.

## Persyaratan

Obrolan, web, dan berkas memerlukan Android 10 atau lebih baru; kontrol ponsel memerlukan Android 12 atau lebih baru (disarankan 14+); sandbox Linux dan ASR luring memerlukan arm64-v8a; model harus mendukung pemanggilan alat.

## Build dan pengujian

Perlu JDK 17, Android SDK Platform 36, dan Build Tools 35.0.0. Jalankan tes core, tes app, build debug, dan tools/check.sh. Penandatanganan rilis ada di docs/dev/release.md.

## Desain dan identitas

Desain memakai permukaan obsidian dan grafit gelap dengan aksen sian elektrik. ID aplikasi adalah com.ultronpro.app; instalasi sebelumnya tidak dapat ditingkatkan di tempat.

## Pengetahuan bawaan dan penyedia model

Daftar di bawah dibuat oleh ./gradlew updateReadme dari kode sumber. Aplikasi menyertakan pengetahuan aplikasi, situs, dan keterampilan, serta mendukung banyak prasetel penyedia dan endpoint kustom yang kompatibel dengan OpenAI, Anthropic, Gemini, dan OpenAI Responses.

## Dokumentasi

Panduan pengguna dan dokumentasi pengembang ada di docs/, termasuk arsitektur, fitur, MCP, CLI, dan rilis.

## Lisensi dan atribusi

Proyek ini memakai Lisensi Apache 2.0. Pertahankan LICENSE, NOTICE, licenses/THIRD_PARTY_NOTICES.md, dan pemberitahuan komponen.
