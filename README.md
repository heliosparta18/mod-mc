# Clarity — All-in-One Minecraft Mod Suite

<p align="center">
  <strong>Satu mod Fabric 1.21.11 yang menyatukan lima fitur esensial—tampilan Liquid Glass, asisten AI builder, pemutar musik mini, sistem reputasi villager, dan panel live chat—dalam satu ekosistem yang ringan, rapi, dan konsisten.</strong>
</p>

<p align="center">
  <img src="https://img.shields.io/badge/Minecraft-1.21.11-blue?style=flat-square" alt="Minecraft 1.21.11" />
  <img src="https://img.shields.io/badge/Loader-Fabric-dbd0b4?style=flat-square" alt="Fabric" />
  <img src="https://img.shields.io/badge/Java-21-orange?style=flat-square" alt="Java 21" />
  <img src="https://img.shields.io/badge/Status-In%20Development-yellow?style=flat-square" alt="In Development" />
  <img src="https://img.shields.io/badge/License-MIT-green?style=flat-square" alt="License" />
</p>

---

## Apa Itu Clarity?

Kalau kamu sering main Minecraft *survival*, *building*, atau *live streaming*, biasanya kamu harus memasang banyak mod terpisah dari pembuat yang berbeda-beda: satu mod untuk tampilan UI, satu mod untuk *schematic/preview* bangunan, satu mod untuk baca komentar *live*, dan lain-lain. Masalah yang sering muncul adalah:

1. **Tampilan UI tidak seragam** — masing-masing mod punya gaya desain, warna, dan tata letak yang saling tabrakan.
2. **Pengaturan berantakan** — harus mengingat banyak tombol *hotkey* dan mengutak-atik banyak file konfigurasi terpisah.
3. **Kurang ramah untuk streamer** — panel chat dan utilitas tambahan sering menutupi layar atau memaksa pemain bolak-balik *alt-tab*.

**Clarity** dibuat untuk menyelesaikan masalah itu. Proyek ini menggabungkan **5 modul independen** ke dalam **satu mod Fabric (`1.21.11`)** dengan satu bahasa desain yang sama: **Liquid Glass** (kaca transparan yang bersih, minimalis, dan enak dilihat).

Semua fitur pendukung seperti *Music Player* dan *Live Chat Panel* juga dirancang bersifat **opsional** (*toggle on/off*), sehingga pemain biasa maupun streamer bisa memakai hanya bagian yang mereka butuhkan tanpa membebani layar.

---

## Penjelasan Mendalam 5 Modul Clarity

### 1. Liquid Glass UI
Modul ini merombak antarmuka bawaan Minecraft (dimulai dari **Title Screen**, menu utama, dan **Inventory**) agar terlihat lebih modern dan bersih tanpa menghilangkan identitas Minecraft.
- **Efek Kaca & Blur Halus:** Panel UI menggunakan latar belakang semi-transparan dengan kesan *liquid glass* sehingga pemandangan dunia di belakang menu tetap terasa hidup.
- **Kontrol Opacity:** Pengguna bebas mengatur tingkat transparansi sesuai kenyamanan mata—mau yang bening minimalis atau yang lebih pekat agar teks makin kontras.
- **Desain Bersih:** Fokus pada keterbacaan, minim distraksi, dan nyaman dipakai untuk sesi bermain panjang.

### 2. AI Builder & Mining Assistant (`ai-builder-assistant`)
Sub-modul ini berfungsi sebagai asisten pribadi saat kamu sedang membangun proyek besar atau mengeksplorasi tambang.
- **Hologram Preview dari Prompt:** Cukup tuliskan deskripsi bangunan yang ingin dibuat lewat *prompt*, lalu modul ini akan menampilkan bayangan/hologram *preview* langsung di dalam dunia Minecraft (konsep yang mirip dengan *Litematica*). Kamu tetap membangun bloknya secara manual, tapi panduan bentuk dan penempatannya sudah terlihat jelas.
- **Bantuan Mining & Crafting:** Menyediakan informasi cepat seputar koordinat, referensi resep *crafting*, serta tips kebutuhan material tanpa perlu membuka browser.
- **Khusus Singleplayer (Anti-Cheat Safe):** Fitur asisten AI ini sengaja dibatasi agar hanya aktif di mode *Singleplayer*. Saat masuk ke server *Multiplayer*, fitur ini tidak berjalan agar tetap aman, adil, dan mematuhi aturan anti-cheat server.

