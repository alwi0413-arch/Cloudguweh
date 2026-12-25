# TeleDrive Pribadi (Android — Kotlin & Jetpack Compose)

Aplikasi Android pribadi untuk menyimpan, mengelompokkan, dan mengunduh file menggunakan **Channel Pribadi Telegram** melalui **Telegram Bot API**.

## Cara Membuka & Build APK di Android Studio
1. Ekstrak file zip ini ke folder di komputermu.
2. Buka **Android Studio** → **Open** → pilih folder `TeleDrivePribadiAndroid`.
3. Tunggu Gradle sinkronisasi (butuh koneksi internet saat pertama kali mengunduh dependency).
4. Klik **Build → Build Bundle(s) / APK(s) → Build APK(s)** (atau langsung **Run** ke HP Android / Emulator).

## Cara Menghubungkan ke Telegram Pribadi
1. Buka Telegram → cari **@BotFather** → kirim `/newbot` → salin **Bot Token**.
2. Buat **Channel Pribadi** di Telegram, lalu tambahkan bot tersebut sebagai **Administrator** (beri izin *Post Messages*).
3. Ambil **Chat ID** channel tersebut (berawalan `-100...`).
4. Di dalam aplikasi, buka ikon **Pengaturan (⚙)** → aktifkan **Mode Live** → isi **Bot Token** & **Chat ID** → klik **Tes Koneksi Telegram** → **Simpan**.

## Fitur Utama
- Mode Demo Lokal & Mode Live Telegram Bot API (`OkHttp` + `Coroutines`).
- Unggah file langsung dari penyimpanan HP (`sendDocument`), sinkronisasi file dari channel (`getUpdates`), dan unduh ke folder `Downloads` perangkat (`DownloadManager`).
- Organisasi folder, tanda bintang, pencarian nama/tag, sampah & pulihkan.
- **Ekspor / Impor Indeks JSON** untuk memindahkan struktur folder antar perangkat (satu format JSON dengan versi web TeleDrive Pribadi).

## Catatan Batas & Keamanan
- Bot Token disimpan lokal di `SharedPreferences` perangkat (`allowBackup="false"`).
- Batas standar Telegram Bot API: **unggah hingga 50 MB/file**, **unduh langsung hingga 20 MB/file**.

## Cara Build APK dari HP Android (via GitHub Actions, Tanpa PC)
1. Buat akun di GitHub (bisa lewat browser HP) lalu buat repositori **Private** baru.
2. Ekstrak zip ini, lalu unggah seluruh isi folder `TeleDrivePribadiAndroid` (termasuk folder `.github/workflows/build.yml`) ke repositori tersebut.
   - *Catatan:* Saat upload lewat web GitHub, pastikan file `.github/workflows/build.yml` ikut masuk dengan membuat file baru bernama `.github/workflows/build.yml` jika folder bertitik tersembunyi di HP.
3. Buka tab **Actions** di repositori GitHub → pilih workflow **Build APK TeleDrive Pribadi** → tunggu sampai selesai (biasanya beberapa menit).
4. Klik run yang sudah selesai (centang hijau) → bagian **Artifacts** → unduh **TeleDrivePribadi-APK**, ekstrak, lalu pasang file `app-debug.apk` di HP Android kamu.
