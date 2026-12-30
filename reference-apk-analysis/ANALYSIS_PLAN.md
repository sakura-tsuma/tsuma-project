# Tsuma Project — Analisis APK Rujukan

Status: selesai pada 2026-12-29. Laporan lengkap: [ANALYSIS.md](ANALYSIS.md).

Tujuan: membedah APK rujukan secara menyeluruh, lalu mengambil
pelajaran / "kepintaran"-nya — pola fitur, logika, dan pengalaman
pengguna — sebagai bahan membangun Tsuma Project. Bukan menyalin
mentah-mentah aset/kode berhak cipta atau rahasia milik pihak lain.

## Yang akan dianalisa

1. **Identitas aplikasi**
   - Nama, package name, versi, ukuran, min/target SDK
   - Framework/teknologi (native Kotlin/Java, Flutter, React Native, Unity, dll.)
2. **Struktur & arsitektur**
   - Komponen: activity, service, receiver, provider
   - Pola arsitektur, pembagian modul, library pihak ketiga
3. **Fitur & logika ("kepintarannya")**
   - Fitur utama dan alur pengguna (user flow)
   - Logika bisnis, aturan, algoritma yang terlihat
   - Cara aplikasi menangani data, offline/online, notifikasi
4. **UI/UX**
   - Struktur layar, navigasi, pola interaksi
   - Yang terasa pintar/nyaman vs yang membingungkan
5. **Data & jaringan**
   - Permission yang diminta dan alasannya
   - Penyimpanan lokal, endpoint/API yang dipakai (tanpa mengambil kredensial/rahasia)
6. **Keamanan & kualitas**
   - Praktik baik/buruk yang terlihat dari luar
   - Performa dan ukuran sebagai pelajaran
7. **Sintesis untuk Tsuma Project**
   - Yang layak diadopsi, yang perlu dimodifikasi, yang sebaiknya dihindari
   - Rekomendasi fitur prioritas + rancangan awal

## Hasil akhir

- Laporan analisis (ringkas + detail teknis)
- Daftar pelajaran yang bisa langsung dipakai di Tsuma Project
