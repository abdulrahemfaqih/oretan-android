# Oretan

Aplikasi catatan oret-oretan Android (Kotlin + Jetpack Compose + Jetpack Ink 1.0.0) dengan tampilan minimalis putih & abu-abu tua terinspirasi dari anotasi PDF Google Drive. Dirancang khusus untuk oret-oretan rumus matematika (seperti latihan & tutorial SKD CPNS) yang mulus di layar HP menggunakan jari.

## Fitur Utama

- **Goresan Ultra-Mulus (Jetpack Ink 1.0.0)**: Menggunakan `androidx.ink` (`InProgressStrokes`, `CanvasStrokeRenderer`, `StockBrushes`) + `androidx.input:input-motionprediction` agar tulisan jari mulus tanpa sudut patah.
- **Tampilan Minimalis Putih & Abu-abu Tua**:
  - Top bar gelap dengan tombol **Simpan** dan ubah judul cepat.
  - Floating pill toolbar bawah: **Pena**, **Stabilo** (`BlendMode.Multiply`), **Penghapus geometri**, **Undo**, **Redo**, dan **Sembunyikan/Tampilkan coretan**.
  - **Handle gulir putih (`↕`) di sisi kanan** untuk scroll antar halaman dengan 1 jari tanpa sengaja mencoret kertas.
- **Multi-Halaman A4 + Zoom 2 Jari**: Tambah halaman kosong kapan saja, cubit/geser 2 jari hingga `4.5x`, serta pilih pola kertas **Polos**, **Bergaris**, atau **Kotak-kotak**.
- **Penyimpanan Lokal Lossless**: Semua stroke tersimpan di Room Database via `StrokeInputBatch` sehingga selalu bisa dibuka dan diedit ulang tanpa pecah.
- **Beranda Grid Thumbnail & Pencarian**: Preview kertas putih per catatan, ubah nama, duplikat, dan hapus.
- **Ekspor & Bagikan**: Ekspor ke **PDF multi-halaman A4** atau **PNG resolusi tinggi** langsung ke WhatsApp / Galeri / Google Drive.

## Unduh APK

Unduh file `Oretan-v1.0.0-debug.apk` pada halaman [Releases](../../releases) lalu pasang di perangkat Android (Android 8.0 / API 26 ke atas).

## Build dari Source

```bash
./gradlew testDebugUnitTest assembleDebug
```

APK hasil build berada di `app/build/outputs/apk/debug/app-debug.apk`.