### 3. Integrated Music Player
Modul pemutar musik mini bawaan yang terintegrasi langsung di dalam game.
- **Tanpa Alt-Tab:** Kamu bisa mengontrol pemutaran musik sambil tetap bermain atau membangun tanpa perlu keluar dari layar Minecraft.
- **Tampilan Menyatu:** Menggunakan panel transparan bergaya Liquid Glass agar tidak terlihat seperti aplikasi terpisah yang ditempel paksa.
- **Opsional (On/Off):** Bisa dimatikan sepenuhnya kapan saja kalau kamu lebih suka bermain dengan suasana hening atau sudah memakai pemutar musik eksternal.

### 4. Villager Reputation System
Modul ini mengubah cara *villager* memperlakukan pemain agar dunia terasa lebih hidup—terinspirasi dari sistem kehormatan (*honor/reputation*) di *Red Dead Redemption*.
- **Interaksi Berdampak:** Setiap tindakanmu di sekitar desa memengaruhi nilai reputasi.
- **Reputasi Baik:** Jika kamu rajin membantu, berdagang secara wajar, atau melindungi desa dari ancaman, *villager* akan merespons positif dan memberikan keuntungan atau hadiah tambahan.
- **Reputasi Buruk:** Sebaliknya, jika kamu sering merusak desa atau bertindak agresif terhadap *villager*, reputasi akan turun drastis hingga *villager* bersikap dingin atau memusuhimu.!

### 5. Streamer Live Chat Panel
Dirancang khusus untuk kreator konten dan streamer (terutama yang bermain hanya dengan satu monitor).
- **Multi-Platform:** Mendukung pembacaan komentar langsung dari **TikTok Live**, **YouTube Live**, dan **Twitch** di dalam layar game.
- **Panel Fleksibel:** Ukuran panel, posisi, serta tingkat transparansi (*opacity*) bisa diatur bebas agar komentar tetap terbaca jelas tanpa menghalangi area penting seperti *hotbar* atau *crosshair*.
- **Opsional (On/Off):** Bagi pemain yang sedang tidak *live*, modul ini bisa langsung dinonaktifkan dalam satu klik.

---

## Ringkasan Cepat Fitur

| Modul | Fungsi Utama | Mode | Status Toggle |
| :--- | :--- | :--- | :--- |
| **Liquid Glass UI** | Transparansi & gaya visual UI (Title Screen, Inventory) | Semua | Bisa atur opacity |
| **AI Builder & Mining** | Hologram preview dari prompt, info koordinat & resep | Singleplayer only | Opsional |
| **Music Player** | Mini player musik transparan di dalam game | Semua | On / Off |
| **Villager Reputation** | Sistem reputasi ala RDR (baik = hadiah, jahat = dimusuhi) | Singleplayer / World | Terintegrasi |
| **Live Chat Panel** | Baca chat TikTok, YouTube, dan Twitch di layar game | Semua | On / Off |

---

## Struktur Proyek

Repositori ini menggunakan struktur standar Gradle/Fabric dengan sub-proyek `ai-builder-assistant` di dalamnya:

```text
Clarity/
├── .github/                  # Workflow & konfigurasi GitHub
├── .vscode/                  # Pengaturan workspace VS Code
├── ai-builder-assistant/     # Sub-modul AI Builder & Mining Assistant
│   ├── src/                  # Source code sub-modul
│   ├── build.gradle          # Konfigurasi build sub-modul
│   ├── gradle.properties     # Properti versi & dependency sub-modul
│   ├── gradlew / gradlew.bat # Gradle wrapper
│   └── settings.gradle
├── gradle/                   # File wrapper Gradle proyek utama
├── src/                      # Source code utama Clarity
├── .gitattributes
├── .gitignore                # Mengabaikan build/, .gradle/, run/, dll.
├── build.gradle              # Konfigurasi build proyek utama
├── gradle.properties         # Versi Minecraft, Fabric, dan metadata mod
├── gradlew / gradlew.bat     # Gradle wrapper
├── LICENSE                   # Lisensi proyek
├── README.md                 # Dokumentasi proyek
└── settings.gradle