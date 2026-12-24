# Clarity Resolver API (Opsi 3 — Production Backend)

Backend **Resolver & Unified Music Catalog API** untuk mod Minecraft **`clarity-stream`** (dirancang khusus agar pembeli/pengguna akhir **tidak perlu mengerti coding, terminal, Python, atau `yt-dlp.exe`**).

---

## 1. Arsitektur & Alur Kerja

```mermaid
flowchart LR
    MC["Clarity Stream Mod (Client / TLauncher)"] -->|"HTTPS + X-API-Key"| API["Clarity Resolver API (FastAPI)"]
    API --> AUTH["License Key & Rate Limit Middleware"]
    AUTH --> CACHE["In-Memory TTL Cache (LRU) + Singleflight"]
    CACHE -->|"HIT (~5ms)"| MC
    CACHE -->|"MISS"| ORCH["Multi-Source Orchestrator"]
    ORCH --> YTM["YouTube Music (InnerTube WEB_REMIX)"]
    ORCH --> YT["YouTube (InnerTube WEB)"]
    ORCH --> SP["Spotify Web API (Opsional Metadata)"]
    ORCH --> DZ["Deezer / iTunes (Metadata HD)"]
    ORCH --> JS["JioSaavn 320kbps (DES Native)"]
    ORCH --> SC["SoundCloud (Anti-SNIP 30s)"]
    ORCH --> YTDLP["In-Process yt_dlp (Warm in Memory)"]
    ORCH --> LRC["LRCLIB (Synced .lrc Lyrics)"]
```

### Kenapa Jauh Lebih Cepat daripada `yt-dlp.exe` Lokal?
- **`yt_dlp` berjalan in-process & tetap hangat (*warm*) di memory server** (tanpa spawn proses `.exe` / unpack PyInstaller di setiap klik lagu).
- **Singleflight deduplication:** Jika 10 pengguna memutar lagu trending yang sama secara bersamaan, server hanya me-resolve **1 kali** lalu membagikan hasilnya ke semua pengguna.
- **TTL Cache + Exact-Match Fast Bridge:**
  - Pencarian di-cache **10 menit**.
  - Link audio di-cache **30 menit** (di bawah masa kedaluwarsa URL YouTube).
  - Lirik di-cache **24 jam**.
  - Track dari `Deezer`, `iTunes`, atau `Spotify` otomatis di-bridge ke audio penuh (`JioSaavn 320kbps` / `SoundCloud full` / `YouTube Music bestaudio`).
- **Auto-Fallback ke Lokal di Mod:** Jika server sedang tidur (*free tier*) atau tidak terjangkau, mod `clarity-stream` otomatis kembali menggunakan resolver lokal tanpa membuat game crash.

---

## 2. Kelengkapan Katalog (Menyamakan YT Music, YT, dan Spotify)

| Sumber | Peran | Kualitas Audio |
| :--- | :--- | :--- |
| **YouTube Music (`ytm`)** | Lagu resmi artis, album, *Topic* track | Opus ~128–160 kbps / M4A AAC |
| **YouTube (`yt`)** | Official MV, live performance, remix, cover | `bestaudio` (M4A/Opus) |
| **Spotify (`sp`)** *(opsional)* | Katalog & metadata resmi Spotify -> *exact-match bridge* ke audio penuh | Mengikuti `JS` 320kbps / `YT` `bestaudio` |
| **Deezer (`dz`) & iTunes (`it`)** | Metadata resmi & cover art HD -> *exact-match bridge* ke audio penuh | Mengikuti `JS` 320kbps / `YT` `bestaudio` |
| **JioSaavn (`js`)** | Streaming HTTP cepat, tanpa `yt-dlp` | **MP4/AAC 320 kbps** |
| **SoundCloud (`sc`)** | Remix, indie, cover (otomatis memfilter `SNIP` preview 30 detik) | Progressive full MP3 |
| **LRCLIB (`lyrics`)** | Lirik karaoke tersinkronisasi (`.lrc`) | Teks timestamp presisi |

---

## 3. Rencana & Tahapan Implementasi (Roadmap Komersial)

1. **Tahap 1 — Uji Lokal (Gratis):** Jalankan `uvicorn app.main:app --port 8080`, isi `"resolverApiUrl": "http://localhost:8080"` di `config/clarity-music.json`.
2. **Tahap 2 — Deploy Gratis (Beta):** Push repo ke GitHub -> deploy ke **Render Free Tier** (`render.yaml` sudah tersedia) atau **Koyeb**.
3. **Tahap 3 — Produksi Komersial:** Pindah ke VPS kecil (Rp 50–80 rb/bulan) menggunakan `docker compose up -d`, aktifkan `CLARITY_API_KEYS` untuk sistem lisensi pembeli, dan opsional pasang `cookies.txt` / proxy jika IP VPS terkena bot-check YouTube.
4. **Tahap 4 — Sekali Update untuk Semua Pembeli:** Jika YouTube mengubah proteksi, cukup update `yt-dlp` di server (`docker compose build --no-cache && docker compose up -d`) — pembeli **tidak perlu download ulang `.jar`**.

---

## 4. Endpoint API

| Method | Endpoint | Fungsi |
| :--- | :--- | :--- |
| `GET` | `/v1/health` | Status server & uptime |
| `GET` | `/v1/stats` | Statistik cache hit rate & rata-rata waktu resolve |
| `GET` | `/v1/search?q=...&source=all&limit=25` | Pencarian terpadu + ranking relevansi resmi |
| `GET` | `/v1/resolve?id=...&provider=yt&title=...&artist=...` | Mengembalikan URL audio asli + header HTTP + bitrate |
| `GET` | `/v1/lyrics?title=...&artist=...&duration=...` | Mengambil lirik tersinkronisasi (`.lrc`) via LRCLIB |

Header autentikasi (jika `CLARITY_API_KEYS` diisi):
```http
X-API-Key: key-pembeli-1
```

---

## 5. Cara Menjalankan

### Lokal (tanpa Docker)
```powershell
cd clarity-resolver
copy .env.example .env
pip install -r requirements.txt
uvicorn app.main:app --host 0.0.0.0 --port 8080
```

### Docker (VPS / Produksi)
```bash
cp .env.example .env
docker compose up -d --build
```

### Integrasi ke `clarity-stream`
Di `config/clarity-music.json` milik Minecraft:
```json
{
  "resolverApiUrl": "https://resolver-kamu.onrender.com",
  "resolverApiKey": "key-pembeli-1"
}
```
*(Kosongkan `resolverApiUrl` jika ingin kembali ke mode 100% lokal.)*
